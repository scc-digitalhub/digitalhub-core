# Azure provider (ADLS Gen2)

The Azure provider gives each DigitalHub user short-lived access to one ADLS Gen2 container. **Access is limited by that user's ACLs.**

Core signs in to Entra ID as its own service principal. It requests a *user delegation key* from the storage account and caches it for up to 7 days. With that key, Core signs a container SAS for each user. The SAS carries the user's Entra object ID in the `suoid` field, so for every request ADLS checks the POSIX ACLs against **that user**, not against Core.

Core delivers the SAS like any other provider credentials: as environment variables in run pods and in the credentials shown by `dhcli`.

| Credential | Content |
|---|---|
| `AZURE_STORAGE_ACCOUNT_NAME` | storage account name |
| `AZURE_STORAGE_CONTAINER_NAME` | container (filesystem) the SAS is scoped to |
| `AZURE_STORAGE_SAS_TOKEN` | SAS token (query string, without the leading `?`) |
| `AZURE_STORAGE_SAS_EXPIRES_ON` | SAS expiry, ISO-8601 UTC (ex. `2026-12-11T10:00:00Z`) |

The steps below use the Azure CLI. Placeholders: `<rg>` resource group, `<account>` storage account, `<container>` container, `<sub>` subscription ID, `<app-id>` client ID of the Core app registration.

## 1. Storage account

The account must be **StorageV2 with the hierarchical namespace enabled**, which makes it ADLS Gen2. ACLs and `suoid` only work with the hierarchical namespace. You can't turn it off later, and turning it on for an existing account requires a migration.

```bash
az storage account create -g <rg> -n <account> \
  --kind StorageV2 --sku Standard_LRS --hns true

az storage fs create -n <container> --account-name <account> --auth-mode login
```

User delegation SAS does **not** use the account keys, so you can disable shared key access (`--allow-shared-key-access false`).

### Network

| Who | Needs to reach |
|---|---|
| Core | `login.microsoftonline.com` (Entra tokens) |
| Core | `<account>.blob.core.windows.net` (user delegation key: a Blob service operation, also for ADLS Gen2) |
| Core, if the lookup is enabled | `graph.microsoft.com` |
| Run pods, `dhcli` users | `<account>.dfs.core.windows.net` (ADLS clients) and/or `<account>.blob.core.windows.net` |

If the account sits behind a firewall or private endpoints, remember that `blob` and `dfs` are **separate private endpoint sub-resources**. Core needs the `blob` one even if clients only use `dfs`.

## 2. Service principal for Core

Create an app registration and a client secret:

```bash
az ad app create --display-name digitalhub-core-storage      # note appId -> <app-id>
az ad sp create --id <app-id>
az ad app credential reset --id <app-id> --display-name dhcore --years 1   # note password
```

The secret expires. Plan its rotation, because when it expires Core stops issuing SAS tokens. Only client secrets are supported, not certificates or workload identity.

### Role assignments

