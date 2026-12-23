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

package it.smartcommunitylabdhub.core.services;

import it.smartcommunitylabdhub.commons.audit.EntityAuditPublisher;
import it.smartcommunitylabdhub.commons.Fields;
import it.smartcommunitylabdhub.commons.accessors.fields.KeyAccessor;
import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.DuplicatedEntityException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.metadata.MetadataDTO;
import it.smartcommunitylabdhub.commons.models.metadata.VersioningMetadata;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import it.smartcommunitylabdhub.commons.models.specs.Spec;
import it.smartcommunitylabdhub.commons.models.specs.SpecDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.commons.services.SpecRegistry;
import it.smartcommunitylabdhub.commons.services.SpecValidator;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.commons.utils.KeyUtils;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.core.events.EntityOperationsListener;
import it.smartcommunitylabdhub.core.persistence.AbstractEntity;
import it.smartcommunitylabdhub.core.persistence.AbstractEntity_;
import it.smartcommunitylabdhub.core.persistence.BaseEntity;
import it.smartcommunitylabdhub.core.persistence.SpecEntity;
import it.smartcommunitylabdhub.core.persistence.StatusEntity;
import it.smartcommunitylabdhub.core.queries.filters.AbstractEntityFilter;
import it.smartcommunitylabdhub.core.queries.filters.AbstractEntityFilterConverter;
import it.smartcommunitylabdhub.core.queries.specifications.CommonSpecification;
import it.smartcommunitylabdhub.core.repositories.SearchableEntityRepository;
import it.smartcommunitylabdhub.authorization.owner.OwnerContextManager;
import it.smartcommunitylabdhub.events.EntityAction;
import it.smartcommunitylabdhub.events.EntityOperation;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockManager;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockManager.EntityLock;
import it.smartcommunitylabdhub.lifecycle.locks.LocalEntityLockManager;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ResolvableType;
import org.springframework.core.ResolvableTypeProvider;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.ExampleMatcher;
import org.springframework.data.domain.ExampleMatcher.GenericPropertyMatcher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.lang.Nullable;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.BindException;

/*
 * Entity service for DTOs with SPEC + STATUS, optional lifecycle management included.
 * If tools available, specs are parsed and validated.
 * Supports search via filters.
 */
@Slf4j
public abstract class BaseEntityServiceImpl<
    D extends BaseDTO & SpecDTO & StatusDTO,
    E extends BaseEntity & SpecEntity & StatusEntity
