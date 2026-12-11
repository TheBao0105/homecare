package com.homcare.homcare.account;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService implements UserDetailsService {
    public enum Role { CUSTOMER, TECHNICIAN, ADMIN }

    public record Account(String id, String email, String fullName, String phone, Role role) {}

    private static final String COLUMNS = "id, email, full_name, phone, account_role";
    private static final RowMapper<Account> ACCOUNT_MAPPER = (rs, row) -> new Account(
            rs.getString("id"), rs.getString("email"), rs.getString("full_name"),
            rs.getString("phone"), Role.valueOf(rs.getString("account_role")));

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
        return jdbc.sql("SELECT email, password_hash, account_role FROM hc_accounts WHERE email = :email")
                .param("email", normalizeEmail(email))
                .query((rs, row) -> User.withUsername(rs.getString("email"))
                        .password(rs.getString("password_hash")).roles(rs.getString("account_role")).build())
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }

    public Account get(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM hc_accounts WHERE email = :email")
                .param("email", normalizeEmail(email)).query(ACCOUNT_MAPPER).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    Account create(String email, String password, String fullName, String phone, Role role) {
        if (password.isBlank() || password.length() < 10 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Mật khẩu cần ít nhất 10 ký tự và tối đa 72 byte.");
        }
        email = normalizeEmail(email);
        String id = UUID.randomUUID().toString();
        String name = fullName.strip();
        String contact = phone == null || phone.isBlank() ? null : phone.strip();
        try {
            jdbc.sql("""
                    INSERT INTO hc_accounts (id, email, password_hash, full_name, phone, account_role)
                    VALUES (:id, :email, :password, :name, :phone, :role)
                    """).param("id", id).param("email", email).param("password", encoder.encode(password))
                    .param("name", name).param("phone", contact).param("role", role.name()).update();
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email đã được sử dụng.");
        }
        return new Account(id, email, name, contact, role);
    }

    Account update(String email, String fullName, String phone) {
        jdbc.sql("UPDATE hc_accounts SET full_name = :name, phone = :phone WHERE email = :email")
                .param("name", fullName.strip()).param("phone", phone == null || phone.isBlank() ? null : phone.strip())
                .param("email", normalizeEmail(email)).update();
        return get(email);
    }

    List<Account> technicians() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM hc_accounts WHERE account_role = 'TECHNICIAN' ORDER BY full_name, id")
                .query(ACCOUNT_MAPPER).list();
    }
}
