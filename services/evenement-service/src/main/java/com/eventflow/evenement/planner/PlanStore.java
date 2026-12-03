package com.eventflow.evenement.planner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class PlanStore {
    enum State { DRAFT, APPROVED, RUNNING, BLOCKED, REVIEW_REQUIRED, COMPLETED, REJECTED }
    record Saved(UUID id, long ownerId, long revision, State state, String provider, PlanDraft draft,
                 PlanDraft.Catalogue catalogue, List<PlannerClients.Receipt> receipts, String problem) {}
    record Summary(UUID id, long revision, State state, String titre) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final RowMapper<Saved> mapper = (row, i) -> new Saved(row.getObject("id", UUID.class),
            row.getLong("owner_id"), row.getLong("revision"), State.valueOf(row.getString("state")),
            row.getString("provider"), read(row.getString("draft"), PlanDraft.class),
            read(row.getString("catalogue"), PlanDraft.Catalogue.class), receipts(row.getString("completed_steps")), row.getString("problem"));

    PlanStore(JdbcTemplate db, ObjectMapper json) { this.db = db; this.json = json; }

    Saved create(long ownerId, String provider, PlanDraft draft, PlanDraft.Catalogue catalogue) {
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO event_plans(id,owner_id,revision,state,provider,draft,catalogue,completed_steps)
                VALUES (?, ?, 1, 'DRAFT', ?, ?, ?, '[]')
                """, id, ownerId, provider, write(draft), write(catalogue));
        return get(ownerId, id);
    }

    Saved get(long ownerId, UUID id) {
        return db.query("SELECT * FROM event_plans WHERE id = ? AND owner_id = ?", mapper, id, ownerId)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan introuvable."));
    }

    List<Summary> recent(long ownerId) {
        return db.query("SELECT id, revision, state, draft FROM event_plans WHERE owner_id = ? ORDER BY updated_at DESC LIMIT 15",
                (row, i) -> new Summary(row.getObject("id", UUID.class), row.getLong("revision"),
                        State.valueOf(row.getString("state")), read(row.getString("draft"), PlanDraft.class).titre()), ownerId);
    }

    Saved transition(Saved previous, State next, PlanDraft draft, List<PlannerClients.Receipt> receipts, String problem) {
        int changed = db.update("""
                UPDATE event_plans SET revision = revision + 1, state = ?, draft = ?, completed_steps = ?, problem = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND owner_id = ? AND revision = ? AND state = ?
                """, next.name(), write(draft), write(receipts), problem, previous.id(), previous.ownerId(),
                previous.revision(), previous.state().name());
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Le plan a changé. Rechargez-le.");
        return new Saved(previous.id(), previous.ownerId(), previous.revision() + 1, next,
                previous.provider(), draft, previous.catalogue(), List.copyOf(receipts), problem);
    }

    String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot serialize plan", error); }
    }
    private <T> T read(String value, Class<T> type) {
        try { return json.readValue(value, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read plan", error); }
    }
    private List<PlannerClients.Receipt> receipts(String value) {
        try { return json.readValue(value, new TypeReference<>() {}); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read plan progress", error); }
    }
}
