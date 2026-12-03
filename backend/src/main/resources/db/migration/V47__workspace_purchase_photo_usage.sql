ALTER TABLE purchase_photo_daily_usage
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 0,
    DROP PRIMARY KEY, ADD PRIMARY KEY (workspace_id, usage_day);

-- V33 kept a daily count without meal or item identifiers. Preserve those totals in
-- workspace 0. Existing workspaces inherit today's already-spent calls at cutover.
INSERT INTO purchase_photo_daily_usage(workspace_id, usage_day, requests)
SELECT w.id, old.usage_day, old.requests FROM personal_workspaces w
CROSS JOIN purchase_photo_daily_usage old
WHERE old.workspace_id=0 AND old.usage_day=CURRENT_DATE();
