package com.homcare.homcare.dispatch;

import static java.nio.charset.StandardCharsets.UTF_8;

import javax.crypto.spec.SecretKeySpec;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** One mode per backend process. Both checkout and webhook verification use this selection. */
@Component
final class SePayConfig {
    enum Mode { TEST, LIVE }

    final Mode mode;
    final String bank;
    final String account;
    final String va;
    final SecretKeySpec key;

    SePayConfig(Environment env,
                @Value("${homecare.sepay.enabled}") boolean enabled,
                @Value("${homecare.sepay.mode}") Mode mode,
                @Value("${homecare.sepay.bank}") String bank,
                @Value("${homecare.sepay.account}") String account,
                @Value("${homecare.sepay.va}") String va,
                @Value("${homecare.sepay.test-webhook-secret}") String testSecret,
                @Value("${homecare.sepay.live-webhook-secret}") String liveSecret) {
        this.mode = mode;
        this.bank = bank;
        this.account = account;
        this.va = va;
        if (mode == null || (mode == Mode.LIVE && env.matchesProfiles("demo"))) {
            throw new IllegalStateException("Chọn TEST hoặc LIVE cho SePay. Hồ sơ demo chỉ dùng TEST.");
        }
        if (env.matchesProfiles("sqlserver")) {
            String selected = env.getRequiredProperty("homecare.db." + mode);
            if (!selected.equals(env.getRequiredProperty("spring.datasource.url"))
                    || env.getRequiredProperty("homecare.db.TEST").equalsIgnoreCase(env.getRequiredProperty("homecare.db.LIVE"))) {
                throw new IllegalStateException("Dùng hai database riêng qua HOMECARE_DB_URL và HOMECARE_LIVE_DB_URL.");
            }
        }
        if (!enabled) {
            key = null;
            return;
        }
        if (testSecret.isEmpty() && liveSecret.isEmpty() && env.containsProperty("HOMECARE_SEPAY_WEBHOOK_SECRET")) {
            LoggerFactory.getLogger(SePayConfig.class).warn(
                    "SePay đang tắt. Đặt HOMECARE_SEPAY_{}_WEBHOOK_SECRET cho chế độ đang chạy.", mode);
            key = null;
            return;
        }
        if (!bank.matches("[A-Za-z0-9]{2,40}") || !account.matches("[A-Za-z0-9]{1,34}")
                || !va.matches("[A-Za-z0-9]{0,34}")) {
            throw new IllegalStateException("Kiểm tra HOMECARE_SEPAY_BANK, HOMECARE_SEPAY_ACCOUNT và HOMECARE_SEPAY_VA.");
        }
        String secret = mode == Mode.LIVE ? liveSecret : testSecret;
        if (secret.isBlank() || !secret.equals(secret.strip())) {
            throw new IllegalStateException("Kiểm tra HOMECARE_SEPAY_" + mode + "_WEBHOOK_SECRET.");
        }
        if (testSecret.equals(liveSecret)) {
            throw new IllegalStateException("Khóa webhook Test và Live phải khác nhau.");
        }
        key = new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256");
    }

    boolean enabled() {
        return key != null;
    }
}
