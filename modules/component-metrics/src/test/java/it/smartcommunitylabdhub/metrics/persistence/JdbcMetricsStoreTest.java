/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.metrics.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.smartcommunitylabdhub.commons.models.metrics.MetricPoint;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class JdbcMetricsStoreTest {

    //the real H2 migration, from the application module
    private static final Path SCHEMA = Path.of(
        "../../application/src/main/resources/db/h2/V16_1_2__metrics.sql"
    );

    private JdbcMetricsStore store;

    @BeforeEach
    void setup() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new JdbcTemplate(ds).execute(Files.readString(SCHEMA));

        store = new JdbcMetricsStore(ds, new DataSourceTransactionManager(ds));
    }

    private static MetricPoint p(long time, Long step, double value) {
        return new MetricPoint(time, step, value);
    }

    @Test
    void appendCreatesAndExtends() throws Exception {
        store.append("p", "run", "r1", "loss", List.of(p(10, 0L, 1.0), p(10, 1L, 2.0)));
        store.append("p", "run", "r1", "loss", List.of(p(20, 2L, 3.0)));

        assertEquals(List.of(p(10, 0L, 1.0), p(10, 1L, 2.0), p(20, 2L, 3.0)), store.find("run", "r1", "loss", null));
        assertEquals(3, store.count("run", "r1", "loss"));
        assertEquals(0, store.count("run", "r1", "missing"));
    }

    @Test
    void replaceSwapsPoints() throws Exception {
        store.append("p", "run", "r1", "loss", List.of(p(10, 0L, 1.0), p(10, 1L, 2.0)));
        store.replace("p", "run", "r1", "loss", List.of(p(30, 0L, 9.0)));

        assertEquals(List.of(p(30, 0L, 9.0)), store.find("run", "r1", "loss", null));
    }

    @Test
    void emptySeriesExists() throws Exception {
        store.replace("p", "run", "r1", "empty", List.of());

        assertEquals(List.of(), store.find("run", "r1", "empty", null));
        assertEquals(Map.of("empty", List.of()), store.find("run", "r1", null));
        assertNull(store.find("run", "r1", "missing", null));
    }

    @Test
    void pointsOrderedByTimeThenStep() throws Exception {
        store.append(
            "p",
            "run",
            "r1",
            "acc",
            List.of(p(20, null, 4.0), p(20, 200L, 3.0), p(10, 100L, 2.0), p(20, 100L, 1.0))
        );

        assertEquals(
            List.of(p(10, 100L, 2.0), p(20, 100L, 1.0), p(20, 200L, 3.0), p(20, null, 4.0)),
            store.find("run", "r1", "acc", null)
        );
    }

    @Test
    void keepsSpecialValues() throws Exception {
        List<MetricPoint> points = List.of(
            p(1, 0L, Double.NaN),
            p(1, 1L, Double.POSITIVE_INFINITY),
            p(1, 2L, Double.MIN_VALUE),
            p(1, 3L, -Double.MAX_VALUE)
        );
        store.append("p", "run", "r1", "special", points);

        assertEquals(points, store.find("run", "r1", "special", null));
    }

    @Test
    void entitiesAreIsolated() throws Exception {
        store.append("p", "run", "r1", "loss", List.of(p(10, 0L, 1.0)));
        store.append("p", "run", "r2", "loss", List.of(p(10, 0L, 2.0)));
        store.append("p", "model", "r1", "loss", List.of(p(10, 0L, 3.0)));

        assertEquals(Map.of("loss", List.of(p(10, 0L, 1.0))), store.find("run", "r1", null));
    }

    @Test
    void filterByNames() throws Exception {
        store.append("p", "run", "r1", "loss/train", List.of(p(10, 0L, 1.0)));
        store.append("p", "run", "r1", "loss/validate", List.of(p(10, 0L, 2.0)));
        store.append("p", "run", "r1", "accuracy", List.of(p(10, 0L, 3.0)));
        store.append("p", "run", "r1", "a_b", List.of(p(10, 0L, 4.0)));
        store.append("p", "run", "r1", "axb", List.of(p(10, 0L, 5.0)));

        assertEquals(
            List.of("loss/train", "loss/validate"),
            List.copyOf(store.find("run", "r1", MetricsQuery.builder().names(List.of("loss/*")).build()).keySet())
        );
        assertEquals(
            List.of("accuracy", "loss/train"),
            List.copyOf(
                store.find("run", "r1", MetricsQuery.builder().names(List.of("accuracy", "loss/train")).build()).keySet()
            )
        );
        //like wildcards in names are literals
        assertEquals(
            List.of("a_b"),
            List.copyOf(store.find("run", "r1", MetricsQuery.builder().names(List.of("a_*")).build()).keySet())
        );
        assertEquals(5, store.find("run", "r1", MetricsQuery.builder().names(List.of("*")).build()).size());
    }

    @Test
    void filterByTimeAndStep() throws Exception {
        store.append(
            "p",
            "run",
            "r1",
            "acc",
            List.of(p(10, 0L, 1.0), p(20, 100L, 2.0), p(30, 200L, 3.0), p(40, null, 4.0))
        );

        assertEquals(
            List.of(p(20, 100L, 2.0), p(30, 200L, 3.0)),
            store.find("run", "r1", "acc", MetricsQuery.builder().from(20L).to(30L).build())
        );
        assertEquals(
            List.of(p(20, 100L, 2.0), p(30, 200L, 3.0)),
            store.find("run", "r1", "acc", MetricsQuery.builder().stepFrom(50L).stepTo(200L).build())
        );

        //series without matching points are returned empty
        assertEquals(List.of(), store.find("run", "r1", "acc", MetricsQuery.builder().from(100L).build()));
    }

    @Test
    void limitPerSeries() throws Exception {
        store.append("p", "run", "r1", "a", List.of(p(10, 0L, 1.0), p(20, 1L, 2.0), p(30, 2L, 3.0)));
        store.append("p", "run", "r1", "b", List.of(p(10, 0L, 4.0), p(20, 1L, 5.0)));

        Map<String, List<MetricPoint>> result = store.find("run", "r1", MetricsQuery.builder().limit(2).build());
        assertEquals(List.of(p(10, 0L, 1.0), p(20, 1L, 2.0)), result.get("a"));
        assertEquals(List.of(p(10, 0L, 4.0), p(20, 1L, 5.0)), result.get("b"));

        assertThrows(
            IllegalArgumentException.class,
            () -> store.find("run", "r1", MetricsQuery.builder().limit(-1).build())
        );
    }

    @Test
    void deleteSeriesAndEntity() throws Exception {
        store.append("p", "run", "r1", "a", List.of(p(10, 0L, 1.0)));
        store.append("p", "run", "r1", "b", List.of(p(10, 0L, 2.0)));
        store.append("p", "run", "r2", "a", List.of(p(10, 0L, 3.0)));

        store.delete("run", "r1", "a");
        assertEquals(List.of("b"), List.copyOf(store.find("run", "r1", null).keySet()));
        assertEquals(0, store.count("run", "r1", "a"));

        store.delete("run", "r1");
        assertTrue(store.find("run", "r1", null).isEmpty());
        assertEquals(List.of(p(10, 0L, 3.0)), store.find("run", "r2", "a", null));
    }

    @Test
    void rejectInvalidPoints() {
        assertThrows(
            IllegalArgumentException.class,
            () -> store.append("p", "run", "r1", "a", List.of(new MetricPoint(null, 0L, 1.0)))
        );
    }

    @Test
    void worksWithoutTransactions() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new JdbcTemplate(ds).execute(Files.readString(SCHEMA));
        JdbcMetricsStore plain = new JdbcMetricsStore(ds, (DataSourceTransactionManager) null);

        plain.replace("p", "run", "r1", "a", List.of(p(10, 0L, 1.0)));
        assertEquals(List.of(p(10, 0L, 1.0)), plain.find("run", "r1", "a", null));
    }
}
