CREATE TABLE
    IF NOT EXISTS runnable_operations (
        id VARCHAR(255) NOT NULL,
        operation_id VARCHAR(64) NOT NULL,
        action VARCHAR(32) NOT NULL,
        runnable_class VARCHAR(512) NOT NULL,
        payload TEXT NOT NULL,
        started_at TIMESTAMP NOT NULL,
        last_attempt TIMESTAMP,
        attempts INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (id)
    );
