package com.homcare.homcare.web;

import java.io.IOException;

import com.homcare.homcare.account.AccountService;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.handler.TextWebSocketHandler;

public abstract class AuthenticatedSocket extends TextWebSocketHandler implements WebSocketConfigurer {
    @Override
    public final void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (!(session.getPrincipal() instanceof Authentication auth)
                || !(auth.getPrincipal() instanceof AccountService.Login login)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        synchronized (session) {
            subscribe(session, login);
        }
    }

    protected abstract void subscribe(WebSocketSession session, AccountService.Login login) throws IOException;

    protected final void sendUpdate(WebSocketSession session, String value) {
        synchronized (session) {
            try {
                if (session.isOpen()) session.sendMessage(new TextMessage(value));
            } catch (IOException | IllegalStateException disconnected) {
                unsubscribe(session);
                try {
                    session.close(CloseStatus.SERVER_ERROR);
                } catch (IOException ignored) {
                    // Already disconnected.
                }
            }
        }
    }

    @Override
    public final void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        unsubscribe(session);
    }

    protected abstract void unsubscribe(WebSocketSession session);
}
