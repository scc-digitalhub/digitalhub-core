/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package it.smartcommunitylabdhub.secrets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.Identifier;
import it.smartcommunitylabdhub.commons.audit.EntityAuditPublisher;
import it.smartcommunitylabdhub.commons.exceptions.DuplicatedEntityException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.models.secret.Secret;
import it.smartcommunitylabdhub.commons.models.specs.Spec;
import it.smartcommunitylabdhub.commons.repositories.EntityRepository;
import it.smartcommunitylabdhub.commons.services.SecretService;
import it.smartcommunitylabdhub.commons.services.SecretsProvider;
import it.smartcommunitylabdhub.commons.services.SpecRegistry;
import it.smartcommunitylabdhub.commons.services.SpecValidator;
import it.smartcommunitylabdhub.core.queries.specifications.CommonSpecification;
import it.smartcommunitylabdhub.core.repositories.SearchableEntityRepository;
import it.smartcommunitylabdhub.projects.Project;
import it.smartcommunitylabdhub.secrets.persistence.SecretEntity;
import it.smartcommunitylabdhub.secrets.specs.SecretBaseSpec;
import jakarta.transaction.Transactional;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.BindException;

@Service
@Transactional
@Slf4j
public class SecretServiceImpl implements SecretService {

    // private static final String K8S_PROVIDER = "kubernetes";
    private static final String PATH_FORMAT = "%s://%s/%s";
    private static final Pattern PATH_PATTERN = Pattern.compile("secret://([\\w-]+)");
    public static final int K8S_NAME_MAX_LENGTH = 62;

    @Autowired
    private SearchableEntityRepository<SecretEntity, Secret> entityRepository;

    @Autowired
    private EntityRepository<Project> projectService;

    @Autowired
    private SpecRegistry<Secret> specRegistry;

    @Autowired
    private SpecValidator validator;

    private Map<String, SecretsProvider> providers = new HashMap<>();

    //audit of operations on secrets: none when audit is not configured
    private EntityAuditPublisher<Secret> entityAuditPublisher;

    //content of the secrets in audit records, set by the admin: digests (default) or the whole object
    private String auditContent = AUDIT_CONTENT_DIGEST;
    private long auditMaxPayloadSize = DataSize.ofMegabytes(1).toBytes();

    @Autowired(required = false)
    public void setEntityAuditPublisher(EntityAuditPublisher<Secret> entityAuditPublisher) {
        this.entityAuditPublisher = entityAuditPublisher;
    }

    @Autowired
    public void setAuditContent(
        @Value("${audit.entity.content:" + AUDIT_CONTENT_DIGEST + "}") String content,
        @Value("${audit.queue.max-payload-size:1MB}") DataSize maxPayloadSize
    ) {
        if (!AUDIT_CONTENT_DIGEST.equals(content) && !AUDIT_CONTENT_FULL.equals(content)) {
            throw new IllegalArgumentException(
                "audit.entity.content must be " + AUDIT_CONTENT_DIGEST + " or " + AUDIT_CONTENT_FULL
            );
        }
        this.auditContent = content;
        this.auditMaxPayloadSize = maxPayloadSize.toBytes();
    }

    @Autowired(required = false)
    public void setProviders(List<SecretsProvider> providers) {
        this.providers = new HashMap<>();
        providers
            .stream()
            .forEach(p -> {
                //read identifier as key
                //TODO move to a shared registry
                Identifier id = p.getClass().getAnnotation(Identifier.class);
                if (id != null) {
                    //register
                    this.providers.put(id.value(), p);
                }
            });
    }

