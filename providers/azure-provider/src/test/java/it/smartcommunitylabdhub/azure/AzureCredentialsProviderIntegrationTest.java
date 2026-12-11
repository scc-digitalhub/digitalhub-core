/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.azure.client.AzureStorageClient;
import it.smartcommunitylabdhub.azure.config.AzureProviderProperties;
import it.smartcommunitylabdhub.azure.models.AzureCredentials;
import it.smartcommunitylabdhub.azure.models.AzureIdentity;
import it.smartcommunitylabdhub.azure.models.UserDelegationKey;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Manual integration test for {@link AzureCredentialsProvider} against a real Entra tenant and
 * ADLS Gen2 storage account (hierarchical namespace enabled).
 *
 * <p>Gated on the environment: without the mandatory variables the test is skipped. Optional
 * variables enable further checks; checks whose variables are missing are skipped.</p>
 *
 * <pre>
 *   # mandatory: Core service principal and target storage
 *   AZURE_IT_TENANT_ID=...                 # Entra tenant id
 *   AZURE_IT_CLIENT_ID=...                 # service principal (app) client id
 *   AZURE_IT_CLIENT_SECRET=...             # service principal client secret
 *   AZURE_IT_STORAGE_ACCOUNT=myaccount     # storage account name
 *   AZURE_IT_CONTAINER=mycontainer         # container (filesystem)
 *
 *   # optional
 *   AZURE_IT_USER_OID=...                  # Entra object id of a test user: enables the SAS checks
 *   AZURE_IT_USERNAME=user@example.org     # username of the same user: enables the Graph lookup checks
 *                                          # (service principal needs Graph User.Read.All)
 *   AZURE_IT_LOOKUP_ATTRIBUTE=mail         # user attribute for the lookup (default userPrincipalName)
 *   AZURE_IT_READ_PATH=data/shared         # directory the user can list via ACLs (default: container root)
 *   AZURE_IT_WRITE_PATH=data/user          # directory the user can write via ACLs: enables the write round-trip
 *   AZURE_IT_DENIED_PATH=data/private      # directory the user can NOT list: expects 403
 *   AZURE_IT_SAS_VALIDITY=1h               # SAS validity (default 1h)
 * </pre>
 *
 * <p>Run with:</p>
 * <pre>
 *   ./mvnw test -pl providers/azure-provider -Dtest=AzureCredentialsProviderIntegrationTest
 * </pre>
 */
@Slf4j
@EnabledIfEnvironmentVariable(named = "AZURE_IT_TENANT_ID", matches = ".+")
@EnabledIfEnvironmentVariable(named = "AZURE_IT_CLIENT_ID", matches = ".+")
@EnabledIfEnvironmentVariable(named = "AZURE_IT_CLIENT_SECRET", matches = ".+")
@EnabledIfEnvironmentVariable(named = "AZURE_IT_STORAGE_ACCOUNT", matches = ".+")
@EnabledIfEnvironmentVariable(named = "AZURE_IT_CONTAINER", matches = ".+")
@DisplayName("AzureCredentialsProvider integration test (real Entra and ADLS)")
class AzureCredentialsProviderIntegrationTest {

    private static final String TEST_USER = "it-user";

    private static String tenantId;
    private static String clientId;
    private static String clientSecret;
    private static String account;
    private static String container;
    private static String userOid;
    private static String username;
    private static String lookupAttribute;
    private static String readPath;
    private static String writePath;
    private static String deniedPath;
    private static Duration sasValidity;

    private static final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void loadEnv() {
        tenantId = System.getenv("AZURE_IT_TENANT_ID");
        clientId = System.getenv("AZURE_IT_CLIENT_ID");
        clientSecret = System.getenv("AZURE_IT_CLIENT_SECRET");
        account = System.getenv("AZURE_IT_STORAGE_ACCOUNT");
        container = System.getenv("AZURE_IT_CONTAINER");
        userOid = blankToNull(System.getenv("AZURE_IT_USER_OID"));
        username = blankToNull(System.getenv("AZURE_IT_USERNAME"));
        lookupAttribute = blankToNull(System.getenv("AZURE_IT_LOOKUP_ATTRIBUTE"));
        readPath = orDefault(System.getenv("AZURE_IT_READ_PATH"), "");
        writePath = blankToNull(System.getenv("AZURE_IT_WRITE_PATH"));
        deniedPath = blankToNull(System.getenv("AZURE_IT_DENIED_PATH"));
        sasValidity = parseDuration(orDefault(System.getenv("AZURE_IT_SAS_VALIDITY"), "1h"));

        log.info(
            "Azure IT config: tenant={}, client={}, account={}, container={}, userOid={}, username={}, " +
            "readPath='{}', writePath={}, deniedPath={}, validity={}",
            tenantId,
            clientId,
            account,
            container,
            userOid,
            username,
            readPath,
            writePath,
            deniedPath,
            sasValidity
        );
    }

    /*
     * Entra + user delegation key
     */

