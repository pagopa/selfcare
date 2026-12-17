#!/usr/bin/env python3
"""Create the MEMBERSHIP and RECIPIENT delegations of a contracts_crm extract (SELC-9799).

In contracts_crm every row describes a pagoPA PSP by three institution codes (`pagopa-psp-N`):

  * `contract_id`   - the PSP itself;
  * `membership_id` - the institution whose volumes the PSP's ones are added to;
  * `recipient_id`  - the institution that receives the PSP's invoices.

Every row becomes two `prod-pagopa` delegations from the PSP (`from`) to the referenced institution
(`to`): MEMBERSHIP and RECIPIENT. When a reference is the PSP itself (the default), the delegation
goes from the PSP to itself, so that every PSP has both relations.

A code is linked to its institution through `idSeq` (the progressive of `pagopa-psp-N`, a string
imported as written by the SELC-9790 migration, or given by institution-ms with at least two
digits), compared by number ("9" and "09" are the same code), and the institution's tax code must
be the one of the row.

Safety:
  * dry run by default: nothing is written unless --apply is passed; every run writes a report;
  * every membership_id and recipient_id must be the contract_id of a row of the same file: if
    one is not, nothing is written and the cases are listed in a report of their own;
  * an existing ACTIVE delegation of the same type and product from the PSP to another
    institution is a conflict: it is left as it is and nothing is created for that row;
  * the documents are the ones written by POST /delegations of institution-ms, with an id
    derived from the delegation, so re-running the script, also after an interruption, creates
    nothing twice;
  * the report is written before any write and again at the end, also after an error, with what
    was written;
  * the tenant and the Cosmos account are explicit arguments, checked against MONGO_HOST.
"""

import argparse
import csv
import os
import re
import sys
import time
import uuid
import warnings
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Dict, List, Optional

from pymongo import MongoClient
from pymongo.errors import DuplicateKeyError, OperationFailure, PyMongoError
from pymongo.uri_parser import parse_uri

# Cosmos DB is the expected target: the driver's compatibility notice would only look like an error.
warnings.filterwarnings("ignore", message="You appear to be connected to a CosmosDB cluster")

TENANTS = ["AR", "PNPG"]
DEFAULT_DATABASE = "selcMsCore"
INSTITUTION_COLLECTION = "Institution"
DELEGATION_COLLECTION = "Delegations"
# Spring Data writes the entity class in every document saved by institution-ms
DELEGATION_CLASS = "it.pagopa.selfcare.mscore.connector.dao.model.DelegationEntity"
PRODUCT_ID = "prod-pagopa"
ACTIVE = "ACTIVE"
DELETED = "DELETED"

MEMBERSHIP = "MEMBERSHIP"
RECIPIENT = "RECIPIENT"
# delegation type -> CSV column with the delegate
DELEGATION_COLUMNS = {MEMBERSHIP: "membership_id", RECIPIENT: "recipient_id"}

LOCAL_ACCOUNT = "local"
LOCAL_HOSTS = {"localhost", "127.0.0.1"}

COSMOS_TOO_MANY_REQUESTS = 16500
MAX_THROTTLE_RETRIES = 10
# The idSeq counter is a Java Long in institution-ms
MAX_ID_SEQ = 2 ** 63 - 1

REQUIRED_COLUMNS = ["contract_id", "tax_code", "membership_id", "recipient_id"]
# The CRM writes the codes below 10 with a leading zero (`pagopa-psp-01`): codes are compared by
# their number, and two rows with the same number are a problem of the file.
CONTRACT_ID_NUMBER = re.compile(r"^pagopa-psp-(\d+)$", re.ASCII)
ID_SEQ_DIGITS = re.compile(r"\d+", re.ASCII)
ID_NAMESPACE = uuid.uuid5(uuid.NAMESPACE_URL, "https://selfcare.pagopa.it/delegations/contracts-crm")

# Problems of the file itself: any of them stops --apply
INVALID_CONTRACT_ID = "INVALID_CONTRACT_ID"
DUPLICATE_CONTRACT_ID = "DUPLICATE_CONTRACT_ID"
REFERENCE_NOT_IN_FILE = "REFERENCE_NOT_IN_FILE"

