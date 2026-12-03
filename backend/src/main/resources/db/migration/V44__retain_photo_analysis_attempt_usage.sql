CREATE TABLE photo_analysis_attempts (
    request_id CHAR(36) NOT NULL PRIMARY KEY,
    workspace_id BIGINT NOT NULL,
    model_name VARCHAR(80) NOT NULL,
    status VARCHAR(24) NOT NULL,
    prompt_tokens INT NULL,
    completion_tokens INT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_photo_attempt_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id),
    INDEX ix_photo_attempt_workspace_day (workspace_id, created_at)
);

INSERT INTO photo_analysis_attempts(request_id, workspace_id, model_name, status, prompt_tokens, completion_tokens, created_at)
SELECT a.request_id, m.workspace_id, a.model_name, a.status, a.prompt_tokens, a.completion_tokens, a.created_at
FROM photo_analyses a JOIN meals m ON m.id=a.meal_id;
