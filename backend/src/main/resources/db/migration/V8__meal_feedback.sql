CREATE TABLE meal_dish_feedback (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    menu_item_id BIGINT NOT NULL,
    recipe_id BIGINT NOT NULL,
    recipe_version INT NOT NULL,
    satisfaction TINYINT NULL,
    difficulty_note VARCHAR(500) NULL,
    actual_minutes INT NULL,
    notes VARCHAR(500) NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_dish_feedback_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_dish_feedback_menu FOREIGN KEY (menu_item_id) REFERENCES menu_items(id),
    CONSTRAINT ck_dish_satisfaction CHECK (satisfaction IS NULL OR satisfaction BETWEEN 1 AND 5),
    CONSTRAINT ck_dish_actual_minutes CHECK (actual_minutes IS NULL OR actual_minutes > 0),
    UNIQUE KEY uk_dish_feedback_menu (menu_item_id)
);

CREATE TABLE person_recipe_feedback (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    menu_item_id BIGINT NOT NULL,
    meal_participant_id BIGINT NOT NULL,
    recipe_id BIGINT NOT NULL,
    recipe_version INT NOT NULL,
    sentiment VARCHAR(16) NOT NULL,
    reason VARCHAR(500) NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_person_feedback_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_person_feedback_menu FOREIGN KEY (menu_item_id) REFERENCES menu_items(id),
    CONSTRAINT fk_person_feedback_participant FOREIGN KEY (meal_participant_id) REFERENCES meal_participants(id),
    CONSTRAINT ck_person_sentiment CHECK (sentiment IN ('LIKE','NEUTRAL','DISLIKE')),
    UNIQUE KEY uk_person_feedback_menu_participant (menu_item_id, meal_participant_id)
);
