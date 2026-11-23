-- Inventory is a per-workspace balance. Existing rows were assigned to the demo workspace in V34.
ALTER TABLE inventory_balances
    DROP PRIMARY KEY,
    ADD PRIMARY KEY (ingredient_id, workspace_id);

ALTER TABLE inventory_movements
    DROP INDEX uk_inventory_operation_item,
    ADD UNIQUE KEY uk_inventory_workspace_operation_item (workspace_id, operation_key, ingredient_id);
