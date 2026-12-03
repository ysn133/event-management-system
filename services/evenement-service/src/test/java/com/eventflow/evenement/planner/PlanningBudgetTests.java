package com.eventflow.evenement.planner;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanningBudgetTests {
    private static final BigDecimal CEILING = new BigDecimal("25000");
    private static final PlanDraft.Catalogue CATALOGUE = new PlanDraft.Catalogue(
            List.of(new PlanDraft.Room(10, "Salle A", 200, "Agadir", new BigDecimal("14000")),
                    new PlanDraft.Room(11, "Salle B", 200, "Agadir", new BigDecimal("9000")),
                    new PlanDraft.Room(12, "Salle C", 40, "Agadir", new BigDecimal("3000"))),
            List.of(new PlanDraft.ProviderOption(7, "Traiteur A", "Restauration", new BigDecimal("400")),
                    new PlanDraft.ProviderOption(8, "Son A", "Sonorisation", new BigDecimal("200"))));

    @Test void readsAnExplicitMadCeilingWithoutGuessingAmbiguousAmounts() {
        assertThat(PlanningBudget.ceiling(null, "Budget de 25 000 MAD pour 200 invités.")).isEqualByComparingTo("25000");
        assertThat(PlanningBudget.ceiling(null, "Le budget est limité à 25,5k DH.")).isEqualByComparingTo("25500");
        assertThat(PlanningBudget.ceiling(null, "Budget max : 25 000 MAD.")).isEqualByComparingTo("25000");
        assertThat(PlanningBudget.ceiling(null, "Budget de 20 000 MAD ou budget de 25 000 MAD.")).isNull();
        assertThat(PlanningBudget.ceiling(null, "200 invités et une salle à 14 000 MAD.")).isNull();
        assertThat(PlanningBudget.ceiling(CEILING, "Budget de 30 000 MAD.")).isEqualByComparingTo(CEILING);
    }

    @Test void usesCataloguePriceAndCountsAllProviderEstimates() {
        var draft = modelDraft(10L, standard()).sanitizedModelDraft(CATALOGUE, CEILING);
        assertThat(draft.prixSalle()).isEqualByComparingTo("14000");
        assertThat(draft.montantTotal()).isEqualByComparingTo(CEILING);
        assertThat(PlanningBudget.proposed(draft).total()).isEqualByComparingTo("27300");
        assertThat(draft.withBudgetWarning().remarques().getFirst()).contains("14000 MAD", "13300 MAD", "27300 MAD", "2300 MAD");
        assertThat(draft.depassementAutorise()).isFalse();
    }

    @Test void acceptsACheaperSuitableRoomButNotADroppedContractOrInventedDiscount() {
        var original = modelDraft(10L, standard()).sanitizedModelDraft(CATALOGUE, CEILING);
        assertThat(accept(original, 11L, standard())).isTrue();
        assertThat(accept(original, 12L, standard())).isFalse();
        assertThat(accept(original, 11L, List.of(standard().getFirst()))).isFalse();
        assertThat(accept(original, 11L, List.of(provider(7, "Traiteur", "1"), standard().getLast()))).isFalse();
    }

    @Test void confirmedOverrunStillBlocksApprovalAndShowsItsBreakdown() {
        var draft = modelDraft(10L, standard()).sanitizedModelDraft(CATALOGUE, CEILING);
        var reviewed = new PlanDraft(draft.titre(), draft.description(), draft.lieu(), draft.dateDebut(), draft.dateFin(),
                draft.attendanceMin(), draft.attendanceMax(), draft.montantTotal(), false, true, 10L, draft.prixSalle(),
                draft.safeProviders().stream().map(p -> new PlanDraft.Provider(p.prestataireId(), p.prestation(),
                        p.datePrestation(), p.estimation(), p.estimation())).toList(), List.of());
        assertThat(reviewed.issues(CATALOGUE)).singleElement().asString().contains("Budget insuffisant", "2300 MAD");
    }

    private static boolean accept(PlanDraft original, long room, List<PlanDraft.Provider> providers) {
        return PlanningBudget.acceptRepair(original, modelDraft(room, providers).sanitizedModelDraft(CATALOGUE, CEILING), CATALOGUE);
    }

    private static PlanDraft modelDraft(Long room, List<PlanDraft.Provider> providers) {
        return new PlanDraft("Forum", "Forum technique", "Agadir", "2027-01-24T09:00:00+01:00", "2027-01-24T17:00:00+01:00",
                100, 200, new BigDecimal("30000"), true, true, room, BigDecimal.ONE, providers, List.of());
    }

    private static List<PlanDraft.Provider> standard() {
        return List.of(provider(7, "Traiteur", "8500"), provider(8, "Sonorisation", "4800"));
    }

    private static PlanDraft.Provider provider(long id, String label, String estimate) {
        return new PlanDraft.Provider(id, label, "2027-01-24T09:00:00+01:00", new BigDecimal(estimate), null);
    }
}
