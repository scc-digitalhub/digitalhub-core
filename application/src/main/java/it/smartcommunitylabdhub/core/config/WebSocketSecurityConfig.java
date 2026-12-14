/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2025 the original author or authors.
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

package it.smartcommunitylabdhub.core.config;

import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.components.websocket.UserNotificationService;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.messaging.access.intercept.MessageAuthorizationContext;
import org.springframework.security.messaging.access.intercept.MessageMatcherDelegatingAuthorizationManager;

/**
 * Authorization of the STOMP messages clients send.
 *
 * Clients only receive: they connect, subscribe and unsubscribe, and never publish. A
 * subscription to a project's notifications (/notifications/{project}/**) requires the same
 * authorities as reading the project over the API; user destinations (/user/**) only an
 * authenticated user. Anything else is denied.
 */
@Configuration
@EnableWebSocketSecurity
public class WebSocketSecurityConfig {

    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_USER = "ROLE_USER";

    private static final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    @Bean
    public AuthorizationManager<Message<?>> messageAuthorizationManager(
        MessageMatcherDelegatingAuthorizationManager.Builder messages,
        SecurityProperties securityProperties
    ) {
        if (!securityProperties.isRequired()) {
            //as the API without security: everything is allowed
            return messages.anyMessage().permitAll().build();
        }

        return rules(messages).build();
    }

    /**
     * The rules for a secured instance, in order: the first matching rule decides.
     */
    public static MessageMatcherDelegatingAuthorizationManager.Builder rules(
        MessageMatcherDelegatingAuthorizationManager.Builder messages
    ) {
        return messages
            //connect requires credentials, the AuthInterceptor reads them
            .simpTypeMatchers(SimpMessageType.CONNECT)
            .authenticated()
            .simpTypeMatchers(SimpMessageType.HEARTBEAT, SimpMessageType.UNSUBSCRIBE, SimpMessageType.DISCONNECT)
            .permitAll()
            //user destinations are resolved per user by the broker
            .simpSubscribeDestMatchers(UserNotificationService.USER_PREFIX + "**")
            .authenticated()
            //project destinations require access to the project
            .simpSubscribeDestMatchers(UserNotificationService.PROJECT_PATTERN)
            .access(WebSocketSecurityConfig::projectAccess)
            //clients never publish, and nothing else is offered
            .anyMessage()
            .denyAll();
    }

    /**
     * Grants admins and the users of the project in the destination, as the API does.
     */
    @SuppressWarnings("deprecation")
    public static AuthorizationDecision projectAccess(
        Supplier<Authentication> authentication,
        MessageAuthorizationContext<?> context
    ) {
        Authentication auth = authentication.get();
        String project = context.getVariables().get(UserNotificationService.PROJECT_VARIABLE);
        if (project == null || project.isBlank() || !trustResolver.isAuthenticated(auth)) {
            return new AuthorizationDecision(false);
        }

        Set<String> authorities = AuthorityUtils.authorityListToSet(auth.getAuthorities());
        return new AuthorizationDecision(
            authorities.contains(ROLE_ADMIN) ||
            authorities.contains(project + ":" + ROLE_USER) ||
            authorities.contains(project + ":" + ROLE_ADMIN)
        );
    }

    /**
     * Disables CSRF for STOMP: clients authenticate CONNECT with a token header, not a cookie.
     * Spring Security uses the bean with this name in place of its CSRF interceptor.
     */
    @Bean(name = "csrfChannelInterceptor")
    public ChannelInterceptor csrfChannelInterceptor() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                return message;
            }
        };
    }
}
