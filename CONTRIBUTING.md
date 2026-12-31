# Contributing

Thanks for helping build Multi Agent Web.

## Ground rules

- **Never commit secrets.** API keys, tokens, keystores and personal URLs
  stay out of the repo. Keys belong in the app/browser on the user's device.
- **Regression first (Rule No. 1):** a fix must not break anything that
  already worked. Run every suite before and after your change:
  `for t in tests/*.test.mjs; do node "$t"; done`
  All suites must pass; note any pre-existing failure in your PR.
- **Design is locked.** The UI (including the composer card) changes only
  when the owner asks. Bug fixes and behaviour work are welcome; redesigns
  need an issue first.
- **Agents stay free.** No rule/guardrail layers on the Main Agent or
  Employees — give them access information and tools, let them decide.
- **No silent fallbacks.** Surface clear errors instead of hiding retries.

## Workflow

1. Fork, branch from `main`, make a focused change.
2. Run the full test loop above; add a test for new behaviour.
3. Open a PR describing what changed, why, and the test results.
   Screenshots help for anything visual (phone width ~412px and desktop).

## Areas that need help

- Provider compatibility (payload quirks, effort parameters, model lists)
- Monitor / VM section polish and analytics
- Web parity with the Android app (separate repo: ANIMAVE-E/multi-agent)
- Workspace-server hardening and docs
- Tests, especially mocked provider flows
