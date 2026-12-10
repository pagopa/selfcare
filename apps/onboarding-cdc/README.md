# Onboarding CDC

The service watches onboarding changes and invokes the notification HTTP function
for events that must be propagated to downstream consumers.

## Service tokens and tenant

Each deployment serves a single tenant, set by the mandatory `ONBOARDING_CDC_TENANT`
(`onboarding-cdc.tenant`, `AR` or `PNPG`): startup fails when it is missing or not
supported. Change events carry no tenant, so every call uses the deployment tenant.

Calls to onboarding-functions and registry-proxy send `X-Tenant-Id` and a short-lived
service token issued by Auth for that tenant (`selfcare-sdk-m2m`,
`MachineTokenRequestFilter`). The CDC calls the internal M2M listener of the Auth app
in its own Container Apps Environment (`M2M_TOKEN_ENDPOINT`, e.g.
`http://selc-d-auth-ms-ca:8082/token/service`, plain HTTP enabled by
`M2M_ALLOW_INSECURE_HTTP=true`). Tokens are cached per tenant by the SDK.
onboarding-functions also receives the Azure Function key.

No `x-selfcare-uid` is sent: onboarding-functions derives the caller identity from the
`uid` claim of the verified token (the technical IAM user configured in Auth).

## Checkpoints

Both change streams process events one at a time and store their resume token in the
`CdCStartAt` table only after the call succeeded (row `0001` for notifications, `0002`
for the registry index). When Auth is unavailable or retries are exhausted the stream
stops without advancing the checkpoint and the application exits, so the event is
processed again after restart.

## Tests

Run the module tests from the repository root with:

```shell
mvn -pl apps/onboarding-cdc test
```