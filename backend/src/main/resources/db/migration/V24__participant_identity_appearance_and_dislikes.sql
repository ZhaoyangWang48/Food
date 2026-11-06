ALTER TABLE person_profiles
 ADD COLUMN gender VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED',
 ADD COLUMN avatar_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO',
 ADD COLUMN avatar_key VARCHAR(80) NULL;
ALTER TABLE meal_participants
 ADD COLUMN participant_key CHAR(36) NULL,
 ADD COLUMN gender VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED',
 ADD COLUMN avatar_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO',
 ADD COLUMN avatar_key VARCHAR(80) NULL,
 ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE,
 ADD COLUMN sort_order INT NOT NULL DEFAULT 0;
-- Every historical snapshot receives its own identity; never import today's profile values.
UPDATE meal_participants SET participant_key=UUID();
ALTER TABLE meal_participants MODIFY COLUMN participant_key CHAR(36) NOT NULL DEFAULT (UUID());
CREATE UNIQUE INDEX uk_meal_participant_key ON meal_participants(participant_key);
CREATE TABLE person_profile_dislikes (
 profile_id BIGINT NOT NULL,
 ingredient_id BIGINT NOT NULL,
 PRIMARY KEY(profile_id,ingredient_id),
 CONSTRAINT fk_profile_dislike_person FOREIGN KEY(profile_id) REFERENCES person_profiles(id),
 CONSTRAINT fk_profile_dislike_ingredient FOREIGN KEY(ingredient_id) REFERENCES ingredients(id)
);
CREATE TABLE meal_participant_dislikes (
 participant_id BIGINT NOT NULL,
 ingredient_id BIGINT NOT NULL,
 PRIMARY KEY(participant_id,ingredient_id),
 CONSTRAINT fk_participant_dislike_person FOREIGN KEY(participant_id) REFERENCES meal_participants(id),
 CONSTRAINT fk_participant_dislike_ingredient FOREIGN KEY(ingredient_id) REFERENCES ingredients(id)
);
