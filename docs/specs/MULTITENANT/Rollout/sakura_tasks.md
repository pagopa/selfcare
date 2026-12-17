# Rollout multitenant sakura: attività

Attività per [sakura.md](sakura.md). Obiettivo: i container AR di `user-group-ms`, `user-ms`,
`institution-ms` e `dashboard-bff` servono anche il tenant PNPG.

## Stato di partenza (verificato sul codice)

- Risoluzione del tenant (`X-Tenant-Id`), chiave JWT per tenant, Mongo e storage per tenant sono già
  implementati (Step 2). Si abilitano con la entry `PNPG` nel registry e con `PNPG` tra i tenant supportati.
- Tutti i client REST interni propagano già `X-Tenant-Id` (`user-group-ms` non ha client in uscita).
- I deploy `<env>-ar` puntano già ai container AR: non serve cambiare gli URL dei servizi a valle.
- Il container AR con tenant PNPG usa le stesse risorse PNPG (Cosmos, storage) del container PNPG,
  quindi il parallel run è sicuro.
- Lo switch del traffico PNPG via APIM non fa parte di queste attività (seguirà task dedicato). Finché non
  viene fatto, il traffico PNPG da APIM continua ad arrivare ai container PNPG.

## Attività comuni (ogni microservizio, deploy `<env>-ar`, per dev, uat e prod)

1. `TENANT_SUPPORTED_TENANTS=AR,PNPG`.
2. Aggiungere la entry `PNPG` al registry (`TENANT_REGISTRY_JSON` / `SELFCARE_TENANT_DATA_ISOLATION`),
   copiandola dal deploy `<env>-pnpg`. Le env var referenziate devono avere il suffisso `_PNPG`.
3. Secret PNPG letti dal Key Vault PNPG tramite `key_vault_secret_id`
   (`https://selc-<env_short>-pnpg-kv.vault.azure.net/secrets/<nome>`, come in `auth/<env>-ar/auth.tf`),
   con gli stessi nomi di secret del deploy `<env>-pnpg`.
4. Storage PNPG: aggiungere i data source (storage account e managed identity
   `selc-<env_short>-pnpg-*-managed-identity` in `selc-<env_short>-pnpg-user-managed-identity-rg`),
   aggiungere l'identity in `additional_user_assigned_identity_ids` e la env var del client id `_PNPG`
   (stesso pattern di `onboarding-functions/<env>-shared`).
5. Non modificare i deploy `*-pnpg`: restano disponibili per il rollback.

**Ordine:** `user-group-ms` → `user-ms` → `institution-ms` → `dashboard-bff`. Un servizio viene
abilitato solo dopo i servizi che chiama, così la verifica con tenant PNPG funziona anche a valle.

## user-group-ms (Spring)

