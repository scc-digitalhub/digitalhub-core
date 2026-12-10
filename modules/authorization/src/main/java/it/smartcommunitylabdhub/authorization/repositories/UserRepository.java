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
 */
@Slf4j
@Component
public class UserRepository {

    //portable DDL (H2, PostgreSQL), same as the migration: created if missing (ex. migrations disabled)
    public static final String CREATE_TABLE_SQL =
        "CREATE TABLE IF NOT EXISTS users (" +
        "username VARCHAR(255) NOT NULL, " +
        "roles TEXT, " +
        "attributes TEXT, " +
        "created TIMESTAMP NOT NULL, " +
        "updated TIMESTAMP NOT NULL, " +
        "PRIMARY KEY (username)" +
        ")";

    private static final String SELECT_SQL = "SELECT * FROM users WHERE username = ?";
    private static final String SELECT_FOR_UPDATE_SQL = "SELECT * FROM users WHERE username = ? FOR UPDATE";
    private static final String INSERT_SQL =
        "INSERT INTO users (username, roles, attributes, created, updated) VALUES (?, ?, ?, ?, ?)";
    private static final String UPDATE_ATTRIBUTES_SQL = "UPDATE users SET attributes = ?, updated = ? WHERE username = ?";
    private static final String UPDATE_ROLES_SQL = "UPDATE users SET roles = ?, updated = ? WHERE username = ?";
    private static final String DELETE_SQL = "DELETE FROM users WHERE username = ?";

    private static final TypeReference<Map<String, Map<String, Object>>> ATTRIBUTES_TYPE = new TypeReference<>() {};

    private final ObjectMapper mapper = new ObjectMapper();

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public UserRepository(DataSource dataSource, ObjectProvider<PlatformTransactionManager> transactionManager) {
        this(dataSource, transactionManager.getIfUnique());
    }

    public UserRepository(@NotNull DataSource dataSource, @Nullable PlatformTransactionManager transactionManager) {
        Assert.notNull(dataSource, "DataSource required");
        this.jdbcTemplate = new JdbcTemplate(dataSource);

        //fundamental for authentication: never depend on migrations being applied
        jdbcTemplate.execute(CREATE_TABLE_SQL);

        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.transactionTemplate = null;
        }
    }

    @Nullable
    public User find(@NotNull String username) {
        Assert.hasText(username, "username must not be empty");
        List<User> users = jdbcTemplate.query(SELECT_SQL, (rs, n) -> map(rs), username);
        return users.isEmpty() ? null : users.get(0);
    }

    /**
     * Merge the given attributes, per namespace and key: a null value removes the key, a namespace left empty is
     * removed. Creates the user when missing.
     */
    public User merge(@NotNull String username, @NotNull Map<String, Map<String, Object>> changes) {
        Assert.hasText(username, "username must not be empty");
        Assert.notNull(changes, "changes can not be null");
        log.debug("merge attributes for user {}", username);

        return write(() -> {
            User user = lock(username);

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
            User user = lock(username);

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

    //lock the row, inserting it when missing (within the write transaction)
    private User lock(String username) {
        List<User> users = jdbcTemplate.query(SELECT_FOR_UPDATE_SQL, (rs, n) -> map(rs), username);
        if (!users.isEmpty()) {
            return users.get(0);
        }

        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(INSERT_SQL, username, null, null, now, now);
        return User.builder()
            .username(username)
            .roles(new String[0])
            .attributes(Collections.emptyMap())
            .created(now)
            .updated(now)
            .build();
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
