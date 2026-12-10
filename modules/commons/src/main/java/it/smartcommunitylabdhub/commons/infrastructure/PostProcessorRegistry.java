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

package it.smartcommunitylabdhub.commons.infrastructure;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.specs.SpecDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import jakarta.annotation.Nullable;
import java.util.List;

public interface PostProcessorRegistry<D extends BaseDTO & SpecDTO & StatusDTO> {
    /**
     * Ordered post processors for the given stage, including the ones registered for all stages,
     * whatever kinds they serve
     */
    List<PostProcessor<D>> getPostProcessors(String stage);

    /**
     * Ordered post processors for the given stage serving the given kind (declared for it or for any kind)
     */
    default List<PostProcessor<D>> getPostProcessors(String stage, @Nullable String kind) {
        return getPostProcessors(stage);
    }
}
