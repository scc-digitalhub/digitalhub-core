/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.authorization.repositories;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.smartcommunitylabdhub.authorization.model.User;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class UserRepositoryTest {

    //the real H2 migration, from the application module
    private static final Path SCHEMA = Path.of("../../application/src/main/resources/db/h2/V16_1_3__users.sql");

    private UserRepository repository;

    @BeforeEach
    void setup() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new JdbcTemplate(ds).execute(Files.readString(SCHEMA));

        repository = new UserRepository(ds, new DataSourceTransactionManager(ds));
    }

    private static Map<String, Map<String, Object>> attrs(String ns, Object... kv) {
        Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            values.put((String) kv[i], kv[i + 1]);
        }
        Map<String, Map<String, Object>> map = new HashMap<>();
        map.put(ns, values);
        return map;
    }

    @Test
    void missingUserIsNull() {
        assertThat(repository.find("alice")).isNull();
    }

    @Test
    void mergeCreatesTheUser() {
        repository.merge("alice", attrs("oidc", "email", "alice@example.com", "groups", List.of("a", "b")));

        User user = repository.find("alice");
        assertThat(user).isNotNull();
        assertThat(user.getRoles()).isEmpty();
        assertThat(user.getCreated()).isNotNull();
        assertThat(user.getAttributes()).containsOnlyKeys("oidc");
        assertThat(user.getAttributes().get("oidc"))
            .containsEntry("email", "alice@example.com")
            .containsEntry("groups", List.of("a", "b"));
    }

    @Test
    void mergeIsPerKeyAndPerNamespace() {
        repository.merge("alice", attrs("oidc", "email", "alice@example.com", "name", "Alice"));
        repository.merge("alice", attrs("db", "role", "reader"));
        repository.merge("alice", attrs("oidc", "name", "Alice B."));

        User user = repository.find("alice");
        assertThat(user.getAttributes()).containsOnlyKeys("oidc", "db");
        assertThat(user.getAttributes().get("oidc"))
            .containsEntry("email", "alice@example.com")
            .containsEntry("name", "Alice B.");
        assertThat(user.getAttributes().get("db")).containsEntry("role", "reader");
    }

    @Test
    void nullRemovesKeysAndEmptyNamespaces() {
        repository.merge("alice", attrs("oidc", "email", "alice@example.com"));
        repository.merge("alice", attrs("db", "role", "reader"));

        repository.merge("alice", attrs("db", "role", null));

        User user = repository.find("alice");
        assertThat(user.getAttributes()).containsOnlyKeys("oidc");
    }

    @Test
    void rolesAreIndependentFromAttributes() {
        repository.merge("alice", attrs("oidc", "email", "alice@example.com"));
        repository.setRoles("alice", new String[] { "ROLE_ADMIN", " ops ", "ROLE_ADMIN" });

        User user = repository.find("alice");
        assertThat(user.getRoles()).containsExactly("ROLE_ADMIN", "ops");
        assertThat(user.getAttributes().get("oidc")).containsEntry("email", "alice@example.com");

        //attributes never touch roles
        repository.merge("alice", attrs("oidc", "email", "a@example.com"));
        assertThat(repository.find("alice").getRoles()).containsExactly("ROLE_ADMIN", "ops");

        //empty roles
        repository.setRoles("alice", null);
        assertThat(repository.find("alice").getRoles()).isEmpty();
    }

    @Test
    void setRolesCreatesTheUser() {
        repository.setRoles("bob", new String[] { "ROLE_ADMIN" });

        User user = repository.find("bob");
        assertThat(user.getRoles()).containsExactly("ROLE_ADMIN");
        assertThat(user.getAttributes()).isEmpty();
    }

    @Test
    void roleNamesCanNotContainCommas() {
        assertThatThrownBy(() -> repository.setRoles("alice", new String[] { "a,b" })).isInstanceOf(
            IllegalArgumentException.class
        );
        assertThat(repository.find("alice")).isNull();
    }

    @Test
    void deleteRemovesTheUser() {
        repository.merge("alice", attrs("oidc", "email", "alice@example.com"));
        repository.setRoles("alice", new String[] { "ROLE_ADMIN" });

        repository.delete("alice");
        assertThat(repository.find("alice")).isNull();

        //idempotent
        repository.delete("alice");
    }

    @Test
    void concurrentMergesOfDifferentKeysAreAllKept() throws Exception {
        int writers = 8;
        ExecutorService executor = Executors.newFixedThreadPool(writers);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < writers; i++) {
                String key = "k" + i;
                futures.add(executor.submit(() -> repository.merge("alice", attrs("p", key, key))));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            executor.shutdownNow();
        }

        Map<String, Object> values = repository.find("alice").getAttributes().get("p");
        assertThat(values).hasSize(writers);
        for (int i = 0; i < writers; i++) {
            assertThat(values).containsEntry("k" + i, "k" + i);
        }
    }
}
