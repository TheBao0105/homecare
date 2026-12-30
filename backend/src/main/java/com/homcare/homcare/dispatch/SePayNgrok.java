package com.homcare.homcare.dispatch;

import java.io.IOException;
import java.net.URI;

import com.ngrok.Forwarder;
import com.ngrok.Http;
import com.ngrok.Session;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
final class SePayNgrok {
    private static final Logger LOG = LoggerFactory.getLogger(SePayNgrok.class);
    private static final String WEBHOOK_POLICY = """
            on_http_request:
              - expressions:
                  - "req.method != 'POST' || req.url.path != '/api/sepay/webhook'"
                actions:
                  - type: custom-response
                    config:
                      status_code: 404
                      content: "Not found"
            """;

    private final SePayConfig config;
    private final String domain;
    private final String token;
    private Session session;
    private Forwarder.Endpoint tunnel;

    SePayNgrok(SePayConfig config, @Value("${homecare.sepay.ngrok-domain}") String domain,
               @Value("${homecare.sepay.ngrok-authtoken}") String token) {
        this.config = config;
        this.domain = domain.strip();
        this.token = token.strip();
    }

    @EventListener
    synchronized void start(ApplicationReadyEvent event) {
        if (!config.enabled() || domain.isEmpty() || session != null) return;
        if (!domain.matches("[a-z0-9][a-z0-9-]{0,62}\\.ngrok(-free)?\\.(dev|app)")) {
            LOG.warn("Tên miền ngrok không hợp lệ. Chỉ nhập tên miền, không kèm https:// hoặc đường dẫn.");
            return;
        }
        Integer port = event.getApplicationContext().getEnvironment().getProperty("local.server.port", Integer.class);
        if (port == null) return;
        if (token.isEmpty()) {
            LOG.warn("Chưa có HOMECARE_SEPAY_NGROK_AUTHTOKEN hoặc NGROK_AUTHTOKEN. Webhook SePay {} chưa kết nối.", config.mode);
            return;
        }
        try {
            session = Session.withAuthtoken(token).connect();
            tunnel = session.httpEndpoint().scheme(Http.Scheme.HTTPS).domain(domain)
                    .trafficPolicy(WEBHOOK_POLICY)
                    .forward(URI.create("http://127.0.0.1:" + port).toURL());
            LOG.info("SePay {} · Webhook đã kết nối · {}/api/sepay/webhook", config.mode, tunnel.getUrl());
        } catch (IOException | RuntimeException | LinkageError ex) {
            stop();
            // Provider errors can include the supplied authtoken.
            LOG.warn("Không mở được ngrok cho SePay {} ({}). Kiểm tra tài khoản, tên miền và kết nối mạng.",
                    config.mode, ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    synchronized void stop() {
        try (var activeSession = session; var activeTunnel = tunnel) {
            tunnel = null;
            session = null;
        } catch (IOException | RuntimeException | LinkageError ex) {
            LOG.warn("Không đóng được ngrok cho SePay {}.", config.mode);
        }
    }
}
