-- V5 owns bookings and their lifecycle.
CREATE INDEX ix_hc_bookings_board ON hc_bookings(status, starts_on, area_id);

-- One row per booking. A missing row means UNPAID. Payment state is independent of the booking status.
CREATE TABLE hc_booking_payment (
    booking_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    status VARCHAR(6) NOT NULL CHECK (status IN ('UNPAID','PAID')),
    amount_vnd BIGINT NOT NULL CHECK (amount_vnd BETWEEN 0 AND 1000000000),
    paid_ms BIGINT NULL,
    recorded_by VARCHAR(36) NULL REFERENCES hc_accounts(id)
);

-- The primary key on booking_id is what limits each order to a single review.
CREATE TABLE hc_booking_review (
    booking_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    customer_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    rating INT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment NVARCHAR(1000) NULL,
    created_ms BIGINT NOT NULL
);

CREATE TABLE hc_booking_history (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    at_ms BIGINT NOT NULL,
    actor_id VARCHAR(36) NULL,
    actor_name NVARCHAR(120) NOT NULL,
    action VARCHAR(24) NOT NULL,
    detail NVARCHAR(700) NOT NULL
);
CREATE INDEX ix_hc_booking_history ON hc_booking_history(booking_id, at_ms);
