# idSeq migration (SELC-9790)

`migrate_id_seq.py` gives an `idSeq` to the institutions that existed before the automatic
assignment (SELC-9789), keeping the CRM codes already issued.

`idSeq` is the progressive number of the CRM code: `contracts-crm-ms` builds the full code from
product, institution type and `idSeq` (`pagopa-psp-382` has `idSeq` `"382"`, `pagopa-psp-09` has
`"09"`). `idSeq` is a string, so that the code can be rebuilt as it is. institution-ms gives the
next value of the tenant counter, with at least two digits (`"09"`, `"10"`), to every new
institution once the tenant is listed in `INSTITUTION_ID_SEQ_TENANTS`; this script must run first,
otherwise new numbers would overlap the issued ones.

## What it does

For one tenant (one Cosmos account and its `selcMsCore` database):

1. **Imports the issued codes** from a `contracts_crm` extract (CSV): the digits after the last `-`
   of `contract_id`, as written (`pagopa-psp-09` gives `"09"`), become the `idSeq` of the pagoPA
   PSP with the row's `tax_code`.
2. **Initializes the counter** `InstitutionCounters` / `{ _id: "idSeq", tenantId, value }` to the
   highest number found in the CSV or already stored. Numbers of rows without a matching
   institution count too: they are issued CRM codes and must never be given again.
3. **Numbers the other institutions** of the tenant that still have no `idSeq`, taking the next
   values of the counter, written with at least two digits like institution-ms (`"09"`, `"10"`).

Numbers are compared by value (`"9"` and `"09"` are the same number): the counter, the highest
number and the checks on numbers already used. The codes of the same institution are compared as
written (`pagopa-psp-9` and `pagopa-psp-09` are two different CRM codes).

### Matching a CSV row to an institution

The CRM codes of the extract belong to pagoPA PSPs: a row is imported only into an institution of
the tenant with the row's `tax_code` and an onboarding to `prod-pagopa` as `PSP`
(`onboarding[].productId` and `onboarding[].institutionType`, whatever its status).

* If there is one such PSP, the code goes to it. When other institutions share the tax code, the
  row is flagged with `PSP_SELECTED` in the report, so it can be checked; those institutions are
  numbered in step 3.
* If several pagoPA PSPs share the tax code, the code goes to the parent, the only one without
  `subunitCode`; the row is flagged with `PARENT_SELECTED`, and the subunits are numbered in
  step 3. If there is no single parent, the row is a conflict.
* If no institution has the tax code (`NOT_FOUND`), or none of them is a pagoPA PSP
  (`NO_PAGOPA_PSP`), nothing is imported; the number is still reserved.
* In both cases, if some institution stores the same tax code with lower case letters or
  surrounding spaces (the CSV ones are trimmed and upper-cased), the row is `TAX_CODE_MISMATCH`
  instead: nothing is imported either, and the note shows the stored values, so the data can be
  fixed and the script run again.

### Report

Every run, also a dry run, writes one line per CSV row (`--report`, by default
`id_seq_report_<tenant>_<timestamp>.csv` in the current directory) with the outcome, the
institution ids and a note. Only `contract_id`, `tax_code` and `name` are copied from the CSV.

| Outcome | Meaning | Written |
| --- | --- | --- |
| `IMPORT` | The row's code becomes the institution's `idSeq` | yes |
| `ALREADY_SET` | The institution already has that `idSeq`, written the same way (e.g. re-run) | no |
| `NOT_FOUND` | No institution of the tenant has that tax code; the number is still reserved | no |
| `NO_PAGOPA_PSP` | Institutions have that tax code, but none is a pagoPA PSP; the number is still reserved | no |
| `TAX_CODE_MISMATCH` | No pagoPA PSP has that exact tax code, but some institution stores it with lower case letters or spaces; the number is still reserved | no |
| `MISSING_TAX_CODE` / `INVALID_CONTRACT_ID` | The row has no tax code / no number after the last `-` | no |
| `CONFLICT_AMBIGUOUS_TAX_CODE` | Several pagoPA PSPs with the tax code and no single parent among them | no |
| `CONFLICT_SAME_INSTITUTION_DIFFERENT_CODES` | The CSV gives different codes to the same institution (or tax code), also the same number written differently (`09` and `9`) | no |
| `CONFLICT_SAME_NUMBER_DIFFERENT_INSTITUTIONS` | The CSV gives the same number to different institutions (or tax codes) | no |
| `CONFLICT_EXISTING_DIFFERENT_ID_SEQ` | The institution already has another `idSeq`, also the same number written differently or stored as a number | no |
| `CONFLICT_NUMBER_ALREADY_USED` | Another institution already stores that number (also for rows without a matching institution) | no |

