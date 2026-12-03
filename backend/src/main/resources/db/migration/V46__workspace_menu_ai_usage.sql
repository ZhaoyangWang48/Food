ALTER TABLE ai_provider_attempts
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX idx_ai_attempt_workspace_day (workspace_id, usage_day);

UPDATE ai_provider_attempts a
JOIN ai_agent_drafts d ON a.owner_type='LEGACY_DRAFT' AND a.owner_id=d.id
JOIN meals m ON m.id=d.meal_id
SET a.workspace_id=m.workspace_id;

UPDATE ai_provider_attempts a
JOIN menu_planning_sessions s ON a.owner_type='MENU_SESSION' AND a.owner_id=s.id
JOIN meals m ON m.id=s.meal_id
SET a.workspace_id=m.workspace_id;

ALTER TABLE ai_provider_daily_usage
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    DROP PRIMARY KEY, ADD PRIMARY KEY (workspace_id, usage_day);

-- Existing daily totals include every workspace. Move the attributable personal
-- attempts to their owners and retain older unattributed usage in the original workspace.
INSERT INTO ai_provider_daily_usage (workspace_id, usage_day, attempts, prompt_tokens, completion_tokens)
SELECT workspace_id, usage_day, COUNT(*), COALESCE(SUM(prompt_tokens), 0), COALESCE(SUM(completion_tokens), 0)
FROM ai_provider_attempts WHERE workspace_id<>1 GROUP BY workspace_id, usage_day;

UPDATE ai_provider_daily_usage d
JOIN (
    SELECT usage_day, COUNT(*) AS attempts, COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens,
           COALESCE(SUM(completion_tokens), 0) AS completion_tokens
    FROM ai_provider_attempts WHERE workspace_id<>1 GROUP BY usage_day
) moved ON moved.usage_day=d.usage_day
SET d.attempts=GREATEST(0,d.attempts-moved.attempts),
    d.prompt_tokens=GREATEST(0,d.prompt_tokens-moved.prompt_tokens),
    d.completion_tokens=GREATEST(0,d.completion_tokens-moved.completion_tokens)
WHERE d.workspace_id=1;
