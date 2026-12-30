package com.homcare.homcare.dispatch;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.homcare.homcare.account.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@ConditionalOnProperty(name = "homecare.sepay.enabled", havingValue = "true")
class SePayController {
    private final SePayService payments;
    private final JsonMapper json;
    private final SecretKeySpec key;

    SePayController(SePayService payments, JsonMapper json, SePayConfig config) {
        this.payments = payments;
        this.json = json;
        this.key = config.key;
    }

    @PostMapping("/api/account/orders/{id}/sepay")
    SePayService.Checkout checkout(@AuthenticationPrincipal AccountService.Login customer, @PathVariable String id) {
        if (key == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return payments.checkout(customer.accountId(), id);
    }

    @PostMapping(path = "/api/sepay/webhook", consumes = "application/json")
    Map<String, Boolean> webhook(@RequestHeader(value = "X-SePay-Timestamp", defaultValue = "") String timestamp,
                                 @RequestHeader(value = "X-SePay-Signature", defaultValue = "") String signature,
                                 HttpServletRequest request) throws IOException, GeneralSecurityException {
        if (key == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!timestamp.matches("[0-9]{10}") || Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) > 300
                || !signature.matches("sha256=[0-9a-f]{64}")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        byte[] body = request.getInputStream().readNBytes(65537);
        if (body.length > 65536) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        mac.update((timestamp + ".").getBytes(US_ASCII));
        if (!MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature.substring(7)))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        try {
            var event = json.readTree(body);
            var id = event.path("id");
            var amount = event.path("transferAmount");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || !amount.isIntegralNumber() || !amount.canConvertToLong()) {
                throw Problems.badRequest("Mã giao dịch hoặc số tiền không hợp lệ.");
            }
            payments.receive(new SePayService.Transfer(id.asLong(), event.path("gateway").asString(""),
                    event.path("accountNumber").asString(""), event.path("subAccount").asString(""),
                    event.path("transferType").asString(""), event.path("code").asString(""), amount.asLong()));
        } catch (JacksonException malformed) {
            throw Problems.badRequest("Dữ liệu SePay không hợp lệ.");
        }
        return Map.of("success", true);
    }
}
