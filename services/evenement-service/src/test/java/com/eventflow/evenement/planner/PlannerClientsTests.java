package com.eventflow.evenement.planner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class PlannerClientsTests {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RestClient http = builder.build();
    private final PlannerClients clients = new PlannerClients("http://events.test", "http://budget.test",
            "http://rooms.test", "http://providers.test", 1, http, http);

    @Test void callsExistingApisWithRealCreatedIdAndAgreedAmount() {
        var actions = clients.steps(draft());
        assertThat(actions).extracting(PlannerClients.Action::kind).containsExactly("EVENT", "BUDGET", "ROOM", "PROVIDER");
        expect("http://events.test/api/evenements", 123)
                .andExpect(jsonPath("$.organisateurId").value(1)).andExpect(jsonPath("$.id").doesNotExist());
        expect("http://budget.test/api/budgets", 20)
                .andExpect(jsonPath("$.evenementId").value(123)).andExpect(jsonPath("$.montantTotal").value(8000));
        server.expect(requestTo("http://rooms.test/api/salles/10")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"capacite\":200}", MediaType.APPLICATION_JSON));
        expect("http://rooms.test/api/reservations", 30)
                .andExpect(jsonPath("$.evenementId").value(123)).andExpect(jsonPath("$.dateDebut").value("2027-01-24T08:00:00Z"))
                .andExpect(jsonPath("$.requestId").isString());
        expect("http://providers.test/api/contrats-prestataire", 40)
                .andExpect(jsonPath("$.evenementId").value(123)).andExpect(jsonPath("$.montant").value(1100))
                .andExpect(jsonPath("$.estimation").doesNotExist()).andExpect(jsonPath("$.requestId").isString());
        var receipts = new ArrayList<PlannerClients.Receipt>();
        var planId = UUID.randomUUID();
        for (int i = 0; i < actions.size(); i++) receipts.add(clients.execute(planId, i, actions.get(i), receipts, "test-jwt"));
        assertThat(receipts.stream().map(PlannerClients.Receipt::resourceId)).containsExactly(123L, 20L, 30L, 40L);
        server.verify();
    }

    @Test void recognizesAContractAlreadyStagedForFinancialSynchronization() {
        server.expect(requestTo("http://providers.test/api/contrats-prestataire"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"pending\":true,\"contractId\":77}"));
        assertThatThrownBy(() -> clients.execute(UUID.randomUUID(), 3, clients.steps(draft()).get(3),
                List.of(new PlannerClients.Receipt("EVENT", 123)), "test-jwt"))
                .isInstanceOfSatisfying(PlannerClients.StepFailure.class, error -> {
                    assertThat(error.rejection.uncertain()).isTrue();
                    assertThat(error.getMessage()).contains("77");
                });
        server.verify();
    }

    @Test void sendsPlannedExpensesToTheCreatedBudgetWithAStableKey() {
        var actions = clients.steps(draft().withExpenseExecution(true));
        assertThat(actions).extracting(PlannerClients.Action::kind)
                .containsExactly("EVENT", "BUDGET", "ROOM", "PROVIDER", "EXPENSE", "EXPENSE", "EXPENSE");
        var id = UUID.randomUUID();
        var key = UUID.nameUUIDFromBytes((id + ":expense:4").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var previous = List.of(new PlannerClients.Receipt("EVENT", 123), new PlannerClients.Receipt("BUDGET", 20),
                new PlannerClients.Receipt("ROOM", 30), new PlannerClients.Receipt("PROVIDER", 40));
        for (int call = 0; call < 2; call++) {
            expect("http://budget.test/api/budgets/20/depenses", 50)
                    .andExpect(header("Idempotency-Key", key.toString())).andExpect(jsonPath("$.statut").value("PREVUE"))
                    .andExpect(jsonPath("$.description").value("Affiches")).andExpect(jsonPath("$.montant").value(400))
                    .andExpect(jsonPath("$.dateDepense").value("2027-01-24")).andExpect(jsonPath("$.evenementId").doesNotExist());
        }
        for (int call = 0; call < 2; call++) {
            assertThat(clients.execute(id, 4, actions.get(4), previous, "test-jwt").resourceId()).isEqualTo(50);
        }
        server.verify();
    }

    private org.springframework.test.web.client.ResponseActions expect(String url, long id) {
        var call = server.expect(requestTo(url)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-jwt"));
        call.andRespond(withSuccess("{\"id\":" + id + "}", MediaType.APPLICATION_JSON));
        return call;
    }
    private PlanDraft draft() {
        return new PlanDraft("Forum", "", "Agadir", "2027-01-24T09:00:00+01:00", "2027-01-24T17:00:00+01:00",
                100, 200, new BigDecimal("8000"), false, true, 10L, new BigDecimal("2000"),
                List.of(new PlanDraft.Provider(7L, "Sécurité", "2027-01-24T09:00:00+01:00",
                        new BigDecimal("900"), new BigDecimal("1100"))), List.of(),
                List.of(new PlanDraft.ManualExpense("Affiches", new BigDecimal("400"), "Impression", "2027-01-24"),
                        new PlanDraft.ManualExpense("Sacs en papier", new BigDecimal("300")),
                        new PlanDraft.ManualExpense("Transport des présentoirs", new BigDecimal("800"))));
    }
}
