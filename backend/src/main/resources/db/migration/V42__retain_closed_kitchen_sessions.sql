-- Only one collaboration can be open per meal. Keep closed rooms and their receipts.
ALTER TABLE kitchen_sessions
    ADD INDEX ix_kitchen_meal (meal_id),
    ADD COLUMN open_meal_id BIGINT GENERATED ALWAYS AS (CASE WHEN state <> 'SOLO' THEN meal_id ELSE NULL END) STORED,
    ADD UNIQUE INDEX uk_open_kitchen_meal (open_meal_id);

ALTER TABLE kitchen_sessions DROP INDEX uk_kitchen_meal;
