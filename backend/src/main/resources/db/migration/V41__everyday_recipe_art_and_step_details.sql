-- Display identities and preparation guidance for the eight V40 built-in recipe families.
CREATE TEMPORARY TABLE everyday_steps (
    catalog_key VARCHAR(80) NOT NULL, step_order INT NOT NULL,
    technique VARCHAR(500) NOT NULL, completion_criteria VARCHAR(500) NOT NULL, troubleshooting VARCHAR(500) NOT NULL,
    PRIMARY KEY(catalog_key, step_order)
);
INSERT INTO everyday_steps(catalog_key,step_order,technique,completion_criteria,troubleshooting) VALUES
    ('recipe.pumpkin_millet', 1, '切同样大小，果肉较厚的位置先切片再改刀。', '南瓜块边长接近一厘米。', '切得较大的块再对半切。'),
    ('recipe.pumpkin_millet', 2, '用细筛淘洗小米，避免细粒随水流走。', '米粒和南瓜均已浸入水中，水量未超电饭煲煮粥线。', '超出煮粥线时分锅制作。'),
    ('recipe.pumpkin_millet', 3, '让米粒随程序慢煮，结束后用勺从底部搅匀。', '米粒开花，南瓜能被勺背压散。', '若太稠可加少量热水，拌匀再煮。'),
    ('recipe.ginger_pumpkin', 1, '切成厚薄一致的小块，薄薄铺成一层。', '南瓜块厚薄接近，姜丝散开。', '盘里放不下时分两盘蒸。'),
    ('recipe.ginger_pumpkin', 2, '水开后再计时，让蒸汽能从盘边流过。', '竹签能穿透最厚的南瓜块。', '中心仍硬时再蒸片刻。'),
    ('recipe.ginger_pumpkin', 3, '托稳热盘，用小勺分散香油。', '南瓜完整，香油薄薄附在表面。', '盘中积水较多时先滗去一点。'),
    ('recipe.cucumber_peanut', 1, '小火不断滚动花生，让受热均匀。', '花生闻起来有烘烤香，掰开后中心无生味。', '花生皮快速变黑时立即移锅降温。'),
    ('recipe.cucumber_peanut', 2, '用刀侧轻拍，再斜切成便于入口的小段。', '黄瓜段略有裂纹，能吸附调味汁。', '瓜瓤水分过多时沥干再拌。'),
    ('recipe.cucumber_peanut', 3, '准备食用时放入放凉的花生，轻轻翻拌。', '黄瓜均匀挂汁，花生保持脆爽。', '出水较多时舀去多余拌汁。'),
    ('recipe.tomato_tofu_soup', 1, '番茄去蒂，豆腐最后切以减少碰碎。', '番茄和豆腐块可以一口吃下。', '碎豆腐可在煮汤时少搅动。'),
    ('recipe.tomato_tofu_soup', 2, '用锅铲轻压番茄，炒出汁后再加水。', '番茄果肉软化，油汁呈红色。', '锅底偏干时加一小勺水。'),
    ('recipe.tomato_tofu_soup', 3, '先煮沸，再用小火让豆腐受热。', '汤重新沸起，豆腐块中心热透。', '翻滚过猛时立即调小火。'),
    ('recipe.tomato_tofu_soup', 4, '盐分次加入，从锅边轻推汤料。', '咸淡合适，豆腐大部分仍完整。', '偏咸时加热水，再次煮开。'),
    ('recipe.pepper_egg', 1, '青椒切细丝，蛋液搅至蛋黄蛋白混合。', '青椒丝粗细一致，蛋液没有成团蛋白。', '青椒丝太粗时再切细。'),
    ('recipe.pepper_egg', 2, '蛋液底部凝固后用铲子轻推成块。', '蛋块刚凝固，没有积聚的生蛋液。', '蛋块上色太快时降低火力。'),
    ('recipe.pepper_egg', 3, '青椒炒软后再把蛋块倒回锅。', '青椒熟软，鸡蛋完全凝固。', '青椒仍硬时先炒青椒，再合入蛋块。'),
    ('recipe.mushroom_rice', 1, '香菇和胡萝卜切细丁，便于与米同时熟透。', '蔬菜丁大小均匀，米已沥水。', '较厚的菇柄切得更小。'),
    ('recipe.mushroom_rice', 2, '先按米量加水，再把蔬菜丁铺在米面。', '水量符合电饭煲刻度，菜丁铺匀。', '调味汁已含水，可适当减少清水。'),
    ('recipe.mushroom_rice', 3, '程序结束后沿锅边翻松饭粒。', '米芯熟透，胡萝卜丁柔软。', '米芯仍硬时少量补热水并继续焖。'),
    ('recipe.cucumber_vinegar', 1, '用干净刀板切薄片，保持厚薄接近。', '薄片完整，可轻轻弯曲。', '瓜皮太厚时隔条削去少量。'),
    ('recipe.cucumber_vinegar', 2, '先把盐在醋中搅开，食用前再拌。', '瓜片均匀挂汁，口感仍脆。', '放置后出水可先沥去再调味。'),
    ('recipe.roast_potato', 1, '尽量切同样大小，擦干表面再拌油。', '每块土豆表面均匀裹上调味。', '有碎小块可单独放在烤盘一侧。'),
    ('recipe.roast_potato', 2, '烤盘不要堆叠，土豆间保留空隙。', '烤箱达到二百度，土豆排成单层。', '预热提示未出现时延长预热。'),
    ('recipe.roast_potato', 3, '烤至一面上色后翻面，观察不同烤箱的实际火力。', '外表金黄，叉子可穿透最厚一块。', '表面上色快而中心硬时降低温度继续烤。');
UPDATE recipe_steps s JOIN recipes r ON r.id=s.recipe_id
JOIN everyday_steps e ON e.catalog_key=r.catalog_key AND e.step_order=s.step_order
SET s.technique=e.technique, s.completion_criteria=e.completion_criteria, s.troubleshooting=e.troubleshooting
WHERE r.catalog_origin='BUILTIN' AND r.parent_recipe_id IS NULL;
UPDATE recipes r JOIN everyday_steps e ON e.catalog_key=r.catalog_key AND e.step_order=1
SET r.asset_key=CONCAT('dish.', SUBSTRING(r.catalog_key, 8))
WHERE r.catalog_origin='BUILTIN' AND r.parent_recipe_id IS NULL;
DROP TEMPORARY TABLE everyday_steps;
