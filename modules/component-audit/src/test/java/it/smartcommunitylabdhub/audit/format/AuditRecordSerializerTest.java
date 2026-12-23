/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.format;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audittests.Fixtures;
import it.smartcommunitylabdhub.audittests.Widget;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import it.smartcommunitylabdhub.commons.audit.EntityAuditEvent;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AuditRecordSerializerTest {

    private final AuditRecordSerializer serializer = new AuditRecordSerializer();

    @Test
    void attributesInOrder() {
        AuditRecord record = Fixtures.record(Fixtures.event("test.done", "t1"), null);
        Map<String, String> attrs = serializer.attributes(record, "chain", "prev");
        assertThat(attrs.keySet()).containsExactly(
            "specversion",
            "id",
            "source",
            "type",
            "subject",
            "time",
            "datacontenttype",
            "actor",
            "owner",
            "authflow",
            "instance",
            "result",
            "traceparent",
            "chainid",
            "prevhash"
        );
        assertThat(attrs).containsEntry("specversion", "1.0")
            .containsEntry("id", record.id())
            .containsEntry("source", Fixtures.class.getName())
            .containsEntry("type", "test.done")
            .containsEntry("subject", Fixtures.class.getName() + "/t1")
            .containsEntry("datacontenttype", "application/json")
            .containsEntry("actor", Fixtures.INITIATOR.actor())
            .containsEntry("owner", Fixtures.INITIATOR.owner())
            .containsEntry("authflow", "token")
            .containsEntry("instance", Fixtures.INSTANCE)
            .containsEntry("result", "ok")
            .containsEntry("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00")
            .containsEntry("chainid", "chain")
            .containsEntry("prevhash", "prev");
        //time in milliseconds
        assertThat(attrs.get("time")).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d{3})?Z");
    }

    @Test
    void entityEventsCarryKindAndProject() {
        Widget widget = new Widget("w1", "widget+run", "prj1");
        AuditRecord record = Fixtures.record(
            new EntityAuditEvent<>("widget.created", new AuditTarget<>(Widget.class, "w1"), "widget+run", "ok", new Fixtures.Payload("w1", 2)),
            widget.getProject()
        );
        Map<String, String> attrs = serializer.attributes(record, "chain", "prev");
        assertThat(attrs).containsEntry("subject", "WIDGET/w1").containsEntry("project", "prj1").containsEntry("kind", "widget+run");
        assertThat(List.copyOf(attrs.keySet()).indexOf("project")).isEqualTo(List.copyOf(attrs.keySet()).indexOf("authflow") + 1);
        assertThat(List.copyOf(attrs.keySet()).indexOf("kind")).isEqualTo(List.copyOf(attrs.keySet()).indexOf("instance") + 1);

        //a project on a plain event, no kind
        Map<String, String> plain = serializer.attributes(Fixtures.record(Fixtures.event("t", "x"), "prj2"), "c", "p");
        assertThat(plain).containsEntry("project", "prj2").doesNotContainKey("kind");
    }

    @Test
    void jsonWritesDataAsHashed() throws Exception {
        AuditRecord record = Fixtures.record(Fixtures.event("test.done", "t\"1"), null);
        byte[] data = serializer.data(record);
        assertThat(new String(data, StandardCharsets.UTF_8)).isEqualTo("{\"count\":1,\"name\":\"t\\\"1\"}");

        Map<String, String> attrs = serializer.attributes(record, "chain", "prev");
        String json = new String(serializer.json(attrs, data), StandardCharsets.UTF_8);
        assertThat(json).doesNotContain("\n").endsWith(",\"data\":" + new String(data, StandardCharsets.UTF_8) + "}");

        JsonNode node = new ObjectMapper().readTree(json);
        assertThat(node.get("subject").asText()).isEqualTo(Fixtures.class.getName() + "/t\"1");
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyElementsOf(
            java.util.stream.Stream.concat(attrs.keySet().stream(), java.util.stream.Stream.of("data")).toList()
        );
    }

    @Test
    void invalidNamesAndPayloadsRejected() {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("Bad-Name", "x");
        assertThatThrownBy(() -> serializer.json(attrs, "{}".getBytes())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> serializer.data(Fixtures.record(Fixtures.invalid(), null))).isInstanceOf(
            IllegalArgumentException.class
        );
    }

    @Test
    void payloadSizeLimited() {
        //{"count":1,"name":"t1"} is 23 bytes
        AuditRecord record = Fixtures.record(Fixtures.event("test.done", "t1"), null);
        assertThat(new AuditRecordSerializer(23).data(record)).hasSize(23);
        assertThatThrownBy(() -> new AuditRecordSerializer(22).data(record)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("exceeds the limit");
        assertThatThrownBy(() -> new AuditRecordSerializer(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
