# Mediapp autonomous development — setup and boundaries

This proposal is **not active by default**. It cannot launch ChatGPT Codex Cloud sessions using the user's ChatGPT subscription. It uses the official Codex CLI with an OpenAI API key, which may incur separate API charges. Do not enable without explicit approval and a spending cap.

## Prerequisites
1. Review and merge the proposed workflow after security review.
2. Obtain explicit approval for API billing and set an account/project budget limit.
3. Configure repository secret `OPENAI_API_KEY` with a scoped, authorized API credential. Never put a ChatGPT browser session token in GitHub.
4. Configure repository variable `MEDIAPP_AUTONOMOUS_ENABLED=true` only after the preceding steps.
5. Ensure repository Actions permissions permit pull request creation; otherwise the job will fail safely.

## Behavior
- A schedule attempts one cycle every 30 minutes, subject to GitHub scheduling and quotas; runs may be delayed or skipped.
- Each run starts a fresh writable runner, runs a bounded Codex coding task, and proposes a draft pull request.
- Jobs do not merge code, release APKs, or bypass code review.
- A concurrency group prevents overlapping cycles, but cycles do not automatically consume or merge previous draft PRs. Human or separately approved review/integration is still required.
- GitHub-hosted runners have per-job time limits; this is **periodic unattended execution**, not uninterrupted H24.
- CI on draft PRs should compile and test. Actual Samsung testing and source compatibility remain separate.

## Verification before claiming success
- Verify an authenticated CLI run starts and exits successfully.
- Verify a real code change, draft PR, and CI.
- Verify a second scheduled cycle starts without human input.
- Measure API usage and cost. Disable variable immediately if costs exceed the approved cap.

## Current blockers
- Previous HTTP 401 was for Codex Cloud authentication, not GitHub Actions.
- Previous read-only filesystem was a separate environment limitation; GitHub-hosted runners normally provide writable workspaces, but that must be confirmed in an actual run.
- No credential has been configured by this PR. No spending has been authorized.
