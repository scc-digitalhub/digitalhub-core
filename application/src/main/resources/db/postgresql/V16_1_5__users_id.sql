-- opaque user id: 128 random bits as Crockford base32, lowercase, 26 chars (first char from 3 bits, then 5 bits
-- each), the same format as the generator in core. Random bytes from gen_random_uuid (CSPRNG): its first byte is
-- random in a version 4 uuid, one fresh uuid per char. The subquery references the row to run once per user.
ALTER TABLE users ADD COLUMN IF NOT EXISTS id VARCHAR(26);

UPDATE users
SET
    id = (
        SELECT
            string_agg(
                substr(
                    '0123456789abcdefghjkmnpqrstvwxyz',
                    1 + get_byte(uuid_send(gen_random_uuid()), 0) % (CASE WHEN i = 0 THEN 8 ELSE 32 END),
                    1
                ),
                ''
                ORDER BY i
            )
        FROM generate_series(0, 25) AS i
        WHERE users.username IS NOT NULL
    )
WHERE id IS NULL;

ALTER TABLE users ALTER COLUMN id SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS users_id_idx ON users (id);
