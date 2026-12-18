# idSeq migration (SELC-9790)

`migrate_id_seq.py` gives an `idSeq` to the institutions that existed before the automatic
assignment (SELC-9789), keeping the CRM codes already issued.

`idSeq` is the progressive number of the CRM code, stored as a string as written in the code
(`pagopa-psp-382` has `"382"`, `pagopa-psp-09` has `"09"`); `contracts-crm-ms` builds the full code
from product, institution type and `idSeq`. Once a tenant is listed in `INSTITUTION_ID_SEQ_TENANTS`,
institution-ms gives every new institution the next value of the tenant counter, with at least two
digits. This script must run first, otherwise the new numbers would overlap the issued ones.

## What it does

For one tenant (one Cosmos account and its `selcMsCore` database):

1. **Imports the issued codes** from a `contracts_crm` extract (CSV): the digits after the last `-`
   of `contract_id`, as written, become the `idSeq` of the pagoPA PSP with the row's `tax_code`.
2. **Initializes the counter** `InstitutionCounters` / `{ _id: "idSeq", tenantId, value }` to the
   highest number in the CSV or already stored. Rows without a matching institution count too:
   their codes were issued and must never be given again.
3. **Numbers the other institutions** of the tenant without `idSeq` with the next values of the
   counter, written with at least two digits like institution-ms (`"09"`, `"10"`).

Numbers are compared by value (`"9"` and `"09"` are the same number), codes as written (the same
institution cannot get both `pagopa-psp-9` and `pagopa-psp-09`).

### Matching

A row goes to the institution of the tenant that has its tax code, ignoring case and surrounding
spaces, and an onboarding to `prod-pagopa` as `PSP` (whatever its status). When several pagoPA PSPs
share the tax code, it goes to the parent, the only one without `subunitCode`. The report flags
these choices among several institutions (`PSP_SELECTED`, `PARENT_SELECTED`) so they can be
checked; the other institutions with that tax code are numbered in step 3.

## Report

Every run, also a dry run, writes one line per CSV row (`--report`, default
`id_seq_report_<tenant>_<timestamp>.csv`) with the outcome, the institution ids and a note. Only
`contract_id`, `tax_code` and `name` are copied from the CSV.

| Outcome | Meaning |
| --- | --- |
| `IMPORT` | The code becomes the institution's `idSeq`: the only outcome that writes |
| `ALREADY_SET` | The institution already has that `idSeq` (e.g. a re-run) |
| `NOT_FOUND` | No institution of the tenant has the tax code; the number is reserved |
| `NO_PAGOPA_PSP` | Institutions have the tax code, but none is a pagoPA PSP; the number is reserved |
| `MISSING_TAX_CODE`, `INVALID_CONTRACT_ID` | No tax code, or no valid number after the last `-` |
| `CONFLICT_*` | See below |

Conflicts:

* `CONFLICT_AMBIGUOUS_TAX_CODE`: several pagoPA PSPs with the tax code and no single parent;
* `CONFLICT_SAME_INSTITUTION_DIFFERENT_CODES`: the CSV gives different codes to the same institution
  (or tax code), also the same number written differently;
* `CONFLICT_SAME_NUMBER_DIFFERENT_INSTITUTIONS`: the CSV gives the same number to different
  institutions (or tax codes);
* `CONFLICT_EXISTING_DIFFERENT_ID_SEQ`: the institution already has another `idSeq`;
* `CONFLICT_NUMBER_ALREADY_USED`: another institution already has that number.

The institutions involved in a conflict get no number in step 3 until the conflict is solved (in the
CSV or in the data) and the script runs again.

Check the `NOT_FOUND` and `NO_PAGOPA_PSP` rows with the business **before `--apply`**: they may hide
data problems (a tax code that lost its leading zeros in the extract, a PSP registered with another
tax code or not onboarded to pagoPA), and step 3 would give that PSP a new number instead of its
CRM code.

The report and the CSV contain tax codes and e-mail addresses: keep them out of the repository
(`.gitignore` ignores `*.csv` in this folder).

## Safety

* **Dry run by default**: nothing is written without `--apply`.
* **Never overwrites**: every write matches only institutions without `idSeq`, so a re-run, also
  after an interruption, resumes where it stopped. An interruption while numbering can leave gaps,
  never duplicates.
* **The counter only grows**: it is set with `$max` and advanced with `$inc`, the same atomic
  operation used by the service.
* **Tenant checks**: `--account-name` must match `MONGO_HOST` and belong to `--tenant`, and every
  query is restricted to the tenant. The run stops before writing if some institution has no
  `tenantId` (run `backfill_tenant_id.py` first) or if the counter belongs to another tenant.
* **Throttling**: the tenant is read once per run (once more at the end of `--apply`, to count what
  is stored) in pages of `--batch-size`, and the writes go in batches of the same size; every
  request is retried with backoff when Cosmos DB answers 16500.

## Usage

Once per environment (DEV → UAT → PROD) and tenant, with the connection string of that tenant's
account:

```bash
export MONGO_HOST="<connection string of the tenant's Cosmos account>"
ACCOUNT_NAME="selc-d-cosmosdb-mongodb-account"

# 1. Dry run: check the report
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv

# 2. Write
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv --apply

# 3. Check that every institution has a unique idSeq, stored as a string of digits, that no CSV
#    conflict is left and that the counter is not behind
python3 migrate_id_seq.py --tenant AR --account-name "$ACCOUNT_NAME" --csv contracts_crm.csv --verify
```

Only when `--verify` exits `0`, add the tenant to `INSTITUTION_ID_SEQ_TENANTS` in the institution-ms
stacks of that environment. `--verify` needs the same CSV: a conflict on an institution that already
has an `idSeq` can only be seen by comparing the data with the CSV.

After that deploy, run steps 2 and 3 again: the service never numbers an existing institution, so
the ones created since the last `--apply` get their number from this run. It is safe while the
service is assigning numbers, because both take them from the same counter.

Exit codes: `0` success; `1` conflicts, institutions still without `idSeq` after `--apply`, or
problems found by `--verify`; `2` invalid arguments or errors.

## Options

* `--tenant AR|PNPG` (required): tenant owning the database reachable through `MONGO_HOST`.
* `--account-name <name>` (required): expected Cosmos account; `local` for a MongoDB on localhost.
* `--csv <file>` (required): `contracts_crm` extract with columns `contract_id` and `tax_code`;
  `name` is copied to the report, the others are ignored.
* `--delimiter <char>` (default `,`), `--database <name>` (default `selcMsCore`), `--report <file>`.
* `--apply`: perform the writes. `--verify`: check only, see above.
* `--batch-size <n>` (default `500`): lower it if Cosmos DB keeps throttling. In PROD run outside
  peak hours: every run reads the whole tenant.

Requires `pymongo` (`pip install pymongo`).

## Tests

```bash
python -m unittest test_migrate_id_seq -v

# also on a real MongoDB (a throwaway database `id_seq_migration_test` is created and dropped)
docker run -d --rm --name id-seq-mongo -p 27018:27017 mongo:7.0
ID_SEQ_TEST_MONGO_URI=mongodb://localhost:27018/ python -m unittest test_migrate_id_seq -v
docker stop id-seq-mongo
```
