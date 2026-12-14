// SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

package it.smartcommunitylabdhub.core.websocket;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.core.authorization.UserAuthenticationManagerBuilderImpl;
import it.smartcommunitylabdhub.core.config.WebSocketConfig;
import it.smartcommunitylabdhub.core.config.WebSocketSecurityConfig;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.AbstractSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

/**
 * The client inbound channel as the application builds it: the AuthInterceptor of WebSocketConfig
 * (credentials from the CONNECT header, connected sessions, expiry) followed by the authorization
 * rules Spring Security installs (EnableWebSocketSecurity, CSRF disabled, destination matching),
 * which the rules' own test cannot see.
 */
@SpringJUnitWebConfig(
    classes = { WebSocketConfig.class, WebSocketSecurityConfig.class, WebSocketSecurityWiringTest.Beans.class }
)
@TestPropertySource(properties = "security.api.cors.origins=")
class WebSocketSecurityWiringTest {

    private static final String USERNAME = "admin";
    private static final String PASSWORD = "secret";

    @Configuration
    static class Beans {

        @Bean
        SecurityProperties securityProperties() {
            //basic auth enabled: security is required
            SecurityProperties.BasicAuthenticationProperties basic = new SecurityProperties.BasicAuthenticationProperties();
            basic.setUsername(USERNAME);
            basic.setPassword(PASSWORD);

            SecurityProperties properties = new SecurityProperties();
            properties.setBasic(basic);
            return properties;
        }

        @Bean
        ApplicationProperties applicationProperties() {
            return mock(ApplicationProperties.class);
        }

        @Bean
        UserAuthenticationManagerBuilder authenticationManagerBuilder() {
            //the real identity builder, without user records, projects and credentials providers
            UserAuthenticationManagerBuilderImpl builder = new UserAuthenticationManagerBuilderImpl();
            builder.setEventPublisher(mock(AuthenticationEventPublisher.class));
            builder.setMessageSource(mock(MessageSource.class));
            builder.setCredentialsProviders(List.of());
            builder.setApplicationProperties(mock(ApplicationProperties.class));
            builder.setSecurityProperties(securityProperties());

            //not exposed as a bean: its setters are autowired
            return new UserAuthenticationManagerBuilder() {
                @Override
                public UserAuthenticationManager build(AuthenticationProvider... providers) {
                    return builder.build(providers);
                }

                @Override
                public UserAuthenticationManager build(List<AuthenticationProvider> providers) {
                    return builder.build(providers);
                }
            };
        }
    }

    @Autowired
    @Qualifier("clientInboundChannel")
    AbstractSubscribableChannel inbound;

    @Autowired
    WebSocketSessionExpiry sessionExpiry;

    //one WebSocket session per test (the context, and the session expiry, are shared)
    private final String sessionId = UUID.randomUUID().toString();

    //the WebSocket session attributes, shared by all the frames of the session
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private static Authentication user(String... authorities) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken("alice", null, authorities);
        auth.setAuthenticated(true);
        return auth;
    }

    private static String basic(String username, String password) {
        String credentials = username + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private Message<byte[]> frame(StompCommand command, String destination, Authentication user, String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(attributes);
        if (command == StompCommand.SUBSCRIBE) {
            accessor.setSubscriptionId("sub-1");
        }
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (user != null) {
            accessor.setUser(user);
        }
        if (authorization != null) {
            accessor.addNativeHeader(HttpHeaders.AUTHORIZATION, authorization);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<byte[]> frame(StompCommand command, String destination, Authentication user) {
        return frame(command, destination, user, null);
    }

    private void connect() {
        inbound.send(frame(StompCommand.CONNECT, null, null, basic(USERNAME, PASSWORD)));
    }

    @Test
    void connectWithCredentialsNeedsNoCsrfToken() {
        assertThatCode(this::connect).doesNotThrowAnyException();
    }

    @Test
    void connectWithoutCredentialsIsDenied() {
        Message<byte[]> message = frame(StompCommand.CONNECT, null, null);
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithTheHandshakeUserOnlyIsDenied() {
        //a user from the handshake (ex. an HTTP session cookie) is never trusted: the header is required
        Message<byte[]> message = frame(StompCommand.CONNECT, null, user("ROLE_USER", "ROLE_ADMIN"));
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithUnsupportedCredentialsIsDenied() {
        //no jwt configured: bearer tokens are not read
        Message<byte[]> message = frame(StompCommand.CONNECT, null, null, "Bearer token");
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithWrongCredentialsIsDenied() {
        Message<byte[]> message = frame(StompCommand.CONNECT, null, null, basic(USERNAME, "wrong"));
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(BadCredentialsException.class);
    }

    @Test
    void framesWithoutConnectAreDenied() {
        //the user would be the handshake one
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");
        Message<byte[]> message = frame(StompCommand.SUBSCRIBE, "/notifications/p1/runs/r1", alice);
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void disconnectIsAlwaysAllowed() {
        assertThatCode(() -> inbound.send(frame(StompCommand.DISCONNECT, null, null))).doesNotThrowAnyException();
    }

    //after CONNECT the frames carry the session user: the tests set it to check the rules

    @Test
    void subscribeToOwnProjectIsAllowed() {
        connect();
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");
        assertThatCode(() -> inbound.send(frame(StompCommand.SUBSCRIBE, "/notifications/p1/runs/r1", alice)))
            .doesNotThrowAnyException();
    }

    @Test
    void subscribeToOtherProjectIsDenied() {
        connect();
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");
        Message<byte[]> message = frame(StompCommand.SUBSCRIBE, "/notifications/p2/runs", alice);
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void sendIsDenied() {
        connect();
        Authentication admin = user("ROLE_USER", "ROLE_ADMIN");
        Message<byte[]> message = frame(StompCommand.SEND, "/notifications/p1/runs/r1", admin);
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
    }

    @Test
    void expiredSessionsAreDenied() {
        connect();
        sessionExpiry.expireAt(sessionId, Instant.now().minusSeconds(1));

        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");
        Message<byte[]> message = frame(StompCommand.SUBSCRIBE, "/notifications/p1/runs/r1", alice);
        assertThatThrownBy(() -> inbound.send(message))
            .isInstanceOf(MessageDeliveryException.class)
            .hasRootCauseInstanceOf(AccessDeniedException.class);
        //clients can still leave
        assertThatCode(() -> inbound.send(frame(StompCommand.DISCONNECT, null, alice))).doesNotThrowAnyException();
    }
}
