#!/usr/bin/env python3
"""Initialize `idSeq` on the existing institutions of a tenant (SELC-9790).

`idSeq` is the progressive number of the CRM code (product + institution type + idSeq, built by
contracts-crm-ms). institution-ms gives it to new institutions from the `InstitutionCounters`
counter once their tenant is listed in INSTITUTION_ID_SEQ_TENANTS. This script prepares the
existing data before the tenant is added to that list:

  1. imports the progressive of the CRM codes already issued, read from a contracts_crm extract
     (CSV: `contract_id` like `pagopa-psp-09` gives "09"), as written in the code, matching each
     row by tax code to a pagoPA PSP of the tenant (the parent, without subunitCode, when several
     share the tax code);
  2. initializes the tenant counter to the highest number found, in the CSV or already stored;
  3. gives the next numbers of the counter to the institutions that still have no `idSeq`, with at
     least two digits like institution-ms ("09", "10").

`idSeq` is a string, so that the CRM code can be rebuilt as it is; numbers are compared by value
("9" and "09" are the same number), and the counter stays numeric.

Safety:
  * dry run by default: nothing is written unless --apply is passed; every run writes a report;
  * never overwrites: each write only matches institutions without `idSeq`, so re-running the
    script, also after an interruption, resumes where it stopped;
  * conflicts are reported, never written, and the institutions involved are kept out of step 3,
    so they do not get a new number before the conflict is resolved;
  * the counter only grows (`$max`, then `$inc`), and it accounts for every number of the CSV,
    also for rows without a matching institution, so an issued CRM code is never reused;
  * the tenant and the Cosmos account are explicit arguments, checked against MONGO_HOST.
"""

import argparse
import csv
import os
import re
import sys
import time
import warnings
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime
from typing import Dict, List, Optional, Set

from pymongo import MongoClient, ReturnDocument, UpdateOne
from pymongo.errors import OperationFailure, PyMongoError
from pymongo.uri_parser import parse_uri

# Cosmos DB is the expected target: the driver's compatibility notice would only look like an error.
warnings.filterwarnings("ignore", message="You appear to be connected to a CosmosDB cluster")

TENANTS = ["AR", "PNPG"]
DEFAULT_DATABASE = "selcMsCore"
INSTITUTION_COLLECTION = "Institution"
COUNTER_COLLECTION = "InstitutionCounters"
COUNTER_ID = "idSeq"
PSP = "PSP"
PAGOPA_PRODUCT = "prod-pagopa"

LOCAL_ACCOUNT = "local"
LOCAL_HOSTS = {"localhost", "127.0.0.1"}

COSMOS_TOO_MANY_REQUESTS = 16500
MAX_THROTTLE_RETRIES = 10
# The counter is a Java Long in institution-ms
MAX_ID_SEQ = 2 ** 63 - 1

REQUIRED_COLUMNS = ["contract_id", "tax_code"]
CONTRACT_ID_NUMBER = re.compile(r"^.+-(\d+)$", re.ASCII)
ID_SEQ_DIGITS = re.compile(r"\d+", re.ASCII)

# `{field: null}` matches both a missing field and an explicit null. Avoid `$expr`: on Cosmos DB
# for MongoDB, find/update with it can silently match fewer documents than count.
WITHOUT_ID_SEQ = {"idSeq": None}

IMPORT = "IMPORT"
ALREADY_SET = "ALREADY_SET"
NOT_FOUND = "NOT_FOUND"
NO_PAGOPA_PSP = "NO_PAGOPA_PSP"
TAX_CODE_MISMATCH = "TAX_CODE_MISMATCH"
MISSING_TAX_CODE = "MISSING_TAX_CODE"
INVALID_CONTRACT_ID = "INVALID_CONTRACT_ID"
CONFLICT_PREFIX = "CONFLICT_"
AMBIGUOUS_TAX_CODE = "CONFLICT_AMBIGUOUS_TAX_CODE"
DIFFERENT_CODES = "CONFLICT_SAME_INSTITUTION_DIFFERENT_CODES"
SAME_NUMBER = "CONFLICT_SAME_NUMBER_DIFFERENT_INSTITUTIONS"
EXISTING_DIFFERENT_ID_SEQ = "CONFLICT_EXISTING_DIFFERENT_ID_SEQ"
NUMBER_ALREADY_USED = "CONFLICT_NUMBER_ALREADY_USED"
PSP_SELECTED = "PSP_SELECTED"
PARENT_SELECTED = "PARENT_SELECTED"