    @Override
    public Page<Secret> listSecrets(Pageable pageable) {
        log.debug("list secrets page {}", pageable);
        try {
            return entityRepository.list(pageable);
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public List<Secret> listSecretsByUser(@NotNull String user) {
        log.debug("list all secrets for user {}  ", user);
        try {
            return entityRepository
                .searchAll(CommonSpecification.createdByEquals(user))
                .stream()
                .collect(Collectors.toList());
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public List<Secret> listSecretsByProject(@NotNull String project) {
        log.debug("list secrets for project {}", project);
        Specification<SecretEntity> specification = Specification.allOf(CommonSpecification.projectEquals(project));
        try {
            return entityRepository.searchAll(specification).stream().collect(Collectors.toList());
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Page<Secret> listSecretsByProject(@NotNull String project, Pageable pageable) {
        log.debug("list secrets for project {}", project);
        Specification<SecretEntity> specification = Specification.allOf(CommonSpecification.projectEquals(project));
        try {
            return entityRepository.search(specification, pageable);
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Secret findSecret(@NotNull String id) {
        log.debug("find secret with id {}", String.valueOf(id));
        try {
            return entityRepository.find(id);
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Secret getSecret(@NotNull String id) throws NoSuchEntityException {
        log.debug("get secret with id {}", String.valueOf(id));

        try {
            return entityRepository.get(id);
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Secret createSecret(@NotNull Secret dto)
        throws DuplicatedEntityException, BindException, IllegalArgumentException {
        log.debug("create secret");
        try {
            //validate project
            String projectId = dto.getProject();
            if (!StringUtils.hasText(projectId) || projectService.find(projectId) == null) {
                throw new IllegalArgumentException("invalid or missing project");
            }

            //parse base
            SecretBaseSpec secretSpec = new SecretBaseSpec();
            secretSpec.configure(dto.getSpec());

            String path = secretSpec.getPath();
            if (!StringUtils.hasText(path)) {
                throw new IllegalArgumentException("invalid or missing path in spec");
            }

            //path must match
            if (!PATH_PATTERN.matcher(path).matches()) {
                throw new IllegalArgumentException("invalid or missing path in spec");
            }

            // Parse and export Spec
            Spec spec = specRegistry.createSpec(dto.getKind(), dto.getSpec());
            if (spec == null) {
                throw new IllegalArgumentException("invalid kind");
            }

            //validate
            validator.validateSpec(spec);

            //update spec as exported
            dto.setSpec(spec.toMap());

            //check if a secret with this name already exists for the project
            Optional<Secret> existingSecret = listSecretsByProject(projectId)
                .stream()
                .filter(s -> s.getName().equals(dto.getName()))
                .findFirst();
            if (existingSecret.isPresent()) {
                throw new DuplicatedEntityException(Secret.class, dto.getName());
            }

            // store in DB, do not create physically the secret
            Secret res = entityRepository.create(dto);
            audit(AUDIT_CREATE, res, AUDIT_OK, auditPayload(res, null, true));
            return res;
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Secret updateSecret(@NotNull String id, @NotNull Secret dto)
        throws NoSuchEntityException, BindException, IllegalArgumentException {
        log.debug("update secret with id {}", String.valueOf(id));
        try {
            //fetch current and merge
            Secret current = entityRepository.get(id);

            try {
                //keep spec
                dto.setSpec(current.getSpec());

                //update
                Secret res = entityRepository.update(id, dto);
                audit(AUDIT_UPDATE, res, AUDIT_OK, auditPayload(res, current, true));
                return res;
            } catch (StoreException | RuntimeException e) {
                audit(AUDIT_UPDATE, current, auditResult(e), auditPayload(current, null, false));
                throw e;
            }
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public void deleteSecret(@NotNull String id) {
        log.debug("delete secret with id {}", String.valueOf(id));
        try {
            Secret secret = findSecret(id);
            if (secret != null) {
                try {
                    //read spec and call provider
                    SecretBaseSpec secretSpec = new SecretBaseSpec();
                    secretSpec.configure(secret.getSpec());

                    String path = secretSpec.getPath();
                    String provider = secretSpec.getProvider();
                    Matcher matcher = PATH_PATTERN.matcher(path);

                    if (
                        StringUtils.hasText(path) &&
                        StringUtils.hasText(provider) &&
                        matcher.matches() &&
                        providers != null &&
                        providers.containsKey(provider)
                    ) {
                        log.debug(
                            "cascade delete secret data for secret with id {} via provider {}",
                            String.valueOf(id),
                            provider
                        );

                        String key = matcher.group(1);
                        providers
                            .get(provider)
                            .clearSecretData(getSecretPath(provider, getProjectSecretName(secret.getProject()), key));
                    }

                    //delete the secret
                    entityRepository.delete(id);
                } catch (StoreException | RuntimeException e) {
                    audit(AUDIT_DELETE, secret, auditResult(e), auditPayload(secret, null, false));
                    throw e;
                }
                audit(AUDIT_DELETE, secret, AUDIT_OK, auditPayload(secret, null, false));
            }
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public void deleteSecretsByProject(@NotNull String project) {
        log.debug("delete secrets for project {}", project);
        try {
            //delete one-by-one to clear data
            Specification<SecretEntity> specification = Specification.allOf(CommonSpecification.projectEquals(project));
            entityRepository
                .searchAll(specification)
                .stream()
                .forEach(s -> deleteSecret(s.getName()));
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    /*
     * Secret data (via provider)
     */

    @Override
    public Map.Entry<String, String> getSecretData(@NotNull String id) {
        log.debug("read secret data with id {}", String.valueOf(id));
        try {
            Secret secret = getSecret(id);
            //read spec and call provider
            SecretBaseSpec secretSpec = new SecretBaseSpec();
            secretSpec.configure(secret.getSpec());

            String path = secretSpec.getPath();
            String provider = secretSpec.getProvider();
            Matcher matcher = PATH_PATTERN.matcher(path);

            if (
                StringUtils.hasText(path) &&
                StringUtils.hasText(provider) &&
                matcher.matches() &&
                providers != null &&
                providers.containsKey(provider)
            ) {
                log.debug("read secret data for secret with id {} via provider {}", String.valueOf(id), provider);

                String key = matcher.group(1);
                String value = providers
                    .get(provider)
                    .readSecretData(getSecretPath(provider, getProjectSecretName(secret.getProject()), key));

                //only successful reads: failures are operational, logged
                audit(AUDIT_SECRET_READ, secret, AUDIT_OK, auditDataPayload(secret, provider));

                return Map.entry(key, value);
            }

            throw new StoreException("invalid or unavailable provider");
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public void storeSecretData(@NotNull String id, @NotNull String value) {
        log.debug("store secret data with id {}", String.valueOf(id));
        try {
            Secret secret = getSecret(id);
            //read spec and call provider
            SecretBaseSpec secretSpec = new SecretBaseSpec();
            secretSpec.configure(secret.getSpec());

            String path = secretSpec.getPath();
            String provider = secretSpec.getProvider();
            Matcher matcher = PATH_PATTERN.matcher(path);

            if (
                StringUtils.hasText(path) &&
                StringUtils.hasText(provider) &&
                matcher.matches() &&
                providers != null &&
                providers.containsKey(provider)
            ) {
                log.debug("store secret data for secret with id {} via provider {}", String.valueOf(id), provider);

                String key = matcher.group(1);
                providers
                    .get(provider)
                    .writeSecretData(getSecretPath(provider, getProjectSecretName(secret.getProject()), key), value);

                //only successful writes: failures are operational, logged
                audit(AUDIT_SECRET_WRITE, secret, AUDIT_OK, auditDataPayload(secret, provider));
            } else {
                throw new StoreException("invalid or unavailable provider");
            }
        } catch (StoreException e) {
            log.error("store error: {}", e.getMessage());
            throw new SystemException(e.getMessage());
        }
    }

    @Override
    public Map<String, String> getSecretData(@NotNull String project, @NotNull Set<String> names) {
        if (names == null || names.isEmpty()) return Collections.emptyMap();

        if (providers == null || providers.isEmpty()) {
            return Collections.emptyMap();
        }

        //fetch requested secrets
        List<Secret> secrets = listSecretsByProject(project)
            .stream()
            .filter(s -> names.contains(s.getName()))
            .collect(Collectors.toList());

        //unseal project secret data via provider
        return secrets
            .stream()
            .map(s -> getSecretData(s.getId()))
            .collect(Collectors.toMap(Entry::getKey, Entry::getValue));
    }

    @Override
    public void storeSecretData(@NotNull String project, @NotNull Map<String, String> values) {
        if (values == null || values.isEmpty()) return;

        if (providers == null || providers.isEmpty()) {
            return;
        }

        //fetch requested secrets
        List<Secret> secrets = listSecretsByProject(project)
            .stream()
            .filter(s -> values.containsKey(s.getName()))
            .collect(Collectors.toList());

        //we expect all secrets to exists *before* settings
        List<String> found = secrets
            .stream()
            .map(s -> s.getName())
            .toList();
        List<String> invalid = values
            .keySet()
            .stream()
            .filter(k -> !found.contains(k))
            .toList();

        if (!invalid.isEmpty()) {
            throw new IllegalArgumentException("missing secrets for " + String.join(",", invalid));
        }

        //store project secret data via provider
        secrets.stream().forEach(s -> storeSecretData(s.getId(), values.get(s.getName())));
    }

    // /**
    //  * Group secrets by secret name as stored in provider. Only Kubernetes provider is supported at this moment.
    //  */
    // @Override
    // public Map<String, Set<String>> groupSecrets(String project, Collection<String> secrets) {
    //     Map<String, Set<String>> result = new HashMap<>();
    //     if (secrets != null && !secrets.isEmpty()) {
    //         listSecretsByProject(project)
    //             .stream()
    //             .filter(s -> secrets.contains(s.getName()))
    //             .forEach(secret -> {
    //                 String path = (String) secret.getSpec().get("path");
    //                 Matcher matcher = PATH_PATTERN.matcher(path);
    //                 if (matcher.matches()) {
    //                     String provider = matcher.group(1);
    //                     String secretName = matcher.group(2);
    //                     String key = matcher.group(3);
    //                     if (K8S_PROVIDER.equals(provider)) {
    //                         if (!result.containsKey(secretName)) {
    //                             result.put(secretName, new HashSet<>());
    //                         }
    //                         result.get(secretName).add(key);
    //                     }
    //                 }
    //             });
    //     }
    //     return result.isEmpty() ? Map.of() : result;
    // }

    /*
     * Audit: same events and payloads as the entity services (see BaseEntityServiceImpl), plus reads and writes of
     * the values, never the values themselves
     */
    public static final String AUDIT_CREATE = "entity.create";
    public static final String AUDIT_UPDATE = "entity.update";
    public static final String AUDIT_DELETE = "entity.delete";
    public static final String AUDIT_SECRET_READ = "secret.read";
    public static final String AUDIT_SECRET_WRITE = "secret.write";
    public static final String AUDIT_OK = "ok";
    public static final String AUDIT_CONTENT_DIGEST = "digest";
    public static final String AUDIT_CONTENT_FULL = "full";

    //digests: CBOR with map keys sorted, so equal content gives equal digests
    private static final ObjectMapper AUDIT_DIGEST_MAPPER = JacksonMapper.CBOR_OBJECT_MAPPER.copy()
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    //room in the payload for the other fields of a full record
    private static final int AUDIT_PAYLOAD_MARGIN = 4096;

    private void audit(String type, @Nullable Secret dto, String result, LinkedHashMap<String, Serializable> payload) {
        if (entityAuditPublisher != null && dto != null) {
            //never throws
            entityAuditPublisher.publish(type, dto, result, payload);
        }
    }

    /**
     * Outcome of a failed operation: the exception class only, messages may hold names and values
     */
    private static String auditResult(Throwable e) {
        boolean rejected =
            e instanceof IllegalArgumentException ||
            e instanceof BindException ||
            e instanceof DuplicatedEntityException ||
            e instanceof NoSuchEntityException;
        return (rejected ? "rejected: " : "error: ") + e.getClass().getSimpleName();
    }

    /**
     * Name and provider of a secret whose value was read or written
     */
    private static LinkedHashMap<String, Serializable> auditDataPayload(@NotNull Secret dto, String provider) {
        LinkedHashMap<String, Serializable> payload = new LinkedHashMap<>();
        payload.put("name", dto.getName());
        payload.put("provider", provider);
        return payload;
    }

    /**
     * Name and state, with the content when asked: the whole object (full, as CBOR) or the digests of metadata,
     * spec and status (after, and before for updates). A full payload past the size limit is recorded as digests.
     */
    private LinkedHashMap<String, Serializable> auditPayload(
        @NotNull Secret dto,
        @Nullable Secret before,
        boolean content
    ) {
        LinkedHashMap<String, Serializable> payload = new LinkedHashMap<>();
        payload.put("name", dto.getName());
        payload.put("state", StatusFieldAccessor.with(dto.getStatus()).getState());
        if (!content) {
            return payload;
        }

        try {
            if (AUDIT_CONTENT_FULL.equals(auditContent)) {
                String entity = Base64.getEncoder().encodeToString(JacksonMapper.CBOR_OBJECT_MAPPER.writeValueAsBytes(dto));
                if (entity.length() + AUDIT_PAYLOAD_MARGIN <= auditMaxPayloadSize) {
                    payload.put("content", AUDIT_CONTENT_FULL);
                    payload.put("entity", entity);
                    return payload;
                }
                log.warn("audit content of secret {} too large, recorded as digests", dto.getId());
            }

            payload.put("content", AUDIT_CONTENT_DIGEST);
            if (before != null) {
                LinkedHashMap<String, Serializable> digests = new LinkedHashMap<>();
                digests.put("before", auditDigests(before));
                digests.put("after", auditDigests(dto));
                payload.put("digests", digests);
            } else {
                payload.put("digests", auditDigests(dto));
            }
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            //no content rather than no record
            log.error("audit content of secret {} not serialized: {}", dto.getId(), e.getMessage());
            payload.remove("content");
        }
        return payload;
    }

    private static LinkedHashMap<String, Serializable> auditDigests(Secret dto)
        throws JsonProcessingException, NoSuchAlgorithmException {
        LinkedHashMap<String, Serializable> digests = new LinkedHashMap<>();
        digests.put("metadata", auditDigest(dto.getMetadata()));
        digests.put("spec", auditDigest(dto.getSpec()));
        digests.put("status", auditDigest(dto.getStatus()));
        return digests;
    }

    private static String auditDigest(@Nullable Map<String, Serializable> map)
        throws JsonProcessingException, NoSuchAlgorithmException {
        byte[] bytes = AUDIT_DIGEST_MAPPER.writeValueAsBytes(map != null ? map : Map.of());
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private String getProjectSecretName(String project) {
        //use only allowed chars in k8s resource names!
        String name = project.toLowerCase().replaceAll("[^a-z0-9-]+", "");
        String value = "proj-secrets-" + name;

        if (value.length() > K8S_NAME_MAX_LENGTH) {
            log.error("Name exceeds max length: {} ({})", String.valueOf(value.length()), value);

            throw new IllegalArgumentException(
                "Name exceeds max length: " + String.valueOf(value.length()) + "(" + value + ")"
            );
        }

        return value;
    }

    private String getSecretPath(String provider, String secret, String key) {
        return String.format(PATH_FORMAT, provider, secret, key);
    }
}
