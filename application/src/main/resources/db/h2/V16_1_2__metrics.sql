-- metrics as series of points (schema only: content is not migrated on H2)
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
