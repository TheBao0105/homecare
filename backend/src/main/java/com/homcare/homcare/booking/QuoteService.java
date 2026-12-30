package com.homcare.homcare.booking;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.booking.BookingStore.Booking;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
class QuoteService {
    enum Type { LABOR, MATERIAL, PART }
    record LineInput(@NotNull Type type, @NotBlank @Size(max = 180) String description,
                     @NotBlank @Size(max = 30) String unit, @NotNull @Min(1) @Max(10000) Integer quantity,
                     @NotNull @Min(0) @Max(1_000_000_000) Long unitPrice) {
        long subtotal() { return unitPrice * quantity; }
    }
    record Submit(@NotNull UUID requestId, @NotNull @Min(0) Integer expectedVersion,
                  @NotEmpty @Size(max = 40) List<@NotNull @Valid LineInput> items) {}
    record Choice(@NotNull UUID itemId, @NotNull Boolean approved) {}
    record Decision(@NotEmpty @Size(max = 40) List<@NotNull @Valid Choice> items) {}
    record Visit(@NotNull @Min(1) Integer version, @NotNull LocalDateTime startsAt) {}
    record Line(String id, String type, String description, String unit, int quantity, long unitPrice, Boolean approved) {}
    record Quote(String id, int version, String status, long totalVnd, Long approvedVnd, long createdMs, Long decidedMs,
                 String technicianName, String decidedBy, List<Line> items) {}
    record Summary(String surveyId, String repairId, String repairStatus, long surveyFee, int repairMinutes, List<Quote> quotes) {}
    record Linked(String id) {}

    private final JdbcClient db;
    private final BookingStore store;
    private final CustomerBookingService bookings;
    private final Notifications notifications;

