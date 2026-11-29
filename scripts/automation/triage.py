"""Read-only GitHub queue and scheduled CI checkpoint for a trusted workflow."""

import argparse
import json
import os
import re
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener


LANES = ("ready", "in-progress", "blocked", "done")
LABELS = {f"automation:{lane}": lane for lane in LANES}
LIMIT = 50
MAX_RESPONSE = 2 * 1024 * 1024
BAD_CI = {"failure", "timed_out", "startup_failure", "action_required"}
KNOWN_CI = BAD_CI | {"success"}
PRIORITY = {3: 0, 10: 1}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class GitHub:
    def __init__(self, repository, token):
        if not re.fullmatch(r"[A-Za-z0-9._-]+/[A-Za-z0-9._-]+", repository):
            raise ValueError("Invalid repository name")
        if not token:
            raise ValueError("GitHub Actions token is required")
        self.base = f"https://api.github.com/repos/{repository}"
        self.token = token
        self.opener = build_opener(NoRedirect())

    def get(self, path, **parameters):
        url = f"{self.base}/{path}?{urlencode(parameters)}"
        request = Request(
            url,
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {self.token}",
                "X-GitHub-Api-Version": "2022-11-28",
            },
        )
        for delay in (2, 4, None):
            try:
                with self.opener.open(request, timeout=12) as response:
                    content = response.read(MAX_RESPONSE + 1)
                    if len(content) > MAX_RESPONSE:
                        raise ValueError("GitHub response exceeds the configured size limit")
                    return json.loads(content)
            except HTTPError as failure:
                code = failure.code
                rate_limit = code == 429 or (
                    code == 403 and failure.headers.get("X-RateLimit-Remaining") == "0"
                )
                retry_after = failure.headers.get("Retry-After")
                failure.close()
                if delay is None or not (rate_limit or code in (500, 502, 503, 504)):
                    raise ValueError(f"GitHub API request failed with HTTP {code}") from None
                if rate_limit and retry_after is None:
                    raise ValueError("GitHub rate limit reached; retry on a later cycle") from None
                if retry_after is not None:
                    if not re.fullmatch(r"[0-9]{1,2}", retry_after) or int(retry_after) > 30:
                        raise ValueError("GitHub backoff exceeds this cycle; retry later") from None
                    delay = max(delay, int(retry_after))
            except (TimeoutError, URLError):
                if delay is None:
                    raise ValueError("GitHub API request timed out or was unreachable") from None
            time.sleep(delay)
        raise AssertionError("Retry bounds exhausted")

    def issues(self):
        issues = {}
        for label in LABELS:
            page = self.get(
                "issues", labels=label, state="all",
                per_page=LIMIT + 1, sort="created", direction="asc",
            )
            if len(page) > LIMIT:
                raise ValueError(f"Queue lane {label} contains over {LIMIT} results")
            for item in page:
                if "pull_request" not in item:
                    number = positive_int(item["number"])
                    before = issues.setdefault(number, item)
                    before_labels = {current["name"] for current in before["labels"]}
                    item_labels = {current["name"] for current in item["labels"]}
                    if before["state"] != item["state"] or before_labels != item_labels:
                        raise ValueError("Queue moved while reading; retry on a later cycle")
        return list(issues.values())

    def runs(self, filename, branch, *, event=None, status, per_page):
        parameters = {"branch": branch, "status": status, "per_page": per_page}
        if event:
            parameters["event"] = event
        return self.get(f"actions/workflows/{filename}/runs", **parameters)["workflow_runs"]


def positive_int(value):
    if type(value) is not int or value <= 0:
        raise ValueError("Invalid GitHub numeric ID")
    return value


def queue_snapshot(issues):
    queue = []
    for issue in issues:
        number = positive_int(issue["number"])
        lanes = {LABELS[label["name"]] for label in issue["labels"] if label["name"] in LABELS}
        if not lanes:
            continue
        if issue["state"] == "closed":
            lane, reason = "done", "closed"
        elif len(lanes) != 1:
            lane, reason = "blocked", "conflicting-labels"
        elif "done" in lanes:
            lane, reason = "blocked", "open-with-done-label"
        else:
            lane, reason = lanes.pop(), "label"
        queue.append({"issue": number, "state": lane, "reason": reason})
    return sorted(queue, key=lambda item: (PRIORITY.get(item["issue"], 2), item["issue"]))


def ci_snapshot(runs):
    history = [
        {"id": positive_int(run["id"]), "conclusion": run["conclusion"]}
        for run in runs if run["conclusion"] in KNOWN_CI
    ]
    # GitHub returns newest runs first. One scheduled workflow run counts once,
    # including when GitHub re-runs the same run.
    return history[:2]


