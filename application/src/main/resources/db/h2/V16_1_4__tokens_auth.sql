-- tokens carry only the user: the identity is rebuilt from the user record
ALTER TABLE refresh_tokens DROP COLUMN IF EXISTS _auth;

ALTER TABLE personal_access_tokens DROP COLUMN IF EXISTS _auth;
