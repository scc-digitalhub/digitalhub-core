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

package it.smartcommunitylabdhub.functions.service;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.core.services.BaseEntityServiceImpl;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.functions.filters.FunctionEntityFilter;
import it.smartcommunitylabdhub.functions.persistence.FunctionEntity;
import jakarta.transaction.Transactional;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class FunctionEntityServiceImpl extends BaseEntityServiceImpl<Function, FunctionEntity> {

    //functions: no caller effect, the function lifecycle manager concludes the delete itself once no
    //run is left, for every caller of perform(DELETE)
    @Override
    protected Function doDelete(@NotNull String id, @NotNull Function e) throws StoreException {
        String state = StatusFieldAccessor.with(e.getStatus()).getState();
        if (getLifecycleManager() != null && !"DELETED".equals(state)) {
            return getLifecycleManager().perform(e, "DELETE");
        }

        return super.doDelete(id, e);
    }

    @Override
    public EntityFilter<Function> createFilter() {
        return new FunctionEntityFilter();
    }
}
