CREATE TABLE ingredient_nutrition (
    ingredient_id BIGINT NOT NULL PRIMARY KEY,
    source_system VARCHAR(40) NOT NULL,
    source_food_id VARCHAR(40) NOT NULL,
    source_release VARCHAR(40) NOT NULL,
    source_description VARCHAR(255) NOT NULL,
    reference_unit VARCHAR(20) NOT NULL,
    grams_per_unit DECIMAL(12,4) NOT NULL,
    kcal_per_100g DECIMAL(12,4) NOT NULL,
    protein_per_100g DECIMAL(12,4) NOT NULL,
    fat_per_100g DECIMAL(12,4) NOT NULL,
    carbs_per_100g DECIMAL(12,4) NOT NULL,
    approximate_match BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_nutrition_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT ck_nutrition_weight CHECK (grams_per_unit > 0),
    CONSTRAINT ck_nutrition_values CHECK (kcal_per_100g >= 0 AND protein_per_100g >= 0 AND fat_per_100g >= 0 AND carbs_per_100g >= 0)
);

-- Values are per 100 g from USDA FoodData Central Foundation Foods, April 2026 JSON release.
-- Variant matches are explicitly marked approximate; raw-food values do not account for cooking loss or retained oil.
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','747447','Foundation 2026-04','Broccoli, raw','克',1,31,2.57,0.34,6.27,FALSE FROM ingredients WHERE name='西兰花';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','1104647','Foundation 2026-04','Garlic, raw','克',1,143,6.62,0.38,28.2,FALSE FROM ingredients WHERE name='大蒜';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','748967','Foundation 2026-04','Eggs, Grade A, Large, egg whole; 1 egg = 50.3 g','个',50.3,148,12.4,9.96,0.96,TRUE FROM ingredients WHERE name='鸡蛋';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2258586','Foundation 2026-04','Carrots, mature, raw','克',1,48,0.941,0.351,10.3,FALSE FROM ingredients WHERE name='胡萝卜';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','1999633','Foundation 2026-04','Spinach, mature','克',1,27.6,2.91,0.604,2.64,TRUE FROM ingredients WHERE name='菠菜';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2346406','Foundation 2026-04','Cucumber, with peel, raw','克',1,15.9,0.625,0.178,2.95,TRUE FROM ingredients WHERE name='黄瓜';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2512381','Foundation 2026-04','Rice, white, long grain, unenriched, raw','克',1,359,7.04,1.03,80.3,TRUE FROM ingredients WHERE name='大米';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','790646','Foundation 2026-04','Onions, yellow, raw','克',1,38,0.83,0.05,8.61,TRUE FROM ingredients WHERE name='洋葱';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2346403','Foundation 2026-04','Potatoes, gold, without skin, raw','克',1,73.5,1.81,0.264,16,TRUE FROM ingredients WHERE name='土豆';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2515376','Foundation 2026-04','Peanuts, raw','克',1,588,23.2,43.3,26.5,FALSE FROM ingredients WHERE name='花生';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','2684441','Foundation 2026-04','Fish, salmon, Atlantic, farm raised, raw','克',1,197,20.3,13.1,0,TRUE FROM ingredients WHERE name='三文鱼';
INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
SELECT id,'USDA_FDC','1999634','Foundation 2026-04','Tomato, roma','克',1,22,0.696,0.425,3.84,TRUE FROM ingredients WHERE name='番茄';
