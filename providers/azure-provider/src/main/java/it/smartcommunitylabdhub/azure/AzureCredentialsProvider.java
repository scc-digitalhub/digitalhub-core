/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure;

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.services.CredentialsProvider;
import it.smartcommunitylabdhub.azure.client.AzureStorageClient;
import it.smartcommunitylabdhub.azure.client.UserDelegationSas;
import it.smartcommunitylabdhub.azure.config.AzureProviderProperties;
import it.smartcommunitylabdhub.azure.models.AzureCredentials;
import it.smartcommunitylabdhub.azure.models.AzureIdentity;
import it.smartcommunitylabdhub.azure.models.UserDelegationKey;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Issue ADLS user delegation SAS tokens for the configured container.
 *
 * Core authenticates to Entra as its service principal, requests a user delegation key
 * (cached for its lifetime, at most 7 days) and signs a SAS bound to the user object id (suoid),
 * so that the storage service checks the ADLS ACLs against that user.
 *
 * The object id comes from the upstream claims of the user (oid by default), stored at login:
 * users without it get no credentials.
 */
@Slf4j
public class AzureCredentialsProvider implements CredentialsProvider<AzureCredentials>, InitializingBean {

    //max lifetime of a user delegation key
    private static final Duration KEY_VALIDITY = Duration.ofDays(7);
    private static final Duration SKEW = Duration.ofMinutes(5);

    private static final Duration DEFAULT_SAS_VALIDITY = Duration.ofHours(24);
    private static final Duration MIN_SAS_VALIDITY = Duration.ofMinutes(5);
    //a SAS can not outlive its key: leave room for skew on both ends
    private static final Duration MAX_SAS_VALIDITY = KEY_VALIDITY.minus(SKEW.multipliedBy(3));

    private static final String DEFAULT_PERMISSIONS = "racwdlm";

    private static final Pattern UUID_PATTERN = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern TENANT_PATTERN = Pattern.compile("^[A-Za-z0-9.-]+$");
    private static final Pattern ACCOUNT_PATTERN = Pattern.compile("^[a-z0-9]{3,24}$");
    private static final Pattern CONTAINER_PATTERN = Pattern.compile("^[a-z0-9](?!.*--)[a-z0-9-]{1,61}[a-z0-9]$");
    //blob SAS permissions, in the order required by the service
    private static final Pattern PERMISSIONS_PATTERN = Pattern.compile("^r?a?c?w?d?x?y?l?t?f?m?e?o?p?i?$");

    private final AzureProviderProperties properties;
    private final AzureStorageClient client;

    private Duration sasValidity = DEFAULT_SAS_VALIDITY;
    private String permissions = DEFAULT_PERMISSIONS;
    private String claim = AzureIdentity.DEFAULT_CLAIM;

    private volatile UserDelegationKey key;

    public AzureCredentialsProvider(AzureProviderProperties properties, AzureStorageClient client) {
        Assert.notNull(properties, "azure properties can not be null");
        Assert.notNull(client, "azure client can not be null");

        if (log.isTraceEnabled()) {
            log.trace("azure properties: {}", properties);
        }

        this.properties = properties;
        this.client = client;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        if (!properties.isEnabled()) {
            log.warn("azure credentials provider enabled but not configured: tenant, client, storage are required");
            return;
        }

        Assert.isTrue(TENANT_PATTERN.matcher(properties.getTenantId()).matches(), "invalid azure tenant id");
        Assert.isTrue(
            ACCOUNT_PATTERN.matcher(properties.getStorageAccount()).matches(),
            "invalid azure storage account name"
        );
        Assert.isTrue(
            CONTAINER_PATTERN.matcher(properties.getContainer()).matches(),
            "invalid azure storage container name"
        );

        if (StringUtils.hasText(properties.getPermissions())) {
            Assert.isTrue(
                PERMISSIONS_PATTERN.matcher(properties.getPermissions()).matches(),
                "invalid azure SAS permissions, expected a subset of racwdxyltfmeopi in this order"
            );
            permissions = properties.getPermissions();
        }

        if (StringUtils.hasText(properties.getClaim())) {
            claim = properties.getClaim();
        }

        if (properties.getSasValidity() != null) {
            Duration validity = properties.getSasValidity();
            if (validity.compareTo(MIN_SAS_VALIDITY) < 0 || validity.compareTo(MAX_SAS_VALIDITY) > 0) {
                log.warn(
                    "azure SAS validity {} out of bounds [{}, {}], clamped",
                    validity,
                    MIN_SAS_VALIDITY,
                    MAX_SAS_VALIDITY
                );
                validity = validity.compareTo(MIN_SAS_VALIDITY) < 0 ? MIN_SAS_VALIDITY : MAX_SAS_VALIDITY;
            }

            sasValidity = validity;
        }

        log.info(
            "azure credentials provider for account {} container {}, SAS validity {}",
            properties.getStorageAccount(),
            properties.getContainer(),
            sasValidity
        );
    }

