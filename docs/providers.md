# Providers Design: Credentials and Configurations

Providers plug external services (object stores, databases, registries, core itself) into the platform. Two contracts, both in core, matter for every service: **configurations** say where a service is and how to reach it, **credentials** say how an identity authenticates to it. Implementations live in `providers/` (S3, databases, Trino), in core modules (core access, files, proxy, container registry) and in frameworks (Kubernetes).

Other providers (logs, metrics, search, messaging) are not covered here.

The rules stated here are binding for code changes in providers (see `AGENTS.md`).

## Configurations

`ConfigurationProvider.getConfig()` returns a `Configuration` of the platform: the same for every user (endpoints, buckets, regions, client ids). `ConfigurationService` collects them from every provider.

Consumers:

- `RunConfigurationPostProcessor` appends them to every runnable, so workloads know the platform (see [core-design.md](core-design.md) "The step pipeline");
- `GET /.well-known/configuration` exposes them to clients (SDK, CLI, console).

The endpoint is public: **configurations never carry secrets** nor anything specific to a user.

Core publishes `docs_version` with its own provider (`DocsConfigProvider`): the version of the platform docs matching the build (`docs.version` of the root pom, a published docs version which need not follow the version of core). It is a fact of the build, published whether or not the MCP module and its docs are in the jar.

## Credentials

`CredentialsProvider<C>` produces the credentials of an identity, in two phases, on the core identity only (`UserAuthentication`, see [core-design.md](core-design.md) "Authentication and core identity" and [auth.md](auth.md)):

- `process(auth)` runs on every identity build (and before issuing tokens): it derives credentials from the user attributes (claims of core tokens, inputs for `get`) and may change the entries of the provider's own attributes namespace. Changes are stored only at login. It must stay cheap and local: no remote calls.
- `get(auth)` returns the credentials to use now (ex. STS credentials for S3, a database user): read only, changes are never stored.

`CredentialsService.getCredentials(auth)` collects `get` from every provider, for the identity it is given. Consumers:

- `RunCredentialsPostProcessor` fills every runnable without credentials, with the credentials of the run owner (operations run on behalf of the owner);
- runtimes managing credentials themselves (Hera, KFP pipelines) ask for them and set restricted ones;
- the files API and file finalizers, to access stores on behalf of the user;
- token responses with the `credentials` scope.

Rules:

- credentials come from the core identity, never from upstream credentials: a provider needing a token uses one issued by core (ex. Trino with the core access token, S3 web identity);
- the user record keeps no secrets: attributes hold inputs (ex. a policy, a role), `get` produces the secret when needed;
- credentials are requested for the identity that will use them: the run owner for runnables, never the caller nor a system identity.

S3 STS credentials (`S3AssumeRoleProvider`) are requested with the role session name `{username}-{8 random hex}`: the username, with characters outside `[\w+=,.@-]` replaced by `_` and truncated to fit the 64 characters STS allows (`s3` when empty). Services recording the session (ex. Ceph `sts_info.role_session`, AWS CloudTrail) can then attribute each request to the user; the random suffix keeps sessions distinct.

## One provider, both contracts

A service usually needs both: where it is (configuration, public) and how to authenticate (credentials, per identity). A provider may implement both interfaces (ex. `AccessCredentialsProvider` for core itself, `DbCredentialsProvider`, `TrinoDbProvider`, `ContainerRegistryProvider`), keeping the split: anything secret or user specific goes in the credentials.
