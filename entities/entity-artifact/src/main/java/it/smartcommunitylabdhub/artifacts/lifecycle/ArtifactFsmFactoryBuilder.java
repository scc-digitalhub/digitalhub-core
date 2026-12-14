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

package it.smartcommunitylabdhub.artifacts.lifecycle;

import it.smartcommunitylabdhub.artifacts.Artifact;
import it.smartcommunitylabdhub.core.lifecycle.BaseEntityStateBuilder;
import it.smartcommunitylabdhub.core.lifecycle.BaseFsmFactory;
import it.smartcommunitylabdhub.core.lifecycle.BaseFsmFactoryBuilder;
import it.smartcommunitylabdhub.fsm.FsmState;
import it.smartcommunitylabdhub.fsm.Transition;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Component;

@Component
public class ArtifactFsmFactoryBuilder {

    //events offered to callers as actions: the client reports the outcome of its uploads
    private static final String[] ACTIONABLE = {
        ArtifactEvents.UPLOAD.name(),
        ArtifactEvents.READY.name(),
        ArtifactEvents.ERROR.name(),
    };

    private final BaseFsmFactoryBuilder<Artifact> builder;

    public ArtifactFsmFactoryBuilder() {
        builder = new BaseFsmFactoryBuilder<>();
        // Define the base FSM states and transitions
        builder.builders(
            new BaseEntityStateBuilder<Artifact>(
                ArtifactState.CREATED.name(),
                Set.of(
                    Pair.of(ArtifactEvents.UPLOAD.name(), ArtifactState.UPLOADING.name()),
                    Pair.of(ArtifactEvents.READY.name(), ArtifactState.READY.name()),
                    Pair.of(ArtifactEvents.ERROR.name(), ArtifactState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Artifact>(
                ArtifactState.UPLOADING.name(),
                Set.of(
                    Pair.of(ArtifactEvents.READY.name(), ArtifactState.READY.name()),
                    Pair.of(ArtifactEvents.ERROR.name(), ArtifactState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Artifact>(
                ArtifactState.READY.name(),
                //upload again: add or replace files of a READY object
                Set.of(
                    Pair.of(ArtifactEvents.UPLOAD.name(), ArtifactState.UPLOADING.name()),
                    Pair.of(ArtifactEvents.READY.name(), ArtifactState.READY.name()),
                    Pair.of(ArtifactEvents.ERROR.name(), ArtifactState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Artifact>(
                ArtifactState.ERROR.name(),
                Set.of(
                    Pair.of(ArtifactEvents.UPLOAD.name(), ArtifactState.UPLOADING.name()),
                    Pair.of(ArtifactEvents.READY.name(), ArtifactState.READY.name()),
                    Pair.of(ArtifactEvents.ERROR.name(), ArtifactState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            //cleanup (finalizers) runs as detached effects of DELETING, the caller concludes
            new BaseEntityStateBuilder<>(
                ArtifactState.DELETING.name(),
                List.of(toDeleting(), to(ArtifactState.DELETED.name()), to(ArtifactState.ERROR.name()))
            ),
            new BaseEntityStateBuilder<>(ArtifactState.DELETED.name(), Set.of())
        );
    }

    private static Transition<String, String, Artifact> toDeleting() {
        return new Transition.Builder<String, String, Artifact>()
            .event(ArtifactEvents.DELETE.name())
            .nextState(ArtifactState.DELETING.name())
            .detached()
            .build();
    }

    //no event: reachable only via handle
    private static Transition<String, String, Artifact> to(String state) {
        return new Transition.Builder<String, String, Artifact>().nextState(state).build();
    }

    @Autowired(required = false)
    public void setBuilders(List<FsmState.Builder<String, String, Artifact>> builders) {
        //append any additional builders to the existing ones, the factory builder will merge states with the same name
        builder.builders(builders);
    }

    public BaseFsmFactory<Artifact> build() {
        return builder.build();
    }
}
