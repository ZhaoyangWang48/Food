CREATE TABLE person_profiles (
    id BIGINT NOT NULL AUTO_INCREMENT,
    display_name VARCHAR(80) NOT NULL,
    age_group VARCHAR(32) NOT NULL,
    hometown VARCHAR(80) NULL,
    cuisine_preferences VARCHAR(500) NOT NULL DEFAULT '',
    flavor_preferences VARCHAR(500) NOT NULL DEFAULT '',
    allergies VARCHAR(500) NOT NULL DEFAULT '',
    dietary_restrictions VARCHAR(500) NOT NULL DEFAULT '',
    notes VARCHAR(500) NULL,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE kitchen_configs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(80) NOT NULL,
    stove_burners INT NOT NULL,
    woks INT NOT NULL,
    steamers INT NOT NULL,
    rice_cookers INT NOT NULL,
    ovens INT NOT NULL,
    notes VARCHAR(500) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE ingredients (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    aliases VARCHAR(500) NOT NULL DEFAULT '',
    category VARCHAR(50) NOT NULL,
    base_unit VARCHAR(20) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ingredients_name (name)
);

CREATE TABLE recipes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    category VARCHAR(50) NOT NULL,
    cuisine VARCHAR(50) NOT NULL,
    flavor_tags VARCHAR(500) NOT NULL DEFAULT '',
    difficulty VARCHAR(32) NOT NULL,
    servings DECIMAL(8,2) NOT NULL,
    source_note VARCHAR(255) NULL,
    status VARCHAR(20) NOT NULL,
    version_number INT NOT NULL DEFAULT 1,
    record_version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE recipe_ingredients (
    id BIGINT NOT NULL AUTO_INCREMENT,
    recipe_id BIGINT NOT NULL,
    ingredient_id BIGINT NULL,
    display_name VARCHAR(120) NOT NULL,
    quantity DECIMAL(10,3) NOT NULL,
    unit VARCHAR(20) NOT NULL,
    specification VARCHAR(255) NULL,
    optional_item BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT fk_recipe_ingredients_recipe FOREIGN KEY (recipe_id) REFERENCES recipes(id),
    CONSTRAINT fk_recipe_ingredients_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id)
);

CREATE TABLE recipe_steps (
    id BIGINT NOT NULL AUTO_INCREMENT,
    recipe_id BIGINT NOT NULL,
    step_order INT NOT NULL,
    instruction_text VARCHAR(1000) NOT NULL,
    duration_seconds INT NOT NULL,
    active_cook BOOLEAN NOT NULL,
    equipment_type VARCHAR(50) NULL,
    continuous_group VARCHAR(80) NULL,
    depends_on_orders VARCHAR(255) NOT NULL DEFAULT '',
    reminder_note VARCHAR(255) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_recipe_steps_recipe FOREIGN KEY (recipe_id) REFERENCES recipes(id),
    CONSTRAINT uk_recipe_step_order UNIQUE KEY (recipe_id, step_order)
);