    QuoteService(JdbcClient db, BookingStore store, CustomerBookingService bookings, Notifications notifications) {
        this.db = db;
        this.store = store;
        this.bookings = bookings;
        this.notifications = notifications;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException stale() {
        return BookingStore.conflict("STALE_QUOTE", "Báo giá đã thay đổi hoặc đã chốt. Hãy tải lại trước khi tiếp tục.");
    }

    private String linkedRepair(String survey) {
        return db.sql("SELECT repair_id FROM hc_repair_bookings WHERE survey_id=?")
                .param(survey).query(String.class).optional().orElse(null);
    }

    private Booking requireSurvey(Actor actor, String id) {
        var b = store.lockCurrent(id, actor::canView);
        if (!"SURVEY".equals(b.workKind()) || (b.status() != BookingStatus.IN_PROGRESS && b.status() != BookingStatus.COMPLETED)) {
            throw BookingStore.conflict("INVALID_SURVEY", "Chỉ lập hoặc duyệt báo giá cho đơn đã bắt đầu khảo sát.");
        }
        return b;
    }

    private int latest(String id) {
        return db.sql("SELECT COALESCE(MAX(version_no),0) FROM hc_quotes WHERE booking_id=?")
                .param(id).query(Integer.class).single();
    }

    @Transactional(readOnly = true)
    public Summary summary(Actor actor, String id) {
        var b = store.require(id, actor::canView);
        boolean repair = "REPAIR".equals(b.workKind());
        if (!repair && !"SURVEY".equals(b.workKind())) throw BookingStore.notFound();
        String survey = repair ? db.sql("SELECT survey_id FROM hc_repair_bookings WHERE repair_id=?")
                .param(id).query(String.class).optional().orElseThrow(BookingStore::notFound) : id;
        var original = repair ? store.require(survey, row -> true) : b;
        String repairId = repair ? id : linkedRepair(survey);
        String repairStatus = repairId == null ? null : db.sql("SELECT status FROM hc_bookings WHERE id=?")
                .param(repairId).query(String.class).single();
        boolean technician = actor.role() == AccountService.Role.TECHNICIAN;
        String filter = repair && technician ? " AND q.status IN ('APPROVED','PARTIALLY_APPROVED') AND i.approved=1" : "";
        var lines = db.sql("""
                SELECT i.quote_id,i.id,i.item_type,i.description,i.unit,i.quantity,i.unit_price,i.approved
                FROM hc_quote_items i JOIN hc_quotes q ON q.id=i.quote_id WHERE q.booking_id=?
                """ + filter + " ORDER BY q.version_no,i.line_no").param(survey)
                .query((rs, row) -> Map.entry(rs.getString(1), new Line(rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getInt(6), rs.getLong(7),
                        rs.getObject(8) == null ? null : rs.getInt(8) == 1))).list().stream()
                .collect(java.util.stream.Collectors.groupingBy(Map.Entry::getKey,
                        java.util.stream.Collectors.mapping(Map.Entry::getValue, java.util.stream.Collectors.toList())));
        var quotes = db.sql("""
                SELECT q.id,q.version_no,q.status,q.total_vnd,q.approved_vnd,q.created_ms,q.decided_ms,
                       a.full_name AS technician_name,c.full_name AS decided_by
                FROM hc_quotes q JOIN hc_accounts a ON a.id=q.technician_id
                LEFT JOIN hc_accounts c ON c.id=q.decided_by
                WHERE q.booking_id=? ORDER BY q.version_no DESC
                """).param(survey).query((rs, row) -> new Quote(rs.getString(1), rs.getInt(2), rs.getString(3),
                        rs.getLong(4), rs.getObject(5) == null ? null : rs.getLong(5), rs.getLong(6),
                        rs.getObject(7) == null ? null : rs.getLong(7), rs.getString(8), rs.getString(9),
                        lines.getOrDefault(rs.getString(1), List.of()))).list().stream()
                .filter(q -> !q.items().isEmpty()).toList();
        return new Summary(survey, repairId, repairStatus, original.priceVnd(), original.repairMinutes(), quotes);
    }

    @Transactional
    public Summary submit(Actor actor, String id, Submit request) {
        var b = requireSurvey(actor, id);
        if (db.sql("SELECT COUNT(*) FROM hc_quotes WHERE booking_id=? AND request_id=?")
                .params(id, request.requestId.toString()).query(Integer.class).single() > 0) return summary(actor, id);
        int previous = latest(id);
        if (previous != request.expectedVersion || linkedRepair(id) != null) throw stale();
        long total = request.items.stream().mapToLong(LineInput::subtotal).sum();
        if (total > 1_000_000_000L) throw invalid("Tổng báo giá vượt quá 1.000.000.000 đồng.");
        String quote = UUID.randomUUID().toString();
        db.sql("UPDATE hc_quotes SET status='SUPERSEDED' WHERE booking_id=? AND version_no=?")
                .params(id, previous).update();
        db.sql("""
                INSERT INTO hc_quotes(id,booking_id,version_no,request_id,technician_id,status,total_vnd,created_ms)
                VALUES(?,?,?,?,?,'SENT',?,?)
                """).params(quote, id, previous + 1, request.requestId.toString(), actor.id(), total,
                        System.currentTimeMillis()).update();
        int line = 0;
        for (var item : request.items) {
            db.sql("""
                    INSERT INTO hc_quote_items(id,quote_id,line_no,item_type,description,unit,quantity,unit_price)
                    VALUES(?,?,?,?,?,?,?,?)
                    """).params(UUID.randomUUID().toString(), quote, ++line, item.type.name(),
                            item.description.strip(), item.unit.strip(), item.quantity, item.unitPrice).update();
        }
        String text = "Báo giá mới · " + b.serviceName() + " · Phiên bản " + (previous + 1);
        notifications.send(b.customer().id(), quote, "QUOTE_SENT", id, text);
        notifications.admins(quote, "QUOTE_SENT", id, text);
        return summary(actor, id);
    }

    @Transactional
    public Summary decide(Actor actor, String id, int version, Decision request) {
        var b = requireSurvey(actor, id);
        if (version != latest(id) || linkedRepair(id) != null) throw stale();
        var quote = summary(actor, id).quotes.stream().filter(q -> q.version == version).findFirst()
                .orElseThrow(QuoteService::stale);
        var choices = new HashMap<String, Boolean>();
        for (var item : request.items) {
            if (choices.put(item.itemId.toString(), item.approved) != null) throw invalid("Hạng mục bị lặp.");
        }
        if (choices.size() != quote.items.size() || quote.items.stream().anyMatch(i -> !choices.containsKey(i.id))) {
            throw invalid("Cần xác nhận từng hạng mục đúng một lần.");
        }
        if (!"SENT".equals(quote.status)) {
            if (quote.items.stream().allMatch(i -> choices.get(i.id).equals(i.approved))) return summary(actor, id);
            throw stale();
        }
        int count = 0;
        long amount = 0;
        for (var item : quote.items) {
            boolean approved = choices.get(item.id);
            db.sql("UPDATE hc_quote_items SET approved=? WHERE id=? AND quote_id=?")
                    .params(approved ? 1 : 0, item.id, quote.id).update();
            if (approved) {
                count++;
                amount += item.unitPrice * item.quantity;
            }
        }
        String state = count == 0 ? "REJECTED" : count == quote.items.size() ? "APPROVED" : "PARTIALLY_APPROVED";
        db.sql("UPDATE hc_quotes SET status=?,approved_vnd=?,decided_ms=?,decided_by=? WHERE id=?")
                .params(state, amount, System.currentTimeMillis(), actor.id(), quote.id).update();
        String text = (count == 0 ? "Khách từ chối báo giá" : "Khách đã duyệt " + count + "/" + quote.items.size() + " khoản")
                + " · " + b.serviceName();
        notifications.send(b.technician().id(), quote.id + ":decided", "QUOTE_DECIDED", id, text);
        notifications.admins(quote.id + ":decided", "QUOTE_DECIDED", id, text);
        return summary(actor, id);
    }

    @Transactional
    public Linked repair(Actor actor, String id, Visit visit) {
        var survey = requireSurvey(actor, id);
        if (survey.status() != BookingStatus.COMPLETED) {
            throw BookingStore.conflict("SURVEY_OPEN", "Chờ hoàn tất khảo sát trước khi đặt lịch sửa.");
        }
        var quote = summary(actor, id).quotes.stream().findFirst().orElseThrow(QuoteService::stale);
        if (quote.version != visit.version || !List.of("APPROVED", "PARTIALLY_APPROVED").contains(quote.status)) throw stale();
        String existing = linkedRepair(id);
        if (existing != null) return new Linked(existing);
        String repair = bookings.followUp(actor, survey, visit.startsAt, "REPAIR", quote.approvedVnd,
                "Chỉ thực hiện các hạng mục đã duyệt trong báo giá số " + quote.version + ".");
        db.sql("INSERT INTO hc_repair_bookings(survey_id,quote_id,repair_id) VALUES (?,?,?)")
                .params(id, quote.id, repair).update();
        return new Linked(repair);
    }
}

@RestController
class QuoteController {
    private final QuoteService quotes;
    QuoteController(QuoteService quotes) { this.quotes = quotes; }

    @GetMapping({"/api/bookings/{id}/quotes", "/api/technician/jobs/{id}/quotes", "/api/admin/bookings/{id}/quotes"})
    QuoteService.Summary list(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return quotes.summary(Actor.of(login), id.toString());
    }

    @PostMapping("/api/technician/jobs/{id}/quotes")
    QuoteService.Summary submit(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                @Valid @RequestBody QuoteService.Submit body) {
        return quotes.submit(Actor.of(login), id.toString(), body);
    }

    @PostMapping("/api/bookings/{id}/quotes/{version}/decision")
    QuoteService.Summary decide(@AuthenticationPrincipal AccountService.Login login,
                                @PathVariable UUID id, @PathVariable int version,
                                @Valid @RequestBody QuoteService.Decision body) {
        return quotes.decide(Actor.of(login), id.toString(), version, body);
    }

    @PostMapping("/api/bookings/{id}/repair-booking")
    QuoteService.Linked repair(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                               @Valid @RequestBody QuoteService.Visit body) {
        return quotes.repair(Actor.of(login), id.toString(), body);
    }
}
