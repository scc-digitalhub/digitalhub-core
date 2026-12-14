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

package it.smartcommunitylabdhub.runtime.flower.server;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.flower.server.specs.FlowerServerDeployRunSpec;
import it.smartcommunitylabdhub.runtime.flower.server.specs.FlowerServerRunSpec;
import it.smartcommunitylabdhub.runtime.flower.specs.FlowerRunStatus;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import org.springframework.stereotype.Component;

@Component
@LifecycleManagerType(type = Run.class, kinds = FlowerServerDeployRunSpec.KIND)
public class FlowerServerDeployLifecycleManager
    extends RunLifecycleManager<FlowerServerRunSpec, FlowerRunStatus, K8sRunnable>
{

    FlowerServerDeployLifecycleManager(FlowerServerRuntime runtime) {
        super(runtime);
    }
}
