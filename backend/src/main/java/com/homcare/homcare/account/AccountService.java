package com.homcare.homcare.account;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService implements UserDetailsService {
    public enum Role { CUSTOMER, TECHNICIAN, ADMIN }

    public record Account(String id, String email, String fullName, String phone, Role role,
                          boolean mustChangePassword) {}

    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MS = Duration.ofMinutes(15).toMillis();
    private static final String COLUMNS = "id, email, full_name, phone, account_role, must_change_password";
    private static final RowMapper<Account> ACCOUNT_MAPPER = (rs, row) -> new Account(
            rs.getString("id"), rs.getString("email"), rs.getString("full_name"),
            rs.getString("phone"), Role.valueOf(rs.getString("account_role")), rs.getInt("must_change_password") == 1);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    AccountService(JdbcClient jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        return jdbc.sql("""
                SELECT id, email, password_hash, account_role, enabled, session_version, must_change_password,
                       failed_logins, last_failure_ms FROM hc_accounts WHERE email = :email
                """)
                .param("email", normalizeEmail(email))
                .query((rs, row) -> new Login(rs.getString("id"), rs.getString("email"), rs.getString("password_hash"),
                        Role.valueOf(rs.getString("account_role")), rs.getInt("enabled") == 1, rs.getInt("session_version"),
                        rs.getInt("must_change_password") == 1, rs.getInt("failed_logins") >= MAX_FAILURES
                                && rs.getLong("last_failure_ms") > System.currentTimeMillis() - LOCK_MS))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }

    public static final class Login extends User {
        private final String id;
        private final Role role;
        private final int version;
        Login(String id, String email, String hash, Role role, boolean enabled, int version,
              boolean mustChangePassword, boolean locked) {
            super(email, hash, enabled, true, true, !locked,
                    AuthorityUtils.createAuthorityList(mustChangePassword ? "CHANGE_PASSWORD" : "ROLE_" + role));
            this.id = id;
            this.role = role;
            this.version = version;
        }

        public String accountId() {
            return id;
        }
    }

    public void recordLoginFailure(String email) {
        if (email == null || email.isBlank()) return;
        String normalized = normalizeEmail(email);
        if (normalized.length() > 254) return;
        long now = System.currentTimeMillis();
        // Do not extend an active lock. A new failure after the cooldown starts a new count.
        jdbc.sql("""
                UPDATE hc_accounts SET failed_logins=CASE WHEN last_failure_ms<=? THEN 1 ELSE failed_logins+1 END,
                    last_failure_ms=?
                WHERE email=? AND enabled=1 AND (failed_logins<? OR last_failure_ms<=?)
                """).params(now - LOCK_MS, now, normalized, MAX_FAILURES, now - LOCK_MS).update();
    }

    public void clearLoginFailures(Login login) {
        jdbc.sql("""
                UPDATE hc_accounts SET failed_logins=0, last_failure_ms=0
                WHERE id=? AND session_version=? AND failed_logins>0
                """).params(login.id, login.version).update();
    }

    public boolean validSession(Login login) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM hc_accounts
                WHERE id=? AND email=? AND enabled=1 AND account_role=? AND session_version=?
                """).params(login.id, login.getUsername(), login.role.name(), login.version)
                .query(Integer.class).single() == 1;
    }

    public Account get(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM hc_accounts WHERE email = :email")
                .param("email", normalizeEmail(email)).query(ACCOUNT_MAPPER).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    boolean hasAdmin() {
        return jdbc.sql("SELECT COUNT(*) FROM hc_accounts WHERE account_role='ADMIN'")
                .query(Integer.class).single() > 0;
    }

    private static void validatePassword(String password) {
        if (password.isBlank() || password.length() < 10 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Mật khẩu cần ít nhất 10 ký tự và tối đa 72 byte.");
        }
    }

    void changePassword(Login login, String currentPassword, String newPassword) {
        validatePassword(newPassword);
        String hash = jdbc.sql("SELECT password_hash FROM hc_accounts WHERE id=? AND enabled=1 AND session_version=?")
                .params(login.id, login.version).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (currentPassword.getBytes(StandardCharsets.UTF_8).length > 72 || !encoder.matches(currentPassword, hash)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mật khẩu hiện tại không đúng.");
        }
        if (currentPassword.equals(newPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mật khẩu mới phải khác mật khẩu hiện tại.");
        }
        // Compare the session version again so two concurrent changes cannot overwrite one another.
        int changed = jdbc.sql("""
                UPDATE hc_accounts SET password_hash=?, session_version=session_version+1,
                    must_change_password=0, failed_logins=0, last_failure_ms=0
                WHERE id=? AND enabled=1 AND session_version=? AND account_role=?
                """).params(encoder.encode(newPassword), login.id, login.version, login.role.name()).update();
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    Account create(String email, String password, String fullName, String phone, Role role) {
        validatePassword(password);
        email = normalizeEmail(email);
        String id = UUID.randomUUID().toString();
        String name = fullName.strip();
        String contact = phone == null || phone.isBlank() ? null : phone.strip();
        boolean mustChangePassword = role != Role.CUSTOMER;
        try {
            jdbc.sql("""
                    INSERT INTO hc_accounts (id, email, password_hash, full_name, phone, account_role, must_change_password)
                    VALUES (:id, :email, :password, :name, :phone, :role, :mustChange)
                    """).param("id", id).param("email", email).param("password", encoder.encode(password))
                    .param("name", name).param("phone", contact).param("role", role.name())
                    .param("mustChange", mustChangePassword ? 1 : 0).update();
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email đã được sử dụng.");
        }
        return new Account(id, email, name, contact, role, mustChangePassword);
    }

    @Transactional
    Account update(String email, String fullName, String phone) {
        var account = get(email);
        if (account.role() == Role.TECHNICIAN) {
            jdbc.sql("UPDATE hc_technician SET revision=revision+1 WHERE id=?").param(account.id()).update();
        }
        jdbc.sql("UPDATE hc_accounts SET full_name = :name, phone = :phone WHERE email = :email")
                .param("name", fullName.strip()).param("phone", phone == null || phone.isBlank() ? null : phone.strip())
                .param("email", normalizeEmail(email)).update();
        return get(email);
    }

}
