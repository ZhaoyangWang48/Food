ALTER TABLE meals ADD COLUMN cooking_mode VARCHAR(16) NOT NULL DEFAULT 'SOLO';

CREATE TABLE kitchen_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    state VARCHAR(24) NOT NULL DEFAULT 'LOBBY',
    invite_hash CHAR(64) NULL,
    invite_expires_epoch_millis BIGINT NULL,
    invite_failures INT NOT NULL DEFAULT 0,
    structure_revision BIGINT NOT NULL DEFAULT 0,
    revision BIGINT NOT NULL DEFAULT 0,
    proposed_plan_id BIGINT NULL,
    created_epoch_millis BIGINT NOT NULL,
    CONSTRAINT uk_kitchen_meal UNIQUE (meal_id),
    CONSTRAINT uk_kitchen_invite UNIQUE (invite_hash),
    CONSTRAINT fk_kitchen_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_kitchen_proposal FOREIGN KEY (proposed_plan_id) REFERENCES schedule_plans(id)
);

CREATE TABLE kitchen_members (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    avatar_key VARCHAR(100) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_epoch_millis BIGINT NOT NULL,
    CONSTRAINT uk_kitchen_seat UNIQUE (session_id, role),
    CONSTRAINT fk_kitchen_member_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id)
);

CREATE TABLE kitchen_device_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    secret_hash CHAR(64) NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    created_epoch_millis BIGINT NOT NULL,
    CONSTRAINT uk_kitchen_secret UNIQUE (secret_hash),
    CONSTRAINT fk_device_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_device_member FOREIGN KEY (member_id) REFERENCES kitchen_members(id)
);

CREATE TABLE kitchen_assignments (
    session_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    suggested_member_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    actual_member_id BIGINT NULL,
    PRIMARY KEY (plan_id, task_id),
    CONSTRAINT fk_assignment_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_assignment_plan FOREIGN KEY (plan_id) REFERENCES schedule_plans(id),
    CONSTRAINT fk_assignment_task FOREIGN KEY (task_id) REFERENCES cooking_tasks(id),
    CONSTRAINT fk_assignment_suggested FOREIGN KEY (suggested_member_id) REFERENCES kitchen_members(id),
    CONSTRAINT fk_assignment_member FOREIGN KEY (member_id) REFERENCES kitchen_members(id),
    CONSTRAINT fk_assignment_actual FOREIGN KEY (actual_member_id) REFERENCES kitchen_members(id)
);

CREATE TABLE kitchen_confirmations (
    session_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    structure_revision BIGINT NOT NULL,
    PRIMARY KEY (session_id, member_id),
    CONSTRAINT fk_confirmation_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_confirmation_member FOREIGN KEY (member_id) REFERENCES kitchen_members(id)
);

CREATE TABLE kitchen_handoffs (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    from_member_id BIGINT NOT NULL,
    to_member_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    structure_revision BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_epoch_millis BIGINT NOT NULL,
    resolved_epoch_millis BIGINT NULL,
    CONSTRAINT fk_handoff_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_handoff_plan FOREIGN KEY (plan_id) REFERENCES schedule_plans(id),
    CONSTRAINT fk_handoff_task FOREIGN KEY (task_id) REFERENCES cooking_tasks(id),
    CONSTRAINT fk_handoff_from FOREIGN KEY (from_member_id) REFERENCES kitchen_members(id),
    CONSTRAINT fk_handoff_to FOREIGN KEY (to_member_id) REFERENCES kitchen_members(id)
);

CREATE TABLE kitchen_operations (
    session_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    operation_key VARCHAR(80) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    receipt_json JSON NOT NULL,
    created_epoch_millis BIGINT NOT NULL,
    PRIMARY KEY (session_id, member_id, operation_key),
    CONSTRAINT fk_kitchen_operation_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_kitchen_operation_member FOREIGN KEY (member_id) REFERENCES kitchen_members(id)
);

CREATE TABLE kitchen_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    task_id BIGINT NULL,
    event_type VARCHAR(32) NOT NULL,
    detail_json JSON NULL,
    created_epoch_millis BIGINT NOT NULL,
    CONSTRAINT fk_kitchen_audit_session FOREIGN KEY (session_id) REFERENCES kitchen_sessions(id),
    CONSTRAINT fk_kitchen_audit_member FOREIGN KEY (member_id) REFERENCES kitchen_members(id),
    CONSTRAINT fk_kitchen_audit_task FOREIGN KEY (task_id) REFERENCES cooking_tasks(id)
);