# Rows without a pagoPA PSP to import into are also written to a report of their own.
UNMATCHED_REPORTS = {NOT_FOUND: "not_found", NO_PAGOPA_PSP: "no_pagopa_psp",
                     TAX_CODE_MISMATCH: "tax_code_mismatch"}

# Stored tax codes with lower case letters or surrounding spaces: the CSV ones are normalized, so
# these never match exactly and are only reported.
NOT_NORMALIZED_TAX_CODE = {"$regex": r"[a-z]|^\s|\s$"}
MATCHING_PROJECTION = {"taxCode": 1, "subunitCode": 1, "onboarding.productId": 1,
                       "onboarding.institutionType": 1}

REPORT_COLUMNS = ["line", "contract_id", "tax_code", "csv_name", "id_seq", "outcome",
                  "institution_ids", "note"]


class AnsiColors:
    OK = "\033[92m"
    WARNING = "\033[93m"
    ERROR = "\033[91m"
    ENDC = "\033[0m"


@dataclass
class ContractRow:
    line: int
    contractId: str
    taxCode: str
    name: str
    number: Optional[int]
    # the progressive as written in contract_id (e.g. "09"): the value to store
    idSeq: Optional[str] = None

    def __post_init__(self):
        if self.idSeq is None and self.number is not None:
            self.idSeq = formatIdSeq(self.number)

    def isValid(self):
        return bool(self.taxCode) and self.number is not None


@dataclass
class RowOutcome:
    row: ContractRow
    outcome: str
    institutionIds: List[str] = field(default_factory=list)
    note: str = ""
    # NOT_FOUND, NO_PAGOPA_PSP or TAX_CODE_MISMATCH when the row has no pagoPA PSP to import into,
    # also when the row is a conflict
    unmatched: str = ""

    def isConflict(self):
        return self.outcome.startswith(CONFLICT_PREFIX)


@dataclass
class ImportPlan:
    outcomes: List[RowOutcome]
    # institution id -> idSeq to import
    imports: Dict[str, str]
    # institutions involved in a conflict: they must not get a new number
    excluded: Set[str]
    # highest valid number in the CSV and in the database
    maxNumber: int

    def conflicts(self):
        return [outcome for outcome in self.outcomes if outcome.isConflict()]


@dataclass
class RunResult:
    plan: ImportPlan
    counterTarget: int
    toNumber: List[str]
    imported: int = 0
    numbered: int = 0
    remainingWithoutIdSeq: int = 0


def parseArguments():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--tenant", required=True, choices=TENANTS,
                        help="Tenant owning the database MONGO_HOST points at.")
    parser.add_argument("--account-name", required=True,
                        help="Expected Cosmos DB account name. It must match both MONGO_HOST and "
                             f"--tenant. Use '{LOCAL_ACCOUNT}' for a MongoDB on localhost.")
    parser.add_argument("--csv", required=True,
                        help="contracts_crm extract (columns contract_id and tax_code). --verify "
                             "needs it too, to check that no conflict is left.")
    parser.add_argument("--delimiter", default=",", help="CSV delimiter (default: ',').")
    parser.add_argument("--database", default=DEFAULT_DATABASE,
                        help=f"institution-ms database (default: {DEFAULT_DATABASE}).")
    parser.add_argument("--report",
                        help="Report file to write (default: id_seq_report_<tenant>_<timestamp>.csv).")
    parser.add_argument("--apply", action="store_true",
                        help="Actually write. Without it the script only reports what it would do.")
    parser.add_argument("--batch-size", type=int, default=500,
                        help="Institutions read or updated per request (default: 500). Lower it if "
                             "Cosmos DB keeps throttling.")
    parser.add_argument("--verify", action="store_true",
                        help="Check that every institution has a unique idSeq, stored as a string "
                             "of digits, that no CSV conflict is left and that the counter is not "
                             "behind, then exit. Use it before adding the tenant to "
                             "INSTITUTION_ID_SEQ_TENANTS.")
    return parser.parse_args()


def tenantForAccount(accountName):
    if accountName.endswith("-pnpg-cosmosdb-mongodb-account"):
        return "PNPG"
    if accountName.endswith("-cosmosdb-mongodb-account"):
        return "AR"
    raise ValueError(
        f"Cosmos account {accountName!r} does not match a registered AR or PNPG account name")


def hostsFromMongoHost(mongoHost):
    try:
        return {host for host, _ in parse_uri(mongoHost)["nodelist"]}
    except Exception as e:
        raise ValueError(f"Cannot parse MONGO_HOST: {e}") from e


