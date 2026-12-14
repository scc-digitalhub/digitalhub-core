# Authentication and identity

How users authenticate to core, which tokens core issues, and how core builds the identity it works with. The binding design rules are in [core-design.md](core-design.md) ("Authentication and core identity"); this document describes the whole picture and the configuration.

## Overview

Core is its own token server. Users authenticate **to** core with one of the configured methods and get **core tokens** back; past the boundary, core only works with its own identity of the user, never with the upstream credential.

```
 upstream credential            boundary                      core identity
 ───────────────────   ──────────────────────────   ──────────────────────────────
 password (basic)  ──► verify ─┐
 IdP login (oidc)  ──► verify ─┼─► login ──► user record ──► UserAuthentication ──► credentials
 IdP token (jwt)   ──► verify ─┘     ▲        (users)        (roles, attributes,     (providers)
 PAT, refresh      ──► verify ───────┘                         authorities)
 core access token ──► verify ──────────────► build ───────────────┘
```

Three layers, kept apart:

1. **Authentication to core** (the boundary): verifies the credential. Upstream tokens and passwords are seen only here.
2. **Core identity** (`UserAuthentication`): built the same way on every path (API, tokens, async work on behalf of an owner) from the user record.
3. **Credentials** (`CredentialsProvider`): derived from the core identity, never from the upstream credential.

## Authentication methods

Authentication is required as soon as one method is configured; with none, core runs open (anonymous user with every role).

| Method | Configuration | What it enables |
|---|---|---|
| Basic | `security.basic` | One configured user: basic credentials on the API, the `password` grant |
| Upstream OIDC login | `security.oidc` | Browser login with an external IdP: `/auth/authorize` and the `authorization_code` grant (console, CLI login) |
| Upstream tokens | `security.jwt` | Exchange of access tokens issued by the external IdP for core tokens (`token-exchange` grant) |

The core token server (token endpoint, JWKS, discovery, userinfo, personal access tokens, core tokens on the API and on the WebSocket) is available with **any** of these methods: it does not depend on an upstream IdP. Only the browser login and the upstream token exchange need one.

### Basic

```yaml
security:
  basic:
    username: ${DH_AUTH_BASIC_USER:admin}
    password: ${DH_AUTH_BASIC_PASSWORD:}
```

Enabled when both are set. The basic user can

- call the API with basic credentials (every request is a login, see below);
- get core tokens via the `password` grant (`/auth/token`, `grant_type=password`, `username`, `password`, `client_id`), then use them as any other user.

At startup the basic user gets `ROLE_ADMIN` and `ROLE_USER` assigned in the user record (added if missing, never removed).

### Upstream OIDC login

```yaml
security:
  oidc:
    issuer-uri: ${DH_AUTH_OIDC_ISSUER_URI:}
    client-id: ${DH_AUTH_OIDC_CLIENT_ID:}
    client-secret: ${DH_AUTH_OIDC_CLIENT_SECRET:}     # empty = PKCE
    client-name: ${DH_AUTH_OIDC_CLIENT_NAME:${application.name}}
    scope: ${DH_AUTH_OIDC_SCOPE:openid,email,profile}
    claim: ${DH_AUTH_OIDC_CLAIM:${security.jwt.claim}}           # claim with the roles
    username-attribute-name: ${DH_AUTH_OIDC_USERNAME:preferred_username}
```

Core acts as an OIDC **client** of the IdP. `/auth/authorize` sends the user to the IdP (`/auth/authorization/oidc`, callback `/auth/code/oidc`), then answers the core client with an authorization code; the `authorization_code` grant exchanges it for core tokens. Redirect URIs allowed for the core client: `jwt.redirect-uris`.

### Upstream tokens (token exchange)

```yaml
security:
  jwt:
    issuer-uri: ${DH_AUTH_JWT_ISSUER_URI:${security.oidc.issuer-uri}}
    audience: ${DH_AUTH_JWT_AUDIENCE:${security.oidc.client-id}}
    claim: ${DH_AUTH_JWT_CLAIM:roles}                 # claim with the roles
    username: ${DH_AUTH_JWT_USERNAME:preferred_username}
```

Core acts as a **resource server** for access tokens issued by the IdP, only to exchange them: `grant_type=urn:ietf:params:oauth:grant-type:token-exchange` with the upstream token as `subject_token`. Upstream tokens are **not** accepted on the API.

It describes the same IdP as `security.oidc` in another role, so it defaults to the OIDC values; the settings are separate because access tokens may have another audience or other claim names than the ID token.

## Core tokens

Core signs its tokens with the key in `jwt.keystore` (published at `/auth/jwks`).

