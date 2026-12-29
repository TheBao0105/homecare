-- TV2: đơn đặt lịch và lịch sử xử lý.
-- Ảnh chụp dịch vụ và địa chỉ được lưu ngay trên đơn để đổi giá hoặc sửa địa chỉ không ảnh hưởng đơn cũ.
-- Thời gian dùng giờ địa phương Việt Nam, tách DATE và TIME giống hc_technician_assignment.
CREATE TABLE hc_bookings (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    customer_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    service_id VARCHAR(36) NOT NULL REFERENCES hc_services(id),
    address_id VARCHAR(36) NOT NULL REFERENCES hc_customer_addresses(id),
    area_id VARCHAR(36) NOT NULL REFERENCES hc_service_areas(id),
    technician_id VARCHAR(36) NULL REFERENCES hc_technician(id),
    service_name NVARCHAR(120) NOT NULL,
    category_code VARCHAR(32) NOT NULL,
    unit NVARCHAR(50) NOT NULL,
    price_vnd BIGINT NOT NULL CHECK (price_vnd >= 0),
    duration_minutes INT NOT NULL CHECK (duration_minutes > 0),
    address_label NVARCHAR(60) NOT NULL,
    street_address NVARCHAR(250) NOT NULL,
    area_name NVARCHAR(120) NOT NULL,
    starts_on DATE NOT NULL,
    starts_time TIME NOT NULL,
    ends_on DATE NOT NULL,
    ends_time TIME NOT NULL,
    customer_note NVARCHAR(500) NOT NULL,
    result_note NVARCHAR(1000) NULL,
    status VARCHAR(16) NOT NULL
        CHECK (status IN ('PENDING', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    revision INT NOT NULL,
    created_ms BIGINT NOT NULL,
    updated_ms BIGINT NOT NULL,
    CHECK (ends_on > starts_on OR (ends_on = starts_on AND ends_time > starts_time))
);

CREATE INDEX ix_hc_bookings_customer ON hc_bookings(customer_id, starts_on);
CREATE INDEX ix_hc_bookings_status ON hc_bookings(status, starts_on);
CREATE INDEX ix_hc_bookings_technician ON hc_bookings(technician_id, status, starts_on);

CREATE TABLE hc_booking_events (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    seq INT NOT NULL,
    action VARCHAR(16) NOT NULL
        CHECK (action IN ('CREATED', 'ASSIGNED', 'REASSIGNED', 'STARTED', 'COMPLETED', 'CANCELLED')),
    from_status VARCHAR(16) NULL,
    to_status VARCHAR(16) NOT NULL,
    actor_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    actor_role VARCHAR(16) NOT NULL,
    technician_id VARCHAR(36) NULL REFERENCES hc_technician(id),
    reason NVARCHAR(500) NULL,
    created_ms BIGINT NOT NULL,
    CONSTRAINT uq_hc_booking_events_seq UNIQUE (booking_id, seq)
);