# Why a code has no institution
CRM_CODE_NOT_ASSIGNED = "CRM_CODE_NOT_ASSIGNED"
ID_SEQ_DUPLICATED = "ID_SEQ_DUPLICATED"
TAX_CODE_MISMATCH = "TAX_CODE_MISMATCH"

# Outcomes, one per row and delegation type
CREATE = "CREATE"
REACTIVATE = "REACTIVATE"
ALREADY_ACTIVE = "ALREADY_ACTIVE"
INVALID_REFERENCE = "INVALID_REFERENCE"
UNRESOLVED_FROM = "UNRESOLVED_FROM"
UNRESOLVED_TO = "UNRESOLVED_TO"
SAME_INSTITUTION = "SAME_INSTITUTION"
CONFLICT_OTHER_ACTIVE = "CONFLICT_OTHER_ACTIVE"
CHANGED_SINCE_PLAN = "CHANGED_SINCE_PLAN"
# --file-only: a delegation the file asks for, institutions not checked
IN_FILE = "IN_FILE"
WRITES = {CREATE, REACTIVATE}
FINE = {ALREADY_ACTIVE, IN_FILE} | WRITES
CHAIN = "CHAIN"
SELF_NOTE = "the reference is the PSP itself"

# What --apply did with a delegation to write
NOT_ATTEMPTED = "NOT_ATTEMPTED"
WRITTEN = "WRITTEN"
SKIPPED = "SKIPPED"
FAILED = "FAILED"

REPORT_COLUMNS = ["line", "contract_id", "tax_code", "csv_name", "type", "reference", "outcome",
                  "from_institution_id", "to_institution_id", "delegation_id", "apply_status", "note"]
FILE_PROBLEM_COLUMNS = ["line", "contract_id", "column", "value", "problem"]


class AnsiColors:
    OK = "\033[92m"
    WARNING = "\033[93m"
    ERROR = "\033[91m"
    ENDC = "\033[0m"


@dataclass
class ContractRow:
    line: int
    # canonical code (`pagopa-psp-<number without leading zeros>`), or the lower-case value if invalid
    contractId: str
    number: Optional[int]
    taxCode: str
    name: str
    # delegation type -> referenced code, canonical as contractId
    references: Dict[str, str]
    # values as written in the file, for the reports
    rawContractId: str = ""
    rawReferences: Dict[str, str] = field(default_factory=dict)


@dataclass
class FileProblem:
    line: int
    contractId: str
    column: str
    value: str
    problem: str


@dataclass
class Resolution:
    institution: Optional[dict] = None
    problem: str = ""
    note: str = ""


@dataclass
class DelegationOutcome:
    row: ContractRow
    type: str
    reference: str
    outcome: str
    fromId: str = ""
    toId: str = ""
    delegationId: str = ""
    note: str = ""
    applyStatus: str = ""

    def isProblem(self):
        return self.outcome not in FINE


@dataclass
class RunResult:
    fileProblems: List[FileProblem]
    outcomes: List[DelegationOutcome]
    written: int = 0
    applied: bool = False
    notWritten: List[DelegationOutcome] = field(default_factory=list)
    # written, but the PSP has also another ACTIVE delegation of the same type
    conflicted: List[DelegationOutcome] = field(default_factory=list)


def parseArguments():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--tenant", choices=TENANTS,
                        help="Tenant owning the database MONGO_HOST points at (required unless "
                             "--file-only).")
    parser.add_argument("--account-name",
                        help="Expected Cosmos DB account name. It must match both MONGO_HOST and "
                             f"--tenant. Use '{LOCAL_ACCOUNT}' for a MongoDB on localhost "
                             "(required unless --file-only).")
    parser.add_argument("--csv", required=True,
                        help="contracts_crm extract (columns contract_id, tax_code, membership_id, "
                             "recipient_id).")
    parser.add_argument("--delimiter", default=",", help="CSV delimiter (default: ',').")
    parser.add_argument("--encoding", default="utf-8-sig",
                        help="CSV encoding (default: utf-8-sig; e.g. cp1252 for an Excel export).")
    parser.add_argument("--database", default=DEFAULT_DATABASE,
                        help=f"institution-ms database (default: {DEFAULT_DATABASE}).")
    parser.add_argument("--report",
                        help="Report file to write (default: "
                             "crm_delegations_report_<tenant>_<timestamp>.csv).")
    parser.add_argument("--apply", action="store_true",
                        help="Actually write. Without it the script only reports what it would do.")
    parser.add_argument("--file-only", action="store_true",
                        help="Only check the file (references, repeated codes, chains), without "
                             "reading the database: MONGO_HOST is not needed. Useful before the "
                             "idSeq migration.")
    parser.add_argument("--batch-size", type=int, default=200,
                        help="Institutions or delegations read per request (default: 200).")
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


