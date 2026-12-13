-- Existing accounts retain their passwords. New staff accounts opt in on creation.
ALTER TABLE hc_accounts ADD must_change_password SMALLINT DEFAULT 0 NOT NULL CHECK (must_change_password IN (0,1));
ALTER TABLE hc_accounts ADD failed_logins INT DEFAULT 0 NOT NULL CHECK (failed_logins >= 0);
ALTER TABLE hc_accounts ADD last_failure_ms BIGINT DEFAULT 0 NOT NULL;
