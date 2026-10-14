CREATE TABLE menu_planning_sessions (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 meal_id BIGINT NOT NULL,
 create_operation_key VARCHAR(80) NOT NULL,
 create_input_hash CHAR(64) NOT NULL,
 meal_version BIGINT NOT NULL,
 version BIGINT NOT NULL DEFAULT 0,
 stage VARCHAR(24) NOT NULL DEFAULT 'SCENE',
 state_json JSON NOT NULL,
 mode VARCHAR(16) NOT NULL DEFAULT 'RULES',
 run_status VARCHAR(24) NOT NULL DEFAULT 'IDLE',
 run_id CHAR(36) NULL,
 message VARCHAR(500) NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 CONSTRAINT fk_menu_session_meal FOREIGN KEY(meal_id) REFERENCES meals(id),
 UNIQUE KEY uk_menu_session_create(meal_id,create_operation_key),
 INDEX idx_menu_session_meal(meal_id,id)
);
CREATE TABLE menu_planning_operations (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 session_id BIGINT NOT NULL,
 operation_key VARCHAR(80) NOT NULL,
 input_hash CHAR(64) NOT NULL,
 response_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 CONSTRAINT fk_menu_operation_session FOREIGN KEY(session_id) REFERENCES menu_planning_sessions(id),
 UNIQUE KEY uk_menu_operation(session_id,operation_key)
);
CREATE TABLE menu_planning_runs (
 id CHAR(36) NOT NULL PRIMARY KEY,
 session_id BIGINT NOT NULL,
 session_version BIGINT NOT NULL,
 status VARCHAR(24) NOT NULL,
 prompt_tokens INT NULL,
 completion_tokens INT NULL,
 error_code VARCHAR(80) NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 completed_at DATETIME(3) NULL,
 CONSTRAINT fk_menu_run_session FOREIGN KEY(session_id) REFERENCES menu_planning_sessions(id)
);
-- Every actual provider attempt is reserved atomically, including format-repair retries.
-- Historical drafts predate this ledger and are not fabricated into provider observations.
CREATE TABLE ai_provider_daily_usage (
 usage_day DATE NOT NULL PRIMARY KEY,
 attempts INT NOT NULL DEFAULT 0,
 prompt_tokens BIGINT NOT NULL DEFAULT 0,
 completion_tokens BIGINT NOT NULL DEFAULT 0
);
CREATE TABLE ai_provider_attempts (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 usage_day DATE NOT NULL,
 owner_type VARCHAR(32) NOT NULL,
 owner_id BIGINT NOT NULL,
 run_id VARCHAR(80) NOT NULL,
 attempt_number INT NOT NULL,
 status VARCHAR(32) NOT NULL DEFAULT 'RESERVED',
 prompt_tokens INT NULL,
 completion_tokens INT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 completed_at DATETIME(3) NULL,
 UNIQUE KEY uk_provider_attempt(owner_type,run_id,attempt_number),
 INDEX idx_provider_usage_day(usage_day)
);
