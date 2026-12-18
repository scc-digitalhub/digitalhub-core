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

package it.smartcommunitylabdhub.triggers.lifecycle;

import it.smartcommunitylabdhub.commons.Fields;
import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.exceptions.DuplicatedEntityException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.models.schemas.Schema;
import it.smartcommunitylabdhub.commons.services.SchemaService;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.core.lifecycle.BaseLifecycleManager;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import it.smartcommunitylabdhub.relationships.RelationshipDetail;
import it.smartcommunitylabdhub.relationships.RelationshipName;
import it.smartcommunitylabdhub.relationships.RelationshipsMetadata;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.RunManager;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.tasks.Task;
import it.smartcommunitylabdhub.tasks.TaskService;
import it.smartcommunitylabdhub.templates.TemplateProcessor;
import it.smartcommunitylabdhub.triggers.Trigger;
import it.smartcommunitylabdhub.triggers.infrastructure.Actuator;
import it.smartcommunitylabdhub.triggers.infrastructure.TriggerRun;
import it.smartcommunitylabdhub.triggers.models.TriggerRunBaseStatus;
import it.smartcommunitylabdhub.triggers.specs.TriggerBaseSpec;
import it.smartcommunitylabdhub.triggers.specs.TriggerBaseStatus;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindException;

@Slf4j
public class TriggerLifecycleManager<
    S extends TriggerBaseSpec,
    Z extends TriggerBaseStatus,
    R extends TriggerRunBaseStatus
> extends BaseLifecycleManager<Trigger> {

    private TaskService taskService;
    private RunManager runService;
    private LifecycleManager<Run> runManager;
    private TemplateProcessor templateProcessor;
    private SchemaService<Run> runSchemaService;

    //explicit entity type: subclasses (one per actuator) bind the spec, not the entity, as first type argument
    public TriggerLifecycleManager(TriggerFsmFactory<S, Z, R> fsmFactory) {
        super(Trigger.class);
        this.setFsmFactory(fsmFactory);
    }

    public TriggerLifecycleManager(Actuator<S, Z, R> actuator) {
        super(Trigger.class);
        this.setFsmFactory(new TriggerFsmFactory<>(actuator));
    }

    @Autowired
    public void setTaskService(TaskService taskService) {
        this.taskService = taskService;
    }

    @Autowired
    public void setRunService(RunManager runService) {
        this.runService = runService;
    }

    @Autowired
    public void setRunManager(LifecycleManager<Run> runManager) {
        this.runManager = runManager;
    }

    @Autowired
    public void setRunSchemaService(SchemaService<Run> runSchemaService) {
        this.runSchemaService = runSchemaService;
    }

    @Autowired(required = false)
    public void setTemplateProcessor(TemplateProcessor templateProcessor) {
        this.templateProcessor = templateProcessor;
    }

    @Override
    public <I extends Serializable, RT extends Serializable> Trigger perform(
        @NotNull Trigger tr,
        @NotNull String event,
        I input,
        BiConsumer<Trigger, RT> effect
    ) {
        if (effect == null && TriggerEvent.FIRE.name().equals(event) && input instanceof TriggerRun<?>) {
            // on fire, we will produce a new run
            effect = (trigger, ret) -> {
                TriggerRun<?> run = (TriggerRun<?>) input;

                //by default we expect a partial status for the new run
                Optional<TriggerRunBaseStatus> status = Optional.ofNullable(
                    ret instanceof TriggerRunBaseStatus ? (TriggerRunBaseStatus) ret : null
                );

                TriggerRunBaseStatus trRunStatus = TriggerRunBaseStatus.builder().trigger(run).build();

                Map<String, Serializable> actuatorRunStatus = status.isPresent() ? status.get().toMap() : null;
                Map<String, Serializable> triggerRunStatus = MapUtils.mergeMultipleMaps(
                    actuatorRunStatus,
                    trRunStatus.toMap()
                );

                log.debug("build run from template for trigger {}", tr.getId());

                //access task details from ref, same as run
                RunSpecAccessor specAccessor = RunSpecAccessor.with(tr.getSpec());
                if (!StringUtils.hasText(specAccessor.getTask())) {
                    throw new IllegalArgumentException("spec: invalid task");
                }

                //fetch for build
                TriggerBaseSpec baseSpec = TriggerBaseSpec.from(tr.getSpec());

                //build meta
                List<RelationshipDetail> rels = new ArrayList<>();
                rels.add(new RelationshipDetail(RelationshipName.PRODUCEDBY, null, tr.getKey()));
                if (run.getJob().getRelationships() != null) {
                    rels.addAll(run.getJob().getRelationships());
                }

                RelationshipsMetadata relMetadata = RelationshipsMetadata.builder().relationships(rels).build();

                //status
                //create as BUILT: the service walks the run lifecycle CREATED -> BUILT
                RunBaseStatus baseStatus = RunBaseStatus.baseBuilder().state(RunState.BUILT.name()).build();
                Map<String, Serializable> runStatus = MapUtils.mergeMultipleMaps(triggerRunStatus, baseStatus.toMap());

                //build either function or workflow run
                if (baseSpec.getFunction() == null && baseSpec.getWorkflow() == null) {
                    throw new IllegalArgumentException("spec: missing function or workflow");
                }

                Map<String, Serializable> addSpec = StringUtils.hasText(baseSpec.getFunction())
                    ? Map.of(Fields.FUNCTION, baseSpec.getFunction(), Fields.TASK, baseSpec.getTask())
                    : Map.of(Fields.WORKFLOW, baseSpec.getWorkflow(), Fields.TASK, baseSpec.getTask());

                //TODO validate spec against task spec

                //build template
                Map<String, Serializable> template = baseSpec.getTemplate();

                if (templateProcessor != null) {
                    try {
                        //process template with details
                        template = templateProcessor.process(baseSpec.getTemplate(), run.getDetails());
                    } catch (IOException e) {
                        log.error(null, e);
                        throw new RuntimeException("error processing template", e);
                    }
                }

                //build run from trigger template
                //the run kind is the one declared as child of the task kind: exactly one
                Schema.Of taskOf = new Schema.Of(EntityUtils.getEntityName(Task.class), specAccessor.getTask());
                List<String> runKinds = runSchemaService.listSchemas(taskOf).stream().map(Schema::kind).toList();
                if (runKinds.size() != 1) {
                    throw new IllegalArgumentException(
                        "spec: expected exactly one run kind for task " + taskOf.kind() + ", found " + runKinds
                    );
                }
                String runKind = runKinds.get(0);
                Run taskRun = Run.builder()
                    .kind(runKind)
                    .project(tr.getProject())
                    .user(run.getUser())
                    .spec(MapUtils.mergeMultipleMaps(template, addSpec))
                    .metadata(relMetadata.toMap())
                    .status(runStatus)
                    .build();

                if (log.isTraceEnabled()) {
                    log.trace("built run: {}", taskRun);
                }

                try {
                    //create run via service, built via lifecycle
                    taskRun = runService.create(taskRun);

                    //dispatch for run
                    taskRun = runManager.perform(taskRun, RunEvent.RUN.name());
                } catch (
                    NoSuchEntityException
                    | SystemException
                    | DuplicatedEntityException
                    | BindException
                    | InvalidTransitionException
                    | IllegalArgumentException
                    | StoreException e
                ) {
                    log.error("Error creating run for trigger {} FIRE: {} ", tr.getId(), e.getMessage());
                }
            };
        }

        return super.perform(tr, event, input, effect);
    }
}
