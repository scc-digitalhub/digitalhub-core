/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm;

import it.smartcommunitylabdhub.commons.accessors.fields.KeyAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.models.Model;
import it.smartcommunitylabdhub.relationships.RelationshipName;
import it.smartcommunitylabdhub.relationships.RelationshipsMetadata;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileRunSpec;
import jakarta.annotation.Nullable;
import java.io.Serializable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@EffectType(stages = "onDeleting", type = Model.class, kinds = "tvm-so")
@RequiredArgsConstructor
class TvmCompiledModelFinalizer implements Effect<Model> {

    private final TvmModelReferences references;

    @Override
    public void process(String stage, Model model, @Nullable Serializable output) {
        var relationships = RelationshipsMetadata.from(model.getMetadata()).getRelationships();
        if (relationships == null) return;

        for (var relationship : relationships) {
            if (relationship == null || relationship.getType() != RelationshipName.PRODUCEDBY) continue;
            String key = relationship.getDest();
            if (key == null || !key.matches(KeyAccessor.KEY_PATTERN)) continue;
            var ref = KeyAccessor.with(key);
            if (!"run".equals(ref.getType()) || !TvmCompileRunSpec.KIND.equals(ref.getKind())
                    || !model.getProject().equals(ref.getProject())) continue;

            Run run = references.findProducer(model.getProject(), ref.getId(), model.getKey());
            if (run != null && key.equals(run.getKey())) {
                references.removeCompilation(run, model.getKey());
            }
        }
    }
}
