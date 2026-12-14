// SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

package it.smartcommunitylabdhub.core.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import it.smartcommunitylabdhub.core.config.WebSocketSecurityConfig;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.messaging.access.intercept.MessageMatcherDelegatingAuthorizationManager;

class WebSocketAuthorizationTest {

    private final AuthorizationManager<Message<?>> manager = WebSocketSecurityConfig
        .rules(new MessageMatcherDelegatingAuthorizationManager.Builder())
        .build();

    private static Authentication user(String... authorities) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken("alice", null, authorities);
        auth.setAuthenticated(true);
        return auth;
    }

    private static Authentication anonymous() {
        return new AnonymousAuthenticationToken("key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
    }

    private static Message<?> message(SimpMessageType type, String destination) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(type);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        accessor.setSessionId("session");
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private boolean granted(Authentication auth, SimpMessageType type, String destination) {
        AuthorizationResult result = manager.authorize(() -> auth, message(type, destination));
        return result != null && result.isGranted();
    }

    private boolean canSubscribe(Authentication auth, String destination) {
        return granted(auth, SimpMessageType.SUBSCRIBE, destination);
    }

    @Test
    void projectUsersSubscribeToTheirProject() {
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");

        assertThat(canSubscribe(alice, "/notifications/p1/runs")).isTrue();
        assertThat(canSubscribe(alice, "/notifications/p1/runs/abc")).isTrue();
        assertThat(canSubscribe(alice, "/notifications/p1/projects/p1")).isTrue();
    }

    @Test
    void projectAdminsSubscribeToTheirProject() {
        assertThat(canSubscribe(user("ROLE_USER", "p1:ROLE_ADMIN"), "/notifications/p1/models")).isTrue();
    }

    @Test
    void otherProjectsAreDenied() {
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");

        assertThat(canSubscribe(alice, "/notifications/p2/runs")).isFalse();
        assertThat(canSubscribe(alice, "/notifications/p2/runs/abc")).isFalse();
        assertThat(canSubscribe(alice, "/notifications/p2/projects/p2")).isFalse();
    }

    @Test
    void patternsCannotWidenASubscription() {
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");

        //the broker matches subscriptions as patterns: the project segment must be the project
        for (String destination : List.of(
            "/notifications/*/runs",
            "/notifications/**",
            "/notifications/{x}/runs",
            "/notifications/p1*/runs"
        )) {
            assertThat(canSubscribe(alice, destination)).as(destination).isFalse();
        }
    }

    @Test
    void crossProjectChannelsAreGone() {
        //without a project, the first segment is read as one: no user has access to a project "runs"
        assertThat(canSubscribe(user("ROLE_USER", "p1:ROLE_USER"), "/notifications/runs")).isFalse();
    }

    @Test
    void adminsSubscribeToAnyProject() {
        Authentication admin = user("ROLE_USER", "ROLE_ADMIN");

        assertThat(canSubscribe(admin, "/notifications/p1/runs")).isTrue();
        assertThat(canSubscribe(admin, "/notifications/p2/artifacts/abc")).isTrue();
    }

    @Test
    void usersWithoutProjectsAreDenied() {
        assertThat(canSubscribe(user("ROLE_USER"), "/notifications/p1/runs")).isFalse();
    }

    @Test
    void userDestinationsRequireAuthentication() {
        assertThat(canSubscribe(user("ROLE_USER"), "/user/notifications/runs")).isTrue();
        assertThat(canSubscribe(anonymous(), "/user/notifications/runs")).isFalse();
    }

    @Test
    void anonymousIsDenied() {
        assertThat(granted(anonymous(), SimpMessageType.CONNECT, null)).isFalse();
        assertThat(canSubscribe(anonymous(), "/notifications/p1/runs")).isFalse();
    }

    @Test
    void sessionFramesAreAllowed() {
        assertThat(granted(user("ROLE_USER"), SimpMessageType.CONNECT, null)).isTrue();
        assertThat(granted(anonymous(), SimpMessageType.HEARTBEAT, null)).isTrue();
        assertThat(granted(anonymous(), SimpMessageType.UNSUBSCRIBE, null)).isTrue();
        assertThat(granted(anonymous(), SimpMessageType.DISCONNECT, null)).isTrue();
    }

    @Test
    void clientsNeverPublish() {
        Authentication alice = user("ROLE_USER", "p1:ROLE_USER");
        Authentication admin = user("ROLE_USER", "ROLE_ADMIN");

        assertThat(granted(alice, SimpMessageType.MESSAGE, "/notifications/p1/runs/abc")).isFalse();
        assertThat(granted(admin, SimpMessageType.MESSAGE, "/notifications/p1/runs/abc")).isFalse();
        assertThat(granted(admin, SimpMessageType.MESSAGE, "/api/anything")).isFalse();
    }

    @Test
    void otherDestinationsAreDenied() {
        assertThat(canSubscribe(user("ROLE_USER", "ROLE_ADMIN"), "/api/anything")).isFalse();
        assertThat(canSubscribe(user("ROLE_USER", "ROLE_ADMIN"), "/topic/anything")).isFalse();
    }
}