def validateAccount(mongoHost, expectedAccountName, tenant):
    hosts = hostsFromMongoHost(mongoHost)
    if expectedAccountName == LOCAL_ACCOUNT:
        if not hosts <= LOCAL_HOSTS:
            raise ValueError(
                f"--account-name {LOCAL_ACCOUNT} is only accepted with a MONGO_HOST on localhost")
        return
    accountNames = {host.split(".", 1)[0] for host in hosts}
    if accountNames != {expectedAccountName}:
        raise ValueError(
            f"MONGO_HOST points to {', '.join(sorted(accountNames))}, not expected account "
            f"{expectedAccountName!r}")
    accountTenant = tenantForAccount(expectedAccountName)
    if accountTenant != tenant:
        raise ValueError(
            f"Cosmos account {expectedAccountName!r} belongs to tenant {accountTenant}, "
            f"not requested tenant {tenant}")


def parseContractIdSeq(contractId):
    """The progressive of the CRM code as written (e.g. "09"), or None if it is not a valid number."""
    match = CONTRACT_ID_NUMBER.match(contractId)
    if not match or not 0 < int(match.group(1)) <= MAX_ID_SEQ:
        return None
    return match.group(1)


def parseContractNumber(contractId):
    idSeq = parseContractIdSeq(contractId)
    return None if idSeq is None else int(idSeq)


def formatIdSeq(number):
    """The idSeq that institution-ms gives to the counter value: at least two digits."""
    return f"{number:02d}"


def idSeqNumber(idSeq):
    """The number of a stored idSeq, also of a value stored as a number; None if it is not one."""
    if isinstance(idSeq, bool):
        return None
    if isinstance(idSeq, int):
        return idSeq
    if isinstance(idSeq, str) and ID_SEQ_DIGITS.fullmatch(idSeq):
        return int(idSeq)
    return None


def isValidIdSeq(idSeq):
    """institution-ms stores idSeq as a string of digits."""
    return isinstance(idSeq, str) and 0 < (idSeqNumber(idSeq) or 0) <= MAX_ID_SEQ


def normalizeTaxCode(taxCode):
    return (taxCode or "").strip().upper()


def readContracts(path, delimiter=","):
    with open(path, newline="", encoding="utf-8-sig") as file:
        reader = csv.DictReader(file, delimiter=delimiter)
        missing = [column for column in REQUIRED_COLUMNS if column not in (reader.fieldnames or [])]
        if missing:
            raise ValueError(f"{path} has no column(s) {', '.join(missing)}: check --delimiter")
        rows = []
        for line, record in enumerate(reader, start=2):
            contractId = (record.get("contract_id") or "").strip()
            idSeq = parseContractIdSeq(contractId)
            rows.append(ContractRow(
                line=line,
                contractId=contractId,
                taxCode=normalizeTaxCode(record.get("tax_code")),
                name=(record.get("name") or "").strip(),
                number=None if idSeq is None else int(idSeq),
                idSeq=idSeq))
        return rows


def isPagopaPsp(institution):
    return any((onboarding or {}).get("productId") == PAGOPA_PRODUCT
               and (onboarding or {}).get("institutionType") == PSP
               for onboarding in institution.get("onboarding") or [])


def _joinNotes(*notes):
    return "; ".join(note for note in notes if note)


def _describeMismatched(institutions):
    return ", ".join(
        f"{institution['_id']} {institution.get('taxCode')!r}"
        + (f" ({PAGOPA_PRODUCT} {PSP})" if isPagopaPsp(institution) else "")
        for institution in sorted(institutions, key=lambda institution: institution["_id"]))


