-- Drinking water was added in V43, after the V39 editorial budget table was seeded.
INSERT INTO ingredient_budget_prices(ingredient_id, base_unit, unit_price, source_name, notes)
SELECT i.id, i.base_unit, 0.001, '宴序备餐估价',
       '饮用水按每升 1 元预留采购预算。家中已有可免买；实付以购买记录为准。'
FROM ingredients i
JOIN ingredient_nutrition n ON n.ingredient_id = i.id
LEFT JOIN ingredient_budget_prices p ON p.ingredient_id = i.id
WHERE i.name = '水' AND i.base_unit = '毫升' AND n.source_system = 'USDA_FDC'
  AND n.source_food_id = '173647' AND p.ingredient_id IS NULL;
