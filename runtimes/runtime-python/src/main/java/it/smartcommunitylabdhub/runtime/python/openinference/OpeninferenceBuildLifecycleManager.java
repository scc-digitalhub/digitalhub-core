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

package it.smartcommunitylabdhub.runtime.python.openinference;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.python.openinference.specs.OpeninferenceBuildRunSpec;
import it.smartcommunitylabdhub.runtime.python.openinference.specs.OpeninferenceRunSpec;
import it.smartcommunitylabdhub.runtime.python.openinference.specs.OpeninferenceRunStatus;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import org.springframework.stereotype.Component;

@Component
@LifecycleManagerType(type = Run.class, kinds = OpeninferenceBuildRunSpec.KIND)
public class OpeninferenceBuildLifecycleManager
    extends RunLifecycleManager<OpeninferenceRunSpec, OpeninferenceRunStatus, K8sRunnable>
{

    OpeninferenceBuildLifecycleManager(OpeninferenceRuntime runtime) {
        super(runtime);
    }
}
