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

package it.smartcommunitylabdhub.models.services;

import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.core.services.BaseEntityServiceImpl;
import it.smartcommunitylabdhub.models.Model;
import it.smartcommunitylabdhub.models.filters.ModelEntityFilter;
import it.smartcommunitylabdhub.models.persistence.ModelEntity;
import org.springframework.stereotype.Service;

@Service
public class ModelEntityService extends BaseEntityServiceImpl<Model, ModelEntity> {

    @Override
    public EntityFilter<Model> createFilter() {
        return new ModelEntityFilter();
    }
}