    @Test
    @DisplayName("service principal obtains a user delegation key")
    void userDelegationKey() throws Exception {
        AzureStorageClient client = new AzureStorageClient(properties(false));

        Instant now = Instant.now();
        UserDelegationKey key = client.getUserDelegationKey(now.minusSeconds(300), now.plus(Duration.ofHours(1)));

        assertThat(key.getSignedOid()).as("skoid: service principal object id").isNotBlank();
        assertThat(key.getSignedTid()).as("sktid").isNotBlank();
        assertThat(key.getSignedService()).as("sks").isEqualTo("b");
        assertThat(key.getSignedVersion()).as("skv").isNotBlank();
        assertThat(key.getValue()).as("key value").isNotBlank();
        assertThat(key.getExpiry()).isAfter(now);

        log.info("user delegation key for {} expires {}", key.getSignedOid(), key.getSignedExpiry());
    }

    /*
     * SAS from the token claim
     */

    @Test
    @DisplayName("SAS from the oid claim lists the read path")
    void sasFromTokenClaim() throws Exception {
        assumeTrue(userOid != null, "AZURE_IT_USER_OID not set");

        AzureCredentialsProvider provider = provider(false);

        //login token carrying the oid claim, as from Entra
        Jwt jwt = Jwt.withTokenValue("it-token")
            .header("alg", "none")
            .subject(TEST_USER)
            .claim("oid", userOid)
            .build();
        Credentials identity = provider.process(new JwtAuthenticationToken(jwt));
        assertThat(identity).isInstanceOf(AzureIdentity.class);
        assertThat(identity.toMap()).containsEntry("oid", userOid);

        UserAuthentication<?> auth = user(TEST_USER);
        auth.setCredentials(List.of(identity));

        AzureCredentials creds = provider.get(auth);
        assertCredentials(creds, userOid);

        HttpResponse<String> res = list(readPath, creds.getSasToken());
        assertThat(res.statusCode()).as("list '%s': %s", readPath, res.body()).isEqualTo(200);
    }

    @Test
    @DisplayName("SAS bound to the user is denied on the denied path (ACL check)")
    void deniedPath() throws Exception {
        assumeTrue(userOid != null, "AZURE_IT_USER_OID not set");
        assumeTrue(deniedPath != null, "AZURE_IT_DENIED_PATH not set");

        AzureCredentials creds = provider(false).get(userWithOid(TEST_USER, userOid));
        assertCredentials(creds, userOid);

        HttpResponse<String> res = list(deniedPath, creds.getSasToken());
        assertThat(res.statusCode()).as("list '%s': %s", deniedPath, res.body()).isEqualTo(403);
    }

    @Test
    @DisplayName("SAS bound to the user can write, read and delete in the write path")
    void writeRoundTrip() throws Exception {
        assumeTrue(userOid != null, "AZURE_IT_USER_OID not set");
        assumeTrue(writePath != null, "AZURE_IT_WRITE_PATH not set");

        AzureCredentials creds = provider(false).get(userWithOid(TEST_USER, userOid));
        assertCredentials(creds, userOid);
        String sas = creds.getSasToken();

        String path = writePath.replaceAll("/+$", "") + "/dh-it-" + UUID.randomUUID() + ".txt";
        byte[] content = ("digitalhub azure provider it " + Instant.now()).getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> create = send("PUT", path, "resource=file", sas, null);
        assertThat(create.statusCode()).as("create %s: %s", path, create.body()).isEqualTo(201);

        boolean deleted = false;
        try {
            HttpResponse<String> append = send("PATCH", path, "action=append&position=0", sas, content);
            assertThat(append.statusCode()).as("append: %s", append.body()).isEqualTo(202);

            HttpResponse<String> flush = send("PATCH", path, "action=flush&position=" + content.length, sas, null);
            assertThat(flush.statusCode()).as("flush: %s", flush.body()).isEqualTo(200);

            HttpResponse<String> read = send("GET", path, null, sas, null);
            assertThat(read.statusCode()).as("read: %s", read.body()).isEqualTo(200);
            assertThat(read.body()).isEqualTo(new String(content, StandardCharsets.UTF_8));

            HttpResponse<String> delete = send("DELETE", path, null, sas, null);
            assertThat(delete.statusCode()).as("delete: %s", delete.body()).isEqualTo(200);
            deleted = true;
        } finally {
            if (!deleted) {
                //best effort cleanup: never hide the original failure
                try {
                    log.info("cleanup {}: {}", path, send("DELETE", path, null, sas, null).statusCode());
                } catch (Exception e) {
                    log.warn("cleanup {} failed: {}", path, e.getMessage());
                }
            }
        }
    }

    /*
     * Object id lookup via Graph
     */

