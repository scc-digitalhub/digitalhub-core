/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.authorization.repositories;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.utils.OpaqueIdGenerator;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Users store: one row per user, roles as a comma separated string, attributes as a JSON map nested by namespace.
 *
 * Every write is a single transaction (never joining an outer one). Attributes are merged per key under a row lock, so
 * concurrent writers of different keys never lose updates.
 *
 * Every user has an opaque id ({@link OpaqueIdGenerator}), assigned at creation and never changed.
 */
@Slf4j
@Component
public class UserRepository {

    //portable DDL (H2, PostgreSQL), same as the migration: created if missing (ex. migrations disabled)
    public static final String CREATE_TABLE_SQL =
        "CREATE TABLE IF NOT EXISTS users (" +
        "id VARCHAR(26) NOT NULL, " +
        "username VARCHAR(255) NOT NULL, " +
        "roles TEXT, " +
        "attributes TEXT, " +
        "created TIMESTAMP NOT NULL, " +
        "updated TIMESTAMP NOT NULL, " +
        "PRIMARY KEY (username)" +
        ")";

    //tables created before the id (ex. migrations disabled): missing ids are assigned when the user is read
    public static final String ADD_ID_SQL = "ALTER TABLE users ADD COLUMN IF NOT EXISTS id VARCHAR(26)";
    public static final String ID_INDEX_SQL = "CREATE UNIQUE INDEX IF NOT EXISTS users_id_idx ON users (id)";

    private static final String SELECT_SQL = "SELECT * FROM users WHERE username = ?";
    private static final String SELECT_BY_ID_SQL = "SELECT * FROM users WHERE id = ?";
    private static final String SELECT_ID_SQL = "SELECT id FROM users WHERE username = ?";
    private static final String SELECT_FOR_UPDATE_SQL = "SELECT * FROM users WHERE username = ? FOR UPDATE";
    private static final String INSERT_SQL =
        "INSERT INTO users (id, username, roles, attributes, created, updated) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_ID_SQL = "UPDATE users SET id = ? WHERE username = ? AND id IS NULL";
    private static final String UPDATE_ATTRIBUTES_SQL = "UPDATE users SET attributes = ?, updated = ? WHERE username = ?";
    private static final String UPDATE_ROLES_SQL = "UPDATE users SET roles = ?, updated = ? WHERE username = ?";
    private static final String DELETE_SQL = "DELETE FROM users WHERE username = ?";

    private static final TypeReference<Map<String, Map<String, Object>>> ATTRIBUTES_TYPE = new TypeReference<>() {};

    private final ObjectMapper mapper = new ObjectMapper();

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    private StringKeyGenerator idGenerator = new OpaqueIdGenerator();

    @Autowired
    public UserRepository(DataSource dataSource, ObjectProvider<PlatformTransactionManager> transactionManager) {
        this(dataSource, transactionManager.getIfUnique());
    }

