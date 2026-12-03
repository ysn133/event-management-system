package com.eventflow.evenement.planner;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Component
class PlannerClients {
    private final RestClient reads, writes;
    private final String events, budget, rooms, providers;
    private final long organizerId;

    record Action(String kind, Map<String, Object> fields) {}
    record Receipt(String kind, long resourceId) {}
    record Rejection(boolean uncertain, String message) {}
    static final class StepFailure extends RuntimeException {
        final Rejection rejection;
        StepFailure(boolean uncertain, String message) { super(message); rejection = new Rejection(uncertain, message); }
    }

    @Autowired
    PlannerClients(@Value("${PLANNER_EVENT_URL:http://localhost:5001}") String events,
                   @Value("${PLANNER_BUDGET_URL:http://localhost:5004}") String budget,
                   @Value("${PLANNER_ROOMS_URL:http://localhost:5242}") String rooms,
                   @Value("${PLANNER_PROVIDERS_URL:http://localhost:5002}") String providers,
                   @Value("${PLANNER_ORGANIZER_ID:1}") long organizerId) {
        this(events, budget, rooms, providers, organizerId, http(Duration.ofSeconds(4)), http(Duration.ofSeconds(20)));
    }

    PlannerClients(String events, String budget, String rooms, String providers, long organizerId,
                   RestClient reads, RestClient writes) {
        this.events = events; this.budget = budget; this.rooms = rooms; this.providers = providers;
        this.organizerId = organizerId;
        this.reads = reads; this.writes = writes;
    }

