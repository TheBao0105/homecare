package com.homcare.homcare.account;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CustomerAdminService {
    record Customer(String id, String fullName, String email, String phone, boolean enabled) {}
    record Page(List<Customer> items, long total) {}

    private static final String SELECT = "SELECT id, full_name, email, phone, enabled ";
    private static final String CUSTOMERS = "FROM hc_accounts WHERE account_role='CUSTOMER' ";
    private static final String FILTER = CUSTOMERS + """
            AND (:status=-1 OR enabled=:status)
            AND (LOWER(full_name) LIKE :term ESCAPE '!' OR LOWER(email) LIKE :term ESCAPE '!'
                 OR phone LIKE :term ESCAPE '!')
            """;

    private final JdbcClient jdbc;

    CustomerAdminService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Page list(String query, Boolean enabled, int page, int size) {
        String term = "%" + query.strip().toLowerCase(Locale.ROOT).replace("!", "!!")
                .replace("%", "!%").replace("_", "!_").replace("[", "![") + "%";
        int status = enabled == null ? -1 : enabled ? 1 : 0;
        long total = jdbc.sql("SELECT COUNT(*) " + FILTER)
                .param("term", term).param("status", status).query(Long.class).single();
        List<Customer> items = jdbc.sql(SELECT + FILTER + """
                ORDER BY full_name, id OFFSET :skip ROWS FETCH NEXT :size ROWS ONLY
                """).param("term", term).param("status", status)
                .param("skip", (long) page * size).param("size", size).query(Customer.class).list();
        return new Page(items, total);
    }

    @Transactional
    Customer setEnabled(UUID id, boolean enabled) {
        int value = enabled ? 1 : 0;
        jdbc.sql("""
                UPDATE hc_accounts SET enabled=?, session_version=session_version+1
                WHERE id=? AND account_role='CUSTOMER' AND enabled<>?
                """).params(value, id.toString(), value).update();
        return jdbc.sql(SELECT + CUSTOMERS + "AND id=?").param(id.toString()).query(Customer.class)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy khách hàng."));
    }
}
