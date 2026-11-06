-- Existing sessions retain the complete catalog; scope never deletes historical selections.
ALTER TABLE menu_planning_sessions ADD COLUMN recipe_scope VARCHAR(16) NOT NULL DEFAULT 'ALL';