def normalizeCode(code):
    return (code or "").strip().lower()


def normalizeTaxCode(taxCode):
    return (taxCode or "").strip().upper()


def parseContractNumber(contractId):
    match = CONTRACT_ID_NUMBER.match(contractId)
    if not match:
        return None
    number = int(match.group(1))
    return number if 0 < number <= MAX_ID_SEQ else None


def canonicalCode(value):
    code = normalizeCode(value)
    number = parseContractNumber(code)
    return code if number is None else f"pagopa-psp-{number}"


def formatIdSeq(number):
    """The idSeq that institution-ms gives to a counter value: at least two digits."""
    return f"{number:02d}"


def idSeqNumber(idSeq):
    """The number of a stored idSeq (a string of digits), or None."""
    if isinstance(idSeq, str) and ID_SEQ_DIGITS.fullmatch(idSeq):
        return int(idSeq)
    return None


def idSeqCandidates(row):
    """The idSeq values the institution of the row's code can store: the digits as written in the
    file (imported by the idSeq migration) and the number with and without two-digit padding."""
    if row.number is None:
        return set()
    candidates = {str(row.number), formatIdSeq(row.number)}
    match = CONTRACT_ID_NUMBER.match(normalizeCode(row.rawContractId))
    if match:
        candidates.add(match.group(1))
    return candidates


def readContracts(path, delimiter=",", encoding="utf-8-sig"):
    """Read the rows of the extract, skipping the empty ones (Excel leaves them at the end)."""
    with open(path, newline="", encoding=encoding) as file:
        reader = csv.DictReader(file, delimiter=delimiter)
        missing = [column for column in REQUIRED_COLUMNS if column not in (reader.fieldnames or [])]
        if missing:
            raise ValueError(f"{path} has no column(s) {', '.join(missing)}: check --delimiter")
        rows = []
        for line, record in enumerate(reader, start=2):
            if not any((value or "").strip() for value in record.values() if isinstance(value, str)):
                continue
            contractId = canonicalCode(record.get("contract_id"))
            rows.append(ContractRow(
                line=line,
                contractId=contractId,
                number=parseContractNumber(contractId),
                taxCode=normalizeTaxCode(record.get("tax_code")),
                name=(record.get("name") or "").strip(),
                references={delegationType: canonicalCode(record.get(column))
                            for delegationType, column in DELEGATION_COLUMNS.items()},
                rawContractId=(record.get("contract_id") or "").strip(),
                rawReferences={delegationType: (record.get(column) or "").strip()
                               for delegationType, column in DELEGATION_COLUMNS.items()}))
        return rows


def _raw(row, delegationType=None):
    if delegationType is None:
        return row.rawContractId or row.contractId
    return row.rawReferences.get(delegationType, row.references[delegationType])


def checkFile(rows):
    """Problems of the extract itself: codes without a number, repeated codes, and
    membership_id or recipient_id that are not the contract_id of a row of the file."""
    problems = []
    rowsByContractId = defaultdict(list)
    for row in rows:
        rowsByContractId[row.contractId].append(row)
    for row in rows:
        if row.number is None:
            problems.append(FileProblem(row.line, _raw(row), "contract_id", _raw(row),
                                        INVALID_CONTRACT_ID))
        if row.contractId and len(rowsByContractId[row.contractId]) > 1:
            problems.append(FileProblem(row.line, _raw(row), "contract_id", _raw(row),
                                        DUPLICATE_CONTRACT_ID))
        for delegationType, column in DELEGATION_COLUMNS.items():
            reference = row.references[delegationType]
            if not reference or reference not in rowsByContractId:
                problems.append(FileProblem(row.line, _raw(row), column, _raw(row, delegationType),
                                            REFERENCE_NOT_IN_FILE))
    return problems


def institutionType(institution, productId=PRODUCT_ID):
    """The institution type of the first onboarding of the product, as institution-ms does."""
    for onboarding in institution.get("onboarding") or []:
        if (onboarding or {}).get("productId") == productId:
            return onboarding.get("institutionType")
    return None