def _matchRow(row, institutionsByTaxCode, mismatchedByTaxCode):
    """Return (outcome for a row that cannot be imported, or None; matched institution id; note).

    The CSV codes belong to pagoPA PSPs: the row is imported into the only pagoPA PSP with its tax
    code or, when several share it, into the parent (the only one without subunitCode). Without a
    pagoPA PSP, institutions whose stored tax code differs only in case or surrounding spaces are
    reported, not matched."""
    if not row.taxCode:
        return RowOutcome(row, MISSING_TAX_CODE), None, ""
    if row.number is None:
        return RowOutcome(row, INVALID_CONTRACT_ID), None, ""
    candidates = institutionsByTaxCode.get(row.taxCode, [])
    candidateIds = sorted(candidate["_id"] for candidate in candidates)
    psps = [candidate for candidate in candidates if isPagopaPsp(candidate)]
    mismatched = mismatchedByTaxCode.get(row.taxCode, [])
    if not psps and mismatched:
        note = "stored tax code differs in case or spaces: " + _describeMismatched(mismatched)
        if candidates:
            note += ("; exact tax code only on institutions that are not pagoPA PSPs: "
                     + ", ".join(candidateIds))
        mismatchedIds = sorted(institution["_id"] for institution in mismatched)
        return RowOutcome(row, TAX_CODE_MISMATCH, mismatchedIds, note,
                          unmatched=TAX_CODE_MISMATCH), None, ""
    if not candidates:
        return RowOutcome(row, NOT_FOUND, unmatched=NOT_FOUND), None, ""
    if not psps:
        return RowOutcome(
            row, NO_PAGOPA_PSP, candidateIds,
            f"{len(candidates)} institution(s) with this tax code, none onboarded to "
            f"{PAGOPA_PRODUCT} as {PSP}", unmatched=NO_PAGOPA_PSP), None, ""
    if len(psps) == 1:
        if len(candidates) == 1:
            return None, psps[0]["_id"], ""
        return None, psps[0]["_id"], (
            f"{PSP_SELECTED}: the pagoPA PSP among {len(candidates)} institutions with this tax "
            f"code ({', '.join(candidateIds)})")
    pspIds = sorted(psp["_id"] for psp in psps)
    parents = [psp for psp in psps if not psp.get("subunitCode")]
    if len(parents) != 1:
        return RowOutcome(
            row, AMBIGUOUS_TAX_CODE, pspIds,
            f"{len(psps)} pagoPA PSPs with this tax code, {len(parents)} of them without "
            "subunitCode"), None, ""
    return None, parents[0]["_id"], (
        f"{PARENT_SELECTED}: the pagoPA PSP without subunitCode among {len(psps)} with this tax "
        f"code ({', '.join(pspIds)})")


def planImport(rows, institutionsByTaxCode, existingIdSeqs, mismatchedByTaxCode=None):
    """Decide what to import from the CSV rows, without touching the database.

    institutionsByTaxCode: tax code -> institution documents with that tax code.
    existingIdSeqs: institution id -> idSeq already stored.
    mismatchedByTaxCode: normalized tax code -> institution documents whose stored tax code is not
    normalized (lower case letters or surrounding spaces).
    """
    unmatched = {}
    matched = {}
    excluded = set()
    for row in rows:
        outcome, institutionId, note = _matchRow(row, institutionsByTaxCode, mismatchedByTaxCode or {})
        if outcome is None:
            matched[row.line] = (institutionId, note)
        else:
            unmatched[row.line] = outcome
            if outcome.isConflict():
                excluded.update(outcome.institutionIds)

    # Rows without a matching institution are grouped by tax code: their numbers are CRM codes too.
    def entityOf(row):
        return matched[row.line][0] if row.line in matched else f"tax code {row.taxCode}"

    validRows = [row for row in rows if row.isValid()]
    # Codes are compared as written ("09" and "9" are different CRM codes), numbers by value.
    idSeqsByEntity = defaultdict(set)
    entitiesByNumber = defaultdict(set)
    for row in validRows:
        idSeqsByEntity[entityOf(row)].add(row.idSeq)
        entitiesByNumber[row.number].add(entityOf(row))
    ownersByNumber = defaultdict(set)
    for institutionId, idSeq in existingIdSeqs.items():
        number = idSeqNumber(idSeq)
        if number is not None:
            ownersByNumber[number].add(institutionId)

    outcomes = []
    imports = {}
    for row in rows:
        conflicts, notes = [], []
        matchedId = matched[row.line][0] if row.line in matched else None
        if row.isValid():
            entity = entityOf(row)
            if len(idSeqsByEntity[entity]) > 1:
                conflicts.append(DIFFERENT_CODES)
                notes.append("numbers in the CSV for the same institution: " + ", ".join(
                    sorted(idSeqsByEntity[entity], key=lambda idSeq: (int(idSeq), idSeq))))
            if len(entitiesByNumber[row.number]) > 1:
                conflicts.append(SAME_NUMBER)
                notes.append("same number on: " + ", ".join(sorted(entitiesByNumber[row.number])))
            otherOwners = ownersByNumber.get(row.number, set()) - {matchedId}
            if otherOwners:
                conflicts.append(NUMBER_ALREADY_USED)
                notes.append("already stored on: " + ", ".join(sorted(otherOwners)))

        if row.line in unmatched:
            outcome = unmatched[row.line]
            if conflicts:
                base = [outcome.outcome] if outcome.isConflict() else []
                outcome = RowOutcome(row, ";".join(base + conflicts), outcome.institutionIds,
                                     _joinNotes("" if base else outcome.outcome, outcome.note, *notes),
                                     unmatched=outcome.unmatched)
            outcomes.append(outcome)
            continue

        institutionId, note = matched[row.line]
        existing = existingIdSeqs.get(institutionId)
        if existing is not None and existing != row.idSeq:
            conflicts.insert(0, EXISTING_DIFFERENT_ID_SEQ)
            notes.insert(0, f"stored idSeq: {existing!r}")
        if conflicts:
            outcomes.append(RowOutcome(row, ";".join(conflicts), [institutionId],
                                       _joinNotes(note, *notes)))
            if existing is None:
                excluded.add(institutionId)
        elif existing == row.idSeq:
            outcomes.append(RowOutcome(row, ALREADY_SET, [institutionId], note))
        else:
            outcomes.append(RowOutcome(row, IMPORT, [institutionId], note))
            imports[institutionId] = row.idSeq

    storedNumbers = [idSeqNumber(idSeq) for idSeq in existingIdSeqs.values()]
    maxNumber = max([row.number for row in rows if row.number is not None]
                    + [number for number in storedNumbers if number is not None] + [0])
    return ImportPlan(outcomes=outcomes, imports=imports, excluded=excluded, maxNumber=maxNumber)


