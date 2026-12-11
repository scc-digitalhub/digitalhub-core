/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.client;

import it.smartcommunitylabdhub.azure.models.UserDelegationKey;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Container (filesystem) user delegation SAS, bound to an unauthorized user object id (suoid):
 * with suoid the service checks the ADLS ACLs against that user.
 *
 * String-to-sign layout for sv 2020-12-06 and later, see
 * https://learn.microsoft.com/rest/api/storageservices/create-user-delegation-sas
 */
public final class UserDelegationSas {

    public static final String SIGNED_RESOURCE_CONTAINER = "c";
    public static final String SIGNED_PROTOCOL = "https";

    private static final String HMAC = "HmacSHA256";

    private UserDelegationSas() {}

    /**
     * ISO-8601 UTC, seconds precision (yyyy-MM-ddTHH:mm:ssZ), as expected by the service
     */
    public static String format(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    /**
     * Build the SAS token (query string, without leading '?')
     */
    public static String sign(
        UserDelegationKey key,
        String account,
        String container,
        String permissions,
        Instant expiry,
        String userObjectId
    ) {
        String signedExpiry = format(expiry);
        String canonicalResource = "/blob/" + account + "/" + container;

        String stringToSign = String.join(
            "\n",
            permissions, // sp
            "", // st: omitted, valid immediately (no clock skew issues)
            signedExpiry, // se
            canonicalResource,
            key.getSignedOid(), // skoid
            key.getSignedTid(), // sktid
            key.getSignedStart(), // skt
            key.getSignedExpiry(), // ske
            key.getSignedService(), // sks
            key.getSignedVersion(), // skv
            "", // saoid
            userObjectId, // suoid
            "", // scid
            "", // sip
            SIGNED_PROTOCOL, // spr
            AzureStorageClient.API_VERSION, // sv
            SIGNED_RESOURCE_CONTAINER, // sr
            "", // signed snapshot time
            "", // ses
            "", // rscc
            "", // rscd
            "", // rsce
            "", // rscl
            "" // rsct
        );

        String signature = hmac(key.getValue(), stringToSign);

        Map<String, String> params = new LinkedHashMap<>();
        params.put("sv", AzureStorageClient.API_VERSION);
        params.put("sr", SIGNED_RESOURCE_CONTAINER);
        params.put("sp", permissions);
        params.put("se", signedExpiry);
        params.put("skoid", key.getSignedOid());
        params.put("sktid", key.getSignedTid());
        params.put("skt", key.getSignedStart());
        params.put("ske", key.getSignedExpiry());
        params.put("sks", key.getSignedService());
        params.put("skv", key.getSignedVersion());
        params.put("suoid", userObjectId);
        params.put("spr", SIGNED_PROTOCOL);
        params.put("sig", signature);

        return params
            .entrySet()
            .stream()
            .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    }

    private static String hmac(String base64Key, String stringToSign) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(base64Key), HMAC));
            byte[] digest = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("unable to sign SAS: " + e.getMessage(), e);
        }
    }
}
