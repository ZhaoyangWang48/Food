CREATE TABLE cooking_tasks (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    menu_item_id BIGINT NOT NULL,
    recipe_id BIGINT NOT NULL,
    recipe_step_id BIGINT NOT NULL,
    step_order INT NOT NULL,
    dish_name VARCHAR(120) NOT NULL,
    instruction_text VARCHAR(1000) NOT NULL,
    duration_seconds INT NOT NULL,
    active_cook BOOLEAN NOT NULL,
    equipment_type VARCHAR(50) NULL,
    continuous_group VARCHAR(80) NULL,
    depends_on_orders VARCHAR(255) NOT NULL DEFAULT '',
    reminder_note VARCHAR(255) NULL,
    state VARCHAR(24) NOT NULL DEFAULT 'NOT_STARTED',
    actual_started_at DATETIME(3) NULL,
    actual_completed_at DATETIME(3) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_cooking_task_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_cooking_task_menu FOREIGN KEY (menu_item_id) REFERENCES menu_items(id),
    CONSTRAINT fk_cooking_task_recipe FOREIGN KEY (recipe_id) REFERENCES recipes(id),
    CONSTRAINT fk_cooking_task_step FOREIGN KEY (recipe_step_id) REFERENCES recipe_steps(id),
    UNIQUE KEY uk_cooking_task_step (meal_id, menu_item_id, recipe_step_id)
);

CREATE TABLE schedule_plans (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    plan_version INT NOT NULL,
    based_on_meal_version BIGINT NOT NULL,
    mode VARCHAR(24) NOT NULL,
    solver_status VARCHAR(24) NOT NULL,
    plan_state VARCHAR(24) NOT NULL,
    estimated_finish_seconds INT NULL,
    kitchen_snapshot VARCHAR(1000) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    adopted_at DATETIME(3) NULL,
    CONSTRAINT fk_schedule_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    UNIQUE KEY uk_schedule_version (meal_id, plan_version)
);

CREATE TABLE schedule_plan_tasks (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    plan_id BIGINT NOT NULL,
    cooking_task_id BIGINT NOT NULL,
    start_offset_seconds INT NOT NULL,
    end_offset_seconds INT NOT NULL,
    CONSTRAINT fk_schedule_plan_task_plan FOREIGN KEY (plan_id) REFERENCES schedule_plans(id),
    CONSTRAINT fk_schedule_plan_task_task FOREIGN KEY (cooking_task_id) REFERENCES cooking_tasks(id),
    UNIQUE KEY uk_schedule_plan_task (plan_id, cooking_task_id)
);

ALTER TABLE meals ADD COLUMN active_plan_id BIGINT NULL;
ALTER TABLE meals ADD COLUMN schedule_anchor_at DATETIME(3) NULL;
ALTER TABLE meals ADD CONSTRAINT fk_meal_active_plan FOREIGN KEY (active_plan_id) REFERENCES schedule_plans(id);
