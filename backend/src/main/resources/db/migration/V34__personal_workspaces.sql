CREATE TABLE personal_workspaces (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NULL,
    kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    demo_slot TINYINT GENERATED ALWAYS AS (CASE WHEN kind = 'DEMO' THEN 1 ELSE NULL END) STORED,
    UNIQUE KEY uk_workspace_account (account_id),
    UNIQUE KEY uk_workspace_demo (demo_slot),
    CONSTRAINT fk_workspace_account FOREIGN KEY (account_id) REFERENCES app_accounts(id),
    CONSTRAINT ck_workspace_kind CHECK (
        (kind = 'DEMO' AND account_id IS NULL) OR (kind = 'PERSONAL' AND account_id IS NOT NULL)
    )
);
INSERT INTO personal_workspaces(id, account_id, kind) VALUES(1, NULL, 'DEMO');
INSERT INTO personal_workspaces(account_id, kind)
SELECT id, 'PERSONAL' FROM app_accounts WHERE role = 'USER' AND status IN ('ACTIVE', 'DISABLED');

ALTER TABLE meals
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_meals_workspace (workspace_id, id),
    ADD CONSTRAINT fk_meals_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE person_profiles
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_profiles_workspace (workspace_id, id),
    ADD CONSTRAINT fk_profiles_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE kitchen_configs
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_kitchens_workspace (workspace_id, id),
    ADD CONSTRAINT fk_kitchens_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE inventory_balances
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_balances_workspace (workspace_id, ingredient_id),
    ADD CONSTRAINT fk_balances_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE inventory_movements
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_movements_workspace (workspace_id, id),
    ADD CONSTRAINT fk_movements_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE inventory_lots
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD INDEX ix_lots_workspace (workspace_id, ingredient_id, id),
    ADD CONSTRAINT fk_lots_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
ALTER TABLE user_preferences
    ADD COLUMN workspace_id BIGINT NOT NULL DEFAULT 1,
    ADD UNIQUE KEY uk_preferences_workspace (workspace_id),
    ADD CONSTRAINT fk_preferences_workspace FOREIGN KEY (workspace_id) REFERENCES personal_workspaces(id);
