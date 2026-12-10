-- metrics as series of points
CREATE TABLE
    IF NOT EXISTS metric_series (
        id VARCHAR(255) NOT NULL,
        project VARCHAR(255) NOT NULL,
        entity_name VARCHAR(255) NOT NULL,
        entity_id VARCHAR(255) NOT NULL,
        name VARCHAR(255) NOT NULL,
        created TIMESTAMP WITH TIME ZONE NOT NULL,
        updated TIMESTAMP WITH TIME ZONE NOT NULL,
        PRIMARY KEY (id),
        CONSTRAINT metric_series_entity_name_unique UNIQUE (entity_name, entity_id, name)
    );

CREATE INDEX IF NOT EXISTS metric_series_project_index ON metric_series (project);

CREATE TABLE
    IF NOT EXISTS metric_points (
        series_id VARCHAR(255) NOT NULL,
        ts TIMESTAMP WITH TIME ZONE NOT NULL,
        step BIGINT,
        val DOUBLE PRECISION NOT NULL
    );

CREATE INDEX IF NOT EXISTS metric_points_series_ts_index ON metric_points (series_id, ts);

CREATE INDEX IF NOT EXISTS metric_points_series_step_index ON metric_points (series_id, step);

-- content: every row of the old metrics table becomes a series (same id) with its points.
-- Old values are CBOR as written by Jackson: a double (0xFB + 8 bytes) or a definite length array of doubles.
-- Bare values get steps 0..n-1 and the same time, so they read back as before (number or number[]).
-- Rows whose entity is gone or whose content can not be decoded are skipped with a NOTICE: the old table is kept
-- for manual recovery.
CREATE OR REPLACE FUNCTION metrics_migration_float8 (b bytea) RETURNS DOUBLE PRECISION LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    bits BIGINT := ('x' || encode(b, 'hex'))::BIT(64)::BIGINT;
    sgn DOUBLE PRECISION := CASE WHEN bits < 0 THEN -1 ELSE 1 END;
    e INTEGER := ((bits >> 52) & 2047)::INTEGER;
    m BIGINT := bits & 4503599627370495;
BEGIN
    IF length(b) <> 8 THEN
        RAISE EXCEPTION 'invalid double length %', length(b);
    END IF;
    IF e = 2047 THEN
        IF m = 0 THEN
            RETURN sgn * 'Infinity'::DOUBLE PRECISION;
        END IF;
        RETURN 'NaN'::DOUBLE PRECISION;
    END IF;
    IF e = 0 THEN
        -- zero and subnormals
        RETURN sgn * m::DOUBLE PRECISION * power(2::DOUBLE PRECISION, -1074);
    END IF;
    RETURN sgn * (m + 4503599627370496)::DOUBLE PRECISION * power(2::DOUBLE PRECISION, e - 1075);
END
$$;

CREATE OR REPLACE FUNCTION metrics_migration_decode (b bytea) RETURNS TABLE (idx INTEGER, val DOUBLE PRECISION) LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    h INTEGER;
    n BIGINT;
    pos INTEGER;
BEGIN
    IF b IS NULL OR length(b) = 0 THEN
        -- nothing stored (ex. empty array)
        RETURN;
    END IF;

    h := get_byte(b, 0);
    IF h = 251 THEN
        IF length(b) <> 9 THEN
            RAISE EXCEPTION 'invalid length %', length(b);
        END IF;
        idx := 0;
        val := metrics_migration_float8(substring(b FROM 2 FOR 8));
        RETURN NEXT;
        RETURN;
    END IF;

    IF h BETWEEN 128 AND 151 THEN
        n := h - 128;
        pos := 1;
    ELSIF h = 152 THEN
        n := get_byte(b, 1);
        pos := 2;
    ELSIF h = 153 THEN
        n := get_byte(b, 1) * 256 + get_byte(b, 2);
        pos := 3;
    ELSIF h = 154 THEN
        n := ('x' || lpad(encode(substring(b FROM 2 FOR 4), 'hex'), 16, '0'))::BIT(64)::BIGINT;
        pos := 5;
    ELSE
        RAISE EXCEPTION 'unsupported header %', h;
    END IF;

    IF length(b) <> pos + n * 9 THEN
        RAISE EXCEPTION 'invalid length % for % items', length(b), n;
    END IF;

    FOR i IN 0..n - 1 LOOP
        IF get_byte(b, pos + i * 9) <> 251 THEN
            RAISE EXCEPTION 'unsupported item %', get_byte(b, pos + i * 9);
        END IF;
        idx := i;
        val := metrics_migration_float8(substring(b FROM pos + i * 9 + 2 FOR 8));
        RETURN NEXT;
    END LOOP;
END
$$;

DO $$
DECLARE
    r RECORD;
    t TIMESTAMP WITH TIME ZONE := now();
BEGIN
    FOR r IN
        SELECT m.id, m.entity_name, m.entity_id, m.name, m.data, COALESCE(rn.project, md.project) AS project
        FROM metrics m
        LEFT JOIN runs rn ON m.entity_name = 'run' AND rn.id = m.entity_id
        LEFT JOIN models md ON m.entity_name = 'model' AND md.id = m.entity_id
    LOOP
        IF r.project IS NULL THEN
            RAISE NOTICE 'metrics: skipped % (% % %): entity not found', r.id, r.entity_name, r.entity_id, r.name;
            CONTINUE;
        END IF;

        BEGIN
            INSERT INTO metric_series (id, project, entity_name, entity_id, name, created, updated)
            VALUES (r.id, r.project, r.entity_name, r.entity_id, r.name, t, t);

            INSERT INTO metric_points (series_id, ts, step, val)
            SELECT r.id, t, d.idx, d.val FROM metrics_migration_decode(r.data) d;
        EXCEPTION WHEN OTHERS THEN
            RAISE NOTICE 'metrics: skipped % (% % %): %', r.id, r.entity_name, r.entity_id, r.name, SQLERRM;
        END;
    END LOOP;
END
$$;

DROP FUNCTION metrics_migration_decode (bytea);

DROP FUNCTION metrics_migration_float8 (bytea);
