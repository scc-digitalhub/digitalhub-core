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

package it.smartcommunitylabdhub.containerimage.services;

import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.containerimage.ContainerImage;
import it.smartcommunitylabdhub.containerimage.filter.ContainerImageEntityFilter;
import it.smartcommunitylabdhub.containerimage.persistence.ContainerImageEntity;
import it.smartcommunitylabdhub.core.services.BaseEntityServiceImpl;
import org.springframework.stereotype.Service;

@Service
public class ContainerImageEntityService extends BaseEntityServiceImpl<ContainerImage, ContainerImageEntity> {

    @Override
    public EntityFilter<ContainerImage> createFilter() {
        return new ContainerImageEntityFilter();
    }
}
