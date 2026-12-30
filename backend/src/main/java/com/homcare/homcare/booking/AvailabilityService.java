package com.homcare.homcare.booking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homcare.homcare.account.AddressService;
import com.homcare.homcare.account.TechnicianService;
import com.homcare.homcare.account.TechnicianService.*;
import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.catalog.CatalogService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AvailabilityService {
    record Slot(LocalDateTime startsAt, LocalDateTime endsAt) {}
    record Day(String zone, List<Slot> slots) {}
    enum Purpose { RESCHEDULE, REPAIR, REWORK }

    private record Window(String owner, String address, String service, String area, int minutes,
                          String onlyTechnician, String except) {}
    private record ShiftRow(String id, Shift shift) {}
    private record LeaveRow(String id, Leave leave) {}
    private record Busy(String id, LocalDateTime start, LocalDateTime end) {
        boolean overlaps(LocalDateTime from, LocalDateTime until) {
            return from.isBefore(end) && start.isBefore(until);
        }
    }
    private record Worker(Rules rules, List<Busy> jobs) {}
    private record Calendar(Window window, List<Busy> customer, List<Worker> workers) {
        boolean staffed(LocalDateTime start, LocalDateTime end) {
            return workers.stream().anyMatch(w -> w.rules.covers(window.service, window.area, start, end)
                    && w.jobs.stream().noneMatch(job -> job.overlaps(start, end)));
        }
    }

    private final JdbcClient db;
    private final CatalogService catalog;
    private final AddressService addresses;
    private final TechnicianService team;
    private final BookingStore store;
    private final BookingPolicy policy;

    AvailabilityService(JdbcClient db, CatalogService catalog, AddressService addresses,
                        TechnicianService team, BookingStore store, BookingPolicy policy) {
        this.db = db;
        this.catalog = catalog;
        this.addresses = addresses;
        this.team = team;
        this.store = store;
        this.policy = policy;
    }

    @Transactional(readOnly = true)
    public Day available(String owner, UUID serviceId, UUID addressId, LocalDate day) {
        var offering = catalog.activeOffering(serviceId);
        var address = addresses.serviceableAddress(owner, addressId);
        return day(new Window(owner, address.id(), offering.id(), address.areaId(),
                offering.durationMinutes(), "", ""), day);
    }

    @Transactional(readOnly = true)
    public Day available(String owner, String bookingId, Purpose purpose, LocalDate day) {
        var b = store.require(bookingId, row -> row.ownedBy(owner));
        boolean move = purpose == Purpose.RESCHEDULE;
        if (move) requireChangeable(b);
        if (!move && (b.status() != BookingStatus.COMPLETED
                || (purpose == Purpose.REPAIR && !"SURVEY".equals(b.workKind())))) {
            throw BookingStore.conflict("INVALID_VISIT", "Đơn chưa đủ điều kiện để chọn lịch tiếp theo.");
        }
        int minutes = purpose == Purpose.REPAIR ? b.repairMinutes() : b.durationMinutes();
        return day(new Window(owner, b.addressId(), b.serviceId(), b.areaId(), minutes,
                move && b.technician() != null ? b.technician().id() : "", move ? b.id() : ""), day);
    }

    void requireChangeable(Booking b) {
        if (!policy.customerMayCancel(b.status(), b.startsAt())) {
            throw BookingStore.conflict("CANNOT_RESCHEDULE", "Đơn đã qua hạn đổi giờ hoặc không còn chờ thực hiện.");
        }
    }

    private Day day(Window w, LocalDate day) {
        var rules = policy.rules();
        LocalDateTime now = policy.now();
        if (day.isBefore(now.toLocalDate()) || day.isAfter(now.toLocalDate().plusDays(rules.horizonDays()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ngày chọn nằm ngoài thời hạn đặt dịch vụ.");
        }
        var calendar = calendar(w, day);
        List<Slot> slots = new ArrayList<>();
        var latest = day.atTime(rules.closeTime()).minusMinutes(w.minutes);
        for (var start = day.atTime(rules.openTime()); !start.isAfter(latest); start = start.plusMinutes(rules.slotMinutes())) {
            var from = start;
            var end = from.plusMinutes(w.minutes);
            if (!from.isBefore(now.plusMinutes(rules.leadMinutes()))
                    && calendar.customer.stream().noneMatch(b -> b.overlaps(from, end))
                    && calendar.staffed(from, end)) slots.add(new Slot(from, end));
        }
        return new Day(BookingPolicy.ZONE.getId(), slots);
    }

    /** All new visits and changes serialize on the same address before checking overlaps. */
    void lockAddress(String owner, String address) {
        if (db.sql("UPDATE hc_customer_addresses SET archived=archived WHERE id=CAST(? AS VARCHAR(36)) AND customer_id=?")
                .params(address, owner).update() != 1) throw BookingStore.notFound();
    }

    LocalDateTime verify(String owner, String address, int minutes, LocalDateTime start, Booking previous) {
        LocalDateTime end = policy.checkRequestedSlot(start, minutes);
        String except = previous == null ? "" : previous.id();
        if (store.customerHasOverlap(owner, address, start, end, except)) {
            throw BookingStore.conflict("DUPLICATE_BOOKING", "Bạn đã có lịch hẹn trùng khung giờ tại địa chỉ này.");
        }
        if (previous != null && previous.technician() != null) {
            String id = previous.technician().id();
            team.lockCalendar(id);
            // A time change keeps the original worker, including visits booked before specialization.
            var worker = team.detail(id);
            boolean staffed = worker.profile().enabled() && worker.profile().accepting()
                    && worker.rules().coversShift(previous.areaId(), start, end)
                    && store.calendarConflicts(id, start, end, except).isEmpty();
            if (!staffed) throw slotUnavailable();
        }
        return end;
    }

    static ResponseStatusException slotUnavailable() {
        return BookingStore.conflict("SLOT_UNAVAILABLE",
                "Khung giờ này không còn thợ phù hợp. Vui lòng chọn giờ khác.");
    }

    // Fetch a day's relevant shifts, leave and jobs in batches, never once per 15-minute slot.
    private static final String ELIGIBLE = """
            SELECT s.technician_id FROM hc_technician_skill s
            JOIN hc_technician_area a ON a.technician_id=s.technician_id
            JOIN hc_technician t ON t.id=s.technician_id JOIN hc_accounts u ON u.id=t.id
            WHERE a.area_id=:area AND t.accepting=1 AND u.enabled=1 AND u.account_role='TECHNICIAN'
                AND ((:onlyId='' AND s.service_id=:service) OR (:onlyId<>'' AND t.id=:onlyId))
            """;

    private JdbcClient.StatementSpec roster(String select, Window w) {
        return db.sql(select + " AND technician_id IN (" + ELIGIBLE + ")")
                .param("service", w.service).param("area", w.area).param("onlyId", w.onlyTechnician);
    }

    private Calendar calendar(Window w, LocalDate date) {
        int weekday = date.getDayOfWeek().getValue();
        var shifts = roster("SELECT technician_id,start_min,end_min FROM hc_technician_shift WHERE weekday=:weekday", w)
                .param("weekday", weekday).query((rs, i) -> new ShiftRow(rs.getString(1),
                        new Shift(weekday, rs.getInt(2), rs.getInt(3)))).list().stream()
                .collect(Collectors.groupingBy(ShiftRow::id, Collectors.mapping(ShiftRow::shift, Collectors.toList())));
        if (shifts.isEmpty()) return new Calendar(w, List.of(), List.of());
        var leaves = roster("SELECT technician_id,start_min,end_min FROM hc_technician_leave WHERE leave_date=:day", w)
                .param("day", date).query((rs, i) -> new LeaveRow(rs.getString(1),
                        new Leave(date, rs.getInt(2), rs.getInt(3)))).list().stream()
                .collect(Collectors.groupingBy(LeaveRow::id, Collectors.mapping(LeaveRow::leave, Collectors.toList())));
        var jobs = busy(roster("""
                SELECT technician_id, starts_on, starts_time, ends_on, ends_time FROM hc_technician_assignment
                WHERE starts_on<=:day AND ends_on>=:day AND booking_id<>:except
                """, w), date, w.except).stream().collect(Collectors.groupingBy(Busy::id));
        var customer = busy(db.sql("""
                SELECT customer_id, starts_on, starts_time, ends_on, ends_time FROM hc_bookings
                WHERE customer_id=:owner AND address_id=:address AND status IN ('PENDING','CONFIRMED','IN_PROGRESS')
                  AND starts_on<=:day AND ends_on>=:day AND id<>:except
                """).param("owner", w.owner).param("address", w.address), date, w.except);
        var workers = shifts.entrySet().stream().map(e -> new Worker(
                new Rules(Set.of(w.service), Set.of(w.area), e.getValue(), leaves.getOrDefault(e.getKey(), List.of())),
                jobs.getOrDefault(e.getKey(), List.of()))).toList();
        return new Calendar(w, customer, workers);
    }

    private List<Busy> busy(JdbcClient.StatementSpec sql, LocalDate day, String except) {
        return sql.param("day", day).param("except", except).query((rs, i) -> new Busy(rs.getString(1),
                rs.getDate(2).toLocalDate().atTime(rs.getTime(3).toLocalTime()),
                rs.getDate(4).toLocalDate().atTime(rs.getTime(5).toLocalTime()))).list();
    }
}
