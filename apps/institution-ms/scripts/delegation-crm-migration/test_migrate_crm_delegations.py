import importlib.util
import os
import pathlib
import tempfile
import unittest
from datetime import datetime, timezone

from pymongo import MongoClient
from pymongo.errors import OperationFailure, PyMongoError


SCRIPT_PATH = pathlib.Path(__file__).with_name("migrate_crm_delegations.py")
SPEC = importlib.util.spec_from_file_location("migrate_crm_delegations", SCRIPT_PATH)
MIGRATION = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MIGRATION)

TEST_MONGO_URI = os.getenv("CRM_DELEGATIONS_TEST_MONGO_URI")
MEMBERSHIP = MIGRATION.MEMBERSHIP
RECIPIENT = MIGRATION.RECIPIENT


def row(line, number, membership=None, recipient=None, taxCode=None):
    contractId = f"pagopa-psp-{number}"
    return MIGRATION.ContractRow(
        line=line, contractId=contractId, number=number, taxCode=taxCode or f"T{number}", name="",
        references={MEMBERSHIP: f"pagopa-psp-{membership or number}",
                    RECIPIENT: f"pagopa-psp-{recipient or number}"})


def institution(institutionId, idSeq, taxCode=None, tenantId="AR", **fields):
    storedIdSeq = MIGRATION.formatIdSeq(idSeq) if isinstance(idSeq, int) else idSeq
    return {"_id": institutionId, "idSeq": storedIdSeq, "taxCode": taxCode or f"T{idSeq}",
            "tenantId": tenantId, "description": f"Name {institutionId}",
            "onboarding": [{"productId": "prod-pagopa", "institutionType": "PSP"}], **fields}


def byIdSeq(*institutions):
    result = {}
    for item in institutions:
        result.setdefault(MIGRATION.idSeqNumber(item["idSeq"]), []).append(item)
    return result


def outcomesOf(outcomes):
    return [(outcome.row.line, outcome.type, outcome.outcome) for outcome in outcomes]


def plan(rows, institutions, existing=None):
    resolutions = MIGRATION.resolveInstitutions(rows, byIdSeq(*institutions))
    fileProblems = MIGRATION.checkFile(rows)
    return MIGRATION.planDelegations(rows, fileProblems, resolutions, existing or {})


class ReadContractsTest(unittest.TestCase):

    def test_reads_the_references_skipping_empty_rows(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "contracts.csv")
            path.write_bytes(
                "contract_id,name,tax_code,membership_id,recipient_id\r\n"
                "PAGOPA-PSP-01,Banca Più,  ab12 ,pagopa-psp-2, Pagopa-psp-1\r\n"
                ",,,,\r\n".encode("cp1252"))

            rows = MIGRATION.readContracts(str(path), encoding="cp1252")

        self.assertEqual(1, len(rows))
        self.assertEqual(("pagopa-psp-1", 1, "AB12", "Banca Più", "PAGOPA-PSP-01"),
                         (rows[0].contractId, rows[0].number, rows[0].taxCode, rows[0].name,
                          rows[0].rawContractId))
        self.assertEqual({MEMBERSHIP: "pagopa-psp-2", RECIPIENT: "pagopa-psp-1"}, rows[0].references)

    def test_rejects_a_file_without_the_reference_columns(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "contracts.csv")
            path.write_text("contract_id,tax_code\npagopa-psp-1,123\n", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "membership_id, recipient_id"):
                MIGRATION.readContracts(str(path))


class CheckFileTest(unittest.TestCase):

    def test_every_reference_must_be_a_contract_id_of_the_file(self):
        rows = [row(2, 1, membership=2), row(3, 2, recipient=9), row(4, 3)]
        rows[2].references[MEMBERSHIP] = ""

        problems = MIGRATION.checkFile(rows)

        self.assertEqual([(3, "recipient_id", "pagopa-psp-9", MIGRATION.REFERENCE_NOT_IN_FILE),
                          (4, "membership_id", "", MIGRATION.REFERENCE_NOT_IN_FILE)],
                         [(p.line, p.column, p.value, p.problem) for p in problems])

    def test_reports_repeated_and_invalid_contract_ids(self):
        rows = [row(2, 1), row(3, 1), row(4, 5)]
        rows[1].rawContractId = "pagopa-psp-01"
        rows[2].contractId, rows[2].number = "wrong", None
        rows[2].references = {MEMBERSHIP: "wrong", RECIPIENT: "wrong"}

        problems = MIGRATION.checkFile(rows)

        self.assertEqual([(2, "pagopa-psp-1", MIGRATION.DUPLICATE_CONTRACT_ID),
                          (3, "pagopa-psp-01", MIGRATION.DUPLICATE_CONTRACT_ID),
                          (4, "wrong", MIGRATION.INVALID_CONTRACT_ID)],
                         [(p.line, p.value, p.problem) for p in problems])


