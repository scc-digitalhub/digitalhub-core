/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DigestsTest {

    private static byte[] sha(byte[] b) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void extDigestMatchesTheSpecVectors() throws Exception {
        Map<String, JsonNode> vectors = SpecVectors.envelopes();
        //case 6a: exta=value1; case 7: exta=value1, extb=value2
        JsonNode m6a = SpecVectors.material(vectors.get("case6a"));
        assertThat(m6a.get("signedextattrs").get(0).asText()).isEqualTo("exta");
        assertThat(Base64.getEncoder().encodeToString(Digests.ext(List.of("value1")))).isEqualTo(m6a.get("ext").asText());

        JsonNode m7 = SpecVectors.material(vectors.get("case7"));
        assertThat(m7.get("signedextattrs").toString()).isEqualTo("[\"exta\",\"extb\"]");
        assertThat(Base64.getEncoder().encodeToString(Digests.ext(List.of("value1", "value2")))).isEqualTo(
            m7.get("ext").asText()
        );
    }

    @Test
    void extDigestHashesAbsentValuesAsEmpty() throws Exception {
        byte[] expected = sha(concat(sha(utf8("a")), sha(new byte[0]), sha(utf8("c"))));
        assertThat(Digests.ext(Arrays.asList("a", null, "c"))).isEqualTo(expected);
        //order matters
        assertThat(Digests.ext(Arrays.asList("c", null, "a"))).isNotEqualTo(expected);
    }

    @Test
    void coreDigestAsTheAlgorithmIsWritten() throws Exception {
        byte[] data = utf8("{\"hello\":\"world\"}");
        Instant time = Instant.parse("2020-06-18T17:24:53.987Z");
        byte[] expected = sha(
            concat(
                sha(utf8("1")),
                sha(utf8("example/uri")),
                sha(utf8("1.0")),
                sha(utf8("example.type")),
                sha(utf8("application/json")),
                sha(new byte[0]),
                sha(utf8("RUN/abc")),
                sha(utf8("2020-06-18T17:24:53Z")),
                sha(data)
            )
        );
        assertThat(
            Digests.core("1", "example/uri", "1.0", "example.type", "application/json", null, "RUN/abc", time, data)
        ).isEqualTo(expected);
    }

    @Test
    void timeNormalizedToUtcSeconds() {
        //spec cases 3 and 4: the same instant in different zones gives the same digest
        Instant zulu = Instant.parse("2020-06-18T17:24:53Z");
        Instant zoned = OffsetDateTime.parse("2020-06-18T19:24:53+02:00").toInstant();
        assertThat(Digests.time(zoned)).isEqualTo("2020-06-18T17:24:53Z");
        assertThat(Digests.time(Instant.parse("2026-05-13T09:49:12.999Z"))).isEqualTo("2026-05-13T09:49:12Z");
        byte[] data = utf8("{}");
        assertThat(Digests.core("1", "s", "1.0", "t", null, null, null, zulu, data)).isEqualTo(
            Digests.core("1", "s", "1.0", "t", null, null, null, zoned.plusMillis(999), data)
        );
    }

    @Test
    void linkChainsThePreviousHash() throws Exception {
        byte[] prev = new byte[32];
        byte[] core = sha(utf8("core"));
        byte[] ext = sha(utf8("ext"));
        assertThat(Digests.link(prev, core, ext)).isEqualTo(sha(concat(prev, core, ext)));
        assertThatThrownBy(() -> Digests.link(new byte[31], core, ext)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
