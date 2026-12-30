package com.homcare.homcare.catalog;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CatalogService {
    public record Category(String code, String name) {}
    public record Area(String id, String name, boolean active) {}
    public record Offering(String id, String categoryCode, String name, String description,
                           long priceVnd, int durationMinutes, boolean active, String unit, int revision,
                           boolean requiresQuote, int repairMinutes, boolean requiresPhotos, boolean autoAssign,
                           int warrantyDays, String warrantyScope) {}

    private static final RowMapper<Area> AREA = (rs, row) -> new Area(
            rs.getString("id"), rs.getString("name"), rs.getInt("active") == 1);
    private static final RowMapper<Offering> OFFERING = (rs, row) -> new Offering(
            rs.getString("id"), rs.getString("category_code"), rs.getString("name"),
            rs.getString("description"), rs.getLong("price_vnd"), rs.getInt("duration_minutes"),
            rs.getInt("active") == 1, rs.getString("unit"), rs.getInt("revision"),
            rs.getBoolean("requires_quote"), rs.getInt("repair_minutes"), rs.getBoolean("requires_photos"),
            rs.getBoolean("auto_assign"), rs.getInt("warranty_days"), rs.getString("warranty_scope"));

    private final JdbcClient jdbc;

    CatalogService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Category> categories() {
        return jdbc.sql("SELECT code, name FROM hc_service_categories ORDER BY code")
                .query((rs, row) -> new Category(rs.getString("code"), rs.getString("name"))).list();
    }

    public List<Area> areas(boolean includeInactive) {
        String filter = includeInactive ? "" : " WHERE active = 1";
        return jdbc.sql("SELECT id, name, active FROM hc_service_areas" + filter + " ORDER BY name, id")
                .query(AREA).list();
    }

    Area saveArea(UUID id, String name, boolean active) {
        String value = name.strip();
        String key = id == null ? UUID.randomUUID().toString() : id.toString();
        String sql = id == null
                ? "INSERT INTO hc_service_areas (id, name, active) VALUES (:id, :name, :active)"
                : "UPDATE hc_service_areas SET name = :name, active = :active WHERE id = :id";
        try {
            int changed = jdbc.sql(sql).param("id", key).param("name", value)
                    .param("active", active ? 1 : 0).update();
            if (changed == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy khu vực.");
            }
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tên khu vực đã tồn tại.");
        }
        return new Area(key, value, active);
    }

    List<Offering> list(String category, String search, boolean includeInactive) {
        String query = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        // Escape LIKE metacharacters so the search box always searches literal text.
        String term = "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_")
                .replace("[", "![") + "%";
        return jdbc.sql("""
                SELECT id, category_code, name, description, price_vnd, duration_minutes, active, unit, revision,
                       requires_quote, repair_minutes, requires_photos, auto_assign, warranty_days, warranty_scope
                FROM hc_services
                WHERE (:includeInactive = 1 OR active = 1)
                  AND (:category = '' OR category_code = :category)
                  AND (LOWER(name) LIKE :term ESCAPE '!' OR LOWER(description) LIKE :term ESCAPE '!')
                ORDER BY name, id
                """).param("includeInactive", includeInactive ? 1 : 0)
                .param("category", category == null ? "" : category).param("term", term)
                .query(OFFERING).list();
    }

    public Offering activeOffering(UUID id) { return offering(id, true); }

    private Offering offering(UUID id, boolean activeOnly) {
        return jdbc.sql("""
                SELECT id, category_code, name, description, price_vnd, duration_minutes, active, unit, revision,
                       requires_quote, repair_minutes, requires_photos, auto_assign, warranty_days, warranty_scope
                FROM hc_services WHERE id = :id AND (:activeOnly = 0 OR active = 1)
                """).param("activeOnly", activeOnly ? 1 : 0).param("id", id.toString()).query(OFFERING).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dịch vụ hiện không nhận đặt."));
    }

    @Transactional
    Offering save(UUID id, ServiceInput input) {
        if (id != null && input.revision() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cần phiên bản dịch vụ khi cập nhật.");
        }
        var category = jdbc.sql("SELECT code FROM hc_service_categories WHERE code = :code")
                .param("code", input.categoryCode()).query(String.class).optional();
        if (category.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhóm dịch vụ không hợp lệ.");
        }
        String key = id == null ? UUID.randomUUID().toString() : id.toString();
        String name = input.name().strip();
        String description = input.description().strip();
        String unit = input.unit() == null ? null : input.unit().strip();
        if (unit != null && unit.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhập đơn vị tính.");
        String sql = id == null
                ? """
                  INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active, unit)
                  VALUES (:id, :category, :name, :description, :price, :minutes, :active, COALESCE(:unit, N'lượt'))
                  """
                : """
                  UPDATE hc_services SET category_code = :category, name = :name, description = :description,
                    price_vnd = :price, duration_minutes = :minutes, active = :active, unit = COALESCE(:unit, unit), revision = revision + 1
                    WHERE id = :id AND revision = :revision
                  """;
        var statement = jdbc.sql(sql).param("unit", unit, java.sql.Types.NVARCHAR);
        if (id != null) statement = statement.param("revision", input.revision());
        int changed = statement.param("id", key).param("category", category.get()).param("name", name)
                .param("description", description).param("price", input.priceVnd())
                .param("minutes", input.durationMinutes()).param("active", input.active() ? 1 : 0).update();
        if (changed == 0) {
            if (id != null) offering(id, false);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dịch vụ đã thay đổi. Hãy mở lại trước khi sửa.");
        }
        // Old clients may omit the new policy fields. Preserve them on an existing service.
        jdbc.sql("""
                UPDATE hc_services SET requires_quote=COALESCE(:quote,requires_quote),
                    repair_minutes=COALESCE(:repair,repair_minutes), requires_photos=COALESCE(:photos,requires_photos),
                    auto_assign=1, warranty_days=COALESCE(:days,warranty_days),
                    warranty_scope=COALESCE(:scope,warranty_scope) WHERE id=:id
                """).param("quote", flag(input.requiresQuote()), java.sql.Types.SMALLINT)
                .param("repair", input.repairMinutes(), java.sql.Types.INTEGER)
                .param("photos", flag(input.requiresPhotos()), java.sql.Types.SMALLINT)
                .param("days", input.warrantyDays(), java.sql.Types.INTEGER)
                .param("scope", input.warrantyScope() == null ? null : input.warrantyScope().strip(), java.sql.Types.NVARCHAR)
                .param("id", key).update();
        return offering(UUID.fromString(key), false);
    }

    private static Integer flag(Boolean value) {
        return value == null ? null : (value ? 1 : 0);
    }
}
