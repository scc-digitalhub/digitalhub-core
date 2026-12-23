/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.services.AuthorizableAwareEntityService;
import it.smartcommunitylabdhub.authorization.services.CredentialsProvider;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import it.smartcommunitylabdhub.authorization.owner.DelegatedSecurityContext;
import it.smartcommunitylabdhub.authorization.owner.OwnerContextManager.Scope;
import it.smartcommunitylabdhub.projects.Project;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Async work on behalf of the owner restores the full identity: roles, upstream roles, project authorities,
 * attributes and the credentials processed from them, without storing anything.
 */
class OwnerContextManagerImplTest {

    private static final String OWNER = "alice";
    private static final String OWNER_ID = "0p45jgv0qn79rf3xqkevrn09m1";
    private static final String ACTOR = "bob";
    private static final String ACTOR_ID = "7z2m4c9h1kq8w5n3r6t0v2x4y8";

    private UserRepository userRepository;
    private OwnerContextManagerImpl ownerContext;

    //credentials derived from the stored attributes
    record RoleCredentials(String role) implements Credentials {
        @Override
        public String toJson() {
            return "{\"role\":\"" + role + "\"}";
        }

        @Override
        public Map<String, String> toMap() {
            return Map.of("role", role);
        }
    }

    static class RoleProvider implements CredentialsProvider<RoleCredentials> {

        @Override
        public Credentials process(UserAuthentication auth) {
            //changes made while processing are stored only at login
            auth.setAttribute("test", "processed", "yes");

            Object role = auth.getAttribute(UserAuthentication.UPSTREAM_NAMESPACE, "db_role");
            return role instanceof String r ? new RoleCredentials(r) : null;
        }

        @Override
        public RoleCredentials get(UserAuthentication auth) {
            return null;
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userRepository = mock(UserRepository.class);
        when(userRepository.find(OWNER)).thenReturn(
            User.builder()
                .id(OWNER_ID)
                .username(OWNER)
                .roles(new String[] { "ops" })
                .attributes(
                    Map.of(
                        UserAuthentication.UPSTREAM_NAMESPACE,
                        Map.of("roles", List.of("ROLE_ADMIN", "p1"), "db_role", "reader"),
                        "other",
                        Map.of("key", "value")
                    )
                )
                .build()
        );

        AuthorizableAwareEntityService<Project> projectAuthHelper = mock(AuthorizableAwareEntityService.class);
        when(projectAuthHelper.findIdsByCreatedBy(OWNER)).thenReturn(List.of("p2"));
        when(projectAuthHelper.findIdsBySharedTo(anyString())).thenReturn(List.of());

        SecurityProperties securityProperties = new SecurityProperties();
        SecurityProperties.OidcAuthenticationProperties oidc = new SecurityProperties.OidcAuthenticationProperties();
        oidc.setClaim("roles");
        securityProperties.setOidc(oidc);

        ApplicationProperties applicationProperties = mock(ApplicationProperties.class);
        when(applicationProperties.getEndpoint()).thenReturn("http://localhost:8080");

        UserAuthenticationManagerBuilderImpl builder = new UserAuthenticationManagerBuilderImpl();
        builder.setEventPublisher(mock(AuthenticationEventPublisher.class));
        builder.setMessageSource(mock(MessageSource.class));
        builder.setCredentialsProviders(List.of(new RoleProvider()));
        builder.setProjectAuthHelper(projectAuthHelper);
        builder.setUserRepository(userRepository);
        builder.setApplicationProperties(applicationProperties);
        builder.setSecurityProperties(securityProperties);

        ownerContext = new OwnerContextManagerImpl();
        ownerContext.setAuthenticationManagerBuilder(builder);

        SecurityContextHolder.getContext()
            .setAuthentication(new UserAuthentication(ACTOR_ID, ACTOR, null, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ownerScopeRestoresTheFullIdentity() {
        try (Scope scope = ownerContext.asOwner(OWNER)) {
            SecurityContext context = SecurityContextHolder.getContext();
            assertThat(context).isInstanceOf(DelegatedSecurityContext.class);
            assertThat(((DelegatedSecurityContext) context).getActor()).isEqualTo(ACTOR);
            Authentication actor = ((DelegatedSecurityContext) context).getActorAuthentication();
            assertThat(actor).isInstanceOf(UserAuthentication.class);
            assertThat(((UserAuthentication) actor).getId()).isEqualTo(ACTOR_ID);

            Authentication auth = context.getAuthentication();
            assertThat(auth).isInstanceOf(UserAuthentication.class);
            UserAuthentication user = (UserAuthentication) auth;
            assertThat(user.getName()).isEqualTo(OWNER);
            assertThat(user.getId()).isEqualTo(OWNER_ID);

            //roles: assigned plus mapped from upstream
            assertThat(user.getRoles()).containsExactlyInAnyOrder("ops", "ROLE_ADMIN", "p1:ROLE_USER");

            //authorities: base role, roles, project authorities recomputed
            assertThat(user.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("ROLE_USER", "ops", "ROLE_ADMIN", "p1:ROLE_USER", "p2:ROLE_ADMIN");

            //attributes, every namespace
            assertThat(user.getAttribute(UserAuthentication.UPSTREAM_NAMESPACE, "db_role")).isEqualTo("reader");
            assertThat(user.getAttribute("other", "key")).isEqualTo("value");

            //credentials processed from the attributes
            assertThat(user.getCredentials()).containsExactly(new RoleCredentials("reader"));
        }

        //previous context restored
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo(ACTOR);

        //building the identity stores nothing
        verify(userRepository, never()).merge(anyString(), any());
        verify(userRepository, never()).setRoles(anyString(), any());
    }

    @Test
    void ownerWithoutRecordGetsTheBaseIdentity() {
        try (Scope scope = ownerContext.asOwner("carol")) {
            UserAuthentication user = (UserAuthentication) SecurityContextHolder.getContext().getAuthentication();

            assertThat(user.getName()).isEqualTo("carol");
            assertThat(user.getRoles()).isEmpty();
            assertThat(user.getAuthorities().stream().map(GrantedAuthority::getAuthority)).containsExactly(
                "ROLE_USER"
            );
            assertThat(user.getCredentials()).isEmpty();
        }

        verify(userRepository, never()).merge(anyString(), any());
    }
}
