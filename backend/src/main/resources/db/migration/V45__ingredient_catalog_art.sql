-- Attach bundled artwork to the remaining built-in ingredients.
UPDATE ingredients i
JOIN (VALUES
    ROW('水', 'ingredient.water'),
    ROW('虾仁', 'ingredient.shrimp'),
    ROW('三文鱼', 'ingredient.salmon'),
    ROW('紫菜', 'ingredient.laver'),
    ROW('猪里脊', 'ingredient.pork_tenderloin'),
    ROW('牛腩', 'ingredient.beef_brisket'),
    ROW('鸡翅', 'ingredient.chicken_wing'),
    ROW('鸡腿', 'ingredient.chicken_leg'),
    ROW('香菇', 'ingredient.shiitake'),
    ROW('木耳', 'ingredient.wood_ear'),
    ROW('油麦菜', 'ingredient.lettuce'),
    ROW('大蒜', 'ingredient.garlic'),
    ROW('土豆', 'ingredient.potato'),
    ROW('西兰花', 'ingredient.broccoli'),
    ROW('菠菜', 'ingredient.spinach'),
    ROW('洋葱', 'ingredient.onion'),
    ROW('胡萝卜', 'ingredient.carrot'),
    ROW('料酒', 'ingredient.cooking_wine'),
    ROW('黑胡椒', 'ingredient.black_pepper'),
    ROW('蚝油', 'ingredient.oyster_sauce'),
    ROW('干辣椒', 'ingredient.dried_chili'),
    ROW('小米', 'ingredient.millet'),
    ROW('粉丝', 'ingredient.glass_noodles')
) AS art(name, asset_key) ON art.name = i.name
SET i.asset_key = art.asset_key
WHERE i.asset_key IS NULL OR i.asset_key = '';
