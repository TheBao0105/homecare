CREATE TABLE hc_accounts (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    full_name NVARCHAR(120) NOT NULL,
    phone VARCHAR(20) NULL,
    account_role VARCHAR(16) NOT NULL CHECK (account_role IN ('CUSTOMER', 'TECHNICIAN', 'ADMIN'))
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
    active SMALLINT NOT NULL CHECK (active IN (0, 1))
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
