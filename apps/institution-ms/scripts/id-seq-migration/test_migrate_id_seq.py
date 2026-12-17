import importlib.util
import os
import pathlib
import tempfile
import unittest

from pymongo import MongoClient
from pymongo.errors import OperationFailure


SCRIPT_PATH = pathlib.Path(__file__).with_name("migrate_id_seq.py")
SPEC = importlib.util.spec_from_file_location("migrate_id_seq", SCRIPT_PATH)
MIGRATION = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MIGRATION)

TEST_MONGO_URI = os.getenv("ID_SEQ_TEST_MONGO_URI")


def row(line, taxCode, number, contractId=None, idSeq=None):
    idSeq = idSeq or (None if number is None else MIGRATION.formatIdSeq(number))
    return MIGRATION.ContractRow(
        line=line, contractId=contractId or f"pagopa-psp-{idSeq}", taxCode=taxCode, name="",
        number=number, idSeq=idSeq)


def institution(institutionId, taxCode, institutionType="PSP", tenantId="AR",
                productId="prod-pagopa", **fields):
    return {"_id": institutionId, "taxCode": taxCode, "tenantId": tenantId,
            "onboarding": [{"productId": productId, "institutionType": institutionType}],
            **fields}


def byTaxCode(*institutions):
    result = {}
    for item in institutions:
        result.setdefault(item["taxCode"], []).append(item)
    return result


def outcomesOf(plan):
    return [(outcome.row.line, outcome.outcome, outcome.institutionIds) for outcome in plan.outcomes]


class ReadContractsTest(unittest.TestCase):

    def test_parses_the_number_of_the_contract_id(self):
        self.assertEqual(382, MIGRATION.parseContractNumber("pagopa-psp-382"))
        self.assertEqual(1, MIGRATION.parseContractNumber("pagopa-psp-01"))
        self.assertEqual("09", MIGRATION.parseContractIdSeq("pagopa-psp-09"))
        self.assertEqual("382", MIGRATION.parseContractIdSeq("pagopa-psp-382"))
        self.assertEqual(2 ** 63 - 1, MIGRATION.parseContractNumber(f"pagopa-psp-{2 ** 63 - 1}"))
        self.assertIsNone(MIGRATION.parseContractNumber(f"pagopa-psp-{2 ** 63}"))
        self.assertIsNone(MIGRATION.parseContractIdSeq("pagopa-psp-00"))
        self.assertIsNone(MIGRATION.parseContractNumber("pagopa-psp-"))
        self.assertIsNone(MIGRATION.parseContractNumber("382"))

    def test_formats_the_counter_values_like_institution_ms(self):
        self.assertEqual(["01", "09", "10", "100"],
                         [MIGRATION.formatIdSeq(number) for number in (1, 9, 10, 100)])

    def test_reads_rows_with_bom_and_normalizes_the_tax_code(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "contracts.csv")
            path.write_text(
                "\ufeffcontract_id,name,tax_code,pec_mail\n"
                "pagopa-psp-382,Bank,  ab12 ,x@example.test\n"
                "pagopa-psp-09,Small,cd34,\n"
                "wrong,Other,,\n", encoding="utf-8")

            rows = MIGRATION.readContracts(str(path))

        self.assertEqual(
            [(2, "pagopa-psp-382", "AB12", "Bank", 382, "382"),
             (3, "pagopa-psp-09", "CD34", "Small", 9, "09"),
             (4, "wrong", "", "Other", None, None)],
            [(r.line, r.contractId, r.taxCode, r.name, r.number, r.idSeq) for r in rows])

    def test_rejects_a_file_without_the_required_columns(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "contracts.csv")
            path.write_text("contract_id;tax_code\npagopa-psp-1;123\n", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "--delimiter"):
                MIGRATION.readContracts(str(path))


