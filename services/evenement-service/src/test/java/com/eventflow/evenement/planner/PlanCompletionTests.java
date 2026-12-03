package com.eventflow.evenement.planner;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanCompletionTests {
    private static final String START = "2027-02-18T09:00:00+00:00";
    private static final PlanDraft.Catalogue CATALOGUE = new PlanDraft.Catalogue(List.of(
            new PlanDraft.Room(1, "Grande salle", 200, "Avenue A, Salé", new BigDecimal("14000")),
            new PlanDraft.Room(2, "Salle économique", 150, "Avenue B, Salé", new BigDecimal("9000")),
            new PlanDraft.Room(3, "Petite salle", 100, "Avenue C, Salé", new BigDecimal("3000")),
            new PlanDraft.Room(4, "Salle D", 250, "Avenue D, Rabat", new BigDecimal("1000"))),
            List.of(new PlanDraft.ProviderOption(7, "SecurePro", "Sécurité", new BigDecimal("2200"))));

    @Test void completesMissingRoomBudgetAndContractFromTheCatalogue() {
        var completed = fill(draft("Sale", null, null), "Forum à Salé. Propose un budget pour 150 personnes.");
        assertThat(completed.salleId()).isEqualTo(2L);
        assertThat(completed.prixSalle()).isEqualByComparingTo("9000");
        assertThat(completed.montantTotal()).isEqualByComparingTo("12320");
        assertThat(completed.safeProviders()).singleElement().satisfies(row -> {
            assertThat(row.prestataireId()).isEqualTo(7L);
            assertThat(row.datePrestation()).isEqualTo(START);
            assertThat(row.montant()).isEqualByComparingTo("2200");
        });
        assertThat(completed.issues(CATALOGUE)).isEmpty();
    }

    @Test void substitutesASuitableRoomWhenTheModelChoiceWouldExceedTheCap() {
        var completed = fill(draft("Salé", 1L, new BigDecimal("12000")), "Budget max : 12 000 MAD");
        assertThat(completed.salleId()).isEqualTo(2L);
        assertThat(completed.montantTotal()).isEqualByComparingTo("12000");
        assertThat(completed.issues(CATALOGUE)).isEmpty();
    }

    @Test void neverSwitchesCitiesToHideAMissingRoomAndDoesNotInventAConflictingBudget() {
        var completed = fill(draft("Agadir", 1L, null), "Budget de 12000 MAD ou budget de 15000 MAD.");
        assertThat(completed.salleId()).isNull();
        assertThat(completed.prixSalle()).isNull();
        assertThat(completed.montantTotal()).isNull();
        assertThat(completed.issues(CATALOGUE)).anyMatch(problem -> problem.startsWith("Aucune salle compatible")
                && problem.contains("Agadir") && problem.contains("150 participants"));
        assertThat(completed.issues(CATALOGUE)).noneMatch(problem -> problem.contains("prix de la réservation"));
    }

    @Test void usesACatalogueLocationIfTheBriefLeavesItOpen() {
        var completed = fill(draft(null, null, null), "Choisis une salle dans la ville de ton choix.");
        assertThat(completed.salleId()).isEqualTo(4L);
        assertThat(completed.lieu()).isEqualTo("Avenue D, Rabat");
        assertThat(completed.issues(CATALOGUE)).isEmpty();
    }

    @Test void extraPurchasesCountAgainstAnExplicitCeilingWithoutCreatingContracts() {
        var draft = new PlanDraft("Forum", null, "Salé", START, "2027-02-18T17:00:00+00:00",
                100, 150, new BigDecimal("9500"), false, true, 2L, null, List.of(),
                List.of(), List.of(new PlanDraft.ManualExpense("Badges et impressions", new BigDecimal("700"))));
        var completed = fill(draft, "Budget de 9500 MAD");
        assertThat(completed.prestataires()).isEmpty();
        assertThat(completed.montantTotal()).isEqualByComparingTo("9500");
        assertThat(completed.issues(CATALOGUE)).singleElement().asString().contains("frais à saisir 700 MAD", "200 MAD");
    }

    private static PlanDraft fill(PlanDraft draft, String brief) {
        var ceiling = PlanningBudget.ceiling(null, brief);
        return PlanCompletion.fill(draft.sanitizedModelDraft(CATALOGUE, ceiling), CATALOGUE, brief, ceiling != null);
    }

    private static PlanDraft draft(String city, Long room, BigDecimal budget) {
        return new PlanDraft("Forum", null, city, START, "2027-02-18T17:00:00+00:00", 100, 150,
                budget, false, true, room, null,
                List.of(new PlanDraft.Provider(null, "Deux agents de sécurité", null, null, null)), List.of());
    }
}