    @Test
    @DisplayName("Graph lookup resolves the username and the SAS lists the read path")
    void sasFromLookup() throws Exception {
        assumeTrue(username != null, "AZURE_IT_USERNAME not set");

        AzureCredentialsProvider provider = provider(true);

        String oid = provider.lookup(username);
        assertThat(oid).as("object id of %s", username).isNotNull();
        if (userOid != null) {
            assertThat(oid).isEqualToIgnoringCase(userOid);
        }

        //username-only authentication, as rebuilt for async operations
        AzureCredentials creds = provider.get(user(username));
        assertCredentials(creds, oid);

        HttpResponse<String> res = list(readPath, creds.getSasToken());
        assertThat(res.statusCode()).as("list '%s': %s", readPath, res.body()).isEqualTo(200);
    }

    @Test
    @DisplayName("Graph lookup of an unknown user gives no SAS")
    void lookupUnknownUser() throws Exception {
        assumeTrue(username != null, "AZURE_IT_USERNAME not set");

        AzureCredentialsProvider provider = provider(true);
        String unknown = "dh-it-" + UUID.randomUUID() + "@invalid.example";

        assertThat(provider.lookup(unknown)).isNull();
        assertThat(provider.get(user(unknown))).isNull();
    }

    /*
     * Helpers
     */

    private static AzureProviderProperties properties(boolean lookup) {
        AzureProviderProperties props = new AzureProviderProperties();
        props.setEnable(true);
        props.setTenantId(tenantId);
        props.setClientId(clientId);
        props.setClientSecret(clientSecret);
        props.setStorageAccount(account);
        props.setContainer(container);
        props.setSasValidity(sasValidity);
        props.getLookup().setEnable(lookup);
        props.getLookup().setAttribute(lookupAttribute);
        return props;
    }

    private static AzureCredentialsProvider provider(boolean lookup) throws Exception {
        AzureProviderProperties props = properties(lookup);
        AzureCredentialsProvider provider = new AzureCredentialsProvider(props, new AzureStorageClient(props));
        provider.afterPropertiesSet();
        return provider;
    }

    private static UserAuthentication<?> user(String name) {
        return new UserAuthentication<>(
            new TestingAuthenticationToken(name, null, "ROLE_USER"),
            name,
            List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );
    }

    private static UserAuthentication<?> userWithOid(String name, String oid) {
        UserAuthentication<?> auth = user(name);
        auth.setCredentials(List.of(AzureIdentity.builder().claim("oid").objectId(oid).build()));
        return auth;
    }

    private static void assertCredentials(AzureCredentials creds, String expectedOid) {
        assertThat(creds).as("azure credentials").isNotNull();
        assertThat(creds.getAccountName()).isEqualTo(account);
        assertThat(creds.getContainerName()).isEqualTo(container);
        assertThat(creds.getSasToken()).isNotBlank();
        assertThat(queryParam(creds.getSasToken(), "suoid")).isEqualToIgnoringCase(expectedOid);
        assertThat(queryParam(creds.getSasToken(), "sr")).isEqualTo("c");

        Instant expires = Instant.parse(creds.getExpiresOn());
        assertThat(expires).isAfter(Instant.now()).isBefore(Instant.now().plus(sasValidity).plusSeconds(60));

        //all keys exposed for env variables
        assertThat(creds.toMap()).containsOnlyKeys(
            "azure_storage_account_name",
            "azure_storage_container_name",
            "azure_storage_sas_token",
            "azure_storage_sas_expires_on"
        );
    }

    private static HttpResponse<String> list(String directory, String sas) throws Exception {
        String query = "resource=filesystem&recursive=false&maxResults=10";
        if (!directory.isBlank()) {
            query += "&directory=" + encode(directory);
        }

        return send("GET", null, query, sas, null);
    }

    private static HttpResponse<String> send(String method, String path, String query, String sas, byte[] body)
        throws Exception {
        String url =
            "https://" +
            account +
            ".dfs.core.windows.net/" +
            container +
            (path != null ? "/" + encodePath(path) : "") +
            "?" +
            (query != null ? query + "&" : "") +
            sas;

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .header("x-ms-version", AzureStorageClient.API_VERSION)
            .method(method, body != null ? BodyPublishers.ofByteArray(body) : BodyPublishers.noBody())
            .build();

        HttpResponse<String> res = http.send(request, BodyHandlers.ofString());
        log.debug("{} {} -> {}", method, path != null ? path : query, res.statusCode());
        return res;
    }

    private static String queryParam(String query, String name) {
        return Arrays.stream(query.split("&"))
            .map(p -> p.split("=", 2))
            .filter(p -> p.length == 2 && p[0].equals(name))
            .map(p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8))
            .findFirst()
            .orElse(null);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encodePath(String path) {
        return Arrays.stream(path.replaceAll("^/+", "").split("/"))
            .map(AzureCredentialsProviderIntegrationTest::encode)
            .collect(Collectors.joining("/"));
    }

    private static Duration parseDuration(String value) {
        if (value.startsWith("P") || value.startsWith("p")) {
            return Duration.parse(value);
        }
        //simple forms: 30m, 1h, 2d
        long amount = Long.parseLong(value.substring(0, value.length() - 1));
        return switch (value.charAt(value.length() - 1)) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            case 'd' -> Duration.ofDays(amount);
            default -> Duration.ofSeconds(Long.parseLong(value));
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
