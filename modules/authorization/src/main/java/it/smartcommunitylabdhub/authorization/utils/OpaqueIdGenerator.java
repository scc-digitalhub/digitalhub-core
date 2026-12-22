/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.authorization.utils;

import java.security.SecureRandom;
import org.springframework.security.crypto.keygen.StringKeyGenerator;

/**
 * Opaque identifiers: 128 random bits from a CSPRNG, as Crockford base32 lowercase (26 chars, the first one from the
 * top 3 bits, then 5 bits each).
 *
 * Random, never derived from other data (an id computed from a name can be computed again, erasing its mapping would
 * anonymize nothing), not time ordered (a creation time leaks), with no prefix (the kind of an id travels next to it,
 * never inside it). The SQL migrations backfilling ids produce the same format.
 */
public class OpaqueIdGenerator implements StringKeyGenerator {

    public static final int LENGTH = 26;

    private static final char[] ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();

    private final SecureRandom random;

    public OpaqueIdGenerator() {
        this(new SecureRandom());
    }

    public OpaqueIdGenerator(SecureRandom random) {
        this.random = random;
    }

    @Override
    public String generateKey() {
        long hi = random.nextLong();
        long lo = random.nextLong();

        //130 bits of output for 128 of input: the value is right aligned, the top 2 bits are zero
        char[] chars = new char[LENGTH];
        for (int i = LENGTH - 1; i >= 0; i--) {
            chars[i] = ALPHABET[(int) (lo & 31)];
            //shift the 128 bit value right by 5
            lo = (lo >>> 5) | (hi << 59);
            hi = hi >>> 5;
        }

        return new String(chars);
    }

    /**
     * Whether the value has the format of an opaque id
     */
    public static boolean isValid(String value) {
        if (value == null || value.length() != LENGTH || value.charAt(0) > '7') {
            return false;
        }
        for (int i = 0; i < LENGTH; i++) {
            if (indexOf(value.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(char c) {
        for (int i = 0; i < ALPHABET.length; i++) {
            if (ALPHABET[i] == c) {
                return i;
            }
        }
        return -1;
    }
}
