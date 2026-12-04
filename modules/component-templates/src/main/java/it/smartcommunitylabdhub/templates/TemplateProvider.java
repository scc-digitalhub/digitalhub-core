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

package it.smartcommunitylabdhub.templates;

import it.smartcommunitylabdhub.commons.models.template.Template;
import java.util.List;

/**
 * Contributes templates for the type D to the {@link TemplateService} of the same type.
 *
 * <p>Templates are static and global: providers are read ONCE at startup and must expose
 * "effectively final" templates. Later changes are never picked up, and templates can not
 * depend on a project or a user.
 *
 * <p>The service works on copies and applies the same rules as for templates read from files:
 * the type is forced, a missing id is generated, the content is sanitized and validated.
 * Invalid templates, duplicated ids and failing providers are logged and skipped.
 *
 * <p>Implementations must declare the type D explicitly (it selects the receiving service)
 * and must not depend on the {@link TemplateService} of the same type.
 */
public interface TemplateProvider<D> {
    List<Template> getTemplates();
}
