-- Product labels are meal-scoped evidence, not universally valid catalog facts.
-- Versions are immutable: a corrected label creates a new row and leaves history intact.
CREATE TABLE food_label_versions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    ingredient_id BIGINT NOT NULL,
    product_name VARCHAR(160) NOT NULL,
    source_note VARCHAR(500) NOT NULL,
    label_text VARCHAR(2000) NOT NULL,
    completeness VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    all_uses_same_product BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_food_label_scope (id,meal_id,ingredient_id),
    CONSTRAINT fk_food_label_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_food_label_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT ck_food_label_completeness CHECK (completeness IN ('COMPLETE','PARTIAL','UNKNOWN'))
);

CREATE TABLE food_label_components (
    label_id BIGINT NOT NULL,
    concept_id BIGINT NOT NULL,
    PRIMARY KEY(label_id,concept_id),
    CONSTRAINT fk_food_label_component_label FOREIGN KEY (label_id) REFERENCES food_label_versions(id),
    CONSTRAINT fk_food_label_component_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id)
);

CREATE TABLE food_label_unresolved_components (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    label_id BIGINT NOT NULL,
    original_text VARCHAR(500) NOT NULL,
    CONSTRAINT fk_food_label_unresolved_label FOREIGN KEY (label_id) REFERENCES food_label_versions(id)
);

CREATE TABLE meal_food_label_choices (
    meal_id BIGINT NOT NULL,
    ingredient_id BIGINT NOT NULL,
    label_id BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY(meal_id,ingredient_id),
    CONSTRAINT fk_meal_food_label_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_meal_food_label_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT fk_meal_food_label_label FOREIGN KEY (label_id,meal_id,ingredient_id) REFERENCES food_label_versions(id,meal_id,ingredient_id)
);

CREATE TABLE meal_food_label_history (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    ingredient_id BIGINT NOT NULL,
    previous_label_id BIGINT NULL,
    next_label_id BIGINT NOT NULL,
    meal_version BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_meal_food_history_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_meal_food_history_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT fk_meal_food_history_previous FOREIGN KEY (previous_label_id,meal_id,ingredient_id) REFERENCES food_label_versions(id,meal_id,ingredient_id),
    CONSTRAINT fk_meal_food_history_next FOREIGN KEY (next_label_id,meal_id,ingredient_id) REFERENCES food_label_versions(id,meal_id,ingredient_id)
);

CREATE TABLE food_label_operations (
    operation_key VARCHAR(80) NOT NULL PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    request_hash CHAR(64) NOT NULL,
    response_json LONGTEXT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_food_label_operation_meal FOREIGN KEY (meal_id) REFERENCES meals(id)
);
