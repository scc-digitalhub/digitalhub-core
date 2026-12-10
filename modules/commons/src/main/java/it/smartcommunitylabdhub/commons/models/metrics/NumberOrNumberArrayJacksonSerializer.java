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

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;

public class NumberOrNumberArrayJacksonSerializer extends StdSerializer<NumberOrNumberArray> {

    public NumberOrNumberArrayJacksonSerializer() {
        super(NumberOrNumberArray.class);
    }

    @Override
    public void serialize(NumberOrNumberArray obj, JsonGenerator gen, SerializerProvider provider) throws IOException {
        if (obj.getValue() != null) {
            gen.writeNumber(obj.getValue().doubleValue());
        } else if (obj.getValues() != null) {
            gen.writeStartArray();
            for (Double v : obj.getValues()) {
                gen.writeNumber(v.doubleValue());
            }
            gen.writeEndArray();
        } else if (obj.getPoint() != null) {
            writePoint(obj.getPoint(), gen);
        } else if (obj.getPoints() != null) {
            gen.writeStartArray();
            for (MetricPoint p : obj.getPoints()) {
                writePoint(p, gen);
            }
            gen.writeEndArray();
        } else {
            gen.writeNull();
        }
    }

    private void writePoint(MetricPoint p, JsonGenerator gen) throws IOException {
        gen.writeStartObject();
        if (p.getTime() != null) {
            gen.writeNumberField(MetricPoint.TIME, p.getTime().longValue());
        }
        if (p.getStep() != null) {
            gen.writeNumberField(MetricPoint.STEP, p.getStep().longValue());
        }
        if (p.getValue() != null) {
            gen.writeNumberField(MetricPoint.VALUE, p.getValue().doubleValue());
        }
        gen.writeEndObject();
    }
}
