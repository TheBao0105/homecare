CREATE TABLE hc_accounts (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    full_name NVARCHAR(120) NOT NULL,
    phone VARCHAR(20) NULL,
    account_role VARCHAR(16) NOT NULL CHECK (account_role IN ('CUSTOMER', 'TECHNICIAN', 'ADMIN')),
    enabled SMALLINT DEFAULT 1 NOT NULL CHECK (enabled IN (0,1)),
    session_version INT DEFAULT 0 NOT NULL,
    must_change_password SMALLINT DEFAULT 0 NOT NULL CHECK (must_change_password IN (0,1)),
    failed_logins INT DEFAULT 0 NOT NULL CHECK (failed_logins >= 0),
    last_failure_ms BIGINT DEFAULT 0 NOT NULL
);

CREATE TABLE hc_service_categories (
    code VARCHAR(32) NOT NULL PRIMARY KEY,
    name NVARCHAR(100) NOT NULL
);

CREATE TABLE hc_service_areas (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    name NVARCHAR(120) NOT NULL UNIQUE,
    active SMALLINT NOT NULL CHECK (active IN (0, 1))
);

CREATE TABLE hc_services (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    category_code VARCHAR(32) NOT NULL REFERENCES hc_service_categories(code),
    name NVARCHAR(120) NOT NULL,
    description NVARCHAR(1500) NOT NULL,
    price_vnd BIGINT NOT NULL CHECK (price_vnd BETWEEN 0 AND 1000000000),
    duration_minutes INT NOT NULL CHECK (duration_minutes BETWEEN 15 AND 480),
    active SMALLINT NOT NULL CHECK (active IN (0, 1)),
    unit NVARCHAR(50) DEFAULT N'lượt' NOT NULL,
    revision INT DEFAULT 0 NOT NULL,
    requires_quote SMALLINT DEFAULT 0 NOT NULL CHECK (requires_quote IN (0,1)),
    repair_minutes INT DEFAULT 90 NOT NULL CHECK (repair_minutes BETWEEN 15 AND 480),
    requires_photos SMALLINT DEFAULT 0 NOT NULL CHECK (requires_photos IN (0,1)),
    auto_assign SMALLINT DEFAULT 0 NOT NULL CHECK (auto_assign IN (0,1)),
    warranty_days INT DEFAULT 0 NOT NULL CHECK (warranty_days BETWEEN 0 AND 3650),
    warranty_scope NVARCHAR(300) DEFAULT N'' NOT NULL
);

CREATE TABLE hc_customer_addresses (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    customer_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    area_id VARCHAR(36) NOT NULL REFERENCES hc_service_areas(id),
    label NVARCHAR(60) NOT NULL,
    street_address NVARCHAR(250) NOT NULL,
    archived SMALLINT NOT NULL CHECK (archived IN (0, 1))
);

CREATE INDEX ix_hc_services_category ON hc_services(category_code, active);
CREATE INDEX ix_hc_addresses_owner ON hc_customer_addresses(customer_id, archived);

INSERT INTO hc_service_categories (code, name) VALUES
    ('cleaning', N'Vệ sinh'),
    ('repair', N'Sửa chữa'),
    ('maintenance', N'Bảo trì');

CREATE TABLE hc_technician (
    id VARCHAR(36) PRIMARY KEY REFERENCES hc_accounts(id),
    accepting SMALLINT NOT NULL CHECK (accepting IN (0,1)),
    revision INT NOT NULL DEFAULT 0
);

CREATE TABLE hc_technician_skill (
    technician_id VARCHAR(36) REFERENCES hc_technician(id),
    service_id VARCHAR(36) REFERENCES hc_services(id),
    PRIMARY KEY(technician_id,service_id)
);
CREATE UNIQUE INDEX uq_technician_service ON hc_technician_skill(technician_id);

CREATE TABLE hc_technician_area (
    technician_id VARCHAR(36) REFERENCES hc_technician(id),
    area_id VARCHAR(36) REFERENCES hc_service_areas(id),
    PRIMARY KEY(technician_id,area_id)
);

CREATE TABLE hc_technician_shift (
    technician_id VARCHAR(36) REFERENCES hc_technician(id),
    weekday INT NOT NULL CHECK(weekday BETWEEN 1 AND 7),
    start_min INT NOT NULL,
    end_min INT NOT NULL,
    PRIMARY KEY(technician_id,weekday,start_min),
    CHECK(start_min >= 0 AND end_min <= 1440 AND start_min < end_min)
);

