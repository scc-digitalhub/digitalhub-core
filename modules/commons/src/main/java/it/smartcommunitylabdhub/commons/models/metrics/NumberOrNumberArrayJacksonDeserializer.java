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

package it.smartcommunitylabdhub.commons.models.metrics;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Accepts a number, an object (point), an array of numbers or an array of objects (points). Arrays mixing numbers
 * and objects, points with unknown fields or without a value are rejected.
 */
public class NumberOrNumberArrayJacksonDeserializer extends StdDeserializer<NumberOrNumberArray> {

    private static final Set<String> POINT_FIELDS = Set.of(MetricPoint.TIME, MetricPoint.STEP, MetricPoint.VALUE);

    public NumberOrNumberArrayJacksonDeserializer() {
        super(NumberOrNumberArray.class);
    }

    @Override
    public NumberOrNumberArray deserialize(JsonParser jp, DeserializationContext ctxt)
        throws IOException, JacksonException {
        JsonNode node = jp.getCodec().readTree(jp);
        if (node.isNumber()) {
            return new NumberOrNumberArray(node.doubleValue());
        }
        if (node.isObject()) {
            return new NumberOrNumberArray(point(node, ctxt));
        }
        if (node.isArray()) {
            if (node.isEmpty()) {
                return new NumberOrNumberArray(new ArrayList<Double>());
            }

            if (node.get(0).isObject()) {
                List<MetricPoint> points = new ArrayList<>();
                for (JsonNode n : node) {
                    if (!n.isObject()) {
                        return ctxt.reportInputMismatch(this, "invalid metric: mixed numbers and points");
                    }
                    points.add(point(n, ctxt));
                }
                return NumberOrNumberArray.ofPoints(points);
            }

            List<Double> values = new ArrayList<>();
            for (JsonNode n : node) {
                if (!n.isNumber()) {
                    return ctxt.reportInputMismatch(this, "invalid metric: mixed numbers and points");
                }
                values.add(n.doubleValue());
            }
            return new NumberOrNumberArray(values);
        }

        return ctxt.reportInputMismatch(this, "invalid metric: expected number, point or array");
    }

    private MetricPoint point(JsonNode node, DeserializationContext ctxt) throws IOException {
        MetricPoint p = new MetricPoint();
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> f = fields.next();
            if (!POINT_FIELDS.contains(f.getKey())) {
                return ctxt.reportInputMismatch(this, "invalid metric point: unknown field %s", f.getKey());
            }
            JsonNode v = f.getValue();
            if (v.isNull()) {
                continue;
            }
            if (!v.isNumber()) {
                return ctxt.reportInputMismatch(this, "invalid metric point: %s must be a number", f.getKey());
            }
            switch (f.getKey()) {
                case MetricPoint.TIME -> p.setTime(v.longValue());
                case MetricPoint.STEP -> p.setStep(v.longValue());
                default -> p.setValue(v.doubleValue());
            }
        }

        if (p.getValue() == null) {
            return ctxt.reportInputMismatch(this, "invalid metric point: missing value");
        }

        return p;
    }
}
