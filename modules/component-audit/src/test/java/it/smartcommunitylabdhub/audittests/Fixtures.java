/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import it.smartcommunitylabdhub.audit.AuditInitiator;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.AuditSender;
import it.smartcommunitylabdhub.audit.AuditTrace;
import it.smartcommunitylabdhub.audit.utils.UuidV7;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.util.Base64URL;
import java.io.Serializable;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.EdECPublicKey;
import java.time.Instant;

public final class Fixtures {

    public static final String INSTANCE = "test-platform";
    public static final AuditSender SENDER = new AuditSender(Fixtures.class.getName(), Fixtures.class.getPackageName());
    public static final AuditInitiator INITIATOR = new AuditInitiator("actor0000000000000000000000", "owner0000000000000000000000", "token");
    public static final AuditTrace TRACE = new AuditTrace("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331");

    private Fixtures() {}

    public record Payload(String name, long count) implements Serializable {}

    public static AuditEvent<Payload, Fixtures> event(String type, String id) {
        return new AuditEvent<>(type, new AuditTarget<>(Fixtures.class, id), "ok", new Payload(id, 1));
    }

    public static AuditRecord record(AuditEvent<?, ?> event, String project) {
        Instant now = Instant.now();
        return new AuditRecord(
            UuidV7.of(now.toEpochMilli()).toString(),
            now,
            INSTANCE,
            SENDER,
            INITIATOR,
            TRACE,
            project,
            event
        );
    }

    public static AuditRecord record(String type) {
        return record(event(type, "t1"), null);
    }

    //a fraction: no canonical form
    public record Invalid(double n) implements Serializable {}

    public static AuditEvent<Invalid, Fixtures> invalid() {
        return new AuditEvent<>("test.invalid", new AuditTarget<>(Fixtures.class, "x"), "ok", new Invalid(1.5d));
    }

    //Ed25519 key built from the JDK generator (raw x and d, RFC 8037)
    public static JWKSet ed25519(String kid) throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] d = ((EdECPrivateKey) kp.getPrivate()).getBytes().orElseThrow();
        EdECPublicKey pub = (EdECPublicKey) kp.getPublic();
        byte[] y = pub.getPoint().getY().toByteArray();
        byte[] x = new byte[32];
        //little endian y, sign of x in the top bit
        for (int i = 0; i < 32 && i < y.length; i++) {
            x[i] = y[y.length - 1 - i];
        }
        if (pub.getPoint().isXOdd()) {
            x[31] |= (byte) 0x80;
        }
        return new JWKSet(new OctetKeyPair.Builder(Curve.Ed25519, Base64URL.encode(x)).d(Base64URL.encode(d)).keyID(kid).build());
    }
}