def isThrottled(error):
    details = getattr(error, "details", None)
    writeErrors = details.get("writeErrors", []) if isinstance(details, dict) else []
    return (getattr(error, "code", None) == COSMOS_TOO_MANY_REQUESTS
            or any(writeError.get("code") == COSMOS_TOO_MANY_REQUESTS for writeError in writeErrors)
            or "16500" in str(error))


def withRetry(operation, sleep=time.sleep):
    """Retry an operation throttled by Cosmos DB. Only idempotent operations are passed here:
    a throttled request is not executed, and the updates only match institutions without idSeq."""
    for attempt in range(MAX_THROTTLE_RETRIES):
        try:
            return operation()
        except OperationFailure as e:
            if not isThrottled(e) or attempt == MAX_THROTTLE_RETRIES - 1:
                raise
            sleep(min(2 ** attempt, 30))
    return None


def tenantScope(tenant, query=None):
    return {"tenantId": tenant, **(query or {})}


def loadInstitutionsByTaxCode(institutions, tenant, taxCodes, batchSize):
    result = defaultdict(list)
    codes = sorted(taxCodes)
    for start in range(0, len(codes), batchSize):
        query = tenantScope(tenant, {"taxCode": {"$in": codes[start:start + batchSize]}})
        for institution in withRetry(lambda: list(institutions.find(query, MATCHING_PROJECTION))):
            result[institution.get("taxCode")].append(institution)
    return result


def loadMismatchedByTaxCode(institutions, tenant, batchSize):
    """Institutions whose stored tax code is not normalized, by normalized tax code."""
    result = defaultdict(list)
    query = tenantScope(tenant, {"taxCode": NOT_NORMALIZED_TAX_CODE})
    for institution in findPaged(institutions, query, MATCHING_PROJECTION, batchSize):
        if isinstance(institution.get("taxCode"), str):
            result[normalizeTaxCode(institution["taxCode"])].append(institution)
    return result


def findPaged(collection, query, projection, batchSize):
    """Read every matching document in pages ordered by _id, retrying each page on throttling."""
    lastId = None
    while True:
        pageQuery = query if lastId is None else {**query, "_id": {"$gt": lastId}}
        page = withRetry(lambda: list(
            collection.find(pageQuery, projection).sort("_id", 1).limit(batchSize)))
        yield from page
        if len(page) < batchSize:
            return
        lastId = page[-1]["_id"]


def loadExistingIdSeqs(institutions, tenant, batchSize):
    query = tenantScope(tenant, {"idSeq": {"$ne": None}})
    return {institution["_id"]: institution["idSeq"]
            for institution in findPaged(institutions, query, {"idSeq": 1}, batchSize)}


def loadIdsWithoutIdSeq(institutions, tenant, batchSize):
    query = tenantScope(tenant, WITHOUT_ID_SEQ)
    return sorted(institution["_id"]
                  for institution in findPaged(institutions, query, {"_id": 1}, batchSize))


