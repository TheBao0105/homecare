package com.homcare.homcare.booking;

import java.io.IOException;
import java.util.function.Predicate;
import java.util.concurrent.ConcurrentHashMap;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.dispatch.PaymentChanged;
import com.homcare.homcare.web.AuthenticatedSocket;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Announce committed completions and staff payment updates. Each screen reads its own view through the authenticated API. */
@Component
class BookingCompletionSocket extends AuthenticatedSocket {
    private final ConcurrentHashMap<WebSocketSession, Actor> viewers = new ConcurrentHashMap<>();

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this, "/api/ws/booking-completions");
    }

    @Override
    protected void subscribe(WebSocketSession session, AccountService.Login login) throws IOException {
        viewers.put(session, Actor.of(login));
        session.sendMessage(new TextMessage("READY"));
    }

    @TransactionalEventListener
    void afterCommit(WorkChecks.Finished event) {
        if (event.target() != BookingStatus.COMPLETED) return;
        broadcast(event.booking().id(), actor -> actor.canView(event.booking()));
    }

    @TransactionalEventListener
    void paymentChanged(PaymentChanged.Staff event) {
        broadcast(event.bookingId(), actor -> actor.role() == AccountService.Role.ADMIN
                || (actor.role() == AccountService.Role.TECHNICIAN && actor.id().equals(event.technicianId())));
    }

    private void broadcast(String id, Predicate<Actor> visible) {
        viewers.forEach((session, actor) -> {
            if (visible.test(actor)) sendUpdate(session, id);
        });
    }

    @Override
    protected void unsubscribe(WebSocketSession session) {
        viewers.remove(session);
    }
}
