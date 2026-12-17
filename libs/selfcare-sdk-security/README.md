# SelfCare Security SDK

This SDK provides custom security features for Quarkus applications, specifically enhancing JWT processing to support multiple issuers and conditional role assignment.

## Key Features
This library replaces Quarkus's default JWT validation mechanism to enforce custom business logic regarding token issuers and associated user roles:

Multi-Issuer Validation: It enforces that any incoming JSON Web Token (JWT) must be issued by one of the following recognized authorities: SPID or PAGOPA.

Custom Public Key Verification: Keys come from the tenant registry, with the shared public key as a legacy fallback.

Conditional Role Assignment: It conditionally augments the authenticated user's Security Identity by adding the SUPPORT role if the token's issuer is PAGOPA.

Tenant Consistency Validation: For tokens issued by SPID, the validated
`tenant_id` claim is reconciled with the trusted `X-Tenant-Id` request header.
Claim, header and configured tenants are compared after `trim()` and
upper-casing, and the normalized tenant is exposed downstream. When the claim
is absent, the effective tenant is `DEFAULT_TENANT` unless
`JWT_TENANT_CLAIM_REQUIRED=true`; a missing, unknown, or mismatching header is
rejected with `401`.

Tenant Resolution (opt-in): `TenantResolutionFilter` and `EffectiveTenant`
resolve the tenant of the request from the `tenantId` query parameter, the
`X-Tenant-Id` header and the JWT `tenant_id` claim. See
[Tenant resolution](#tenant-resolution).

Logging Context Enrichment: `LoggingContextFilter` copies a configurable set of
JWT claims into the logging context (MDC) of every REST request, so that every
log line written while serving the request reports who performed it.

## Configuration and Usage

The core functionality is implemented within the custom

```JWTCallerPrincipalFactory```, which utilizes CDI

```@Alternative``` and ```@Priority``` to override the default Quarkus behavior.

### Adding the Dependency to your POM
To use the SDK, add the following dependency to your consuming project's pom.xml file.

```
<dependency>
    <groupId>it.pagopa.selfcare</groupId>
    <artifactId>selfcare-sdk-security</artifactId>
    <version>0.10.1</version>
</dependency>
```
### Application Properties Setup
The SDK requires a single mandatory configuration property: the public key used to verify the JWT signature.

Add the following property to your src/main/resources/application.properties file:

```mp.jwt.verify.publickey=${JWT-PUBLIC-KEY}```

The SPID tenant validation reads these optional environment variables:

| Variable | Default | Meaning |
|---|---|---|
| `DEFAULT_TENANT` | `PNPG` | Tenant of SPID tokens without the `tenant_id` claim. Must be in `SUPPORTED_TENANTS`. |
| `SUPPORTED_TENANTS` | `AR,PNPG` | Comma-separated tenants accepted in the claim and in `X-Tenant-Id`. |
| `JWT_TENANT_CLAIM_REQUIRED` | `false` | When `true`, SPID tokens without the `tenant_id` claim are rejected with `401` instead of being attributed to `DEFAULT_TENANT`. Enable it only once every SPID issuer of the environment emits the claim (the PNPG SPID hub does not). |

Invalid values are never replaced with defaults: tenant validation fails when it is first initialized.

### Tenant verification keys (since 0.10.0)

When tenant keys are configured, `tenant_id` limits signature verification to that
tenant's keys for both session and service tokens. A single PEM key per tenant
does not require a matching `kid`. Since 0.10.1, SPID sessions without `tenant_id` (e.g. the
PNPG SPID hub) use the keys of `DEFAULT_TENANT`, the tenant they are attributed
to; with `JWT_TENANT_CLAIM_REQUIRED=true`, or when `DEFAULT_TENANT` has no keys
in the registry, they keep the global key selection behavior.

### Auth service tokens (since 0.9.0)

Tokens marked `token_use=service` require `iss=PAGOPA`, `uid`, `exp` and an explicit
`tenant_id`. With registry keys, only that tenant's key is tried; the verified tenant
must match `X-Tenant-Id` and never falls back to `DEFAULT_TENANT`.

| Property | Default | Meaning |
|---|---|---|
| Tenant registry `jwt.session.audience` | unset | Accepted audience for that tenant's service tokens (same field Auth uses for `aud`). Once any tenant has one, tokens of tenants without it are rejected. |
| `selfcare.security.service-token.allowed-operations` | unset | Allowed Java resource method names (OpenAPI operation IDs). Version this list with the recipient. |
| `selfcare.security.service-token.enforce` | `false` | Log service calls outside the allowlist; `true` rejects them with `403`. An empty enforced allowlist denies all service calls. |

Audience validation is independent of allowlist enforcement: a configured audience
is checked even in audit mode. `SUPPORT` remains assigned to `PAGOPA` tokens for
compatibility, but does not bypass the enforced allowlist. Nonservice SPID and
PAGOPA tokens retain their previous behavior.

These are runtime properties of the released SDK, not a reason to publish a new
SDK version for every rollout configuration change.

### How it Works (Technical Details)
The custom logic is primarily executed within the overridden ```parse``` method of ```JWTCallerPrincipalFactory```.

- Issuer Extraction: The token's payload is manually parsed to extract the ```iss``` claim before standard validation begins.
- Issuer Check: The extracted issuer is checked against the internal set of valid issuers (```SPID```, ```PAGOPA```). If the issuer is not allowed, a ```ParseException``` is thrown, failing the authentication.
- Key Setup: The shared public key, injected during the constructor phase, is set on the ```JWTAuthContextInfo``` used for the standard validation process.
- Security Identity Augmentation: The custom logic ensures that tokens issued by ```PAGOPA``` result in a ```SecurityIdentity``` that includes the ```SUPPORT``` role, enabling access to specific privileged endpoints.
  - (Note: While the provided class is a ```JWTCallerPrincipalFactory```, the role assignment is typically handled by a subsequent ```SecurityIdentityAugmentor``` in a complete flow. However, the custom factory sets the foundation by ensuring only valid issuers pass the initial check.)
- Tenant Validation: For a verified `SPID` token, the SDK exposes the effective
  tenant as the `jwt.tenant` security identity attribute and validates it
  against the `X-Tenant-Id` header after authentication.

### Using the SDK in a non tenant-aware application

Since `0.5.0` the jar ships a Jandex index, so every bean of the SDK is discovered
automatically. An application that is not tenant-aware yet can exclude
`selfcare-sdk-tenant` from the dependency and keep only `LoggingContextFilter`:

```
quarkus.arc.exclude-types=it.pagopa.selfcare.security.JWTCallerPrincipalFactory,it.pagopa.selfcare.security.JWTSecurityIdentityAugmentor,it.pagopa.selfcare.security.tenant.EffectiveTenant
selfcare.security.tenant-validation.enabled=false
```

`JwtTenantValidationFilter` is a JAX-RS provider: RESTEasy Reactive registers it
even when excluded from CDI, so it is disabled through the build-time property
`selfcare.security.tenant-validation.enabled` (default `true`).

### Tenant resolution

Since `0.8.0` the SDK provides the tenant classes that tenant-aware services used
to duplicate, in the package `it.pagopa.selfcare.security.tenant`:

- `TenantResolutionFilter`: JAX-RS request filter (priority `AUTHENTICATION`)
  that reads the tenant from the `tenantId` query parameter or the `X-Tenant-Id`
  header, validates it with `TenantRegistry.resolve` and stores the normalized
  value in `TenantContext`. Paths under `q/` are skipped. A conflicting, unknown
  or missing tenant is rejected with `400` (`application/problem+json`, detail
  `Invalid tenant context`) and logged on the `AUDIT_TENANT` logger.
- `EffectiveTenant`: resolves the optional `tenantId` query parameter of an
  endpoint. When omitted, it falls back to the tenant in `TenantContext` and
  then to the JWT `tenant_id` claim; a conflicting value is rejected with `400`.
  `resolve(tenantId)` returns the tenant, `bindToContext(tenantId)` also stores
  it in `TenantContext`.
- `TenantLogUtils`: reads the `X-Tenant-Id` header of inbound or outgoing
  requests in a form that is safe to log.

The filter is disabled by default and must be enabled at build time:

```
selfcare.tenant.resolution-filter.enabled=true
```

| Property | Default | Description |
|----------|---------|-------------|
| `selfcare.tenant.resolution-filter.enabled` | `false` | Build time. Registers `TenantResolutionFilter`. |
| `selfcare.tenant.resolution-filter.query-param-enabled` | `true` | Reads the `tenantId` query parameter; when `false` only the header is used. |
| `tenant.enforcement.enabled` | `true` | When `false`, a request without tenant uses `tenant.default`. |
| `tenant.default` | `AR` | Tenant used when enforcement is disabled and no tenant is sent. |

### Logging Context (MDC)

`LoggingContextFilter` is a RESTEasy Reactive request/response filter that is
registered automatically (the consuming application must index this dependency,
see `quarkus.index-dependency.*`). For each request it:

- resolves the caller identity (it works with both proactive and lazy
  authentication, without blocking the event loop);
- copies every claim listed in `selfcare.logging.mdc.claims` (comma separated,
  default `uid`) into the MDC, using the claim name as key;
- logs a `WARN` when a configured claim is missing in the JWT and a `DEBUG`
  when the request carries no JWT; in both cases nothing is put in the MDC;
- skips Quarkus internal paths (`/q/*`) and never aborts the request;
- removes the claims from the MDC when the response is produced.

To print the claims, reference them in the log format, e.g.:

```
quarkus.log.console.format=%d{yyyy-MM-dd HH:mm:ss,SSS} %-5p [%c{3.}] (%t) trace_id=%X{trace_id} span_id=%X{span_id} uid=%X{uid} - %s%e%n
```

To log additional claims in the future, extend the property:

```
selfcare.logging.mdc.claims=uid,tenant_id
```

