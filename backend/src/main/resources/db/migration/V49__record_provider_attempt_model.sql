ALTER TABLE ai_provider_attempts
    ADD COLUMN model_name VARCHAR(80) NULL,
    ADD INDEX idx_ai_attempt_owner (owner_type, owner_id);

UPDATE ai_provider_attempts a
JOIN ai_agent_drafts d ON a.owner_type='LEGACY_DRAFT' AND a.owner_id=d.id
SET a.model_name=d.model_name;
