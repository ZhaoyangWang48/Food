-- Shared fictional examples. Only an explicit copy creates a personal profile.
CREATE TABLE profile_catalog_examples (
    id VARCHAR(64) PRIMARY KEY,
    title VARCHAR(80) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    description VARCHAR(300) NOT NULL,
    age_group VARCHAR(32) NOT NULL,
    gender VARCHAR(16) NOT NULL,
    cuisine_preferences VARCHAR(500) NOT NULL,
    flavor_preferences VARCHAR(500) NOT NULL,
    notes VARCHAR(500) NOT NULL,
    sort_order INT NOT NULL
);

CREATE TABLE profile_catalog_example_foods (
    example_id VARCHAR(64) NOT NULL,
    source VARCHAR(24) NOT NULL,
    concept_id BIGINT NOT NULL,
    PRIMARY KEY (example_id, source, concept_id),
    CONSTRAINT fk_profile_example_food_example FOREIGN KEY (example_id) REFERENCES profile_catalog_examples(id),
    CONSTRAINT fk_profile_example_food_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_profile_example_food_source CHECK (source IN ('ALLERGY','DIETARY_RESTRICTION','DISLIKE'))
);

INSERT INTO profile_catalog_examples
    (id, title, display_name, description, age_group, gender, cuisine_preferences, flavor_preferences, notes, sort_order)
VALUES
    ('guest-qin', '小秦 · 多项过敏', '示例·小秦', '对蛋类、花生、甲壳类过敏，禁食猪肉。偏爱清蒸慢炖，不喜欢蒜、洋葱、青椒、南瓜、胡萝卜和香菇。',
        '成人', 'FEMALE', '粤菜|家常菜', '清淡|鲜香|软嫩', '喜欢清蒸和慢炖，酱汁另外盛。', 10),
    ('guest-ran', '小冉 · 爱酸辣，也挑口感', '示例·小冉', '对鱼类、花生过敏。爱酸辣脆口，不喜欢豆腐、菠菜、南瓜、冬瓜和紫菜。',
        '成人', 'MALE', '川菜|湘菜', '酸辣|脆爽|微辣', '希望脆菜和汤汁分开，不喜欢焖到软塌的蔬菜。', 20),
    ('guest-tang', '小棠 · 菜和饭想分开', '示例·小棠', '对蛋类、鱼类过敏。喜欢软嫩、味道清淡的菜，不喜欢紫菜、冬瓜、西兰花、豆腐和南瓜。',
        '儿童', 'UNSPECIFIED', '家常菜', '清淡|软嫩|微甜', '希望菜和饭分开盛，淋汁另放。', 30),
    ('guest-luo', '罗姨 · 咸鲜软烂', '示例·罗姨', '对虾过敏，禁食牛肉。喜欢咸鲜软烂，不喜欢青椒、木耳、胡萝卜和白糖。',
        '长者', 'FEMALE', '淮扬菜|家常菜', '咸鲜|软烂|清淡', '喜欢小块软菜和热粥，偏好不加糖的咸菜。', 40),
    ('guest-wen', '阿闻 · 禁食鱼和甲壳类', '示例·阿闻', '禁食鱼类和甲壳类。偏爱清蒸和米饭，不喜欢生姜、香醋、番茄、洋葱和豆瓣酱。',
        '成人', 'MALE', '粤菜|家常菜', '咸香|清淡|不辣', '想吃清蒸菜和干爽米饭，接受淡口汤。', 50),
    ('guest-bai', '小白 · 香辛料挑得细', '示例·小白', '示例中没有过敏或禁食。喜欢微甜、糯口，不喜欢大蒜、生姜、洋葱、黑胡椒、香醋和豆瓣酱。',
        '成人', 'UNSPECIFIED', '江浙菜|家常菜', '微甜|软糯|不辣', '气味重的调味尽量另外放，喜欢尝清淡原味。', 60);

