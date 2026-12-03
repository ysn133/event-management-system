CREATE TABLE IF NOT EXISTS event_plans (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    state VARCHAR(24) NOT NULL,
    provider VARCHAR(16) NOT NULL,
    draft TEXT NOT NULL,
    catalogue TEXT NOT NULL,
    completed_steps TEXT NOT NULL,
    problem TEXT,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_event_plans_owner ON event_plans(owner_id, updated_at DESC);
