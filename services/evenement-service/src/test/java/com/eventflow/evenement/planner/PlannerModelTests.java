package com.eventflow.evenement.planner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class PlannerModelTests {
    private final ObjectMapper json = new ObjectMapper();

    @Test void readsDeepSeekJsonAndOpenAiStructuredResponse() throws Exception {
        assertThat(PlannerModel.extract("deepseek", json.readTree("""
                {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}]}
                """))).isEqualTo("{}");
        assertThat(PlannerModel.extract("openai", json.readTree("""
                {"status":"completed","output":[{"type":"reasoning"},{"type":"message",
                "content":[{"type":"output_text","text":"{}"}]}]}
                """))).isEqualTo("{}");
    }

    @Test void truncatedAndRefusedResponsesAreNotDrafts() throws Exception {
        var truncated = json.readTree("""
                {"choices":[{"finish_reason":"length","message":{"content":"{}"}}]}
                """);
        var refused = json.readTree("""
                {"status":"completed","output":[{"type":"message","content":[{"type":"refusal","refusal":"No"}]}]}
                """);
        assertThatThrownBy(() -> PlannerModel.extract("deepseek", truncated)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PlannerModel.extract("openai", refused)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void modelCannotApproveOverspendingGuessIdsOrSupplyAnAgreedPrice() {
        var model = new PlanDraft("Forum", null, "Agadir", null, null, 100, 200, null, true,
                true, 999L, BigDecimal.ONE, List.of(new PlanDraft.Provider(999L, "Sécurité", null, BigDecimal.TEN, BigDecimal.ONE)), List.of());
        var safe = model.sanitizedModelDraft(new PlanDraft.Catalogue(List.of(), List.of()), null);
        assertThat(safe.depassementAutorise()).isFalse();
        assertThat(safe.salleId()).isNull();
        assertThat(safe.prestataires().getFirst().prestataireId()).isNull();
        assertThat(safe.prestataires().getFirst().montant()).isNull();
    }

    @Test void sendsTheActualRoomCostAndRepairsAnOverrunUsingServerTotals() throws Exception {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var http = builder.build();
        var model = new PlannerModel(json, "test", "", "test-deepseek", "test-openai", http, http);
        var catalogue = new PlanDraft.Catalogue(List.of(
                new PlanDraft.Room(10, "Salle A", 200, "Agadir", new BigDecimal("14000")),
                new PlanDraft.Room(11, "Salle B", 200, "Agadir", new BigDecimal("12000"))),
                List.of(new PlanDraft.ProviderOption(7, "Traiteur A", "Restauration", new BigDecimal("400")),
                        new PlanDraft.ProviderOption(8, "Traiteur B", "Restauration", new BigDecimal("1000"))));
        var endpoint = "https://api.deepseek.com/chat/completions";
        server.expect(requestTo(endpoint)).andExpect(request -> {
            var messages = json.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("messages");
            var context = json.readTree(messages.get(1).path("content").asText());
            assertThat(context.path("plafondBudgetMad").asInt()).isEqualTo(15000);
            assertThat(context.at("/catalogue/salles/0/prixReservationMad").asInt()).isEqualTo(14000);
            assertThat(context.at("/catalogue/salles/0/resteApresSalleMad").asInt()).isEqualTo(1000);
            assertThat(context.at("/catalogue/prestataires/0/tarifReferenceMad").asInt()).isEqualTo(400);
        }).andRespond(withSuccess(deepSeekDraft(10, 7, "4000"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(endpoint)).andExpect(request -> {
            var messages = json.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("messages");
            var context = json.readTree(messages.get(1).path("content").asText());
            assertThat(context.at("/recalculServeur/totalMad").asInt()).isEqualTo(18000);
            assertThat(context.at("/recalculServeur/depassementMad").asInt()).isEqualTo(3000);
        }).andRespond(withSuccess(deepSeekDraft(11, 8, "1000"), MediaType.APPLICATION_JSON));

        var result = model.generate("deepseek", "Forum de 200 personnes à Agadir", catalogue, new BigDecimal("15000"));
        assertThat(result.salleId()).isEqualTo(11L);
        assertThat(result.montantTotal()).isEqualByComparingTo("15000");
        assertThat(PlanningBudget.proposed(result).total()).isEqualByComparingTo("13000");
        server.verify();
    }

    @Test void conversationalLaunchBriefProducesRealContractsAndSeparatePurchases() throws Exception {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var http = builder.build();
        var model = new PlannerModel(json, "test", "", "test-deepseek", "test-openai", http, http);
        var catalogue = new PlanDraft.Catalogue(
                List.of(new PlanDraft.Room(10, "Salle A", 150, "Casablanca", new BigDecimal("8000"))),
                List.of(new PlanDraft.ProviderOption(7, "Traiteur A", "Traiteur", new BigDecimal("400"))));
        var response = new PlanDraft("Lancement", null, "Casablanca", "2027-06-10T18:00:00+01:00",
                "2027-06-10T22:00:00+01:00", 120, 120, null, false, true, 10L, null,
                List.of(new PlanDraft.Provider(7L, "Cocktail", null, new BigDecimal("3000"), null),
                        new PlanDraft.Provider(null, "Petits cadeaux", null, new BigDecimal("500"), null)),
                List.of(), List.of(new PlanDraft.ManualExpense("Badges", new BigDecimal("150")),
                        new PlanDraft.ManualExpense("Invitations imprimées", new BigDecimal("350"))));
        server.expect(requestTo("https://api.deepseek.com/chat/completions")).andExpect(request -> {
            var messages = json.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("messages");
            assertThat(messages.get(0).path("content").asText()).contains("fraisAnnexes", "ne crée");
        }).andRespond(withSuccess(deepSeekResponse(response), MediaType.APPLICATION_JSON));

        var result = model.generate("deepseek", "On lance notre appli le 10 juin 2027 de 18 h à 22 h. "
                + "Une salle pour 120 personnes, un cocktail, des invitations imprimées, des badges et des petits cadeaux.", catalogue, null);
        assertThat(result.prestataires()).extracting(PlanDraft.Provider::prestation).containsExactly("Cocktail");
        assertThat(result.fraisAnnexes()).extracting(PlanDraft.ManualExpense::libelle)
                .containsExactly("Badges", "Invitations imprimées", "Petits cadeaux");
        assertThat(result.montantTotal()).isEqualByComparingTo("13200");
        assertThat(PlanningBudget.confirmed(result).total()).isEqualByComparingTo("12000");
        assertThat(result.issues(catalogue)).isEmpty();
        server.verify();
    }

    private String deepSeekDraft(long roomId, long providerId, String estimate) throws Exception {
        var draft = new PlanDraft("Forum", null, "Agadir", null, null, 100, 200, new BigDecimal("18000"), false,
                true, roomId, BigDecimal.ONE, List.of(new PlanDraft.Provider(providerId, "Traiteur", null,
                        new BigDecimal(estimate), null)), List.of());
        return deepSeekResponse(draft);
    }

    private String deepSeekResponse(PlanDraft draft) throws Exception {
        return json.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                "message", Map.of("content", json.writeValueAsString(draft))))));
    }
}
