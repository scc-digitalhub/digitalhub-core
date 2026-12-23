/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import lombok.Getter;
import lombok.Setter;

/**
 * An entity of the tests
 */
@Getter
@Setter
public class Widget implements BaseDTO {

    private String id;
    private String name;
    private String kind;
    private String project;
    private String user;

    public Widget() {}

    public Widget(String id, String kind, String project) {
        this.id = id;
        this.name = id;
        this.kind = kind;
        this.project = project;
    }

    @Override
    public String getKey() {
        return null;
    }
}
