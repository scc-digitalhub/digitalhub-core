/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.lang.Nullable;

/**
 * Digests of the CloudEvents verifiability extension (dsse/v0.1), and the link of the audit chain.
 *
 * <pre>
 * CORE_DIGEST = SHA256( SHA256(id) + SHA256(source) + SHA256(specversion) + SHA256(type) + SHA256(datacontenttype)
 *                     + SHA256(dataschema) + SHA256(subject) + SHA256(time to the second, UTC) + SHA256(data) )
 * EXT_DIGEST  = SHA256( SHA256(value_1) + ... + SHA256(value_n) )
 * link        = SHA256( prevhash + CORE_DIGEST + EXT_DIGEST )
 * </pre>
 *
 * An absent value hashes the empty byte sequence.
 */
public final class Digests {

    public static final int LENGTH = 32;

    private Digests() {}

    public static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] part : parts) {
                if (part != null) {
                    md.update(part);
                }
            }
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            //required by every java platform
            throw new IllegalStateException(e);
        }
    }

    /**
     * Canonical value of a timestamp: RFC 3339, UTC, truncated to the second
     */
    public static String time(Instant time) {
        return DateTimeFormatter.ISO_INSTANT.format(time.truncatedTo(ChronoUnit.SECONDS));
    }

    public static byte[] core(
        String id,
        String source,
        String specversion,
        String type,
        @Nullable String datacontenttype,
        @Nullable String dataschema,
        @Nullable String subject,
        @Nullable Instant time,
        @Nullable byte[] data
    ) {
        return sha256(
            sha256(utf8(id)),
            sha256(utf8(source)),
            sha256(utf8(specversion)),
            sha256(utf8(type)),
            sha256(utf8(datacontenttype)),
            sha256(utf8(dataschema)),
            sha256(utf8(subject)),
            sha256(time != null ? utf8(time(time)) : null),
            sha256(data)
        );
    }

    /**
     * Digest of string extension values, in the given order: null for an absent one
     */
    public static byte[] ext(List<String> values) {
        byte[][] digests = values.stream().map(v -> sha256(utf8(v))).toArray(byte[][]::new);
        return sha256(digests);
    }

    public static byte[] link(byte[] prevhash, byte[] core, byte[] ext) {
        if (prevhash == null || prevhash.length != LENGTH) {
            throw new IllegalArgumentException("invalid previous hash");
        }
        return sha256(prevhash, core, ext);
    }

    private static byte[] utf8(@Nullable String value) {
        return value != null ? value.getBytes(StandardCharsets.UTF_8) : null;
    }
}
