import io
import json
import tempfile
import unittest
from pathlib import Path
from urllib.error import HTTPError
from unittest.mock import patch

from triage import (
    GitHub,
    build_checkpoint,
    previous_checkpoint,
    queue_snapshot,
    summary,
)


REPO = "example/Mediapp"
BRANCH = "main"


def issue(number, *states, status="open"):
    return {
        "number": number,
        "state": status,
        "labels": [{"name": f"automation:{state}"} for state in states],
        "title": "untrusted title",
        "body": "untrusted body",
    }


class TriageTest(unittest.TestCase):
    def test_priority_and_conflicting_states(self):
        queue = queue_snapshot([
            issue(1, "ready"),
            issue(2, "ready", "in-progress"),
            issue(3, "ready"),
            issue(4, "ready", status="closed"),
            issue(5, "done"),
            issue(6, "in-progress"),
            issue(7, "ignored"),
        ])
        self.assertEqual(
            [(item["issue"], item["state"]) for item in queue],
            [(3, "ready"), (1, "ready"), (2, "blocked"), (4, "done"),
             (5, "blocked"), (6, "in-progress")],
        )
        self.assertEqual(queue[2]["reason"], "conflicting-labels")
        self.assertEqual(queue[4]["reason"], "open-with-done-label")

    def test_two_cycles_resume_without_repeating_the_same_alert(self):
        first = build_checkpoint(
            REPO, BRANCH, 100, [issue(3, "ready"), issue(9, "blocked")],
            [{"id": 40, "conclusion": "failure"}, {"id": 39, "conclusion": "failure"}],
            None, "first-cycle",
        )
        self.assertEqual(first["readyCandidate"], 3)
        self.assertEqual(first["newAlerts"], ["blocked:9:label", "ci:persistent-failure"])

        with tempfile.TemporaryDirectory() as directory:
            artifact = Path(directory, "checkpoint.json")
            artifact.write_text(json.dumps(first), encoding="utf-8")
            previous, recovery = previous_checkpoint(artifact, REPO, BRANCH, 100)
            second = build_checkpoint(
                REPO, BRANCH, 101, [issue(3, "in-progress"), issue(9, "blocked")],
                [{"id": 41, "conclusion": "failure"}, {"id": 40, "conclusion": "failure"}],
                previous, recovery,
            )
            self.assertEqual(second["recovery"], "resumed")
            self.assertEqual(second["previousRun"], 100)
            self.assertIsNone(second["readyCandidate"])
            self.assertEqual(second["newAlerts"], [])
            self.assertEqual(second["agentsStarted"], 0)
            self.assertNotIn("untrusted", summary(second))
            self.assertNotIn("untrusted", json.dumps(second))

    def test_rebuild_after_missing_or_wrong_checkpoint(self):
        with tempfile.TemporaryDirectory() as directory:
            artifact = Path(directory, "checkpoint.json")
            self.assertEqual(
                previous_checkpoint(artifact, REPO, BRANCH, 100),
                (None, "rebuilt-from-github"),
            )
            artifact.write_text('{"schema":1,"repository":"wrong/repo","run":100}', encoding="utf-8")
            previous, recovery = previous_checkpoint(artifact, REPO, BRANCH, 100)
            checkpoint = build_checkpoint(
                REPO, BRANCH, 101, [issue(3, "ready", status="closed")],
                [{"id": 41, "conclusion": "success"}, {"id": 40, "conclusion": "timed_out"}],
                previous, recovery,
            )
            self.assertEqual(checkpoint["recovery"], "rebuilt-from-github")
            self.assertEqual(checkpoint["queue"][0]["state"], "done")
            self.assertEqual(checkpoint["newAlerts"], ["ci:recovered:41"])

    def test_cancelled_run_does_not_count_as_failed(self):
        checkpoint = build_checkpoint(
            REPO, BRANCH, 100, [],
            [{"id": 41, "conclusion": "cancelled"}, {"id": 40, "conclusion": "failure"}],
            None, "first-cycle",
        )
        self.assertEqual(checkpoint["newAlerts"], [])


class GitHubTest(unittest.TestCase):
    @patch("triage.time.sleep")
    def test_transient_failure_retries_at_most_three_times(self, pause):
        api = GitHub(REPO, "test-token")
        with patch.object(api.opener, "open", side_effect=TimeoutError()) as request:
            with self.assertRaisesRegex(ValueError, "timed out"):
                api.get("issues")
        self.assertEqual(request.call_count, 3)
        self.assertEqual([call.args[0] for call in pause.call_args_list], [2, 4])

    @patch("triage.time.sleep")
    def test_long_rate_limit_wait_defers_to_later_cycle(self, pause):
        api = GitHub(REPO, "test-token")
        response = HTTPError(
            "https://api.github.com", 429, "", {"Retry-After": "100"}, io.BytesIO(),
        )
        with patch.object(api.opener, "open", side_effect=response) as request:
            with self.assertRaisesRegex(ValueError, "retry later"):
                api.get("issues")
        self.assertEqual(request.call_count, 1)
        pause.assert_not_called()

    def test_busy_queue_fails_closed_instead_of_truncating(self):
        api = GitHub(REPO, "test-token")
        with patch.object(api, "get", return_value=[issue(i, "ready") for i in range(1, 52)]):
            with self.assertRaisesRegex(ValueError, "over 50"):
                api.issues()

    def test_same_issue_with_changed_label_is_not_checkpointed(self):
        api = GitHub(REPO, "test-token")
        with patch.object(
            api, "get", side_effect=[[issue(3, "ready")], [issue(3, "in-progress")]],
        ):
            with self.assertRaisesRegex(ValueError, "Queue moved"):
                api.issues()


if __name__ == "__main__":
    unittest.main()
