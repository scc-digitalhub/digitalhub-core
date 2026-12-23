/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * Copyright 2025 the original author or authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package it.smartcommunitylabdhub.core.authorization;

import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.services.AuthorizableAwareEntityService;
import it.smartcommunitylabdhub.authorization.services.CredentialsProvider;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.projects.Project;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class UserAuthenticationManagerBuilderImpl implements UserAuthenticationManagerBuilder {

    private List<CredentialsProvider<?>> credentialsProviders = Collections.emptyList();
    private AuthorizableAwareEntityService<Project> projectAuthHelper;
    private AuthenticationEventPublisher eventPublisher;
    private MessageSource messageSource;
    private UserRepository userRepository;
    private AuditPublisher auditPublisher;
    private String issuer;
    private List<String> rolesClaims = Collections.emptyList();

    @Autowired(required = false)
    public void setAuditPublisher(AuditPublisher auditPublisher) {
        this.auditPublisher = auditPublisher;
    }

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired
    public void setApplicationProperties(ApplicationProperties applicationProperties) {
        //core tokens are issued by the application endpoint
        this.issuer = applicationProperties != null ? applicationProperties.getEndpoint() : null;
    }

    @Autowired
    public void setSecurityProperties(SecurityProperties securityProperties) {
        //upstream claims holding roles
        List<String> claims = new ArrayList<>();
        if (securityProperties != null && securityProperties.getOidc() != null) {
            claims.add(securityProperties.getOidc().getClaim());
        }
        if (securityProperties != null && securityProperties.getJwt() != null) {
            claims.add(securityProperties.getJwt().getClaim());
        }
        this.rolesClaims = claims;
    }

    @Autowired
    public void setMessageSource(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    @Autowired
    public void setEventPublisher(AuthenticationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Autowired
    public void setCredentialsProviders(List<CredentialsProvider<?>> providers) {
        if (providers != null) {
            this.credentialsProviders = providers;
        }
    }

    @Autowired
    public void setProjectAuthHelper(AuthorizableAwareEntityService<Project> projectAuthHelper) {
        this.projectAuthHelper = projectAuthHelper;
    }

    public UserAuthenticationManager build(AuthenticationProvider... providers) {
        return build(Arrays.asList(providers));
    }

    public UserAuthenticationManager build(List<AuthenticationProvider> authProviders) {
        UserAuthenticationManagerImpl manager = new UserAuthenticationManagerImpl(authProviders);
        manager.setProviders(credentialsProviders);
        manager.setProjectAuthHelper(projectAuthHelper);
        manager.setUserRepository(userRepository);
        manager.setAuditPublisher(auditPublisher);
        manager.setIssuer(issuer);
        manager.setRolesClaims(rolesClaims);

        manager.setAuthenticationEventPublisher(eventPublisher);
        manager.setMessageSource(messageSource);
        return manager;
    }
}
