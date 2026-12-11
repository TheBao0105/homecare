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

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=only-for-integration-tests",
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo"
})
class HomecareApplicationTests {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String PASSWORD = "customer-test-password";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";

    @LocalServerPort
    int port;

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
        var technician = admin.change("POST", "/admin/technicians", registration(techEmail));
        assertThat(technician.statusCode()).isEqualTo(201);
        assertThat(parse(technician).get("role").asString()).isEqualTo("TECHNICIAN");
        Browser staff = new Browser();
        assertThat(staff.login(techEmail, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(staff.get("/account/addresses").statusCode()).isEqualTo(403);
        assertThat(staff.get("/admin/services").statusCode()).isEqualTo(403);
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