CREATE TABLE hc_technician_leave (
    technician_id VARCHAR(36) REFERENCES hc_technician(id), leave_date date NOT NULL,
    start_min INT NOT NULL,
    end_min INT NOT NULL,
    PRIMARY KEY(technician_id,leave_date,start_min),
    CHECK(start_min >= 0 AND end_min <= 1440 AND start_min < end_min)
);

-- Shared allocation calendar. Updated in the booking transaction.
CREATE TABLE hc_technician_assignment (
    booking_id VARCHAR(64) PRIMARY KEY,
    technician_id VARCHAR(36) NOT NULL REFERENCES hc_technician(id),
    service_id VARCHAR(36) NOT NULL REFERENCES hc_services(id),
    area_id VARCHAR(36) NOT NULL REFERENCES hc_service_areas(id),
    starts_on DATE NOT NULL,
    starts_time TIME NOT NULL,
    ends_on DATE NOT NULL,
    ends_time TIME NOT NULL,
    CHECK(ends_on > starts_on OR (ends_on = starts_on AND ends_time > starts_time))
);
CREATE INDEX ix_assignment_time ON hc_technician_assignment(technician_id,ends_on,ends_time);

-- Đơn đặt lịch và lịch sử xử lý.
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
    work_kind VARCHAR(12) DEFAULT 'STANDARD' NOT NULL
        CHECK (work_kind IN ('STANDARD','SURVEY','REPAIR','REWORK')),
    repair_minutes INT DEFAULT 90 NOT NULL,
    requires_photos SMALLINT DEFAULT 0 NOT NULL CHECK (requires_photos IN (0,1)),
    cash_requested_ms BIGINT NULL,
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

-- Schedule changes share the order's event sequence without rewriting the status ledger.
CREATE TABLE hc_booking_reschedules (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    seq INT NOT NULL,
    actor_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED')),
    technician_id VARCHAR(36) NULL REFERENCES hc_technician(id),
    previous_start VARCHAR(19) NOT NULL,
    new_start VARCHAR(19) NOT NULL,
    reason NVARCHAR(600) NOT NULL,
    created_ms BIGINT NOT NULL,
    CONSTRAINT uq_booking_reschedule_seq UNIQUE (booking_id, seq)
);

CREATE TABLE hc_quotes (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    version_no INT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    technician_id VARCHAR(36) NOT NULL REFERENCES hc_technician(id),
    status VARCHAR(24) NOT NULL CHECK (status IN ('SENT','APPROVED','PARTIALLY_APPROVED','REJECTED','SUPERSEDED')),
    total_vnd BIGINT NOT NULL CHECK (total_vnd BETWEEN 0 AND 1000000000),
    approved_vnd BIGINT NULL,
    created_ms BIGINT NOT NULL,
    decided_ms BIGINT NULL,
    decided_by VARCHAR(36) NULL REFERENCES hc_accounts(id),
    CONSTRAINT uq_quote_version UNIQUE (booking_id, version_no),
    CONSTRAINT uq_quote_request UNIQUE (booking_id, request_id)
);

CREATE TABLE hc_quote_items (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    quote_id VARCHAR(36) NOT NULL REFERENCES hc_quotes(id),
    line_no INT NOT NULL,
    item_type VARCHAR(16) NOT NULL CHECK (item_type IN ('LABOR','MATERIAL','PART')),
    description NVARCHAR(180) NOT NULL,
    unit NVARCHAR(30) NOT NULL,
    quantity INT NOT NULL CHECK (quantity BETWEEN 1 AND 10000),
    unit_price BIGINT NOT NULL CHECK (unit_price BETWEEN 0 AND 1000000000),
    approved SMALLINT NULL CHECK (approved IN (0,1)),
    CONSTRAINT uq_quote_line UNIQUE (quote_id, line_no)
);

-- Keep the survey's trade and service area for the second visit. Each visit has its own duration and price.
CREATE TABLE hc_repair_bookings (
    survey_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    quote_id VARCHAR(36) NOT NULL UNIQUE REFERENCES hc_quotes(id),
    repair_id VARCHAR(36) NOT NULL UNIQUE REFERENCES hc_bookings(id)
);

