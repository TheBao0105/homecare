ALTER TABLE hc_accounts ADD enabled SMALLINT DEFAULT 1 NOT NULL CHECK (enabled IN (0,1));
ALTER TABLE hc_accounts ADD session_version INT DEFAULT 0 NOT NULL;
ALTER TABLE hc_services ADD unit NVARCHAR(50) DEFAULT N'lượt' NOT NULL;
ALTER TABLE hc_services ADD revision INT DEFAULT 0 NOT NULL;

CREATE TABLE hc_technician (
 id varchar(36) PRIMARY KEY REFERENCES hc_accounts(id), accepting SMALLINT NOT NULL CHECK (accepting IN (0,1)), revision int NOT NULL DEFAULT 0
);
CREATE TABLE hc_technician_skill (
 technician_id varchar(36) REFERENCES hc_technician(id), service_id varchar(36) REFERENCES hc_services(id),
 PRIMARY KEY(technician_id,service_id)
);
CREATE TABLE hc_technician_area (
 technician_id varchar(36) REFERENCES hc_technician(id), area_id varchar(36) REFERENCES hc_service_areas(id),
 PRIMARY KEY(technician_id,area_id)
);
CREATE TABLE hc_technician_shift (
 technician_id varchar(36) REFERENCES hc_technician(id), weekday int NOT NULL CHECK(weekday BETWEEN 1 AND 7),
 start_min int NOT NULL, end_min int NOT NULL, PRIMARY KEY(technician_id,weekday,start_min),
 CHECK(start_min >= 0 AND end_min <= 1440 AND start_min < end_min)
);
CREATE TABLE hc_technician_leave (
 technician_id varchar(36) REFERENCES hc_technician(id), leave_date date NOT NULL,
 start_min int NOT NULL, end_min int NOT NULL, PRIMARY KEY(technician_id,leave_date,start_min),
 CHECK(start_min >= 0 AND end_min <= 1440 AND start_min < end_min)
);
-- Shared allocation calendar. TV2 writes these rows inside its booking transaction.
CREATE TABLE hc_technician_assignment (
 booking_id varchar(64) PRIMARY KEY, technician_id varchar(36) NOT NULL REFERENCES hc_technician(id),
 service_id varchar(36) NOT NULL REFERENCES hc_services(id), area_id varchar(36) NOT NULL REFERENCES hc_service_areas(id),
 starts_on DATE NOT NULL, starts_time TIME NOT NULL, ends_on DATE NOT NULL, ends_time TIME NOT NULL,
 CHECK(ends_on > starts_on OR (ends_on = starts_on AND ends_time > starts_time))
);
CREATE INDEX ix_assignment_time ON hc_technician_assignment(technician_id,ends_on,ends_time);

INSERT INTO hc_technician (id, accepting)
SELECT id, 1 FROM hc_accounts WHERE account_role = 'TECHNICIAN';
