package com.eventflow.evenement.planner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:planner_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlannerIntegrationTests {
    private static final String ROOT = "/api/evenements/plans";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlanStore store;
    @Autowired DataSource db;
    @MockitoBean PlannerModel model;
    @MockitoSpyBean PlannerClients clients;

    private static final PlanDraft.Catalogue CATALOGUE = new PlanDraft.Catalogue(
            List.of(new PlanDraft.Room(10, "Salle A", 200, "Agadir", new BigDecimal("2000"))),
            List.of(new PlanDraft.ProviderOption(7, "Sécurité A", "Sécurité", new BigDecimal("400"))));

    @BeforeAll void schema() {
        new ResourceDatabasePopulator(new FileSystemResource(Path.of("..", "..", "database", "migrations", "011_event_plans.sql")))
                .execute(db);
    }

    @Test void approvedRevisionExecutesEachStepOnceAndOnlyForTheOwner() throws Exception {
        long account = 61L;
        var draft = draft("Forum", null);
        var plan = generate(account, draft);
        String id = plan.path("id").asText();
        long originalRevision = revision(plan);
        mvc.perform(get(ROOT + "/" + id).with(jwt().jwt(j -> j.subject("62")))).andExpect(status().isNotFound());
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        act(account, id, "run", originalRevision).andExpect(status().isConflict());
        act(account, id, "approve", originalRevision).andExpect(status().isUnprocessableEntity());
        verify(clients, never()).execute(any(), anyInt(), any(), anyList(), anyString());

        var changed = draft("Forum validé", new BigDecimal("1000"));
        plan = body(mvc.perform(put(ROOT + "/" + id).with(jwt().jwt(j -> j.subject("" + account)))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new PlannerController.Edit(originalRevision, changed))))
                .andExpect(status().isOk()));
        act(account, id, "approve", originalRevision).andExpect(status().isConflict());
        plan = body(act(account, id, "approve", revision(plan)).andExpect(status().isOk()));
        doAnswer(call -> {
            int index = call.getArgument(1);
            PlannerClients.Action action = call.getArgument(2);
            List<PlannerClients.Receipt> previous = call.getArgument(3);
            if (index > 0) assertThat(previous.getFirst().resourceId()).isEqualTo(601);
            return new PlannerClients.Receipt(action.kind(), 601 + index);
        }).when(clients).execute(any(), anyInt(), any(), anyList(), anyString());
        long firstRun = revision(plan);
        for (int i = 0; i < 4; i++) {
            plan = body(act(account, id, "run", revision(plan)).andExpect(status().isOk()));
            assertThat(plan.path("steps").get(i).path("resourceId").asLong()).isEqualTo(601 + i);
        }
        assertThat(plan.path("state").asText()).isEqualTo("COMPLETED");
        act(account, id, "run", firstRun).andExpect(status().isConflict());
        verify(clients, times(4)).execute(any(), anyInt(), any(), anyList(), anyString());
    }

    @Test void aLostWriteResponseStopsRatherThanSendingASecondCreate() throws Exception {
        long account = 71L;
        var plan = generate(account, draft("Colloque", new BigDecimal("1000")));
        String id = plan.path("id").asText();
        plan = body(act(account, id, "approve", revision(plan)).andExpect(status().isOk()));
        doReturn(new PlannerClients.Receipt("EVENT", 710)).when(clients).execute(any(), eq(0), any(), anyList(), anyString());
        doThrow(new PlannerClients.StepFailure(true, "Réponse perdue")).when(clients).execute(any(), eq(1), any(), anyList(), anyString());
        plan = body(act(account, id, "run", revision(plan)).andExpect(status().isOk()));
        plan = body(act(account, id, "run", revision(plan)).andExpect(status().isOk()));
        assertThat(plan.path("state").asText()).isEqualTo("REVIEW_REQUIRED");
        assertThat(plan.path("steps").get(0).path("resourceId").asLong()).isEqualTo(710);
        act(account, id, "run", revision(plan)).andExpect(status().isConflict());
        act(account, id, "retry-expense", revision(plan)).andExpect(status().isConflict());
        verify(clients, times(1)).execute(any(), eq(1), any(), anyList(), anyString());
    }

    @Test void onlyNewPlansCreateExpensesAndCanReplayTheExpenseStepAfterAnUncertainResult() throws Exception {
        long account = 91L;
        var draft = new PlanDraft("Forum", "", "Agadir", "2027-01-24T09:00:00+01:00",
                "2027-01-24T17:00:00+01:00", null, null, new BigDecimal("20000"), false,
                false, null, null, List.of(), List.of(),
                List.of(new PlanDraft.ManualExpense("Affiches", new BigDecimal("400"), "Impression", "2027-01-24")));
        var legacy = store.create(account, "deepseek", draft, CATALOGUE);
        mvc.perform(get(ROOT + "/" + legacy.id()).with(jwt().jwt(j -> j.subject("" + account))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.steps.length()").value(2));

        var plan = generate(account, draft);
        assertThat(plan.path("steps").get(2).path("kind").asText()).isEqualTo("EXPENSE");
        String id = plan.path("id").asText();
        plan = body(act(account, id, "approve", revision(plan)).andExpect(status().isOk()));
        doReturn(new PlannerClients.Receipt("EVENT", 912)).when(clients).execute(any(), eq(0), any(), anyList(), anyString());
        doReturn(new PlannerClients.Receipt("BUDGET", 913)).when(clients).execute(any(), eq(1), any(), anyList(), anyString());
        doThrow(new PlannerClients.StepFailure(true, "Réponse perdue")).doReturn(new PlannerClients.Receipt("EXPENSE", 914))
                .when(clients).execute(any(), eq(2), any(), anyList(), anyString());
        for (int i = 0; i < 3; i++) plan = body(act(account, id, "run", revision(plan)).andExpect(status().isOk()));
        assertThat(plan.path("state").asText()).isEqualTo("REVIEW_REQUIRED");
        act(account + 1, id, "retry-expense", revision(plan)).andExpect(status().isNotFound());
        act(account, id, "retry-expense", revision(plan)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED")).andExpect(jsonPath("$.steps[2].resourceId").value(914));
    }

    @Test void explicitCeilingOverridesTheBriefAndIsForwardedToTheModel() throws Exception {
        when(model.availableProviders()).thenReturn(List.of("deepseek"));
        doReturn(CATALOGUE).when(clients).catalogue(anyString());
        when(model.generate(anyString(), anyString(), eq(CATALOGUE), eq(new BigDecimal("3500"))))
                .thenReturn(draft("Forum", null).sanitizedModelDraft(CATALOGUE, new BigDecimal("3500")));
        mvc.perform(post(ROOT).with(jwt().jwt(j -> j.subject("81"))).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"provider":"deepseek","brief":"Un forum avec un budget de 5000 MAD","budgetMaxMad":3500}
                        """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.draft.montantTotal").value(3500));
    }

    private static PlanDraft draft(String title, BigDecimal agreed) {
        return new PlanDraft(title, "", "Agadir", "2027-01-24T09:00:00+01:00", "2027-01-24T17:00:00+01:00",
                100, 200, new BigDecimal("20000"), false, true, 10L, new BigDecimal("2000"),
                List.of(new PlanDraft.Provider(7L, "Sécurité", "2027-01-24T09:00:00+01:00", new BigDecimal("900"), agreed)), List.of());
    }

    private JsonNode generate(long owner, PlanDraft draft) throws Exception {
        when(model.availableProviders()).thenReturn(List.of("deepseek", "openai"));
        doReturn(CATALOGUE).when(clients).catalogue(anyString());
        when(model.generate(anyString(), anyString(), eq(CATALOGUE), isNull())).thenReturn(draft);
        return body(mvc.perform(post(ROOT).with(jwt().jwt(j -> j.subject("" + owner))).contentType(MediaType.APPLICATION_JSON)
                .content("{\"provider\":\"deepseek\",\"brief\":\"Préparer un forum à Agadir\"}")).andExpect(status().isCreated()));
    }
    private ResultActions act(long owner, String id, String action, long revision) throws Exception {
        return mvc.perform(post(ROOT + "/" + id + "/" + action).with(jwt().jwt(j -> j.subject("" + owner)))
                .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":" + revision + "}"));
    }
    private JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsString()); }
    private static long revision(JsonNode plan) { return plan.path("revision").asLong(); }
}
