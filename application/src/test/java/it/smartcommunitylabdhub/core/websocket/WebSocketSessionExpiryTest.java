// SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

package it.smartcommunitylabdhub.core.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

class WebSocketSessionExpiryTest {

    /**
     * A clock the test moves forward.
     */
    static class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
    private final WebSocketSessionExpiry expiry = new WebSocketSessionExpiry(clock);

    @AfterEach
    void tearDown() {
        expiry.destroy();
    }

    private static Message<?> message(SimpMessageType type, String sessionId) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(type);
        accessor.setSessionId(sessionId);
        accessor.setDestination("/notifications/p1/runs");
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static WebSocketSession session(String id) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    @Test
    void sessionsWithoutExpiryNeverExpire() {
        assertThat(expiry.isExpired("s1")).isFalse();
        assertThat(expiry.isExpired(null)).isFalse();
    }

    @Test
    void sessionsExpireAtTheTokenExpiry() {
        expiry.expireAt("s1", clock.instant().plus(Duration.ofHours(1)));
        assertThat(expiry.isExpired("s1")).isFalse();

        clock.advance(Duration.ofHours(1));
        assertThat(expiry.isExpired("s1")).isTrue();
    }

    @Test
    void messagesToExpiredSessionsAreDropped() {
        expiry.expireAt("s1", clock.instant().plus(Duration.ofMinutes(5)));
        clock.advance(Duration.ofMinutes(5));

        assertThat(expiry.preSend(message(SimpMessageType.MESSAGE, "s1"), null)).isNull();
        //other sessions, and frames other than messages, pass
        assertThat(expiry.preSend(message(SimpMessageType.MESSAGE, "s2"), null)).isNotNull();
        assertThat(expiry.preSend(message(SimpMessageType.DISCONNECT_ACK, "s1"), null)).isNotNull();
    }

    @Test
    void messagesToValidSessionsPass() {
        expiry.expireAt("s1", clock.instant().plus(Duration.ofMinutes(5)));

        assertThat(expiry.preSend(message(SimpMessageType.MESSAGE, "s1"), null)).isNotNull();
    }

    @Test
    void expiredSessionsAreClosed() throws Exception {
        WebSocketSession session = session("s1");
        WebSocketHandler handler = expiry.decorate(mock(WebSocketHandler.class));
        handler.afterConnectionEstablished(session);

        //already expired: closed at once
        expiry.expireAt("s1", clock.instant());

        verify(session, timeout(2000)).close(WebSocketSessionExpiry.EXPIRED);
    }

    @Test
    void closedSessionsAreForgotten() throws Exception {
        WebSocketSession session = session("s1");
        WebSocketHandler handler = expiry.decorate(mock(WebSocketHandler.class));
        handler.afterConnectionEstablished(session);
        expiry.expireAt("s1", clock.instant().plus(Duration.ofMillis(300)));

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        clock.advance(Duration.ofMinutes(1));

        assertThat(expiry.isExpired("s1")).isFalse();
        Thread.sleep(600);
        verify(session, never()).close(WebSocketSessionExpiry.EXPIRED);
    }
}
