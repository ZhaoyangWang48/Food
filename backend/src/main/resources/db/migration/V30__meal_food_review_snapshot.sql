-- Immutable evidence for the last pre-cooking review. Existing completed meals have no
-- trustworthy historical record and must not be backfilled with today's conclusion.
CREATE TABLE meal_food_review_snapshots (
    meal_id BIGINT NOT NULL PRIMARY KEY,
    meal_version BIGINT NOT NULL,
    catalog_version BIGINT NOT NULL,
    evaluation_json LONGTEXT NOT NULL,
    evidence_json LONGTEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_meal_food_review_meal FOREIGN KEY (meal_id) REFERENCES meals(id)
);
