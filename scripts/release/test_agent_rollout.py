import unittest

from agent_rollout import p95, readonly_issues, summarize


class RolloutTest(unittest.TestCase):
    def test_standalone_is_distinct_from_worker_and_historical_java(self):
        report = summarize(["agent.route request=abcdefgh mode=standard engine=python_local reason=disabled org=1"])
        self.assertEqual(report["groups"][0]["engine"], "python_local")

    def test_readonly_smoke(self):
        logs = [
            "agent.route request=abcdefgh mode=readonly engine=python reason=readonly_model org=1",
            "agent.dispatch request=abcdefgh mode=readonly engine=python_model continuation=false org=1",
            "agent.finish request=abcdefgh firstTextMs=20 elapsedMs=40 state=SUCCESS org=1 event=MESSAGE_DONE",
        ]
        snapshot = {"snapshot": "2026-12-26", "inventory": []}
        report = summarize(logs)
        self.assertEqual(readonly_issues(report, snapshot, 1), [])
        self.assertIn("invalidInventory", readonly_issues(report, {}, 1))
        self.assertIn("missingReadonly", readonly_issues(report, snapshot, 2))
        self.assertIn("unexpectedRoute", readonly_issues(summarize(logs[::2]), snapshot, 1))
        self.assertIn("incompleteOrFailed", readonly_issues(summarize(logs[:2]), snapshot, 1))
        continuation = [logs[1].replace("false", "true"), logs[2]]
        self.assertIn("missingReadonly", readonly_issues(summarize(continuation), snapshot, 1))
        snapshot["inventory"].append({"org": 1, "category": "receipt_mismatch"})
        self.assertEqual(readonly_issues(report, snapshot, 1), ["receiptMismatch"])

    def test_scheduler_overrides_entry_and_repeated_logs_are_deduplicated(self):
        logs = [
            "INFO agent.route request=abcdefgh mode=standard background=true engine=java reason=write_scope org=1",
            "agent.scheduler request=abcdefgh org=1 engine=python_collab",
            "agent.finish request=abcdefgh firstTextMs=20 elapsedMs=40 state=PARTIAL org=1 event=MESSAGE_DONE",
            "agent.route request=abcdefgh mode=standard engine=java reason=disabled org=2",
        ]
        report = summarize(logs + logs[::-1])
        first, second = report["groups"]
        self.assertEqual((first["engine"], first["requests"], first["failureRate"]), ("python_collab", 1, 1))
        self.assertEqual((second["engine"], second["unfinished"], second["failureRate"]), ("java", 1, None))
        self.assertNotIn("abcdefgh", str(report))

    def test_continuation_and_missing_dispatch(self):
        report = summarize(
            [
                "agent.dispatch request=abcdefgh mode=readonly engine=python_model org=1 continuation=true",
                "agent.finish request=abcdefgh firstTextMs=null elapsedMs=12 state=ABORTED org=1 event=ABORTED",
                "agent.route request=abcdefgh2 mode=standard engine=python reason=standard org=1",
            ]
        )
        follow_up, original = report["groups"]
        self.assertEqual(follow_up["reason"], "continuation")
        self.assertEqual(follow_up["failureRate"], 0)
        self.assertIsNone(follow_up["firstTextP95Ms"])
        self.assertEqual(original["engine"], "unconfirmed")
        self.assertEqual(p95(range(20, 0, -1)), 19)

    def test_incomplete_or_conflicting_evidence_is_visible(self):
        report = summarize(
            [
                "agent.route request=abcdefgh mode=readonly engine=java reason=disabled org=1",
                "agent.route request=abcdefgh mode=readonly engine=python reason=readonly_rule org=1",
                "agent.finish request=abcdefgh2 firstTextMs=null elapsedMs=5 state=ERROR org=1 event=ERROR",
                "agent.finish request=abcdefgh3 org=1",
            ]
        )
        self.assertEqual(
            report, {"groups": [], "conflictingRequests": 1, "orphanRequests": 1, "invalidLines": 1}
        )
