# contracts_crm delegations migration (SELC-9799)

`migrate_crm_delegations.py` creates the `MEMBERSHIP` and `RECIPIENT` delegations described by
the `contracts_crm` extract, so that the billing relations between pagoPA PSPs live in Self Care
instead of the file.

In `contracts_crm` every row describes a PSP by three institution codes (`pagopa-psp-N`):

* `contract_id` — the PSP itself;
* `membership_id` — the institution whose volumes the PSP's ones are added to;
* `recipient_id` — the institution that receives the PSP's invoices.

Every row becomes two `prod-pagopa` delegations from the PSP (`from`) to the referenced
institution (`to`): `MEMBERSHIP` for `membership_id`, `RECIPIENT` for `recipient_id`. When a
reference is the PSP itself (the default), the delegation goes from the PSP to itself: every PSP
gets both relations, so the whole `contract_id`/`membership_id`/`recipient_id` triple lives in Self
Care.

## Before running it

The codes are linked to institutions through `idSeq`: `pagopa-psp-N` is the institution of the
tenant with `idSeq` N. `idSeq` is a string (as written in the file by the idSeq migration, or with
at least two digits when given by institution-ms) and is compared by number: `pagopa-psp-9` and
`pagopa-psp-09` both match an `idSeq` `"9"` or `"09"`. Run the
[idSeq migration](../id-seq-migration/README.md) (SELC-9790) first,
in the same environment, and check it with its `--verify`.

Before that, `--file-only` checks the file alone (references, repeated codes, chains) without
reading the database: every delegation the file asks for is reported as `IN_FILE`.

## What it checks

### The file (blocking)

* every `membership_id` and `recipient_id` is the `contract_id` of a row of the same file
  (`REFERENCE_NOT_IN_FILE`);
* every `contract_id` is `pagopa-psp-N` (`INVALID_CONTRACT_ID`) and its number appears once
  (`DUPLICATE_CONTRACT_ID`). Codes are compared by number: the CRM writes the ones below 10 with a
  leading zero (`pagopa-psp-01`), which is the same code as `pagopa-psp-1`.

If any of these problems is found, `--apply` writes nothing: the problems are listed on screen and
in `<report>_file_problems.csv` (line, contract_id, column, value, problem). The dry run still
writes the full report.

### Each row and delegation type

Every row gives two lines of the report, one per type:

| Outcome | Meaning | Written |
| --- | --- | --- |
| `IN_FILE` | Only with `--file-only`: the file asks for this delegation; institutions not checked | no |
| `CREATE` | A new `ACTIVE` delegation | yes |
| `REACTIVATE` | The same delegation exists `DELETED`: it becomes `ACTIVE` again, as `POST /delegations` does | yes |
| `ALREADY_ACTIVE` | The same delegation is already `ACTIVE` (e.g. re-run) | no |
| `INVALID_REFERENCE` | The reference is not a `contract_id` of the file (see above) | no |
| `UNRESOLVED_FROM` / `UNRESOLVED_TO` | The PSP or the referenced institution cannot be found: no institution with that `idSeq` (`CRM_CODE_NOT_ASSIGNED`), more than one, also with the number written in two ways (`ID_SEQ_DUPLICATED`), or one with another tax code than the row (`TAX_CODE_MISMATCH`) | no |
| `SAME_INSTITUTION` | Two different codes lead to the same institution | no |
| `CONFLICT_OTHER_ACTIVE` | The PSP already has an `ACTIVE` delegation of the same type to another institution (also when the expected one is `ACTIVE` too): it is left as it is (the API would answer 409) | no |
| `CHANGED_SINCE_PLAN` | With `--apply`, the delegations of the PSP changed while the script was running | no |

A `CHAIN` note marks a delegation to an institution whose own reference of the same type is
another institution (A → B, but B → C): it is created as written in the file, to be checked.

With `--apply` the `apply_status` column tells what happened to each delegation to write:
`WRITTEN`, `SKIPPED` (`CHANGED_SINCE_PLAN`), `FAILED` (the write that stopped the run) or
`NOT_ATTEMPTED`.

## What it writes

