"""Run two fixture cycles in separate PR jobs to verify checkpoint transfer."""

import argparse
import json
from pathlib import Path

from triage import build_checkpoint, previous_checkpoint


REPOSITORY = "fixture/Mediapp"
BRANCH = "main"
FIRST_RUN = 101


def cycle_issue(state):
    return {"number": 3, "state": "open", "labels": [{"name": f"automation:{state}"}]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cycle", choices=("first", "resume"))
    parser.add_argument("checkpoint", type=Path)
    arguments = parser.parse_args()

    failed_ci = [{"id": 42, "conclusion": "failure"}, {"id": 41, "conclusion": "failure"}]
    if arguments.cycle == "first":
        checkpoint = build_checkpoint(
            REPOSITORY, BRANCH, FIRST_RUN, [cycle_issue("ready")],
            failed_ci, None, "first-cycle",
        )
        if checkpoint["readyCandidate"] != 3 or checkpoint["newAlerts"] != ["ci:persistent-failure"]:
            raise SystemExit("Fixture did not produce an eligible issue and CI alert")
        arguments.checkpoint.write_text(json.dumps(checkpoint) + "\n", encoding="utf-8")
        print("Fixture cycle 1 saved its checkpoint with one ready issue and one CI alert.")
        return

    previous, recovery = previous_checkpoint(arguments.checkpoint, REPOSITORY, BRANCH, FIRST_RUN)
    checkpoint = build_checkpoint(
        REPOSITORY, BRANCH, FIRST_RUN + 1, [cycle_issue("in-progress")],
        failed_ci, previous, recovery,
    )
    if (
        checkpoint["previousRun"] != FIRST_RUN or checkpoint["recovery"] != "resumed"
        or checkpoint["newAlerts"] or checkpoint["readyCandidate"] is not None
        or checkpoint["agentsStarted"] != 0
    ):
        raise SystemExit("Fixture checkpoint did not resume or re-emitted a known alert")
    print("Fixture cycle 2 restored the checkpoint and did not repeat the CI alert.")


if __name__ == "__main__":
    main()
