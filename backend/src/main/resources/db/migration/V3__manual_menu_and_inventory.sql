ALTER TABLE recipes ADD COLUMN parent_recipe_id BIGINT NULL;
ALTER TABLE recipes ADD CONSTRAINT fk_recipe_parent FOREIGN KEY (parent_recipe_id) REFERENCES recipes(id);

CREATE TABLE meals (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(120) NOT NULL,
    occasion VARCHAR(80) NOT NULL,
    serve_at DATETIME NULL,
    budget_amount DECIMAL(12,2) NULL,
    restrictions_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    start_operation_key VARCHAR(80) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_meal_start_key (start_operation_key)
);

CREATE TABLE meal_participants (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    profile_id BIGINT NULL,
    display_name VARCHAR(80) NOT NULL,
    age_group VARCHAR(32) NOT NULL,
    allergies VARCHAR(500) NOT NULL DEFAULT '',
    dietary_restrictions VARCHAR(500) NOT NULL DEFAULT '',
    CONSTRAINT fk_meal_participants_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_meal_participants_profile FOREIGN KEY (profile_id) REFERENCES person_profiles(id)
);

CREATE TABLE menu_items (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    recipe_id BIGINT NOT NULL,
    servings DECIMAL(8,2) NOT NULL,
    locked_item BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT fk_menu_items_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_menu_items_recipe FOREIGN KEY (recipe_id) REFERENCES recipes(id),
    UNIQUE KEY uk_menu_recipe (meal_id, recipe_id)
);

CREATE TABLE inventory_balances (
    ingredient_id BIGINT NOT NULL PRIMARY KEY,
    quantity DECIMAL(14,3) NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_inventory_balances_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT ck_inventory_nonnegative CHECK (quantity >= 0)
);

CREATE TABLE inventory_movements (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    ingredient_id BIGINT NOT NULL,
    delta_quantity DECIMAL(14,3) NOT NULL,
    unit VARCHAR(20) NOT NULL,
    source_type VARCHAR(32) NOT NULL,
    source_id BIGINT NULL,
    operation_key VARCHAR(80) NOT NULL,
    note VARCHAR(500) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_inventory_movements_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    UNIQUE KEY uk_inventory_operation_item (operation_key, ingredient_id)
);

CREATE TABLE purchase_batches (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    operation_key VARCHAR(80) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP NULL,
    CONSTRAINT fk_purchase_batches_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    UNIQUE KEY uk_purchase_operation (operation_key)
);

CREATE TABLE purchase_lines (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    batch_id BIGINT NOT NULL,
    ingredient_id BIGINT NOT NULL,
    requested_quantity DECIMAL(14,3) NOT NULL,
    unit VARCHAR(20) NOT NULL,
    estimated_unit_price DECIMAL(12,2) NULL,
    price_source VARCHAR(120) NULL,
    checked_item BOOLEAN NOT NULL DEFAULT FALSE,
    bought_quantity DECIMAL(14,3) NULL,
    CONSTRAINT fk_purchase_lines_batch FOREIGN KEY (batch_id) REFERENCES purchase_batches(id),
    CONSTRAINT fk_purchase_lines_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    UNIQUE KEY uk_purchase_batch_ingredient (batch_id, ingredient_id)
);
