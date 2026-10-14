CREATE TABLE user_preferences (
 id INT PRIMARY KEY, region_code VARCHAR(16) NOT NULL, region_name VARCHAR(80) NOT NULL,
 channel VARCHAR(32) NOT NULL, default_occasion VARCHAR(80) NOT NULL,
 fresh_days INT NOT NULL DEFAULT 7, stale_days INT NOT NULL DEFAULT 14, version BIGINT NOT NULL DEFAULT 0
);
INSERT INTO user_preferences(id,region_code,region_name,channel,default_occasion) VALUES(1,'110000','北京','FARMERS_RETAIL','家常便饭');
CREATE TABLE meal_market_context (
 meal_id BIGINT PRIMARY KEY, region_code VARCHAR(16) NOT NULL, region_name VARCHAR(80) NOT NULL,
 channel VARCHAR(32) NOT NULL, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 CONSTRAINT fk_market_context_meal FOREIGN KEY(meal_id) REFERENCES meals(id)
);
INSERT INTO meal_market_context(meal_id,region_code,region_name,channel) SELECT id,'110000','北京','FARMERS_RETAIL' FROM meals;
CREATE TABLE price_sources (
 id VARCHAR(40) PRIMARY KEY, name VARCHAR(120) NOT NULL, url VARCHAR(500) NOT NULL,
 adapter_version VARCHAR(40) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 notes VARCHAR(500) NOT NULL
);
INSERT INTO price_sources VALUES ('BEIJING_FGW','北京市发展改革委·北京价格','https://project.fgw.beijing.gov.cn/bmcx/','fgw-static-v1',TRUE,'官网食品查询页面公开引用的静态JSON；保留农贸、超市与批发口径，零值为缺测，不绕过验证码。'),('MANUAL','人工记录参考价','','manual-v1',TRUE,'用户提供有日期和来源的参考报价；不是自动核验的市场均价。');
CREATE TABLE price_product_mappings (
 ingredient_id BIGINT NOT NULL, source_id VARCHAR(40) NOT NULL, external_code VARCHAR(40) NOT NULL,
 expected_name VARCHAR(120) NOT NULL, required_spec VARCHAR(80) NULL,
 mapping_status VARCHAR(32) NOT NULL, notes VARCHAR(500) NOT NULL,
 PRIMARY KEY(ingredient_id,source_id), FOREIGN KEY(ingredient_id) REFERENCES ingredients(id), FOREIGN KEY(source_id) REFERENCES price_sources(id)
);
CREATE TABLE ingredient_price_quotes (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, ingredient_id BIGINT NOT NULL, source_id VARCHAR(40) NOT NULL,
 external_code VARCHAR(80) NOT NULL, region_code VARCHAR(16) NOT NULL, channel VARCHAR(32) NOT NULL,
 specification VARCHAR(255) NOT NULL, raw_unit VARCHAR(80) NOT NULL, raw_price DECIMAL(14,4) NOT NULL,
 unit_price DECIMAL(16,8) NULL, base_unit VARCHAR(20) NOT NULL,
 observed_at DATE NOT NULL, fetched_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 source_name VARCHAR(120) NOT NULL, source_url VARCHAR(500) NOT NULL, quality_note VARCHAR(500) NOT NULL,
 fingerprint VARCHAR(64) NOT NULL, superseded BOOLEAN NOT NULL DEFAULT FALSE,
 UNIQUE KEY uk_price_fingerprint(fingerprint), INDEX ix_price_context(ingredient_id,region_code,channel,observed_at),
 FOREIGN KEY(ingredient_id) REFERENCES ingredients(id), FOREIGN KEY(source_id) REFERENCES price_sources(id)
);
CREATE TABLE price_import_operations (
 operation_key VARCHAR(80) PRIMARY KEY, request_hash VARCHAR(64) NOT NULL, result_json JSON NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE price_refresh_runs (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, period_start DATE NOT NULL, trigger_type VARCHAR(32) NOT NULL,
 started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, completed_at TIMESTAMP NULL,
 status VARCHAR(32) NOT NULL, imported_count INT NOT NULL DEFAULT 0, skipped_count INT NOT NULL DEFAULT 0,
 error_count INT NOT NULL DEFAULT 0, message VARCHAR(2000) NULL, INDEX ix_refresh_period(period_start,status)
);
CREATE TABLE market_job_locks (
 lock_name VARCHAR(80) PRIMARY KEY, locked_until TIMESTAMP NULL, owner_token VARCHAR(80) NULL
);
INSERT INTO market_job_locks(lock_name) VALUES('weekly-prices');
CREATE TABLE seasonality_references (
 ingredient_id BIGINT NOT NULL, region_code VARCHAR(16) NOT NULL, months VARCHAR(80) NOT NULL,
 description VARCHAR(500) NOT NULL, source_url VARCHAR(500) NOT NULL, reviewed_at DATE NOT NULL,
 PRIMARY KEY(ingredient_id,region_code), FOREIGN KEY(ingredient_id) REFERENCES ingredients(id)
);
-- A mapping is explicit. Unlisted ingredients remain visible as missing; no category-wide substitution.
INSERT INTO price_product_mappings(ingredient_id,source_id,external_code,expected_name,required_spec,mapping_status,notes)
SELECT id,'BEIJING_FGW',CASE name
 WHEN '番茄' THEN 'E000005' WHEN '土豆' THEN 'E000008' WHEN '黄瓜' THEN 'E000004'
 WHEN '洋葱' THEN 'E000026' WHEN '胡萝卜' THEN 'E000014' WHEN '青椒' THEN 'E000007'
 WHEN '冬瓜' THEN 'E000015' WHEN '菠菜' THEN 'E000016' WHEN '生姜' THEN 'E000031'
 WHEN '大蒜' THEN 'E000029' WHEN '油麦菜' THEN 'E000032' WHEN '大米' THEN 'E000124'
 WHEN '牛腩' THEN 'E001507' WHEN '鸡蛋' THEN 'E000097' WHEN '食用油' THEN 'E000073' END,
 CASE name WHEN '番茄' THEN '西红柿' WHEN '洋葱' THEN '葱头' WHEN '大米' THEN '粳米' WHEN '牛腩' THEN '鲜牛肉' WHEN '食用油' THEN '金龙鱼大豆调和油' ELSE name END,
 CASE name WHEN '牛腩' THEN '牛腩' ELSE NULL END,
 CASE name WHEN '鸡蛋' THEN 'UNIT_UNMATCHED' WHEN '大米' THEN 'REPRESENTATIVE_SPEC' WHEN '食用油' THEN 'REPRESENTATIVE_SPEC' ELSE 'EXACT' END,
 CASE name WHEN '鸡蛋' THEN '来源按重量报价，菜谱按个；没有单枚重量，禁止换算单个价格。'
 WHEN '大米' THEN '以散装粳米作为明确标注的规格参考，其他米种价格可能不同。'
 WHEN '食用油' THEN '以金龙鱼5升桶装大豆调和油作为规格参考，不代表其他油种，也不能改变菜谱过敏限制。'
 ELSE '核对公开品名和规格，未匹配时停止该品种导入。' END
FROM ingredients WHERE name IN ('番茄','土豆','黄瓜','洋葱','胡萝卜','青椒','冬瓜','菠菜','生姜','大蒜','油麦菜','大米','牛腩','鸡蛋','食用油');
-- Only reviewed supply-season references are seeded. Blank months are not inferred from price levels.
INSERT INTO seasonality_references(ingredient_id,region_code,months,description,source_url,reviewed_at)
SELECT id,'110000','10,11,12','北京秋茬露地供应参考（10–12月）；依据农业农村局2026年7月监测报告。不是对每批食材产地的保证。','https://nyncj.beijing.gov.cn/nyj/sjfb/clz90/744091278/index.html','2026-10-05' FROM ingredients WHERE name IN ('菠菜','西兰花','胡萝卜');
INSERT INTO seasonality_references(ingredient_id,region_code,months,description,source_url,reviewed_at)
SELECT id,'110000','10,11,12','北京秋冬设施供应参考（10–12月），设施供应与露地应季区分；具体采收受天气影响。','https://nyncj.beijing.gov.cn/nyj/sjfb/clz90/744091278/index.html','2026-10-05' FROM ingredients WHERE name IN ('番茄','黄瓜');
INSERT INTO seasonality_references(ingredient_id,region_code,months,description,source_url,reviewed_at)
SELECT id,'110000','6','北京大兴露地春茬洋葱6月中下旬上市的地方生产实例，其他产区和年份可能不同。','https://www.beijing.gov.cn/ywdt/gzdt/202503/t20250311_4032002.html','2026-10-05' FROM ingredients WHERE name='洋葱';