def readCounter(counters, tenant):
    counter = withRetry(lambda: counters.find_one({"_id": COUNTER_ID}))
    if counter is not None and counter.get("tenantId") != tenant:
        raise RuntimeError(
            f"The {COUNTER_COLLECTION} document {COUNTER_ID!r} belongs to tenant "
            f"{counter.get('tenantId')!r}, not {tenant}: fix it before running the migration")
    return counter


def countUntagged(institutions):
    return withRetry(lambda: institutions.count_documents({"tenantId": None}))


def checkTenantTagging(institutions):
    untagged = countUntagged(institutions)
    if untagged:
        raise RuntimeError(
            f"{untagged} institution(s) have no tenantId: run backfill_tenant_id.py first, "
            "otherwise the migration would ignore them")


def writeIdSeqs(institutions, tenant, assignments, batchSize):
    """assignments: list of (institution id, idSeq). Only institutions without idSeq are updated."""
    for start in range(0, len(assignments), batchSize):
        operations = [
            UpdateOne(tenantScope(tenant, {"_id": institutionId, **WITHOUT_ID_SEQ}),
                      {"$set": {"idSeq": idSeq}})
            for institutionId, idSeq in assignments[start:start + batchSize]]
        withRetry(lambda: institutions.bulk_write(operations, ordered=False))


def initializeCounter(counters, tenant, target):
    withRetry(lambda: counters.update_one(
        {"_id": COUNTER_ID, "tenantId": tenant}, {"$max": {"value": target}}, upsert=True))


def numberInstitutions(institutions, counters, tenant, ids, batchSize):
    for start in range(0, len(ids), batchSize):
        batch = ids[start:start + batchSize]
        # Reserve the numbers of the whole batch at once: the service takes them one by one.
        counter = withRetry(lambda: counters.find_one_and_update(
            {"_id": COUNTER_ID, "tenantId": tenant}, {"$inc": {"value": len(batch)}},
            return_document=ReturnDocument.AFTER))
        if counter is None:
            raise RuntimeError(f"The {COUNTER_COLLECTION} document {COUNTER_ID!r} disappeared")
        first = int(counter["value"]) - len(batch) + 1
        writeIdSeqs(institutions, tenant,
                    [(institutionId, formatIdSeq(first + index))
                     for index, institutionId in enumerate(batch)],
                    batchSize)


def buildPlan(institutions, tenant, rows, batchSize):
    institutionsByTaxCode = loadInstitutionsByTaxCode(
        institutions, tenant, {row.taxCode for row in rows if row.taxCode}, batchSize)
    return planImport(rows, institutionsByTaxCode,
                      loadExistingIdSeqs(institutions, tenant, batchSize),
                      loadMismatchedByTaxCode(institutions, tenant, batchSize))


def run(institutions, counters, tenant, rows, apply, batchSize=500):
    checkTenantTagging(institutions)
    counter = readCounter(counters, tenant)
    plan = buildPlan(institutions, tenant, rows, batchSize)
    counterTarget = max(plan.maxNumber, int(counter["value"]) if counter else 0)
    toNumber = [institutionId for institutionId in loadIdsWithoutIdSeq(institutions, tenant, batchSize)
                if institutionId not in plan.imports and institutionId not in plan.excluded]
    if counterTarget + len(toNumber) > MAX_ID_SEQ:
        raise RuntimeError(
            f"Numbering {len(toNumber)} institution(s) after {counterTarget} would exceed the "
            f"highest idSeq accepted by institution-ms ({MAX_ID_SEQ})")
    result = RunResult(plan, counterTarget, toNumber)
    if not apply:
        return result

    writeIdSeqs(institutions, tenant, sorted(plan.imports.items()), batchSize)
    initializeCounter(counters, tenant, counterTarget)
    # Read again after the import: it gives numbers to some institutions, and an interrupted run
    # may already have numbered part of the others.
    toNumber = [institutionId for institutionId in loadIdsWithoutIdSeq(institutions, tenant, batchSize)
                if institutionId not in plan.excluded]
    numberInstitutions(institutions, counters, tenant, toNumber, batchSize)

    # Cosmos DB under-reports modified counts after a throttled retry: count what is stored instead.
    stored = loadExistingIdSeqs(institutions, tenant, batchSize)
    stillWithout = set(loadIdsWithoutIdSeq(institutions, tenant, batchSize))
    result.imported = sum(1 for institutionId, idSeq in plan.imports.items()
                          if stored.get(institutionId) == idSeq)
    result.numbered = sum(1 for institutionId in toNumber if institutionId not in stillWithout)
    result.remainingWithoutIdSeq = len(stillWithout)
    return result


