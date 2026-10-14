-- P1/P2: preserve existing totals as opening lots; never invent historical purchase allocations.
ALTER TABLE purchase_batches ADD COLUMN entry_mode VARCHAR(16) NOT NULL DEFAULT 'BATCH';
ALTER TABLE purchase_batches ADD COLUMN request_hash VARCHAR(64) NULL;
ALTER TABLE purchase_lines ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE purchase_lines ADD COLUMN is_current BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE purchase_lines ADD COLUMN estimated_manually BOOLEAN NOT NULL DEFAULT FALSE;
-- Only the old course demo source can be identified as automatic. Preserve other existing edits.
UPDATE purchase_lines SET estimated_manually=TRUE WHERE estimated_unit_price IS NOT NULL AND COALESCE(price_source,'') NOT LIKE '%课程演示%';

CREATE TABLE inventory_lots (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    ingredient_id BIGINT NOT NULL,
    purchase_line_id BIGINT NULL,
    origin_movement_id BIGINT NULL,
    source_type VARCHAR(32) NOT NULL,
    initial_quantity DECIMAL(14,3) NOT NULL,
    remaining_quantity DECIMAL(14,3) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_inventory_lot_ingredient FOREIGN KEY (ingredient_id) REFERENCES ingredients(id),
    CONSTRAINT fk_inventory_lot_purchase FOREIGN KEY (purchase_line_id) REFERENCES purchase_lines(id),
    CONSTRAINT fk_inventory_lot_origin FOREIGN KEY (origin_movement_id) REFERENCES inventory_movements(id),
    CONSTRAINT ck_inventory_lot_quantities CHECK (initial_quantity > 0 AND remaining_quantity >= 0 AND remaining_quantity <= initial_quantity),
    UNIQUE KEY uk_inventory_lot_origin (origin_movement_id),
    KEY ix_inventory_lot_fifo (ingredient_id,id),
    KEY ix_inventory_lot_purchase (purchase_line_id)
);
INSERT INTO inventory_lots(ingredient_id,source_type,initial_quantity,remaining_quantity)
SELECT ingredient_id,'OPENING',quantity,quantity FROM inventory_balances WHERE quantity>0;

CREATE TABLE inventory_allocations (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lot_id BIGINT NOT NULL,
    movement_id BIGINT NOT NULL,
    meal_id BIGINT NULL,
    source_type VARCHAR(32) NOT NULL,
    quantity DECIMAL(14,3) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_inventory_allocation_lot FOREIGN KEY (lot_id) REFERENCES inventory_lots(id),
    CONSTRAINT fk_inventory_allocation_movement FOREIGN KEY (movement_id) REFERENCES inventory_movements(id),
    CONSTRAINT fk_inventory_allocation_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT ck_inventory_allocation_quantity CHECK (quantity>0),
    UNIQUE KEY uk_inventory_allocation (lot_id,movement_id)
);

CREATE TABLE purchase_operations (
    operation_key VARCHAR(80) NOT NULL PRIMARY KEY,
    meal_id BIGINT NOT NULL,
    line_id BIGINT NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json JSON NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_purchase_operation_meal FOREIGN KEY (meal_id) REFERENCES meals(id),
    CONSTRAINT fk_purchase_operation_line FOREIGN KEY (line_id) REFERENCES purchase_lines(id)
);

-- Stable pending projections for existing unstarted meals; no purchase or inventory facts are created.
UPDATE purchase_batches pb
JOIN (SELECT meal_id,MAX(id) AS latest_id FROM purchase_batches GROUP BY meal_id) last_batch ON last_batch.latest_id=pb.id
JOIN meals m ON m.id=pb.meal_id
SET pb.entry_mode='ITEM'
WHERE m.status IN ('DRAFT','SHOPPING','READY') AND pb.status='OPEN';
INSERT INTO purchase_batches(meal_id,status,entry_mode)
SELECT m.id,'COMPLETED','ITEM' FROM meals m
WHERE m.status IN ('DRAFT','SHOPPING','READY') AND EXISTS (SELECT 1 FROM menu_items mi WHERE mi.meal_id=m.id)
AND NOT EXISTS (SELECT 1 FROM purchase_batches pb WHERE pb.meal_id=m.id AND pb.entry_mode='ITEM');
INSERT INTO purchase_lines(batch_id,ingredient_id,requested_quantity,unit)
SELECT pb.id,i.id,0,i.base_unit FROM purchase_batches pb
JOIN meals m ON m.id=pb.meal_id AND m.status IN ('DRAFT','SHOPPING','READY')
JOIN menu_items mi ON mi.meal_id=m.id
JOIN recipe_ingredients ri ON ri.recipe_id=mi.recipe_id
JOIN ingredients i ON i.id=ri.ingredient_id
WHERE pb.entry_mode='ITEM' AND NOT EXISTS (SELECT 1 FROM purchase_lines pl WHERE pl.batch_id=pb.id AND pl.ingredient_id=i.id)
GROUP BY pb.id,i.id,i.base_unit;
