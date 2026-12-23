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

Core acts as an OIDC **client** of the IdP. `/auth/authorize` sends the user to the IdP (`/auth/authorization/oidc`, callback `/auth/code/oidc`), then answers the core client with an authorization code; the `authorization_code` grant exchanges it for core tokens. Redirect URIs allowed for the core client: `jwt.redirect-uris`, each an exact URI or `scheme://host:*` for any port and path on that host (by default `localhost`, `127.0.0.1` and `[::1]` over http, for native clients such as the CLI and IDE agents).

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

Access tokens carry the user, the granted scopes (`scope` claim, space separated), the authorities and the claims produced by the credentials providers (ex. `dh_projects`, the DB role, the S3 policy), used by services that trust core tokens. Core itself ignores the authorities claim and rebuilds the identity from the user record on every request.

### Grants (`/auth/token`)

| Grant | Input | Notes |
|---|---|---|
| `authorization_code` | code from `/auth/authorize`, PKCE or client secret | upstream OIDC only; a `code_challenge` sent to `/auth/authorize` always requires the `code_verifier`, client secret or not |
| `password` | `username`, `password`, `client_id` | basic only |
| `refresh_token` | refresh token, `client_id` | a new access and refresh token |
| `client_credentials` | client id and secret (`jwt.client-id`, `jwt.client-secret`) | acts as the client user (`ROLE_ADMIN`, assigned at startup) |
| `token-exchange` | `subject_token` + `subject_token_type` | upstream access token or PAT → access token; never issues a PAT, core access tokens are refused |

The token response carries the granted scopes (`scope`): they may differ from the requested ones.

Errors follow RFC 6749 §5.2: a JSON body with `error` and `error_description`, `Cache-Control: no-store`, handled by `TokenEndpoint` itself (the rest of the API keeps its own error format). Granters throw them via `TokenErrors`; a failed Basic client authentication is answered the same way by the token filter chain (`TokenEndpoint.clientAuthenticationEntryPoint`).

| `error` | Status | When |
|---|---|---|
| `invalid_request` | 400 | a missing or malformed parameter (`grant_type`, `client_id`, `code`, `redirect_uri`, `refresh_token`, `username`/`password`, `subject_token`, unsupported token types); for token exchange also a subject token not verified, expired or issued by core (RFC 8693 §2.2.2) |
| `invalid_client` | 401 | client authentication failed (wrong Basic credentials, wrong client secret, no secret nor PKCE), or a `client_id` other than the configured one; `WWW-Authenticate: Basic` only when the client authenticated with Basic (a challenge to a browser would open a login dialog) |
| `invalid_grant` | 400 | the grant is not valid: wrong username or password, a refresh token unknown, already used or expired, a user no longer valid, an authorization code or PKCE verifier not matching or missing |
| `unsupported_grant_type` | 400 | a grant type unknown or not enabled |
| `server_error` | 500 | a failure of core, never of the presented credential: token store, signing, upstream keys not reachable. Not a token endpoint code in RFC 6749, used as Spring Authorization Server does |

Clients tell a rejected credential (`invalid_grant`: log in again) from a transient failure (5xx, network: retry) by the `error` code and status only: a failure of core never answers `invalid_grant`, so a client never drops a refresh token that is still valid. Token service failures carry the store error as cause (`JwtTokenServiceException.isStoreFailure`), which granters pass through instead of rejecting the token.

### Scopes

Scopes say what a token may be used for, on top of the identity: they never add roles, and a token without scopes gets nothing beyond the default access. Grants act only on the scopes they know: any other requested scope is ignored, and the identity keeps only the supported ones.

| Scope | Effect |
|---|---|
| `openid`, `profile` | none beyond the default |
| `credentials` | the user's credentials in the token response |
| `offline_access` | a refresh token |
| `tokens` | the token management API (`/api/v1/tokens/**`) |
| `api`, `api:read`, `api:write` | the API (`/api/**`): `api` all of it, `api:read` only the reads, `api:write` reads and writes. No api scope means the full API |
| `project`, `project:<name>` | the projects: `project:<name>` only that project (several allowed). No project scope, or `project`, means all the projects of the user |
| `mcp` | the MCP server (`/mcp`). No mcp scope means full MCP, for now |

Scopes are hierarchical: a base scope covers the scopes derived from it (`<base>:<modifier>`), and `<base>:write` covers `<base>:read` (write implies read). A check for a scope accepts any scope covering it.

`api` and `project` restrict, they do not grant: a token without them keeps the access it always had (the default is filled in when the identity is built at the boundary), and only their derived scopes (`api:read`, `api:write`, `project:<name>`) limit it. A PAT is the way to get them; token exchange carries them to the access token.