CREATE TABLE hc_auto_assignment_attempts (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    requested_by VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    technician_id VARCHAR(36) NULL REFERENCES hc_technician(id),
    outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('QUEUED','ASSIGNED','MANUAL','SKIPPED','FAILED')),
    detail NVARCHAR(400) NOT NULL,
    created_ms BIGINT NOT NULL,
    finished_ms BIGINT NULL
);
CREATE INDEX ix_auto_booking ON hc_auto_assignment_attempts(booking_id,created_ms);
CREATE INDEX ix_auto_queue ON hc_auto_assignment_attempts(outcome,created_ms);

-- One immutable coverage snapshot per completed job, including those with no coverage (0).
CREATE TABLE hc_warranties (
    booking_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    issued_on DATE NOT NULL,
    expires_on DATE NOT NULL,
    warranty_days INT NOT NULL,
    warranty_scope NVARCHAR(300) NOT NULL
);

CREATE TABLE hc_complaints (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL REFERENCES hc_bookings(id),
    request_id VARCHAR(36) NOT NULL,
    category VARCHAR(24) NOT NULL CHECK (category IN ('QUALITY','DAMAGE','BILLING','CONDUCT','OTHER')),
    description NVARCHAR(1500) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','PROCESSING','RESOLVED','CLOSED')),
    handler_id VARCHAR(36) NULL REFERENCES hc_accounts(id),
    decision VARCHAR(12) NULL CHECK (decision IN ('APPROVED','REJECTED')),
    decision_reason NVARCHAR(500) NULL,
    created_ms BIGINT NOT NULL,
    updated_ms BIGINT NOT NULL,
    CONSTRAINT uq_complaint_request UNIQUE (booking_id, request_id)
);
CREATE INDEX ix_complaint_inbox ON hc_complaints(status,updated_ms);

CREATE TABLE hc_complaint_history (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    complaint_id VARCHAR(36) NOT NULL REFERENCES hc_complaints(id),
    seq INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    actor_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    message NVARCHAR(1000) NOT NULL,
    internal_note NVARCHAR(1000) NOT NULL DEFAULT N'',
    created_ms BIGINT NOT NULL,
    CONSTRAINT uq_complaint_seq UNIQUE (complaint_id,seq)
);

CREATE TABLE hc_reworks (
    complaint_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_complaints(id),
    booking_id VARCHAR(36) NOT NULL UNIQUE REFERENCES hc_bookings(id)
);

CREATE TABLE hc_notifications (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    recipient_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    event_key VARCHAR(130) NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    booking_id VARCHAR(36) NULL REFERENCES hc_bookings(id),
    message NVARCHAR(350) NOT NULL,
    created_ms BIGINT NOT NULL,
    read_ms BIGINT NULL,
    complaint_id VARCHAR(36) NULL REFERENCES hc_complaints(id),
    CONSTRAINT uq_notification_event UNIQUE (recipient_id, event_key)
);
CREATE INDEX ix_notification_inbox ON hc_notifications(recipient_id, created_ms, id);

-- Keep private images and their ownership in one transaction. No public upload directory.
CREATE TABLE hc_booking_attachments (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NULL REFERENCES hc_bookings(id),
    owner_id VARCHAR(36) NOT NULL REFERENCES hc_accounts(id),
    request_id VARCHAR(36) NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('CUSTOMER_REQUEST','BEFORE','AFTER','COMPLAINT')),
    media_type VARCHAR(16) NOT NULL CHECK (media_type IN ('image/jpeg','image/png')),
    created_ms BIGINT NOT NULL,
    image_data VARBINARY(MAX) NOT NULL,
    complaint_id VARCHAR(36) NULL REFERENCES hc_complaints(id),
    CONSTRAINT uq_attachment_request UNIQUE (owner_id,request_id)
);
CREATE INDEX ix_photo_order ON hc_booking_attachments(booking_id,kind,created_ms);

-- One stable transfer reference per order. A QR request is not proof of payment.
CREATE TABLE hc_sepay_requests (
    booking_id VARCHAR(36) NOT NULL PRIMARY KEY REFERENCES hc_bookings(id),
    payment_code VARCHAR(14) NOT NULL UNIQUE
);

CREATE TABLE hc_sepay_receipts (
    transaction_id BIGINT NOT NULL PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL UNIQUE REFERENCES hc_sepay_requests(booking_id),
    sepay_mode VARCHAR(4) NULL CHECK (sepay_mode IN ('TEST', 'LIVE'))
);
