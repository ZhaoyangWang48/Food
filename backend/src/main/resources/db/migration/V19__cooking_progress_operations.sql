-- Execution facts retain the exact recipe-step version used when the plan was created.
ALTER TABLE cooking_tasks
    ADD COLUMN short_title VARCHAR(80) NULL,
    ADD COLUMN heat_level VARCHAR(80) NULL,
    ADD COLUMN technique VARCHAR(500) NULL,
    ADD COLUMN completion_criteria VARCHAR(500) NULL,
    ADD COLUMN troubleshooting VARCHAR(500) NULL,
    ADD COLUMN safety_note VARCHAR(500) NULL,
    ADD COLUMN min_duration_seconds INT NULL,
    ADD COLUMN max_duration_seconds INT NULL,
    ADD COLUMN actual_started_epoch_millis BIGINT NULL,
    ADD COLUMN actual_completed_epoch_millis BIGINT NULL;

-- A legacy task may be enriched only from its original step, never a newer family version.
UPDATE cooking_tasks ct JOIN recipe_steps rs ON rs.id=ct.recipe_step_id
SET ct.short_title=rs.short_title, ct.heat_level=rs.heat_level,
    ct.technique=rs.technique, ct.completion_criteria=rs.completion_criteria,
    ct.troubleshooting=rs.troubleshooting, ct.safety_note=rs.safety_note,
    ct.min_duration_seconds=rs.min_duration_seconds, ct.max_duration_seconds=rs.max_duration_seconds;

CREATE TABLE cooking_operations (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    meal_id BIGINT NOT NULL,
    operation_key VARCHAR(80) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    action VARCHAR(24) NOT NULL,
    receipt_json JSON NOT NULL,
    created_epoch_millis BIGINT NOT NULL,
    CONSTRAINT fk_cooking_operation_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT uk_cooking_operation UNIQUE (meal_id, operation_key)
);
