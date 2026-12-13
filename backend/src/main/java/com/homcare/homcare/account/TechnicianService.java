package com.homcare.homcare.account;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class TechnicianService {
    public record Shift(
            @JsonProperty(required = true) @Min(1) @Max(7) int weekday,
            @JsonProperty(required = true) @Min(0) int startMin,
            @JsonProperty(required = true) @Max(1440) int endMin) {}

    public record Leave(
            @NotNull LocalDate leaveDate,
            @JsonProperty(required = true) @Min(0) int startMin,
            @JsonProperty(required = true) @Max(1440) int endMin) {}

    public record Rules(
            @NotNull @Size(max = 500) Set<@NotBlank String> skills,
            @NotNull @Size(max = 500) Set<@NotBlank String> areas,
            @NotNull @Size(max = 100) List<@Valid @NotNull Shift> shifts,
            @NotNull @Size(max = 500) List<@Valid @NotNull Leave> leaves) {
        boolean covers(String serviceId, String areaId, LocalDateTime start, LocalDateTime end) {
            if (!skills.contains(serviceId) || !areas.contains(areaId) || !end.isAfter(start))
                return false;
            var date = start.toLocalDate();
            boolean midnight = end.equals(date.plusDays(1).atStartOfDay());
            if (!midnight && !date.equals(end.toLocalDate())) return false;
            int from = start.getHour() * 60 + start.getMinute();
            int until =
                    midnight
                            ? 1440
                            : end.getHour() * 60
                                    + end.getMinute()
                                    + (end.getSecond() != 0 || end.getNano() != 0 ? 1 : 0);
            if (leaves.stream()
                    .anyMatch(
                            l -> l.leaveDate.equals(date) && from < l.endMin && l.startMin < until))
                return false;
            int cursor = from;
            for (var s :
                    shifts.stream()
                            .filter(s -> s.weekday == date.getDayOfWeek().getValue())
                            .sorted(Comparator.comparingInt(Shift::startMin))
                            .toList()) {
                if (s.startMin > cursor) break;
                cursor = Math.max(cursor, s.endMin);
                if (cursor >= until) return true;
            }
            return false;
        }
    }

    public record Input(
            @NotBlank @Size(max = 120) String fullName,
            @Pattern(regexp = "(?:[+0-9][0-9 .()-]{6,19})?") String phone,
            @Email @Size(max = 254) String email,
            @Size(min = 10, max = 72) String password,
            Boolean enabled,
            Boolean accepting,
            @Valid Rules rules,
            Integer revision) {}

    public record Summary(
            String id,
            String fullName,
            String email,
            String phone,
            String role,
            boolean enabled,
            boolean accepting,
            int revision) {}

    public record Assignment(
            String bookingId,
            String serviceId,
            String areaId,
            LocalDateTime startsAt,
            LocalDateTime endsAt) {}

    public record Detail(Summary profile, Rules rules, List<Assignment> assignments) {}

    private static final String BASE =
            """
            SELECT t.id,u.full_name AS full_name,u.email,u.phone,u.account_role AS role,u.enabled,t.accepting,t.revision
            FROM hc_technician t JOIN hc_accounts u ON u.id=t.id
            """;
    private final JdbcClient db;
    private final AccountService accounts;

    TechnicianService(JdbcClient db, AccountService accounts) {
        this.db = db;
        this.accounts = accounts;
    }

    public List<Summary> list(String q, Boolean accepting) {
        String term = q.strip().toLowerCase(Locale.ROOT);
        return db.sql(BASE + " ORDER BY u.full_name").query(Summary.class).list().stream()
                .filter(t -> accepting == null || t.accepting == accepting)
                .filter(
                        t ->
                                (t.fullName + " " + t.phone + " " + t.email)
                                        .toLowerCase(Locale.ROOT)
                                        .contains(term))
                .toList();
    }

    public Detail detail(String id) {
        Summary profile =
                db.sql(BASE + " WHERE t.id=?")
                        .param(id)
                        .query(Summary.class)
                        .optional()
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Không tìm thấy kỹ thuật viên."));
        Rules rules =
                new Rules(
                        new LinkedHashSet<>(
                                db.sql(
                                                "SELECT service_id FROM hc_technician_skill WHERE"
                                                    + " technician_id=?")
                                        .param(id)
                                        .query(String.class)
                                        .list()),
                        new LinkedHashSet<>(
                                db.sql(
                                                "SELECT area_id FROM hc_technician_area WHERE"
                                                    + " technician_id=?")
                                        .param(id)
                                        .query(String.class)
                                        .list()),
                        db.sql(
                                        "SELECT weekday,start_min,end_min FROM hc_technician_shift"
                                            + " WHERE technician_id=? ORDER BY weekday,start_min")
                                .param(id)
                                .query(Shift.class)
                                .list(),
                        db.sql(
                                        "SELECT leave_date,start_min,end_min FROM"
                                            + " hc_technician_leave WHERE technician_id=? ORDER BY"
                                            + " leave_date,start_min")
                                .param(id)
                                .query(Leave.class)
                                .list());
        return new Detail(profile, rules, assignments(id));
    }

    public List<Assignment> assignments(String id) {
        var now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        return db.sql(
                        """
                        SELECT booking_id,service_id,area_id,starts_on,starts_time,ends_on,ends_time
                        FROM hc_technician_assignment WHERE technician_id=?
                          AND (ends_on > ? OR (ends_on = ? AND ends_time > CAST(? AS TIME)))
                        ORDER BY starts_on, starts_time
                        """)
                .params(id, now.toLocalDate(), now.toLocalDate(), now.toLocalTime())
                .query(
                        (rs, row) ->
                                new Assignment(
                                        rs.getString("booking_id"),
                                        rs.getString("service_id"),
                                        rs.getString("area_id"),
                                        rs.getDate("starts_on")
                                                .toLocalDate()
                                                .atTime(rs.getTime("starts_time").toLocalTime()),
                                        rs.getDate("ends_on")
                                                .toLocalDate()
                                                .atTime(rs.getTime("ends_time").toLocalTime())))
                .list();
    }

    private ResponseStatusException conflict(String code, String message, Object details) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT, message);
        error.getBody().setProperty("code", code);
        error.getBody().setProperty("details", details);
        return error;
    }

    private void validate(Rules r, String technicianId) {
        Map<Object, Integer> ends = new HashMap<>();
        for (var s : r.shifts.stream().sorted(Comparator.comparingInt(Shift::startMin)).toList())
            checkInterval(ends, s.weekday, s.startMin, s.endMin);
        for (var l : r.leaves.stream().sorted(Comparator.comparingInt(Leave::startMin)).toList())
            checkInterval(ends, l.leaveDate, l.startMin, l.endMin);
        if (!r.skills.isEmpty()) {
            int matches = db.sql("SELECT COUNT(*) FROM hc_services WHERE id IN (:ids)")
                    .param("ids", r.skills).query(Integer.class).single();
            if (matches != r.skills.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kỹ năng không hợp lệ.");
            }
        }
        if (!r.areas.isEmpty()) {
            // A paused area can remain on the same technician's roster, but cannot be added.
            int matches = db.sql("""
                    SELECT COUNT(*) FROM hc_service_areas a WHERE a.id IN (:ids)
                    AND (a.active=1 OR EXISTS (
                        SELECT 1 FROM hc_technician_area ta
                        WHERE ta.area_id=a.id AND ta.technician_id=:technician
                    ))
                    """).param("ids", r.areas)
                    .param("technician", technicianId, java.sql.Types.VARCHAR)
                    .query(Integer.class).single();
            if (matches != r.areas.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Khu vực làm việc không hợp lệ.");
            }
        }
    }

    private static void checkInterval(Map<Object, Integer> ends, Object key, int from, int to) {
        if (from >= to || from < ends.getOrDefault(key, 0))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Khoảng giờ rỗng, ngược hoặc chồng nhau.");
        ends.put(key, to);
    }

    @Transactional
    public Detail create(Input input) {
        if (input.email == null
                || input.email.isBlank()
                || input.password == null
                || input.password.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Cần email và mật khẩu cho tài khoản mới.");
        var rules =
                input.rules == null
                        ? new Rules(Set.of(), Set.of(), List.of(), List.of())
                        : input.rules;
        validate(rules, null);
        boolean enabled = !Boolean.FALSE.equals(input.enabled);
        boolean accepting = enabled && !Boolean.FALSE.equals(input.accepting);
        String id =
                accounts.create(
                                input.email,
                                input.password,
                                input.fullName,
                                input.phone,
                                AccountService.Role.TECHNICIAN)
                        .id();
        db.sql("UPDATE hc_accounts SET enabled=? WHERE id=?").params(enabled ? 1 : 0, id).update();
        db.sql("INSERT INTO hc_technician(id,accepting) VALUES(?,?)")
                .params(id, accepting ? 1 : 0)
                .update();
        saveRules(id, rules);
        return detail(id);
    }

    @Transactional
    public Detail update(String id, Input input) {
        if (input.rules == null
                || input.enabled == null
                || input.accepting == null
                || input.revision == null
                || input.email != null
                || input.password != null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Kiểm tra phiên bản và các trường cập nhật.");
        // This update serializes calendar changes with TV2's lockCalendar call.
        int rows =
                db.sql(
                                "UPDATE hc_technician SET accepting=?,revision=revision+1 WHERE"
                                    + " id=? AND revision=?")
                        .params(input.enabled && input.accepting ? 1 : 0, id, input.revision)
                        .update();
        if (rows == 0)
            throw conflict(
                    "STALE_TECHNICIAN", "Hồ sơ đã đổi. Vui lòng tải lại.", detail(id).profile);
        validate(input.rules, id);
        var conflicts =
                assignments(id).stream()
                        .filter(
                                a ->
                                        !input.enabled
                                                || !input.rules.covers(
                                                        a.serviceId,
                                                        a.areaId,
                                                        a.startsAt,
                                                        a.endsAt))
                        .toList();
        if (!conflicts.isEmpty())
            throw conflict(
                    "ASSIGNMENT_CONFLICT",
                    "Cần điều phối lại các đơn này trước khi lưu.",
                    conflicts);
        db.sql(
                        "UPDATE hc_accounts SET"
                            + " full_name=?,phone=?,session_version=session_version+CASE WHEN"
                            + " enabled<>? THEN 1 ELSE 0 END,enabled=? WHERE id=?")
                .params(
                        input.fullName.strip(),
                        input.phone == null ? "" : input.phone.strip(),
                        input.enabled ? 1 : 0,
                        input.enabled ? 1 : 0,
                        id)
                .update();
        db.sql("DELETE FROM hc_technician_skill WHERE technician_id=?").param(id).update();
        db.sql("DELETE FROM hc_technician_area WHERE technician_id=?").param(id).update();
        db.sql("DELETE FROM hc_technician_shift WHERE technician_id=?").param(id).update();
        db.sql("DELETE FROM hc_technician_leave WHERE technician_id=?").param(id).update();
        saveRules(id, input.rules);
        return detail(id);
    }

    private void saveRules(String id, Rules r) {
        for (var skill : r.skills)
            db.sql("INSERT INTO hc_technician_skill VALUES(?,?)").params(id, skill).update();
        for (var area : r.areas)
            db.sql("INSERT INTO hc_technician_area VALUES(?,?)").params(id, area).update();
        for (var s : r.shifts)
            db.sql("INSERT INTO hc_technician_shift VALUES(?,?,?,?)")
                    .params(id, s.weekday, s.startMin, s.endMin)
                    .update();
        for (var l : r.leaves)
            db.sql("INSERT INTO hc_technician_leave VALUES(?,?,?,?)")
                    .params(id, l.leaveDate, l.startMin, l.endMin)
                    .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCalendar(String id) {
        if (db.sql("UPDATE hc_technician SET revision=revision WHERE id=?").param(id).update() == 0)
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Không tìm thấy kỹ thuật viên.");
    }

    /**
     * Tests workforce rules only. TV2 checks existing bookings under lockCalendar before assigning.
     */
    public boolean availableByRoster(
            String id, String serviceId, String areaId, LocalDateTime start, LocalDateTime end) {
        var t = detail(id);
        return t.profile.enabled
                && t.profile.accepting
                && t.rules.covers(serviceId, areaId, start, end);
    }
}
