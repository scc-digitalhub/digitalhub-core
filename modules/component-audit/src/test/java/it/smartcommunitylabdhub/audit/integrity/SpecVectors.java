/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test vectors of the CloudEvents verifiability extension (test resource verifiability-vectors.txt)
 */
final class SpecVectors {

    static final ObjectMapper MAPPER = new ObjectMapper();

    //spec test key, ECDSA P-256
    static final BigInteger X = new BigInteger("46950820868899156662930047687818585632848591499744589407958293238635476079160");
    static final BigInteger Y = new BigInteger("5640078356564379163099075877009565129882514886557779369047442380624545832820");

    private SpecVectors() {}

    static Map<String, JsonNode> envelopes() throws IOException {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        try (InputStream in = SpecVectors.class.getResourceAsStream("/verifiability-vectors.txt")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split(" ");
                map.put(parts[0], MAPPER.readTree(Base64.getDecoder().decode(parts[1])));
            }
        }
        return map;
    }

    static JsonNode material(JsonNode envelope) throws IOException {
        return MAPPER.readTree(Base64.getDecoder().decode(envelope.get("payload").asText()));
    }

    static PublicKey publicKey() throws Exception {
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(X, Y), spec));
    }
}
