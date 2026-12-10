/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.models.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NumberOrNumberArrayTest {

    private final ObjectMapper mapper = JacksonMapper.OBJECT_MAPPER;

    private NumberOrNumberArray read(String json) throws Exception {
        return mapper.readValue(json, NumberOrNumberArray.class);
    }

    private String write(NumberOrNumberArray n) throws Exception {
        return mapper.writeValueAsString(n);
    }

    /*
     * Jackson
     */

    @Test
    void numberRoundTrip() throws Exception {
        NumberOrNumberArray n = read("1.5");
        assertEquals(1.5, n.getValue());
        assertTrue(n.isBare());
        assertEquals("1.5", write(n));
    }

    @Test
    void numberArrayRoundTrip() throws Exception {
        NumberOrNumberArray n = read("[1,2.5,3]");
        assertEquals(List.of(1.0, 2.5, 3.0), n.getValues());
        assertTrue(n.isBare());
        assertEquals("[1.0,2.5,3.0]", write(n));
    }

    @Test
    void emptyArrayRoundTrip() throws Exception {
        NumberOrNumberArray n = read("[]");
        assertEquals(List.of(), n.getValues());
        assertEquals("[]", write(n));
    }

    @Test
    void pointRoundTrip() throws Exception {
        NumberOrNumberArray n = read("{\"_time\":123,\"step\":100,\"value\":0.5}");
        assertEquals(new MetricPoint(123L, 100L, 0.5), n.getPoint());
        assertEquals("{\"_time\":123,\"step\":100,\"value\":0.5}", write(n));
    }

    @Test
    void pointOptionalFields() throws Exception {
        NumberOrNumberArray n = read("{\"value\":2}");
        assertEquals(new MetricPoint(null, null, 2.0), n.getPoint());
        assertEquals("{\"value\":2.0}", write(n));
    }

    @Test
    void pointArrayRoundTrip() throws Exception {
        String json = "[{\"_time\":1,\"step\":0,\"value\":1.0},{\"_time\":2,\"value\":2.0}]";
        NumberOrNumberArray n = read(json);
        assertEquals(List.of(new MetricPoint(1L, 0L, 1.0), new MetricPoint(2L, null, 2.0)), n.getPoints());
        assertEquals(json, write(n));
    }

    @Test
    void mapRoundTrip() throws Exception {
        String json = "{\"a\":1.0,\"b\":[1.0,2.0],\"c\":{\"_time\":1,\"value\":3.0},\"d\":[{\"_time\":1,\"value\":4.0}]}";
        Map<String, NumberOrNumberArray> map = mapper.readValue(json, new TypeReference<>() {});
        assertEquals(1.0, map.get("a").getValue());
        assertEquals(List.of(1.0, 2.0), map.get("b").getValues());
        assertEquals(3.0, map.get("c").getPoint().getValue());
        assertEquals(4.0, map.get("d").getPoints().get(0).getValue());
        assertEquals(json, mapper.writeValueAsString(new java.util.TreeMap<>(map)));
    }

    @Test
    void statusConversion() {
        //status metrics are converted from plain maps
        Map<String, Object> raw = new HashMap<>();
        raw.put("_time", 5);
        raw.put("value", 1.5);
        NumberOrNumberArray n = mapper.convertValue(List.of(raw), NumberOrNumberArray.class);
        assertEquals(List.of(new MetricPoint(5L, null, 1.5)), n.getPoints());
    }

    @Test
    void rejectMixedArray() {
        assertThrows(MismatchedInputException.class, () -> read("[1,{\"value\":2}]"));
        assertThrows(MismatchedInputException.class, () -> read("[{\"value\":2},1]"));
    }

    @Test
    void rejectInvalidPoint() {
        assertThrows(MismatchedInputException.class, () -> read("{\"step\":1}"));
        assertThrows(MismatchedInputException.class, () -> read("{\"value\":1,\"timestamp\":1}"));
        assertThrows(MismatchedInputException.class, () -> read("{\"value\":\"1\"}"));
    }

    @Test
    void rejectInvalidValue() {
        assertThrows(MismatchedInputException.class, () -> read("\"1\""));
        assertThrows(MismatchedInputException.class, () -> read("true"));
        assertThrows(MismatchedInputException.class, () -> read("[1,\"2\"]"));
    }

    /*
     * Expand
     */

    @Test
    void expandNumber() {
        assertEquals(List.of(new MetricPoint(10L, 3L, 1.0)), new NumberOrNumberArray(1.0).toPoints(10L, 3L));
    }

    @Test
    void expandNumberArray() {
        assertEquals(
            List.of(new MetricPoint(10L, 2L, 1.0), new MetricPoint(10L, 3L, 2.0)),
            new NumberOrNumberArray(List.of(1.0, 2.0)).toPoints(10L, 2L)
        );
    }

    @Test
    void expandPointsKeepFields() {
        NumberOrNumberArray n = NumberOrNumberArray.ofPoints(
            List.of(new MetricPoint(1L, 100L, 1.0), new MetricPoint(null, null, 2.0))
        );
        assertEquals(List.of(new MetricPoint(1L, 100L, 1.0), new MetricPoint(10L, null, 2.0)), n.toPoints(10L, 5L));
    }

    @Test
    void expandRejectsMissingValue() {
        NumberOrNumberArray n = new NumberOrNumberArray(new MetricPoint(1L, 1L, null));
        assertThrows(IllegalArgumentException.class, () -> n.toPoints(10L, 0L));
    }

    /*
     * Compact
     */

    @Test
    void compactBareValues() {
        NumberOrNumberArray n = NumberOrNumberArray.fromPoints(
            List.of(new MetricPoint(10L, 0L, 1.0), new MetricPoint(10L, 1L, 2.0))
        );
        assertEquals(List.of(1.0, 2.0), n.getValues());
    }

    @Test
    void compactBareValue() {
        NumberOrNumberArray n = NumberOrNumberArray.fromPoints(List.of(new MetricPoint(10L, 0L, 1.0)));
        assertEquals(1.0, n.getValue());
        assertNull(n.getValues());
    }

    @Test
    void compactEmpty() {
        assertEquals(List.of(), NumberOrNumberArray.fromPoints(List.of()).getValues());
    }

    @Test
    void keepPointsWithSteps() {
        //steps logged every 100 batches are not bare
        List<MetricPoint> points = List.of(new MetricPoint(10L, 0L, 1.0), new MetricPoint(10L, 100L, 2.0));
        assertEquals(points, NumberOrNumberArray.fromPoints(points).getPoints());
    }

    @Test
    void keepPointsWithTimes() {
        List<MetricPoint> points = List.of(new MetricPoint(10L, 0L, 1.0), new MetricPoint(11L, 1L, 2.0));
        assertEquals(points, NumberOrNumberArray.fromPoints(points).getPoints());
    }

    @Test
    void keepPointsOutOfOrder() {
        List<MetricPoint> points = List.of(new MetricPoint(10L, 1L, 1.0), new MetricPoint(10L, 0L, 2.0));
        assertEquals(points, NumberOrNumberArray.fromPoints(points).getPoints());
    }

    @Test
    void keepSinglePoint() {
        MetricPoint p = new MetricPoint(10L, null, 1.0);
        assertEquals(p, NumberOrNumberArray.fromPoints(List.of(p)).getPoint());

        MetricPoint q = new MetricPoint(10L, 5L, 1.0);
        assertEquals(q, NumberOrNumberArray.fromPoints(List.of(q)).getPoint());
    }

    @Test
    void bareRoundTrip() {
        NumberOrNumberArray n = new NumberOrNumberArray(List.of(1.0, 2.0, 3.0));
        assertEquals(n.getValues(), NumberOrNumberArray.fromPoints(n.toPoints(10L, 0L)).getValues());

        NumberOrNumberArray v = new NumberOrNumberArray(4.0);
        assertEquals(4.0, NumberOrNumberArray.fromPoints(v.toPoints(10L, 0L)).getValue());
    }
}
