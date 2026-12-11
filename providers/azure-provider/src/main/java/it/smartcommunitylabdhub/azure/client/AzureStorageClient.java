/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.client;

import com.fasterxml.jackson.databind.JsonNode;
import it.smartcommunitylabdhub.azure.config.AzureProviderProperties;
import it.smartcommunitylabdhub.azure.models.EntraTokenResponse;
import it.smartcommunitylabdhub.azure.models.UserDelegationKey;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Minimal client for Entra (client credentials), Microsoft Graph user lookup
 * and the blob service user delegation key.
 */
@Slf4j
public class AzureStorageClient {

    //storage REST version: used both for the key request and the SAS (sv)
    public static final String API_VERSION = "2020-12-06";

    private static final String LOGIN_ENDPOINT = "https://login.microsoftonline.com/";
    private static final String STORAGE_SCOPE = "https://storage.azure.com/.default";
    private static final String GRAPH_SCOPE = "https://graph.microsoft.com/.default";
    private static final String GRAPH_USERS_ENDPOINT = "https://graph.microsoft.com/v1.0/users";
    private static final Duration TOKEN_SKEW = Duration.ofMinutes(5);
    private static final String BLOB_ENDPOINT = "https://%s.blob.core.windows.net/?restype=service&comp=userdelegationkey";

    private final AzureProviderProperties properties;
    private final RestTemplate restTemplate;

    //access tokens by scope
    private final Map<String, CachedToken> tokens = new ConcurrentHashMap<>();

    public AzureStorageClient(AzureProviderProperties properties) {
        Assert.notNull(properties, "azure properties can not be null");
        this.properties = properties;

        restTemplate = new RestTemplate();
        List<HttpMessageConverter<?>> converters = List.of(
            new ByteArrayHttpMessageConverter(),
            new StringHttpMessageConverter(StandardCharsets.UTF_8),
            new FormHttpMessageConverter(),
            new MappingJackson2HttpMessageConverter()
        );
        restTemplate.setMessageConverters(converters);
    }

    /**
     * Authenticate to Entra as the Core service principal, for the given scope.
     * Tokens are cached per scope until shortly before their expiration.
     */
    public String getAccessToken(String scope) throws StoreException {
        Instant now = Instant.now();
        CachedToken cached = tokens.get(scope);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.token();
        }

        String url = LOGIN_ENDPOINT + properties.getTenantId() + "/oauth2/v2.0/token";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
        map.add("grant_type", "client_credentials");
        map.add("client_id", properties.getClientId());
        map.add("client_secret", properties.getClientSecret());
        map.add("scope", scope);

        try {
            log.debug("request access token from Entra for client {} scope {}", properties.getClientId(), scope);
            ResponseEntity<EntraTokenResponse> response = restTemplate.postForEntity(
                url,
                new HttpEntity<>(map, headers),
                EntraTokenResponse.class
            );

            EntraTokenResponse token = response.getBody();
            if (
                !response.getStatusCode().is2xxSuccessful() ||
                token == null ||
                !StringUtils.hasText(token.getAccessToken())
            ) {
                throw new StoreException("invalid token response from Entra: " + response.getStatusCode());
            }

            long expiresIn = token.getExpiresIn() != null ? token.getExpiresIn() : 0;
            if (expiresIn > TOKEN_SKEW.toSeconds()) {
                tokens.put(
                    scope,
                    new CachedToken(token.getAccessToken(), now.plusSeconds(expiresIn).minus(TOKEN_SKEW))
                );
            }

            return token.getAccessToken();
        } catch (RestClientException e) {
            throw new StoreException("error requesting token from Entra: " + e.getMessage());
        }
    }

    /**
     * Find the object id of the user whose attribute equals the given value, via Microsoft Graph.
     * Returns null when no user, or more than one, matches.
     */
    @Nullable
    public String lookupObjectId(String attribute, String value) throws StoreException {
        String accessToken = getAccessToken(GRAPH_SCOPE);

        //OData string literal: single quotes are escaped by doubling them
        String filter = attribute + " eq '" + value.replace("'", "''") + "'";
        URI uri = UriComponentsBuilder.fromUriString(GRAPH_USERS_ENDPOINT)
            .queryParam("$filter", "{filter}")
            .queryParam("$select", "id")
            .queryParam("$top", "2")
            .encode()
            .buildAndExpand(filter)
            .toUri();

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));

        try {
            log.debug("lookup object id via Graph for {} {}", attribute, value);
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                uri,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class
            );

            JsonNode body = response.getBody();
            if (!response.getStatusCode().is2xxSuccessful() || body == null || !body.path("value").isArray()) {
                throw new StoreException("invalid Graph users response: " + response.getStatusCode());
            }

            JsonNode users = body.path("value");
            if (users.size() != 1) {
                if (users.size() > 1) {
                    log.warn("ambiguous Graph lookup for {} {}: multiple users match", attribute, value);
                }
                return null;
            }

            String id = users.get(0).path("id").asText(null);
            return StringUtils.hasText(id) ? id : null;
        } catch (RestClientException e) {
            throw new StoreException("error looking up user via Graph: " + e.getMessage());
        }
    }

    /**
     * Request a user delegation key from the storage account, valid in [start, expiry] (at most 7 days)
     */
    public UserDelegationKey getUserDelegationKey(Instant start, Instant expiry) throws StoreException {
        String accessToken = getAccessToken(STORAGE_SCOPE);

        URI uri = URI.create(String.format(BLOB_ENDPOINT, properties.getStorageAccount()));

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_XML);
        headers.add("x-ms-version", API_VERSION);

        String body =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<KeyInfo>" +
            "<Start>" +
            UserDelegationSas.format(start) +
            "</Start>" +
            "<Expiry>" +
            UserDelegationSas.format(expiry) +
            "</Expiry>" +
            "</KeyInfo>";

        try {
            log.debug("request user delegation key from storage account {}", properties.getStorageAccount());
            ResponseEntity<byte[]> response = restTemplate.exchange(
                uri,
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                byte[].class
            );

            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new StoreException("invalid user delegation key response: " + response.getStatusCode());
            }

            UserDelegationKey key = parse(response.getBody());
            if (log.isTraceEnabled()) {
                log.trace("user delegation key: {}", key);
            }

            return key;
        } catch (RestClientException e) {
            throw new StoreException("error requesting user delegation key: " + e.getMessage());
        }
    }

    private static UserDelegationKey parse(byte[] xml) throws StoreException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            //no external entities or doctypes
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            Document doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));

            UserDelegationKey key = UserDelegationKey.builder()
                .signedOid(text(doc, "SignedOid"))
                .signedTid(text(doc, "SignedTid"))
                .signedStart(text(doc, "SignedStart"))
                .signedExpiry(text(doc, "SignedExpiry"))
                .signedService(text(doc, "SignedService"))
                .signedVersion(text(doc, "SignedVersion"))
                .value(text(doc, "Value"))
                .build();

            //validate expiry is parsable
            key.getExpiry();

            return key;
        } catch (ParserConfigurationException | SAXException | IOException | RuntimeException e) {
            throw new StoreException("invalid user delegation key response: " + e.getMessage());
        }
    }

    private record CachedToken(String token, Instant expiresAt) {}

    private static String text(Document doc, String tag) throws StoreException {
        NodeList nodes = doc.getElementsByTagName(tag);
        if (nodes.getLength() == 0 || !StringUtils.hasText(nodes.item(0).getTextContent())) {
            throw new StoreException("missing " + tag + " in user delegation key");
        }

        return nodes.item(0).getTextContent().trim();
    }
}
