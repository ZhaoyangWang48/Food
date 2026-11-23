ALTER TABLE profile_template_copies
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    DROP PRIMARY KEY,
    ADD PRIMARY KEY (workspace_id, operation_key),
    ADD CONSTRAINT fk_template_copy_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