- **Codice:** nessuna modifica.
- **Infra** `user-group-ms/<env>-ar/main.tf`:
  - entry `PNPG`: `mongo` (`cosmos-pnpg`, `selcUserGroup`, `MONGODB_CONNECTION_STRING_PNPG`) e `jwt`
    (`JWT_PUBLIC_KEY_PNPG`, audience PNPG);
  - secret dal KV PNPG: `mongodb-connection-string`, `jwt-public-key`;
  - `TENANT_DEFAULT=PNPG` (vedi [Nota JWT](#nota-jwt-app-spring));
  - internal events: restano solo AR, nessuna configurazione PNPG.
- **Nota (preesistente, fuori scope):** l'handler `InternalEvents` usa il repository senza `TenantContext`.

## user-ms (Quarkus)

- **Codice:** nessuna modifica. L'Event Hub resta solo AR come previsto: PNPG oggi non lo usa.
- **Infra** `user-ms/<env>-ar/main.tf`:
  - entry `PNPG` in `local.tenant_registry`:
    - `mongo` (account PNPG, `selcUser`, `MONGODB_CONNECTION_STRING_PNPG`);
    - `jwt` (`JWT_PUBLIC_KEY_PNPG`, audience PNPG);
    - `userRegistry` (`USER_REGISTRY_API_KEY_PNPG`);
    - `storages.products` (storage `pnpgcheckoutst01`,
      `PRODUCTS_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PNPG`);
  - secret dal KV PNPG: `JWT_PUBLIC_KEY_PNPG`, `MONGODB_CONNECTION_STRING_PNPG`,
    `USER_REGISTRY_API_KEY_PNPG`, `TENANT_PNPG_ONE_MAIL_API_KEY`;
  - env `TENANT_PNPG_*` copiate da `<env>-pnpg`: `SELFCARE_URL`, `WEBHOOK_ENABLED=false`, `MAIL_ENABLED`,
    `MAIL_SENDER` e i template id `ACTIVATE`, `DELETE`, `SUSPEND`, `CREATE_SINGLE_ROLE`;
  - non abilitare per PNPG Event Hub né internal events (come oggi);
  - `TENANT_DEFAULT` non serve: l'SDK Quarkus attribuisce già a PNPG i token SPID senza `tenant_id`.

## institution-ms (Spring)

- **Codice:** due flag oggi globali diventano per tenant.
  1. `PEC_NOTIFICATION_DISABLED` (oggi AR=`false`, PNPG=`true`): in
     `OnboardingServiceImpl.isMailNotificationEnabled` il valore va letto per il tenant corrente
     (`PEC_NOTIFICATION_DISABLED_TENANTS=PNPG`). Senza questa modifica, gli onboarding PNPG
     genererebbero `MailNotification` PEC.
  2. `LOGO_URL` (AR `https://<env>.selfcare.pagopa.it/institutions/`, PNPG
     `https://pnpg.<env>.selfcare.pagopa.it/institutions/`): in `InstitutionServiceImpl.getLogo` va
     usato l'URL del tenant corrente (`LOGO_URL_PNPG`).
- **Infra** `institution-ms/<env>-ar/main.tf`:
  - entry `PNPG`:
    - `mongo` (`cosmos-pnpg`, `selcMsCore`, `MONGODB_CONNECTION_STRING_PNPG`);
    - `jwt` e `userRegistry`;
    - `oneMail` (`ONE_MAIL_API_KEY_PNPG`);
    - `pec` (`SMTP_USR_PNPG` / `SMTP_PSW_PNPG`);
    - `storages.products` e `storages.mail-templates` (storage PNPG);
    - nessun `eventHub`, come oggi;
  - storage: nel deploy PNPG le env del client id non hanno suffisso
    (`INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID`, `INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID`). Nella entry
    PNPG del deploy AR vanno usate nuove env `..._PNPG`, valorizzate con la managed identity
    `pnpg-product-storage-blob`;
  - secret dal KV PNPG: `mongodb-connection-string`, `jwt-public-key`, `user-registry-api-key`,
    `onemail-api-key`, `smtp-usr`, `smtp-psw`;
  - `TENANT_DEFAULT=PNPG`;
  - env per i due flag sopra (`PEC_NOTIFICATION_DISABLED_TENANTS=PNPG`, `LOGO_URL_PNPG`).

## dashboard-bff (Spring)

- **Codice:** nessuna modifica. Client interni (`AuthorizationHeaderInterceptor`), storage, PDV,
  token exchange e support sono già per tenant.
- **Infra** `dashboard-bff/<env>-ar/main.tf`:
  - entry `PNPG`:
    - `jwt` e `userRegistry`;
    - `storages.products` e `storages.institution-logos` (`PRODUCTS_STORAGE_CLIENT_ID_PNPG`,
      `INSTITUTION_LOGOS_STORAGE_CLIENT_ID_PNPG`);
    - `tokenExchange` (issuer PNPG, `JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG`, `JWT_TOKEN_EXCHANGE_KID_PNPG`,
      billing);
    - `support` (`SUPPORT_API_KEY_PNPG`, redirect `send.assistenza`, organization `_users_hc_send`);
  - managed identity PNPG `product-storage-blob` e `web-storage-blob`;
  - secret dal KV PNPG: `jwt-public-key`, `user-registry-api-key`, `zendesk-support-api-key`,
    `jwt-exchange-private-key`, `jwt-exchange-kid`;
  - `TENANT_DEFAULT=PNPG`;
  - non portare `JWT_ISSUER=SPID`: è un controllo globale e varrebbe anche per AR;
  - ignorare `PUBLIC_FILE_STORAGE_BASE_URL` e `FEATURE_VIEWCONTRACT_ENABLED`: il codice non li usa.

## Nota JWT (app Spring)

In `selfcare-commons` (`SpidJwtAuthenticationStrategy`) un token SPID senza `tenant_id`, come quelli di
hub-spid-login PNPG, viene attribuito a `tenant.default`. Sui deploy AR il valore è `AR`, quindi una
richiesta con `X-Tenant-Id: PNPG` viene rifiutata con 400. Con `TENANT_DEFAULT=PNPG`:

- il comportamento è lo stesso di user-ms (Quarkus, dove `DEFAULT_TENANT` vale `PNPG` di default) e di
  SELC-4.3;
- `tenant.default` è letto solo dagli strategy JWT;
- prerequisito: i token AR emessi da `auth` contengono sempre `tenant_id`. È già necessario oggi, perché
  user-ms AR li accetta.

## Verifica (per microservizio)

- Il container AR si avvia. Il registry è fail-closed: una configurazione PNPG mancante blocca lo startup.
- Una chiamata diretta al container AR con `X-Tenant-Id: PNPG` e un token PNPG restituisce dati PNPG; le
  chiamate AR restano invariate.

## Fuori perimetro

- Switch APIM: ripuntare al container AR i backend PNPG (`apim_api_bff_dashboard_pnpg`,
  `_modules/apim_external_api/apim_pnpg.tf`). Seguirà task dedicato.
- I chiamanti non sakura nei deploy `*-pnpg` (`onboarding-ms`, `onboarding-bff`, `external-api`) puntano
  ancora ai container sakura `-pnpg-`. Funzionano anche in parallel run, perché usano le stesse risorse
  PNPG. Vanno ripuntati nel rollout dei rispettivi servizi.