class PlanDelegationsTest(unittest.TestCase):

    def test_creates_both_delegations_for_every_row_also_to_the_psp_itself(self):
        rows = [row(2, 1, membership=3, recipient=3), row(3, 2, recipient=3), row(4, 3)]

        outcomes = plan(rows, [institution("a", 1), institution("b", 2), institution("mq", 3)])

        self.assertEqual([(2, MEMBERSHIP, MIGRATION.CREATE), (2, RECIPIENT, MIGRATION.CREATE),
                          (3, MEMBERSHIP, MIGRATION.CREATE), (3, RECIPIENT, MIGRATION.CREATE),
                          (4, MEMBERSHIP, MIGRATION.CREATE), (4, RECIPIENT, MIGRATION.CREATE)],
                         outcomesOf(outcomes))
        self.assertEqual(("a", "mq"), (outcomes[0].fromId, outcomes[0].toId))
        self.assertEqual(("b", "b", MIGRATION.SELF_NOTE),
                         (outcomes[2].fromId, outcomes[2].toId, outcomes[2].note))
        self.assertEqual(MIGRATION.delegationId("a", "mq", MEMBERSHIP), outcomes[0].delegationId)
        self.assertNotEqual(outcomes[0].delegationId, outcomes[1].delegationId)

    def test_compares_with_the_stored_delegations(self):
        rows = [row(2, 1, membership=3, recipient=3), row(3, 2, membership=3, recipient=3), row(4, 3)]
        existing = {
            ("a", MEMBERSHIP): [{"_id": "d1", "to": "mq", "status": "ACTIVE"}],
            ("a", RECIPIENT): [{"_id": "d2", "to": "mq", "status": "DELETED"}],
            ("b", MEMBERSHIP): [{"_id": "d3", "to": "other", "status": "ACTIVE"},
                                {"_id": "d4", "to": "mq", "status": "DELETED"}],
            ("b", RECIPIENT): [{"_id": "d5", "to": "mq", "status": "ACTIVE"},
                               {"_id": "d6", "to": "other", "status": "ACTIVE"}],
        }

        outcomes = plan(rows, [institution("a", 1), institution("b", 2), institution("mq", 3)], existing)

        self.assertEqual([MIGRATION.ALREADY_ACTIVE, MIGRATION.REACTIVATE,
                          MIGRATION.CONFLICT_OTHER_ACTIVE, MIGRATION.CONFLICT_OTHER_ACTIVE],
                         [outcome.outcome for outcome in outcomes[:4]])
        self.assertEqual(["d1", "d2", ""], [outcome.delegationId for outcome in outcomes[:3]])
        self.assertIn("other (id d3)", outcomes[2].note)
        self.assertIn("other (id d6)", outcomes[3].note)
        self.assertTrue(outcomes[2].isProblem())

    def test_different_codes_of_the_same_institution_are_a_problem(self):
        rows = [row(2, 1, membership=2), row(3, 2)]
        same = MIGRATION.Resolution(institution=institution("a", 1))
        outcomes = MIGRATION.planDelegations(rows, [], {"pagopa-psp-1": same, "pagopa-psp-2": same}, {})

        self.assertEqual([MIGRATION.SAME_INSTITUTION, MIGRATION.CREATE],
                         [outcome.outcome for outcome in outcomes[:2]])

    def test_needs_the_institution_with_the_idseq_and_the_tax_code_of_the_row(self):
        rows = [row(2, 1, membership=3), row(3, 2, membership=3), row(4, 3),
                row(5, 4, membership=5), row(6, 5)]

        outcomes = plan(rows, [institution("b", 2, taxCode=" t2 "), institution("mq", 3),
                               institution("d", 4), institution("e1", 5), institution("e2", 5)])

        self.assertEqual([(2, MEMBERSHIP, MIGRATION.UNRESOLVED_FROM), (3, MEMBERSHIP, MIGRATION.CREATE),
                          (4, MEMBERSHIP, MIGRATION.CREATE), (5, MEMBERSHIP, MIGRATION.UNRESOLVED_TO),
                          (6, MEMBERSHIP, MIGRATION.UNRESOLVED_FROM)],
                         [o for o in outcomesOf(outcomes) if o[1] == MEMBERSHIP])
        self.assertIn(MIGRATION.CRM_CODE_NOT_ASSIGNED, outcomes[0].note)
        self.assertIn(MIGRATION.ID_SEQ_DUPLICATED, outcomes[6].note)

        mismatch = plan([row(2, 1, membership=2), row(3, 2)],
                        [institution("a", 1, taxCode="OTHER"), institution("b", 2)])
        self.assertEqual(MIGRATION.UNRESOLVED_FROM, mismatch[0].outcome)
        self.assertIn(MIGRATION.TAX_CODE_MISMATCH, mismatch[0].note)

    def test_marks_invalid_references_and_chains(self):
        rows = [row(2, 1, membership=2, recipient=9), row(3, 2, membership=3), row(4, 3)]

        outcomes = plan(rows, [institution("a", 1), institution("b", 2), institution("c", 3)])

        self.assertEqual([MIGRATION.CREATE, MIGRATION.INVALID_REFERENCE],
                         [outcome.outcome for outcome in outcomes[:2]])
        self.assertIn("CHAIN: pagopa-psp-2 has membership_id pagopa-psp-3", outcomes[0].note)


