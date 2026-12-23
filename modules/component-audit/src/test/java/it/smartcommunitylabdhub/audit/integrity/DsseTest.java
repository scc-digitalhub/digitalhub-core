/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import it.smartcommunitylabdhub.audittests.Fixtures;
import org.junit.jupiter.api.Test;

class DsseTest {

    @Test
    void paeAsDsseDefines() {
        //DSSE protocol v1.0.2 example
        assertThat(new String(Dsse.pae("http://example.com/HelloWorld", "hello world".getBytes(StandardCharsets.UTF_8))))
            .isEqualTo("DSSEv1 29 http://example.com/HelloWorld 11 hello world");
    }

    @Test
    void specSignaturesVerifyWithTheSpecKey() throws Exception {
        PublicKey key = SpecVectors.publicKey();
        Map<String, JsonNode> vectors = SpecVectors.envelopes();
        assertThat(vectors).hasSize(8);
        for (Map.Entry<String, JsonNode> e : vectors.entrySet()) {
            JsonNode env = e.getValue();
            assertThat(env.get("payloadType").asText()).isEqualTo(Dsse.PAYLOAD_TYPE);
            byte[] body = Base64.getDecoder().decode(env.get("payload").asText());
            byte[] sig = Base64.getDecoder().decode(env.get("signatures").get(0).get("sig").asText());
            assertThat(CheckpointSigner.verify("SHA256withECDSAinP1363Format", key, Dsse.pae(Dsse.PAYLOAD_TYPE, body), sig))
                .as(e.getKey())
                .isTrue();
            //a changed body breaks it
            body[body.length - 2] ^= 1;
            assertThat(CheckpointSigner.verify("SHA256withECDSAinP1363Format", key, Dsse.pae(Dsse.PAYLOAD_TYPE, body), sig))
                .isFalse();
        }
    }

    @Test
    void materialAndEnvelopeLayout() throws Exception {
        byte[] core = new byte[32];
        byte[] ext = new byte[32];
        ext[0] = 1;
        String material = new String(Dsse.material(core, ext, List.of("chainid", "prevhash")), StandardCharsets.UTF_8);
        assertThat(material).isEqualTo(
            "{\"core\":\"" +
            Base64.getEncoder().encodeToString(core) +
            "\",\"ext\":\"" +
            Base64.getEncoder().encodeToString(ext) +
            "\",\"signedextattrs\":[\"chainid\",\"prevhash\"]}"
        );
        assertThat(new String(Dsse.material(core, null, null), StandardCharsets.UTF_8)).isEqualTo(
            "{\"core\":\"" + Base64.getEncoder().encodeToString(core) + "\"}"
        );

        JsonNode env = SpecVectors.MAPPER.readTree(Dsse.envelope(Dsse.PAYLOAD_TYPE, material.getBytes(), "k\"1", new byte[] { 1, 2 }));
        assertThat(env.get("payloadType").asText()).isEqualTo(Dsse.PAYLOAD_TYPE);
        assertThat(new String(Base64.getDecoder().decode(env.get("payload").asText()))).isEqualTo(material);
        assertThat(env.get("signatures").get(0).get("keyid").asText()).isEqualTo("k\"1");
        assertThat(env.get("signatures").get(0).get("sig").asText()).isEqualTo("AQI=");
    }

    @Test
    void signAndVerifyByKeyType() throws Exception {
        for (JWKSet set : List.of(Fixtures.ed25519("ed"), new JWKSet(new ECKeyGenerator(Curve.P_256).keyID("ec").keyUse(KeyUse.SIGNATURE).generate()), new JWKSet(new RSAKeyGenerator(2048).keyID("rsa").generate()))) {
            CheckpointSigner signer = CheckpointSigner.of(set, null);
            byte[] message = Dsse.pae(Dsse.PAYLOAD_TYPE, "{\"core\":\"x\"}".getBytes());
            byte[] sig = signer.sign(message);
            assertThat(signer.verify(message, sig)).as(signer.getAlgorithm()).isTrue();
            message[10] ^= 1;
            assertThat(signer.verify(message, sig)).isFalse();
        }
        assertThat(CheckpointSigner.of(Fixtures.ed25519("ed"), null).getAlgorithm()).isEqualTo("Ed25519");
    }

    @Test
    void keySelection() throws Exception {
        ECKey a = new ECKeyGenerator(Curve.P_256).keyID("a").generate();
        ECKey b = new ECKeyGenerator(Curve.P_256).keyID("b").generate();
        RSAKey enc = new RSAKeyGenerator(2048).keyID("enc").keyUse(KeyUse.ENCRYPTION).generate();
        JWKSet set = new JWKSet(List.of(enc.toPublicJWK(), enc, a, b));
        //first private signing key
        assertThat(CheckpointSigner.of(set, null).getKeyId()).isEqualTo("a");
        assertThat(CheckpointSigner.of(set, "b").getKeyId()).isEqualTo("b");
        assertThatThrownBy(() -> CheckpointSigner.of(set, "missing")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CheckpointSigner.of(set, "enc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CheckpointSigner.of(new JWKSet(a.toPublicJWK()), "a")).isInstanceOf(IllegalArgumentException.class);
    }
}