    public UserRepository(@NotNull DataSource dataSource, @Nullable PlatformTransactionManager transactionManager) {
        Assert.notNull(dataSource, "DataSource required");
        this.jdbcTemplate = new JdbcTemplate(dataSource);

        //fundamental for authentication: never depend on migrations being applied
        jdbcTemplate.execute(CREATE_TABLE_SQL);
        jdbcTemplate.execute(ADD_ID_SQL);
        jdbcTemplate.execute(ID_INDEX_SQL);

        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.transactionTemplate = null;
        }
    }

    public void setIdGenerator(StringKeyGenerator idGenerator) {
        Assert.notNull(idGenerator, "id generator can not be null");
        this.idGenerator = idGenerator;
    }

    @Nullable
    public User find(@NotNull String username) {
        Assert.hasText(username, "username must not be empty");
        List<User> users = jdbcTemplate.query(SELECT_SQL, (rs, n) -> map(rs), username);
        return users.isEmpty() ? null : withId(users.get(0));
    }

    @Nullable
    public User findById(@NotNull String id) {
        Assert.hasText(id, "id must not be empty");
        List<User> users = jdbcTemplate.query(SELECT_BY_ID_SQL, (rs, n) -> map(rs), id);
        return users.isEmpty() ? null : users.get(0);
    }

    /**
     * Merge the given attributes, per namespace and key: a null value removes the key, a namespace left empty is
     * removed. Creates the user when missing.
     */
    public User merge(@NotNull String username, @NotNull Map<String, Map<String, Object>> changes) {
        return merge(username, null, changes);
    }

    /**
     * Merge the given attributes, creating the user when missing with the given id (a new one when null). An existing
     * user keeps its id: the returned user carries the stored one.
     */
    public User merge(
        @NotNull String username,
        @Nullable String id,
        @NotNull Map<String, Map<String, Object>> changes
    ) {
        Assert.hasText(username, "username must not be empty");
        Assert.notNull(changes, "changes can not be null");
        Assert.isTrue(id == null || OpaqueIdGenerator.isValid(id), "invalid user id");
        log.debug("merge attributes for user {}", username);

        return write(() -> {
            User user = lock(username, id);

            Map<String, Map<String, Object>> attributes = new HashMap<>();
            if (user.getAttributes() != null) {
                user.getAttributes().forEach((ns, values) -> attributes.put(ns, new HashMap<>(values)));
            }

            changes.forEach((ns, values) -> {
                if (values == null) {
                    return;
                }
                Map<String, Object> target = attributes.computeIfAbsent(ns, k -> new HashMap<>());
                values.forEach((key, value) -> {
                    if (value == null) {
                        target.remove(key);
                    } else {
                        target.put(key, value);
                    }
                });
                if (target.isEmpty()) {
                    attributes.remove(ns);
                }
            });

            Timestamp now = Timestamp.from(Instant.now());
            jdbcTemplate.update(UPDATE_ATTRIBUTES_SQL, writeAttributes(attributes), now, username);

            user.setAttributes(attributes);
            user.setUpdated(now);
            return user;
        });
    }

    /**
     * Replace the roles of the user, creating it when missing. For admins (or similar, ex. startup configuration)
     * only: logins never write roles.
     */
    public User setRoles(@NotNull String username, @Nullable String[] roles) {
        Assert.hasText(username, "username must not be empty");
        String value = writeRoles(roles);
        log.debug("set roles for user {}", username);

        return write(() -> {
            User user = lock(username, null);

            Timestamp now = Timestamp.from(Instant.now());
            jdbcTemplate.update(UPDATE_ROLES_SQL, value, now, username);

            user.setRoles(readRoles(value));
            user.setUpdated(now);
            return user;
        });
    }

    public void delete(@NotNull String username) {
        Assert.hasText(username, "username must not be empty");
        log.debug("delete user {}", username);

        write(() -> jdbcTemplate.update(DELETE_SQL, username));
    }

    /*
     * Helpers
     */

    //lock the row, inserting it when missing with the given id, or a new one (within the write transaction)
    private User lock(String username, @Nullable String newId) {
        List<User> users = jdbcTemplate.query(SELECT_FOR_UPDATE_SQL, (rs, n) -> map(rs), username);
        if (!users.isEmpty()) {
            return withId(users.get(0));
        }

        String id = newId != null ? newId : idGenerator.generateKey();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(INSERT_SQL, id, username, null, null, now, now);
        return User.builder()
            .id(id)
            .username(username)
            .roles(new String[0])
            .attributes(Collections.emptyMap())
            .created(now)
            .updated(now)
            .build();
    }

    //assign the id of a user stored without one (table created before the id, migrations disabled): the first writer
    //wins, everyone reads its value
    private User withId(User user) {
        if (StringUtils.hasText(user.getId())) {
            return user;
        }

        jdbcTemplate.update(UPDATE_ID_SQL, idGenerator.generateKey(), user.getUsername());
        user.setId(jdbcTemplate.queryForObject(SELECT_ID_SQL, String.class, user.getUsername()));
        return user;
    }

    private <T> T write(Supplier<T> work) {
        try {
            return tx(work);
        } catch (DuplicateKeyException e) {
            //concurrent creation of the same user: the row exists now, retry once
            return tx(work);
        }
    }

    private <T> T tx(Supplier<T> work) {
        return transactionTemplate != null ? transactionTemplate.execute(status -> work.get()) : work.get();
    }

    private User map(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created");
        Timestamp updated = rs.getTimestamp("updated");
        return User.builder()
            .id(rs.getString("id"))
            .username(rs.getString("username"))
            .roles(readRoles(rs.getString("roles")))
            .attributes(readAttributes(rs.getString("attributes")))
            .created(created != null ? new Date(created.getTime()) : null)
            .updated(updated != null ? new Date(updated.getTime()) : null)
            .build();
    }

    private static String[] readRoles(@Nullable String value) {
        return StringUtils.hasText(value) ? StringUtils.commaDelimitedListToStringArray(value) : new String[0];
    }

    private static String writeRoles(@Nullable String[] roles) {
        if (roles == null || roles.length == 0) {
            return null;
        }

        String[] values = Arrays.stream(roles).filter(StringUtils::hasText).map(String::trim).distinct().toArray(
            String[]::new
        );
        for (String role : values) {
            Assert.isTrue(!role.contains(","), "role names can not contain commas");
        }

        return values.length > 0 ? StringUtils.arrayToCommaDelimitedString(values) : null;
    }

    private Map<String, Map<String, Object>> readAttributes(@Nullable String value) {
        if (!StringUtils.hasText(value)) {
            return Collections.emptyMap();
        }

        try {
            return mapper.readValue(value, ATTRIBUTES_TYPE);
        } catch (JsonProcessingException e) {
            //unreadable attributes: never block the user, start again from empty
            log.error("unable to read user attributes: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private String writeAttributes(Map<String, Map<String, Object>> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return null;
        }

        try {
            return mapper.writeValueAsString(attributes);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("unable to write user attributes: " + e.getMessage(), e);
        }
    }
}