class PlanImportTest(unittest.TestCase):

    def test_imports_matched_rows_and_reserves_the_numbers_of_unmatched_ones(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T9", 50)], byTaxCode(institution("i1", "T1")), {})

        self.assertEqual([(2, MIGRATION.IMPORT, ["i1"]), (3, MIGRATION.NOT_FOUND, [])],
                         outcomesOf(plan))
        self.assertEqual([plan.outcomes[1]],
                         MIGRATION.unmatchedOutcomes(plan.outcomes, MIGRATION.NOT_FOUND))
        self.assertEqual({"i1": "10"}, plan.imports)
        self.assertEqual(50, plan.maxNumber)

    def test_selects_the_pagopa_psp_among_institutions_with_the_same_tax_code_and_reports_it(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10)],
            byTaxCode(institution("pa", "T1", "PA"), institution("psp", "T1")), {})

        self.assertEqual({"psp": "10"}, plan.imports)
        self.assertIn(MIGRATION.PSP_SELECTED, plan.outcomes[0].note)
        self.assertIn("pa, psp", plan.outcomes[0].note)

    def test_selects_the_parent_among_several_pagopa_psps_and_reports_it(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10)],
            byTaxCode(institution("uo", "T1", subunitCode="UO1"), institution("parent", "T1"),
                      institution("pa", "T1", "PA")), {})

        self.assertEqual({"parent": "10"}, plan.imports)
        self.assertIn(MIGRATION.PARENT_SELECTED, plan.outcomes[0].note)
        self.assertIn("parent, uo", plan.outcomes[0].note)

    def test_several_pagopa_psps_without_a_single_parent_are_a_conflict(self):
        for psps in ([institution("a", "T1"), institution("b", "T1")],
                     [institution("a", "T1", subunitCode="A"), institution("b", "T1", subunitCode="B")]):
            plan = MIGRATION.planImport(
                [row(2, "T1", 10)], byTaxCode(*psps, institution("pa", "T1", "PA")), {})

            self.assertEqual([(2, MIGRATION.AMBIGUOUS_TAX_CODE, ["a", "b"])], outcomesOf(plan))
            self.assertEqual({}, plan.imports)
            self.assertEqual({"a", "b"}, plan.excluded)

    def test_rows_without_a_pagopa_psp_are_reported_apart_and_reserve_their_number(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T2", 20)],
            byTaxCode(institution("pa", "T1", "PA"), institution("io-psp", "T2", productId="prod-io")),
            {})

        self.assertEqual([(2, MIGRATION.NO_PAGOPA_PSP, ["pa"]), (3, MIGRATION.NO_PAGOPA_PSP, ["io-psp"])],
                         outcomesOf(plan))
        self.assertEqual(plan.outcomes,
                         MIGRATION.unmatchedOutcomes(plan.outcomes, MIGRATION.NO_PAGOPA_PSP))
        self.assertEqual(({}, set(), 20), (plan.imports, plan.excluded, plan.maxNumber))

    def test_tax_codes_stored_with_another_case_or_spaces_are_reported_apart(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T2", 20), row(4, "T3", 30)],
            byTaxCode(institution("pa", "T2", "PA"), institution("psp-3", "T3")), {},
            {"T1": [institution("psp-1", "t1 ")], "T2": [institution("psp-2", " t2")],
             "T3": [institution("other", "t3")]})

        self.assertEqual([(2, MIGRATION.TAX_CODE_MISMATCH, ["psp-1"]),
                          (3, MIGRATION.TAX_CODE_MISMATCH, ["psp-2"]),
                          (4, MIGRATION.IMPORT, ["psp-3"])], outcomesOf(plan))
        self.assertIn("psp-1 't1 ' (prod-pagopa PSP)", plan.outcomes[0].note)
        self.assertIn("not pagoPA PSPs: pa", plan.outcomes[1].note)
        self.assertEqual(plan.outcomes[:2],
                         MIGRATION.unmatchedOutcomes(plan.outcomes, MIGRATION.TAX_CODE_MISMATCH))
        self.assertEqual(({"psp-3": "30"}, set(), 30), (plan.imports, plan.excluded, plan.maxNumber))

    def test_same_institution_with_different_codes_is_a_conflict(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T1", 11)], byTaxCode(institution("i1", "T1")), {})

        self.assertEqual([MIGRATION.DIFFERENT_CODES] * 2,
                         [outcome.outcome for outcome in plan.outcomes])
        self.assertEqual({}, plan.imports)
        self.assertEqual({"i1"}, plan.excluded)
        self.assertEqual(11, plan.maxNumber)

    def test_same_number_on_different_institutions_is_a_conflict_also_with_unmatched_rows(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T2", 10), row(4, "T3", 20), row(5, "T9", 20)],
            byTaxCode(institution("i1", "T1"), institution("i2", "T2"), institution("i3", "T3")),
            {})

        self.assertEqual([MIGRATION.SAME_NUMBER] * 4,
                         [outcome.outcome for outcome in plan.outcomes])
        self.assertIn(MIGRATION.NOT_FOUND, plan.outcomes[3].note)
        self.assertEqual({}, plan.imports)
        self.assertEqual({"i1", "i2", "i3"}, plan.excluded)

    def test_compares_with_the_values_already_stored(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T2", 20), row(4, "T3", 30)],
            byTaxCode(institution("i1", "T1"), institution("i2", "T2"), institution("i3", "T3")),
            {"i1": "10", "i2": "99", "i4": "30"})

        self.assertEqual([(2, MIGRATION.ALREADY_SET, ["i1"]),
                          (3, MIGRATION.EXISTING_DIFFERENT_ID_SEQ, ["i2"]),
                          (4, MIGRATION.NUMBER_ALREADY_USED, ["i3"])], outcomesOf(plan))
        self.assertEqual({}, plan.imports)
        self.assertEqual({"i3"}, plan.excluded)
        self.assertEqual(99, plan.maxNumber)

    def test_a_number_already_stored_on_another_institution_is_always_a_conflict(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 10), row(3, "T9", 20)],
            byTaxCode(institution("i1", "T1")),
            {"i1": "10", "i2": "10", "i3": "20"})

        self.assertEqual([(2, MIGRATION.NUMBER_ALREADY_USED, ["i1"]),
                          (3, MIGRATION.NUMBER_ALREADY_USED, [])], outcomesOf(plan))
        self.assertIn(MIGRATION.NOT_FOUND, plan.outcomes[1].note)
        self.assertEqual([plan.outcomes[1]],
                         MIGRATION.unmatchedOutcomes(plan.outcomes, MIGRATION.NOT_FOUND))
        self.assertEqual(set(), plan.excluded)

    def test_rows_without_tax_code_or_number_are_reported(self):
        plan = MIGRATION.planImport(
            [row(2, "", 10), row(3, "T1", None, contractId="wrong")],
            byTaxCode(institution("i1", "T1")), {})

        self.assertEqual([(2, MIGRATION.MISSING_TAX_CODE, []),
                          (3, MIGRATION.INVALID_CONTRACT_ID, [])], outcomesOf(plan))
        self.assertEqual(10, plan.maxNumber)

    def test_compares_the_codes_as_written_and_the_numbers_by_value(self):
        plan = MIGRATION.planImport(
            [row(2, "T1", 9), row(3, "T2", 20), row(4, "T3", 5, idSeq="5"), row(5, "T3", 5)],
            byTaxCode(institution("i1", "T1"), institution("i2", "T2"), institution("i3", "T3")),
            {"i1": 9, "i4": "020"})

        self.assertEqual([(2, MIGRATION.EXISTING_DIFFERENT_ID_SEQ, ["i1"]),
                          (3, MIGRATION.NUMBER_ALREADY_USED, ["i2"]),
                          (4, MIGRATION.DIFFERENT_CODES, ["i3"]),
                          (5, MIGRATION.DIFFERENT_CODES, ["i3"])], outcomesOf(plan))
        self.assertIn("stored idSeq: 9", plan.outcomes[0].note)
        self.assertIn("numbers in the CSV for the same institution: 05, 5", plan.outcomes[2].note)
        self.assertEqual(({}, {"i2", "i3"}, 20), (plan.imports, plan.excluded, plan.maxNumber))