def resolveInstitutions(rows, institutionsByIdSeq):
    """contract_id -> Resolution, linking each code to the institution with its idSeq.

    institutionsByIdSeq: idSeq number -> institutions with an idSeq of that number."""
    resolutions = {}
    for row in rows:
        if row.number is None:
            resolutions[row.contractId] = Resolution(problem=INVALID_CONTRACT_ID)
            continue
        candidates = institutionsByIdSeq.get(row.number, [])
        if not candidates:
            resolutions[row.contractId] = Resolution(
                problem=CRM_CODE_NOT_ASSIGNED,
                note=f"no institution of the tenant has an idSeq with number {row.number}")
        elif len(candidates) > 1:
            resolutions[row.contractId] = Resolution(
                problem=ID_SEQ_DUPLICATED,
                note=f"idSeq number {row.number} is on " + ", ".join(sorted(
                    f"{c['_id']} ({c.get('idSeq')!r})" for c in candidates)))
        elif normalizeTaxCode(candidates[0].get("taxCode")) != row.taxCode:
            resolutions[row.contractId] = Resolution(
                institution=candidates[0], problem=TAX_CODE_MISMATCH,
                note=f"institution {candidates[0]['_id']} with idSeq {candidates[0].get('idSeq')!r} "
                     f"has tax code {candidates[0].get('taxCode')!r}, the row {row.taxCode!r}")
        else:
            resolutions[row.contractId] = Resolution(institution=candidates[0])
    return resolutions


def _chainNote(row, delegationType, rowsByContractId):
    target = rowsByContractId.get(row.references[delegationType])
    targetReference = target.references[delegationType] if target else ""
    if target and targetReference and targetReference != target.contractId:
        return (f"{CHAIN}: {target.contractId} has {DELEGATION_COLUMNS[delegationType]} "
                f"{targetReference}")
    return ""


def planFromFile(rows, fileProblems):
    """The outcomes the file alone can tell: invalid reference, or a delegation the file asks for
    (IN_FILE), whose institutions are still to be checked."""
    invalidReferences = {(problem.line, problem.column) for problem in fileProblems
                         if problem.problem == REFERENCE_NOT_IN_FILE}
    rowsByContractId = {row.contractId: row for row in rows}
    outcomes = []
    for row in rows:
        for delegationType, column in DELEGATION_COLUMNS.items():
            reference = row.references[delegationType]
            outcome = DelegationOutcome(row, delegationType, reference, "")
            outcomes.append(outcome)
            if (row.line, column) in invalidReferences:
                outcome.outcome = INVALID_REFERENCE
                outcome.note = f"{column} {reference!r} is not a contract_id of the file"
            else:
                outcome.outcome = IN_FILE
                outcome.note = (SELF_NOTE if reference == row.contractId
                                else _chainNote(row, delegationType, rowsByContractId))
    return outcomes


