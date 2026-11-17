-- Existing recipes keep all ingredients in use; exclusion requires an explicit saved recipe version.
ALTER TABLE recipe_ingredients ADD COLUMN used_in_recipe BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE recipe_ingredients ADD CONSTRAINT ck_recipe_ingredient_usage CHECK (used_in_recipe = TRUE OR optional_item = TRUE);