class SafetyTest(unittest.TestCase):

    def test_names_the_unmatched_reports_after_the_report(self):
        self.assertEqual(os.path.join("out", "report_not_found.csv"),
                         MIGRATION.unmatchedReportPath(os.path.join("out", "report.csv"),
                                                       MIGRATION.NOT_FOUND))
        self.assertEqual("report_no_pagopa_psp.csv",
                         MIGRATION.unmatchedReportPath("report", MIGRATION.NO_PAGOPA_PSP))
        self.assertEqual("report_tax_code_mismatch.csv",
                         MIGRATION.unmatchedReportPath("report", MIGRATION.TAX_CODE_MISMATCH))

    def test_validates_the_account_and_the_tenant(self):
        cosmos = "mongodb://user:secret@selc-d-cosmosdb-mongodb-account.mongo.cosmos.azure.com:10255/"
        MIGRATION.validateAccount(cosmos, "selc-d-cosmosdb-mongodb-account", "AR")
        MIGRATION.validateAccount("mongodb://localhost:27017/", "local", "AR")

        with self.assertRaisesRegex(ValueError, "not expected account"):
            MIGRATION.validateAccount(cosmos, "selc-d-weu-pnpg-cosmosdb-mongodb-account", "PNPG")
        with self.assertRaisesRegex(ValueError, "belongs to tenant AR"):
            MIGRATION.validateAccount(cosmos, "selc-d-cosmosdb-mongodb-account", "PNPG")
        with self.assertRaisesRegex(ValueError, "only accepted with a MONGO_HOST on localhost"):
            MIGRATION.validateAccount(cosmos, "local", "AR")

    def test_retries_only_throttled_operations(self):
        calls = []

        def throttledTwice():
            calls.append(1)
            if len(calls) < 3:
                raise OperationFailure("Request rate is large", code=16500)
            return "done"

        self.assertEqual("done", MIGRATION.withRetry(throttledTwice, sleep=lambda _: None))
        self.assertEqual(3, len(calls))

        def failing():
            raise OperationFailure("denied", code=13)

        with self.assertRaises(OperationFailure):
            MIGRATION.withRetry(failing, sleep=lambda _: None)


