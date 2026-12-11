/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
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
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Issue ADLS user delegation SAS tokens for the configured container.
 *
 * Core authenticates to Entra as its service principal, requests a user delegation key
 * (cached for its lifetime, at most 7 days) and signs a SAS bound to the user object id (suoid),
 * so that the storage service checks the ADLS ACLs against that user.
 *
 * The object id comes from a token claim (oid by default) or, when missing and enabled,
 * from a Microsoft Graph lookup of the core username.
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

    private static final String DEFAULT_LOOKUP_ATTRIBUTE = "userPrincipalName";
    //object ids are immutable: keep found ones longer, retry misses sooner
    private static final Duration LOOKUP_CACHE_DURATION = Duration.ofHours(12);
    private static final Duration LOOKUP_MISS_DURATION = Duration.ofMinutes(5);
    private static final int LOOKUP_CACHE_SIZE = 10000;
    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9]*$");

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
    private String lookupAttribute = DEFAULT_LOOKUP_ATTRIBUTE;

    private volatile UserDelegationKey key;

    //username -> object id (null when not found), with the entry expiration
    private final Cache<String, Lookup> lookups = CacheBuilder.newBuilder()
        .expireAfterWrite(LOOKUP_CACHE_DURATION)
        .maximumSize(LOOKUP_CACHE_SIZE)
        .build();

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

        if (properties.isLookupEnabled() && StringUtils.hasText(properties.getLookup().getAttribute())) {
            Assert.isTrue(
                ATTRIBUTE_PATTERN.matcher(properties.getLookup().getAttribute()).matches(),
                "invalid azure lookup attribute"
            );
            lookupAttribute = properties.getLookup().getAttribute();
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
            "azure credentials provider for account {} container {}, SAS validity {}, lookup {}",
            properties.getStorageAccount(),
            properties.getContainer(),
            sasValidity,
            properties.isLookupEnabled() ? lookupAttribute : "disabled"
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
    public AzureCredentials get(@NotNull UserAuthentication<?> auth) {
        if (!properties.isEnabled()) {
            return null;
        }

        try {
            //object id from context (token claim), or via lookup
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
    private String resolveObjectId(UserAuthentication<?> auth) throws StoreException {
        AzureIdentity identity = find(auth.getCredentials());
        if (identity != null && isObjectId(identity.getObjectId())) {
            return identity.getObjectId();
        }

        if (properties.isLookupEnabled() && StringUtils.hasText(auth.getName())) {
            return lookup(auth.getName());
        }

        return null;
    }

    /**
     * Resolve the object id of a core user via Microsoft Graph, matching the username
     * against the configured user attribute. Results (also misses) are cached.
     */
    @Nullable
    public String lookup(@NotNull String username) throws StoreException {
        Instant now = Instant.now();
        Lookup cached = lookups.getIfPresent(username);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.objectId();
        }

        String objectId = client.lookupObjectId(lookupAttribute, username);
        if (objectId != null && !isObjectId(objectId)) {
            log.warn("invalid object id from Graph lookup for user {}", username);
            objectId = null;
        }

        log.debug("lookup object id for user {}: {}", username, objectId != null ? objectId : "not found");
        Duration ttl = objectId != null ? LOOKUP_CACHE_DURATION : LOOKUP_MISS_DURATION;
        lookups.put(username, new Lookup(objectId, now.plus(ttl)));

        return objectId;
    }

    private record Lookup(@Nullable String objectId, Instant expiresAt) {}

    @Override
    public <T extends AbstractAuthenticationToken> Credentials process(@NotNull T token) {
        if (!properties.isEnabled() || token == null) {
            return null;
        }

        //keep identity already resolved, or look into the original token
        if (token instanceof UserAuthentication<?> user) {
            AzureIdentity identity = find(user.getCredentials());
            if (identity != null) {
                return identity;
            }

            return user.getToken() != null && user.getToken() != token ? process(user.getToken()) : null;
        }

        //jwt tokens: upstream (Entra) or core tokens carrying the claim
        if (token instanceof JwtAuthenticationToken jwt) {
            return build(jwt.getToken().getClaimAsString(claim));
        }

        //stored credentials from bearer (ex. personal access tokens)
        if (token instanceof BearerTokenAuthentication bearer && bearer.getTokenAttributes() != null) {
            Object credentials = bearer.getTokenAttributes().get("credentials");
            if (credentials instanceof Collection<?> list) {
                AzureIdentity identity = find(list);
                if (identity != null) {
                    return identity;
                }
            }
        }

        //oauth2/oidc login: attributes from id token and user info
        if (token.getPrincipal() instanceof OAuth2AuthenticatedPrincipal principal) {
            Object oid = principal.getAttribute(claim);
            return oid != null ? build(oid.toString()) : null;
        }

        return null;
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
