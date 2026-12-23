/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audittests.Fixtures;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class AuditChainTest {

    private final AuditRecordSerializer serializer = new AuditRecordSerializer();

    private AuditRecord checkpoint(AuditChain chain, boolean closing) {
        return Fixtures.record(
            new AuditEvent<>(
                AuditChain.CHECKPOINT,
                new AuditTarget<>(AuditRecord.class, chain.getChainId()),
                "ok",
                new CheckpointPayload(chain.getRecords(), chain.getSince(), closing)
            ),
            null
        );
    }

    private byte[] link(byte[] prev, AuditEntry e) {
        return Digests.link(
            prev,
            serializer.core(e.record(), e.attributes(), e.data()),
            serializer.ext(e.attributes(), AuditRecordSerializer.CHAIN_EXTENSIONS)
        );
    }

    @Test
    void recordsChainedInOrder() {
        AuditChain chain = new AuditChain("c1", serializer, null);
        AuditEntry first = chain.append(Fixtures.record("a"));
        AuditEntry second = chain.append(Fixtures.record("b"));

        assertThat(first.attributes().get("prevhash")).isEqualTo(Base64.getEncoder().encodeToString(new byte[32]));
        byte[] l1 = link(new byte[32], first);
        assertThat(second.attributes().get("prevhash")).isEqualTo(Base64.getEncoder().encodeToString(l1));
        assertThat(chain.getHead()).isEqualTo(link(l1, second));
        assertThat(first.attributes()).containsEntry("chainid", "c1");
        assertThat(chain.getRecords()).isEqualTo(2);
        assertThat(chain.getSince()).isEqualTo(2);
    }

    @Test
    void rejectedRecordLeavesTheChainUnchanged() {
        AuditChain chain = new AuditChain("c1", serializer, null);
        chain.append(Fixtures.record("a"));
        byte[] head = chain.getHead();
        assertThatThrownBy(() -> chain.append(Fixtures.record(Fixtures.invalid(), null))).isInstanceOf(
            IllegalArgumentException.class
        );
        assertThat(chain.getHead()).isEqualTo(head);
        assertThat(chain.getRecords()).isEqualTo(1);
    }

    @Test
    void checkpointsCountAndReset() {
        AuditChain chain = new AuditChain("c1", serializer, null);
        chain.append(Fixtures.record("a"));
        chain.append(Fixtures.record("b"));
        AuditEntry cp = chain.checkpoint(checkpoint(chain, false));
        assertThat(new String(cp.data())).isEqualTo("{\"closing\":false,\"records\":2,\"since\":2}");
        assertThat(chain.getSince()).isZero();
        assertThat(chain.getRecords()).isEqualTo(2);
        //unsigned without a signer
        assertThat(cp.attributes()).doesNotContainKey("dssematerial");

        AuditEntry idle = chain.checkpoint(checkpoint(chain, true));
        assertThat(new String(idle.data())).isEqualTo("{\"closing\":true,\"records\":2,\"since\":0}");

        assertThatThrownBy(() -> chain.checkpoint(Fixtures.record("a"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checkpointsSigned() throws Exception {
        CheckpointSigner signer = CheckpointSigner.of(Fixtures.ed25519("audit-1"), null);
        AuditChain chain = new AuditChain("c1", serializer, signer);
        AuditEntry event = chain.append(Fixtures.record("a"));
        assertThat(event.attributes()).doesNotContainKey("dssematerial");

        AuditEntry cp = chain.checkpoint(checkpoint(chain, false));
        JsonNode env = new ObjectMapper().readTree(Base64.getDecoder().decode(cp.attributes().get("dssematerial")));
        byte[] body = Base64.getDecoder().decode(env.get("payload").asText());
        assertThat(env.get("signatures").get(0).get("keyid").asText()).isEqualTo("audit-1");
        assertThat(signer.verify(Dsse.pae(Dsse.PAYLOAD_TYPE, body), Base64.getDecoder().decode(env.get("signatures").get(0).get("sig").asText()))).isTrue();

        JsonNode material = new ObjectMapper().readTree(body);
        assertThat(material.get("core").asText()).isEqualTo(
            Base64.getEncoder().encodeToString(serializer.core(cp.record(), cp.attributes(), cp.data()))
        );
        assertThat(material.get("ext").asText()).isEqualTo(
            Base64.getEncoder().encodeToString(serializer.ext(cp.attributes(), AuditRecordSerializer.SIGNED_EXTENSIONS))
        );
        assertThat(material.get("signedextattrs").toString()).isEqualTo("[\"chainid\",\"prevhash\",\"instance\"]");
        //the signature is not part of the link
        assertThat(cp.attributes().keySet()).endsWith("prevhash", "dssematerial");
    }
}
