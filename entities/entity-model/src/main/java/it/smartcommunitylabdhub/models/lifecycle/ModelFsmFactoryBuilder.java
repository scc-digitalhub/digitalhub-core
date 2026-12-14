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

package it.smartcommunitylabdhub.models.lifecycle;

import it.smartcommunitylabdhub.core.lifecycle.BaseEntityStateBuilder;
import it.smartcommunitylabdhub.core.lifecycle.BaseFsmFactory;
import it.smartcommunitylabdhub.core.lifecycle.BaseFsmFactoryBuilder;
import it.smartcommunitylabdhub.fsm.FsmState;
import it.smartcommunitylabdhub.fsm.Transition;
import it.smartcommunitylabdhub.models.Model;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Component;

@Component
public class ModelFsmFactoryBuilder {

    //events offered to callers as actions: the client reports the outcome of its uploads
    private static final String[] ACTIONABLE = {
        ModelEvents.UPLOAD.name(),
        ModelEvents.READY.name(),
        ModelEvents.ERROR.name(),
    };

    private final BaseFsmFactoryBuilder<Model> builder;

    public ModelFsmFactoryBuilder() {
        builder = new BaseFsmFactoryBuilder<>();
        // Define the base FSM states and transitions
        builder.builders(
            new BaseEntityStateBuilder<Model>(
                ModelState.CREATED.name(),
                Set.of(
                    Pair.of(ModelEvents.UPLOAD.name(), ModelState.UPLOADING.name()),
                    Pair.of(ModelEvents.READY.name(), ModelState.READY.name()),
                    Pair.of(ModelEvents.ERROR.name(), ModelState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Model>(
                ModelState.UPLOADING.name(),
                Set.of(
                    Pair.of(ModelEvents.READY.name(), ModelState.READY.name()),
                    Pair.of(ModelEvents.ERROR.name(), ModelState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Model>(
                ModelState.READY.name(),
                //upload again: add or replace files of a READY object
                Set.of(
                    Pair.of(ModelEvents.UPLOAD.name(), ModelState.UPLOADING.name()),
                    Pair.of(ModelEvents.READY.name(), ModelState.READY.name()),
                    Pair.of(ModelEvents.ERROR.name(), ModelState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            new BaseEntityStateBuilder<Model>(
                ModelState.ERROR.name(),
                Set.of(
                    Pair.of(ModelEvents.UPLOAD.name(), ModelState.UPLOADING.name()),
                    Pair.of(ModelEvents.READY.name(), ModelState.READY.name()),
                    Pair.of(ModelEvents.ERROR.name(), ModelState.ERROR.name())
                )
            ).actionable(ACTIONABLE).tx(toDeleting()),
            //cleanup (finalizers) runs as detached effects of DELETING, the caller concludes
            new BaseEntityStateBuilder<>(
                ModelState.DELETING.name(),
                List.of(toDeleting(), to(ModelState.DELETED.name()), to(ModelState.ERROR.name()))
            ),
            new BaseEntityStateBuilder<>(ModelState.DELETED.name(), Set.of())
        );
    }

    private static Transition<String, String, Model> toDeleting() {
        return new Transition.Builder<String, String, Model>()
            .event(ModelEvents.DELETE.name())
            .nextState(ModelState.DELETING.name())
            .detached()
            .build();
    }

    //no event: reachable only via handle
    private static Transition<String, String, Model> to(String state) {
        return new Transition.Builder<String, String, Model>().nextState(state).build();
    }

    @Autowired(required = false)
    public void setBuilders(List<FsmState.Builder<String, String, Model>> builders) {
        //append any additional builders to the existing ones, the factory builder will merge states with the same name
        builder.builders(builders);
    }

    public BaseFsmFactory<Model> build() {
        return builder.build();
    }
}
