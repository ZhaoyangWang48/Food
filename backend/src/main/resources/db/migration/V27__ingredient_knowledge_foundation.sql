-- Additive foundation only: existing ingredient IDs and all historical data remain untouched.
-- No legacy text is converted into a confirmed dietary restriction by this migration.
ALTER TABLE person_profiles ADD COLUMN food_requirements_revision BIGINT NOT NULL DEFAULT 0;
CREATE TABLE food_concepts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    concept_type VARCHAR(24) NOT NULL,
    ingredient_id BIGINT NULL,
    display_name VARCHAR(120) NOT NULL,
    composition_kind VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    version BIGINT NOT NULL DEFAULT 0,
    source_note VARCHAR(500) NULL,
    UNIQUE KEY uk_food_concept_ingredient (ingredient_id),
    KEY ix_food_concept_name (display_name, status),
    CONSTRAINT fk_food_concept_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT ck_food_concept_type CHECK (concept_type IN ('INGREDIENT','CATEGORY','DIET_PATTERN')),
    CONSTRAINT ck_food_concept_status CHECK (status IN ('DRAFT','PUBLISHED','RETIRED')),
    CONSTRAINT ck_food_composition_kind CHECK (composition_kind IN ('ATOMIC','COMPOSITE','UNKNOWN')),
    CONSTRAINT ck_food_concept_ingredient CHECK ((concept_type = 'INGREDIENT' AND ingredient_id IS NOT NULL) OR (concept_type <> 'INGREDIENT' AND ingredient_id IS NULL))
);

-- Imported concepts do not assert that aliases, category, or compound ingredients are complete.
INSERT INTO food_concepts(concept_type, ingredient_id, display_name, status, source_note)
SELECT 'INGREDIENT', id, name, 'PUBLISHED', '原有食材目录；关系和配料待审核' FROM ingredients;

CREATE TABLE food_concept_aliases (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    concept_id BIGINT NOT NULL,
    alias_name VARCHAR(120) NOT NULL,
    locale VARCHAR(40) NOT NULL DEFAULT '',
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    source_note VARCHAR(500) NULL,
    reviewed_by VARCHAR(120) NULL,
    reviewed_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_food_alias_concept (concept_id, alias_name, locale),
    KEY ix_food_alias_lookup (alias_name, status),
    CONSTRAINT fk_food_alias_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_food_alias_status CHECK (status IN ('DRAFT','PUBLISHED','RETIRED'))
);

-- Preserve legacy aliases as drafts. Their original list remains in ingredients.aliases;
-- unknown or ambiguous legacy aliases do not become approved matching facts automatically.
INSERT INTO food_concept_aliases(concept_id, alias_name, status, source_note)
SELECT DISTINCT c.id, TRIM(a.alias_name), 'DRAFT', '原有目录别名，待复核'
FROM ingredients i JOIN food_concepts c ON c.ingredient_id=i.id
JOIN JSON_TABLE(CONCAT('[', REPLACE(JSON_QUOTE(i.aliases), '|', '","'), ']'), '$[*]'
    COLUMNS(alias_name VARCHAR(500) PATH '$')) a
WHERE TRIM(a.alias_name) <> '' AND CHAR_LENGTH(TRIM(a.alias_name)) <= 120;

CREATE TABLE food_concept_relations (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    from_concept_id BIGINT NOT NULL,
    to_concept_id BIGINT NOT NULL,
    relation_type VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    source_note VARCHAR(500) NULL,
    reviewed_by VARCHAR(120) NULL,
    reviewed_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_food_relation (from_concept_id, to_concept_id, relation_type),
    KEY ix_food_relation_target (to_concept_id, relation_type, status),
    CONSTRAINT fk_food_relation_from FOREIGN KEY (from_concept_id) REFERENCES food_concepts(id),
    CONSTRAINT fk_food_relation_to FOREIGN KEY (to_concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_food_relation_distinct CHECK (from_concept_id <> to_concept_id),
    CONSTRAINT ck_food_relation_type CHECK (relation_type IN ('MEMBER_OF','DERIVED_FROM','CONTAINS')),
    CONSTRAINT ck_food_relation_status CHECK (status IN ('DRAFT','PUBLISHED','RETIRED'))
);

CREATE TABLE food_composition_reviews (
    concept_id BIGINT NOT NULL PRIMARY KEY,
    coverage VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    source_note VARCHAR(500) NULL,
    reviewed_by VARCHAR(120) NULL,
    reviewed_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_food_composition_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_food_composition_coverage CHECK (coverage IN ('COMPLETE','PARTIAL','UNKNOWN'))
);

CREATE TABLE food_catalog_releases (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    description VARCHAR(500) NOT NULL
);

CREATE TABLE food_catalog_lock (
    id INT NOT NULL PRIMARY KEY,
    CONSTRAINT ck_food_catalog_lock_singleton CHECK (id = 1)
);
INSERT INTO food_catalog_lock(id) VALUES (1);

CREATE TABLE food_catalog_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    release_id BIGINT NOT NULL,
    action VARCHAR(40) NOT NULL,
    subject_id BIGINT NOT NULL,
    detail VARCHAR(1000) NOT NULL,
    source_note VARCHAR(500) NOT NULL,
    reviewed_by VARCHAR(120) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_food_catalog_audit_release FOREIGN KEY (release_id) REFERENCES food_catalog_releases(id)
);

