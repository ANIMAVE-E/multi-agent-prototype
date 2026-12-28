# Multi Agent Prototype

Main Agent (Leader) + Employees. Each Employee has its own API key, model,
role/persona and separate chatbot link. Live: https://multi-agent-prototype.vercel.app/

## Map
- `index.html` — the whole website (Chat, Employees, Monitor, Guide, Settings).
  Vercel serves this file at `/`. Locked Design 1; composer card untouched.
- `UI.env` — design/harness lock rules. Read before changing UI.
- `tests/ui-lock.test.mjs` — regression lock test. Run before every push:
  `node tests/ui-lock.test.mjs`
- `app/` — Android app source (React + Capacitor). Exact website UI bundled
  in the app; native voice (Android speech/TTS) + OTA update plugins in
  `app/android-native/`. Build steps: `docs/PUBLISH-UPDATE.md`.
- `app-update/` — OTA channel served by Vercel: `version.json` +
  `multi-agent.apk.b64` (base64 APK, decoded by the app).
- `docs/ARCHITECTURE.md` — how it is built and how the harness works.
- `docs/PUBLISH-UPDATE.md` — publish a new Android version / OTA update.

## Rules that must not break
- Design locked (Stitch Final Design 1). Change only when the owner says.
- Composer card design exact, static, blended. Never touch it.
- Main Agent: no rules/guardrails/pinpoint instructions — only full access
  information about the website; it decides itself vs Employees, can create
  Employees with role/persona/context and best model per task.
- Employees: no rules; try ~90% through their own chatbot, decide retries,
  then fix the result themselves for Main.
- No Planner/Splitter until the owner says. No fallback/retry hiding errors.
- API keys stay in the browser/app on the user's device, masked, never logged.
- Rule No.1: fix bugs only with full regression — nothing previously
  working may break.
