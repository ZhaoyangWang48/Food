-- Plain water is used in recipe instructions and can also be selected by weight or volume.
INSERT INTO ingredients(name, aliases, category, base_unit)
SELECT '水', '', '其他', '毫升'
WHERE NOT EXISTS (SELECT 1 FROM ingredients WHERE name = '水');

SET @builtin_water_id = IF(ROW_COUNT() = 1, LAST_INSERT_ID(), NULL);
INSERT INTO food_concepts(concept_type, ingredient_id, display_name, composition_kind, status, source_note)
SELECT 'INGREDIENT', @builtin_water_id, '水', 'ATOMIC', 'PUBLISHED', '按目录单一食材名称核对'
WHERE @builtin_water_id IS NOT NULL;

INSERT INTO food_catalog_releases(description)
SELECT '发布饮用水食材'
WHERE @builtin_water_id IS NOT NULL;

-- Nutrients are per 100 g of edible food in the state named by the source.
-- USDA FoodData Central SR Legacy: https://fdc.nal.usda.gov/download-datasets/
-- Taiwan FDA food composition data, October 2026 CSV (corrected kcal): https://data.gov.tw/dataset/8543
-- MEXT 8th edition, 2023 supplement: https://fooddb.mext.go.jp/
-- Lee Kum Kee UK product label: https://uk.lkk.com/products/chilli-bean-sauce
-- For liquids, use the source portion weight per unit volume where available.
INSERT INTO ingredient_nutrition(
    ingredient_id, source_system, source_food_id, source_release, source_description,
    reference_unit, grams_per_unit, kcal_per_100g, protein_per_100g, fat_per_100g, carbs_per_100g, approximate_match
)
SELECT i.id, s.source_system, s.source_food_id, s.source_release, s.source_description,
       i.base_unit, s.grams_per_unit, s.kcal, s.protein, s.fat, s.carbs, s.approximate_match