`mcp` is granted, as `tokens`, by interactive logins, and chosen at creation on a PAT. For now it is also a default, as `api`, so that existing clients keep working: a token without an mcp scope gets `mcp` at the boundary. A later release makes it opt-in (no default): only tokens granted `mcp` reach `/mcp`. `mcp:read` and `mcp:write` come later, checked per tool; the `/mcp` chain already accepts any scope derived from `mcp`.

Each grant maps the request to what the token is for (credentials, refresh, token management); the token service derives the scopes from that: always `openid` and `profile`, plus `credentials`, `offline_access`, `tokens` and `mcp` when granted. What each grant grants:

| Grant | Scopes |
|---|---|
| `authorization_code`, `password` | `credentials`, `offline_access` when requested; always `tokens` and `mcp` |
| `refresh_token` | without `scope`: the stored ones (RFC 6749 §6); with `scope`: the requested ones within the stored ones, `tokens` and `mcp` kept when stored; always `offline_access` |
| `token-exchange`, PAT | `credentials`, `mcp` when requested and stored in the PAT; the restrictions of the PAT (`api:read`, `api:write`, `project:<name>`); never `tokens`, never `offline_access` |
| `token-exchange`, upstream token | `credentials`, `offline_access`, `mcp` when requested; never `tokens` |
| `token-exchange`, core access token | refused |
| `client_credentials` | `credentials` when requested; never `tokens`, never `offline_access`, never `mcp` (default at the boundary, for now) |

Refresh tokens issued before scopes were stored, and those issued with the tokens minted for runs, have no stored scopes: they are refreshed with the requested ones, never `tokens`.

A client that logged in with `credentials` gets them again at every refresh without `scope`: every such refresh runs the credentials providers.

Tokens issued outside a grant (userinfo, the tokens minted for runs by the credentials providers) carry no scopes. On the API, the scopes come from the credential: a core access token its `scope` claim, a PAT (an opaque token issued by core, checked by issuer) its stored scopes (never `tokens`), any other credential none; a scope is kept when its base is supported (`api:read`, `project:foo`). Then the defaults: without an api scope the identity gets `api`, without an mcp scope `mcp` (for now). In open mode (no authentication method) the anonymous user has `api`, and `mcp` on `/mcp`, no other scope.

### Personal access tokens

Created **only** by the user on the API, never derived from another token (a short lived token must not turn into a persistent one): `POST/GET /api/v1/tokens/personal`, `GET/DELETE /api/v1/tokens/personal/{id}`; refresh tokens can be listed and revoked under `/api/v1/tokens/refresh`.

The token management API requires the `tokens` scope, granted only by interactive logins: a PAT, or a token obtained by exchanging one, can not create, list or revoke tokens. A PAT carries `openid`, `profile`, `credentials` (the default when none are given), and may carry `api`, `api:read`, `api:write`, `project`, `project:<name>`, `mcp`; any other scope is refused at creation (`mcp:read`, `mcp:write` too, until tools check them).

### Where tokens are accepted

| Endpoint | Accepts |
|---|---|
| `/api/**` | core access token, PAT, basic |
| `/api/v1/tokens/**` | core access token with the `tokens` scope |
| WebSocket (`/ws`) | core access token, basic (no PAT: exchange it for an access token) |
| `/auth/userinfo` | core access token |
| `/auth/s3/sts` | core access token with the S3 audience |
| `/mcp` | core access token, PAT (no basic), with a scope whose base is `mcp`; `Origin`, when present, among `security.api.cors.origins` or core's own endpoint. A missing or invalid token gets 401 with `WWW-Authenticate: Bearer resource_metadata="<endpoint>/.well-known/oauth-protected-resource/mcp", scope="mcp"`; that document (RFC 9728, served by the MCP module with authentication required) names the resource `<endpoint>/mcp`, core as its authorization server and `mcp` as its scope |

Discovery: `/.well-known/openid-configuration` (and `/.well-known/oauth-authorization-server`) lists the endpoints and the grants enabled by the configuration.

### Authorization on the API

Past authentication, each endpoint is guarded by the `@PreAuthorize` rule its module puts on the concrete controller, written `hasScope(...) and (role or ROLE_ADMIN)`: every API endpoint requires `hasScope('api')`, project endpoints (`/api/v1/-/{project}/**`) a role on the project (`<project>:ROLE_USER`, `<project>:ROLE_ADMIN`) or `ROLE_ADMIN`, the token management API `hasScope('tokens')`. Base controllers carry no rule of their own but delegate to the rule of the concrete one, so inherited endpoints get it too ([core-design.md](core-design.md) "Authentication and core identity").