    /*
     * User delegation key, cached for its lifetime
     */

    private UserDelegationKey getKey(Instant now) throws StoreException {
        //key must cover the whole SAS validity: refresh when it would not
        Instant required = now.plus(sasValidity).plus(SKEW);

        UserDelegationKey k = key;
        if (k != null && k.getExpiry().isAfter(required)) {
            return k;
        }

        synchronized (this) {
            k = key;
            if (k == null || !k.getExpiry().isAfter(required)) {
                log.debug("refresh user delegation key for account {}", properties.getStorageAccount());
                Instant start = now.minus(SKEW);
                Instant expiry = now.plus(KEY_VALIDITY).minus(SKEW);

                k = client.getUserDelegationKey(start, expiry);
                key = k;
            }

            return k;
        }
    }

    /*
     * Credentials
     */

    @Override
    @Nullable
    public AzureCredentials get(@NotNull UserAuthentication auth) {
        if (!properties.isEnabled()) {
            return null;
        }

        try {
            //object id from the upstream claims
            String objectId = resolveObjectId(auth);
            if (objectId == null) {
                log.debug("no azure object id for user {}, skip SAS", auth.getName());
                return null;
            }

            Instant now = Instant.now();
            UserDelegationKey k = getKey(now);

            //SAS can not outlive the key
            Instant expiry = now.plus(sasValidity);
            if (expiry.isAfter(k.getExpiry())) {
                expiry = k.getExpiry();
            }

            log.debug("generate SAS for user {} object id {}", auth.getName(), objectId);
            String sas = UserDelegationSas.sign(
                k,
                properties.getStorageAccount(),
                properties.getContainer(),
                permissions,
                expiry,
                objectId
            );

            return AzureCredentials.builder()
                .accountName(properties.getStorageAccount())
                .containerName(properties.getContainer())
                .sasToken(sas)
                .expiresOn(UserDelegationSas.format(expiry))
                .build();
        } catch (StoreException | RuntimeException e) {
            //error, no recovery
            log.error("Error with azure provider: {}", e.getMessage());
            return null;
        }
    }

    /*
     * Identity
     */

    @Nullable
    private static String resolveObjectId(UserAuthentication auth) {
        AzureIdentity identity = find(auth.getCredentials());
        return identity != null && isObjectId(identity.getObjectId()) ? identity.getObjectId() : null;
    }

    @Override
    @Nullable
    public Credentials process(@NotNull UserAuthentication auth) {
        if (!properties.isEnabled()) {
            return null;
        }

        //object id from the upstream claims (ex. entra id token), stored with the user at login
        Object oid = auth.getAttribute(UserAuthentication.UPSTREAM_NAMESPACE, claim);
        return oid instanceof String value ? build(value) : null;
    }

    private AzureIdentity build(@Nullable String objectId) {
        if (!isObjectId(objectId)) {
            return null;
        }

        return AzureIdentity.builder().claim(claim).objectId(objectId).build();
    }

    private static AzureIdentity find(@Nullable Collection<?> credentials) {
        if (credentials == null) {
            return null;
        }

        return credentials
            .stream()
            .filter(AzureIdentity.class::isInstance)
            .map(c -> (AzureIdentity) c)
            .findFirst()
            .orElse(null);
    }

    private static boolean isObjectId(@Nullable String value) {
        return value != null && UUID_PATTERN.matcher(value).matches();
    }
}