FROM ingredients i
JOIN (
    VALUES
        ROW('食用油', '毫升', 0.92, 884, 0, 100, 0, TRUE, 'USDA_FDC', '172336', 'SR Legacy 2018-04', 'Canola oil as a representative cooking oil; source cup weighs 218 g'),
        ROW('食盐', '克', 1, 0, 0, 0, 0, FALSE, 'USDA_FDC', '173468', 'SR Legacy 2018-04', 'Table salt'),
        ROW('油麦菜', '克', 1, 17, 1.23, 0.3, 3.29, TRUE, 'USDA_FDC', '169247', 'SR Legacy 2018-04', 'Raw romaine lettuce as a representative leafy lettuce'),
        ROW('豆腐', '克', 1, 93, 9.6, 5.5, 1.9, TRUE, 'TFDA', 'R4700902', '2026-10-05 CSV', 'Traditional pressed tofu, 2022 sample; water content varies by type'),
        ROW('青椒', '克', 1, 20, 0.86, 0.17, 4.64, TRUE, 'USDA_FDC', '170427', 'SR Legacy 2018-04', 'Raw green sweet pepper as a representative mild green pepper'),
        ROW('猪里脊', '克', 1, 109, 20.95, 2.17, 0, FALSE, 'USDA_FDC', '168249', 'SR Legacy 2018-04', 'Raw pork tenderloin, lean portion'),
        ROW('鸡胸肉', '克', 1, 120, 22.5, 2.62, 0, FALSE, 'USDA_FDC', '171077', 'SR Legacy 2018-04', 'Raw chicken breast meat, boneless and skinless'),
        ROW('牛腩', '克', 1, 253, 18.42, 19.06, 0.56, TRUE, 'USDA_FDC', '168664', 'SR Legacy 2018-04', 'Raw beef brisket, lean and fat from a whole brisket trimmed to 1/8 inch fat'),
        ROW('鸡翅', '克', 1, 191, 17.52, 12.85, 0, TRUE, 'USDA_FDC', '172390', 'SR Legacy 2018-04', 'Raw chicken wing, edible meat and skin, excluding bone'),
        ROW('鲈鱼', '克', 1, 111, 19.2, 3.2, 0.8, TRUE, 'TFDA', 'J0404501', '2026-10-05 CSV', 'Raw Japanese sea bass, edible flesh and skin, excluding head and bone'),
        ROW('香菇', '克', 1, 34, 2.24, 0.49, 6.79, FALSE, 'USDA_FDC', '169242', 'SR Legacy 2018-04', 'Fresh raw shiitake mushrooms'),
        ROW('紫菜', '克', 1, 276, 39.4, 3.7, 38.7, TRUE, 'MEXT', '09003', '8th ed. 2023 supplement', 'Dried purple laver (Porphyra spp.)'),
        ROW('木耳', '克', 1, 14, 0.6, 0.2, 5.2, TRUE, 'MEXT', '08007', '8th ed. 2023 supplement', 'Cloud ear, rehydrated and boiled; wet weight'),
        ROW('南瓜', '克', 1, 26, 1, 0.1, 6.5, TRUE, 'USDA_FDC', '168448', 'SR Legacy 2018-04', 'Raw pumpkin as a representative cultivar'),
        ROW('鸡腿', '克', 1, 214, 16.37, 15.95, 0.17, TRUE, 'USDA_FDC', '172378', 'SR Legacy 2018-04', 'Raw chicken leg, edible meat and skin, excluding bone'),
        ROW('小米', '克', 1, 371, 11, 3.9, 73.6, FALSE, 'TFDA', 'A0200102', '2026-10-05 CSV', 'Raw dry foxtail millet, 2025 sample'),
        ROW('冬瓜', '克', 1, 13, 0.4, 0.2, 3, FALSE, 'USDA_FDC', '170069', 'SR Legacy 2018-04', 'Raw wax gourd (winter melon)'),
        ROW('排骨', '克', 1, 287, 18, 23.3, 0, TRUE, 'TFDA', 'I0304301', '2026-10-05 CSV', 'Raw pork back ribs, edible portion excluding bone'),
        ROW('虾仁', '克', 1, 85, 20.1, 0.51, 0, TRUE, 'USDA_FDC', '175179', 'SR Legacy 2018-04', 'Raw shrimp, edible portion excluding shell'),
        ROW('粉丝', '克', 1, 351, 0.16, 0.06, 86.09, TRUE, 'USDA_FDC', '174258', 'SR Legacy 2018-04', 'Dry mung bean cellophane noodles as a representative starch noodle'),
        ROW('生抽', '毫升', 1.08, 53, 8.14, 0.57, 4.93, TRUE, 'USDA_FDC', '174277', 'SR Legacy 2018-04', 'Soy and wheat shoyu as a light soy sauce reference; source cup weighs 255 g'),
        ROW('香醋', '毫升', 1.05, 37, 0.5, 0, 8.7, TRUE, 'TFDA', 'P0600701', '2026-10-05 CSV', 'Seasoned black vinegar as an aromatic vinegar reference; density estimated at 1.05 g/mL'),
        ROW('豆瓣酱', '克', 1, 92, 3.2, 2.5, 11, TRUE, 'LEE_KUM_KEE_UK', 'chilli-bean-sauce', 'UK label accessed 2026-11', 'Lee Kum Kee Chilli Bean Sauce (Toban Djan), representative product'),
        ROW('生姜', '克', 1, 80, 1.82, 0.75, 17.77, FALSE, 'USDA_FDC', '169231', 'SR Legacy 2018-04', 'Raw ginger root'),
        ROW('料酒', '毫升', 0.98, 134, 0.5, 0, 5, TRUE, 'USDA_FDC', '167723', 'SR Legacy 2018-04', 'Sake as a cooking rice wine reference; source fluid ounce weighs 29.1 g'),
        ROW('白糖', '克', 1, 387, 0, 0, 99.98, FALSE, 'USDA_FDC', '169655', 'SR Legacy 2018-04', 'White granulated sugar'),
        ROW('黑胡椒', '克', 1, 251, 10.39, 3.26, 63.95, FALSE, 'USDA_FDC', '170931', 'SR Legacy 2018-04', 'Black pepper spice'),
        ROW('蚝油', '毫升', 1.22, 51, 1.35, 0.25, 10.92, TRUE, 'USDA_FDC', '174529', 'SR Legacy 2018-04', 'Ready-to-serve oyster sauce; source tablespoon weighs 18 g'),
        ROW('香油', '毫升', 0.92, 884, 0, 100, 0, TRUE, 'USDA_FDC', '171016', 'SR Legacy 2018-04', 'Sesame oil; source cup weighs 218 g'),
        ROW('猪肉片', '克', 1, 155, 21.55, 6.94, 0, TRUE, 'USDA_FDC', '167839', 'SR Legacy 2018-04', 'Raw boneless pork top loin, lean and fat, as a representative cut for pork slices'),
        ROW('干辣椒', '克', 1, 324, 10.58, 5.81, 69.86, TRUE, 'USDA_FDC', '168570', 'SR Legacy 2018-04', 'Sun-dried hot chile peppers as a representative cultivar'),
        ROW('花椒粉', '克', 1, 271, 10, 9.2, 63.2, FALSE, 'TFDA', 'P0100801', '2026-10-05 CSV', 'Ground Sichuan pepper'),
        ROW('干木耳', '克', 1, 216, 7.9, 2.1, 71.1, FALSE, 'MEXT', '08006', '8th ed. 2023 supplement', 'Dried raw cloud ear (Auricularia auricula-judae); dry weight'),
        ROW('水', '毫升', 1, 0, 0, 0, 0, FALSE, 'USDA_FDC', '173647', 'SR Legacy 2018-04', 'Plain drinking water; about 1 g/mL at kitchen temperatures')
) AS s(ingredient_name, base_unit, grams_per_unit, kcal, protein, fat, carbs, approximate_match,
       source_system, source_food_id, source_release, source_description)
    ON i.name = s.ingredient_name AND i.base_unit = s.base_unit
LEFT JOIN ingredient_nutrition existing ON existing.ingredient_id = i.id
WHERE existing.ingredient_id IS NULL;