    static RestClient http(Duration timeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory).build();
    }

    PlanDraft.Catalogue catalogue(String token) {
        try {
            var resultRooms = new ArrayList<PlanDraft.Room>();
            for (var r : get(rooms + "/api/salles", token)) {
                if (resultRooms.size() >= 60) break;
                if (r.path("id").asLong() <= 0 || !r.path("prix").isNumber()) continue;
                resultRooms.add(new PlanDraft.Room(r.path("id").asLong(), limited(r, "nom", 120),
                        r.path("capacite").asInt(), limited(r, "adresse", 120), r.path("prix").decimalValue()));
            }
            var resultProviders = new ArrayList<PlanDraft.ProviderOption>();
            for (var p : get(providers + "/api/prestataires", token)) {
                if (resultProviders.size() >= 60) break;
                if (p.path("id").asLong() <= 0 || !p.path("tarif").isNumber()) continue;
                resultProviders.add(new PlanDraft.ProviderOption(p.path("id").asLong(), limited(p, "nom", 120),
                        limited(p, "typeService", 100), p.path("tarif").decimalValue()));
            }
            return new PlanDraft.Catalogue(List.copyOf(resultRooms), List.copyOf(resultProviders));
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Les catalogues Salles et Prestataires doivent être accessibles.");
        }
    }

    List<Action> steps(PlanDraft draft) {
        var actions = new ArrayList<Action>();
        actions.add(new Action("EVENT", fields("organisateurId", organizerId, "titre", draft.titre(),
                "description", draft.description(), "lieu", draft.lieu(), "dateDebut", draft.dateDebut(),
                "dateFin", draft.dateFin(), "statut", "PLANIFIE")));
        actions.add(new Action("BUDGET", fields("montantTotal", draft.montantTotal(),
                "depassementAutorise", draft.depassementAutorise())));
        if (Boolean.TRUE.equals(draft.roomRequested())) {
            actions.add(new Action("ROOM", fields("salleId", draft.salleId(), "dateDebut", draft.dateDebut(),
                    "dateFin", draft.dateFin(), "prix", draft.prixSalle(), "attendance",
                    draft.attendanceMax() != null ? draft.attendanceMax() : draft.attendanceMin())));
        }
        for (var contract : draft.safeProviders()) {
            actions.add(new Action("PROVIDER", fields("prestataireId", contract.prestataireId(),
                    "prestation", contract.prestation(), "datePrestation", contract.datePrestation(),
                    "montant", contract.montant(), "statut", "CONFIRME")));
        }
        if (draft.expenseExecutionEnabled()) {
            for (var expense : draft.fraisAnnexes()) {
                actions.add(new Action("EXPENSE", fields("description", expense.libelle(), "montant", expense.estimation(),
                        "categorie", expense.categorie(), "dateDepense", expense.dateDepense(), "statut", "PREVUE")));
            }
        }
        return actions;
    }

    Receipt execute(UUID planId, int index, Action action, List<Receipt> completed, String token) {
        var payload = new LinkedHashMap<>(action.fields());
        if (!action.kind().equals("EVENT") && !action.kind().equals("EXPENSE")) {
            payload.put("evenementId", completed.getFirst().resourceId());
        }
        String url = switch (action.kind()) {
            case "EVENT" -> events + "/api/evenements";
            case "BUDGET" -> budget + "/api/budgets";
            case "ROOM" -> rooms + "/api/reservations";
            case "PROVIDER" -> providers + "/api/contrats-prestataire";
            case "EXPENSE" -> budget + "/api/budgets/" + completed.stream().filter(receipt -> receipt.kind().equals("BUDGET"))
                    .findFirst().orElseThrow().resourceId() + "/depenses";
            default -> throw new IllegalArgumentException("Unrecognized planning action");
        };
        if (action.kind().equals("ROOM")) {
            Object attendance = payload.remove("attendance");
            if (attendance instanceof Integer count) {
                try {
                    var room = get(rooms + "/api/salles/" + payload.get("salleId"), token);
                    if (room.path("capacite").asInt() < count) throw new StepFailure(false, "La salle ne couvre plus l’effectif prévu.");
                } catch (RestClientException error) {
                    throw new StepFailure(false, "Impossible de vérifier la capacité actuelle de la salle.");
                }
            }
            for (String key : List.of("dateDebut", "dateFin")) {
                payload.put(key, OffsetDateTime.parse((String) payload.get(key)).toInstant().toString());
            }
        }
        if (action.kind().equals("ROOM") || action.kind().equals("PROVIDER")) {
            String identity = planId + ":" + index + ":" + payload;
            payload.put("requestId", UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString());
        }
        String expenseKey = action.kind().equals("EXPENSE")
                ? UUID.nameUUIDFromBytes((planId + ":expense:" + index).getBytes(StandardCharsets.UTF_8)).toString() : null;
        try {
            var result = writes.post().uri(url).headers(h -> {
                        h.setBearerAuth(token);
                        if (expenseKey != null) h.set("Idempotency-Key", expenseKey);
                    }).contentType(MediaType.APPLICATION_JSON)
                    .body(payload).retrieve().body(JsonNode.class);
            if (result == null || result.path("id").asLong() <= 0) {
                throw new StepFailure(true, "Le service n’a pas retourné l’identifiant de la création. Vérifiez avant toute relance.");
            }
            return new Receipt(action.kind(), result.path("id").asLong());
        } catch (RestClientResponseException error) {
            int code = error.getStatusCode().value();
            JsonNode body = null;
            try { body = error.getResponseBodyAs(JsonNode.class); }
            catch (RestClientException | IllegalStateException ignored) { /* optional */ }
            if (body != null && body.path("pending").asBoolean()) {
                long pending = body.path(action.kind().equals("ROOM") ? "reservationId" : "contractId").asLong();
                throw new StepFailure(true, "Une demande est en attente dans le service source"
                        + (pending > 0 ? " (n° " + pending + ")" : "") + ". Vérifiez sa synchronisation depuis l’événement.");
            }
            if (List.of(400, 401, 403, 404, 409, 422).contains(code)) {
                String detail = body == null ? "" : limited(body, "message", 220);
                throw new StepFailure(false, "Le service a refusé cette étape (HTTP " + code + ")."
                        + (detail.isBlank() ? "" : " " + detail));
            }
            throw new StepFailure(true, "Le résultat de cette étape est incertain. Vérifiez les données avant toute relance.");
        } catch (RestClientException error) {
            throw new StepFailure(true, "La réponse du service a été perdue. Vérifiez si l’étape a abouti avant toute relance.");
        }
    }

    private JsonNode get(String url, String token) {
        JsonNode result = reads.get().uri(url).headers(h -> h.setBearerAuth(token)).retrieve().body(JsonNode.class);
        if (result == null) throw new RestClientException("Missing service response");
        return result;
    }
    private static String limited(JsonNode node, String field, int max) {
        var value = node.path(field).asText("");
        return value.length() > max ? value.substring(0, max) : value;
    }
    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }
}
