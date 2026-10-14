ALTER TABLE meal_participants
 ADD COLUMN notes TEXT NULL,
 ADD COLUMN hometown VARCHAR(80) NULL,
 ADD COLUMN cuisine_preferences TEXT NULL,
 ADD COLUMN flavor_preferences TEXT NULL;
-- Old meal details remain unknown. Do not rewrite history from profiles edited after import.
