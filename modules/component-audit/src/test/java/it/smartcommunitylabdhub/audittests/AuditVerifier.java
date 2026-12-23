/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

/**
 * Verifies the files of one chain as written, independently of the audit module: recomputes digests and links,
 * checks checkpoint signatures and the cadence rule. Seed of the verification tool.
 */
public class AuditVerifier {

    public static final String CHECKPOINT = "audit.checkpoint";
    static final String PAYLOAD_TYPE = "https://cloudevents.io/verifiability/dsse/v0.1";

    //extensions covered by the link and by checkpoint signatures, in order
    static final List<String> CHAIN = List.of("actor", "owner", "authflow", "project", "instance", "kind", "result", "traceparent", "chainid");
    static final List<String> SIGNED = List.of("chainid", "prevhash", "instance");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final PublicKey key;
    private final String algorithm;
    private final long every;
    private final Duration interval;
    private final Duration grace;

    public AuditVerifier(PublicKey key, String algorithm, long every, Duration interval, Duration grace) {
        this.key = key;
        this.algorithm = algorithm;
        this.every = every;
        this.interval = interval;
        this.grace = grace;
    }

    /**
     * The lines of a chain, segments in order
     */
    public static List<String> lines(Path directory, String chainid) throws IOException {
        List<String> lines = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith(chainid + "-")).sorted().toList()) {
                lines.addAll(Files.readAllLines(f, StandardCharsets.UTF_8));
            }
        }
        return lines;
    }

    /**
     * @return the problems found, empty when the chain verifies
     */
    public List<String> verify(List<String> lines) throws IOException {
        List<String> errors = new ArrayList<>();
        byte[] head = new byte[32];
        String chainid = null;
        long records = 0;
        long since = 0;
        Instant lastCheckpoint = null;
        boolean closed = false;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            JsonNode ce = MAPPER.readTree(line);
            String id = text(ce, "id");
            if (closed) {
                errors.add(i + " " + id + ": record after the closing checkpoint");
            }

            //data exactly as written: the attributes before it are escaped strings
            int at = line.indexOf(",\"data\":");
            byte[] data = line.substring(at + 8, line.length() - 1).getBytes(StandardCharsets.UTF_8);

            if (chainid == null) {
                chainid = text(ce, "chainid");
            } else if (!chainid.equals(text(ce, "chainid"))) {
                errors.add(i + " " + id + ": chain id changed");
            }
            if (!Base64.getEncoder().encodeToString(head).equals(text(ce, "prevhash"))) {
                errors.add(i + " " + id + ": prevhash does not match the previous record");
            }

            byte[] core = core(ce, data);
            head = sha(head, core, ext(ce, CHAIN));
            Instant time = Instant.parse(text(ce, "time"));

            if (CHECKPOINT.equals(text(ce, "type"))) {
                JsonNode payload = MAPPER.readTree(data);
                if (payload.get("records").asLong() != records || payload.get("since").asLong() != since) {
                    errors.add(i + " " + id + ": checkpoint counts do not match the records");
                }
                if (since > every) {
                    errors.add(i + " " + id + ": checkpoint missing after " + every + " records");
                }
                if (lastCheckpoint != null && Duration.between(lastCheckpoint, time).compareTo(interval.plus(grace)) > 0) {
                    errors.add(i + " " + id + ": checkpoint missing within the interval");
                }
                if (key != null) {
                    verifySignature(ce, core, errors, i + " " + id);
                }
                closed = payload.get("closing").asBoolean();
                lastCheckpoint = time;
                since = 0;
            } else {
                records++;
                since++;
            }
        }

        if (!closed) {
            errors.add("chain not closed: truncated, unless the process stopped abruptly");
        }
        return errors;
    }

    private void verifySignature(JsonNode ce, byte[] core, List<String> errors, String where) throws IOException {
        if (!ce.has("dssematerial")) {
            errors.add(where + ": checkpoint not signed");
            return;
        }
        JsonNode env = MAPPER.readTree(Base64.getDecoder().decode(text(ce, "dssematerial")));
        byte[] body = Base64.getDecoder().decode(env.get("payload").asText());
        byte[] sig = Base64.getDecoder().decode(env.get("signatures").get(0).get("sig").asText());
        JsonNode material = MAPPER.readTree(body);

        if (!PAYLOAD_TYPE.equals(env.get("payloadType").asText())) {
            errors.add(where + ": unexpected payload type");
        }
        if (!Base64.getEncoder().encodeToString(core).equals(material.get("core").asText())) {
            errors.add(where + ": signed core does not match the checkpoint");
        }
        if (!Base64.getEncoder().encodeToString(ext(ce, SIGNED)).equals(material.get("ext").asText())) {
            errors.add(where + ": signed extensions do not match the checkpoint");
        }
        try {
            Signature verifier = Signature.getInstance(algorithm);
            verifier.initVerify(key);
            verifier.update(pae(body));
            if (!verifier.verify(sig)) {
                errors.add(where + ": invalid signature");
            }
        } catch (java.security.GeneralSecurityException e) {
            errors.add(where + ": invalid signature: " + e.getMessage());
        }
    }

    //CORE_DIGEST of the verifiability extension
    private static byte[] core(JsonNode ce, byte[] data) {
        String time = DateTimeFormatter.ISO_INSTANT.format(
            Instant.parse(text(ce, "time")).truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC)
        );
        return sha(
            h(text(ce, "id")),
            h(text(ce, "source")),
            h(text(ce, "specversion")),
            h(text(ce, "type")),
            h(text(ce, "datacontenttype")),
            h(text(ce, "dataschema")),
            h(text(ce, "subject")),
            h(time),
            sha(data)
        );
    }

    private static byte[] ext(JsonNode ce, List<String> names) {
        return sha(names.stream().map(n -> h(text(ce, n))).toArray(byte[][]::new));
    }

    private static byte[] pae(byte[] body) {
        byte[] type = PAYLOAD_TYPE.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("DSSEv1 " + type.length + " ").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(type);
        out.writeBytes((" " + body.length + " ").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static String text(JsonNode ce, String name) {
        JsonNode v = ce.get(name);
        return v != null && !v.isNull() ? v.asText() : null;
    }

    private static byte[] h(String value) {
        return sha(value != null ? value.getBytes(StandardCharsets.UTF_8) : new byte[0]);
    }

    private static byte[] sha(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            Arrays.stream(parts).forEach(md::update);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
