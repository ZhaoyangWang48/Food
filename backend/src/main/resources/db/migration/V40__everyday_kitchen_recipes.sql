-- Public, two-serving recipes. Ingredients reuse the existing catalog IDs and base units.

-- 南瓜小米粥
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('南瓜小米粥', '主食', '家常', '清甜', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.pumpkin_millet');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '南瓜' AS name, 160 AS quantity
    UNION ALL SELECT '小米', 70
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '处理南瓜', '南瓜去皮去籽，切成一厘米见方的小块。', 180, 1, NULL, ''),
    (@dish, 2, '淘洗入锅', '淘洗小米，与南瓜和约七百毫升水一起放入电饭煲。', 90, 1, NULL, '1'),
    (@dish, 3, '煮粥', '启动煮粥程序，待小米开花、南瓜柔软后搅匀。按实际程序调整时间。', 2400, 0, '电饭煲', '2');

-- 姜香蒸南瓜
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('姜香蒸南瓜', '蒸菜', '家常', '清淡', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.ginger_pumpkin');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '南瓜' AS name, 300 AS quantity
    UNION ALL SELECT '生姜', 6
    UNION ALL SELECT '香油', 3
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '切块摆盘', '南瓜洗净切小块，生姜切细丝，铺在耐热盘内。', 180, 1, NULL, ''),
    (@dish, 2, '蒸至软糯', '水开后放入蒸锅，蒸至竹签能穿透南瓜。', 900, 0, '蒸锅', '1'),
    (@dish, 3, '装盘', '小心取盘，淋香油拌匀。', 30, 1, NULL, '2');

-- 花生拌黄瓜
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('花生拌黄瓜', '凉菜', '家常', '酸香', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.cucumber_peanut');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '黄瓜' AS name, 240 AS quantity
    UNION ALL SELECT '花生', 30
    UNION ALL SELECT '香醋', 10
    UNION ALL SELECT '生抽', 6
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '焙熟花生', '花生放干炒锅小火翻动，熟透后摊凉。', 360, 1, '炒锅', ''),
    (@dish, 2, '拍切黄瓜', '洗净黄瓜，拍松切段，放入干净的拌菜碗。', 90, 1, NULL, '1'),
    (@dish, 3, '拌菜', '撒上花生，加入香醋和生抽，拌匀后装盘。', 45, 1, NULL, '2');

-- 番茄豆腐汤
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('番茄豆腐汤', '汤品', '家常', '酸鲜', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.tomato_tofu_soup');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '番茄' AS name, 220 AS quantity
    UNION ALL SELECT '豆腐', 200
    UNION ALL SELECT '食用油', 6
    UNION ALL SELECT '食盐', 2
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '备料', '番茄洗净切块，豆腐切成两厘米的小方块。', 120, 1, NULL, ''),
    (@dish, 2, '炒软番茄', '锅中热油，炒番茄至软烂出汁。', 150, 1, '炒锅', '1'),
    (@dish, 3, '煮汤', '加入约五百毫升水和豆腐，煮沸后调小火，煮至豆腐热透。', 360, 0, '炉灶', '2'),
    (@dish, 4, '调味', '加盐调味，轻推豆腐后盛入汤碗。', 30, 1, NULL, '3');

-- 青椒炒鸡蛋
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('青椒炒鸡蛋', '热菜', '家常', '鲜香', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.pepper_egg');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '青椒' AS name, 160 AS quantity
    UNION ALL SELECT '鸡蛋', 3
    UNION ALL SELECT '食用油', 10
    UNION ALL SELECT '食盐', 2
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '准备青椒与蛋液', '青椒洗净去籽切丝，鸡蛋磕入碗中加盐打散。', 120, 1, NULL, ''),
    (@dish, 2, '炒熟鸡蛋', '热油倒入蛋液，翻炒至刚凝固后盛出。', 90, 1, '炒锅', '1'),
    (@dish, 3, '合炒装盘', '炒软青椒，倒回鸡蛋，炒至蛋液完全凝固后装盘。', 150, 1, '炒锅', '2');

-- 香菇胡萝卜焖饭
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('香菇胡萝卜焖饭', '主食', '家常', '鲜香', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.mushroom_rice');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '大米' AS name, 150 AS quantity
    UNION ALL SELECT '香菇', 80
    UNION ALL SELECT '胡萝卜', 60
    UNION ALL SELECT '生抽', 8
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '淘米切丁', '淘洗大米，香菇和胡萝卜洗净切成小丁。', 180, 1, NULL, ''),
    (@dish, 2, '加水入锅', '米放入电饭煲，按米量加水，拌入生抽与蔬菜丁。', 60, 1, NULL, '1'),
    (@dish, 3, '焖饭', '启动煮饭程序，程序结束后检查米芯熟透，翻松盛碗。', 1800, 0, '电饭煲', '2');

-- 醋拌黄瓜片
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('醋拌黄瓜片', '凉菜', '家常', '酸香', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.cucumber_vinegar');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '黄瓜' AS name, 250 AS quantity
    UNION ALL SELECT '香醋', 10
    UNION ALL SELECT '香油', 3
    UNION ALL SELECT '食盐', 1
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '洗切黄瓜', '洗净黄瓜，用洁净刀板切成薄片。', 90, 1, NULL, ''),
    (@dish, 2, '拌入调味汁', '将盐、醋和香油调匀，倒入黄瓜片拌匀。', 45, 1, NULL, '1');

-- 黑胡椒烤土豆
INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,source_note,status,catalog_origin,catalog_key)
VALUES ('黑胡椒烤土豆', '烤菜', '家常', '胡椒香', '简单', 2, '宴序双人份家常菜谱', 'USABLE', 'BUILTIN', 'recipe.roast_potato');
SET @dish = LAST_INSERT_ID();
INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit)
SELECT @dish,i.id,i.name,p.quantity,i.base_unit FROM ingredients i JOIN (
    SELECT '土豆' AS name, 320 AS quantity
    UNION ALL SELECT '食用油', 8
    UNION ALL SELECT '黑胡椒', 1
    UNION ALL SELECT '食盐', 2
) p ON p.name=i.name;
INSERT INTO recipe_steps(recipe_id,step_order,short_title,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) VALUES
    (@dish, 1, '切块调味', '土豆洗净切两厘米小块，沥干后与油、盐、黑胡椒拌匀。', 180, 1, NULL, ''),
    (@dish, 2, '预热烤箱', '烤箱预热至二百度，土豆在烤盘上单层排开。', 480, 0, '烤箱', '1'),
    (@dish, 3, '烤至熟透', '放入烤箱烘烤，中途翻面，至表面金黄且叉子可穿透。', 1500, 0, '烤箱', '2');