class FormatTest(unittest.TestCase):

    def test_file_only_checks_the_references_without_the_database(self):
        rows = [row(2, 1, membership=2, recipient=9), row(3, 2, membership=3), row(4, 3)]

        result = MIGRATION.checkOnly(rows)

        self.assertEqual([(2, MEMBERSHIP, MIGRATION.IN_FILE), (2, RECIPIENT, MIGRATION.INVALID_REFERENCE),
                          (3, MEMBERSHIP, MIGRATION.IN_FILE), (3, RECIPIENT, MIGRATION.IN_FILE),
                          (4, MEMBERSHIP, MIGRATION.IN_FILE), (4, RECIPIENT, MIGRATION.IN_FILE)],
                         outcomesOf(result.outcomes))
        self.assertIn(MIGRATION.CHAIN, result.outcomes[0].note)
        self.assertEqual(MIGRATION.SELF_NOTE, result.outcomes[3].note)
        self.assertEqual([MIGRATION.REFERENCE_NOT_IN_FILE], [p.problem for p in result.fileProblems])
        self.assertEqual(1, MIGRATION.exitCode(result))
        self.assertEqual(0, MIGRATION.exitCode(MIGRATION.checkOnly(rows[1:])))

    def test_compares_codes_by_number(self):
        self.assertEqual(1, MIGRATION.parseContractNumber("pagopa-psp-01"))
        self.assertEqual("pagopa-psp-1", MIGRATION.canonicalCode(" PAGOPA-PSP-01 "))
        for code in ("pagopa-psp-0", "pagopa-pa-1", "other-psp-1", "pagopa-psp-", f"pagopa-psp-{2 ** 63}"):
            self.assertIsNone(MIGRATION.parseContractNumber(code), code)
        self.assertEqual("pagopa-pa-1", MIGRATION.canonicalCode("Pagopa-PA-1"))

    def test_looks_for_the_idseq_as_written_and_with_or_without_padding(self):
        rows = [row(2, 9), row(3, 9), row(4, 382)]
        rows[1].rawContractId = "PAGOPA-PSP-009"

        self.assertEqual([{"9", "09"}, {"9", "09", "009"}, {"382"}],
                         [MIGRATION.idSeqCandidates(r) for r in rows])
        self.assertEqual([9, None, None], [MIGRATION.idSeqNumber(v) for v in ("09", 9, "a1")])

    def test_writes_dates_as_institution_ms(self):
        self.assertEqual("2026-12-16T10:20:30.12Z",
                         MIGRATION.javaIsoNow(datetime(2026, 12, 16, 10, 20, 30, 120000, timezone.utc)))
        self.assertEqual("2026-12-16T10:20:30Z",
                         MIGRATION.javaIsoNow(datetime(2026, 12, 16, 10, 20, 30, tzinfo=timezone.utc)))

    def test_names_the_file_problems_report_after_the_report(self):
        self.assertEqual(os.path.join("out", "report_file_problems.csv"),
                         MIGRATION.fileProblemsReportPath(os.path.join("out", "report.csv")))

    def test_validates_the_account_and_retries_only_throttling(self):
        cosmos = "mongodb://user:secret@selc-p-cosmosdb-mongodb-account.mongo.cosmos.azure.com:10255/"
        MIGRATION.validateAccount(cosmos, "selc-p-cosmosdb-mongodb-account", "AR")
        with self.assertRaisesRegex(ValueError, "belongs to tenant AR"):
            MIGRATION.validateAccount(cosmos, "selc-p-cosmosdb-mongodb-account", "PNPG")

        calls = []

        def throttledOnce():
            calls.append(1)
            if len(calls) < 2:
                raise OperationFailure("Request rate is large", code=16500)
            return "done"

        self.assertEqual("done", MIGRATION.withRetry(throttledOnce, sleep=lambda _: None))


