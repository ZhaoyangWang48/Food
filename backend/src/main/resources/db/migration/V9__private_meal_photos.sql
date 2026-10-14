CREATE TABLE meal_photos (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    object_key VARCHAR(200) NOT NULL,
    mime_type VARCHAR(40) NOT NULL,
    byte_size INT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMP NULL,
    CONSTRAINT fk_meal_photos_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    UNIQUE KEY uk_meal_photo_object (object_key),
    INDEX idx_meal_photo_meal (meal_id, status)
);
