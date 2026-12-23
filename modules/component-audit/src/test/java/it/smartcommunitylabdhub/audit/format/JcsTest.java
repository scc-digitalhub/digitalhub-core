/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.format;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JcsTest {

    record Empty() implements Serializable {}

    record Nested(String name, List<Integer> values, Map<String, Object> extra) implements Serializable {}

    record Dated(Instant at) implements Serializable {}

    private static String jcs(Object value) {
        return new String(Jcs.canonicalize(value), StandardCharsets.UTF_8);
    }

    @Test
    void emptyPayloadIsAnEmptyObject() {
        assertThat(jcs(new Empty())).isEqualTo("{}");
    }

    @Test
    void keysSortedByUtf16CodeUnits() {
        Map<String, Object> m = new LinkedHashMap<>();
        //U+E000 (one unit, 0xE000) sorts after U+1F600 (surrogates 0xD83D 0xDE00), unlike code point order
        m.put("\uE000", 1);
        m.put("\uD83D\uDE00", 2);
        m.put("b", 3);
        m.put("a", 4);
        m.put("A", 5);
        m.put("aa", 6);
        assertThat(jcs(m)).isEqualTo("{\"A\":5,\"a\":4,\"aa\":6,\"b\":3,\"\uD83D\uDE00\":2,\"\uE000\":1}");
    }

    @Test
    void stringsEscapedAsTheRfcDefines() {
        Map<String, Object> m = Map.of("s", "q\" b\\ \b\f\n\r\t \u0001\u001f / é €");
        assertThat(jcs(m)).isEqualTo("{\"s\":\"q\\\" b\\\\ \\b\\f\\n\\r\\t \\u0001\\u001f / é €\"}");
        //non-ASCII as raw UTF-8
        assertThat(Jcs.canonicalize(Map.of("s", "é"))).isEqualTo(
            new byte[] { '{', '"', 's', '"', ':', '"', (byte) 0xC3, (byte) 0xA9, '"', '}' }
        );
    }

    @Test
    void loneSurrogatesEscaped() {
        assertThat(jcs(Map.of("s", "a\uD800b"))).isEqualTo("{\"s\":\"a\\ud800b\"}");
    }

    @Test
    void nestedValuesInOrder() {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("z", true);
        extra.put("y", null);
        extra.put("x", List.of("b", "a"));
        assertThat(jcs(new Nested("n", List.of(3, 1, 2), extra))).isEqualTo(
            "{\"extra\":{\"x\":[\"b\",\"a\"],\"y\":null,\"z\":true},\"name\":\"n\",\"values\":[3,1,2]}"
        );
    }

    @Test
    void integersUpToTheSafeRange() {
        assertThat(jcs(Map.of("n", 0))).isEqualTo("{\"n\":0}");
        assertThat(jcs(Map.of("n", -42L))).isEqualTo("{\"n\":-42}");
        assertThat(jcs(Map.of("n", Jcs.MAX_SAFE_INTEGER))).isEqualTo("{\"n\":9007199254740991}");
        assertThat(jcs(Map.of("n", -Jcs.MAX_SAFE_INTEGER))).isEqualTo("{\"n\":-9007199254740991}");
        assertThatThrownBy(() -> jcs(Map.of("n", Jcs.MAX_SAFE_INTEGER + 1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jcs(Map.of("n", Long.MAX_VALUE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jcs(Map.of("n", BigInteger.TEN.pow(30)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonIntegerNumbersRejected() {
        assertThatThrownBy(() -> jcs(Map.of("n", 1.5d))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jcs(Map.of("n", 2.0f))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jcs(Map.of("n", new BigDecimal("1.25")))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void datesAsIsoStrings() {
        assertThat(jcs(new Dated(Instant.parse("2026-12-23T10:00:00.123Z")))).isEqualTo(
            "{\"at\":\"2026-12-23T10:00:00.123Z\"}"
        );
    }

    @Test
    void rfc8785IntegerOnlyExample() {
        //RFC 8785 section 3.2.3 sample, restricted to the values we support (no fractions)
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("literals", java.util.Arrays.asList(null, true, false));
        m.put("numbers", List.of(333333333, 4, 2, 1000000000000L, 0));
        m.put("string", "\u20ac$\u000F\nA'B\"\\\\\"/");
        assertThat(jcs(m)).isEqualTo(
            "{\"literals\":[null,true,false],\"numbers\":[333333333,4,2,1000000000000,0],\"string\":\"€$\\u000f\\nA'B\\\"\\\\\\\\\\\"/\"}"
        );
    }
}