The document `POST /delegations` of institution-ms would save: `tenantId`, `from`/`to`, names
(`description` of the institutions, `institutionFromRootName` from the PSP's
`parentDescription`), tax codes, `fromType`/`toType` (institution type of the `prod-pagopa`
onboarding), `productId: prod-pagopa`, `type`, `status: ACTIVE`, `createdAt` (ISO string, as
institution-ms stores dates), `isTest` when one of the institutions is a test one, `_class`.
The id is a UUID derived from product, type, `from` and `to`, so a delegation is never inserted
twice. The stored `delegation` flag of the institutions is not changed: the API computes it from
the `PT`, `AOO` and `EA` delegations.

delegation-cdc publishes one `sc-delegations` event (and the webhook notification) for every
delegation created or reactivated, as for the ones created through the API.

## Safety properties

* **Dry run by default.** Without `--apply` nothing is written; every run writes the report.
* **Report first.** The report is written before the first write (an unwritable path stops the
  run with nothing written) and again at the end, also when an error stops the run.
* **Idempotent and resumable.** Before every write the script checks again that the PSP has no
  `ACTIVE` delegation of that type; the ids are deterministic. A re-run after an interruption
  only writes what is missing.
* **Counted on the data.** After `--apply` the script reads back every delegation it wrote and
  reports the ones that are not `ACTIVE`, and the PSPs that meanwhile got another `ACTIVE`
  delegation of the same type.
* **Concurrent changes.** As for the API, the check before a write cannot exclude a delegation
  created at the same moment by someone else (Cosmos DB cannot add a unique index to the
  collection): the check after the write reports it. Run the script when nobody changes these
  delegations, e.g. outside working hours.
* **Tenant checks.** `--account-name` must match `MONGO_HOST` and belong to `--tenant`; every query
  is restricted to the tenant. The run stops if some institution or delegation has no `tenantId`.
* **Throttling-aware.** Requests are retried with backoff when Cosmos DB answers 16500.

The CSV and the reports contain tax codes and names; the extract also contains e-mail addresses:
keep them out of the repository (`.gitignore` ignores `*.csv` in this folder).

## Usage

```bash
# 0. Any time, also before the idSeq migration: check the file alone (no MONGO_HOST needed)
python3 migrate_crm_delegations.py --file-only --csv contracts_crm.csv

export MONGO_HOST="<connection string of the tenant's Cosmos account>"
ACCOUNT_NAME="selc-d-cosmosdb-mongodb-account"

# 1. See what would happen and share the report
python3 migrate_crm_delegations.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv

# 2. Write
python3 migrate_crm_delegations.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv --apply

# 3. Check: a new dry run must report only ALREADY_ACTIVE, and exit 0
python3 migrate_crm_delegations.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv
```

Exit codes: `0` every delegation is in place or would be written; `1` problems of the file,
rows that cannot be migrated (unresolved, conflicts, changed since the plan), delegations not
`ACTIVE` or in conflict after `--apply`; `2` invalid arguments or errors.

## Options

* `--tenant AR|PNPG` (required unless `--file-only`) — tenant owning the database reachable
  through `MONGO_HOST`.
* `--account-name <name>` (required unless `--file-only`) — expected Cosmos account; `local` for a
  MongoDB on localhost.
* `--csv <file>` (required) — `contracts_crm` extract; columns `contract_id`, `tax_code`,
  `membership_id`, `recipient_id` are required, `name` is copied to the report. Empty rows are
  skipped.
* `--delimiter <char>` — CSV delimiter (default `,`).
* `--encoding <name>` — CSV encoding (default `utf-8-sig`; `cp1252` for an Excel export).
* `--database <name>` — institution-ms database (default `selcMsCore`).
* `--report <file>` — report path.
* `--apply` — perform the writes.
* `--file-only` — check the file alone, without the database (cannot be used with `--apply`);
  default report `crm_delegations_file_check_<timestamp>.csv`.
* `--batch-size <n>` — institutions or delegations read per request (default `200`).

Requires `pymongo` (`pip install pymongo`).

## Tests

```bash
python -m unittest test_migrate_crm_delegations -v

# also on a real MongoDB (a throwaway database `crm_delegations_test` is created and dropped)
docker run -d --rm --name crm-delegations-mongo -p 27019:27017 mongo:7.0
CRM_DELEGATIONS_TEST_MONGO_URI=mongodb://localhost:27019/ python -m unittest test_migrate_crm_delegations -v
docker stop crm-delegations-mongo
```
