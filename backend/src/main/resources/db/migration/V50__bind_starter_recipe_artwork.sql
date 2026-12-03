-- V2/V5 roots and their V17 published editions share an illustration.
-- Limit the upgrade to seeded rows; a family may also contain personal edits.
CREATE TEMPORARY TABLE starter_art (
    name VARCHAR(120) PRIMARY KEY,
    slug VARCHAR(64) NOT NULL UNIQUE
);
INSERT INTO starter_art (name, slug) VALUES
    ('清炒油麦菜', 'stir_fried_celtuce'),
    ('小米粥', 'millet_porridge'),
    ('清炒菠菜', 'stir_fried_spinach'),
    ('番茄牛腩汤', 'tomato_beef_soup'),
    ('紫菜蛋花汤', 'seaweed_egg_soup'),
    ('胡萝卜炒肉片', 'carrot_pork'),
    ('蒸南瓜', 'steamed_pumpkin'),
    ('香菇炖鸡', 'mushroom_chicken'),
    ('蛋炒饭', 'egg_rice'),
    ('酸辣土豆丝', 'potato_shreds'),
    ('家常豆腐', 'homestyle_tofu'),
    ('烤鸡腿', 'roast_chicken'),
    ('土豆炖牛肉', 'beef_potato'),
    ('蒜蓉西兰花', 'broccoli'),
    ('虾仁滑蛋', 'shrimp_egg'),
    ('香煎三文鱼', 'salmon'),
    ('蒸蛋羹', 'steamed_egg'),
    ('青椒肉丝', 'pepper_pork'),
    ('凉拌豆腐', 'cold_tofu'),
    ('洋葱炒鸡蛋', 'onion_egg'),
    ('蒜蓉粉丝蒸虾', 'garlic_shrimp'),
    ('红烧鸡翅', 'braised_wings');

UPDATE recipes r
JOIN recipes root ON root.id = COALESCE(r.parent_recipe_id, r.id)
JOIN starter_art art ON art.name = root.name
SET r.catalog_key = CONCAT('recipe.', art.slug), r.asset_key = CONCAT('dish.', art.slug)
WHERE root.parent_recipe_id IS NULL AND root.catalog_origin = 'BUILTIN'
  AND root.source_note IN ('项目首批人工整理的结构化菜谱', '项目首批结构化示例菜谱')
  AND r.catalog_origin = 'BUILTIN' AND r.catalog_key IS NULL AND r.asset_key IS NULL
  AND (r.id = root.id OR (r.version_number = root.version_number + 1 AND r.name = root.name
       AND r.source_note = '二阶段人工细化；时长为排程参考，按完成判断检查。食品安全依据见 /api/v1/catalog/content-sources。'));

DROP TEMPORARY TABLE starter_art;