def verify(institutions, counters, tenant, rows, batchSize=500):
    """Return the problems to solve before adding the tenant to INSTITUTION_ID_SEQ_TENANTS."""
    problems = []
    untagged = countUntagged(institutions)
    if untagged:
        problems.append(f"{untagged} institution(s) have no tenantId")
    withoutIdSeq = loadIdsWithoutIdSeq(institutions, tenant, batchSize)
    if withoutIdSeq:
        problems.append(f"{len(withoutIdSeq)} institution(s) have no idSeq, e.g. "
                        + ", ".join(withoutIdSeq[:5]))
    institutionsByNumber = defaultdict(list)
    invalidIdSeqs = defaultdict(list)
    for institutionId, idSeq in loadExistingIdSeqs(institutions, tenant, batchSize).items():
        if isValidIdSeq(idSeq):
            institutionsByNumber[int(idSeq)].append(f"{institutionId} ({idSeq!r})")
        else:
            invalidIdSeqs[repr(idSeq)].append(institutionId)
    for idSeq, ids in sorted(invalidIdSeqs.items()):
        problems.append(f"idSeq {idSeq} is not a string of digits between 1 and {MAX_ID_SEQ}: "
                        + ", ".join(sorted(ids)))
    for number, ids in sorted(institutionsByNumber.items()):
        if len(ids) > 1:
            problems.append(f"idSeq number {number} is used by {len(ids)} institutions: "
                            + ", ".join(sorted(ids)))

    # The CSV conflicts are checked again: a conflict on an institution that already has an
    # idSeq (e.g. a different stored value) leaves no trace in the checks above.
    plan = buildPlan(institutions, tenant, rows, batchSize)
    conflicts = plan.conflicts()
    if conflicts:
        problems.append(f"{len(conflicts)} CSV row(s) in conflict (see the report of a dry run), "
                        "e.g. " + ", ".join(f"line {conflict.row.line} {conflict.outcome}"
                                            for conflict in conflicts[:5]))

    counter = readCounter(counters, tenant)
    if counter is None:
        problems.append(f"the {COUNTER_COLLECTION} document {COUNTER_ID!r} does not exist")
    elif int(counter["value"]) < plan.maxNumber:
        problems.append(f"the counter ({counter['value']}) is behind the highest number in the CSV "
                        f"or in the database ({plan.maxNumber})")
    elif int(counter["value"]) >= MAX_ID_SEQ:
        problems.append(f"the counter ({counter['value']}) has no numbers left")
    return problems