-- Resolve against each installation's food catalog. A missing binding fails the seed.
INSERT INTO profile_catalog_example_foods (example_id, source, concept_id)
SELECT sample.example_id, sample.source,
    (SELECT c.id FROM food_concepts c WHERE c.concept_type = sample.concept_type AND c.display_name = sample.food_name)
FROM (VALUES
    ROW('guest-qin','ALLERGY','CATEGORY','蛋类'),
    ROW('guest-qin','ALLERGY','INGREDIENT','花生'),
    ROW('guest-qin','ALLERGY','CATEGORY','甲壳类'),
    ROW('guest-qin','DIETARY_RESTRICTION','CATEGORY','猪肉'),
    ROW('guest-qin','DISLIKE','INGREDIENT','大蒜'),
    ROW('guest-qin','DISLIKE','INGREDIENT','洋葱'),
    ROW('guest-qin','DISLIKE','INGREDIENT','青椒'),
    ROW('guest-qin','DISLIKE','INGREDIENT','南瓜'),
    ROW('guest-qin','DISLIKE','INGREDIENT','胡萝卜'),
    ROW('guest-qin','DISLIKE','INGREDIENT','香菇'),
    ROW('guest-ran','ALLERGY','CATEGORY','鱼类'),
    ROW('guest-ran','ALLERGY','INGREDIENT','花生'),
    ROW('guest-ran','DISLIKE','INGREDIENT','豆腐'),
    ROW('guest-ran','DISLIKE','INGREDIENT','菠菜'),
    ROW('guest-ran','DISLIKE','INGREDIENT','南瓜'),
    ROW('guest-ran','DISLIKE','INGREDIENT','冬瓜'),
    ROW('guest-ran','DISLIKE','INGREDIENT','紫菜'),
    ROW('guest-tang','ALLERGY','CATEGORY','蛋类'),
    ROW('guest-tang','ALLERGY','CATEGORY','鱼类'),
    ROW('guest-tang','DISLIKE','INGREDIENT','紫菜'),
    ROW('guest-tang','DISLIKE','INGREDIENT','冬瓜'),
    ROW('guest-tang','DISLIKE','INGREDIENT','西兰花'),
    ROW('guest-tang','DISLIKE','INGREDIENT','豆腐'),
    ROW('guest-tang','DISLIKE','INGREDIENT','南瓜'),
    ROW('guest-luo','ALLERGY','CATEGORY','虾'),
    ROW('guest-luo','DIETARY_RESTRICTION','CATEGORY','牛肉'),
    ROW('guest-luo','DISLIKE','INGREDIENT','青椒'),
    ROW('guest-luo','DISLIKE','INGREDIENT','木耳'),
    ROW('guest-luo','DISLIKE','INGREDIENT','胡萝卜'),
    ROW('guest-luo','DISLIKE','INGREDIENT','白糖'),
    ROW('guest-wen','DIETARY_RESTRICTION','CATEGORY','鱼类'),
    ROW('guest-wen','DIETARY_RESTRICTION','CATEGORY','甲壳类'),
    ROW('guest-wen','DISLIKE','INGREDIENT','生姜'),
    ROW('guest-wen','DISLIKE','INGREDIENT','香醋'),
    ROW('guest-wen','DISLIKE','INGREDIENT','番茄'),
    ROW('guest-wen','DISLIKE','INGREDIENT','洋葱'),
    ROW('guest-wen','DISLIKE','INGREDIENT','豆瓣酱'),
    ROW('guest-bai','DISLIKE','INGREDIENT','大蒜'),
    ROW('guest-bai','DISLIKE','INGREDIENT','生姜'),
    ROW('guest-bai','DISLIKE','INGREDIENT','洋葱'),
    ROW('guest-bai','DISLIKE','INGREDIENT','黑胡椒'),
    ROW('guest-bai','DISLIKE','INGREDIENT','香醋'),
    ROW('guest-bai','DISLIKE','INGREDIENT','豆瓣酱')
) AS sample (example_id, source, concept_type, food_name);