`hasScope('<base>')` requires `<base>:read` on a read (a method mapped only to GET, HEAD, OPTIONS) and `<base>:write` on anything else (unsafe methods, mappings without methods such as the proxy): `api:read` reads, `api:write` and `api` read and write. A derived scope (`hasScope('mcp:write')`) is required as written. Global admins do not bypass it: the admin bypass is in the role part of the rule.

A single project (`/api/v1/projects/{id}/**`) follows the same rules on `{id}`, declared per method on `ProjectController`: members (`<id>:ROLE_USER`, `<id>:ROLE_ADMIN`) or `ROLE_ADMIN` read it and its relationships, metrics and extensions, and write its extensions; update, delete and shares (listing included) require `<id>:ROLE_ADMIN` (the owner) or `ROLE_ADMIN`. Listing and creating projects require only `ROLE_USER`: the list is open (a project's existence is not secret), and non-members get each project without `spec` and `status` (redacted in the controller, so the page and its counts stay exact). Reading a single project returns the stored project: its children (artifacts, dataitems, models, functions, workflows) are not embedded in its `spec`, members list them through their own endpoints. No check looks at ownership by user name: ownership counts through the `<id>:ROLE_ADMIN` authority, so project restrictions apply to it.

`project:<name>` is applied to the identity: its project authorities (ownership, shares, public shares) and scoped roles are kept only for the projects of the scope, so every rule checking them is limited. `ROLE_ADMIN` stays a superuser, whatever the project scopes.

## Logins and identity builds

Every verified credential resolves to a `UserAuthentication`, either by a **login** or by a **build**:

- **Login**: any authentication with a long-lived credential: OIDC login, upstream token exchange, `password`, `refresh_token` and `client_credentials` grants, a PAT or basic credentials on the API (every request). A login copies the upstream claims (when any) as they are under the `oidc` attribute namespace, builds the identity and stores the attribute changes. The user record is created at the first login.
- **Build**: a core access token on the API, and every asynchronous path (operations, events, runtime callbacks, detached work) acting on behalf of an owner. Builds read the user record and store nothing.

The identity:

- **roles**: the roles assigned to the user, plus the roles mapped from the upstream roles claim (`security.oidc.claim`, `security.jwt.claim`, read from the `oidc` attributes): `ROLE_ADMIN` and scoped roles (`<project>:<role>`) as they are, any other value `<value>:ROLE_USER`;
- **authorities**: `ROLE_USER`, the roles, and project authorities always recomputed: `<project>:ROLE_ADMIN` for owned projects, `<project>:ROLE_USER` for projects shared with the user or with everyone;
- **attributes**: nested by namespace;
- **credentials**: produced by the providers' `process`;
- **flow**: how the credential was verified at the boundary (`token` for a core access token, `exchange`, `oidc`, `pat`, `basic`), set only by the boundary and never stored; identities built within core have none. Read by the audit trail.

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

`CredentialsProvider` works only on the core identity, in two phases (`process` on every identity build, `get` read only): see [providers.md](providers.md). Upstream tokens are never passed to other services: a provider needing a token uses one issued by core.

## Follow-ups

- Open mode (no authentication method): the anonymous user has only `api` (and `mcp` on `/mcp`), so the token management API is not reachable. Granting scopes to the anonymous user needs its own design.
- Token issuance takes one flag per logical request (`withCredentials`, `withRefresh`, `withExchange`, `withTokens`, `withMcp`), plus the scopes whose restrictions are carried (token exchange of a PAT): replace the flags with a list of logical scopes declared by services (an annotation on the services, collected by the credentials module), used to issue, enumerate and manage tokens; the well-known scopes are constants in `TokenService` for now.
- Every access token embeds the identity's processed credentials as claims (`JwtTokenService.generateAccessToken`, `includeCredentials`, always `true`), whatever the `credentials` scope: the flag name suggests the scope but means "embed the non-secret credential claims", and `eraseCredentials()` is applied to the identity's own credential objects, not to copies. Revisit with the logical scopes: what each token embeds, and for which consumers (ex. S3 STS reading claims).
- `mcp` is a default for now (no mcp scope means full MCP): make it opt-in in a later release, dropping the default at the boundary, so that only tokens granted `mcp` (interactive logins, PATs that chose it) reach `/mcp`.
- PAT lifetime is server-wide (`jwt.personal-token.duration`): an expiry on creation, capped at it.
- PATs and refresh tokens are stored as plain values: store a hash, with a migration for existing rows.
