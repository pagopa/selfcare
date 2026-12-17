# Rollout multitenant microservizi sakura

Obiettivo: Abilitare il tenant PNPG sui container esistenti utilizzati già dal tenant AR.

## Linee guida

- I container esistenti utilizzati già dal tenant AR vengono configurati per iniziare a processare anche le richieste del tenant PNPG
- I deploy dedicati a PNPG vengono mantenuti in caso serva fare rollback delle modifiche
- Quando un microservizio chiama un altro microservizio di selfcare, il tenantId viene propagato
- Le risorse esterne (storage, db, pdv, etc...) devono essere configurate su ogni microservizio per separare correttamente i due tenant AR e PNPG
- Se il tenantId è AR, verranno chiamati i container di AR con tenantId AR
- Se il tenantId è PNPG, verranno chiamati i container di AR ma con tenantId PNPG
- Questa specifica viene applicata al momento solo ai microservizi sakura: dashboard-bff, institution-ms, user-ms e user-group-ms
- Assumere che altri microservizi di selfcare (oltre quelli di sakura) siano stati già adeguati per gestire anche il tenantId PNPG
- Fare solo le modifiche minime necessarie per raggiungere l'obiettivo
- Non scrivere test aggiuntivi per il momento, seguirà task dedicato
- Ignorare lo switch tramite APIM, seguirà task dedicato
