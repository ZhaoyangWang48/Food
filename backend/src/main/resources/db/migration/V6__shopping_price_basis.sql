CREATE TABLE ingredient_reference_prices (
    ingredient_id BIGINT NOT NULL PRIMARY KEY,
    unit_price DECIMAL(12,4) NOT NULL,
    source_note VARCHAR(120) NOT NULL,
    observed_at DATETIME(3) NOT NULL,
    CONSTRAINT fk_reference_price_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT ck_reference_price_nonnegative CHECK (unit_price >= 0)
);

ALTER TABLE purchase_lines MODIFY estimated_unit_price DECIMAL(12,4) NULL;
ALTER TABLE purchase_lines ADD COLUMN price_updated_at DATETIME(3) NULL;
ALTER TABLE purchase_lines ADD COLUMN actual_unit_price DECIMAL(12,4) NULL;

-- Course demonstration values, not live market quotes. Units are each ingredient's base unit.
INSERT INTO ingredient_reference_prices(ingredient_id,unit_price,source_note,observed_at)
SELECT id, CASE name
    WHEN '番茄' THEN 0.0100 WHEN '鸡蛋' THEN 1.5000 WHEN '食用油' THEN 0.0200
    WHEN '食盐' THEN 0.0030 WHEN '油麦菜' THEN 0.0120 WHEN '大蒜' THEN 0.0200
    END, '课程演示参考值，非实时市场报价', CURRENT_TIMESTAMP(3)
FROM ingredients WHERE name IN ('番茄','鸡蛋','食用油','食盐','油麦菜','大蒜');
