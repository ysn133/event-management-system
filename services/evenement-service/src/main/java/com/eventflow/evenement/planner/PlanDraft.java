package com.eventflow.evenement.planner;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

public record PlanDraft(
        String titre, String description, String lieu, String dateDebut, String dateFin,
        Integer attendanceMin, Integer attendanceMax, BigDecimal montantTotal, Boolean depassementAutorise,
        Boolean roomRequested, Long salleId, BigDecimal prixSalle, List<Provider> prestataires, List<String> remarques,
        List<ManualExpense> fraisAnnexes, boolean expenseExecutionEnabled
) {
    static final int MAX_MANUAL_EXPENSES = 12;

    public PlanDraft {
        // Older saved plans do not have this field.
        fraisAnnexes = fraisAnnexes == null ? List.of() : fraisAnnexes.stream().filter(java.util.Objects::nonNull).toList();
    }

    PlanDraft(String titre, String description, String lieu, String dateDebut, String dateFin,
            Integer attendanceMin, Integer attendanceMax, BigDecimal montantTotal, Boolean depassementAutorise,
            Boolean roomRequested, Long salleId, BigDecimal prixSalle, List<Provider> prestataires, List<String> remarques) {
        this(titre, description, lieu, dateDebut, dateFin, attendanceMin, attendanceMax, montantTotal,
                depassementAutorise, roomRequested, salleId, prixSalle, prestataires, remarques, List.of(), false);
    }

    PlanDraft(String titre, String description, String lieu, String dateDebut, String dateFin,
            Integer attendanceMin, Integer attendanceMax, BigDecimal montantTotal, Boolean depassementAutorise,
            Boolean roomRequested, Long salleId, BigDecimal prixSalle, List<Provider> prestataires, List<String> remarques,
            List<ManualExpense> fraisAnnexes) {
        this(titre, description, lieu, dateDebut, dateFin, attendanceMin, attendanceMax, montantTotal,
                depassementAutorise, roomRequested, salleId, prixSalle, prestataires, remarques, fraisAnnexes, false);
    }

    PlanDraft withExpenseExecution(boolean enabled) {
        return new PlanDraft(titre, description, lieu, dateDebut, dateFin, attendanceMin, attendanceMax, montantTotal,
                depassementAutorise, roomRequested, salleId, prixSalle, prestataires, remarques, fraisAnnexes, enabled);
    }

    public record Provider(Long prestataireId, String prestation, String datePrestation, BigDecimal estimation, BigDecimal montant) {}
    public record ManualExpense(String libelle, BigDecimal estimation, String categorie, String dateDepense) {
        ManualExpense(String libelle, BigDecimal estimation) { this(libelle, estimation, null, null); }
    }
    public record Room(long id, String nom, int capacite, String adresse, BigDecimal tarif) {}
    public record ProviderOption(long id, String nom, String typeService, BigDecimal tarif) {}
    public record Catalogue(List<Room> salles, List<ProviderOption> prestataires) {}

    PlanDraft sanitizedModelDraft(Catalogue catalogue, BigDecimal ceiling) {
        Room room = salleId == null ? null : catalogue.salles().stream().filter(r -> r.id() == salleId).findFirst().orElse(null);
        boolean requestRoom = Boolean.TRUE.equals(roomRequested) || salleId != null;
        List<Provider> proposals = safeProviders().stream().limit(6).map(p -> new Provider(
                p.prestataireId() != null && catalogue.prestataires().stream().anyMatch(o -> o.id() == p.prestataireId())
                        ? p.prestataireId() : null, p.prestation(), p.datePrestation(), PlanningBudget.usableEstimate(p.estimation()), null)).toList();
        return new PlanDraft(titre, description, lieu, dateDebut, dateFin, attendanceMin, attendanceMax,
                ceiling != null ? ceiling : montantTotal, false, requestRoom, room == null ? null : room.id(), room == null ? null : room.tarif(),
                proposals, safeNotes().stream().limit(8).toList(), fraisAnnexes.stream()
                        .filter(e -> !blank(e.libelle()) && !tooLong(e.libelle(), 255)).limit(MAX_MANUAL_EXPENSES)
                        .map(e -> new ManualExpense(e.libelle().strip(), PlanningBudget.usableEstimate(e.estimation()),
                                e.categorie(), e.dateDepense())).toList());
    }

    PlanDraft withBudgetWarning() {
        var total = PlanningBudget.proposed(this);
        if (!money(montantTotal) || total.total().compareTo(montantTotal) <= 0) return this;
        var notes = new ArrayList<String>();
        notes.add(overspendMessage(total));
        notes.addAll(safeNotes().stream().limit(7).toList());
        return new PlanDraft(titre, description, lieu, dateDebut, dateFin, attendanceMin, attendanceMax,
                montantTotal, depassementAutorise, roomRequested, salleId, prixSalle, prestataires, List.copyOf(notes),
                fraisAnnexes, expenseExecutionEnabled);
    }

    private String overspendMessage(PlanningBudget.Totals total) {
        return "Budget insuffisant : salle " + mad(total.room()) + " + prestataires " + mad(total.providers())
                + (total.manual().signum() == 0 ? "" : (expenseExecutionEnabled ? " + dépenses prévues " : " + frais à saisir ") + mad(total.manual()))
                + " = " + mad(total.total()) + ", soit " + mad(total.total().subtract(montantTotal))
                + " au-dessus de " + mad(montantTotal) + ". Choisissez une option moins coûteuse ou confirmez les vrais devis.";
    }

    private static String mad(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString() + " MAD";
    }

    List<Provider> safeProviders() { return prestataires == null ? List.of() : prestataires.stream().filter(java.util.Objects::nonNull).toList(); }
    List<String> safeNotes() { return remarques == null ? List.of() : remarques.stream().filter(java.util.Objects::nonNull).toList(); }

    List<String> issues(Catalogue catalogue) {
        var errors = new ArrayList<String>();
        if (blank(titre) || tooLong(titre, 200)) errors.add("Renseignez un titre (200 caractères maximum).");
        if (tooLong(description, 2500) || tooLong(lieu, 255)) errors.add("La description ou le lieu est trop long.");
        var start = date(dateDebut);
        var end = date(dateFin);
        if (start == null || end == null || !end.isAfter(start)) errors.add("Renseignez une période valide pour l’événement.");
        if ((attendanceMin != null && attendanceMin < 1) || (attendanceMax != null && attendanceMax < 1)
                || (attendanceMin != null && attendanceMax != null && attendanceMax < attendanceMin)) {
            errors.add("La fourchette de participants est invalide.");
        }
        if (!money(montantTotal)) errors.add("Aucun budget exploitable : indiquez un plafond ou complétez les coûts à estimer.");
        if (depassementAutorise == null) errors.add("Indiquez si le dépassement est autorisé.");
        if (Boolean.TRUE.equals(roomRequested)) {
            var room = catalogue.salles().stream().filter(r -> salleId != null && r.id() == salleId).findFirst();
            Integer capacity = attendanceMax != null ? attendanceMax : attendanceMin;
            if (room.isEmpty()) {
                if (catalogue.salles().stream().noneMatch(option -> PlanCompletion.roomMatches(option, this))) {
                    var location = blank(lieu) ? "" : " pour « " + lieu + " »";
                    var count = capacity == null ? "" : " et " + capacity + " participants";
                    errors.add("Aucune salle compatible dans le catalogue" + location + count + ". Adaptez le lieu ou l’effectif, ou ajoutez une salle.");
                } else errors.add("Choisissez une salle dans le catalogue.");
            } else {
                if (capacity != null && room.get().capacite() < capacity) errors.add("La salle ne couvre pas l’effectif prévu.");
                if (!money(prixSalle)) errors.add("Renseignez le prix de la réservation choisie.");
            }
        }
        if (safeProviders().size() > 6) errors.add("Ce plan peut contenir au maximum six contrats.");
        for (int i = 0; i < safeProviders().size(); i++) {
            var provider = safeProviders().get(i);
            String prefix = "Contrat " + (i + 1) + " : ";
            if (provider.prestataireId() == null || catalogue.prestataires().stream().noneMatch(p -> p.id() == provider.prestataireId())) {
                errors.add(prefix + "choisissez un prestataire du catalogue.");
            }
            if (blank(provider.prestation()) || tooLong(provider.prestation(), 255) || date(provider.datePrestation()) == null) {
                errors.add(prefix + "renseignez une prestation et sa date.");
            }
            if (!money(provider.montant()) || provider.montant().compareTo(new BigDecimal("9999999999.99")) > 0) {
                errors.add(prefix + "confirmez le prix convenu.");
            }
        }
        if (fraisAnnexes.size() > MAX_MANUAL_EXPENSES) errors.add("Réunissez les frais à saisir en douze postes au maximum.");
        if (fraisAnnexes.stream().anyMatch(e -> blank(e.libelle()) || tooLong(e.libelle(), 255)
                || (e.estimation() != null && !money(e.estimation())))) {
            errors.add("Vérifiez les intitulés et les montants estimés des frais à saisir.");
        }
        if (expenseExecutionEnabled) {
            for (int i = 0; i < fraisAnnexes.size(); i++) {
                var expense = fraisAnnexes.get(i);
                var prefix = "Dépense prévue " + (i + 1) + " : ";
                if (expense.estimation() == null) errors.add(prefix + "renseignez le montant ou retirez ce poste avant l’approbation.");
                if (blank(expense.categorie()) || tooLong(expense.categorie(), 100) || !validExpenseDate(expense.dateDepense())) {
                    errors.add(prefix + "renseignez une catégorie et une date valides.");
                }
            }
        }
        if (money(montantTotal) && !Boolean.TRUE.equals(depassementAutorise)) {
            var total = PlanningBudget.confirmed(this);
            if (total.total().compareTo(montantTotal) > 0) errors.add(overspendMessage(total));
        }
        return List.copyOf(errors);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static boolean tooLong(String value, int max) { return value != null && value.length() > max; }
    static boolean money(BigDecimal value) {
        return value != null && value.signum() > 0
                && value.stripTrailingZeros().scale() <= 2 && value.compareTo(new BigDecimal("9999999999999999.99")) <= 0;
    }
    private static OffsetDateTime date(String value) {
        if (value == null) return null;
        try { return OffsetDateTime.parse(value); } catch (DateTimeParseException ignored) { return null; }
    }
    static boolean validExpenseDate(String value) {
        if (value == null || value.length() != 10) return false;
        try { return LocalDate.parse(value).getYear() > 0; }
        catch (DateTimeParseException ignored) { return false; }
    }
}
