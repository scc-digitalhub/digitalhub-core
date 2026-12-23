/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.format;

import com.fasterxml.jackson.core.JsonEncoding;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.integrity.Digests;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import it.smartcommunitylabdhub.commons.audit.EntityAuditEvent;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.util.Assert;

/**
 * The output of the audit trail: CloudEvents 1.0, structured JSON, data as canonical JSON (RFC 8785). Every sink
 * writes what this serializer produces.
 */
public class AuditRecordSerializer {

    public static final String SPECVERSION = "1.0";
    public static final String DATACONTENTTYPE = "application/json";

    public static final String ACTOR = "actor";
    public static final String OWNER = "owner";
    public static final String AUTHFLOW = "authflow";
    public static final String PROJECT = "project";
    public static final String INSTANCE = "instance";
    public static final String KIND = "kind";
    public static final String RESULT = "result";
    public static final String TRACEPARENT = "traceparent";
    public static final String CHAINID = "chainid";
    public static final String PREVHASH = "prevhash";
    public static final String DSSEMATERIAL = "dssematerial";

    /**
     * Extensions covered by the chain link, in this order: changing it is a change of format
     */
    public static final List<String> CHAIN_EXTENSIONS = List.of(
        ACTOR,
        OWNER,
        AUTHFLOW,
        PROJECT,
        INSTANCE,
        KIND,
        RESULT,
        TRACEPARENT,
        CHAINID
    );

    /**
     * Extensions signed by checkpoints
     */
    public static final List<String> SIGNED_EXTENSIONS = List.of(CHAINID, PREVHASH, INSTANCE);

    //cloudevents attribute names: lowercase letters and digits, at most 20 characters
    private static final Pattern NAME = Pattern.compile("[a-z0-9]{1,20}");

    private static final JsonFactory JSON = new JsonFactory();

    public static final int DEFAULT_MAX_DATA_SIZE = 1024 * 1024;

    private final int maxDataSize;

    public AuditRecordSerializer() {
        this(DEFAULT_MAX_DATA_SIZE);
    }

    /**
     * @param maxDataSize largest canonical payload, in bytes
     */
    public AuditRecordSerializer(int maxDataSize) {
        Assert.isTrue(maxDataSize > 0, "max payload size must be positive");
        this.maxDataSize = maxDataSize;
    }

    /**
     * Canonical payload
     *
     * @throws IllegalArgumentException when the payload holds values without a canonical form, or exceeds the size limit
     */
    public byte[] data(AuditRecord record) {
        byte[] data = Jcs.canonicalize(record.event().getPayload());
        if (data.length > maxDataSize) {
            throw new IllegalArgumentException(
                "payload of " + data.length + " bytes exceeds the limit of " + maxDataSize + " bytes"
            );
        }
        return data;
    }

    /**
     * The attributes of a record, in output order
     */
    public Map<String, String> attributes(AuditRecord record, String chainid, String prevhash) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("specversion", SPECVERSION);
        attrs.put("id", record.id());
        attrs.put("source", record.sender().className());
        attrs.put("type", record.event().getType());
        attrs.put("subject", subject(record.event().getTarget()));
        attrs.put("time", DateTimeFormatter.ISO_INSTANT.format(record.timestamp().truncatedTo(ChronoUnit.MILLIS)));
        attrs.put("datacontenttype", DATACONTENTTYPE);
        attrs.put(ACTOR, record.initiator().actor());
        attrs.put(OWNER, record.initiator().owner());
        attrs.put(AUTHFLOW, record.initiator().flow());
        if (record.project() != null) {
            attrs.put(PROJECT, record.project());
        }
        attrs.put(INSTANCE, record.instance());
        if (record.event() instanceof EntityAuditEvent<?, ?> entity) {
            attrs.put(KIND, entity.getKind());
        }
        attrs.put(RESULT, record.event().getResult());
        attrs.put(TRACEPARENT, record.trace().traceparent());
        attrs.put(CHAINID, chainid);
        attrs.put(PREVHASH, prevhash);
        return attrs;
    }

    /**
     * Core digest of the extension over the attributes and the canonical data
     */
    public byte[] core(AuditRecord record, Map<String, String> attrs, byte[] data) {
        return Digests.core(
            attrs.get("id"),
            attrs.get("source"),
            attrs.get("specversion"),
            attrs.get("type"),
            attrs.get("datacontenttype"),
            attrs.get("dataschema"),
            attrs.get("subject"),
            record.timestamp(),
            data
        );
    }

    /**
     * Extension digest over the named attributes, in order: absent ones hash the empty input
     */
    public byte[] ext(Map<String, String> attrs, List<String> names) {
        return Digests.ext(names.stream().map(attrs::get).toList());
    }

    /**
     * The structured CloudEvent: attributes in order, then data as written
     */
    public byte[] json(Map<String, String> attrs, byte[] data) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(512 + data.length);
            try (JsonGenerator gen = JSON.createGenerator(out, JsonEncoding.UTF8)) {
                gen.writeStartObject();
                for (Map.Entry<String, String> e : attrs.entrySet()) {
                    gen.writeStringField(name(e.getKey()), e.getValue());
                }
                gen.writeFieldName("data");
                gen.writeRawValue(new String(data, StandardCharsets.UTF_8));
                gen.writeEndObject();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Target as name/id: the entity name for entities, the fully qualified class name otherwise
     */
    @SuppressWarnings("unchecked")
    public static String subject(AuditTarget<?> target) {
        Class<?> type = target.type();
        String name = BaseDTO.class.isAssignableFrom(type)
            ? EntityUtils.getEntityName((Class<? extends BaseDTO>) type)
            : type.getName();
        return name + "/" + target.id();
    }

    private static String name(String name) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("invalid attribute name " + name);
        }
        return name;
    }
}