-- Separate owner keys preserve the difference between a profile and each meal snapshot.
CREATE TABLE food_requirement_records (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    profile_id BIGINT NULL,
    participant_id BIGINT NULL,
    source_type VARCHAR(24) NOT NULL,
    concept_id BIGINT NULL,
    original_text VARCHAR(500) NOT NULL DEFAULT '',
    resolution_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    version BIGINT NOT NULL DEFAULT 0,
    KEY ix_food_requirement_profile (profile_id, source_type),
    KEY ix_food_requirement_participant (participant_id, source_type),
    CONSTRAINT fk_food_requirement_profile FOREIGN KEY (profile_id) REFERENCES person_profiles(id),
    CONSTRAINT fk_food_requirement_participant FOREIGN KEY (participant_id) REFERENCES meal_participants(id),
    CONSTRAINT fk_food_requirement_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_food_requirement_owner CHECK ((profile_id IS NULL) <> (participant_id IS NULL)),
    CONSTRAINT ck_food_requirement_source CHECK (source_type IN ('ALLERGY','DIETARY_RESTRICTION','DISLIKE')),
    CONSTRAINT ck_food_requirement_status CHECK (resolution_status IN ('PENDING','CONFIRMED','REJECTED')),
    CONSTRAINT ck_food_requirement_confirmed CHECK (resolution_status <> 'CONFIRMED' OR concept_id IS NOT NULL)
);

CREATE TABLE food_requirement_field_states (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    profile_id BIGINT NULL,
    participant_id BIGINT NULL,
    source_type VARCHAR(24) NOT NULL,
    field_state VARCHAR(24) NOT NULL DEFAULT 'UNSPECIFIED',
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_food_field_profile (profile_id, source_type),
    UNIQUE KEY uk_food_field_participant (participant_id, source_type),
    CONSTRAINT fk_food_field_profile FOREIGN KEY (profile_id) REFERENCES person_profiles(id),
    CONSTRAINT fk_food_field_participant FOREIGN KEY (participant_id) REFERENCES meal_participants(id),
    CONSTRAINT ck_food_field_owner CHECK ((profile_id IS NULL) <> (participant_id IS NULL)),
    CONSTRAINT ck_food_field_source CHECK (source_type IN ('ALLERGY','DIETARY_RESTRICTION','DISLIKE')),
    CONSTRAINT ck_food_field_state CHECK (field_state IN ('UNSPECIFIED','EXPLICIT_NONE','HAS_RECORDS'))
);

CREATE TABLE food_requirement_changes (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    profile_id BIGINT NULL,
    participant_id BIGINT NULL,
    source_type VARCHAR(24) NOT NULL,
    previous_state VARCHAR(24) NOT NULL,
    previous_version BIGINT NOT NULL,
    reason VARCHAR(40) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_food_change_profile FOREIGN KEY (profile_id) REFERENCES person_profiles(id),
    CONSTRAINT fk_food_change_participant FOREIGN KEY (participant_id) REFERENCES meal_participants(id),
    CONSTRAINT ck_food_change_owner CHECK ((profile_id IS NULL) <> (participant_id IS NULL)),
    CONSTRAINT ck_food_change_source CHECK (source_type IN ('ALLERGY','DIETARY_RESTRICTION','DISLIKE'))
);
CREATE TABLE food_requirement_change_entries (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    change_id BIGINT NOT NULL,
    concept_id BIGINT NULL,
    original_text VARCHAR(500) NOT NULL,
    resolution_status VARCHAR(24) NOT NULL,
    CONSTRAINT fk_food_change_entry_change FOREIGN KEY (change_id) REFERENCES food_requirement_changes(id),
    CONSTRAINT fk_food_change_entry_concept FOREIGN KEY (concept_id) REFERENCES food_concepts(id)
);

-- Preserve each original field independently, including explicit-none and empty values.
-- A later reviewed migration can split/map text without relying on the current profile
-- when it is processing a historical participant snapshot.
CREATE TABLE food_legacy_requirement_fields (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    profile_id BIGINT NULL,
    participant_id BIGINT NULL,
    source_type VARCHAR(24) NOT NULL,
    original_text VARCHAR(500) NOT NULL DEFAULT '',
    migration_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    UNIQUE KEY uk_food_legacy_profile (profile_id, source_type),
    UNIQUE KEY uk_food_legacy_participant (participant_id, source_type),
    CONSTRAINT fk_food_legacy_profile FOREIGN KEY (profile_id) REFERENCES person_profiles(id),
    CONSTRAINT fk_food_legacy_participant FOREIGN KEY (participant_id) REFERENCES meal_participants(id),
    CONSTRAINT ck_food_legacy_owner CHECK ((profile_id IS NULL) <> (participant_id IS NULL)),
    CONSTRAINT ck_food_legacy_source CHECK (source_type IN ('ALLERGY','DIETARY_RESTRICTION')),
    CONSTRAINT ck_food_legacy_status CHECK (migration_status IN ('PENDING','REVIEWED','STALE'))
);