def planDelegations(rows, fileProblems, resolutions, existingByFrom):
    """Decide the outcome of every row and delegation type, without touching the database.

    existingByFrom: (from institution id, delegation type) -> prod-pagopa delegation documents.
    """
    outcomes = planFromFile(rows, fileProblems)
    for outcome in outcomes:
        if outcome.outcome != IN_FILE:
            continue
        row, delegationType, reference = outcome.row, outcome.type, outcome.reference
        fromResolution = resolutions.get(row.contractId, Resolution(problem=INVALID_CONTRACT_ID))
        toResolution = resolutions.get(reference, Resolution(problem=INVALID_CONTRACT_ID))
        if fromResolution.institution is not None:
            outcome.fromId = fromResolution.institution["_id"]
        if toResolution.institution is not None:
            outcome.toId = toResolution.institution["_id"]
        if fromResolution.problem or toResolution.problem:
            unresolved = fromResolution if fromResolution.problem else toResolution
            outcome.outcome = UNRESOLVED_FROM if fromResolution.problem else UNRESOLVED_TO
            outcome.note = _joinNotes(f"{unresolved.problem}: {unresolved.note}".rstrip(": "),
                                      outcome.note)
            continue
        existing = existingByFrom.get((outcome.fromId, delegationType), [])
        active = [delegation for delegation in existing if delegation.get("status") == ACTIVE]
        sameActive = [delegation for delegation in active if delegation.get("to") == outcome.toId]
        otherActive = [delegation for delegation in active if delegation.get("to") != outcome.toId]
        sameDeleted = [delegation for delegation in existing
                       if delegation.get("status") == DELETED and delegation.get("to") == outcome.toId]
        if outcome.fromId == outcome.toId and reference != row.contractId:
            outcome.outcome = SAME_INSTITUTION
            outcome.note = _joinNotes(f"{row.contractId} and {reference} are different codes of the "
                                      "same institution", outcome.note)
        elif otherActive:
            # Also when the expected delegation is ACTIVE: the PSP must have only one.
            outcome.outcome = CONFLICT_OTHER_ACTIVE
            outcome.note = _joinNotes(
                "ACTIVE delegation(s) of the same type to " + ", ".join(
                    f"{delegation.get('to')} (id {delegation['_id']})" for delegation in otherActive),
                outcome.note)
        elif sameActive:
            outcome.outcome = ALREADY_ACTIVE
            outcome.delegationId = str(sameActive[0]["_id"])
        elif sameDeleted:
            outcome.outcome = REACTIVATE
            outcome.delegationId = str(sameDeleted[0]["_id"])
        else:
            outcome.outcome = CREATE
            outcome.delegationId = delegationId(outcome.fromId, outcome.toId, delegationType)
    return outcomes


def _joinNotes(*notes):
    return "; ".join(note for note in notes if note)


def delegationId(fromId, toId, delegationType, productId=PRODUCT_ID):
    """Same id for the same delegation, so that a re-run cannot insert it twice."""
    return str(uuid.uuid5(ID_NAMESPACE, f"{productId}|{delegationType}|{fromId}|{toId}"))


def javaIsoNow(now=None):
    """The current time as institution-ms stores it (ISO_OFFSET_DATE_TIME in UTC)."""
    now = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    text = now.strftime("%Y-%m-%dT%H:%M:%S")
    fraction = f"{now.microsecond:06d}".rstrip("0")
    return f"{text}.{fraction}Z" if fraction else f"{text}Z"


def isThrottled(error):
    details = getattr(error, "details", None)
    writeErrors = details.get("writeErrors", []) if isinstance(details, dict) else []
    return (getattr(error, "code", None) == COSMOS_TOO_MANY_REQUESTS
            or any(writeError.get("code") == COSMOS_TOO_MANY_REQUESTS for writeError in writeErrors)
            or "16500" in str(error))


def withRetry(operation, sleep=time.sleep):
    """Retry an operation throttled by Cosmos DB: a throttled request is not executed."""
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


def checkTenantTagging(institutions, delegations):
    for collection in (institutions, delegations):
        untagged = withRetry(lambda: collection.count_documents({"tenantId": None}))
        if untagged:
            raise RuntimeError(
                f"{untagged} document(s) of {collection.name} have no tenantId: run "
                "backfill_tenant_id.py first, otherwise the migration would ignore them")


def _batches(values, batchSize):
    values = sorted(values)
    for start in range(0, len(values), batchSize):
        yield values[start:start + batchSize]


def loadInstitutionsByIdSeq(institutions, tenant, idSeqs, batchSize):
    """idSeq number -> institutions of the tenant whose idSeq is one of idSeqs."""
    result = defaultdict(list)
    projection = {"idSeq": 1, "taxCode": 1, "description": 1, "parentDescription": 1, "isTest": 1,
                  "onboarding.productId": 1, "onboarding.institutionType": 1}
    for batch in _batches(idSeqs, batchSize):
        query = tenantScope(tenant, {"idSeq": {"$in": batch}})
        for institution in withRetry(lambda: list(institutions.find(query, projection))):
            result[idSeqNumber(institution["idSeq"])].append(institution)
    return result


def loadDelegationsByFrom(delegations, tenant, fromIds, batchSize):
    result = defaultdict(list)
    projection = {"from": 1, "to": 1, "type": 1, "status": 1}
    for batch in _batches(fromIds, batchSize):
        query = tenantScope(tenant, {"productId": PRODUCT_ID,
                                     "type": {"$in": list(DELEGATION_COLUMNS)},
                                     "from": {"$in": batch}})
        for delegation in withRetry(lambda: list(delegations.find(query, projection))):
            result[(delegation["from"], delegation["type"])].append(delegation)
    return result