> implements EntityService<D>, EntityOperationsListener<D>, ResolvableTypeProvider, InitializingBean {

    public static final int PAGE_MAX_SIZE = 1000;
    public static final int DEFAULT_TIMEOUT = 30;
    protected final Class<D> type;
    protected final Class<E> clazz;

    protected SearchableEntityRepository<E, D> repository;

    protected EntityFinalizer<D> finalizer;
    protected SpecRegistry<D> specRegistry;
    protected SpecValidator validator;
    protected LifecycleManager<D> lifecycleManager;
    protected Converter<SearchFilter<D>, SearchFilter<E>> filterConverter;

    protected StringKeyGenerator nameGenerator = () -> UUID.randomUUID().toString().replace("-", "");


    protected OwnerContextManager ownerContextManager;

    //audit of operations on objects of this type: none when audit is not configured
    protected EntityAuditPublisher<D> entityAuditPublisher;

    //content of the objects in audit records, set by the admin: digests (default) or the whole object
    public static final String AUDIT_CONTENT_DIGEST = "digest";
    public static final String AUDIT_CONTENT_FULL = "full";

    //digests: CBOR with map keys sorted, so equal content gives equal digests
    private static final ObjectMapper AUDIT_DIGEST_MAPPER = JacksonMapper.CBOR_OBJECT_MAPPER.copy()
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    //room in the payload for the other fields of a full record
    private static final int AUDIT_PAYLOAD_MARGIN = 4096;

    protected String auditContent = AUDIT_CONTENT_DIGEST;
    protected long auditMaxPayloadSize = DataSize.ofMegabytes(1).toBytes();

    //per-object turns, shared with lifecycle managers and repositories
    protected EntityLockManager lockManager = LocalEntityLockManager.shared();

    @SuppressWarnings("unchecked")
    protected BaseEntityServiceImpl() {
        // resolve generics type via subclass trick
        Type t = ((ParameterizedType) this.getClass().getGenericSuperclass()).getActualTypeArguments()[0];
        this.type = (Class<D>) t;
        Type t2 = ((ParameterizedType) this.getClass().getGenericSuperclass()).getActualTypeArguments()[1];
        this.clazz = (Class<E>) t2;
    }

    @SuppressWarnings("unchecked")
    protected BaseEntityServiceImpl(SearchableEntityRepository<E, D> repository) {
        Assert.notNull(repository, "repository can not be null");
        this.repository = repository;

        // resolve generics type via subclass trick
        Type t = ((ParameterizedType) this.getClass().getGenericSuperclass()).getActualTypeArguments()[0];
        this.type = (Class<D>) t;
        Type t2 = ((ParameterizedType) this.getClass().getGenericSuperclass()).getActualTypeArguments()[1];
        this.clazz = (Class<E>) t2;
    }

    @Autowired
    public void setRepository(SearchableEntityRepository<E, D> repository) {
        this.repository = repository;
    }

    @Autowired(required = false)
    public void setFinalizer(EntityFinalizer<D> finalizer) {
        this.finalizer = finalizer;
    }

    @Autowired(required = false)
    public void setSpecRegistry(SpecRegistry<D> specRegistry) {
        this.specRegistry = specRegistry;
    }

    @Autowired(required = false)
    public void setValidator(SpecValidator validator) {
        this.validator = validator;
    }

    @Autowired(required = false)
    public void setLifecycleManager(LifecycleManager<D> lifecycleManager) {
        this.lifecycleManager = lifecycleManager;
    }

    @Autowired(required = false)
    public void setFilterConverter(Converter<SearchFilter<D>, SearchFilter<E>> filterConverter) {
        if (filterConverter != null) {
            this.filterConverter = filterConverter;
        }
    }

    @Autowired(required = false)
    @Qualifier("namesGenerator")
    public void setNameGenerator(StringKeyGenerator nameGenerator) {
        this.nameGenerator = nameGenerator;
    }


    @Autowired(required = false)
    public void setEntityAuditPublisher(EntityAuditPublisher<D> entityAuditPublisher) {
        this.entityAuditPublisher = entityAuditPublisher;
    }

    @Autowired
    public void setAuditContent(
        @Value("${audit.entity.content:" + AUDIT_CONTENT_DIGEST + "}") String content,
        @Value("${audit.queue.max-payload-size:1MB}") DataSize maxPayloadSize
    ) {
        Assert.isTrue(
            AUDIT_CONTENT_DIGEST.equals(content) || AUDIT_CONTENT_FULL.equals(content),
            "audit.entity.content must be " + AUDIT_CONTENT_DIGEST + " or " + AUDIT_CONTENT_FULL
        );
        this.auditContent = content;
        this.auditMaxPayloadSize = maxPayloadSize.toBytes();
    }

    @Autowired(required = false)
    public void setOwnerContextManager(OwnerContextManager ownerContextManager) {
        this.ownerContextManager = ownerContextManager;
    }

    @Autowired(required = false)
    public void setLockManager(EntityLockManager lockManager) {
        if (lockManager != null) {
            this.lockManager = lockManager;
        }
    }

    /**
     * Acquire the turn for an object: operations on the same object run one at a time
     */
    protected EntityLock acquire(@NotNull String id) {
        return lockManager.acquire(type, id);
    }

    /**
     * Operations on existing objects are performed on behalf of their owner
     */
    protected OwnerContextManager.Scope asOwner(D dto) {
        return ownerContextManager != null && dto != null
            ? ownerContextManager.asOwner(dto.getUser())
            : OwnerContextManager.Scope.noop();
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.notNull(repository, "repository can not be null");
        if (filterConverter == null) {
            filterConverter = new AbstractEntityFilterConverter<>(type, clazz) {};
        }
    }

    @Override
    public String toString() {
        return String.format("%s[type=%s]", this.getClass().getSimpleName(), type);
    }

    protected EntityFinalizer<D> getFinalizer() {
        return finalizer;
    }

    protected SpecRegistry<D> getSpecRegistry() {
        return specRegistry;
    }

    protected SpecValidator getValidator() {
        return validator;
    }

    protected LifecycleManager<D> getLifecycleManager() {
        return lifecycleManager;
    }

    protected Converter<SearchFilter<D>, SearchFilter<E>> getFilterConverter() {
        return filterConverter;
    }

    public ResolvableType getResolvableType() {
        return ResolvableType.forClass(type);
    }

    /*
     * Operations
     */
    public void receive(EntityOperation<D> operation) {
        log.debug("receive event for {}", operation.getAction());

        D dto = operation.getDto();
        if (log.isTraceEnabled()) {
            log.trace("{}: {}", clazz.getSimpleName(), String.valueOf(dto));
        }

        if (dto == null) {
            return;
        }

        // handle action locally
        EntityAction action = operation.getAction();
        try {
            log.debug("perform action {} on id {}", action, dto.getId());
            switch (operation.getAction()) {
                case EntityAction.CREATE:
                    //create via service
                    create(dto);
                    break;
                case EntityAction.UPDATE:
                    //update via service
                    update(dto.getId(), dto);
                    break;
                case EntityAction.DELETE:
                    //delete
                    delete(dto.getId());
                    break;
                default:
                    //no-op
                    break;
            }
        } catch (StoreException | IllegalArgumentException | BindException | DuplicatedEntityException e) {
            log.error("error handling event for {} {}: {}", clazz.getSimpleName(), action, e.getMessage());
        }
    }

    /*
     * Service
     */
    @Override
    public Class<D> getType() {
        return type;
    }

    @Override
    public D create(@NotNull D dto)
        throws IllegalArgumentException, BindException, DuplicatedEntityException, StoreException {
        log.debug("create with id {}", String.valueOf(dto.getId()));
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", dto);
        }

        //validate project
        String projectId = dto.getProject();
        if (!StringUtils.hasText(projectId)) {
            throw new IllegalArgumentException("invalid or missing project");
        }

        //check for colliding names in the same project
        //NOTE: we can check for name collisions only for entities that extend AbstractEntity and match the layout
        if (dto.getName() != null && AbstractEntity.class.isAssignableFrom(clazz)) {
            String key = KeyUtils.encode(dto.getName());

            Collection<NameAndKind> existing = Collections.emptySet();

            try {
                // try specification-based search first, more efficient
                // NOTE: encoded keys are lowercase, match names case-insensitively;
                // the pattern may over-match, collisions are evaluated on encoded keys below
                String likePattern = key.replaceAll("%[0-9A-Fa-f]{2}", "%").replace("__", "%");

                existing = repository
                    .searchAll(
                        (root, query, cb) -> {
                            query.distinct(true);
                            return cb.and(
                                cb.equal(root.get(AbstractEntity_.PROJECT), projectId),
                                cb.like(cb.lower(root.<String>get("name")), likePattern)
                            );
                        },
                        NameAndKind.class
                    )
                    .stream()
                    .collect(Collectors.toSet());
            } catch (UnsupportedOperationException | IllegalArgumentException e) {
                //fallback to example-based search
                //workaround to implement a projection for NameOnly on baseJpa
                Map<String, Serializable> probeData = Map.of(AbstractEntity_.PROJECT, projectId);

                E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
                Example<E> example = Example.of(probe);

                existing = repository.searchAll(example, NameAndKind.class).stream().collect(Collectors.toSet());
            }

            //check for existing entities with the same encoded name but different actual name
            boolean collision = existing
                .stream()
                .anyMatch(n -> !dto.getName().equals(n.getName()) && key.equals(KeyUtils.encode(n.getName())));

            if (collision) {
                throw new DuplicatedEntityException(type, dto.getName());
            }

            //sanity check: same name must have same kind
            boolean kindMismatch = existing
                .stream()
                .anyMatch(n -> dto.getName().equals(n.getName()) && !Objects.equals(dto.getKind(), n.getKind()));
            if (kindMismatch) {
                throw new IllegalArgumentException("name already exists with different kind");
            }
        }

        if (getSpecRegistry() != null) {
            // Parse and export Spec
            Spec spec = getSpecRegistry().createSpec(dto.getKind(), dto.getSpec());
            if (spec == null) {
                throw new IllegalArgumentException("invalid kind");
            }

            if (getValidator() != null) {
                //validate spec
                getValidator().validateSpec(spec);
            }

            //update spec as exported
            dto.setSpec(spec.toMap());
        }

        //check version name in metadata if supported
        if (dto instanceof MetadataDTO && nameGenerator != null) {
            MetadataDTO metaDto = (MetadataDTO) dto;
            Map<String, Serializable> meta = metaDto.getMetadata() != null ? metaDto.getMetadata() : Map.of();
            VersioningMetadata versioning = VersioningMetadata.from(meta);

            if (
                !StringUtils.hasText(versioning.getVersion()) ||
                (dto.getId() != null && dto.getId().equals(versioning.getVersion()))
            ) {
                String version = nameGenerator.generateKey();
                log.trace("autogenerated version name {}", version);
                versioning.setVersion(version);
                metaDto.setMetadata(MapUtils.mergeMultipleMaps(meta, versioning.toMap()));
            }
        }

        //on create status is *always* CREATED
        //keep the user provided and move via lifecycle if needed
        StatusFieldAccessor status = StatusFieldAccessor.with(dto.getStatus());
        String curState = "CREATED";
        String nextState = status.getState() == null ? "CREATED" : status.getState();

        if (getLifecycleManager() == null) {
            //no lifecycle action, use next state
            curState = nextState;
        }

        dto.setStatus(MapUtils.mergeMultipleMaps(dto.getStatus(), Map.of(Fields.STATE, curState)));

        //save
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", dto);
        }

        //persist
        D res = repository.create(dto);
        if (log.isTraceEnabled()) {
            log.trace("res: {}", res);
        }

        if (getLifecycleManager() != null && !nextState.equals(curState)) {
            //walk to the requested state within the turn of the new object:
            //the lifecycle trusts the dto we just persisted
            try (EntityLock lock = acquire(res.getId())) {
                res = getLifecycleManager().handle(res, nextState);
            } catch (RuntimeException e) {
                //created, not moved to the requested state: the object exists, with the state it has (the caller
                //gets the error)
                audit(AUDIT_CREATE, res, AUDIT_OK, auditPayload(res, null, true));
                throw e;
            }
        }

        //only created objects are recorded: a failed create has nothing to target
        audit(AUDIT_CREATE, res, AUDIT_OK, auditPayload(res, null, true));
        return res;
    }

    @Override
    public D update(@NotNull String id, @NotNull D dto) throws NoSuchEntityException, StoreException {
        return update(id, dto, false);
    }

    @Override
    public D update(@NotNull String id, @NotNull D dto, boolean forceUpdate)
        throws NoSuchEntityException, StoreException {
        return update(id, dto, forceUpdate, false);
    }

    @Override
    public D update(@NotNull String id, @NotNull D dto, boolean forceUpdate, boolean merge)
        throws NoSuchEntityException, StoreException {
        log.debug("update with id {}", String.valueOf(id));
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", dto);
        }

        //id is the one provided by the caller: the dto can not target a different entity
        if (dto.getId() == null) {
            dto.setId(id);
        } else if (!id.equals(dto.getId())) {
            throw new IllegalArgumentException("id mismatch");
        }

        //resolve owner (immutable)
        D stored = repository.get(id);
        if (stored == null) {
            throw new StoreException("Invalid or broken entity in store");
        }

        //perform on behalf of the owner, inside the turn: read -> compute -> write
        try (OwnerContextManager.Scope scope = asOwner(stored); EntityLock lock = acquire(id)) {
            //read the current version within the turn
            D current = repository.get(id);
            D res;
            try {
                res = doUpdate(id, dto, current, forceUpdate, merge);
            } catch (StoreException | RuntimeException e) {
                audit(AUDIT_UPDATE, current, auditResult(e), auditPayload(current, null, false));
                throw e;
            }

            audit(AUDIT_UPDATE, res, AUDIT_OK, auditPayload(res, current, true));
            return res;
        }
    }

    protected D doUpdate(@NotNull String id, @NotNull D dto, @NotNull D current, boolean forceUpdate, boolean merge)
        throws NoSuchEntityException, StoreException {
        boolean specProvided =
            dto.getSpec() != null && (!merge || !dto.getSpec().isEmpty() || current.getSpec() == null);
        if (merge) {
            if (dto instanceof MetadataDTO metadata && current instanceof MetadataDTO currentMetadata) {
                metadata.setMetadata(
                    metadata.getMetadata() == null
                        ? currentMetadata.getMetadata()
                        : MapUtils.applyMergePatch(
                              currentMetadata.getMetadata() != null ? currentMetadata.getMetadata() : Map.of(),
                              metadata.getMetadata()
                          )
                );
            }
            dto.setStatus(
                dto.getStatus() == null
                    ? current.getStatus()
                    : MapUtils.applyMergePatch(
                          current.getStatus() != null ? current.getStatus() : Map.of(),
                          dto.getStatus()
                      )
            );
            if (forceUpdate && specProvided) {
                dto.setSpec(
                    MapUtils.applyMergePatch(current.getSpec() != null ? current.getSpec() : Map.of(), dto.getSpec())
                );
            } else if (forceUpdate) {
                dto.setSpec(current.getSpec());
            }
        }

        //we assume that missing status means CREATED
        StatusFieldAccessor curStatus = StatusFieldAccessor.with(current.getStatus());
        String curState = curStatus.getState() == null ? "CREATED" : curStatus.getState();

        StatusFieldAccessor nextStatus = StatusFieldAccessor.with(dto.getStatus());
        //missing state means keep the current one: only the FSM changes state
        String nextState = nextStatus.getState() == null ? curState : nextStatus.getState();

        if (getLifecycleManager() == null) {
            //no lifecycle action, use next state
            curState = nextState;
        }

        //keep current state for update, we evaluate later
        dto.setStatus(MapUtils.mergeMultipleMaps(dto.getStatus(), Map.of(Fields.STATE, curState)));

        if (!forceUpdate) {
            //spec is not modifiable: enforce current
            dto.setSpec(current.getSpec());
        } else if (!merge || specProvided) {
            //validate spec if changed
            //TODO diff check to avoid reparsing on same spec
            if (getSpecRegistry() != null) {
                // Parse and export Spec
                // NOTE: kind is not modifiable, validate against the stored one
                Spec spec = getSpecRegistry().createSpec(current.getKind(), dto.getSpec());
                if (spec == null) {
                    throw new IllegalArgumentException("invalid kind");
                }

                if (getValidator() != null) {
                    //validate spec
                    getValidator().validateSpec(spec);
                }

                //update spec as exported
                dto.setSpec(spec.toMap());
            }
        }

        if (!curState.equals(nextState) && getLifecycleManager() != null) {
            //move to next state
            log.debug("state change update from {} to {}, handle via lifecycle", curState, nextState);

            //update via lifecycle transition
            D res = getLifecycleManager().handle(dto, nextState);
            if (log.isTraceEnabled()) {
                log.trace("res: {}", res);
            }

            return res;
        } else {
            //keep same state
            log.debug("same state update {}, handle via store", curState);

            //direct update
            if (log.isTraceEnabled()) {
                log.trace("dto: {}", dto);
            }

            //persist
            D res = repository.update(id, dto);
            if (log.isTraceEnabled()) {
                log.trace("res: {}", res);
            }

            return res;
        }
    }

    @Override
    public D delete(@NotNull String id) throws StoreException {
        log.debug("delete with id {}", id);

        //resolve owner (immutable)
        D stored = repository.find(id);
        if (stored == null) {
            return null;
        }

        //perform on behalf of the owner
        try (OwnerContextManager.Scope scope = asOwner(stored)) {
            if (getLifecycleManager() == null) {
                //not fully managed: finalize first, best effort, outside the turn (it acts on other objects)
                finalize(stored);
            }

            //inside the turn
            try (EntityLock lock = acquire(id)) {
                //read the current version within the turn
                D current = repository.find(id);
                if (current == null) {
                    return null;
                }

                D res;
                try {
                    res = doDelete(id, current);
                } catch (StoreException | RuntimeException e) {
                    audit(AUDIT_DELETE, current, auditResult(e), auditPayload(current, null, false));
                    throw e;
                }

                //gone, or on its way (DELETING) via the lifecycle
                LinkedHashMap<String, Serializable> payload = auditPayload(res != null ? res : current, null, false);
                if (res == null) {
                    payload.put("state", "DELETED");
                }
                audit(AUDIT_DELETE, current, AUDIT_OK, payload);
                return res;
            }
        }
    }

    protected D doDelete(@NotNull String id, @NotNull D e) throws StoreException {
        //we assume that missing status means CREATED
        StatusFieldAccessor curStatus = StatusFieldAccessor.with(e.getStatus());
        String curState = curStatus.getState() == null ? "CREATED" : curStatus.getState();

        if (getLifecycleManager() != null && !"DELETED".equals(curState)) {
            //delegate to lifecycle manager: finalization is part of the lifecycle, run by the
            //effects of the DELETING step
            log.debug("handle delete via lifecycle manager for {}", id);
            return lifecycleManager.perform(e, "DELETE", null, (D dto, Serializable out) -> {
                //after the detached effects, within the turn: conclude the delete
                if ("DELETING".equals(StatusFieldAccessor.with(dto.getStatus()).getState())) {
                    lifecycleManager.handle(dto, "DELETED");
                }
            });
        }

        //no lifecycle manager (already finalized) or already completed, just delete
        log.debug("no lifecycle manager, delete directly");
        repository.delete(id);

        return null;
    }

    /*
     * Audit
     */
    public static final String AUDIT_CREATE = "entity.create";
    public static final String AUDIT_UPDATE = "entity.update";
    public static final String AUDIT_DELETE = "entity.delete";
    public static final String AUDIT_OK = "ok";

    protected void audit(String type, @Nullable D dto, String result, LinkedHashMap<String, Serializable> payload) {
        if (entityAuditPublisher != null && dto != null) {
            //never throws
            entityAuditPublisher.publish(type, dto, result, payload);
        }
    }

    /**
     * Outcome of a failed operation: the exception class only, messages may hold names and values
     */
    public static String auditResult(Throwable e) {
        boolean rejected =
            e instanceof IllegalArgumentException ||
            e instanceof BindException ||
            e instanceof DuplicatedEntityException ||
            e instanceof NoSuchEntityException ||
            e instanceof InvalidTransitionException;
        return (rejected ? "rejected: " : "error: ") + e.getClass().getSimpleName();
    }

    /**
     * Name and state, with the content when asked: the whole object (full, as CBOR) or the digests of metadata,
     * spec and status (after, and before for updates). A full payload past the size limit is recorded as digests.
     */
    protected LinkedHashMap<String, Serializable> auditPayload(@NotNull D dto, @Nullable D before, boolean content) {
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
                log.warn("audit content of {} {} too large, recorded as digests", clazz.getSimpleName(), dto.getId());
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
            log.error("audit content of {} {} not serialized: {}", clazz.getSimpleName(), dto.getId(), e.getMessage());
            payload.remove("content");
        }
        return payload;
    }

    private LinkedHashMap<String, Serializable> auditDigests(D dto)
        throws JsonProcessingException, NoSuchAlgorithmException {
        LinkedHashMap<String, Serializable> digests = new LinkedHashMap<>();
        digests.put("metadata", auditDigest(dto instanceof MetadataDTO m ? m.getMetadata() : null));
        digests.put("spec", auditDigest(dto.getSpec()));
        digests.put("status", auditDigest(dto.getStatus()));
        return digests;
    }

    private static String auditDigest(@Nullable Map<String, Serializable> map)
        throws JsonProcessingException, NoSuchAlgorithmException {
        byte[] bytes = AUDIT_DIGEST_MAPPER.writeValueAsBytes(map != null ? map : Map.of());
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /**
     * Finalize an object without lifecycle via the finalizer, inline: best effort, failures logged
     */
    protected void finalize(@NotNull D dto) {
        if (getFinalizer() == null) {
            return;
        }

        try {
            getFinalizer().finalize(dto);
        } catch (StoreException | RuntimeException e) {
            log.error("error finalizing {}: {}", dto.getId(), e.getMessage());
        }
    }

    @Override
    public D find(@NotNull String id) throws StoreException {
        log.debug("find with id {}", id);

        D res = repository.find(id);
        if (log.isTraceEnabled()) {
            log.trace("res: {}", res);
        }

        if (res == null) {
            return null;
        }

        return res;
    }

    @Override
    public D get(@NotNull String id) throws NoSuchEntityException, StoreException {
        log.debug("get with id {}", id);

        D res = repository.get(id);
        if (log.isTraceEnabled()) {
            log.trace("res: {}", res);
        }

        return res;
    }

    @Override
    public Page<D> list(Pageable pageable) throws StoreException {
        log.debug("list with page {}", pageable);

        if (pageable.getPageSize() > PAGE_MAX_SIZE) {
            throw new IllegalArgumentException("max page size exceeded");
        }

        return repository.list(pageable);
    }

    @Override
    public List<D> listAll() throws StoreException {
        log.debug("list all");

        return repository.listAll();
    }

    @Override
    public void deleteAll() throws StoreException {
        log.debug("delete all");
        deleteMatching(null);
    }

    @Override
    public void deleteByUser(@NotNull String user) throws StoreException {
        log.debug("delete all by user {}", user);
        deleteMatching(CommonSpecification.createdByEquals(user));
    }

    @Override
    public void deleteByProject(@NotNull String project) throws StoreException {
        log.debug("delete all by project {}", project);
        deleteMatching(CommonSpecification.projectEquals(project));
    }

    @Override
    public void deleteByKind(@NotNull String kind) throws StoreException {
        log.debug("delete all by kind {}", kind);
        deleteMatching(CommonSpecification.kindEquals(kind));
    }

    /**
     * Delete all matching objects ONE BY ONE, each one through the same path as a single delete:
     * no orphans. A failure does not stop the others.
     */
    protected void deleteMatching(@Nullable Specification<E> spec) throws StoreException {
        List<D> list = spec != null ? repository.searchAll(spec) : repository.listAll();
        log.debug("delete {} entities", list.size());

        long count = 0;
        for (D e : list) {
            try {
                delete(e.getId());
                count++;
            } catch (StoreException | RuntimeException ex) {
                log.error("Error deleting {}: {}", e.getId(), ex.getMessage());
            }
        }

        log.debug("deleted {} entities", count);
    }

    @Override
    public List<D> listByKey(@NotNull String key) throws StoreException {
        log.debug("list all by key {}", key);

        KeyAccessor accessor = KeyAccessor.with(key);

        //validate entity
        if (!EntityUtils.getEntityName(this.type).toLowerCase().equals(accessor.getType())) {
            throw new IllegalArgumentException("Invalid key for entity type " + EntityUtils.getEntityName(this.type));
        }

        if (StringUtils.hasText(accessor.getId())) {
            D dto = repository.find(accessor.getId());
            if (dto == null) {
                return List.of();
            }

            if (
                !accessor.getProject().equals(dto.getProject()) ||
                !accessor.getKind().equals(dto.getKind()) ||
                !KeyUtils.encode(dto.getName()).equals(accessor.getName())
            ) {
                //wrong key for this entry
                return List.of();
            }

            //single match
            return List.of(dto);
        } else {
            //pick partial match
            try {
                List<D> list = repository.searchAll((root, query, cb) -> {
                    query.orderBy(cb.asc(root.get("name")));
                    return cb.and(
                        cb.equal(root.get(AbstractEntity_.PROJECT), accessor.getProject()),
                        cb.equal(root.get(AbstractEntity_.KIND), accessor.getKind()),
                        cb.like(
                            root.get(AbstractEntity_.KEY),
                            CommonSpecification.escapeLike(key) + ":%",
                            CommonSpecification.LIKE_ESCAPE
                        )
                    );
                });

                log.debug("found {} entities", list.size());
                return list;
            } catch (UnsupportedOperationException | IllegalArgumentException ex) {
                //fallback to example-based search
                Map<String, Serializable> probeData = Map.of(
                    AbstractEntity_.PROJECT,
                    accessor.getProject(),
                    AbstractEntity_.KIND,
                    accessor.getKind(),
                    AbstractEntity_.KEY,
                    //startsWith escapes wildcards: literal prefix
                    key + ":"
                );

                E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
                ExampleMatcher matcher = ExampleMatcher.matching().withMatcher(
                    AbstractEntity_.KEY,
                    GenericPropertyMatcher::startsWith
                );

                List<D> list = repository.searchAll(Example.of(probe, matcher));

                log.debug("found {} entities", list.size());
                return list;
            }
        }
    }

    @Override
    public Page<D> listByKey(@NotNull String key, Pageable pageable) throws StoreException {
        log.debug("list page {} by key {}", pageable.getPageNumber(), key);
        KeyAccessor accessor = KeyAccessor.with(key);

        //validate entity
        if (!EntityUtils.getEntityName(this.type).toLowerCase().equals(accessor.getType())) {
            throw new IllegalArgumentException("Invalid key for entity type " + EntityUtils.getEntityName(this.type));
        }

        if (StringUtils.hasText(accessor.getId())) {
            D dto = repository.find(accessor.getId());
            if (dto == null) {
                return Page.empty();
            }

            if (
                !accessor.getProject().equals(dto.getProject()) ||
                !accessor.getKind().equals(dto.getKind()) ||
                !KeyUtils.encode(dto.getName()).equals(accessor.getName())
            ) {
                //wrong key for this entry
                return Page.empty();
            }

            //single match
            return new PageImpl<>(List.of(dto), pageable, 1);
        } else {
            //pick partial match
            try {
                Page<D> list = repository.search(
                    (root, query, cb) -> {
                        query.orderBy(cb.asc(root.get("name")));
                        return cb.and(
                            cb.equal(root.get(AbstractEntity_.PROJECT), accessor.getProject()),
                            cb.equal(root.get(AbstractEntity_.KIND), accessor.getKind()),
                            cb.like(
                                root.get(AbstractEntity_.KEY),
                                CommonSpecification.escapeLike(key) + ":%",
                                CommonSpecification.LIKE_ESCAPE
                            )
                        );
                    },
                    pageable
                );

                log.debug("found {} entities", list.getTotalElements());
                return list;
            } catch (UnsupportedOperationException | IllegalArgumentException ex) {
                //fallback to example-based search
                Map<String, Serializable> probeData = Map.of(
                    AbstractEntity_.PROJECT,
                    accessor.getProject(),
                    AbstractEntity_.KIND,
                    accessor.getKind(),
                    AbstractEntity_.KEY,
                    //startsWith escapes wildcards: literal prefix
                    key + ":"
                );

                E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
                ExampleMatcher matcher = ExampleMatcher.matching().withMatcher(
                    AbstractEntity_.KEY,
                    GenericPropertyMatcher::startsWith
                );

                Page<D> list = repository.search(Example.of(probe, matcher), pageable);

                log.debug("found {} entities", list.getTotalElements());
                return list;
            }
        }
    }

    @Override
    public List<D> listByUser(@NotNull String user) throws StoreException {
        log.debug("list all by user {}", user);

        try {
            List<D> list = repository.searchAll(CommonSpecification.createdByEquals(user));
            log.debug("found {} entities", list.size());
            return list;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.CREATED_BY, user);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            List<D> list = repository.searchAll(Example.of(probe));
            log.debug("found {} entities", list.size());

            return list;
        }
    }

    @Override
    public Page<D> listByUser(@NotNull String user, Pageable pageable) throws StoreException {
        log.debug("list page {} by user {}", pageable.getPageNumber(), user);

        try {
            Page<D> page = repository.search(CommonSpecification.createdByEquals(user), pageable);
            log.debug("found {} entities in total", page.getTotalElements());
            return page;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.CREATED_BY, user);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            Page<D> page = repository.search(Example.of(probe), pageable);
            log.debug("found {} entities in total", page.getTotalElements());
            return page;
        }
    }

    @Override
    public List<D> listByProject(@NotNull String project) throws StoreException {
        log.debug("list all by project {}", project);
        try {
            List<D> list = repository.searchAll(CommonSpecification.projectEquals(project));
            log.debug("found {} entities", list.size());

            return list;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.PROJECT, project);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            List<D> list = repository.searchAll(Example.of(probe));
            log.debug("found {} entities", list.size());

            return list;
        }
    }

    @Override
    public Page<D> listByProject(@NotNull String project, Pageable pageable) throws StoreException {
        log.debug("list page {} by project {}", pageable.getPageNumber(), project);

        try {
            Page<D> page = repository.search(CommonSpecification.projectEquals(project), pageable);
            log.debug("found {} entities in total", page.getTotalElements());
            return page;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.PROJECT, project);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            Page<D> page = repository.search(Example.of(probe), pageable);
            log.debug("found {} entities in total", page.getTotalElements());
            return page;
        }
    }

    @Override
    public List<D> listByKind(@NotNull String kind) throws StoreException {
        log.debug("list all by kind {}", kind);
        try {
            List<D> list = repository.searchAll(CommonSpecification.kindEquals(kind));
            log.debug("found {} entities", list.size());
            return list;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.KIND, kind);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            List<D> list = repository.searchAll(Example.of(probe));
            log.debug("found {} entities", list.size());

            return list;
        }
    }

    @Override
    public Page<D> listByKind(@NotNull String kind, Pageable pageable) throws StoreException {
        log.debug("list page {} by kind {}", pageable.getPageNumber(), kind);

        try {
            Page<D> page = repository.search(CommonSpecification.kindEquals(kind), pageable);
            log.debug("found {} entities in total", page.getTotalElements());
            return page;
        } catch (UnsupportedOperationException ex) {
            //fallback to example-based search
            Map<String, Serializable> probeData = Map.of(AbstractEntity_.KIND, kind);

            E probe = JacksonMapper.OBJECT_MAPPER.convertValue(probeData, clazz);
            Page<D> page = repository.search(Example.of(probe), pageable);
            log.debug("found {} entities in total", page.getTotalElements());

            return page;
        }
    }

    @Override
    public EntityFilter<D> createFilter() {
        //base fields only: entity services with their own filter override
        return new AbstractEntityFilter<D>() {};
    }

    @Override
    public List<D> search(SearchFilter<D> filter) throws StoreException {
        log.debug("search all by filter");
        if (log.isTraceEnabled()) {
            log.trace("filter {}", filter);
        }

        //convert filter
        SearchFilter<E> ef = filter != null ? getFilterConverter().convert(filter) : null;

        List<D> list = ef != null ? repository.searchAll(ef.toSpecification()) : repository.listAll();
        log.debug("found {} entities", list.size());

        return list;
    }

    @Override
    public Page<D> search(SearchFilter<D> filter, Pageable pageable) throws StoreException {
        log.debug("search all page {} by filter", pageable.getPageNumber());
        if (log.isTraceEnabled()) {
            log.trace("filter {}", filter);
        }

        //convert filter
        SearchFilter<E> ef = filter != null ? getFilterConverter().convert(filter) : null;

        Page<D> page = ef != null ? repository.search(ef.toSpecification(), pageable) : repository.list(pageable);
        log.debug("found {} entities in total", page.getTotalElements());

        return page;
    }

    @Override
    public List<D> searchByProject(@NotNull String project, SearchFilter<D> filter) throws StoreException {
        log.debug("search all by filter for project {}", project);
        if (log.isTraceEnabled()) {
            log.trace("filter {}", filter);
        }

        //convert filter
        SearchFilter<E> ef = filter != null ? getFilterConverter().convert(filter) : null;

        //convert filter to spec
        Specification<E> spec = Specification.allOf(
            CommonSpecification.projectEquals(project),
            ef != null ? ef.toSpecification() : null
        );

        List<D> list = repository.searchAll(spec);
        log.debug("found {} entities", list.size());

        return list;
    }

    @Override
    public Page<D> searchByProject(@NotNull String project, SearchFilter<D> filter, Pageable pageable)
        throws StoreException {
        log.debug("search all page {} by filter for project {}", pageable.getPageNumber(), project);
        if (log.isTraceEnabled()) {
            log.trace("filter {}", filter);
        }

        //convert filter
        SearchFilter<E> ef = filter != null ? getFilterConverter().convert(filter) : null;

        //convert filter to spec
        Specification<E> spec = Specification.allOf(
            CommonSpecification.projectEquals(project),
            ef != null ? ef.toSpecification() : null
        );

        Page<D> page = repository.search(spec, pageable);
        log.debug("found {} entities in total", page.getTotalElements());

        return page;
    }

    // NOTE: projection interfaces must be public: spring data builds JDK proxies for them,
    // and non-public interfaces fail when the proxy classloader differs (ex. devtools restart loader)
    public interface NameOnly {
        String getName();
    }

    public interface NameAndKind {
        String getName();
        String getKind();
    }
}