def previous_checkpoint(path, repository, branch, expected_run):
    if expected_run is None:
        return None, "first-cycle"
    try:
        if not path.is_file() or path.stat().st_size > MAX_RESPONSE:
            return None, "rebuilt-from-github"
        checkpoint = json.loads(path.read_text(encoding="utf-8"))
        if (
            not isinstance(checkpoint, dict) or checkpoint.get("schema") != 1
            or checkpoint.get("repository") != repository or checkpoint.get("branch") != branch
            or checkpoint.get("run") != expected_run
            or not isinstance(checkpoint.get("alerts"), list)
            or not all(isinstance(alert, str) for alert in checkpoint["alerts"])
        ):
            return None, "rebuilt-from-github"
    except (OSError, UnicodeError, ValueError):
        return None, "rebuilt-from-github"
    return checkpoint, "resumed"


def build_checkpoint(repository, branch, run, issues, ci_runs, previous, recovery):
    queue = queue_snapshot(issues)
    ci = ci_snapshot(ci_runs)
    alert_keys = {
        f"blocked:{item['issue']}:{item['reason']}"
        for item in queue if item["state"] == "blocked"
    }
    if len(ci) == 2 and all(item["conclusion"] in BAD_CI for item in ci):
        alert_keys.add("ci:persistent-failure")
    if len(ci) == 2 and ci[0]["conclusion"] == "success" and ci[1]["conclusion"] in BAD_CI:
        alert_keys.add(f"ci:recovered:{ci[0]['id']}")
    previous_alerts = set(previous["alerts"]) if previous is not None else set()
    candidate = next((item["issue"] for item in queue if item["state"] == "ready"), None)
    return {
        "schema": 1,
        "repository": repository,
        "branch": branch,
        "run": positive_int(run),
        "previousRun": previous["run"] if previous is not None else None,
        "recovery": recovery,
        "queue": queue,
        "readyCandidate": candidate,
        "ci": ci,
        "alerts": sorted(alert_keys),
        "newAlerts": sorted(alert_keys - previous_alerts),
        "agentsStarted": 0,
    }


def summary(checkpoint):
    repository = checkpoint["repository"]
    lines = [
        "## Triage Mediapp", "",
        f"Checkpoint in modalità `{checkpoint['recovery']}`.",
        "Questa esecuzione ha avviato 0 agenti.",
        "",
        "| Stato | Issue |",
        "| --- | --- |",
    ]
    for lane in LANES:
        numbers = [
            f"[#{item['issue']}](https://github.com/{repository}/issues/{item['issue']})"
            for item in checkpoint["queue"] if item["state"] == lane
        ]
        lines.append(f"| `{lane}` | {', '.join(numbers) if numbers else '—'} |")
    candidate = checkpoint["readyCandidate"]
    if candidate:
        lines.extend(["", f"Prossima issue pronta per una nuova sessione autorizzata: #{candidate}."])
    if checkpoint["ci"]:
        lines.extend(["", "Ultimi esiti utili della CI pianificata:"])
        for run in checkpoint["ci"]:
            lines.append(
                f"- [Run {run['id']}](https://github.com/{repository}/actions/runs/{run['id']})"
                f" · `{run['conclusion']}`"
            )
    if checkpoint["newAlerts"]:
        lines.extend(["", "### Blocco o milestone rilevata", ""])
        for alert in checkpoint["newAlerts"]:
            if alert == "ci:persistent-failure":
                lines.append("- Due esecuzioni pianificate consecutive della CI sono fallite.")
            elif alert.startswith("ci:recovered:"):
                lines.append("- La CI pianificata è passata dopo un'esecuzione fallita.")
            else:
                _, issue, reason = alert.split(":")
                lines.append(f"- L'issue #{issue} richiede attenzione (`{reason}`).")
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("previous", "checkpoint"))
    parser.add_argument("--prior-run", type=int)
    parser.add_argument("--previous", type=Path)
    parser.add_argument("--checkpoint", type=Path)
    arguments = parser.parse_args()
    try:
        repository = os.environ["GITHUB_REPOSITORY"]
        branch = os.environ["GITHUB_REF_NAME"]
        run = positive_int(int(os.environ["GITHUB_RUN_ID"]))
        api = GitHub(repository, os.environ["GH_TOKEN"])
        if arguments.command == "previous":
            successful = api.runs(
                "mediapp-triage.yml", branch, status="success", per_page=10,
            )
            prior = next((
                positive_int(item["id"])
                for item in successful
                if item["id"] != run and item["event"] in ("schedule", "workflow_dispatch")
                and (item.get("head_repository") or {}).get("full_name") == repository
            ), "")
            with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
                output.write(f"run_id={prior}\n")
            return 0

        previous, recovery = previous_checkpoint(arguments.previous, repository, branch, arguments.prior_run)
        checkpoint = build_checkpoint(
            repository, branch, run, api.issues(),
            api.runs("android.yml", branch, event="schedule", status="completed", per_page=12),
            previous, recovery,
        )
        arguments.checkpoint.parent.mkdir(parents=True, exist_ok=True)
        temporary = arguments.checkpoint.with_suffix(".tmp")
        temporary.write_text(json.dumps(checkpoint, indent=2) + "\n", encoding="utf-8")
        temporary.replace(arguments.checkpoint)
        with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as output:
            output.write(summary(checkpoint))
        return 0
    except (KeyError, OSError, TypeError, ValueError) as failure:
        print(f"Triage checkpoint could not be created: {failure}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