def buildPlan(institutions, delegations, tenant, rows, batchSize):
    fileProblems = checkFile(rows)
    institutionsByIdSeq = loadInstitutionsByIdSeq(
        institutions, tenant, set().union(*(idSeqCandidates(row) for row in rows)), batchSize)
    resolutions = resolveInstitutions(rows, institutionsByIdSeq)
    fromIds = {resolution.institution["_id"] for resolution in resolutions.values()
               if resolution.institution is not None}
    existing = loadDelegationsByFrom(delegations, tenant, fromIds, batchSize)
    return fileProblems, resolutions, planDelegations(rows, fileProblems, resolutions, existing)


def delegationDocument(outcome, fromInstitution, toInstitution, tenant, now):
    """The document POST /delegations of institution-ms would save (null fields are omitted)."""
    document = {
        "_id": outcome.delegationId,
        "tenantId": tenant,
        "from": outcome.fromId,
        "institutionFromName": fromInstitution.get("description"),
        "institutionToName": toInstitution.get("description"),
        "institutionFromRootName": fromInstitution.get("parentDescription"),
        "to": outcome.toId,
        "toTaxCode": toInstitution.get("taxCode"),
        "fromTaxCode": fromInstitution.get("taxCode"),
        "toType": institutionType(toInstitution),
        "fromType": institutionType(fromInstitution),
        "productId": PRODUCT_ID,
        "type": outcome.type,
        "status": ACTIVE,
        "createdAt": now,
        "isTest": True if fromInstitution.get("isTest") or toInstitution.get("isTest") else None,
        "_class": DELEGATION_CLASS,
    }
    return {key: value for key, value in document.items() if value is not None}


def _activeOfSameType(delegations, tenant, outcome):
    return withRetry(lambda: delegations.find_one(tenantScope(tenant, {
        "from": outcome.fromId, "productId": PRODUCT_ID, "type": outcome.type, "status": ACTIVE})))


def applyOutcome(delegations, tenant, outcome, fromInstitution, toInstitution, now):
    """Write one delegation; return False if the data changed since the plan."""
    if _activeOfSameType(delegations, tenant, outcome) is not None:
        return False
    if outcome.outcome == CREATE:
        try:
            withRetry(lambda: delegations.insert_one(
                delegationDocument(outcome, fromInstitution, toInstitution, tenant, now)))
        except DuplicateKeyError:
            # Inserted meanwhile, e.g. by another run of the script.
            return False
        return True
    update = {"updatedAt": now, "closedAt": None, "status": ACTIVE,
              "institutionFromName": fromInstitution.get("description"),
              "institutionToName": toInstitution.get("description")}
    if fromInstitution.get("isTest") or toInstitution.get("isTest"):
        update["isTest"] = True
    result = withRetry(lambda: delegations.update_one(
        tenantScope(tenant, {"_id": outcome.delegationId, "status": DELETED}), {"$set": update}))
    return result.matched_count == 1


def isActive(delegations, tenant, outcome):
    return withRetry(lambda: delegations.find_one(tenantScope(tenant, {
        "from": outcome.fromId, "to": outcome.toId, "productId": PRODUCT_ID, "type": outcome.type,
        "status": ACTIVE}))) is not None


def hasOtherActive(delegations, tenant, outcome):
    return withRetry(lambda: delegations.find_one(tenantScope(tenant, {
        "from": outcome.fromId, "to": {"$ne": outcome.toId}, "productId": PRODUCT_ID,
        "type": outcome.type, "status": ACTIVE}))) is not None


def checkOnly(rows):
    """--file-only: the checks of the file, without reading the database."""
    fileProblems = checkFile(rows)
    return RunResult(fileProblems, planFromFile(rows, fileProblems))


