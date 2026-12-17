# ADR: service tokens for onboarding-cdc and onboarding-functions

- Status: Approved baseline (SELC-9776); SELC-9772 implementation amendment below pending review
- Jira: SELC-9771 (story), SELC-9776 (this analysis)
- Related: PR #1172 (Auth `/token/service`, M2M proxy), SELC-9773 (Auth release, `selfcare-sdk-m2m` 0.2.0)

## Context

onboarding-cdc calls its recipients with a static JWT (`JWT_BEARER_TOKEN`). onboarding-functions
signs its own JWT with a private key (`JWT_TOKEN_*`, `iss=SPID`, `uid=onboarding-functions`). Both
tokens are long-lived, and the Functions hold a signing key that only Auth should hold.

Auth now issues short-lived service tokens through `POST /token/service` (PR #1172):

- Listener on port 8082 with `external=false`, reachable only from inside the Auth Container Apps
  Environment (CAE). No caller authentication.
- M2M proxy (`selc-<env>-auth-m2m-proxy-ca`), a Container App in the same CAE that forwards only
  `POST /token/service` to port 8082. Its ingress is restricted to the Functions subnet, plus the
  subnets in `additional_function_subnet_names` (e.g. PNPG allows the AR Function, which also serves PNPG).
- Token claims: `iss=PAGOPA`, `token_use=service`, `client_id=selfcare-m2m`, `tenant_id`, `aud`
  (per tenant when `SESSION_TOKEN_TENANT_AUDIENCE_ENABLED=true`), `uid` = the IAM user configured
  per tenant (`TENANT_<TENANT>_M2M_IAM_UID`), TTL 300 s.
- Tenants allowed per issuer by `M2M_ALLOWED_TENANTS` (Auth AR: default `AR,PNPG`; Auth PNPG: `PNPG`).

## Inventory of calls

Volumes are from PROD `selc-p-appinsights`, last 7 days (HTTP dependencies) or 30 days (inbound
requests), read on 2026-11-27.

### Outbound calls to migrate

| Caller | Recipient | Operations | Tenant | Token today | Recipient checks | PROD 7d |
|--------|-----------|------------|--------|-------------|------------------|---------|
| onboarding-cdc | onboarding-functions | `POST /api/Notification` | AR | static `JWT_BEARER_TOKEN` + `x-functions-key` | `HttpJwtValidator`: signature with the key of the `X-Tenant-Id` tenant, `exp`, `iss` in `SPID,PAGOPA`, `uid`, `tenant_id` = `X-Tenant-Id` (claim optional). No `aud`, `token_use`, `client_id`. | 508 |
| onboarding-cdc | registry-proxy | `POST /onboarding/update-index` | AR | static `JWT_BEARER_TOKEN` | Spring tenant config: issuers and `aud` per tenant (`JWT_EXPECTED_AUDIENCE`). The only recipient that checks `aud`. | 1077 (3 × 500) |
| onboarding-functions | institution-ms (`core_json`) | institutions, onboardings, delegations | AR, PNPG | self-signed JWT | `selc-commons-web` 2.24.0: key and `tenant_id` per tenant, no `aud` | 2374 AR, 6204 PNPG |
| onboarding-functions | product (`product_json`) | product read | AR, PNPG | self-signed JWT | `selfcare-sdk-security` (see below) | 2112 AR, 5947 PNPG |
| onboarding-functions | user-ms (`user_json`) | users, roles | AR, PNPG | self-signed JWT | `selfcare-sdk-security` | 889 AR, 3196 PNPG |
| onboarding-functions | document-ms (`document_json`) | `GET /v1/documents/onboarding/{id}`, ... | AR | self-signed JWT | `selfcare-sdk-security` | 1674 (541 × 404, functional) |
| onboarding-functions | registry-proxy (`party_registry_proxy_json`) | registry lookups | AR | self-signed JWT | `aud` per tenant | 14 |

The five Functions clients get their token from `AuthenticationPropagationHeadersFactory`
(`apps/onboarding-functions/src/main/resources/application.properties`, `RegisterClientHeaders` on
`core_json`, `user_json`, `party_registry_proxy_json`, `document_json`, `product_json`).

Out of scope: PDV (`api.pdv.pagopa.it`, own API key), Event Hub, webhook-ms (not registered with the
factory), the external guarantee (Fideiussioni) system.

### Inbound HTTP triggers of the Functions

All 13 HTTP triggers use `authLevel=FUNCTION` and the same `HttpFunctionGuard` / `HttpJwtValidator`.
The callers below are not migrated by this story, but any stricter check on the Functions side
(SELC-9774/SELC-9777) applies to them too:

| Trigger | Caller | PROD 30d |
|---------|--------|----------|
| `StartOnboardingOrchestration` | onboarding-ms (`OrchestrationServiceDefault`) | 1831 AR, 10437 PNPG |
| `Notification` | onboarding-cdc | 1955 AR |
| `CountNotifications`, `ResendNotification(s)` | support (caller not verified) | 403 / 0 AR |
| `messageAcknowledgment` | external API through APIM (`messageAcknowledgmentUsingPOST`) | 733 AR |
| `TriggerDeleteInstitutionAndUser`, `TestToken`, `CheckOrganization`, `webhookTest`, `TestSendEmail`, attachments trigger | support / test | 2 / 0 |

### `user-uuid` branch

`AuthenticationPropagationHeadersFactory` signs a "user" JWT with `JwtSessionServiceImpl.createJwt`,
which reads the user from PDV, when the outgoing request carries a `user-uuid` header. No generated
client, OpenAPI spec or Java caller sets that header; only tests do.

App Insights cannot confirm that the branch is never used. The branch emits no specific telemetry: it
logs the same `Propagating tenant=...` line as the machine branch, and its PDV call is
indistinguishable from the other PDV reads of the Functions (`CompletionServiceImpl`,
`ContractServiceImpl`). The decision therefore rests on the static evidence.

Decision: remove the branch, `createJwt`, its PDV read, `TokenConfig` and `JWT_TOKEN_*` in
SELC-9775. The other PDV reads stay.

## Decision 1: trust boundary

- Auth is the only signer of service tokens. CDC and Functions stop holding a signing key or a
  static token.
- CDC (inside the CAE) calls `http://selc-<env>[-pnpg]-auth-ms-ca:8082/token/service` directly.
- Functions (outside the CAE) call the M2M proxy, using the Terraform output `m2m_proxy_endpoint`.
  The proxy ingress allows only the Functions subnet.
- Transport is HTTP on both legs, inside the VNet.
- Callers use `selfcare-sdk-m2m` 0.2.0 or later (0.1.0 rejects every Auth response).

Configuration verified on 2026-11-27:

- Port 8082 is `external=false` on Auth AR in DEV and UAT; the AR proxy ingress in DEV allows
  only the Functions subnet (`10.1.144.0/24`).
- `aud` is per tenant on tokens issued by Auth with `SESSION_TOKEN_TENANT_AUDIENCE_ENABLED=true`
  (DEV PNPG: `pnpg.dev.selfcare.pagopa.it`; UAT PNPG: `imprese.uat.notifichedigitali.it`).
- PROD Auth does not include PR #1172 yet: verify again after the PROD release.

The 8082 listener does not authenticate the calling workload, and network rules do not isolate
apps from each other inside the same CAE: isolation is between the CAE and the rest of the VNet,
not between CAE apps.

Rejected options:

- Entra ID / Managed Identity for the callers: breaks the IAM user flow and needs app
  registrations owned by other teams.
- Moving the Functions into the CAE: the initial plan, superseded by the proxy.
- Opening port 8082 to the VNet: widens the issuing surface to every VNet workload.

Accepted residual risk:

- Any app in the Auth CAE, and any workload in the Functions subnet, can obtain a service token for
  the tenants allowed on that issuer. The proxy does not identify the caller or restrict the tenant.
- Tokens travel in clear text over HTTP inside the VNet.
- This is the same perimeter as today: `cae_identity` can already read every Key Vault secret,
  including `jwt-bearer-token-functions` and the signing keys. The 300 s TTL reduces the impact of a
  leaked token compared with today's static token.

## Decision 2: authorization of service tokens

A token with `token_use=service` represents SelfCare itself acting for one tenant, not a user.

Every recipient must verify:

1. The signature with the key of the tenant in `X-Tenant-Id` (or the key matching `kid`).
2. `iss=PAGOPA` and `exp`.
3. `aud` equal to the audience configured for that tenant in the recipient's own configuration,
   never derived from `X-Tenant-Id` or from the token.
4. `tenant_id` equal to `X-Tenant-Id`.
5. `token_use=service` on endpoints reserved to machines, and `client_id=selfcare-m2m` where
   needed.

Baseline gaps found before SELC-9772 (historical inventory, not the new implementation):

- `selfcare-sdk-security` (product, user-ms, document-ms):
  - accepts `SPID` and `PAGOPA` (`JWTCallerPrincipalFactory.java:59`) and does not check `aud`;
  - gives role `SUPPORT` to every `PAGOPA` token (`JWTSecurityIdentityAugmentor.java:54-55`), and
    endpoints mostly use only `@Authenticated`, so a service token has full access;
  - reconciles `tenant_id` with `X-Tenant-Id` only for `iss=SPID`
    (`JwtTenantValidationFilter.java:40-43`). For `PAGOPA` tokens the tenant binding relies only on
    the verification key. With a single key per deployment (today) this holds; with several tenant
    keys in one deployment and no `kid`, any configured key is tried, so a token of one tenant
    could be accepted with the header of another.
- onboarding-functions (`HttpJwtValidator`): checks the tenant binding, but not `aud`, `token_use`
  or `client_id`; `JWT_ALLOWED_ISSUERS` defaults to `SPID,PAGOPA`.
- registry-proxy: checks `aud` per tenant in the source on `main`.
- institution-ms (`selc-commons-web` 2.24.0, verified on the released JAR bytecode):
  - the verification key is chosen by the `X-Tenant-Id` tenant from the tenant registry
    (`JwtService.resolveVerificationKey`), not by `kid`: no cross-tenant key fallback;
  - for `iss=PAGOPA`, `tenant_id` is compared with `X-Tenant-Id`; when the claim is missing the
    default `tenant.pagopa.default` (`AR`) is used, so PNPG calls need `tenant_id=PNPG`
    (`jwt.tenant-claim-required` defaults to `false`);
  - `iss`/`aud` per tenant (and RS256 + mandatory `exp`) are checked only if the registry defines
    `jwt.issuers`/`jwt.audiences`; the Terraform registry (`infra/resources/institution-ms/*/main.tf`)
    sets only `publicKeyEnvVar`, so today `aud` is not checked;
  - no `token_use`/`client_id` checks; authorities come from the default `AuthoritiesRetriever`
    (institution-ms defines none and has no `@PreAuthorize`).
  - Compatible with the migration; enabling `aud` only needs `jwt.audiences` in the registry.
- For the Spring recipients (registry-proxy, institution-ms), the checks are effective only in the
  version and configuration actually released in each environment: verify them there, not only in
  the source.

### SELC-9772 implementation amendment (pending review)

Recipient readiness is a prerequisite for migrating the callers. SELC-9772 closes
the tenant/key/audience gaps and adds explicit service-token operation authorization.
The historical statement that closing these gaps was optional is superseded.

| Recipient | Implementation | Service operations |
|-----------|----------------|--------------------|
| product | `selfcare-sdk-security` 0.9.0 | `getProductById`, `getValidProductById`, `getProductExpirationDays`, `getProducts` |
| user-ms | `selfcare-sdk-security` 0.9.0 | `createUserByUserId`, `updateProductUsers`, `retrieveUserInstitutions`, `deleteUserInstitutionProductUsers`, `sendMailRequest` |
| document-ms | `selfcare-sdk-security` 0.9.0 | `createContractPdf`, `createAttachmentPdf`, `saveDocument`, `uploadAggregatesCsv`, `deleteContract`, `deleteUserAttachments`, `activateContract`, `getDocumentByOnboardingId`, `getRelatedDocuments` |
| institution-ms | `selc-commons-web` 2.26.0 | `getInstitutions`, `createInstitutionFromIpa`, `createInstitutionFromAnac`, `createInstitutionFromIvass`, `createInstitutionFromInfocamere`, `createInstitution`, `updateInstitution`, `onboardingInstitution`, `deleteOnboardedInstitution`, `retrieveInstitutionById`, `createDelegation`, `getDelegationsV2` |
| registry-proxy | `selc-commons-web` 2.26.0 | `updateOnboardingIndex`, `findInstitution`, `findByUnicode`, `retrieveGeoTaxonomiesByCode` |
| onboarding-functions | `HttpJwtValidator` / `HttpFunctionGuard` | `Notification` |

These lists use actual Java handler names (Functions use the function name), are
versioned with each application and do not grant additional business roles.
`SUPPORT` remains for PAGOPA compatibility, but does not bypass an enforced list.
`client_id` is not used as a workload identity: the current issuing endpoint provides
no caller authentication and issues the same client ID to all callers.

Service tokens require PAGOPA, signature, expiration, uid, explicit token tenant and
matching header tenant. Keys and accepted audiences are bound to that tenant; the
expected audience is the tenant registry `jwt.session.audience`, the same field Auth
uses to set `aud`, so adding a tenant needs no recipient code or property change.
Nonservice SPID/APIM/session tokens keep their existing behavior.

Rollout:

1. Publish security SDK 0.9.0 and commons 2.26.0, then release the recipients in DEV
   AR/PNPG before migrating CDC or Functions. No caller token-acquisition changes are
   part of SELC-9772.
2. Terraform fills each recipient registry `jwt.session.audience` from the existing
   tenant `jwt_audience` and sets `SERVICE_TOKEN_ENFORCE=false`. Configured audience checks are already
   active; the operation lists initially run in audit mode.
3. Verify both tenant paths with real Auth tokens: allowed operation, disallowed
   operation with enforcement enabled, wrong audience, expired token, wrong key and
   header/token tenant mismatch; verify legacy callers still work.
4. Enable `SERVICE_TOKEN_ENFORCE=true` after checking the audit results.
   Functions temporarily accept legacy SPID on `Notification` while
   `JWT_LEGACY_SERVICE_TOKEN_ENABLED=true`. Disable this exception after CDC migration.
   Other Functions triggers are not made machine-only.
5. Repeat validation in UAT and PROD before their caller migration.

These switches are runtime configuration, not additional SDK releases. An enforced
empty allowlist denies all service operations. Local verification does not complete
the ticket's DEV deployment requirement.

### Local verification of the amendment

The following checks passed locally (Maven with `-s ~/.m2/settings_pagopa.xml`):

| Scope | Command selector / result |
|-------|---------------------------|
| Security SDK | `mvn -f libs/selfcare-sdk-security/pom.xml install`: 115 tests passed; the parser's missing-audience case was subsequently rerun with `test -Dtest=JWTCallerPrincipalFactoryTest`: 32 passed |
| Spring commons | `mvn -f libs/selfcare-commons/pom.xml install`: 145 tests passed; the additional verified service-marker case was rerun with `test -Dtest=PagopaJwtAuthenticationStrategyTest -Dsurefire.failIfNoSpecifiedTests=false`: 8 passed |
| Functions | `mvn -f apps/onboarding-functions/pom.xml test -Dtest=HttpJwtValidatorTest,HttpFunctionGuardTest,HttpTriggerJwtEnforcementTest,NotificationFunctionsStrictTenantTest,NotificationFunctionsTest,OnboardingFunctionsTest,ExternalFunctionsTest,InstitutionFunctionsTest,ContractUpdateCampaignFunctionsTest`: 218 passed |
| document-ms | `mvn -f apps/document-ms/pom.xml test -Dtest=TenantResolutionIntegrationTest`: 15 passed, including signed-token HTTP checks for both tenants |
| product | `mvn -f apps/product/pom.xml test -Dtest=ProductControllerTest,ContractTemplateControllerTest -Dquarkus.http.test-port=0`: 50 passed |
| user-ms | `mvn -f apps/user-ms/pom.xml test -Dtest=InstitutionControllerTest,UserControllerTest -Dquarkus.http.test-port=0`: 69 passed |
| institution-ms | `mvn -f apps/institution-ms/pom.xml test -Dtest=*Tenant*Test,InstitutionControllerTest,DelegationControllerTest,DelegationV2ControllerTest -Dsurefire.failIfNoSpecifiedTests=false`: 116 passed across modules |
| registry-proxy | `mvn -f apps/registry-proxy/pom.xml test -Dtest=*Tenant*Test,OnboardingControllerTest,InstitutionControllerTest,AOOControllerTest,UOControllerTest,GeographicTaxonomiesControllerTest -Dsurefire.failIfNoSpecifiedTests=false`: 38 passed across modules |

Product Cucumber was attempted twice from `apps/product` with
`mvn test -Dtest=CucumberSuiteTest`: both runs failed before scenarios, because the
Docker Compose child process could not access the Podman named pipe (`Access is denied`).
The other container-based suites have not been validated locally. This is not a
passing Cucumber regression, and CI/container-capable validation remains required.
No new recipient code or enforcement setting has been deployed to DEV by these checks.

Terraform `fmt -check` passed on all 35 changed files. `init -backend=false` followed
by `validate` passed for the shared `local-env` module, all document-ms,
institution-ms, Functions and product roots, registry-proxy DEV AR/PNPG, PROD PNPG,
UAT AR, and user-ms DEV PNPG (27 directories). Initialization failed on
registry-proxy PROD AR / UAT PNPG and user-ms DEV AR because GitHub / Terraform
Registry DNS resolution or connections timed out. The batch was stopped after
these infrastructure download failures; the other user-ms roots remain unvalidated.
No Terraform plan or apply was performed.

## Open points

- PNPG tokens issued by Auth AR and by Auth PNPG, checked in DEV on 2026-11-30:
  - both JWT headers have `alg=RS256` and the same `kid`. The `kid` is a configured value
    (`keyIdEnvVar`, `TenantSessionKeyProvider.java:43`), not derived from the key, so on its own it
    does not prove the same key;
  - deployed configuration (`sha-01fb4b4`): `selc-d-auth-ms-ca` and `selc-d-pnpg-auth-ms-ca` read the
    PNPG private key, `kid` and M2M `uid` from the same unversioned secrets in `selc-d-pnpg-kv`
    (`jwt-private-key-pkcs8`, `jwt-kid`, `auth-m2m-iam-uid-pnpg`), and both set PNPG session
    `audience=pnpg.dev.selfcare.pagopa.it`;
  - both signatures verify against the PNPG public key used by the recipients (`jwt-public-key` in
    `selc-d-pnpg-kv`), and the payload claims are identical: `iss=PAGOPA`,
    `aud=pnpg.dev.selfcare.pagopa.it`, `tenant_id=PNPG`, same M2M `uid`, `token_use=service`,
    `client_id=selfcare-m2m`, TTL 300 s;
  - in DEV the two Auth instances are therefore interchangeable for the recipients of PNPG tokens;
  - to be repeated in UAT and PROD.
- The 401 responses on `StartOnboardingOrchestration` in PROD (13 AR, 7 PNPG in 30 days) predate
  this change; they are listed only as a baseline.
