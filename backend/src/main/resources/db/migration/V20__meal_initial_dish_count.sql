ALTER TABLE meals ADD COLUMN target_dish_count INT NULL;
-- Legacy meals retain their participant and menu snapshots. Confirmation is no longer a manual gate.
UPDATE meals SET restrictions_confirmed=TRUE WHERE restrictions_confirmed=FALSE;