def run(institutions, delegations, tenant, rows, apply, batchSize=200, onPlanned=None):
    """onPlanned(result) is called with the plan before any write, e.g. to write the report."""
    checkTenantTagging(institutions, delegations)
    fileProblems, resolutions, outcomes = buildPlan(institutions, delegations, tenant, rows, batchSize)
    result = RunResult(fileProblems, outcomes)
    toWrite = [outcome for outcome in outcomes if outcome.outcome in WRITES]
    if apply and not fileProblems:
        for outcome in toWrite:
            outcome.applyStatus = NOT_ATTEMPTED
    if onPlanned is not None:
        onPlanned(result)
    if not apply or fileProblems:
        return result

    result.applied = True
    institutionsById = {resolution.institution["_id"]: resolution.institution
                        for resolution in resolutions.values() if resolution.institution is not None}
    now = javaIsoNow()
    for outcome in toWrite:
        outcome.applyStatus = FAILED
        if applyOutcome(delegations, tenant, outcome, institutionsById[outcome.fromId],
                        institutionsById[outcome.toId], now):
            outcome.applyStatus = WRITTEN
        else:
            outcome.applyStatus = SKIPPED
            outcome.outcome = CHANGED_SINCE_PLAN
            outcome.note = _joinNotes("the delegations changed while the script was running: "
                                      "re-run the dry run", outcome.note)
    # Count on the stored data, not on the write results. A delegation created meanwhile by
    # another writer cannot be excluded by the check before the write: report it.
    for outcome in toWrite:
        if outcome.applyStatus != WRITTEN:
            continue
        if not isActive(delegations, tenant, outcome):
            result.notWritten.append(outcome)
        elif hasOtherActive(delegations, tenant, outcome):
            result.conflicted.append(outcome)
            outcome.note = _joinNotes("another ACTIVE delegation of the same type was created during "
                                      "the run: solve the conflict", outcome.note)
        else:
            result.written += 1
    return result


