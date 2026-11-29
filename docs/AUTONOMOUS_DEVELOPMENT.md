# Mediapp automation using existing ChatGPT Codex login (experimental)

**Status: proposed only; OFF by default; not tested or authenticated.** No paid OpenAI API is used by this workflow. It attempts to use the existing Codex CLI ChatGPT sign-in, subject to the user's plan limits, authentication policy and session validity. GitHub Actions quotas may also apply.

## Requirements before activation
1. Security-review and merge the workflow PR.
2. Confirm that the current Codex CLI supports the user's ChatGPT authentication on an ephemeral hosted runner. Authentication export/reuse may be unsupported or unsafe; **never paste a password, browser cookie, session token or login file into this chat or a GitHub issue**.
3. If an approved secure mechanism exists, configure the repository secret `CODEX_AUTH_JSON_B64` with the Codex CLI's officially supported auth file, base64 encoded. This secret grants account access to the runner: only proceed after understanding and accepting this risk. Avoid long-lived shared credentials; rotate/revoke if exposed. An alternative is a trusted self-hosted runner already signed into Codex.
4. Set repository variable `MEDIAPP_AUTONOMOUS_ENABLED=true` only after successful review and authentication test. It remains false/absent otherwise.
5. GitHub Actions workflow permissions must allow creating draft PRs. If not, it will fail.

## Operation and limits
- One job is attempted every 30 minutes, subject to scheduling and quotas. A job runs a bounded CLI coding task and proposes a draft PR. It does not merge, release, or publish anything.
- Subsequent cycles start from main and do **not** automatically integrate earlier draft PRs; this is not a complete autonomous software house.
- The ChatGPT subscription is not an unlimited API service. Limits, login expiry, runner restrictions, GitHub Actions quotas, and security policies may prevent unattended use.
- Codex can read files accessible to its runner, including its auth file; the environment must be treated as sensitive. No user credentials should be copied to logs or PRs.
- No additional paid API or purchase is authorized.

## Proof required
Verify an actual CLI login, one coding run, one draft PR and CI, then a second scheduled run without manual intervention. Until then do not claim the agents are autonomous or that HTTP 401 has been fixed.

## Known separate errors
- The earlier Codex Cloud HTTP 401 indicates an unauthorized request to that endpoint. This workflow does not fix Codex Cloud.
- A prior CLI attempt ran in a read-only environment. GitHub runners normally have writable workspaces, but this must be confirmed by execution.
