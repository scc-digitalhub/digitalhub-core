/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package it.smartcommunitylabdhub.core.websocket;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/**
 * Ends WebSocket sessions when the credentials they were opened with expire.
 *
 * Authorities are read once, at CONNECT, and kept for the whole session: without this, a session
 * would keep receiving notifications after its token expired or its grants were revoked. When
 * the expiry passes, messages to the session are dropped and the session is closed; clients
 * reconnect with fresh credentials.
 *
 * It decorates the WebSocket handler, to know the sessions, and intercepts the client outbound
 * channel, to drop messages to expired sessions until they are closed.
 */
@Slf4j
public class WebSocketSessionExpiry implements WebSocketHandlerDecoratorFactory, ChannelInterceptor, DisposableBean {

    public static final CloseStatus EXPIRED = CloseStatus.POLICY_VIOLATION.withReason("credentials expired");

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, Instant> expirations = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> closings = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler;
    private final Clock clock;

    public WebSocketSessionExpiry() {
        this(Clock.systemUTC());
    }

    public WebSocketSessionExpiry(Clock clock) {
        this.clock = clock;
        this.scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ws-session-expiry");
                t.setDaemon(true);
                return t;
            });
    }

    /**
     * Sets when the session's credentials expire, and schedules its closing.
     */
    public void expireAt(String sessionId, Instant expiresAt) {
        if (sessionId == null || expiresAt == null) {
            return;
        }

        log.debug("session {} expires at {}", sessionId, expiresAt);
        expirations.put(sessionId, expiresAt);

        long delay = Math.max(0, Duration.between(clock.instant(), expiresAt).toMillis());
        ScheduledFuture<?> closing = scheduler.schedule(() -> close(sessionId), delay, TimeUnit.MILLISECONDS);
        ScheduledFuture<?> previous = closings.put(sessionId, closing);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    /**
     * Reports whether the session's credentials have expired. Sessions without an expiry never do.
     */
    public boolean isExpired(String sessionId) {
        Instant expiresAt = sessionId != null ? expirations.get(sessionId) : null;
        return expiresAt != null && !clock.instant().isBefore(expiresAt);
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
                forget(session.getId());
                super.afterConnectionClosed(session, closeStatus);
            }
        };
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        //outbound: drop what the broker sends to expired sessions, until they are closed
        if (SimpMessageType.MESSAGE == SimpMessageHeaderAccessor.getMessageType(message.getHeaders())) {
            String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
            if (isExpired(sessionId)) {
                log.debug("drop message to expired session {}", sessionId);
                return null;
            }
        }

        return message;
    }

    void close(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null && session.isOpen()) {
            log.debug("close expired session {}", sessionId);
            try {
                session.close(EXPIRED);
            } catch (IOException | IllegalStateException e) {
                //ex. concurrent write on the raw session: messages stay dropped, inbound refused
                log.warn("error closing expired session {}: {}", sessionId, e.getMessage());
            }
        }
    }

    void forget(String sessionId) {
        sessions.remove(sessionId);
        expirations.remove(sessionId);
        ScheduledFuture<?> closing = closings.remove(sessionId);
        if (closing != null) {
            closing.cancel(false);
        }
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
