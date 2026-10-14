ALTER TABLE recipes ADD COLUMN catalog_origin VARCHAR(24) NOT NULL DEFAULT 'USER';
UPDATE recipes SET catalog_origin='BUILTIN' WHERE source_note IN ('项目首批人工整理的结构化菜谱','项目首批结构化示例菜谱');
UPDATE recipes SET catalog_origin='SHOWCASE' WHERE source_note='仅用于隔离数据库中的前端验收；时长不是烹饪指导。' AND name IN ('清炒时蔬','香煎鸡胸肉','米饭');
ALTER TABLE recipe_steps
 ADD COLUMN short_title VARCHAR(80) NULL,
 ADD COLUMN heat_level VARCHAR(80) NULL,
 ADD COLUMN technique VARCHAR(500) NULL,
 ADD COLUMN completion_criteria VARCHAR(500) NULL,
 ADD COLUMN troubleshooting VARCHAR(500) NULL,
 ADD COLUMN min_duration_seconds INT NULL,
 ADD COLUMN max_duration_seconds INT NULL,
 ADD COLUMN safety_note VARCHAR(500) NULL;
CREATE TABLE profile_template_copies (
 operation_key VARCHAR(80) PRIMARY KEY, template_id VARCHAR(64) NOT NULL,
 request_hash VARCHAR(64) NOT NULL, profile_id BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_template_copy_profile FOREIGN KEY(profile_id) REFERENCES person_profiles(id)
);
