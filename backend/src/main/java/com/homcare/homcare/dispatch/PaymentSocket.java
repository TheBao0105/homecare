package com.homcare.homcare.dispatch;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.web.AuthenticatedSocket;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** One-way status hints. Receipts remain behind the authenticated order API. */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class PaymentSocket extends AuthenticatedSocket {
    private record Watch(String customerId, String bookingId) {}

    private final ConcurrentHashMap<Watch, Set<WebSocketSession>> watchers = new ConcurrentHashMap<>();
    private final Bookings bookings;

    PaymentSocket(Bookings bookings) {
        this.bookings = bookings;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this, "/api/ws/payments/{id}");
    }

    @Override
    protected void subscribe(WebSocketSession session, AccountService.Login customer) throws IOException {
        String path = session.getUri().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        var watch = new Watch(customer.accountId(), id);
        // Subscribe before reading the snapshot so a commit during (re)connection cannot be missed.
        session.getAttributes().put("watch", watch);
        watchers.compute(watch, (key, sessions) -> {
            if (sessions == null) sessions = new CopyOnWriteArraySet<>();
            sessions.add(session);
            return sessions;
        });
        var booking = bookings.find(id).filter(b -> b.customerId().equals(customer.accountId()));
        if (booking.isEmpty()) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        var current = booking.get();
        session.sendMessage(new TextMessage("PAID".equals(current.paymentStatus()) ? "PAID" : current.status().name()));
    }

    @TransactionalEventListener
    void afterCommit(PaymentChanged change) {
        var watch = new Watch(change.customerId(), change.bookingId());
        for (var session : watchers.getOrDefault(watch, Set.of())) {
            sendUpdate(session, change.status());
        }
    }

    @Override
    protected void unsubscribe(WebSocketSession session) {
        var watch = (Watch) session.getAttributes().remove("watch");
        if (watch != null) {
            watchers.computeIfPresent(watch, (key, sessions) -> {
                sessions.remove(session);
                return sessions.isEmpty() ? null : sessions;
            });
        }
    }
}