@unittest.skipUnless(TEST_MONGO_URI, "set CRM_DELEGATIONS_TEST_MONGO_URI to run the tests on a real MongoDB")
class MongoMigrationTest(unittest.TestCase):

    def setUp(self):
        self.client = MongoClient(TEST_MONGO_URI, serverSelectionTimeoutMS=5000)
        self.database = self.client["crm_delegations_test"]
        self.institutions = self.database[MIGRATION.INSTITUTION_COLLECTION]
        self.delegations = self.database[MIGRATION.DELEGATION_COLLECTION]
        self.institutions.drop()
        self.delegations.drop()
        self.institutions.insert_many([
            institution("a", 1),
            institution("b", 2, isTest=True),
            institution("mq", 3, parentDescription="Group"),
            institution("pnpg-mq", 3, tenantId="PNPG"),
        ])
        self.rows = [row(2, 1, membership=3, recipient=3), row(3, 2, recipient=3), row(4, 3)]

    def tearDown(self):
        self.client.drop_database("crm_delegations_test")
        self.client.close()

    def apply(self, rows=None):
        return MIGRATION.run(self.institutions, self.delegations, "AR", rows or self.rows,
                             apply=True, batchSize=2)

    def stored(self):
        return {(d["from"], d["to"], d["type"]): d for d in self.delegations.find()}

    def test_dry_run_writes_nothing(self):
        result = MIGRATION.run(self.institutions, self.delegations, "AR", self.rows, apply=False)

        self.assertEqual(6, sum(1 for o in result.outcomes if o.outcome == MIGRATION.CREATE))
        self.assertEqual(0, self.delegations.count_documents({}))

    def test_finds_the_institutions_by_the_number_of_their_idseq(self):
        self.institutions.insert_many([institution("p9", "9"), institution("p10", 10)])
        rows = [row(2, 9, membership=10), row(3, 10)]
        rows[0].rawContractId = "pagopa-psp-09"

        result = MIGRATION.run(self.institutions, self.delegations, "AR", rows, apply=False)

        self.assertEqual([(2, MEMBERSHIP, MIGRATION.CREATE), (2, RECIPIENT, MIGRATION.CREATE),
                          (3, MEMBERSHIP, MIGRATION.CREATE), (3, RECIPIENT, MIGRATION.CREATE)],
                         outcomesOf(result.outcomes))
        self.assertEqual(("p9", "p10"), (result.outcomes[0].fromId, result.outcomes[0].toId))

        self.institutions.insert_one(institution("other-p9", "09", taxCode="T9"))
        again = MIGRATION.run(self.institutions, self.delegations, "AR", rows, apply=False)

        self.assertEqual(MIGRATION.UNRESOLVED_FROM, again.outcomes[0].outcome)
        self.assertIn("idSeq number 9 is on other-p9 ('09'), p9 ('9')", again.outcomes[0].note)

    def test_apply_creates_the_delegations_as_the_api_and_a_rerun_creates_nothing(self):
        result = self.apply()

        self.assertEqual((6, []), (result.written, result.notWritten))
        stored = self.stored()
        self.assertEqual({("a", "mq", MEMBERSHIP), ("a", "mq", RECIPIENT), ("b", "b", MEMBERSHIP),
                          ("b", "mq", RECIPIENT), ("mq", "mq", MEMBERSHIP), ("mq", "mq", RECIPIENT)},
                         set(stored))
        document = stored[("a", "mq", MEMBERSHIP)]
        createdAt = document.pop("createdAt")
        self.assertEqual({
            "_id": MIGRATION.delegationId("a", "mq", MEMBERSHIP), "tenantId": "AR", "from": "a",
            "institutionFromName": "Name a", "institutionToName": "Name mq", "to": "mq",
            "toTaxCode": "T3", "fromTaxCode": "T1", "toType": "PSP", "fromType": "PSP",
            "productId": "prod-pagopa", "type": MEMBERSHIP, "status": "ACTIVE",
            "_class": MIGRATION.DELEGATION_CLASS}, document)
        self.assertTrue(datetime.fromisoformat(createdAt.replace("Z", "+00:00")))
        self.assertTrue(stored[("b", "mq", RECIPIENT)]["isTest"])
        self.assertEqual(("Name b", "Name b", "T2", "T2"),
                         tuple(stored[("b", "b", MEMBERSHIP)][field] for field in
                               ("institutionFromName", "institutionToName", "fromTaxCode", "toTaxCode")))

        again = self.apply()

        self.assertEqual(0, again.written)
        self.assertEqual(6, sum(1 for o in again.outcomes if o.outcome == MIGRATION.ALREADY_ACTIVE))
        self.assertEqual(0, MIGRATION.exitCode(again))
        self.assertEqual(6, self.delegations.count_documents({}))

    def test_problems_of_the_file_block_every_write(self):
        rows = self.rows + [row(5, 4, membership=99)]
        self.institutions.insert_one(institution("d", 4))

        result = self.apply(rows)

        self.assertFalse(result.applied)
        self.assertEqual([MIGRATION.REFERENCE_NOT_IN_FILE], [p.problem for p in result.fileProblems])
        self.assertEqual(0, self.delegations.count_documents({}))
        self.assertEqual(1, MIGRATION.exitCode(result))

    def test_leaves_conflicts_alone_and_reactivates_deleted_delegations(self):
        self.institutions.insert_one(institution("other", 9))
        self.delegations.insert_many([
            {"_id": "old-membership", "tenantId": "AR", "from": "a", "to": "other",
             "productId": "prod-pagopa", "type": MEMBERSHIP, "status": "ACTIVE"},
            {"_id": "old-recipient", "tenantId": "AR", "from": "a", "to": "mq",
             "productId": "prod-pagopa", "type": RECIPIENT, "status": "DELETED",
             "closedAt": "2026-01-01T00:00:00Z"},
        ])

        result = self.apply()

        self.assertEqual([MIGRATION.CONFLICT_OTHER_ACTIVE, MIGRATION.REACTIVATE],
                         [o.outcome for o in result.outcomes[:2]])
        stored = self.stored()
        self.assertNotIn(("a", "mq", MEMBERSHIP), stored)
        self.assertEqual("ACTIVE", stored[("a", "other", MEMBERSHIP)]["status"])
        reactivated = stored[("a", "mq", RECIPIENT)]
        self.assertEqual(("old-recipient", "ACTIVE", None),
                         (reactivated["_id"], reactivated["status"], reactivated["closedAt"]))
        self.assertIn("updatedAt", reactivated)
        self.assertEqual(1, MIGRATION.exitCode(result))

    def test_refuses_untagged_documents(self):
        self.delegations.insert_one({"_id": "legacy", "from": "a", "to": "mq"})

        with self.assertRaisesRegex(RuntimeError, "Delegations have no tenantId"):
            self.apply()

        self.assertEqual(1, self.delegations.count_documents({}))

    def test_records_what_was_written_when_a_write_fails(self):
        planned, statusesAtPlan = [], []

        def onPlanned(result):
            planned.append(result)
            statusesAtPlan.extend(o.applyStatus for o in result.outcomes if o.outcome in MIGRATION.WRITES)

        with self.assertRaises(PyMongoError):
            MIGRATION.run(self.institutions, _Proxy(self.delegations, failOnInsert=2), "AR", self.rows,
                          apply=True, batchSize=2, onPlanned=onPlanned)

        self.assertEqual([MIGRATION.NOT_ATTEMPTED] * 6, statusesAtPlan)
        statuses = [o.applyStatus for o in planned[0].outcomes if o.applyStatus]
        self.assertEqual([MIGRATION.WRITTEN, MIGRATION.FAILED] + [MIGRATION.NOT_ATTEMPTED] * 4, statuses)
        self.assertEqual(1, self.delegations.count_documents({}))

    def test_reports_a_conflicting_delegation_created_during_the_run(self):
        racing = _Proxy(self.delegations, raceOnInsert=1)

        result = MIGRATION.run(self.institutions, racing, "AR", self.rows, apply=True, batchSize=2)

        self.assertEqual((5, 1), (result.written, len(result.conflicted)))
        self.assertIn("created during the run", result.conflicted[0].note)
        self.assertEqual(1, MIGRATION.exitCode(result))


class _Proxy:
    """A Delegations collection that fails, or lets another writer race, on the n-th insert."""

    def __init__(self, collection, failOnInsert=None, raceOnInsert=None):
        self.collection = collection
        self.failOnInsert = failOnInsert
        self.raceOnInsert = raceOnInsert
        self.inserts = 0

    def __getattr__(self, name):
        return getattr(self.collection, name)

    def insert_one(self, document):
        self.inserts += 1
        if self.inserts == self.failOnInsert:
            raise PyMongoError("connection lost")
        inserted = self.collection.insert_one(document)
        if self.inserts == self.raceOnInsert:
            self.collection.insert_one({**document, "_id": "racing", "to": "elsewhere"})
        return inserted


if __name__ == "__main__":
    unittest.main()