`MISSING_TAX_CODE` and `INVALID_CONTRACT_ID` also cover numbers outside the range of the
institution-ms counter, a Java `Long` (1 to 9223372036854775807).

The institutions involved in a conflict are not numbered in step 3: they keep no `idSeq` until the
conflict is solved (in the CSV or in the data) and the script is run again.

The rows with no pagoPA PSP to import into are written again, alone, to a file of their own (also
when they are a conflict), and their count is highlighted on screen: `NOT_FOUND` rows to
`<report>_not_found.csv`, `NO_PAGOPA_PSP` rows to `<report>_no_pagopa_psp.csv`,
`TAX_CODE_MISMATCH` rows to `<report>_tax_code_mismatch.csv`. Their numbers are reserved anyway,
but they may hide data problems to check with the business (e.g. tax codes that lost their leading
zeros in the extract, institutions registered with another tax code, PSPs not onboarded to pagoPA,
or tax codes stored in lower case). Each file is written only when there are such rows.

The report contains tax codes and the input CSV contains personal e-mail addresses: keep both out
of the repository (`.gitignore` ignores `*.csv` in this folder).

## Safety properties

* **Dry run by default.** Nothing is written unless `--apply` is passed.
* **Never overwrites.** Every write matches only institutions without `idSeq`: re-running the
  script, also after an interruption, resumes where it stopped. An interruption while numbering can
  leave gaps in the sequence (numbers reserved but not written), never duplicates.
* **The counter only grows.** It is set with `$max` and advanced with `$inc`, the same atomic
  operation used by the service. The run stops before writing if the numbering would go beyond
  the range of the institution-ms counter (a Java `Long`).
* **Tenant checks.** `--account-name` must match `MONGO_HOST` and belong to `--tenant`; every query
  is restricted to the tenant's institutions. The run stops before writing if some institution has
  no `tenantId` (run `backfill_tenant_id.py` first) or if the counter belongs to another tenant.
* **Throttling-aware.** Reads go in pages of `--batch-size` institutions ordered by `_id`, writes in
  batches of the same size; every request is retried with backoff when Cosmos DB answers 16500
  (request rate too large). The results are counted on the stored data, not on the write results.

## Usage

Once per environment (DEV → UAT → PROD) and tenant, with the connection string of that tenant's
account (SELC-9791):

```bash
export MONGO_HOST="<connection string of the tenant's Cosmos account>"
ACCOUNT_NAME="selc-d-cosmosdb-mongodb-account"

# 1. See what would happen and share the report
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv

# 2. Write
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv --apply

# 3. Check that every institution has a unique idSeq, stored as a string of digits, that no CSV
#    conflict is left and that the counter is not behind the CSV or the stored values
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv --verify
```

Only when `--verify` exits `0`, add the tenant to `INSTITUTION_ID_SEQ_TENANTS` in the
institution-ms stacks of that environment. It needs the same CSV used for the migration: a
conflict on an institution that already has an `idSeq` (e.g. a different stored value) can only
be seen by comparing the data with the CSV.

Once the new setting is deployed, run steps 2 and 3 again. Institutions created between the last
`--apply` and the deploy have no `idSeq`, and the service never numbers an existing institution:
the second run numbers them. It is safe while the service is assigning numbers, because both take
them from the same counter (`$max` never lowers it, `$inc` is atomic) and the script only writes
institutions without `idSeq`.

Exit codes: `0` success; `1` conflicts in the report, institutions still without `idSeq` after
`--apply`, or problems found by `--verify`; `2` invalid arguments or errors.

## Options

* `--tenant AR|PNPG` (required) — tenant owning the database reachable through `MONGO_HOST`.
* `--account-name <name>` (required) — expected Cosmos account; `local` for a MongoDB on localhost.
* `--csv <file>` (required) — `contracts_crm` extract; columns `contract_id` and `tax_code` are
  required, `name` is copied to the report, the others are ignored.
* `--delimiter <char>` — CSV delimiter (default `,`).
* `--database <name>` — institution-ms database (default `selcMsCore`).
* `--report <file>` — report path.
* `--apply` — perform the writes.
* `--batch-size <n>` — institutions read or updated per request (default `500`); lower it if
  Cosmos DB keeps throttling. In PROD run outside peak hours.
* `--verify` — check only, see above.

Requires `pymongo` (`pip install pymongo`).

## Tests

```bash
python -m unittest test_migrate_id_seq -v

# also on a real MongoDB (a throwaway database `id_seq_migration_test` is created and dropped)
docker run -d --rm --name id-seq-mongo -p 27018:27017 mongo:7.0
ID_SEQ_TEST_MONGO_URI=mongodb://localhost:27018/ python -m unittest test_migrate_id_seq -v
docker stop id-seq-mongo
```
