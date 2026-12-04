# MULTI_ONBOARDING — Task Jira

Fonti: `IMPACT_REPORT.md` e
[DR - Gestione multi contratto per singolo prodotto](https://pagopa.atlassian.net/wiki/spaces/SCP/pages/3495526860/DR+-+Gestione+multi+contratto+per+singolo+prodotto).
Dove le due fonti divergono vale il report.

**Ambito:** `institution-ms`, `user-ms`, `user-group-ms`, `dashboard-bff`, `external-api` e i CDC collegati
(`institution-cdc`, `user-cdc`, `user-group-cdc`), più librerie, APIM e dati usati da questi servizi.

**Fuori ambito:** onboarding (`onboarding-ms`, `onboarding-functions`, `onboarding-cdc`, `onboarding-bff`),
`product`, `product-cdc`, `document-ms`, `iam`, `delegation-cdc`, consolidamento degli enti duplicati.

**Regola comune:** senza `institutionType`, le API retrocompatibili usano l'ultimo onboarding.

## 0. Prerequisiti

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| COM-01 | Decidere come user-ms e user-group-ms ricavano l'ultimo onboarding | Non hanno un client verso institution-ms e il `createdAt` dei ruoli non è affidabile. Scegliere: tipo risolto dai chiamanti oppure nuovo client verso institution-ms. | — |
| COM-02 | Verificare `exchangeVersion` nell'SDK product | Il modello `Product` di `selfcare-onboarding-sdk-product` non ha `exchangeVersion`: verificare che arrivi con le modifiche del dominio product. | — |

## 1. institution-ms

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| INST-01 | Rimuovere l'indice unico su `OnboardingEntity.productId` | Togliere `@Indexed(unique = true)`: non è applicato e crea ambiguità. Nessun nuovo indice, l'unicità resta nel codice. | — |
| INST-02 | Salvare una seconda adesione con tipo diverso | `POST /institutions/{id}/onboarding`: cercare l'adesione per prodotto + `institutionType`. Oggi un tipo diverso dà errore 500. | — |
| INST-03 | Rendere atomico l'inserimento dell'adesione | Sostituire lettura + aggiunta con una scrittura condizionata su prodotto + `institutionType`, per evitare duplicati concorrenti. | INST-02 |
| INST-04 | PEC solo per adesioni non PT | Decidere la PEC sull'adesione appena salvata; tenere il prodotto in `MailNotification` finché esiste un'adesione diversa da PT. | INST-02 |
| INST-05 | Cancellare una sola adesione | `DELETE /institutions/{id}/products/{productId}`: aggiungere `institutionType` e segnare `DELETED` solo quell'adesione. | INST-04 |
| INST-06 | Aggiornare `createdAt` di una sola adesione | `PUT /institutions/{institutionId}/created-at`: aggiungere `institutionType` a `CreatedAtRequest`. | — |
| INST-07 | Aggiornare fatturazione e origine di una sola adesione | `PUT /institutions/{id}`: aggiungere `institutionType` a `OnboardingPut`. | — |
| INST-08 | Restituire tutte le adesioni dell'ente | `GET /institutions/{institutionId}/onboardings`: rimuovere la proiezione `$elemMatch` e aggiungere il filtro opzionale `institutionType`. | — |
| INST-09 | Filtro per tipo nella lettura dell'ente | `GET /institutions/{id}` e `GET /institutions`: filtro opzionale; senza tipo, tipo e origine dall'ultimo onboarding (oggi dalla prima adesione). | — |
| INST-10 | Tipo nei prodotti dell'ente | `GET /institutions/{id}/products`: aggiungere `institutionType` a `InstitutionProduct`. | — |
| INST-11 | Ultimo onboarding negli enti per prodotto | `GET /institutions/products/{productId}`: la mappa per prodotto deve contenere l'ultimo onboarding. | — |
| INST-12 | Filtro per tipo nella verifica adesione | `HEAD /onboarding/verify` e HEAD deprecati: filtro opzionale, così un'adesione PSP non blocca la PT. | — |
| INST-13 | Allineare gli endpoint deprecati | `.../billing` e `/bulk/institutions`: usare l'ultimo onboarding. `/external/institutions/{externalId}/products`: aggiungere il tipo. | — |
| INST-14 | Ricavare correttamente `fromType` e `toType` | Alla creazione della delega i tipi vengono dalla prima adesione (`InstitutionMapper`): verificare e usare l'adesione corretta. | — |
| INST-15 | Unicità e riattivazione delle deleghe per tipo | `POST /delegations` e `/delegations/from-taxcode`: includere `fromType` e `toType` nei controlli. | — |
| INST-16 | Deleganti e delegati filtrati per tipo | `GET /delegations/delegators/{id}` e `/delegates/{id}`: mostrare solo l'adesione del tipo della delega. | — |
| INST-17 | Filtri per tipo nelle liste deleghe | `GET /delegations`, `/v2/delegations`, `/v2/delegations/delegations-with-pagination`: filtri opzionali `fromType` e `toType`. | — |
| INST-18 | Rigenerare OpenAPI e aggiornare i client | Rigenerare la specifica e aggiornarne le copie in dashboard-bff ed external-api. | INST-02…17 |
| INST-19 | Test Cucumber PSP + PT | Due adesioni sullo stesso ente: operazioni per tipo, regola dell'ultimo onboarding, inserimento concorrente. | INST-02…17 |

## 2. institution-cdc

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| ICDC-01 | Verificare gli eventi con più adesioni per prodotto | Controllare che `InstitutionUpdatedEvent` non cambi comportamento con due adesioni allo stesso prodotto. | INST-02 |
| ICDC-02 | Ignorare modifiche solo su `institutionType` | Non generare eventi quando cambia solo `institutionType` (aggiornamento massivo). | — |

## 3. user-ms e `selfcare-user-sdk-model`

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| USER-01 | Aggiungere `institutionType` a `OnboardedProduct` | In `selfcare-user-sdk-model`: nuovo campo, `partnerTechRole` deprecato. Rilasciare e aggiornare in user-ms e user-cdc. | — |
| USER-02 | Filtri e aggiornamenti per tipo | Aggiungere `institutionType` a `OnboardedProductFilter`, ai filtri sugli array per stato e cancellazione e alle ricerche di ruolo. | USER-01 |
| USER-03 | Validare i ruoli sul mapping del tipo | Usare `getRoleMappings(institutionType)` al posto di `validateProductRole`/`getAllRoleMappings()`, anche nei controlli multiruolo. | USER-01 |
| USER-04 | Ruoli da onboarding per tipo | `POST /users/{userId}/onboarding`: tipo in `AddUserRoleDto.Product`; un nuovo `MANAGER` cancella solo i ruoli dello stesso tipo. | USER-02 |
| USER-05 | Creazione utente con tipo | `POST /users/{userId}` e `POST /users`: tipo in `CreateUserDto.Product`; il controllo «ruolo diverso» vale per tipo. | USER-02, USER-03 |
| USER-06 | Cambio stato per tipo | `PUT /users/{id}/status` e `.../product/{pid}/status`: filtrare per tipo e usare il `tokenId` dell'adesione giusta. | USER-02 |
| USER-07 | Cancellazione ruolo per tipo | `DELETE /users/{userId}/institutions/{iid}/products/{pid}`: agire solo su ruolo e `tokenId` del tipo. | USER-02 |
| USER-08 | Sincronizzazione amministratori per tipo | `PUT /institutions/{id}/products/{pid}/users`: tipo in `UpdateProductUsersDto`; non toccare gli admin dell'altro tipo né i loro gruppi. | USER-02 |
| USER-09 | Cancellazione utenti di una sola adesione | `DELETE /institutions/{id}/products/{pid}/users`: solo utenti del tipo; tipo in `DeletedUserCountResponse`. | USER-02 |
| USER-10 | Correggere l'aggiornamento di `createdAt` | `PUT /institutions/{id}/products/{pid}/created-at`: sostituire `products.$[]` con filtri su prodotto e tipo. | USER-02 |
| USER-11 | `/authorize` per tipo | Un `ADMIN` su un tipo non deve risultare autorizzato sull'altro. | USER-02 |
| USER-12 | Ruoli e azioni per tipo nella vista utente-ente | `GET /users/{userId}/institutions/{institutionId}`: tipo in `OnboardedProductWithActions`, ruoli e azioni separati. | USER-02 |
| USER-13 | Conteggi e check-user per tipo | `.../users/count` e `.../check-user`: parametro opzionale; senza tipo, ultimo onboarding. Tipo in `UsersCountResponse`. | USER-02, COM-01 |
| USER-14 | Filtri opzionali su `GET /users/{id}` | Aggiungere i filtri `institutionId`, `productId` e `institutionType`. | USER-02 |
| USER-15 | Tipo nelle letture utenti | `GET /users`, `/users/ids`, `/users/emails`, `/users/{userId}/institution/{institutionId}`, `/institutions/{id}/users`, `/institutions/{id}/user-institutions`: filtro e campo (`OnboardedProductResponse`). | USER-02 |
| USER-16 | ID notifica univoco per tipo | `GET /users/notification`: tipo nell'ID e in `UserNotificationResponse`, per evitare collisioni. | UCDC-01 |
| USER-17 | Email filtrabili per tipo | `POST /institutions/{id}/send-mail`: tipo in `SendInstitutionMailDto`. | USER-02 |
| USER-18 | Tipo negli eventi `sc-users` | Aggiungere `institutionType` a Event Hub `sc-users`, webhook `SC-Users` e reinvio `POST /events/sc-users`. | UCDC-01 |
| USER-19 | Rigenerare OpenAPI e specifiche APIM | Rigenerare la specifica, aggiornare a mano `api/internal_user_api/v1` e le copie in dashboard-bff ed external-api. | USER-02…18 |
| USER-20 | Test Cucumber PSP + PT | Ruoli PSP e PT dello stesso utente restano separati in scritture, stato, cancellazione e `/authorize`. | USER-02…18 |

## 4. user-cdc e `selfcare-user-sdk-event`

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| UCDC-01 | Tipo negli eventi utente | In `selfcare-user-sdk-event`: tipo negli eventi utente e FD e in `uniqueIdNotification`. Rilasciare e aggiornare in user-ms e user-cdc. | USER-01 |
| UCDC-02 | Raggruppare i ruoli per tipo | `groupingProduct*`: chiave prodotto + `institutionType` + ruolo, così ruoli uguali su tipi diversi non vengono fusi. | UCDC-01 |
| UCDC-03 | Ruoli degli aggregati per tipo | Propagare i ruoli con la delega EA e il tipo dell'aggregato; passare il tipo alle chiamate dei gruppi aggregatori. | UCDC-01, UG-05 |
| UCDC-04 | Ignorare modifiche solo su `institutionType` | Non emettere eventi quando cambia solo `institutionType`. | — |

## 5. user-group-ms

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| UG-01 | Aggiungere `institutionType` ai gruppi | Campo in `UserGroupEntity`, DTO, risposte e criteri di ricerca. | — |
| UG-02 | Mantenere il tipo negli aggiornamenti | Il costruttore di copia di `UserGroupEntity` deve copiare il tipo, altrimenti ogni modifica lo cancella. | UG-01 |
| UG-03 | Unicità del nome per tipo | `POST` e `PUT /v1/user-groups`: controllo nel codice su tenant, ente, prodotto, tipo e nome. Tipo obbligatorio in creazione. | UG-01 |
| UG-04 | Filtro per tipo nella lista gruppi | `GET /v1/user-groups`: filtro opzionale; senza tipo, ultimo onboarding. | UG-01, COM-01 |
| UG-05 | Gruppi aggregatori per tipo | `PUT` e `DELETE /v1/user-groups/members`: usare il tipo, per non unire membri PSP e PT e non fallire con due gruppi. | UG-01 |
| UG-06 | Rimozione membro per tipo | `DELETE /v1/user-groups/members/{memberId}`: parametro opzionale `institutionType`. | UG-01 |
| UG-07 | Rigenerare OpenAPI e aggiornare i client | Aggiornare le copie in dashboard-bff e `internal.json` di user-cdc. | UG-01…06 |
| UG-08 | Test Cucumber PSP + PT | Gruppi PSP e PT dello stesso ente restano separati, anche nei gruppi aggregatori. | UG-01…06 |

## 6. user-group-cdc

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| UGCDC-01 | Tipo negli eventi `sc-usergroups` | Aggiungere `institutionType` a `UserGroupNotificationToSend`. | UG-01 |
| UGCDC-02 | Ignorare modifiche solo su `institutionType` | Non emettere eventi quando cambia solo `institutionType`. | — |

## 7. dashboard-bff

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| DASH-01 | Permessi per tipo | Aggiungere `institutionType` a `FilterAuthorityDomain` e passarlo a user-ms; per i gruppi usare il tipo del gruppo. | USER-11 |
| DASH-02 | Token Exchange v2 | Con `exchangeVersion: "v2"`, emettere `organization.institutionTypes[]` con ruoli e gruppi per tipo. | COM-02, USER-15, UG-04 |
| DASH-03 | Token Exchange v1 con ultimo onboarding | `/v2/token/exchange` e `/v2/products/{productId}/back-office`: formato invariato, solo ruoli e gruppi dell'ultimo onboarding. | USER-15, UG-04 |
| DASH-04 | Token fatturazione con ultimo onboarding | `/v2/token/exchange/fatturazione`: per ogni prodotto, ruoli e gruppi dell'ultimo onboarding. | DASH-03 |
| DASH-05 | Ruolo e azioni per tipo nella vista ente | `GET /v2/institutions/{institutionId}` e `GET /v1/institutions/{institutionId}`: legare ruolo e azioni a prodotto + tipo. | USER-12 |
| DASH-06 | Aggiunta e modifica utenti per tipo | `POST`/`PUT /v2/institutions/{id}/products/{pid}/users[/{userId}]`: validare i ruoli sul tipo richiesto e passarlo a user-ms. | USER-05 |
| DASH-07 | Sospensione, attivazione e cancellazione per tipo | `/v2/users/{userId}/suspend`, `/activate`, `DELETE /v2/users/{userId}`: agire e pulire i gruppi solo sul tipo. | USER-06, USER-07 |
| DASH-08 | Liste utenti per tipo | `/v2/users/institution/{id}` e `/v2/users/all/institution/{id}`: una riga per prodotto + tipo; correggere `getLatestProduct`. | USER-15 |
| DASH-09 | Tipo nel dettaglio utente | `/v2/institutions/{id}/users/{userId}` e `/v2/institutions/all/{id}/users/{userId}`: tipo in `ProductRoleInfoResource`. | USER-15 |
| DASH-10 | Conteggi e check-user per tipo | Passare il tipo a user-ms; `check-user` non deve bloccare un utente PSP sull'adesione PT. | USER-13 |
| DASH-11 | Creazione gruppo con tipo | `POST /v2/user-groups`: tipo opzionale (default ultimo onboarding); membri validati sul tipo. | UG-03 |
| DASH-12 | Gruppi e membri filtrati per tipo | Modifica, membri, dettaglio e liste di `/v2/user-groups`: filtrare per il tipo del gruppo e restituirlo. | UG-04 |
| DASH-13 | Documenti e allegati per tipo | `.../attachment/status` e `/v1/documents/institutions/{id}/products/{pid}[/document]`: tipo opzionale. | INST-08 |
| DASH-14 | Tipo nella creazione della delega | `POST /v1/delegations`: tipo opzionale nella richiesta. | INST-14, INST-15 |
| DASH-15 | Filtri minori per tipo | Onboarding pending, `/v1/documents/status`, deleghe in `/partners`, liste enti: filtro o campo opzionale. Priorità bassa. | INST-17 |
| DASH-16 | Rigenerare OpenAPI | Rigenerare la specifica con `SwaggerConfigTest` dopo le modifiche alle API. | DASH-01…15 |
| DASH-17 | Test Cucumber PSP + PT | Token, permessi, utenti e gruppi dei due tipi restano isolati. | DASH-01…15 |

## 8. external-api

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| EXT-01 | Contratto per tipo | `GET /v2/institutions/{institutionId}/contract`: parametro opzionale `institutionType`; senza tipo, ultimo onboarding. | INST-08 |
| EXT-02 | `getUserInfo` v3 | Nuovo `POST /v3/users`: una voce per adesione, con `institutionType`. | USER-15 |
| EXT-03 | `getUserInfo` v2 con ultimo onboarding | `POST /v2/users`: scegliere per data dell'adesione (non del ruolo) e prendere la fatturazione dalla stessa adesione. | INST-08 |
| EXT-04 | Utenti dell'ente per tipo | `GET /v2/institutions/{id}/users`: filtro opzionale passato a user-ms. | USER-15 |
| EXT-05 | Prodotti dell'ente dall'ultimo onboarding | `GET /v2/institutions/{id}/products`: template di contratto e ruoli dal tipo dell'ultimo onboarding. | INST-08 |
| EXT-06 | `GET /v2/institutions` con ultimo onboarding | Endpoint deprecato: stato, tipo e fatturazione dall'ultimo onboarding. | INST-09 |
| EXT-07 | Tipo nei prodotti utente | `GET /v2/users`: campo `institutionType` per prodotto. | USER-15 |
| EXT-08 | Tipo in `POST /v2/onboarding/users` | Tipo opzionale; senza tipo, ultimo onboarding. | USER-05 |
| EXT-09 | `onboarded-product` con ultimo onboarding | `GET /v2/users/{id}/onboarded-product`: ruolo e data dall'ultimo onboarding. Priorità bassa. | USER-15 |
| EXT-10 | Rigenerare specifica e client | Rigenerare `swagger/api-docs.json` e aggiornare `api-selfcare-{user,core}-docs.json`. | EXT-01…09 |

## 9. APIM e Bruno

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| APIM-01 | Pubblicare `ms_external_api/v3` | `remove_v_and_tags.cjs` farebbe collidere `/v3/users` con `/v2/users`: nuova versione APIM con merge, step nei workflow e Optic. | EXT-02 |
| APIM-02 | Aggiornare le specifiche unite | Per ogni ambiente: `ms_external_api/v2`, `ms_internal_api/v1`, `selfcare_support_service/v1`, `external_api_contract/v1`, `external_api_for_pnpg/v2`, `pnpg_support_service/v1`. Merge di external-api a mano. | INST-18, USER-19, EXT-10 |
| APIM-03 | Aggiornare Bruno | `getContract`, `getInstitutionUsers*`, `getInstitutionProducts`, `UserV2/getUserInfo`, `UserV2/getUserInstitution`, `Support/getUserById`; nuovo `UserV3/getUserInfo`; collection Newman in CI. | APIM-01, APIM-02 |

## 10. Aggiornamento massivo dei dati

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| MIG-01 | Preparare il batch | Batch ripetibile per tenant AR e PNPG, a lotti, con prova senza scritture e report, sul modello dello script `tenantId`. Non aggiorna `updatedAt`. | — |
| MIG-02 | Tipo sulle adesioni | Completare `Institution.onboarding[].institutionType` dove manca. | MIG-01 |
| MIG-03 | Tipo sui ruoli utente | Completare `userInstitutions.products[].institutionType`. | MIG-02, USER-01 |
| MIG-04 | Tipo sui gruppi | Completare `UserGroups.institutionType`. | MIG-02, UG-01 |
| MIG-05 | Eseguire e correggere i casi incerti | Eseguire per ambiente e tenant; correggere a mano i casi senza una fonte certa del tipo. | MIG-02…04, ICDC-02, UCDC-04, UGCDC-02 |

## 11. Rilascio

| ID | Titolo | Descrizione | Dipende da |
|---|---|---|---|
| REL-01 | Flag di attivazione | Flag per filtri per tipo, seconda adesione e token v2, configurati in `infra/resources/<app>`. | — |
| REL-02 | Rilascio in fasi | 1) scrittura del tipo; 2) aggiornamento massivo; 3) attivazione dei flag. | REL-01, MIG-05 |
| REL-03 | Coordinare il passaggio con prod-pagopa | Concordare token v2, `getUserInfo` v3 e uso di `institutionType` negli eventi. | DASH-02, EXT-02 |
| REL-04 | Monitoraggio endpoint toccati | Disponibilità ≥ 99,9% e p95 < 500 ms su `getContract`, `getUserInfo` v3, `users/{id}`, `/v2/token/exchange`. | — |
| REL-05 | Documentazione e Privacy Review | Aggiornare `docs/apps/*` e la Privacy Review. | — |
