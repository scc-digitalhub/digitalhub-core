-- opaque user id: 128 random bits as Crockford base32, lowercase, 26 chars (first char from 3 bits, then 5 bits
-- each), the same format as the generator in core. Random bytes from SECURE_RAND (CSPRNG), one fresh byte per char,
-- read through its hex form. The subquery references the row to run once per user.
ALTER TABLE users ADD COLUMN IF NOT EXISTS id VARCHAR(26);

UPDATE users
SET
    id = (
        SELECT
            LISTAGG(
                SUBSTRING(
                    '0123456789abcdefghjkmnpqrstvwxyz',
                    1 + MOD(
                        (LOCATE(SUBSTRING(r.h, 1, 1), '0123456789abcdef') - 1) * 16 +
                        (LOCATE(SUBSTRING(r.h, 2, 1), '0123456789abcdef') - 1),
                        CASE WHEN r.i = 0 THEN 8 ELSE 32 END
                    ),
                    1
                ),
                ''
            ) WITHIN GROUP (ORDER BY r.i)
        FROM (
            SELECT X AS i, LOWER(RAWTOHEX(SECURE_RAND(1))) AS h FROM SYSTEM_RANGE(0, 25)
        ) r
        WHERE users.username IS NOT NULL
    )
WHERE id IS NULL;

ALTER TABLE users ALTER COLUMN id SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS users_id_idx ON users (id);
