/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.annotations.common;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.stereotype.Indexed;

/**
 * Declare a LOGICAL action on an entity type: reached via perform(action) as any event, it does not
 * modify the object but produces something else (ex. RUN on a function produces a run).
 *
 * - actions: the action names (events) served
 * - type: the entity type the action applies to
 * - kinds: the entity kinds served, empty for any kind (a kind specific action wins over a generic one)
 * - states: the states of the object allowing the action, empty for any state
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Indexed
public @interface ActionType {
    String[] actions();

    Class<? extends BaseDTO> type();

    String[] kinds() default {};

    String[] states() default {};
}
