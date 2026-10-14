INSERT INTO ingredients (name, aliases, category, base_unit) VALUES
    ('番茄', '西红柿', '蔬果', '克'),
    ('鸡蛋', '', '肉禽蛋', '个'),
    ('食用油', '', '调味料', '毫升'),
    ('食盐', '', '调味料', '克'),
    ('油麦菜', '', '蔬果', '克'),
    ('大蒜', '蒜', '蔬果', '克');

INSERT INTO kitchen_configs (name, stove_burners, woks, steamers, rice_cookers, ovens, notes)
VALUES ('默认家庭厨房', 2, 1, 1, 1, 0, '首批样例配置，可在客户端或接口中修改。');

INSERT INTO recipes (name, category, cuisine, flavor_tags, difficulty, servings, source_note, status)
VALUES ('番茄炒蛋', '热菜', '家常菜', '清淡|酸甜', '初级', 2, '项目首批结构化示例菜谱', 'DRAFT');
SET @tomato_egg_recipe = LAST_INSERT_ID();
INSERT INTO recipe_ingredients (recipe_id, ingredient_id, display_name, quantity, unit, specification, optional_item) VALUES
    (@tomato_egg_recipe, (SELECT id FROM ingredients WHERE name = '番茄'), '番茄', 300, '克', '切块', FALSE),
    (@tomato_egg_recipe, (SELECT id FROM ingredients WHERE name = '鸡蛋'), '鸡蛋', 3, '个', '打散', FALSE),
    (@tomato_egg_recipe, (SELECT id FROM ingredients WHERE name = '食用油'), '食用油', 15, '毫升', NULL, FALSE),
    (@tomato_egg_recipe, (SELECT id FROM ingredients WHERE name = '食盐'), '食盐', 2, '克', NULL, FALSE);
INSERT INTO recipe_steps (recipe_id, step_order, instruction_text, duration_seconds, active_cook, equipment_type, continuous_group, depends_on_orders, reminder_note) VALUES
    (@tomato_egg_recipe, 1, '番茄洗净切块，鸡蛋打散并加入少量盐。', 300, TRUE, NULL, NULL, '', NULL),
    (@tomato_egg_recipe, 2, '锅烧热后加入油，倒入蛋液炒至刚凝固，盛出备用。', 180, TRUE, '炒锅', '炒蛋', '1', '蛋液凝固即可盛出，避免久炒。'),
    (@tomato_egg_recipe, 3, '原锅放入番茄翻炒至出汁，加入盐调味。', 240, TRUE, '炒锅', '炒番茄', '2', '番茄变软并有汤汁。'),
    (@tomato_egg_recipe, 4, '倒回鸡蛋，快速翻匀后出锅。', 60, TRUE, '炒锅', '炒番茄', '3', '混合均匀后立即出锅。');

INSERT INTO recipes (name, category, cuisine, flavor_tags, difficulty, servings, source_note, status)
VALUES ('清炒油麦菜', '热菜', '家常菜', '清淡', '初级', 2, '项目首批结构化示例菜谱', 'DRAFT');
SET @lettuce_recipe = LAST_INSERT_ID();
INSERT INTO recipe_ingredients (recipe_id, ingredient_id, display_name, quantity, unit, specification, optional_item) VALUES
    (@lettuce_recipe, (SELECT id FROM ingredients WHERE name = '油麦菜'), '油麦菜', 350, '克', '洗净切段', FALSE),
    (@lettuce_recipe, (SELECT id FROM ingredients WHERE name = '大蒜'), '大蒜', 10, '克', '切末', FALSE),
    (@lettuce_recipe, (SELECT id FROM ingredients WHERE name = '食用油'), '食用油', 12, '毫升', NULL, FALSE),
    (@lettuce_recipe, (SELECT id FROM ingredients WHERE name = '食盐'), '食盐', 2, '克', NULL, FALSE);
INSERT INTO recipe_steps (recipe_id, step_order, instruction_text, duration_seconds, active_cook, equipment_type, continuous_group, depends_on_orders, reminder_note) VALUES
    (@lettuce_recipe, 1, '油麦菜洗净沥水，大蒜切末。', 240, TRUE, NULL, NULL, '', NULL),
    (@lettuce_recipe, 2, '炒锅烧热加油，放入蒜末爆香。', 30, TRUE, '炒锅', '快炒油麦菜', '1', '蒜末微微出香即可。'),
    (@lettuce_recipe, 3, '放入油麦菜大火快速翻炒，加入盐调味。', 120, TRUE, '炒锅', '快炒油麦菜', '2', '菜叶变软但仍保持颜色。'),
    (@lettuce_recipe, 4, '翻匀后立即装盘。', 30, TRUE, '炒锅', '快炒油麦菜', '3', NULL);