| Role | Scope | Why |
|---|---|---|
| **Storage Blob Delegator** | storage account | Lets Core request the user delegation key. That is an account-level operation, so a container scope is not enough. |
| **Storage Blob Data Owner** | container | A SAS with `suoid` is accepted only if the key owner holds `.../blobs/runAsSuperUser/action` or `.../blobs/manageOwnership/action` ([docs](https://learn.microsoft.com/rest/api/storageservices/create-user-delegation-sas)). Storage Blob Data Owner includes both. **Storage Blob Data Contributor is not enough**: every data request then fails with 403 `AuthorizationPermissionMismatch`, even when the user's ACLs allow it. |

```bash
ACCOUNT_ID=/subscriptions/<sub>/resourceGroups/<rg>/providers/Microsoft.Storage/storageAccounts/<account>

az role assignment create --assignee <app-id> --role "Storage Blob Delegator" \
  --scope $ACCOUNT_ID
az role assignment create --assignee <app-id> --role "Storage Blob Data Owner" \
  --scope $ACCOUNT_ID/blobServices/default/containers/<container>
```

Data Owner makes Core's service principal a superuser on the container. Scope it to the container only, and protect the client secret accordingly. With `suoid`, users still get only what their own ACLs allow. A custom role with Contributor's data actions plus `manageOwnership/action` should also satisfy the requirement, but it hasn't been tested.

Role assignments can take several minutes to apply.

### Microsoft Graph permission (only for the object ID lookup)

If the lookup is enabled (see section 4), the service principal needs the **application** permission `User.Read.All` on Microsoft Graph, with admin consent:

```bash
# 00000003-...: Microsoft Graph; df021288-...: User.Read.All (application)
az ad app permission add --id <app-id> \
  --api 00000003-0000-0000-c000-000000000000 \
  --api-permissions df021288-bdef-4463-88db-98f22de89214=Role
az ad app permission admin-consent --id <app-id>
```

## 3. User access: ACLs

What a user can do with the SAS is decided by the ADLS ACLs for that user's object ID. In ADLS Gen2:

- To reach a path, the user needs **execute (`x`)** on every directory above it, **including the container root**.
- To list a directory, the user needs `r-x` on it. To create, write or delete in it, they need `-wx`.
- Use **default ACLs** on a directory so that new files and folders created in it inherit the entries.
- Prefer granting to Entra **groups** over individual users. The SAS is bound to the user, and ADLS takes the user's group memberships into account when it checks ACLs.

Example: all DigitalHub users can traverse the root, the Entra group `<group-oid>` can read `shared/`, and user `<oid>` has full access to their own `users/<name>/`:

```bash
FS="-f <container> --account-name <account> --auth-mode login"

# traverse on the container root, once, for a group with all DigitalHub users.
# NOTE: `set` replaces the whole ACL of the path: check it first with
#   az storage fs access show -p / $FS
# and keep its existing entries in --acl.
az storage fs access set -p / $FS \
  --acl "user::rwx,group::r-x,mask::r-x,other::---,group:<all-users-group-oid>:--x"

# read-only area for a group (existing content + inherited by new content)
az storage fs access update-recursive -p shared $FS \
  --acl "group:<group-oid>:r-x,default:group:<group-oid>:r-x"

# personal area (users/ itself needs --x for the user, or for the all-users group)
az storage fs access update-recursive -p users/<name> $FS \
  --acl "user:<oid>:rwx,default:user:<oid>:rwx"
```

`az storage fs access set` replaces the whole ACL of **one** path. `update-recursive` merges the given entries into the path **and everything below it**, so don't use it on the root just to grant traverse. The `mask` limits every named user and group entry, so keep it at least as broad as the entries you grant.

Find a user's object ID with `az ad user show --id user@example.org --query id -o tsv`.

> Check that the ACLs really decide access by running the `deniedPath` check of the integration test (section 6) on a directory the user must not see. Avoid granting users *Storage Blob Data* roles on the account or container. Azure RBAC data roles grant access regardless of ACLs, which makes it harder to reason about what a user can reach.

## 4. How Core finds the user's object ID

The provider needs each user's Entra object ID. It resolves it in this order:

1. **Token claim (`oid`).** Configure Entra as Core's OIDC provider. Entra ID tokens then carry `oid` (the default scopes `openid,email,profile` are enough). Core copies the claim into its own access and refresh tokens. Personal access tokens keep it too. This covers every request a user makes directly.
2. **Microsoft Graph lookup (optional).** Some operations run without the user's token, for example asynchronous run dispatch, triggers, and actions on behalf of a run owner. For these, Core only knows the username. With `AZURE_CREDENTIALS_LOOKUP=true`, the provider searches Graph for the single user whose `AZURE_CREDENTIALS_LOOKUP_ATTRIBUTE` equals the Core username, and caches the answer. Found IDs are cached for 12 hours, misses for 5 minutes.

The lookup **trusts that the Core username identifies the same Entra user**. Enable it only when Core usernames come from Entra. With the default `DH_AUTH_OIDC_USERNAME=preferred_username`, the username is normally the UPN, which matches the default lookup attribute `userPrincipalName`. If your usernames are email addresses that differ from UPNs, use `mail`.

If neither step finds an object ID, Core issues **no** Azure credentials for that user. It never falls back to a SAS without `suoid`, which would bypass the ACLs.

## 5. Core configuration

| Variable | Default | Description |
|---|---|---|
| `AZURE_CREDENTIALS_PROVIDER` | `false` | Enables the provider. |
| `AZURE_CREDENTIALS_TENANT_ID` | | Entra tenant ID (or verified domain). |
| `AZURE_CREDENTIALS_CLIENT_ID` | | Client ID of the Core app registration. |
| `AZURE_CREDENTIALS_CLIENT_SECRET` | | Client secret of the Core app registration. |
| `AZURE_CREDENTIALS_STORAGE_ACCOUNT` | | Storage account name. |
| `AZURE_CREDENTIALS_CONTAINER` | | Container (filesystem) the SAS is issued for. |
| `AZURE_CREDENTIALS_SAS_VALIDITY` | `24h` | SAS lifetime (ex. `8h`, `PT8H`), between 5 minutes and just under 7 days. Runs lasting longer than this lose access when the SAS expires. |
| `AZURE_CREDENTIALS_SAS_PERMISSIONS` | `racwdlm` | Upper limit of the SAS permissions, a subset of `racwdxyltfmeopi` in that order. The user's ACLs always apply on top. |
| `AZURE_CREDENTIALS_CLAIM` | `oid` | Token claim carrying the user's object ID. |
| `AZURE_CREDENTIALS_LOOKUP` | `false` | Enables the Microsoft Graph lookup of the object ID (section 4). |
| `AZURE_CREDENTIALS_LOOKUP_ATTRIBUTE` | `userPrincipalName` | Entra user attribute matched against the Core username (ex. `mail`). |

The provider stays inactive, logging a warning, unless the tenant, client ID, client secret, account and container are all set. Store the client secret in a Kubernetes secret, not in plain values.

## 6. Verifying the setup

`src/test/.../AzureCredentialsProviderIntegrationTest` runs the full chain against your tenant: the Entra sign-in, the user delegation key, the signed SAS, real ADLS calls with that SAS, and the ACL checks. It is skipped unless the variables are set:

```bash
export AZURE_IT_TENANT_ID=... AZURE_IT_CLIENT_ID=... AZURE_IT_CLIENT_SECRET=...
export AZURE_IT_STORAGE_ACCOUNT=<account> AZURE_IT_CONTAINER=<container>
export AZURE_IT_USER_OID=<oid of a test user>       # SAS checks
export AZURE_IT_USERNAME=user@example.org           # Graph lookup checks (optional)
export AZURE_IT_READ_PATH=shared                    # user can list (default: root)
export AZURE_IT_WRITE_PATH=users/test               # user can write (optional)
export AZURE_IT_DENIED_PATH=private                 # user must get 403 (optional)

./mvnw test -pl providers/azure-provider -Dtest=AzureCredentialsProviderIntegrationTest
```

## 7. Using the credentials

In a run pod, with Python [`adlfs`](https://github.com/fsspec/adlfs):

```python
import os, fsspec

fs = fsspec.filesystem(
    "abfs",
    account_name=os.environ["AZURE_STORAGE_ACCOUNT_NAME"],
    sas_token=os.environ["AZURE_STORAGE_SAS_TOKEN"],
)
container = os.environ["AZURE_STORAGE_CONTAINER_NAME"]
fs.ls(f"{container}/shared")
```

The token covers only the container in `AZURE_STORAGE_CONTAINER_NAME`. `dhcli` shows the same values with lowercase keys.

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| No Azure credentials for a user, log `no azure object id for user` | The token has no `oid` (Entra not the OIDC provider, or a different claim name), and the lookup is disabled or found no user or more than one. |
| `error requesting token from Entra`: 400/401 | Wrong tenant, client ID or secret, or the secret has expired. |
| `error requesting user delegation key`: 403 `AuthorizationPermissionMismatch` | Storage Blob Delegator is missing at **account** scope, or the role assignment hasn't applied yet. |
| `error looking up user via Graph`: 403 | `User.Read.All` (application) is missing or has no admin consent. |
| ADLS 403 `AuthenticationFailed` (signature) | The SAS was altered, for example truncated or URL-decoded twice. Check that clients receive the token unchanged. |
| ADLS 403 `AuthorizationPermissionMismatch` on data | Expected when the user's ACLs don't allow the operation. Check execute (`x`) on every parent directory. If the user should have access, also check that the service principal's data role covers the operation. |
| Access stops after some hours | The SAS has expired (`AZURE_STORAGE_SAS_EXPIRES_ON`). Get new credentials, or increase `AZURE_CREDENTIALS_SAS_VALIDITY`. |
