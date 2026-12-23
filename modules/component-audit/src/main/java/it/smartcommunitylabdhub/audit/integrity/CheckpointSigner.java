/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.RSAKey;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;
import java.math.BigInteger;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Signs checkpoints with the audit key: the algorithm follows the key (EdDSA for Ed25519, ECDSA by curve with raw
 * r||s signatures, RSA PKCS#1 v1.5 with SHA-256)
 */
public class CheckpointSigner {

    private final String keyid;
    private final String algorithm;
    private final PrivateKey privateKey;
    private final PublicKey publicKey;

    private CheckpointSigner(String keyid, String algorithm, PrivateKey privateKey, PublicKey publicKey) {
        this.keyid = keyid;
        this.algorithm = algorithm;
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    /**
     * The key with the given id, otherwise the first private signing key of the set
     */
    public static CheckpointSigner of(JWKSet set, @Nullable String kid) {
        Assert.notNull(set, "key set is required");
        JWK jwk = StringUtils.hasText(kid)
            ? set.getKeyByKeyId(kid)
            : set
                .getKeys()
                .stream()
                .filter(k -> k.isPrivate() && (k.getKeyUse() == null || KeyUse.SIGNATURE.equals(k.getKeyUse())))
                .findFirst()
                .orElse(null);
        if (jwk == null) {
            throw new IllegalArgumentException("no signing key " + (StringUtils.hasText(kid) ? kid : "") + " in key set");
        }
        if (!jwk.isPrivate()) {
            throw new IllegalArgumentException("key " + jwk.getKeyID() + " has no private part");
        }
        if (jwk.getKeyUse() != null && !KeyUse.SIGNATURE.equals(jwk.getKeyUse())) {
            throw new IllegalArgumentException("key " + jwk.getKeyID() + " is not a signing key");
        }
        if (!StringUtils.hasText(jwk.getKeyID())) {
            throw new IllegalArgumentException("signing key has no kid");
        }

        try {
            if (jwk instanceof OctetKeyPair okp) {
                if (!Curve.Ed25519.equals(okp.getCurve())) {
                    throw new IllegalArgumentException("unsupported curve " + okp.getCurve());
                }
                KeyFactory kf = KeyFactory.getInstance("Ed25519");
                PrivateKey pk = kf.generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, okp.getDecodedD()));
                PublicKey pub = kf.generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519, point(okp.getDecodedX())));
                return new CheckpointSigner(jwk.getKeyID(), "Ed25519", pk, pub);
            }
            if (jwk instanceof ECKey ec) {
                String alg;
                if (Curve.P_256.equals(ec.getCurve())) {
                    alg = "SHA256withECDSAinP1363Format";
                } else if (Curve.P_384.equals(ec.getCurve())) {
                    alg = "SHA384withECDSAinP1363Format";
                } else if (Curve.P_521.equals(ec.getCurve())) {
                    alg = "SHA512withECDSAinP1363Format";
                } else {
                    throw new IllegalArgumentException("unsupported curve " + ec.getCurve());
                }
                return new CheckpointSigner(jwk.getKeyID(), alg, ec.toECPrivateKey(), ec.toECPublicKey());
            }
            if (jwk instanceof RSAKey rsa) {
                return new CheckpointSigner(jwk.getKeyID(), "SHA256withRSA", rsa.toRSAPrivateKey(), rsa.toRSAPublicKey());
            }
        } catch (GeneralSecurityException | JOSEException e) {
            throw new IllegalArgumentException("invalid key " + jwk.getKeyID() + ": " + e.getMessage(), e);
        }

        throw new IllegalArgumentException("unsupported key type " + jwk.getKeyType());
    }

    public String getKeyId() {
        return keyid;
    }

    public PublicKey getPublicKey() {
        return publicKey;
    }

    public byte[] sign(byte[] message) {
        try {
            Signature signature = Signature.getInstance(algorithm);
            signature.initSign(privateKey);
            signature.update(message);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("unable to sign: " + e.getMessage(), e);
        }
    }

    public boolean verify(byte[] message, byte[] sig) {
        return verify(algorithm, publicKey, message, sig);
    }

    public static boolean verify(String algorithm, PublicKey key, byte[] message, byte[] sig) {
        try {
            Signature signature = Signature.getInstance(algorithm);
            signature.initVerify(key);
            signature.update(message);
            return signature.verify(sig);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    public String getAlgorithm() {
        return algorithm;
    }

    //RFC 8032 encoding: little endian y, top bit of the last byte is the sign of x
    private static EdECPoint point(byte[] encoded) {
        byte[] le = encoded.clone();
        boolean odd = (le[le.length - 1] & 0x80) != 0;
        le[le.length - 1] &= 0x7F;
        byte[] be = new byte[le.length];
        for (int i = 0; i < le.length; i++) {
            be[i] = le[le.length - 1 - i];
        }
        return new EdECPoint(odd, new BigInteger(1, be));
    }
}