| Token | Form | Lifetime | Use |
|---|---|---|---|
| Access token | signed JWT | `jwt.access-token.duration` (default 8h) | API, WebSocket, userinfo |
| Refresh token | opaque, single use | `jwt.refresh-token.duration` (default 30 days) | `refresh_token` grant |
| Personal access token (PAT) | opaque | `jwt.personal-token.duration` (default 1 year) | API; exchange for an access token |

Refresh tokens and PATs are stored (`refresh_tokens`, `personal_access_tokens`) with **only the user and the scopes**: when they are used, the identity is rebuilt from the user record, so roles and attributes are always current.

Access tokens carry the user, the authorities and the claims produced by the credentials providers (ex. `dh_projects`, the DB role, the S3 policy), used by services that trust core tokens. Core itself ignores the authorities claim and rebuilds the identity from the user record on every request.

### Grants (`/auth/token`)

| Grant | Input | Notes |
|---|---|---|
| `authorization_code` | code from `/auth/authorize`, PKCE or client secret | upstream OIDC only |
| `password` | `username`, `password`, `client_id` | basic only |
| `refresh_token` | refresh token, `client_id` | a new access and refresh token |
| `client_credentials` | client id and secret (`jwt.client-id`, `jwt.client-secret`) | acts as the client user (`ROLE_ADMIN`, assigned at startup) |
| `token-exchange` | `subject_token` + `subject_token_type` | upstream access token or PAT → access token; never issues a PAT, core access tokens are refused |

Scopes: `credentials` adds the user's credentials to the response, `offline_access` adds a refresh token (never when exchanging a PAT).

### Personal access tokens

Created **only** by the user on the API, never derived from another token (a short lived token must not turn into a persistent one): `POST/GET /api/v1/tokens/personal`, `GET/DELETE /api/v1/tokens/personal/{id}`; refresh tokens can be listed and revoked under `/api/v1/tokens/refresh`.

### Where tokens are accepted

| Endpoint | Accepts |
|---|---|
| `/api/**` | core access token, PAT, basic |
| WebSocket (`/ws`) | core access token, basic (no PAT: exchange it for an access token) |
| `/auth/userinfo` | core access token |
| `/auth/s3/sts` | core access token with the S3 audience |

Discovery: `/.well-known/openid-configuration` (and `/.well-known/oauth-authorization-server`) lists the endpoints and the grants enabled by the configuration.

## Logins and identity builds

Every verified credential resolves to a `UserAuthentication`, either by a **login** or by a **build**:

- **Login**: any authentication with a long-lived credential: OIDC login, upstream token exchange, `password`, `refresh_token` and `client_credentials` grants, a PAT or basic credentials on the API (every request). A login copies the upstream claims (when any) as they are under the `oidc` attribute namespace, builds the identity and stores the attribute changes. The user record is created at the first login.
- **Build**: a core access token on the API, and every asynchronous path (operations, events, runtime callbacks, detached work) acting on behalf of an owner. Builds read the user record and store nothing.

The identity:

- **roles**: the roles assigned to the user, plus the roles mapped from the upstream roles claim (`security.oidc.claim`, `security.jwt.claim`, read from the `oidc` attributes): `ROLE_ADMIN` and scoped roles (`<project>:<role>`) as they are, any other value `<value>:ROLE_USER`;
- **authorities**: `ROLE_USER`, the roles, and project authorities always recomputed: `<project>:ROLE_ADMIN` for owned projects, `<project>:ROLE_USER` for projects shared with the user or with everyone;
- **attributes**: nested by namespace;
- **credentials**: produced by the providers' `process`.

A user who never logged in (ex. after an upgrade) gets a base identity (`ROLE_USER`, project authorities) until the next login.

## User record

One row per user in `users` (`UserRepository`):

| Field | Content |
|---|---|
| `username` | key |
| `roles` | roles assigned explicitly, a comma separated string (role names can not contain commas). Written only by admins or the startup configuration, never by a login. |
| `attributes` | JSON map nested by namespace: `oidc` (upstream claims, replaced at every upstream login), one namespace per credentials provider. Plain JSON values, no secrets. |
| `created`, `updated` | timestamps |

Attribute writes merge per namespace and key under a row lock. A role coming from the IdP can not be removed in core: remove it in the IdP. Deleting a user removes the record (`UserRecordFinalizer`, right before the tokens).

## Credentials providers

`CredentialsProvider` works only on the core identity, in two phases:

- `process(UserAuthentication)` runs on every identity build: derives credentials from the attributes (claims of core tokens, inputs for `get`) and may change entries of the provider's own namespace. Changes are stored only at login. It must stay cheap and local: no remote calls.
- `get(UserAuthentication)` reads the identity and returns credentials (ex. STS credentials for S3 or the database). Read only.

Upstream tokens are never passed to other services: a provider needing a token uses one issued by core.
