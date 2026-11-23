-- Editorial planning allowances, not observed market quotes or paid prices.
-- Store the basis and unit separately so current matching quotes retain priority.
CREATE TABLE ingredient_budget_prices (
 ingredient_id BIGINT PRIMARY KEY,
 base_unit VARCHAR(20) NOT NULL,
 unit_price DECIMAL(16,8) NOT NULL,
 source_name VARCHAR(120) NOT NULL DEFAULT '宴序备餐估价',
 notes VARCHAR(500) NOT NULL DEFAULT '用于预留采购预算，非实时行情；实际价格以购买时为准。',
 CONSTRAINT fk_budget_price_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
 CONSTRAINT chk_budget_price_positive CHECK (unit_price > 0)
);
-- All amounts below are yuan per base unit (gram, millilitre or egg).
INSERT INTO ingredient_budget_prices(ingredient_id,base_unit,unit_price)
SELECT i.id,i.base_unit,p.unit_price FROM ingredients i JOIN (
 SELECT '番茄' AS name,'克' AS unit,0.008 AS unit_price
 UNION ALL SELECT '鸡蛋','个',1.2
 UNION ALL SELECT '食用油','毫升',0.015
 UNION ALL SELECT '食盐','克',0.006
 UNION ALL SELECT '油麦菜','克',0.008
 UNION ALL SELECT '大蒜','克',0.016
 UNION ALL SELECT '豆腐','克',0.008
 UNION ALL SELECT '青椒','克',0.010
 UNION ALL SELECT '猪里脊','克',0.040
 UNION ALL SELECT '鸡胸肉','克',0.024
 UNION ALL SELECT '花生','克',0.020
 UNION ALL SELECT '土豆','克',0.005
 UNION ALL SELECT '牛腩','克',0.080
 UNION ALL SELECT '鸡翅','克',0.040
 UNION ALL SELECT '鲈鱼','克',0.040
 UNION ALL SELECT '西兰花','克',0.012
 UNION ALL SELECT '大米','克',0.008
 UNION ALL SELECT '香菇','克',0.020
 UNION ALL SELECT '紫菜','克',0.200
 UNION ALL SELECT '黄瓜','克',0.008
 UNION ALL SELECT '木耳','克',0.080
 UNION ALL SELECT '南瓜','克',0.006
 UNION ALL SELECT '鸡腿','克',0.024
 UNION ALL SELECT '菠菜','克',0.010
 UNION ALL SELECT '洋葱','克',0.006
 UNION ALL SELECT '胡萝卜','克',0.005
 UNION ALL SELECT '小米','克',0.012
 UNION ALL SELECT '冬瓜','克',0.004
 UNION ALL SELECT '排骨','克',0.050
 UNION ALL SELECT '虾仁','克',0.080
 UNION ALL SELECT '三文鱼','克',0.160
 UNION ALL SELECT '粉丝','克',0.016
 UNION ALL SELECT '生抽','毫升',0.020
 UNION ALL SELECT '香醋','毫升',0.016
 UNION ALL SELECT '豆瓣酱','克',0.024
 UNION ALL SELECT '生姜','克',0.016
 UNION ALL SELECT '料酒','毫升',0.014
 UNION ALL SELECT '白糖','克',0.010
 UNION ALL SELECT '黑胡椒','克',0.160
 UNION ALL SELECT '蚝油','毫升',0.024
 UNION ALL SELECT '香油','毫升',0.060
 UNION ALL SELECT '猪肉片','克',0.036
 UNION ALL SELECT '干辣椒','克',0.060
 UNION ALL SELECT '花椒粉','克',0.100
 UNION ALL SELECT '干木耳','克',0.080
) p ON p.name=i.name AND p.unit=i.base_unit;
