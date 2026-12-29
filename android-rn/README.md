# Multi Agent Prototype — React Native Android app

Native React Native app (no WebView/Capacitor), v1.4.9 / versionCode 32.

- `App.js` — full app UI + logic (real production components)
- `android/` — Android native project (signing passwords/keystore excluded; set `MULTI_AGENT_KEYSTORE` + `MULTI_AGENT_KEYSTORE_PASSWORD` env to build release)
- Render harness: `render.html` + `render-entry.js` + `shoot.js` (UI-only render, fixed demo states, phone width)
- Launcher icon PNGs and gradle-wrapper.jar excluded from this upload (binary); regenerate via React Native template / `gradle wrapper`.
