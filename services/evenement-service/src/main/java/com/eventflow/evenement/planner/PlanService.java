package com.eventflow.evenement.planner;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static com.eventflow.evenement.planner.PlanStore.State.*;

@Service
class PlanService {
    private final PlannerModel model;
    private final PlannerClients clients;
    private final PlanStore store;
    private final Map<Long, Instant> nextGeneration = new HashMap<>();

    record Step(String kind, Long resourceId) {}
    record View(UUID id, long revision, PlanStore.State state, String provider, PlanDraft draft, PlanDraft.Catalogue catalogue,
                List<Step> steps, List<String> issues, String problem) {}

    PlanService(PlannerModel model, PlannerClients clients, PlanStore store) {
        this.model = model; this.clients = clients; this.store = store;
    }

    List<String> providers() { return model.availableProviders(); }
    List<PlanStore.Summary> recent(long ownerId) { return store.recent(ownerId); }
    View get(long ownerId, UUID id) { return view(store.get(ownerId, id)); }

    View generate(long ownerId, String token, String provider, String brief, BigDecimal budgetMaxMad) {
        if (!providers().contains(provider)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Ce fournisseur IA n’est pas configuré.");
        }
        throttle(ownerId);
        var catalogue = clients.catalogue(token);
        var draft = model.generate(provider, brief.strip(), catalogue, PlanningBudget.ceiling(budgetMaxMad, brief));
        return view(store.create(ownerId, provider, draft.withExpenseExecution(true), catalogue));
    }

    private synchronized void throttle(long ownerId) {
        var now = Instant.now();
        nextGeneration.values().removeIf(previous -> !previous.isAfter(now));
        if (nextGeneration.containsKey(ownerId)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Patientez quelques secondes avant de générer un autre plan.");
        }
        nextGeneration.put(ownerId, now.plusSeconds(12));
    }

    View edit(long ownerId, UUID id, long revision, PlanDraft draft) {
        var previous = current(ownerId, id, revision);
        if (!List.of(DRAFT, APPROVED, BLOCKED).contains(previous.state())) throw conflict("Ce plan ne peut plus être modifié.");
        draft = draft.withExpenseExecution(previous.draft().expenseExecutionEnabled());
        if (store.write(draft).length() > 24000 || draft.safeProviders().size() > 6
                || draft.fraisAnnexes().size() > PlanDraft.MAX_MANUAL_EXPENSES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le brouillon est trop volumineux.");
        }
        var before = clients.steps(previous.draft());
        var after = clients.steps(draft);
        for (int i = 0; i < previous.receipts().size(); i++) {
            if (after.size() <= i || !same(before.get(i), after.get(i))) {
                throw conflict("Une étape déjà exécutée ne peut plus être modifiée dans ce plan.");
            }
        }
        var state = after.size() == previous.receipts().size() ? COMPLETED : DRAFT;
        return view(store.transition(previous, state, draft, previous.receipts(), null));
    }

    View approve(long ownerId, UUID id, long revision) {
        var plan = current(ownerId, id, revision);
        if (plan.state() != DRAFT && plan.state() != BLOCKED) throw conflict("Seul un brouillon à compléter ou relancer peut être approuvé.");
        var errors = plan.draft().issues(plan.catalogue());
        if (!errors.isEmpty()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, errors.getFirst());
        return view(store.transition(plan, APPROVED, plan.draft(), plan.receipts(), null));
    }

    View reject(long ownerId, UUID id, long revision) {
        var plan = current(ownerId, id, revision);
        if (!plan.receipts().isEmpty() || !List.of(DRAFT, APPROVED, BLOCKED).contains(plan.state())) {
            throw conflict("Ce plan ne peut plus être rejeté sans vérification des actions réalisées.");
        }
        return view(store.transition(plan, REJECTED, plan.draft(), plan.receipts(), null));
    }

    View runNext(long ownerId, UUID id, long revision, String token) {
        var plan = current(ownerId, id, revision);
        if (plan.state() != APPROVED) throw conflict("Approuvez la version actuelle avant de l’exécuter.");
        return executeStep(plan, token, false);
    }

    View retryExpense(long ownerId, UUID id, long revision, String token) {
        var plan = current(ownerId, id, revision);
        if (plan.state() != REVIEW_REQUIRED) throw conflict("Aucune dépense ne nécessite de relance.");
        return executeStep(plan, token, true);
    }

    private View executeStep(PlanStore.Saved plan, String token, boolean retry) {
        var actions = clients.steps(plan.draft());
        int index = plan.receipts().size();
        if (index >= actions.size()) throw conflict("Il ne reste aucune étape.");
        var action = actions.get(index);
        if (retry && !action.kind().equals("EXPENSE")) throw conflict("Cette étape ne peut pas être relancée automatiquement.");
        // Commit the claim before sending the mutation. A second click cannot run the same step.
        var running = store.transition(plan, RUNNING, plan.draft(), plan.receipts(), null);
        PlannerClients.Receipt receipt;
        try {
            receipt = clients.execute(plan.id(), index, action, plan.receipts(), token);
        } catch (PlannerClients.StepFailure error) {
            var state = error.rejection.uncertain() ? REVIEW_REQUIRED : BLOCKED;
            return view(store.transition(running, state, plan.draft(), plan.receipts(), error.getMessage()));
        } catch (RuntimeException error) {
            return view(store.transition(running, REVIEW_REQUIRED, plan.draft(), plan.receipts(),
                    "Le résultat n’a pas pu être vérifié. Contrôlez le service avant de relancer la création."));
        }
        var receipts = new ArrayList<>(plan.receipts());
        receipts.add(receipt);
        return view(store.transition(running, receipts.size() == actions.size() ? COMPLETED : APPROVED, plan.draft(), receipts, null));
    }

    private View view(PlanStore.Saved plan) {
        var actions = clients.steps(plan.draft());
        var steps = new ArrayList<Step>();
        for (int i = 0; i < actions.size(); i++) {
            steps.add(new Step(actions.get(i).kind(), i < plan.receipts().size() ? plan.receipts().get(i).resourceId() : null));
        }
        return new View(plan.id(), plan.revision(), plan.state(), plan.provider(), plan.draft(), plan.catalogue(), steps,
                plan.draft().issues(plan.catalogue()), plan.problem());
    }

    private PlanStore.Saved current(long owner, UUID id, long revision) {
        var plan = store.get(owner, id);
        if (plan.revision() != revision) throw conflict("Le plan a changé. Rechargez-le.");
        return plan;
    }

    private static boolean same(PlannerClients.Action left, PlannerClients.Action right) {
        if (!left.kind().equals(right.kind()) || !left.fields().keySet().equals(right.fields().keySet())) return false;
        return left.fields().keySet().stream().allMatch(key -> {
            var a = left.fields().get(key);
            var b = right.fields().get(key);
            return a instanceof BigDecimal first && b instanceof BigDecimal second
                    ? first.compareTo(second) == 0 : Objects.equals(a, b);
        });
    }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
