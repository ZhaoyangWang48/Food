-- Narrow initial facts only; missing entries and incomplete products remain unknown.
-- The source distinguishes fish from crustaceans and lists shrimp as a crustacean:
-- https://www.fda.gov/consumers/consumer-updates/have-food-allergies-read-label
INSERT INTO food_concepts(concept_type,display_name,composition_kind,status,source_note)
VALUES ('CATEGORY','虾','ATOMIC','PUBLISHED','食材类别：虾；不自动扩大为全部甲壳类'),
       ('CATEGORY','甲壳类','ATOMIC','PUBLISHED','来源：https://www.fda.gov/consumers/consumer-updates/have-food-allergies-read-label'),
       ('CATEGORY','鱼类','ATOMIC','PUBLISHED','来源：https://www.fda.gov/consumers/consumer-updates/have-food-allergies-read-label'),
       ('CATEGORY','蛋类','ATOMIC','PUBLISHED','来源：https://www.fda.gov/food/buy-store-serve-safe-food/food-allergies-what-you-need-know'),
       ('CATEGORY','猪肉','ATOMIC','PUBLISHED','按食材名称关系维护'),
       ('CATEGORY','牛肉','ATOMIC','PUBLISHED','按食材名称关系维护');

INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,reviewed_at)
SELECT f.id,t.id,'DERIVED_FROM','PUBLISHED','虾仁取自虾；不推断其他甲壳类','初始目录复核',CURRENT_TIMESTAMP
FROM food_concepts f JOIN food_concepts t ON t.concept_type='CATEGORY' AND t.display_name='虾'
WHERE f.concept_type='INGREDIENT' AND f.display_name='虾仁';

INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,reviewed_at)
SELECT f.id,t.id,'MEMBER_OF','PUBLISHED','FDA 食物过敏原来源分类','初始目录复核',CURRENT_TIMESTAMP
FROM food_concepts f JOIN food_concepts t ON t.concept_type='CATEGORY' AND t.display_name='甲壳类'
WHERE f.concept_type='CATEGORY' AND f.display_name='虾';

INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,reviewed_at)
SELECT f.id,t.id,'MEMBER_OF','PUBLISHED','FDA 食物过敏原来源分类','初始目录复核',CURRENT_TIMESTAMP
FROM food_concepts f JOIN food_concepts t ON t.concept_type='CATEGORY' AND t.display_name='鱼类'
WHERE f.concept_type='INGREDIENT' AND f.display_name IN ('三文鱼','鲈鱼');

INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,reviewed_at)
SELECT f.id,t.id,'MEMBER_OF','PUBLISHED','食材名称表明其所属类别','初始目录复核',CURRENT_TIMESTAMP
FROM food_concepts f JOIN food_concepts t ON t.concept_type='CATEGORY'
WHERE f.concept_type='INGREDIENT' AND ((f.display_name='鸡蛋' AND t.display_name='蛋类')
 OR (f.display_name IN ('猪里脊','猪肉片') AND t.display_name='猪肉')
 OR (f.display_name='牛腩' AND t.display_name='牛肉'));

-- These are simple named ingredients, not a claim about a packaged product or cross-contact.
-- Generic oils, seasoning mixtures, starch products, tofu and test entries remain UNKNOWN.
UPDATE food_concepts SET composition_kind='ATOMIC', source_note='按目录单一食材名称核对；具体商品添加物及交叉接触需另行核对'
WHERE concept_type='INGREDIENT' AND display_name IN
 ('番茄','鸡蛋','油麦菜','大蒜','青椒','猪里脊','鸡胸肉','花生','土豆','牛腩',
  '鸡翅','鲈鱼','西兰花','大米','香菇','紫菜','黄瓜','木耳','南瓜','鸡腿',
  '菠菜','洋葱','胡萝卜','小米','冬瓜','虾仁','三文鱼','生姜','白糖','食盐');

UPDATE food_concept_aliases a JOIN food_concepts c ON c.id=a.concept_id
SET a.status='PUBLISHED',a.reviewed_by='初始目录复核',a.reviewed_at=CURRENT_TIMESTAMP,
    a.source_note='原目录同义名称，按标准名复核'
WHERE c.concept_type='INGREDIENT' AND ((c.display_name='番茄' AND a.alias_name='西红柿')
    OR (c.display_name='大蒜' AND a.alias_name='蒜'));

INSERT INTO food_concept_aliases(concept_id,alias_name,status,source_note,reviewed_by,reviewed_at)
SELECT id,'甲壳类海鲜','PUBLISHED','现有系统明确使用的甲壳类类别名称','初始目录复核',CURRENT_TIMESTAMP
FROM food_concepts WHERE concept_type='CATEGORY' AND display_name='甲壳类';

-- The generic names do not identify a brand or a complete label. Never infer their full formulation.
UPDATE food_concepts SET composition_kind='COMPOSITE', source_note='通用名称，品牌配料未核实'
WHERE concept_type='INGREDIENT' AND display_name IN ('生抽','蚝油','豆瓣酱','料酒','香醋','香油','豆腐','粉丝','食用油');
INSERT INTO food_composition_reviews(concept_id,coverage,source_note)
SELECT id,'UNKNOWN','通用名称，须核对实际商品配料；未声明完整成分'
FROM food_concepts WHERE composition_kind='COMPOSITE';

INSERT INTO food_catalog_releases(description) VALUES ('初始食材概念与有限审核关系；复合产品配方仍待核对');
