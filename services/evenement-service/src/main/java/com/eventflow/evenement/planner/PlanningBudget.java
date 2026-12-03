package com.eventflow.evenement.planner;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.regex.Pattern;

final class PlanningBudget {
    private static final Pattern AMOUNT = Pattern.compile(
            "(?iu)\\bbudget(?:\\s+(?:max(?:imum|imal)?|total|plafond|de))?"
                    + "(?:\\s+(?:est|fixé|fixe|limité|limite|maximum|maximal|total))*"
                    + "(?:\\s*(?:de|à|:|=))?\\s*"
                    + "([0-9]+(?:[ \\u00a0\\u202f][0-9]{3})*(?:[,.][0-9]{1,2})?)\\s*(k)?\\s*(?:MAD|DH|DHS|dirhams?)\\b");
    private static final Pattern MONEY_IN_BRIEF = Pattern.compile(
            "(?iu)(?:[0-9](?:[0-9 ,.\\u00a0\\u202f]*[0-9])?\\s*k?\\s*(?:MAD|DHS?|dirhams?|EUR|USD|euros?|dollars?|€|\\$)|"
                    + "\\b(?:budget|plafond|enveloppe)(?:\\s+(?:max(?:imum|imal)?|total|de|à|est|fixé|limité))*\\s*[:=]?\\s*[0-9])");

    private PlanningBudget() {}

    /** Extract only explicit, unambiguous MAD amounts; structured input takes precedence. */
    static BigDecimal ceiling(BigDecimal explicit, String brief) {
        if (explicit != null) return explicit;
        var matches = AMOUNT.matcher(brief);
        BigDecimal found = null;
        while (matches.find()) {
            var amount = new BigDecimal(matches.group(1).replaceAll("[ \\u00a0\\u202f]", "").replace(',', '.'));
            if (matches.group(2) != null) amount = amount.movePointRight(3);
            if (!PlanDraft.money(amount) || found != null && found.compareTo(amount) != 0) return null;
            found = amount;
        }
        return found;
    }

    static BigDecimal usableEstimate(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.compareTo(new BigDecimal("9999999999.99")) > 0) return null;
        var rounded = amount.setScale(2, RoundingMode.HALF_UP);
        return rounded.signum() > 0 ? rounded : null;
    }

    static boolean hasMoneyInBrief(String brief) {
        return MONEY_IN_BRIEF.matcher(brief).find();
    }

    record Totals(BigDecimal room, BigDecimal providers, BigDecimal manual, BigDecimal total) {}

    static Totals proposed(PlanDraft draft) { return total(draft, true); }
    static Totals confirmed(PlanDraft draft) { return total(draft, false); }

    static boolean acceptRepair(PlanDraft original, PlanDraft candidate, PlanDraft.Catalogue catalogue) {
        if (!Objects.equals(original.titre(), candidate.titre()) || !Objects.equals(original.description(), candidate.description())
                || !Objects.equals(original.lieu(), candidate.lieu())
                || !Objects.equals(original.dateDebut(), candidate.dateDebut()) || !Objects.equals(original.dateFin(), candidate.dateFin())
                || !Objects.equals(original.attendanceMin(), candidate.attendanceMin())
                || !Objects.equals(original.attendanceMax(), candidate.attendanceMax())
                || !Objects.equals(original.roomRequested(), candidate.roomRequested())
                || !original.fraisAnnexes().equals(candidate.fraisAnnexes())
                || proposed(candidate).total().compareTo(original.montantTotal()) > 0) return false;

        if (Boolean.TRUE.equals(original.roomRequested())) {
            if (!PlanDraft.money(candidate.prixSalle()) || catalogue.salles().stream().noneMatch(room ->
                    Objects.equals(candidate.salleId(), room.id()) && PlanCompletion.roomMatches(room, candidate))) return false;
        }

        var before = original.safeProviders();
        var after = candidate.safeProviders();
        if (before.size() != after.size()) return false;
        for (int i = 0; i < before.size(); i++) {
            var old = before.get(i);
            var next = after.get(i);
            if (!Objects.equals(old.prestation(), next.prestation()) || !Objects.equals(old.datePrestation(), next.datePrestation())
                    || next.prestataireId() == null || next.estimation() == null
                    || (old.estimation() != null && Objects.equals(old.prestataireId(), next.prestataireId())
                    && old.estimation().compareTo(next.estimation()) != 0)) return false;
        }
        return true;
    }

    private static Totals total(PlanDraft draft, boolean estimated) {
        var room = Boolean.TRUE.equals(draft.roomRequested()) ? positive(draft.prixSalle()) : BigDecimal.ZERO;
        var providers = draft.safeProviders().stream()
                .map(row -> positive(estimated ? usableEstimate(row.estimation()) : row.montant()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var manual = manualTotal(draft.fraisAnnexes());
        return new Totals(room, providers, manual, room.add(providers).add(manual));
    }

    static BigDecimal manualTotal(java.util.List<PlanDraft.ManualExpense> expenses) {
        return expenses.stream().map(row -> positive(row.estimation())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal positive(BigDecimal amount) {
        return amount != null && amount.signum() > 0 ? amount : BigDecimal.ZERO;
    }
}
