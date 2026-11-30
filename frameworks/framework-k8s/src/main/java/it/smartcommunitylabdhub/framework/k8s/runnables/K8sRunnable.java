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

package it.smartcommunitylabdhub.framework.k8s.runnables;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import it.smartcommunitylabdhub.commons.infrastructure.ConfigurableRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.Configuration;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.SecuredRunnable;
import it.smartcommunitylabdhub.framework.k8s.model.ContextRef;
import it.smartcommunitylabdhub.framework.k8s.model.ContextSource;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreAffinity;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreEnv;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreImagePullPolicy;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLabel;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLog;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreMetric;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreNodeSelector;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreResources;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreToleration;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreVolume;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.util.StringUtils;

@SuperBuilder(toBuilder = true)
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@ToString
@JsonIgnoreProperties(ignoreUnknown = true)
public class K8sRunnable implements RunRunnable, SecuredRunnable, ConfigurableRunnable, CredentialsContainer {

    public static final String[] FINAL_STATES = {
        K8sRunnableState.DELETED.name(),
        K8sRunnableState.ERROR.name(),
        K8sRunnableState.STOPPED.name(),
    };

    public static final String[] TRANSIENT_STATES = {
        K8sRunnableState.READY.name(),
        K8sRunnableState.STOP.name(),
        K8sRunnableState.RESUME.name(),
        K8sRunnableState.DELETING.name(),
    };

    private String id;

    private String user;

    private String project;

    private String runtime;

    private String task;

    private String image;

    private String[] command;

    private String[] args;

    private List<CoreEnv> envs;

    private List<CoreEnv> secrets;

    private CoreResources resources;

    private List<CoreVolume> volumes;

    @JsonProperty("node_selector")
    private List<CoreNodeSelector> nodeSelector;

    private CoreAffinity affinity;

    private List<CoreToleration> tolerations;

    private String runtimeClass;

    private String priorityClass;

    private CoreImagePullPolicy imagePullPolicy;

    //securityContext
    private Integer runAsUser;
    private Integer runAsGroup;
    private Integer fsGroup;

    private List<CoreLabel> labels;

    private String template;

    private String state;

    private String error;

    private String message;

    private Map<String, Serializable> results;
    private List<Map<String, Serializable>> events;

    @JsonIgnore
    @ToString.Exclude
    private List<CoreLog> logs;

    @JsonIgnore
    @ToString.Exclude
    private List<CoreMetric> metrics;

    @ToString.Exclude
    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    private List<Credentials> credentials;

    @ToString.Exclude
    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    private List<Configuration> configurations;

    @JsonProperty("context_refs")
    private List<ContextRef> contextRefs;

    @JsonProperty("context_sources")
    private List<ContextSource> contextSources;

    @Override
    public String getFramework() {
        return "k8s";
    }

    @Override
    public void eraseCredentials() {
        this.credentials = null;
    }

    @Override
    public void setConfigurations(Collection<Configuration> configurations) {
        if (configurations == null) {
            this.configurations = null;
        } else {
            //copy to detach + ensure serializable
            this.configurations = new ArrayList<>(configurations);
        }
    }

    @Override
    public void setCredentials(Collection<Credentials> credentials) {
        if (credentials == null) {
            this.credentials = null;
        } else {
            //copy to detach + ensure serializable
            this.credentials = new ArrayList<>(credentials);
        }
    }

    @JsonIgnore
    public Map<String, String> getCredentialsMap() {
        //export to map
        return credentials == null
            ? Map.of()
            : credentials
                  .stream()
                  .flatMap(c -> c.toMap().entrySet().stream())
                  //filter empty
                  .filter(e -> StringUtils.hasText(e.getValue()))
                  .collect(Collectors.toMap(e -> e.getKey(), e -> e.getValue()));
    }

    @JsonIgnore
    public Map<String, String> getConfigurationMap() {
        return configurations == null
            ? Map.of()
            : configurations
                  .stream()
                  .flatMap(c -> c.toStringMap().entrySet().stream())
                  //filter empty
                  .filter(e -> StringUtils.hasText(e.getValue()))
                  .collect(Collectors.toMap(e -> e.getKey(), e -> e.getValue()));
    }

    //final state means we won't watch it anymore, so we can remove from store and stop sending events
    public boolean isFinal() {
        return Arrays.asList(FINAL_STATES).contains(getState());
    }

    //transient state means we are waiting for an update from the framework
    public boolean isTransient() {
        return Arrays.asList(TRANSIENT_STATES).contains(getState());
    }

    public abstract static class K8sRunnableBuilder<
        C extends K8sRunnable,
        B extends K8sRunnable.K8sRunnableBuilder<C, B>
    > {

        public B command(String command) {
            if (command != null) {
                this.command = new String[] { command };
            }

            return (B) this;
        }

        public B command(String... command) {
            this.command = command;
            return (B) this;
        }

        public B command(List<String> command) {
            if (command != null) {
                this.command = command.toArray(new String[0]);
            }
            return (B) this;
        }

        public B arg(String arg) {
            if (arg != null) {
                this.args = new String[] { arg };
            }
            return (B) this;
        }

        public B args(String... args) {
            this.args = args;
            return (B) this;
        }

        public B args(List<String> args) {
            if (args != null) {
                this.args = args.toArray(new String[0]);
            }
            return (B) this;
        }
    }
}
