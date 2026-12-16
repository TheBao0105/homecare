-- TV3: dispatch board, home payment and customer reviews.
-- hc_bookings is the minimal order table the dispatch screen reads. TV2 owns the booking flow and may
-- extend it with later migrations (ALTER TABLE). Do not rename the columns below without updating
-- com.homcare.homcare.dispatch.Bookings.
CREATE TABLE hc_bookings (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    customer_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    service_id VARCHAR(36) NOT NULL REFERENCES hc_services(id),
    area_id VARCHAR(36) NOT NULL REFERENCES hc_service_areas(id),
    service_name NVARCHAR(120) NOT NULL,
    price_vnd BIGINT NOT NULL CHECK (price_vnd BETWEEN 0 AND 1000000000),
    duration_minutes INT NOT NULL CHECK (duration_minutes BETWEEN 15 AND 480),
    address_text NVARCHAR(400) NOT NULL,
    area_name NVARCHAR(120) NOT NULL,
    starts_on DATE NOT NULL,
    starts_time TIME NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','ASSIGNED','IN_PROGRESS','COMPLETED','CANCELLED')),
    technician_id VARCHAR(36) NULL REFERENCES hc_technician(id),
    created_ms BIGINT NOT NULL,
    completed_ms BIGINT NULL,
    revision INT NOT NULL DEFAULT 0
);
CREATE INDEX ix_hc_bookings_board ON hc_bookings(status, starts_on, area_id);
CREATE INDEX ix_hc_bookings_customer ON hc_bookings(customer_id, starts_on);

-- One row per booking. A missing row means UNPAID. Payment state is independent of the booking status.
CREATE TABLE hc_booking_payment (
    booking_id VARCHAR(64) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    status VARCHAR(6) NOT NULL CHECK (status IN ('UNPAID','PAID')),
    amount_vnd BIGINT NOT NULL CHECK (amount_vnd BETWEEN 0 AND 1000000000),
    paid_ms BIGINT NULL,
    recorded_by VARCHAR(36) NULL REFERENCES hc_accounts(id)
);

-- The primary key on booking_id is what limits each order to a single review.
CREATE TABLE hc_booking_review (
    booking_id VARCHAR(64) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    customer_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    rating INT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment NVARCHAR(1000) NULL,
    created_ms BIGINT NOT NULL
);

CREATE TABLE hc_booking_history (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(64) NOT NULL REFERENCES hc_bookings(id),
    at_ms BIGINT NOT NULL,
    actor_id VARCHAR(36) NULL,
    actor_name NVARCHAR(120) NOT NULL,
    action VARCHAR(24) NOT NULL,
    detail NVARCHAR(700) NOT NULL
);
CREATE INDEX ix_hc_booking_history ON hc_booking_history(booking_id, at_ms);