def writeReport(path, outcomes):
    with open(path, "w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(REPORT_COLUMNS)
        for outcome in outcomes:
            row = outcome.row
            writer.writerow([row.line, row.contractId, row.taxCode, row.name,
                             row.idSeq or "", outcome.outcome,
                             " ".join(outcome.institutionIds), outcome.note])


def unmatchedReportPath(reportPath, unmatched):
    base, extension = os.path.splitext(reportPath)
    return f"{base}_{UNMATCHED_REPORTS[unmatched]}{extension or '.csv'}"


def unmatchedOutcomes(outcomes, unmatched):
    return [outcome for outcome in outcomes if outcome.unmatched == unmatched]


def printSummary(result, apply, reportPath):
    counts = defaultdict(int)
    for outcome in result.plan.outcomes:
        counts[outcome.outcome] += 1
    print("CSV rows by outcome:")
    for outcome, count in sorted(counts.items()):
        if outcome.startswith(CONFLICT_PREFIX):
            color = AnsiColors.ERROR
        elif outcome in (NOT_FOUND, NO_PAGOPA_PSP, TAX_CODE_MISMATCH, MISSING_TAX_CODE,
                         INVALID_CONTRACT_ID):
            color = AnsiColors.WARNING
        else:
            color = AnsiColors.OK
        print(f"  {color}{outcome}{AnsiColors.ENDC}: {count}")
    for selection, description in (
            (PSP_SELECTED, "matched the pagoPA PSP among several institutions"),
            (PARENT_SELECTED, "matched the parent among several pagoPA PSPs")):
        selected = sum(1 for outcome in result.plan.outcomes if selection in outcome.note)
        if selected:
            print(f"  {AnsiColors.WARNING}{selected} row(s) {description} with the same tax code "
                  f"({selection} in the report): check them{AnsiColors.ENDC}")
    for unmatched, description in (
            (NOT_FOUND, "match no institution of the tenant by tax code"),
            (NO_PAGOPA_PSP, "match only institutions that are not pagoPA PSPs"),
            (TAX_CODE_MISMATCH, "match institutions only ignoring case or spaces in their stored "
                                "tax code")):
        count = len(unmatchedOutcomes(result.plan.outcomes, unmatched))
        if count:
            print(f"  {AnsiColors.WARNING}{count} row(s) {description}: nothing is imported, their "
                  f"numbers are reserved, check them in "
                  f"{unmatchedReportPath(reportPath, unmatched)}{AnsiColors.ENDC}")
    print(f"\nCounter: {result.counterTarget} (highest number in the CSV and in the database)")
    if result.plan.excluded:
        print(f"{AnsiColors.WARNING}{len(result.plan.excluded)} institution(s) in conflict get no "
              f"number until the conflict is resolved{AnsiColors.ENDC}")
    if apply:
        print(f"Imported {result.imported} idSeq from the CSV, numbered {result.numbered} "
              f"institution(s); {result.remainingWithoutIdSeq} institution(s) still without idSeq.")
    else:
        count = len(result.toNumber)
        target = result.counterTarget
        print(f"Would import {len(result.plan.imports)} idSeq from the CSV and number {count} "
              "institution(s)"
              + (f" from {formatIdSeq(target + 1)} to {formatIdSeq(target + count)}" if count else "")
              + ". Re-run with --apply to write.")
    print(f"Report: {reportPath}")


def main():
    args = parseArguments()

    mongoHost = os.getenv("MONGO_HOST")
    if not mongoHost:
        print(f"{AnsiColors.ERROR}MONGO_HOST is not set: export it with the connection string of the "
              f"{args.tenant} database.{AnsiColors.ENDC}")
        return 2
    if args.batch_size < 1:
        print(f"{AnsiColors.ERROR}--batch-size must be at least 1.{AnsiColors.ENDC}")
        return 2

    try:
        validateAccount(mongoHost, args.account_name, args.tenant)
        rows = readContracts(args.csv, args.delimiter)
        client = MongoClient(mongoHost, serverSelectionTimeoutMS=10000)
        client.admin.command("ping")
        database = client[args.database]
        if INSTITUTION_COLLECTION not in database.list_collection_names():
            raise RuntimeError(f"{args.database}.{INSTITUTION_COLLECTION} does not exist: check "
                               "MONGO_HOST and --database")
        institutions = database[INSTITUTION_COLLECTION]
        counters = database[COUNTER_COLLECTION]

        if args.verify:
            print(f"Verifying idSeq (tenant: {args.tenant}, account: {args.account_name}, "
                  f"{len(rows)} CSV row(s))\n")
            problems = verify(institutions, counters, args.tenant, rows, args.batch_size)
            for problem in problems:
                print(f"  {AnsiColors.ERROR}{problem}{AnsiColors.ENDC}")
            if problems:
                return 1
            print(f"{AnsiColors.OK}Every institution has a unique idSeq, no CSV conflict is left and "
                  f"the counter is not behind: {args.tenant} can be added to "
                  f"INSTITUTION_ID_SEQ_TENANTS.{AnsiColors.ENDC}")
            return 0

        mode = "APPLY" if args.apply else "DRY RUN"
        print(f"{mode} — idSeq migration for tenant {args.tenant} in account {args.account_name}, "
              f"{len(rows)} CSV row(s)\n")
        result = run(institutions, counters, args.tenant, rows, args.apply, args.batch_size)
        reportPath = args.report or (
            f"id_seq_report_{args.tenant}_{datetime.now().strftime('%Y%m%d%H%M%S')}.csv")
        writeReport(reportPath, result.plan.outcomes)
        for unmatched in UNMATCHED_REPORTS:
            outcomes = unmatchedOutcomes(result.plan.outcomes, unmatched)
            if outcomes:
                writeReport(unmatchedReportPath(reportPath, unmatched), outcomes)
        printSummary(result, args.apply, reportPath)
        if result.plan.conflicts():
            return 1
        return 1 if args.apply and result.remainingWithoutIdSeq else 0
    except (PyMongoError, RuntimeError, ValueError, OSError) as e:
        print(f"{AnsiColors.ERROR}{e}{AnsiColors.ENDC}")
        return 2


if __name__ == "__main__":
    sys.exit(main())
