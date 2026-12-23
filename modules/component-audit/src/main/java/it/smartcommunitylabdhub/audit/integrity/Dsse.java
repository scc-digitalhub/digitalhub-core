/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.springframework.lang.Nullable;

/**
 * DSSE v1.0.2: pre-authentication encoding and JSON envelope, and the verification material of the CloudEvents
 * verifiability extension
 */
public final class Dsse {

    public static final String PAYLOAD_TYPE = "https://cloudevents.io/verifiability/dsse/v0.1";

    private static final Base64.Encoder B64 = Base64.getEncoder();

    private Dsse() {}

    /**
     * PAE(type, body) = "DSSEv1" SP LEN(type) SP type SP LEN(body) SP body, LEN as ASCII decimal byte length
     */
    public static byte[] pae(String payloadType, byte[] body) {
        byte[] type = payloadType.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("DSSEv1 " + type.length + " " + payloadType + " " + body.length + " ").getBytes(
            StandardCharsets.UTF_8
        );
        byte[] out = new byte[head.length + body.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(body, 0, out, head.length, body.length);
        return out;
    }

    /**
     * The verification material (UTF-8 JSON): core, then ext and signedextattrs when extensions are signed
     */
    public static byte[] material(byte[] core, @Nullable byte[] ext, @Nullable List<String> signedextattrs) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"core\":\"").append(B64.encodeToString(core)).append('"');
        if (ext != null && signedextattrs != null && !signedextattrs.isEmpty()) {
            sb.append(",\"ext\":\"").append(B64.encodeToString(ext)).append('"');
            sb.append(",\"signedextattrs\":[");
            for (int i = 0; i < signedextattrs.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                //attribute names are lowercase letters and digits: nothing to escape
                sb.append('"').append(signedextattrs.get(i)).append('"');
            }
            sb.append(']');
        }
        sb.append('}');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The JSON envelope (UTF-8) with one signature
     */
    public static byte[] envelope(String payloadType, byte[] body, String keyid, byte[] sig) {
        String json =
            "{\"payloadType\":\"" +
            payloadType +
            "\",\"payload\":\"" +
            B64.encodeToString(body) +
            "\",\"signatures\":[{\"keyid\":\"" +
            escape(keyid) +
            "\",\"sig\":\"" +
            B64.encodeToString(sig) +
            "\"}]}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String value) {
        StringBuilder sb = new StringBuilder();
        for (char c : value.toCharArray()) {
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
