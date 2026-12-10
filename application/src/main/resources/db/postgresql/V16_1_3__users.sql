CREATE TABLE
    IF NOT EXISTS users (
        username VARCHAR(255) NOT NULL,
        roles TEXT,
        attributes TEXT,
        created TIMESTAMP NOT NULL,
        updated TIMESTAMP NOT NULL,
        PRIMARY KEY (username)
    );
