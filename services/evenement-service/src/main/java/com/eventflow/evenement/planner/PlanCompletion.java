package com.eventflow.evenement.planner;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Fills gaps in a generated draft using catalogue facts and documented, editable defaults. */
final class PlanCompletion {
    private static final ZoneId EVENT_ZONE = ZoneId.of("Africa/Casablanca");
    private PlanCompletion() {}

    static PlanDraft fill(PlanDraft draft, PlanDraft.Catalogue catalogue, String brief, boolean fixedBudget) {
        var notes = new ArrayList<String>();
        var manual = new LinkedHashMap<String, PlanDraft.ManualExpense>();
        for (var expense : draft.fraisAnnexes()) manual.putIfAbsent(normalize(expense.libelle()), expense);
        var providers = new ArrayList<PlanDraft.Provider>();
        for (var row : draft.safeProviders()) {
            var provider = fillProvider(row, catalogue, draft.dateDebut(), notes);
            if (provider.prestataireId() != null) providers.add(provider);
            else if (!blank(provider.prestation())) {
                // A provider without a real catalogue match cannot produce an executable contract.
                var label = provider.prestation().strip();
                manual.putIfAbsent(normalize(label), new PlanDraft.ManualExpense(label.length() > 255 ? label.substring(0, 255) : label,
                        provider.estimation()));
            }
        }
        var defaultDate = expenseDate(draft.dateDebut());
        var manualExpenses = manual.values().stream().limit(PlanDraft.MAX_MANUAL_EXPENSES)
                .map(expense -> new PlanDraft.ManualExpense(expense.libelle(), expense.estimation(),
                        blank(expense.categorie()) || expense.categorie().length() > 100 ? "Autre" : expense.categorie().strip(),
                        PlanDraft.validExpenseDate(expense.dateDepense()) ? expense.dateDepense() : defaultDate)).toList();
        if (manual.size() > manualExpenses.size()) notes.add("Des frais supplémentaires sont à regrouper et à vérifier.");
        var manualTotal = PlanningBudget.manualTotal(manualExpenses);
        var providerTotal = providers.stream().map(PlanDraft.Provider::estimation).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var room = Boolean.TRUE.equals(draft.roomRequested()) ? chooseRoom(draft, catalogue, providerTotal.add(manualTotal)) : null;
        var location = draft.lieu();
        if (room != null) {
            if (!Objects.equals(room.id(), draft.salleId())) {
                notes.add("Salle proposée depuis le catalogue : " + room.nom() + ". Le créneau reste à vérifier.");
            }
            if (blank(location)) location = room.adresse();
        }
        var budget = draft.montantTotal();
        var estimatedTotal = providerTotal.add(manualTotal).add(room == null ? BigDecimal.ZERO : room.tarif());
        if (!fixedBudget && !PlanningBudget.hasMoneyInBrief(brief) && estimatedTotal.signum() > 0
                && (!PlanDraft.money(budget) || budget.compareTo(estimatedTotal) < 0)) {
            budget = estimatedTotal.multiply(new BigDecimal("1.10")).setScale(2, RoundingMode.CEILING);
            notes.add("Budget proposé : coûts identifiés + 10 % de marge. Les coûts encore inconnus ne sont pas inclus.");
        }
        notes.addAll(draft.safeNotes());
        return new PlanDraft(draft.titre(), draft.description(), location, draft.dateDebut(), draft.dateFin(),
                draft.attendanceMin(), draft.attendanceMax(), budget, draft.depassementAutorise(), draft.roomRequested(),
                room == null ? null : room.id(), room == null ? null : room.tarif(), List.copyOf(providers),
                notes.stream().limit(12).toList(), manualExpenses);
    }

    static boolean roomMatches(PlanDraft.Room room, PlanDraft draft) {
        var capacity = draft.attendanceMax() != null ? draft.attendanceMax() : draft.attendanceMin();
        if (!PlanDraft.money(room.tarif()) || (capacity != null && room.capacite() < capacity)) return false;
        String location = normalize(draft.lieu()).replaceFirst(" maroc$", "");
        return location.isEmpty() || containsPhrase(normalize(room.adresse()), location)
                || containsPhrase(location, normalize(room.adresse())) || containsPhrase(normalize(room.nom()), location);
    }

    private static PlanDraft.Room chooseRoom(PlanDraft draft, PlanDraft.Catalogue catalogue, BigDecimal otherCosts) {
        var suitable = catalogue.salles().stream().filter(room -> roomMatches(room, draft)).toList();
        var selected = suitable.stream().filter(room -> Objects.equals(room.id(), draft.salleId())).findFirst().orElse(null);
        var cheapest = suitable.stream().min(Comparator.comparing(PlanDraft.Room::tarif).thenComparingLong(PlanDraft.Room::id)).orElse(null);
        if (selected == null) return cheapest;
        var budget = draft.montantTotal();
        if (PlanDraft.money(budget) && selected.tarif().add(otherCosts).compareTo(budget) > 0
                && cheapest.tarif().add(otherCosts).compareTo(budget) <= 0) return cheapest;
        return selected;
    }

    private static PlanDraft.Provider fillProvider(PlanDraft.Provider row, PlanDraft.Catalogue catalogue,
            String eventStart, List<String> notes) {
        var option = catalogue.prestataires().stream().filter(p -> Objects.equals(p.id(), row.prestataireId())).findFirst().orElse(null);
        if (option == null && !blank(row.prestation())) {
            var service = normalize(row.prestation());
            option = catalogue.prestataires().stream().filter(p -> containsPhrase(service, normalize(p.typeService()))
                    || containsPhrase(service, normalize(p.nom()))).min(Comparator.comparingLong(PlanDraft.ProviderOption::id)).orElse(null);
        }
        var estimate = row.estimation();
        if (option != null && (estimate == null || row.prestataireId() == null)) {
            estimate = PlanningBudget.usableEstimate(option.tarif());
            if (estimate != null) notes.add(option.nom() + " : montant indicatif repris du catalogue, à vérifier avec le prestataire.");
        }
        return new PlanDraft.Provider(option == null ? null : option.id(),
                blank(row.prestation()) && option != null ? option.typeService() : row.prestation(),
                blank(row.datePrestation()) ? eventStart : row.datePrestation(), estimate, option == null ? null : estimate);
    }

    private static boolean containsPhrase(String text, String phrase) {
        return !phrase.isEmpty() && (" " + text + " ").contains(" " + phrase + " ");
    }

    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.toLowerCase(java.util.Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static String expenseDate(String eventStart) {
        if (eventStart == null) return null;
        try { return OffsetDateTime.parse(eventStart).atZoneSameInstant(EVENT_ZONE).toLocalDate().toString(); }
        catch (DateTimeParseException ignored) { return null; }
    }
}
