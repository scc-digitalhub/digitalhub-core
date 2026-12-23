/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;

/**
 * One chain of records, from a process start: seals records in delivery order. Not thread safe: used by the single
 * listener thread.
 *
 * link = SHA256(prevhash + CORE_DIGEST + EXT_DIGEST), the first record of the chain with a zero prevhash. Checkpoints
 * are chained as any record and signed (when a signer is configured) over their core attributes and the extensions
 * chainid, prevhash and instance.
 */
public class AuditChain {

    public static final String CHECKPOINT = "audit.checkpoint";

    private static final Base64.Encoder B64 = Base64.getEncoder();

    private final String chainid;
    private final AuditRecordSerializer serializer;
    private final CheckpointSigner signer;

    private byte[] head = new byte[Digests.LENGTH];
    private long records = 0;
    private long since = 0;

    public AuditChain(String chainid, AuditRecordSerializer serializer, @Nullable CheckpointSigner signer) {
        Assert.hasText(chainid, "chain id is required");
        Assert.notNull(serializer, "serializer is required");
        this.chainid = chainid;
        this.serializer = serializer;
        this.signer = signer;
    }

    public String getChainId() {
        return chainid;
    }

    /**
     * Event records in the chain so far, checkpoints excluded
     */
    public long getRecords() {
        return records;
    }

    /**
     * Event records since the previous checkpoint
     */
    public long getSince() {
        return since;
    }

    public byte[] getHead() {
        return head.clone();
    }

    /**
     * Seal an event record
     *
     * @throws IllegalArgumentException when the record can not be serialized: the chain is unchanged
     */
    public AuditEntry append(AuditRecord record) {
        AuditEntry entry = seal(record, false);
        records++;
        since++;
        return entry;
    }

    /**
     * Seal a checkpoint record, built with the current counts
     */
    public AuditEntry checkpoint(AuditRecord record) {
        Assert.isTrue(CHECKPOINT.equals(record.event().getType()), "not a checkpoint");
        AuditEntry entry = seal(record, true);
        since = 0;
        return entry;
    }

    private AuditEntry seal(AuditRecord record, boolean sign) {
        byte[] data = serializer.data(record);
        Map<String, String> attrs = serializer.attributes(record, chainid, B64.encodeToString(head));
        byte[] core = serializer.core(record, attrs, data);
        byte[] link = Digests.link(head, core, serializer.ext(attrs, AuditRecordSerializer.CHAIN_EXTENSIONS));

        if (sign && signer != null) {
            List<String> signed = AuditRecordSerializer.SIGNED_EXTENSIONS;
            byte[] material = Dsse.material(core, serializer.ext(attrs, signed), signed);
            byte[] sig = signer.sign(Dsse.pae(Dsse.PAYLOAD_TYPE, material));
            byte[] envelope = Dsse.envelope(Dsse.PAYLOAD_TYPE, material, signer.getKeyId(), sig);
            attrs.put(AuditRecordSerializer.DSSEMATERIAL, B64.encodeToString(envelope));
        }

        byte[] json = serializer.json(attrs, data);
        head = link;
        return new AuditEntry(record, attrs, data, json);
    }
}