@unittest.skipUnless(TEST_MONGO_URI, "set ID_SEQ_TEST_MONGO_URI to run the tests on a real MongoDB")
class MongoMigrationTest(unittest.TestCase):

    def setUp(self):
        self.client = MongoClient(TEST_MONGO_URI, serverSelectionTimeoutMS=5000)
        self.database = self.client["id_seq_migration_test"]
        self.institutions = self.database[MIGRATION.INSTITUTION_COLLECTION]
        self.counters = self.database[MIGRATION.COUNTER_COLLECTION]
        self.institutions.drop()
        self.counters.drop()
        self.institutions.insert_many([
            institution("psp-1", "T1"),
            institution("pa-1", "T1", "PA"),
            institution("psp-2", "T2"),
            institution("pa-2", "T3", "PA"),
            institution("pa-3", "T4", "PA"),
            institution("pnpg-1", "T1", tenantId="PNPG"),
        ])
        self.rows = [row(2, "T1", 382), row(3, "T2", 163), row(4, "T9", 500)]

    def tearDown(self):
        self.client.drop_database("id_seq_migration_test")
        self.client.close()

    def idSeqs(self):
        return {item["_id"]: item.get("idSeq") for item in self.institutions.find()}

    def counterValue(self):
        counter = self.counters.find_one({"_id": "idSeq"})
        return None if counter is None else counter["value"]

    def apply(self, rows=None):
        return MIGRATION.run(self.institutions, self.counters, "AR", rows or self.rows,
                             apply=True, batchSize=2)

    def verify(self, rows=None):
        return MIGRATION.verify(self.institutions, self.counters, "AR", rows or self.rows, batchSize=2)

    def test_dry_run_writes_nothing(self):
        result = MIGRATION.run(self.institutions, self.counters, "AR", self.rows, apply=False)

        self.assertEqual({"psp-1": "382", "psp-2": "163"}, result.plan.imports)
        self.assertEqual(500, result.counterTarget)
        self.assertEqual(["pa-1", "pa-2", "pa-3"], result.toNumber)
        self.assertEqual(set([None]), set(self.idSeqs().values()))
        self.assertIsNone(self.counterValue())

    def test_apply_imports_initializes_the_counter_and_numbers_the_others(self):
        result = self.apply()

        self.assertEqual({"psp-1": "382", "psp-2": "163", "pa-1": "501", "pa-2": "502",
                          "pa-3": "503", "pnpg-1": None}, self.idSeqs())
        self.assertEqual(503, self.counterValue())
        self.assertEqual((2, 3, 0), (result.imported, result.numbered, result.remainingWithoutIdSeq))
        self.assertEqual([], self.verify())

        again = self.apply()

        self.assertEqual(503, self.counterValue())
        self.assertEqual((0, 0, 0), (again.imported, again.numbered, again.remainingWithoutIdSeq))
        self.assertEqual([MIGRATION.ALREADY_SET, MIGRATION.ALREADY_SET, MIGRATION.NOT_FOUND],
                         [outcome.outcome for outcome in again.plan.outcomes])

    def test_imports_into_the_parent_pagopa_psp_and_numbers_the_others(self):
        self.institutions.insert_many([
            institution("psp-uo", "T5", subunitCode="UO1"),
            institution("psp-parent", "T5"),
        ])
        rows = self.rows + [row(5, "T5", 600), row(6, "T3", 700)]

        result = self.apply(rows)

        self.assertEqual([MIGRATION.NO_PAGOPA_PSP], [outcome.outcome for outcome in
                                                     result.plan.outcomes if outcome.row.line == 6])
        self.assertEqual({"psp-1": "382", "psp-2": "163", "psp-parent": "600", "pa-1": "701",
                          "pa-2": "702", "pa-3": "703", "psp-uo": "704", "pnpg-1": None},
                         self.idSeqs())
        self.assertEqual([], self.verify(rows))

    def test_reports_the_tax_codes_stored_with_another_case_or_spaces(self):
        self.institutions.insert_many([institution("psp-lower", "t5 "),
                                       institution("pnpg-lower", "t5", tenantId="PNPG")])

        result = MIGRATION.run(self.institutions, self.counters, "AR",
                               self.rows + [row(5, "T5", 600)], apply=False, batchSize=2)

        self.assertEqual([(2, MIGRATION.IMPORT, ["psp-1"]), (3, MIGRATION.IMPORT, ["psp-2"]),
                          (4, MIGRATION.NOT_FOUND, []), (5, MIGRATION.TAX_CODE_MISMATCH, ["psp-lower"])],
                         outcomesOf(result.plan))

    def test_resumes_after_an_interruption(self):
        # State left by a run interrupted while numbering: two numbers reserved, one written.
        self.institutions.update_one({"_id": "psp-1"}, {"$set": {"idSeq": "382"}})
        self.institutions.update_one({"_id": "pa-1"}, {"$set": {"idSeq": "501"}})
        self.counters.insert_one({"_id": "idSeq", "tenantId": "AR", "value": 502})

        self.apply()

        self.assertEqual({"psp-1": "382", "psp-2": "163", "pa-1": "501", "pa-2": "503",
                          "pa-3": "504", "pnpg-1": None}, self.idSeqs())
        self.assertEqual(504, self.counterValue())
        self.assertEqual([], self.verify())

    def test_imports_the_codes_as_written_and_numbers_with_two_digits(self):
        rows = [row(2, "T1", 1), row(3, "T2", 7)]

        self.apply(rows)

        self.assertEqual({"psp-1": "01", "psp-2": "07", "pa-1": "08", "pa-2": "09", "pa-3": "10",
                          "pnpg-1": None}, self.idSeqs())
        self.assertEqual(10, self.counterValue())
        self.assertEqual([], self.verify(rows))

    def test_conflicts_are_neither_written_nor_numbered(self):
        self.institutions.insert_many([institution("psp-3", "T5"), institution("psp-4", "T6")])
        rows = self.rows + [row(5, "T5", 10), row(6, "T6", 10)]
        result = self.apply(rows)

        self.assertEqual({"psp-3", "psp-4"}, result.plan.excluded)
        idSeqs = self.idSeqs()
        self.assertEqual((None, None), (idSeqs["psp-3"], idSeqs["psp-4"]))
        self.assertEqual("501", idSeqs["pa-1"])
        self.assertEqual(2, result.remainingWithoutIdSeq)
        problems = self.verify(rows)
        self.assertIn("2 institution(s) have no idSeq", problems[0])
        self.assertIn("2 CSV row(s) in conflict", problems[1])

    def test_verify_rejects_conflicts_left_on_numbered_institutions_and_a_counter_behind_the_csv(self):
        self.institutions.update_one({"_id": "psp-1"}, {"$set": {"idSeq": "10"}})
        self.apply()

        self.assertEqual("10", self.idSeqs()["psp-1"])
        problems = self.verify()
        self.assertEqual(1, len(problems))
        self.assertIn(MIGRATION.EXISTING_DIFFERENT_ID_SEQ, problems[0])

        self.counters.update_one({"_id": "idSeq"}, {"$set": {"value": 499}})
        self.assertIn("behind the highest number in the CSV", self.verify()[-1])

    def test_verify_rejects_idseqs_that_are_not_strings_and_the_same_number_written_differently(self):
        self.apply()
        self.institutions.update_one({"_id": "pa-1"}, {"$set": {"idSeq": 501}})
        self.institutions.update_one({"_id": "pa-3"}, {"$set": {"idSeq": "0502"}})

        problems = self.verify()

        self.assertEqual(2, len(problems))
        self.assertIn("idSeq 501 is not a string of digits", problems[0])
        self.assertIn("idSeq number 502 is used by 2 institutions: pa-2 ('502'), pa-3 ('0502')",
                      problems[1])

    def test_refuses_to_number_beyond_the_counter_range(self):
        self.counters.insert_one({"_id": "idSeq", "tenantId": "AR", "value": MIGRATION.MAX_ID_SEQ - 1})

        with self.assertRaisesRegex(RuntimeError, "would exceed"):
            self.apply()

        self.assertEqual(set([None]), set(self.idSeqs().values()))
        self.assertEqual(MIGRATION.MAX_ID_SEQ - 1, self.counterValue())

    def test_refuses_a_counter_of_another_tenant_or_untagged_institutions(self):
        self.counters.insert_one({"_id": "idSeq", "tenantId": "PNPG", "value": 5})
        with self.assertRaisesRegex(RuntimeError, "belongs to tenant 'PNPG'"):
            self.apply()
        self.counters.drop()

        self.institutions.insert_one({"_id": "legacy", "taxCode": "T8"})
        with self.assertRaisesRegex(RuntimeError, "backfill_tenant_id.py"):
            self.apply()

        self.assertEqual(set([None]), set(self.idSeqs().values()))
        self.assertIsNone(self.counterValue())


if __name__ == "__main__":
    unittest.main()
