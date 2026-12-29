package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kiểm thử nghiệm thu phần 2: đặt lịch, phân công, chống trùng giờ, vòng đời đơn và quyền theo vai trò.
 * Dùng cùng cấu hình với HomecareApplicationTests để Spring tái sử dụng một ngữ cảnh.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${HOMECARE_TEST_DB_URL:jdbc:h2:mem:homecare-test;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${HOMECARE_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${HOMECARE_TEST_DB_PASSWORD:}",
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=initial-admin-test-password",
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingFlowTests {
    private static final JsonMapper JSON = new JsonMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String PASSWORD = "customer-test-password";
    private static final String STAFF_PASSWORD = "staff-changed-password";
    private static final String ADMIN_EMAIL = "administrator@example.test";
    private static final String ADMIN_PASSWORD = "only-for-integration-tests";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    private Browser admin;
    private final LocalDate day = LocalDate.now(ZONE).plusDays(7);

    @BeforeAll
    void signInAdmin() throws Exception {
        if (jdbc.sql("SELECT must_change_password FROM hc_accounts WHERE email=?")
                .param(ADMIN_EMAIL).query(Integer.class).single() == 1) {
            var first = new Browser();
            assertThat(first.login(ADMIN_EMAIL, "initial-admin-test-password").statusCode()).isEqualTo(204);
            assertThat(first.change("PUT", "/account/password", Map.of("currentPassword",
                    "initial-admin-test-password", "newPassword", ADMIN_PASSWORD)).statusCode()).isEqualTo(204);
        }
        admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void customerBooksWithLockedInPriceAndRoleBoundaries() throws Exception {
        String service = createService(180000, 60);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);

        var created = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), "Máy lạnh phòng ngủ"));
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode detail = parse(created);
        String id = detail.get("booking").get("id").asString();
        assertThat(detail.get("booking").get("status").asString()).isEqualTo("PENDING");
        assertThat(detail.get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        assertThat(detail.get("booking").get("endsAt").asString()).startsWith(day + "T10:00");
        assertThat(detail.get("booking").get("customerNote").asString()).isEqualTo("Máy lạnh phòng ngủ");
        assertThat(detail.get("history").get(0).get("action").asString()).isEqualTo("CREATED");
        assertThat(detail.get("customerMayCancel").asBoolean()).isTrue();

        // Chặn gửi trùng, giờ lệch bước, đặt quá gấp và ngoài giờ phục vụ.
        var duplicate = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 30), ""));
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).contains("DUPLICATE_BOOKING");
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(13, 5), ""))
                .statusCode()).isEqualTo(400);
        LocalDateTime soon = LocalDateTime.now(ZONE).plusMinutes(30).truncatedTo(ChronoUnit.HOURS).plusHours(1);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, soon, ""))
                .statusCode()).isEqualTo(400);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(6, 30), ""))
                .statusCode()).isEqualTo(400);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(20, 30), ""))
                .statusCode()).isEqualTo(400);

        // Địa chỉ ngoài vùng phục vụ và địa chỉ của người khác bị từ chối ngay khi tạo đơn.
        String outside = addAddress(customer, "00000000-0000-4000-8000-000000000002");
        assertThat(customer.change("POST", "/bookings", booking(service, outside, 0, day.atTime(14, 0), ""))
                .statusCode()).isEqualTo(409);
        var other = newCustomer();
        assertThat(other.change("POST", "/bookings", booking(service, address, 0, day.atTime(14, 0), ""))
                .statusCode()).isEqualTo(404);
        assertThat(other.get("/bookings/" + id).statusCode()).isEqualTo(404);
        assertThat(other.change("POST", "/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(404);

        // Admin đổi giá: đơn cũ giữ giá đã chốt, yêu cầu mới với phiên bản cũ phải xác nhận lại.
        var update = new HashMap<String, Object>(serviceInput(250000, 60));
        update.put("revision", 0);
        assertThat(admin.change("PUT", "/admin/services/" + service, update).statusCode()).isEqualTo(200);
        assertThat(parse(customer.get("/bookings/" + id)).get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        assertThat(parse(admin.get("/admin/bookings/" + id)).get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        var stale = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(15, 0), ""));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(parse(stale).get("service").get("priceVnd").asLong()).isEqualTo(250000);
        var fresh = customer.change("POST", "/bookings", booking(service, address, 1, day.atTime(15, 0), ""));
        assertThat(parse(fresh).get("booking").get("priceVnd").asLong()).isEqualTo(250000);

        var mine = parse(customer.get("/bookings?size=50"));
        assertThat(mine.get("total").asInt()).isEqualTo(2);
        assertThat(customer.get("/bookings?status=PENDING").body()).contains(id);
        assertThat(customer.get("/bookings?status=COMPLETED").body()).doesNotContain(id);

        // Quyền theo vai trò.
        var guest = new Browser();
        assertThat(guest.get("/bookings").statusCode()).isEqualTo(401);
        assertThat(guest.get("/technician/jobs").statusCode()).isEqualTo(401);
        assertThat(guest.get("/admin/bookings").statusCode()).isEqualTo(401);
        assertThat(customer.get("/admin/bookings").statusCode()).isEqualTo(403);
        assertThat(customer.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "x")).statusCode())
                .isEqualTo(403);
        assertThat(customer.get("/technician/jobs").statusCode()).isEqualTo(403);
        assertThat(admin.get("/bookings").statusCode()).isEqualTo(403);
        var tech = newTechnician(service);
        assertThat(tech.browser.get("/bookings").statusCode()).isEqualTo(403);
        assertThat(tech.browser.get("/admin/bookings").statusCode()).isEqualTo(403);
        assertThat(new Browser().send("POST", "/bookings", "{}", "application/json", false).statusCode())
                .isIn(401, 403);
    }

    @Test
    void dispatcherAssignsAndOnlyAssignedTechnicianWorksTheJob() throws Exception {
        String service = createService(200000, 90);
        var tech = newTechnician(service);
        var outsider = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        String id = parse(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), "")))
                .get("booking").get("id").asString();

        var candidates = parse(admin.get("/admin/bookings/" + id + "/candidates"));
        assertThat(candidates.size()).isEqualTo(2);
        assertThat(candidates.get(0).get("available").asBoolean()).isTrue();
        assertThat(admin.get("/admin/bookings?status=PENDING&date=" + day + "&areaId=" + AREA).body()).contains(id);

        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(404);

        var assigned = admin.change("POST", "/admin/bookings/" + id + "/assign", Map.of("technicianId", tech.id));
        assertThat(assigned.statusCode()).isEqualTo(200);
        assertThat(parse(assigned).get("booking").get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(parse(assigned).get("booking").get("technician").get("id").asString()).isEqualTo(tech.id);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/assign", Map.of("technicianId", outsider.id))
                .statusCode()).isEqualTo(409);
        // Lịch dùng chung của TV1 nhìn thấy đơn vừa phân công.
        assertThat(tech.browser.get("/account/assignments").body()).contains(id);
        assertThat(tech.browser.get("/technician/jobs").body()).contains(id);
        assertThat(outsider.browser.get("/technician/jobs").body()).doesNotContain(id);
        assertThat(outsider.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(404);
        assertThat(outsider.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(404);
        assertThat(parse(customer.get("/bookings/" + id)).get("booking").get("technician").get("fullName").asString())
                .isNotBlank();

        var early = tech.browser.change("POST", "/technician/jobs/" + id + "/start", null);
        assertThat(early.statusCode()).isEqualTo(409);
        assertThat(early.body()).contains("TOO_EARLY");
        moveStart(id, LocalDateTime.now(ZONE).plusMinutes(20));
        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/complete", Map.of("resultNote", "Xong"))
                .statusCode()).isEqualTo(409);
        var started = tech.browser.change("POST", "/technician/jobs/" + id + "/start", null);
        assertThat(started.statusCode()).isEqualTo(200);
        assertThat(parse(started).get("booking").get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(customer.change("POST", "/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(409);

        assertThat(outsider.browser.change("POST", "/technician/jobs/" + id + "/complete",
                Map.of("resultNote", "Không phải đơn của tôi")).statusCode()).isEqualTo(404);
        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/complete", Map.of("resultNote", " "))
                .statusCode()).isEqualTo(400);
        var done = tech.browser.change("POST", "/technician/jobs/" + id + "/complete",
                Map.of("resultNote", "Đã vệ sinh dàn lạnh, máy chạy êm."));
        assertThat(done.statusCode()).isEqualTo(200);
        JsonNode finished = parse(customer.get("/bookings/" + id));
        assertThat(finished.get("booking").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(finished.get("booking").get("resultNote").asString()).contains("dàn lạnh");
        assertThat(actions(finished)).containsExactly("CREATED", "ASSIGNED", "STARTED", "COMPLETED");
        assertThat(finished.get("history").get(1).get("actorRole").asString()).isEqualTo("ADMIN");
        assertThat(calendarRows(id)).isZero();
        assertThat(tech.browser.get("/technician/jobs?scope=done").body()).contains(id);
        assertThat(tech.browser.get("/technician/jobs").body()).doesNotContain(id);
    }

    @Test
    void overlappingAssignmentsRaceOnlyOneWinsAndCancellingFreesTheSlot() throws Exception {
        String service = createService(150000, 60);
        var tech = newTechnician(service);
        var customer = newCustomer();
        String first = parse(customer.change("POST", "/bookings",
                booking(service, addAddress(customer, AREA), 0, day.atTime(9, 0), ""))).get("booking").get("id").asString();
        String second = parse(customer.change("POST", "/bookings",
                booking(service, addAddress(customer, AREA), 0, day.atTime(9, 30), ""))).get("booking").get("id").asString();

        var dispatcherA = new Browser();
        var dispatcherB = new Browser();
        dispatcherA.login(ADMIN_EMAIL, ADMIN_PASSWORD);
        dispatcherB.login(ADMIN_EMAIL, ADMIN_PASSWORD);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<HttpResponse<String>>> results = new ArrayList<>();
            for (var pair : List.of(Map.entry(dispatcherA, first), Map.entry(dispatcherB, second))) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return pair.getKey().change("POST", "/admin/bookings/" + pair.getValue() + "/assign",
                            Map.of("technicianId", tech.id));
                }));
            }
            ready.await();
            go.countDown();
            List<Integer> codes = new ArrayList<>();
            String conflictBody = "";
            for (var result : results) {
                var response = result.get();
                codes.add(response.statusCode());
                if (response.statusCode() == 409) conflictBody = response.body();
            }
            assertThat(codes).containsExactlyInAnyOrder(200, 409);
            assertThat(conflictBody).contains("SCHEDULE_CONFLICT");
        } finally {
            pool.shutdownNow();
        }

        String winner = jdbc.sql("SELECT booking_id FROM hc_technician_assignment WHERE technician_id=?")
                .param(tech.id).query(String.class).single();
        String loser = winner.equals(first) ? second : first;
        assertThat(parse(admin.get("/admin/bookings/" + loser)).get("booking").get("status").asString())
                .isEqualTo("PENDING");
        var busy = parse(admin.get("/admin/bookings/" + loser + "/candidates"));
        assertThat(busy.get(0).get("available").asBoolean()).isFalse();
        assertThat(busy.get(0).get("reason").asString()).contains("Trùng lịch");

        var cancelled = customer.change("POST", "/bookings/" + winner + "/cancel", Map.of("reason", "Đổi kế hoạch"));
        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(parse(cancelled).get("booking").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(calendarRows(winner)).isZero();
        assertThat(admin.change("POST", "/admin/bookings/" + loser + "/assign", Map.of("technicianId", tech.id))
                .statusCode()).isEqualTo(200);
    }

    @Test
    void reassignmentKeepsHistoryAndCancellationFollowsRules() throws Exception {
        String service = createService(300000, 60);
        var first = newTechnician(service);
        var second = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        String id = parse(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(10, 0), "")))
                .get("booking").get("id").asString();
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/assign", Map.of("technicianId", first.id))
                .statusCode()).isEqualTo(200);

        assertThat(admin.change("POST", "/admin/bookings/" + id + "/reassign", Map.of("technicianId", second.id))
                .statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/reassign",
                Map.of("technicianId", first.id, "reason", "Cùng người")).statusCode()).isEqualTo(400);
        var moved = admin.change("POST", "/admin/bookings/" + id + "/reassign",
                Map.of("technicianId", second.id, "reason", "Thợ cũ xin nghỉ đột xuất"));
        assertThat(moved.statusCode()).isEqualTo(200);
        JsonNode detail = parse(moved);
        assertThat(detail.get("booking").get("technician").get("id").asString()).isEqualTo(second.id);
        assertThat(actions(detail)).containsExactly("CREATED", "ASSIGNED", "REASSIGNED");
        assertThat(detail.get("history").get(2).get("reason").asString()).isEqualTo("Thợ cũ xin nghỉ đột xuất");
        assertThat(jdbc.sql("SELECT technician_id FROM hc_technician_assignment WHERE booking_id=?")
                .param(id).query(String.class).single()).isEqualTo(second.id);
        assertThat(first.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(404);
        assertThat(second.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(200);

        // Sát giờ hẹn thì khách không tự hủy được, admin vẫn hủy được khi có lý do.
        moveStart(id, LocalDateTime.now(ZONE).plusMinutes(60));
        assertThat(parse(customer.get("/bookings/" + id)).get("customerMayCancel").asBoolean()).isFalse();
        var late = customer.change("POST", "/bookings/" + id + "/cancel", Map.of());
        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(late.body()).contains("CANCEL_TOO_LATE");
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(400);
        var cancelled = admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "Khách gọi hủy"));
        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(actions(parse(cancelled))).endsWith("CANCELLED");
        assertThat(calendarRows(id)).isZero();
        assertThat(second.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "Lần hai"))
                .statusCode()).isEqualTo(409);
    }

    // ---------- Dữ liệu thử ----------

    private record Technician(String id, Browser browser) {}

    private Map<String, Object> serviceInput(long price, int minutes) {
        return Map.of("categoryCode", "cleaning", "name", "Vệ sinh máy lạnh thử " + UUID.randomUUID(),
                "description", "Dịch vụ dùng cho kiểm thử đặt lịch", "priceVnd", price,
                "durationMinutes", minutes, "unit", "máy", "active", true);
    }

    private String createService(long price, int minutes) throws Exception {
        var response = admin.change("POST", "/admin/services", serviceInput(price, minutes));
        assertThat(response.statusCode()).isIn(200, 201);
        return parse(response).get("id").asString();
    }

    private Browser newCustomer() throws Exception {
        var browser = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        assertThat(browser.change("POST", "/auth/register",
                Map.of("email", email, "fullName", "Khách thử nghiệm", "password", PASSWORD)).statusCode()).isEqualTo(201);
        assertThat(browser.login(email, PASSWORD).statusCode()).isEqualTo(204);
        return browser;
    }

    private String addAddress(Browser customer, String area) throws Exception {
        var response = customer.change("POST", "/account/addresses",
                Map.of("areaId", area, "label", "Nhà " + UUID.randomUUID().toString().substring(0, 6),
                        "streetAddress", "12 Lê Lợi"));
        assertThat(response.statusCode()).isEqualTo(201);
        return parse(response).get("id").asString();
    }

    /** Thợ có kỹ năng làm dịch vụ, phụ trách khu vực mẫu và có ca 07:00–21:00 vào ngày thử. */
    private Technician newTechnician(String service) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var input = new HashMap<String, Object>(Map.of("email", email, "fullName", "Thợ " + email.substring(0, 6),
                "password", PASSWORD));
        input.put("rules", Map.of("skills", List.of(service), "areas", List.of(AREA),
                "shifts", List.of(Map.of("weekday", day.getDayOfWeek().getValue(), "startMin", 420, "endMin", 1260)),
                "leaves", List.of()));
        var created = admin.change("POST", "/admin/technicians", input);
        assertThat(created.statusCode()).isEqualTo(201);
        var browser = new Browser();
        assertThat(browser.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(browser.change("PUT", "/account/password",
                Map.of("currentPassword", PASSWORD, "newPassword", STAFF_PASSWORD)).statusCode()).isEqualTo(204);
        assertThat(browser.login(email, STAFF_PASSWORD).statusCode()).isEqualTo(204);
        return new Technician(parse(created).get("id").asString(), browser);
    }

    private Map<String, Object> booking(String service, String address, int revision, LocalDateTime start, String note) {
        return Map.of("serviceId", service, "addressId", address, "revision", revision,
                "startsAt", start.toString(), "note", note);
    }

    /** Dời giờ bắt đầu của đơn để thử các quy tắc phụ thuộc thời gian hiện tại. */
    private void moveStart(String id, LocalDateTime start) {
        var value = start.truncatedTo(ChronoUnit.MINUTES);
        jdbc.sql("UPDATE hc_bookings SET starts_on=?, starts_time=CAST(? AS TIME) WHERE id=?")
                .params(value.toLocalDate(), value.toLocalTime() + ":00", id).update();
    }

    private int calendarRows(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?")
                .param(id).query(Integer.class).single();
    }

    private static List<String> actions(JsonNode detail) {
        List<String> result = new ArrayList<>();
        detail.get("history").forEach(event -> result.add(event.get("action").asString()));
        return result;
    }

    private static String json(Object value) { return JSON.writeValueAsString(value); }

    private static JsonNode parse(HttpResponse<String> response) { return JSON.readTree(response.body()); }

    private final class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null, false);
        }

        HttpResponse<String> change(String method, String path, Object body) throws Exception {
            return send(method, path, body == null ? null : json(body), "application/json", true);
        }

        HttpResponse<String> login(String email, String password) throws Exception {
            String form = "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
            return send("POST", "/auth/login", form, "application/x-www-form-urlencoded", true);
        }

        HttpResponse<String> send(String method, String path, String body, String contentType, boolean csrf)
                throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path));
            if (contentType != null) request.header("Content-Type", contentType);
            if (csrf) {
                assertThat(get("/auth/csrf").statusCode()).isEqualTo(204);
                String token = cookies.getCookieStore().getCookies().stream()
                        .filter(cookie -> cookie.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue();
                request.header("X-XSRF-TOKEN", token);
            }
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
