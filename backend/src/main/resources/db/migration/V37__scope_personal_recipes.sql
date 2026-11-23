ALTER TABLE recipes
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_recipes_workspace (workspace_id, status, id),
    ADD CONSTRAINT fk_recipes_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
