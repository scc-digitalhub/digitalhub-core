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
package it.smartcommunitylabdhub.trigger.scheduler;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.trigger.scheduler.models.SchedulerTriggerSpec;
import it.smartcommunitylabdhub.triggers.Trigger;
import it.smartcommunitylabdhub.triggers.lifecycle.TriggerLifecycleManager;
import it.smartcommunitylabdhub.triggers.models.TriggerRunBaseStatus;
import it.smartcommunitylabdhub.triggers.specs.TriggerBaseStatus;
import org.springframework.stereotype.Component;

@Component
@LifecycleManagerType(type = Trigger.class, kinds = SchedulerActuator.ACTUATOR)
public class SchedulerTriggerLifecycleManager
    extends TriggerLifecycleManager<SchedulerTriggerSpec, TriggerBaseStatus, TriggerRunBaseStatus> {

    SchedulerTriggerLifecycleManager(SchedulerActuator actuator) {
        super(actuator);
    }
}
