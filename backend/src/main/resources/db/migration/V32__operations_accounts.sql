CREATE TABLE app_accounts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    role VARCHAR(12) NOT NULL,
    status VARCHAR(12) NOT NULL,
    password_hash VARCHAR(110),
    invite_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin UNIQUE,
    invite_expires TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_login_at TIMESTAMP NULL
);

CREATE TABLE app_account_sessions (
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    account_id BIGINT NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    INDEX ix_account_sessions_expiry (expires_at),
    FOREIGN KEY (account_id) REFERENCES app_accounts(id)
);

CREATE TABLE ops_account_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (actor_id) REFERENCES app_accounts(id),
    FOREIGN KEY (target_id) REFERENCES app_accounts(id)
);