def writeCsv(path, columns, values):
    with open(path, "w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(columns)
        writer.writerows(values)


def writeReport(path, outcomes):
    writeCsv(path, REPORT_COLUMNS, (
        [outcome.row.line, _raw(outcome.row), outcome.row.taxCode, outcome.row.name,
         outcome.type, _raw(outcome.row, outcome.type), outcome.outcome, outcome.fromId, outcome.toId,
         outcome.delegationId, outcome.applyStatus, outcome.note] for outcome in outcomes))


def fileProblemsReportPath(reportPath):
    base, extension = os.path.splitext(reportPath)
    return f"{base}_file_problems{extension or '.csv'}"


def writeFileProblemsReport(path, problems):
    writeCsv(path, FILE_PROBLEM_COLUMNS, (
        [problem.line, problem.contractId, problem.column, problem.value, problem.problem]
        for problem in problems))


def printSummary(result, apply, reportPath, fileOnly=False):
    if result.fileProblems:
        counts = defaultdict(int)
        for problem in result.fileProblems:
            counts[problem.problem] += 1
        print(f"{AnsiColors.ERROR}Problems in the file (nothing is written until they are solved, "
              f"see {fileProblemsReportPath(reportPath)}):{AnsiColors.ENDC}")
        for problem, count in sorted(counts.items()):
            print(f"  {AnsiColors.ERROR}{problem}{AnsiColors.ENDC}: {count}")
        print()
    counts = defaultdict(lambda: defaultdict(int))
    for outcome in result.outcomes:
        counts[outcome.outcome][outcome.type] += 1
    print("Delegations by outcome:")
    for outcome, byType in sorted(counts.items()):
        color = AnsiColors.OK if outcome in FINE else (
            AnsiColors.ERROR if outcome.startswith("CONFLICT") or outcome == INVALID_REFERENCE
            else AnsiColors.WARNING)
        detail = ", ".join(f"{delegationType} {count}" for delegationType, count in sorted(byType.items()))
        print(f"  {color}{outcome}{AnsiColors.ENDC}: {sum(byType.values())} ({detail})")
    chains = sum(1 for outcome in result.outcomes if CHAIN in outcome.note)
    if chains:
        print(f"  {AnsiColors.WARNING}{chains} delegation(s) point to an institution that points its own "
              f"reference to another one ({CHAIN} in the report): check them{AnsiColors.ENDC}")
    writes = [outcome for outcome in result.outcomes if outcome.outcome in WRITES]
    if fileOnly:
        inFile = sum(1 for outcome in result.outcomes if outcome.outcome == IN_FILE)
        print(f"\nFile check only: the file asks for {inFile} delegation(s) ({IN_FILE}); the "
              "institutions and the existing delegations are not checked. Run without --file-only "
              "after the idSeq migration to compare them.")
    elif result.applied:
        print(f"\nWrote {result.written} delegation(s); delegation-cdc publishes one event for each.")
        if result.notWritten:
            print(f"{AnsiColors.ERROR}{len(result.notWritten)} delegation(s) are not ACTIVE after the "
                  f"write: re-run the dry run{AnsiColors.ENDC}")
        if result.conflicted:
            print(f"{AnsiColors.ERROR}{len(result.conflicted)} delegation(s) were written, but meanwhile "
                  f"another ACTIVE delegation of the same type was created for the same PSP: solve the "
                  f"conflict (see the report){AnsiColors.ENDC}")
    elif apply:
        print(f"\n{AnsiColors.ERROR}Nothing written: solve the problems of the file first."
              f"{AnsiColors.ENDC}")
    else:
        print(f"\nWould create or reactivate {len(writes)} delegation(s). Re-run with --apply to write.")
    print(f"Report: {reportPath}")


def exitCode(result):
    if result.fileProblems or result.notWritten or result.conflicted:
        return 1
    return 1 if any(outcome.isProblem() for outcome in result.outcomes) else 0


def writeReports(reportPath, result):
    writeReport(reportPath, result.outcomes)
    problemsPath = fileProblemsReportPath(reportPath)
    if result.fileProblems:
        writeFileProblemsReport(problemsPath, result.fileProblems)
    elif os.path.exists(problemsPath):
        os.remove(problemsPath)


def main():
    args = parseArguments()

    if args.file_only:
        if args.apply:
            print(f"{AnsiColors.ERROR}--file-only writes nothing: it cannot be used with --apply."
                  f"{AnsiColors.ENDC}")
            return 2
        try:
            rows = readContracts(args.csv, args.delimiter, args.encoding)
            print(f"FILE CHECK — contracts_crm delegations, {len(rows)} CSV row(s)\n")
            reportPath = args.report or (
                f"crm_delegations_file_check_{datetime.now().strftime('%Y%m%d%H%M%S')}.csv")
            result = checkOnly(rows)
            writeReports(reportPath, result)
            printSummary(result, False, reportPath, fileOnly=True)
            return exitCode(result)
        except (ValueError, OSError) as e:
            print(f"{AnsiColors.ERROR}{e}{AnsiColors.ENDC}")
            return 2

    if not args.tenant or not args.account_name:
        print(f"{AnsiColors.ERROR}--tenant and --account-name are required (unless --file-only)."
              f"{AnsiColors.ENDC}")
        return 2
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
        rows = readContracts(args.csv, args.delimiter, args.encoding)
        client = MongoClient(mongoHost, serverSelectionTimeoutMS=10000)
        client.admin.command("ping")
        database = client[args.database]
        names = database.list_collection_names()
        for collection in (INSTITUTION_COLLECTION, DELEGATION_COLLECTION):
            if collection not in names:
                raise RuntimeError(f"{args.database}.{collection} does not exist: check MONGO_HOST "
                                   "and --database")

        mode = "APPLY" if args.apply else "DRY RUN"
        print(f"{mode} — contracts_crm delegations for tenant {args.tenant} in account "
              f"{args.account_name}, {len(rows)} CSV row(s)\n")
        reportPath = args.report or (
            f"crm_delegations_report_{args.tenant}_{datetime.now().strftime('%Y%m%d%H%M%S')}.csv")
        # The plan is written before any write (so an unwritable path stops the run first) and
        # written again at the end, also after an error, with what --apply did.
        planned = []

        def onPlanned(result):
            planned.append(result)
            writeReports(reportPath, result)

        try:
            result = run(database[INSTITUTION_COLLECTION], database[DELEGATION_COLLECTION],
                         args.tenant, rows, args.apply, args.batch_size, onPlanned)
        except (PyMongoError, RuntimeError):
            if planned and planned[0].applied:
                writeReports(reportPath, planned[0])
                print(f"{AnsiColors.ERROR}Stopped while writing: the apply_status column of "
                      f"{reportPath} shows what was written; re-run the dry run.{AnsiColors.ENDC}")
            raise
        writeReports(reportPath, result)
        printSummary(result, args.apply, reportPath)
        return exitCode(result)
    except (PyMongoError, RuntimeError, ValueError, OSError) as e:
        print(f"{AnsiColors.ERROR}{e}{AnsiColors.ENDC}")
        return 2


if __name__ == "__main__":
    sys.exit(main())
