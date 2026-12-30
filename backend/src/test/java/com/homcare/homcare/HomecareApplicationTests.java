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
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import com.homcare.homcare.account.TechnicianService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "homecare.sepay.mode=TEST", "homecare.sepay.enabled=false",
        "spring.datasource.url=${HOMECARE_TEST_DB_URL:jdbc:h2:mem:homecare-test;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${HOMECARE_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${HOMECARE_TEST_DB_PASSWORD:}",
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=initial-admin-test-password",
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HomecareApplicationTests {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String PASSWORD = "customer-test-password";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";

    @LocalServerPort
    int port;

    @Autowired
    TechnicianService roster;

    @Autowired
    JdbcClient jdbc;

    @BeforeAll
    void activateInitialAdmin() throws Exception {
        if (jdbc.sql("SELECT must_change_password FROM hc_accounts WHERE email=?")
                .param("administrator@example.test").query(Integer.class).single() == 1) {
            activate("administrator@example.test", "initial-admin-test-password", "only-for-integration-tests");
        }
    }

    private void activate(String email, String initial, String replacement) throws Exception {
        var first = new Browser();
        assertThat(first.login(email, initial).statusCode()).isEqualTo(204);
        assertThat(parse(first.get("/auth/me")).get("mustChangePassword").asBoolean()).isTrue();
        assertThat(first.get("/admin/customers").statusCode()).isEqualTo(403);
        assertThat(first.get("/account/assignments").statusCode()).isEqualTo(403);
        assertThat(first.change("PUT", "/account/profile", Map.of("fullName", "Chưa đổi mật khẩu"))
                .statusCode()).isEqualTo(403);
        assertThat(first.change("PUT", "/account/password",
                Map.of("currentPassword", initial, "newPassword", replacement)).statusCode()).isEqualTo(204);
        assertThat(first.get("/auth/me").statusCode()).isEqualTo(401);
        assertThat(first.login(email, initial).statusCode()).isEqualTo(401);
        assertThat(first.login(email, replacement).statusCode()).isEqualTo(204);
        assertThat(parse(first.get("/auth/me")).get("mustChangePassword").asBoolean()).isFalse();
    }

    @Test
    void loginLimitExpiresAndSuccessfulLoginClearsFailures() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var user = new Browser();
        assertThat(user.change("POST", "/auth/register", registration(email)).statusCode()).isEqualTo(201);
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(user.login(email.toUpperCase(), "incorrect-test-password").statusCode()).isEqualTo(401);
        }
        assertThat(new Browser().login(email, PASSWORD).statusCode()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT failed_logins FROM hc_accounts WHERE email=?")
                .param(email).query(Integer.class).single()).isEqualTo(5);
        jdbc.sql("UPDATE hc_accounts SET last_failure_ms=0 WHERE email=?").param(email).update();
        assertThat(user.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(jdbc.sql("SELECT failed_logins FROM hc_accounts WHERE email=?")
                .param(email).query(Integer.class).single()).isZero();
    }

    @Test
    void adminManagesOnlyCustomersAndRevokesSessions() throws Exception {
        var admin = new Browser();
        var customer = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        String base = "/admin/customers";
        assertThat(customer.get(base).statusCode()).isEqualTo(401);
        var registered = parse(customer.change("POST", "/auth/register", registration(email)));
        assertThat(registered.get("mustChangePassword").asBoolean()).isFalse();
        String status = base + "/" + registered.get("id").asString() + "/status";
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(customer.get(base).statusCode()).isEqualTo(403);
        assertThat(customer.change("PUT", status, Map.of("enabled", false)).statusCode()).isEqualTo(403);
        assertThat(admin.login("administrator@example.test", "only-for-integration-tests").statusCode()).isEqualTo(204);
        var page = admin.get(base + "?size=1&enabled=true&q=" + email);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains(email).doesNotContain("password", "sessionVersion", "failedLogins");
        assertThat(parse(page).get("total").asInt()).isEqualTo(1);
        assertThat(parse(admin.get(base + "?size=1&page=1&q=" + email)).get("items").size()).isZero();
        assertThat(admin.get(base + "?size=0").statusCode()).isEqualTo(400);
        String adminId = parse(admin.get("/auth/me")).get("id").asString();
        assertThat(admin.change("PUT", base + "/" + adminId + "/status", Map.of("enabled", false))
                .statusCode()).isEqualTo(404);
        assertThat(admin.change("PUT", status, Map.of()).statusCode()).isEqualTo(400);
        assertThat(admin.change("PUT", status, Map.of("enabled", false)).statusCode()).isEqualTo(200);
        assertThat(admin.get(base + "?enabled=false&q=" + email).body()).contains(email);
        assertThat(admin.get(base + "?enabled=true&q=" + email).body()).doesNotContain(email);
        assertThat(new Browser().login(email, PASSWORD).statusCode()).isEqualTo(401);
        assertThat(admin.change("PUT", status, Map.of("enabled", true)).statusCode()).isEqualTo(200);
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(401);
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void bootstrapDoesNotCreateAnotherAdminOrReplaceCredentials(
            @Qualifier("adminBootstrap") ApplicationRunner bootstrap) throws Exception {
        String original = "administrator@example.test";
        String changed = UUID.randomUUID() + "@example.test";
        assertThat(jdbc.sql("UPDATE hc_accounts SET email=? WHERE email=? AND account_role='ADMIN'")
                .params(changed, original).update()).isEqualTo(1);
        try {
            bootstrap.run(new DefaultApplicationArguments());
            assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_accounts WHERE account_role='ADMIN'")
                    .query(Integer.class).single()).isEqualTo(1);
            assertThat(new Browser().login(changed, "only-for-integration-tests").statusCode()).isEqualTo(204);
        } finally {
            jdbc.sql("UPDATE hc_accounts SET email=? WHERE email=?").params(original, changed).update();
        }
    }

    @Test
    void enforceRoleBoundariesBeforeRequestValidation() throws Exception {
        var guest = new Browser();
        assertThat(guest.get("/services").statusCode()).isEqualTo(200);
        assertThat(guest.get("/admin/technicians").statusCode()).isEqualTo(401);
        assertThat(guest.get("/account/assignments").statusCode()).isEqualTo(401);
        assertThat(guest.get("/account/addresses").statusCode()).isEqualTo(401);
        assertThat(guest.change("POST", "/account/booking-selection", Map.of()).statusCode()).isEqualTo(401);

        var admin = new Browser();
        var staff = new Browser();
        var customer = new Browser();
        String staffEmail = UUID.randomUUID() + "@example.test";
        String customerEmail = UUID.randomUUID() + "@example.test";
        assertThat(admin.login("administrator@example.test", "only-for-integration-tests").statusCode()).isEqualTo(204);
        assertThat(admin.change("POST", "/admin/technicians", technician(staffEmail)).statusCode()).isEqualTo(201);
        assertThat(customer.change("POST", "/auth/register", registration(customerEmail)).statusCode()).isEqualTo(201);
        activate(staffEmail, PASSWORD, "staff-changed-password");
        assertThat(staff.login(staffEmail, "staff-changed-password").statusCode()).isEqualTo(204);
        assertThat(customer.login(customerEmail, PASSWORD).statusCode()).isEqualTo(204);
        for (var entry : Map.of(admin, "ADMIN", staff, "TECHNICIAN", customer, "CUSTOMER").entrySet()) {
            var browser = entry.getKey();
            assertThat(parse(browser.get("/auth/me")).get("role").asString()).isEqualTo(entry.getValue());
            assertThat(browser.get("/services").statusCode()).isEqualTo(200);
            assertThat(browser.get("/admin/areas").statusCode()).isEqualTo(browser == admin ? 200 : 403);
            assertThat(browser.get("/admin/customers").statusCode()).isEqualTo(browser == admin ? 200 : 403);
            assertThat(browser.get("/admin/technicians").statusCode()).isEqualTo(browser == admin ? 200 : 403);
            assertThat(browser.change("POST", "/admin/services", Map.of()).statusCode())
                    .isEqualTo(browser == admin ? 400 : 403);
            assertThat(browser.get("/account/addresses").statusCode()).isEqualTo(browser == customer ? 200 : 403);
            assertThat(browser.change("POST", "/account/booking-selection", Map.of()).statusCode())
                    .isEqualTo(browser == customer ? 400 : 403);
            assertThat(browser.get("/account/assignments").statusCode()).isEqualTo(browser == staff ? 200 : 403);
            assertThat(browser.get("/account/unmapped").statusCode()).isEqualTo(403);
        }
        assertThat(admin.get("/admin/technicians").body()).contains(staffEmail);
    }

    @Test
    void passwordChangesRequireCurrentPasswordAndCsrf() throws Exception {
        var customer = new Browser();
        String path = "/account/password";
        String email = UUID.randomUUID() + "@example.test";
        var change = Map.of("currentPassword", PASSWORD, "newPassword", "different-password");
        assertThat(customer.change("PUT", path, change).statusCode()).isEqualTo(401);
        assertThat(customer.change("POST", "/auth/register", registration(email)).statusCode()).isEqualTo(201);
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(customer.send("PUT", path, json(change), "application/json", false).statusCode()).isEqualTo(403);
        var wrong = customer.change("PUT", path,
                Map.of("currentPassword", "wrong-password", "newPassword", "different-password"));
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(wrong.body()).doesNotContain(PASSWORD, "wrong-password", "different-password");
        for (String invalid : new String[]{PASSWORD, "short", " ".repeat(15), "ệ".repeat(25)}) {
            assertThat(customer.change("PUT", path, Map.of("currentPassword", PASSWORD, "newPassword", invalid))
                    .statusCode()).isEqualTo(400);
        }
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(200);
        assertThat(new Browser().login(email, PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void allRolesCanChangeOnlyTheirOwnPasswordAndRevokeOtherSessions() throws Exception {
        String adminEmail = "administrator@example.test";
        String adminPassword = "only-for-integration-tests";
        String customerEmail = UUID.randomUUID() + "@example.test";
        String staffEmail = UUID.randomUUID() + "@example.test";
        var admin = new Browser();
        assertThat(admin.login(adminEmail, adminPassword).statusCode()).isEqualTo(204);
        assertThat(admin.change("POST", "/admin/technicians", technician(staffEmail)).statusCode()).isEqualTo(201);
        assertThat(new Browser().change("POST", "/auth/register", registration(customerEmail)).statusCode()).isEqualTo(201);
        String path = "/account/password";
        for (String email : new String[]{customerEmail, staffEmail, adminEmail}) {
            if (email.equals(staffEmail)) activate(staffEmail, PASSWORD, "staff-changed-password");
            String oldPassword = email.equals(adminEmail) ? adminPassword :
                    email.equals(staffEmail) ? "staff-changed-password" : PASSWORD;
            String replacement = UUID.randomUUID().toString();
            var current = new Browser();
            var other = new Browser();
            assertThat(current.login(email, oldPassword).statusCode()).isEqualTo(204);
            assertThat(other.login(email, oldPassword).statusCode()).isEqualTo(204);
            var before = parse(current.get("/auth/me"));
            var result = current.change("PUT", path, Map.of("currentPassword", oldPassword,
                    "newPassword", replacement, "email", email.equals(adminEmail) ? customerEmail : adminEmail));
            assertThat(result.statusCode()).isEqualTo(204);
            assertThat(result.body()).isEmpty();
            assertThat(current.get("/auth/me").statusCode()).isEqualTo(401);
            assertThat(other.get("/auth/me").statusCode()).isEqualTo(401);
            assertThat(current.login(email, oldPassword).statusCode()).isEqualTo(401);
            assertThat(current.login(email, replacement).statusCode()).isEqualTo(204);
            assertThat(parse(current.get("/auth/me"))).isEqualTo(before);
            assertThat(jdbc.sql("SELECT password_hash FROM hc_accounts WHERE email=?").param(email)
                    .query(String.class).single()).startsWith("$2").doesNotContain(replacement);
            if (email.equals(adminEmail)) {
                assertThat(current.change("PUT", path, Map.of("currentPassword", replacement,
                        "newPassword", adminPassword)).statusCode()).isEqualTo(204);
            }
        }
    }

    @Test
    void disabledAccountAndChangedRoleInvalidateExistingSessions() throws Exception {
        var customer = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        assertThat(customer.change("POST", "/auth/register", registration(email)).statusCode()).isEqualTo(201);
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
        jdbc.sql("UPDATE hc_accounts SET enabled=0 WHERE email=?").param(email).update();
        assertThat(customer.get("/account/addresses").statusCode()).isEqualTo(401);
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(401);

        jdbc.sql("UPDATE hc_accounts SET enabled=1, account_role='ADMIN' WHERE email=?").param(email).update();
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(customer.get("/admin/services").statusCode()).isEqualTo(200);
        jdbc.sql("UPDATE hc_accounts SET account_role='CUSTOMER' WHERE email=?").param(email).update();
        assertThat(customer.get("/admin/services").statusCode()).isEqualTo(401);
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void customerSessionAndAddressOwnership() throws Exception {
        Browser customer = new Browser();
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(401);
        assertThat(customer.send("POST", "/auth/register", json(registration("test@example.test")), "application/json", false)
                .statusCode()).isEqualTo(403);

        String email = UUID.randomUUID() + "@example.test";
        var registered = customer.change("POST", "/auth/register",
                Map.of("email", email, "fullName", "Khách thử nghiệm", "password", PASSWORD, "role", "ADMIN"));
        assertThat(registered.statusCode()).isEqualTo(201);
        assertThat(parse(registered).get("role").asString()).isEqualTo("CUSTOMER");
        assertThat(registered.body()).doesNotContain(PASSWORD, "passwordHash");
        assertThat(customer.change("POST", "/auth/register", registration(email.toUpperCase())).statusCode()).isEqualTo(409);
        assertThat(customer.login(email, "erroneous-password").statusCode()).isEqualTo(401);
        assertThat(customer.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(200);
        assertThat(customer.get("/admin/services").statusCode()).isEqualTo(403);

        var updated = customer.change("PUT", "/account/profile", Map.of("fullName", "Tên mới", "phone", "0901234567"));
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(parse(updated).get("fullName").asString()).isEqualTo("Tên mới");

        var addressInput = Map.of("areaId", AREA, "label", "Nhà", "streetAddress", "12 Đường Hoa");
        var created = customer.change("POST", "/account/addresses", addressInput);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(parse(created).get("streetAddress").asString()).isEqualTo("12 Đường Hoa");
        String address = parse(created).get("id").asString();
        assertThat(customer.change("POST", "/account/addresses",
                Map.of("areaId", UUID.randomUUID(), "label", "Nhà", "streetAddress", "12 Đường Hoa"))
                .statusCode()).isEqualTo(409);

        Browser other = new Browser();
        String otherEmail = UUID.randomUUID() + "@example.test";
        assertThat(other.change("POST", "/auth/register", registration(otherEmail)).statusCode()).isEqualTo(201);
        assertThat(other.login(otherEmail, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(parse(other.get("/account/addresses")).size()).isZero();
        assertThat(other.change("PUT", "/account/addresses/" + address, addressInput).statusCode()).isEqualTo(404);
        assertThat(other.change("DELETE", "/account/addresses/" + address, null).statusCode()).isEqualTo(404);
        assertThat(customer.change("PUT", "/account/addresses/" + address, addressInput).statusCode()).isEqualTo(200);
        assertThat(customer.change("DELETE", "/account/addresses/" + address, null).statusCode()).isEqualTo(204);
        assertThat(parse(customer.get("/account/addresses")).size()).isZero();
        assertThat(customer.change("POST", "/auth/logout", null).statusCode()).isEqualTo(204);
        assertThat(customer.get("/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void administratorManagesCatalogAndProvisionsTechnicians() throws Exception {
        Browser admin = new Browser();
        assertThat(admin.login("administrator@example.test", "only-for-integration-tests").statusCode()).isEqualTo(204);
        assertThat(parse(admin.get("/auth/me")).get("role").asString()).isEqualTo("ADMIN");

        Browser publicBrowser = new Browser();
        assertThat(parse(publicBrowser.get("/categories")).size()).isEqualTo(3);
        assertThat(publicBrowser.get("/services?category=cleaning").body()).contains("Vệ sinh nhà theo giờ");
        var serviceData = Map.<String, Object>of("categoryCode", "cleaning", "name", "Vệ sinh kiểm thử",
                "description", "Dịch vụ thử nghiệm", "priceVnd", 249000, "durationMinutes", 60, "active", true);
        var created = admin.change("POST", "/admin/services", serviceData);
        assertThat(created.statusCode()).isEqualTo(201);
        String id = parse(created).get("id").asString();
        assertThat(publicBrowser.get("/services/" + id).statusCode()).isEqualTo(200);

        var inactive = new java.util.HashMap<>(serviceData);
        inactive.put("active", false);
        inactive.put("priceVnd", 299000);
        assertThat(admin.change("PUT", "/admin/services/" + id, inactive).statusCode()).isEqualTo(400);
        assertThat(parse(publicBrowser.get("/services/" + id)).get("priceVnd").asInt()).isEqualTo(249000);
        inactive.put("revision", parse(created).get("revision").asInt());
        assertThat(admin.change("PUT", "/admin/services/" + id, inactive).statusCode()).isEqualTo(200);
        assertThat(publicBrowser.get("/services/" + id).statusCode()).isEqualTo(404);
        assertThat(admin.get("/admin/services").body()).contains(id, "299000");

        String areaName = "Khu vực " + UUID.randomUUID();
        var area = admin.change("POST", "/admin/areas", Map.of("name", areaName, "active", true));
        assertThat(area.statusCode()).isEqualTo(201);
        assertThat(publicBrowser.get("/areas").body()).contains(areaName);
        String areaId = parse(area).get("id").asString();
        assertThat(admin.change("PUT", "/admin/areas/" + areaId, Map.of("name", areaName, "active", false)).statusCode())
                .isEqualTo(200);
        assertThat(publicBrowser.get("/areas").body()).doesNotContain(areaName);

        String techEmail = UUID.randomUUID() + "@example.test";
        assertThat(admin.change("POST", "/admin/technicians", registration(techEmail)).statusCode()).isEqualTo(400);
        var technician = admin.change("POST", "/admin/technicians", technician(techEmail));
        assertThat(technician.statusCode()).isEqualTo(201);
        assertThat(parse(technician).get("role").asString()).isEqualTo("TECHNICIAN");
        Browser staff = new Browser();
        assertThat(staff.login(techEmail, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(staff.get("/account/addresses").statusCode()).isEqualTo(403);
        assertThat(staff.get("/admin/services").statusCode()).isEqualTo(403);
    }

    @Test
    void verifiesLatestServiceAndOwnedServiceableAddress() throws Exception {
        Browser customer = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        customer.change("POST", "/auth/register", registration(email));
        customer.login(email, PASSWORD);
        Browser admin = new Browser();
        admin.login("administrator@example.test", "only-for-integration-tests");
        var service = new java.util.HashMap<String,Object>(Map.of("categoryCode","cleaning","name","Dọn nhà",
                "description","Dọn dẹp","priceVnd",120000,"durationMinutes",60,"unit","giờ","active",true));
        var offering = parse(admin.change("POST","/admin/services",service));
        String serviceId = offering.get("id").asString();
        var input = Map.of("areaId",AREA,"label","Nhà","streetAddress","15 Nguyễn Du");
        String addressId = parse(customer.change("POST","/account/addresses",input)).get("id").asString();
        var choice = new java.util.HashMap<String,Object>(Map.of("serviceId", serviceId, "addressId",addressId,"revision",0));
        String path = "/account/booking-selection";
        assertThat(parse(customer.change("POST",path,choice)).get("address").get("id").asString()).isEqualTo(addressId);
        Browser other = new Browser();
        String otherEmail = UUID.randomUUID() + "@example.test";
        other.change("POST","/auth/register",registration(otherEmail));
        other.login(otherEmail,PASSWORD);
        assertThat(other.get("/account/addresses/"+addressId).statusCode()).isEqualTo(404);
        assertThat(other.change("POST",path,choice).statusCode()).isEqualTo(404);
        service.put("priceVnd",140000);
        service.put("revision",0);
        assertThat(admin.change("PUT","/admin/services/"+serviceId,service).statusCode()).isEqualTo(200);
        assertThat(admin.change("PUT","/admin/services/"+serviceId,service).statusCode()).isEqualTo(409);
        service.remove("revision");
        service.put("priceVnd", 100000);
        assertThat(admin.change("PUT","/admin/services/"+serviceId,service).statusCode()).isEqualTo(400);
        var changed = customer.change("POST",path,choice);
        assertThat(changed.statusCode()).isEqualTo(409);
        assertThat(parse(changed).get("service").get("priceVnd").asInt()).isEqualTo(140000);
        choice.put("revision",1);
        assertThat(customer.change("POST",path,choice).statusCode()).isEqualTo(200);
        var outside = customer.change("POST","/account/addresses", Map.of("areaId","00000000-0000-4000-8000-000000000002",
                "label","Nhà khác","streetAddress","28 Đường Hoa"));
        assertThat(outside.statusCode()).isEqualTo(201);
        choice.put("addressId",parse(outside).get("id").asString());
        assertThat(customer.change("POST",path,choice).statusCode()).isEqualTo(409);
    }

    @Test
    void rosterBlocksOverlapsAndAssignmentConflictsAndRevokesSessions() throws Exception {
        var admin = new Browser();
        admin.login("administrator@example.test","only-for-integration-tests");
        var email = UUID.randomUUID() + "@example.test";
        var input = new java.util.HashMap<String,Object>(registration(email));
        var date = java.time.LocalDate.of(2099,1,5);
        var from = date.atTime(9,0);
        String serviceId = "00000000-0000-4000-8000-000000000011";
        var shift = Map.of("weekday",date.getDayOfWeek().getValue(),"startMin",480,"endMin",720);
        var rules = new java.util.HashMap<String,Object>(Map.of("skills",java.util.List.of(serviceId),
                "areas",java.util.List.of(AREA),"shifts",java.util.List.of(shift),
                "leaves",java.util.List.of(Map.of("leaveDate",date.toString(),"startMin",600,"endMin",660))));
        input.put("rules",rules);
        rules.put("skills", java.util.List.of());
        assertThat(admin.change("POST","/admin/technicians",input).statusCode()).isEqualTo(400);
        rules.put("skills", java.util.List.of(serviceId, "00000000-0000-4000-8000-000000000012"));
        assertThat(admin.change("POST","/admin/technicians",input).statusCode()).isEqualTo(400);
        rules.put("skills", java.util.List.of(serviceId));
        var created = admin.change("POST","/admin/technicians",input);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(parse(created).get("serviceName").asString()).isNotBlank();
        String id = parse(created).get("id").asString();
        String path = "/admin/technicians/"+id;
        var staff = new Browser();
        String staffPassword = "staff-changed-password";
        activate(email, PASSWORD, staffPassword);
        assertThat(staff.login(email,staffPassword).statusCode()).isEqualTo(204);
        assertThat(staff.get(path).statusCode()).isEqualTo(403);
        assertThat(roster.availableByRoster(id,serviceId,AREA,from,from.plusHours(1))).isTrue();
        assertThat(roster.availableByRoster(id,serviceId,AREA,from.plusMinutes(30),from.plusMinutes(90))).isFalse();
        assertThat(roster.availableByRoster(id,serviceId,AREA,from.plusHours(2),from.plusHours(3))).isTrue();
        input.remove("password"); input.remove("email"); input.put("enabled",true); input.put("accepting",true); input.put("revision",0);
        rules.put("skills", java.util.List.of(serviceId, "00000000-0000-4000-8000-000000000012"));
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(400);
        rules.put("skills", java.util.List.of(serviceId));
        rules.put("shifts",java.util.List.of(shift,shift));
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(400);
        rules.put("shifts",java.util.List.of(shift));
        String bookingId = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO hc_technician_assignment VALUES(?,?,?,?,?,?,?,?)")
                .params(bookingId,id,serviceId,AREA,date,from.toLocalTime(),date,from.plusHours(1).toLocalTime()).update();
        assertThat(staff.get("/account/assignments").body()).contains(bookingId);
        rules.put("skills", java.util.List.of("00000000-0000-4000-8000-000000000012"));
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(409);
        rules.put("skills", java.util.List.of(serviceId));
        input.put("accepting",false);
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(200);
        assertThat(roster.availableByRoster(id,serviceId,AREA,from,from.plusHours(1))).isFalse();
        input.put("enabled",false); input.put("revision",1);
        var conflict = admin.change("PUT",path,input);
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.body()).contains(bookingId,"ASSIGNMENT_CONFLICT");
        jdbc.sql("DELETE FROM hc_technician_assignment WHERE booking_id=?").param(bookingId).update();
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(200);
        assertThat(new Browser().login(email,staffPassword).statusCode()).isEqualTo(401);
        input.put("enabled",true); input.put("revision",2);
        assertThat(admin.change("PUT",path,input).statusCode()).isEqualTo(200);
        assertThat(staff.get("/auth/me").statusCode()).isEqualTo(401);
        assertThat(new Browser().login(email,staffPassword).statusCode()).isEqualTo(204);
    }

    @Test
    void pausedAreasCanOnlyBeRetainedOrRemoved() throws Exception {
        var admin = new Browser();
        assertThat(admin.login("administrator@example.test", "only-for-integration-tests").statusCode()).isEqualTo(204);
        String name = "Khu vực " + UUID.randomUUID();
        var area = admin.change("POST", "/admin/areas", Map.of("name", name, "active", true));
        String areaId = parse(area).get("id").asString();
        var rules = new java.util.HashMap<String,Object>(Map.of("skills", java.util.List.of("00000000-0000-4000-8000-000000000011"),
                "areas", java.util.List.of(areaId), "shifts", java.util.List.of(), "leaves", java.util.List.of()));
        var input = new java.util.HashMap<String,Object>(registration(UUID.randomUUID() + "@example.test"));
        input.put("rules", rules);
        String path = "/admin/technicians";
        var created = admin.change("POST", path, input);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(admin.change("PUT", "/admin/areas/" + areaId, Map.of("name", name, "active", false))
                .statusCode()).isEqualTo(200);
        input.put("email", UUID.randomUUID() + "@example.test");
        assertThat(admin.change("POST", path, input).statusCode()).isEqualTo(400);
        path += "/" + parse(created).get("id").asString();
        var update = new java.util.HashMap<String,Object>(Map.of("rules", rules, "fullName", "Tên mới",
                "enabled", true, "accepting", true, "revision", 0));
        var saved = admin.change("PUT", path, update);
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(saved.body()).contains(areaId, "Tên mới");
        rules.put("areas", java.util.List.of());
        update.put("revision", 1);
        assertThat(admin.change("PUT", path, update).statusCode()).isEqualTo(200);
        rules.put("areas", java.util.List.of(areaId));
        update.put("revision", 2);
        assertThat(admin.change("PUT", path, update).statusCode()).isEqualTo(400);
        assertThat(admin.get(path).body()).doesNotContain(areaId);
    }

    private static Map<String, Object> technician(String email) {
        var input = new java.util.HashMap<String, Object>(registration(email));
        input.put("rules", Map.of("skills", java.util.List.of("00000000-0000-4000-8000-000000000011"),
                "areas", java.util.List.of(), "shifts", java.util.List.of(), "leaves", java.util.List.of()));
        return input;
    }

    private static Map<String, String> registration(String email) {
        return Map.of("email", email, "fullName", "Người thử nghiệm", "password", PASSWORD);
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

        HttpResponse<String> send(String method, String path, String body, String contentType, boolean csrf) throws Exception {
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
