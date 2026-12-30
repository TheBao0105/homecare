package com.homcare.homcare.account;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AddressService {
    public record Address(String id, String areaId, String areaName, String label, String streetAddress,
                          boolean serviceable) {}

    private static final String SELECT = """
            SELECT a.id, a.area_id, z.name AS area_name, a.label, a.street_address, z.active
            FROM hc_customer_addresses a JOIN hc_service_areas z ON a.area_id = z.id
            WHERE a.customer_id = CAST(:customer AS VARCHAR(36)) AND a.archived = 0
            """;
    private static final RowMapper<Address> ADDRESS = (rs, row) -> new Address(
            rs.getString("id"), rs.getString("area_id"), rs.getString("area_name"), rs.getString("label"),
            rs.getString("street_address"), rs.getInt("active") == 1);

    private final JdbcClient jdbc;

    AddressService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Address> list(String customer) {
        return jdbc.sql(SELECT + " ORDER BY a.label, a.id")
                .param("customer", customer).query(ADDRESS).list();
    }

    Address save(String customer, UUID id, AddressInput input) {
        String key = id == null ? UUID.randomUUID().toString() : id.toString();
        if (id != null) {
            get(customer, id);
        }
        String sql = id == null
                ? """
                  INSERT INTO hc_customer_addresses (id, customer_id, area_id, label, street_address, archived)
                  SELECT :id, :customer, z.id, :label, :street, 0
                  FROM hc_service_areas z WHERE z.id = :area
                  """
                : """
                  UPDATE hc_customer_addresses SET area_id = :area, label = :label, street_address = :street
                  WHERE id = :id AND customer_id = :customer AND archived = 0
                      AND EXISTS (SELECT 1 FROM hc_service_areas z WHERE z.id = :area)
                  """;
        int changed = jdbc.sql(sql).param("id", key).param("customer", customer)
                .param("area", input.areaId().toString()).param("label", input.label().strip())
                .param("street", input.streetAddress().strip()).update();
        if (changed == 0) {
            if (id != null) {
                get(customer, id);
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Khu vực đã chọn không tồn tại.");
        }
        return get(customer, UUID.fromString(key));
    }

    Address get(String customer, UUID id) {
        // Match the VARCHAR keys so SQL Server can seek the address without reading other customers' locked rows.
        return jdbc.sql(SELECT + " AND a.id = CAST(:id AS VARCHAR(36))")
                .param("customer", customer).param("id", id.toString())
                .query(ADDRESS).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy địa chỉ."));
    }

    public Address serviceableAddress(String customer, UUID id) {
        Address address = get(customer, id);
        if (!address.serviceable()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Khu vực này hiện chưa được phục vụ.");
        }
        return address;
    }

    void archive(String customer, UUID id) {
        int changed = jdbc.sql("""
                UPDATE hc_customer_addresses SET archived = 1
                WHERE id = :id AND customer_id = :customer AND archived = 0
                """).param("id", id.toString()).param("customer", customer).update();
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy địa chỉ.");
        }
    }
}
