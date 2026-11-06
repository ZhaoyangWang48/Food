CREATE TABLE meal_tickets (
    meal_id BIGINT PRIMARY KEY,
    revision BIGINT NOT NULL,
    snapshot_json JSON NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_ticket_meal FOREIGN KEY (meal_id) REFERENCES meals(id)
);
CREATE TABLE meal_ticket_requests (
    meal_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    response_json JSON NOT NULL,
    PRIMARY KEY (meal_id, request_id),
    CONSTRAINT fk_ticket_request_meal FOREIGN KEY (meal_id) REFERENCES meals(id)
);