INSERT INTO food_legacy_requirement_fields(profile_id, source_type, original_text)
SELECT id, 'ALLERGY', allergies FROM person_profiles
UNION ALL SELECT id, 'DIETARY_RESTRICTION', dietary_restrictions FROM person_profiles;
INSERT INTO food_legacy_requirement_fields(participant_id, source_type, original_text)
SELECT id, 'ALLERGY', allergies FROM meal_participants
UNION ALL SELECT id, 'DIETARY_RESTRICTION', dietary_restrictions FROM meal_participants;

-- Exact explicit-none phrases only. Mixed or unrecognised text stays pending, not safe.
INSERT INTO food_requirement_field_states(profile_id, source_type, field_state)
SELECT profile_id, source_type, CASE WHEN TRIM(original_text) = '' THEN 'UNSPECIFIED'
    WHEN TRIM(original_text) IN ('无','没有','无已知','无过敏','无禁忌','无禁食','无已知过敏') THEN 'EXPLICIT_NONE'
    ELSE 'HAS_RECORDS' END
FROM food_legacy_requirement_fields WHERE profile_id IS NOT NULL;
INSERT INTO food_requirement_field_states(participant_id, source_type, field_state)
SELECT participant_id, source_type, CASE WHEN TRIM(original_text) = '' THEN 'UNSPECIFIED'
    WHEN TRIM(original_text) IN ('无','没有','无已知','无过敏','无禁忌','无禁食','无已知过敏') THEN 'EXPLICIT_NONE'
    ELSE 'HAS_RECORDS' END
FROM food_legacy_requirement_fields WHERE participant_id IS NOT NULL;

INSERT INTO food_requirement_records(profile_id, source_type, original_text, resolution_status)
SELECT f.profile_id, f.source_type, f.original_text, 'PENDING' FROM food_legacy_requirement_fields f
JOIN food_requirement_field_states s ON s.profile_id=f.profile_id AND s.source_type=f.source_type
WHERE f.profile_id IS NOT NULL AND s.field_state='HAS_RECORDS';
INSERT INTO food_requirement_records(participant_id, source_type, original_text, resolution_status)
SELECT f.participant_id, f.source_type, f.original_text, 'PENDING' FROM food_legacy_requirement_fields f
JOIN food_requirement_field_states s ON s.participant_id=f.participant_id AND s.source_type=f.source_type
WHERE f.participant_id IS NOT NULL AND s.field_state='HAS_RECORDS';

INSERT INTO food_requirement_records(profile_id, source_type, concept_id, original_text, resolution_status)
SELECT d.profile_id, 'DISLIKE', c.id, c.display_name, 'CONFIRMED'
FROM person_profile_dislikes d JOIN food_concepts c ON c.ingredient_id=d.ingredient_id;
INSERT INTO food_requirement_records(participant_id, source_type, concept_id, original_text, resolution_status)
SELECT d.participant_id, 'DISLIKE', c.id, c.display_name, 'CONFIRMED'
FROM meal_participant_dislikes d JOIN food_concepts c ON c.ingredient_id=d.ingredient_id;
INSERT INTO food_requirement_field_states(profile_id, source_type, field_state)
SELECT p.id, 'DISLIKE', CASE WHEN EXISTS(SELECT 1 FROM person_profile_dislikes d WHERE d.profile_id=p.id)
    THEN 'HAS_RECORDS' ELSE 'UNSPECIFIED' END FROM person_profiles p;
INSERT INTO food_requirement_field_states(participant_id, source_type, field_state)
SELECT p.id, 'DISLIKE', CASE WHEN EXISTS(SELECT 1 FROM meal_participant_dislikes d WHERE d.participant_id=p.id)
    THEN 'HAS_RECORDS' ELSE 'UNSPECIFIED' END FROM meal_participants p;

CREATE TABLE food_catalog_requests (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    requested_name VARCHAR(120) NOT NULL,
    context_note VARCHAR(500) NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    resolved_concept_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMP NULL,
    reviewed_by VARCHAR(120) NULL,
    review_note VARCHAR(500) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_food_request_concept FOREIGN KEY (resolved_concept_id) REFERENCES food_concepts(id),
    CONSTRAINT ck_food_request_status CHECK (status IN ('PENDING','APPROVED','REJECTED'))
);
