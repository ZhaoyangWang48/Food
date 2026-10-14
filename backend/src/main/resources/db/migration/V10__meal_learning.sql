ALTER TABLE meals ADD COLUMN copied_from_meal_id BIGINT NULL;
ALTER TABLE meals ADD CONSTRAINT fk_meal_copy_source FOREIGN KEY (copied_from_meal_id) REFERENCES meals(id);

CREATE INDEX idx_dish_feedback_recipe ON meal_dish_feedback(recipe_id, actual_minutes);
CREATE INDEX idx_person_feedback_profile ON meal_participants(profile_id, meal_id);
