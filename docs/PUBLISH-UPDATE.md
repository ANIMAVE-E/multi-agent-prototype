# Multi Agent Android — publish an OTA update

App: `in.neotech.multiagent`, React + Capacitor (exact website UI bundled in the app,
native Android voice + update plugins). Website stays the source of the UI:
`index.html` in repo `ANIMAVE-E/multi-agent-prototype`.

## How OTA works
- On launch the app fetches
  `https://multi-agent-prototype.vercel.app/app-update/version.json`
  and compares `versionCode` with its own.
- If newer, it shows an in-app "Update available" card. **Update now** downloads
  `apkUrl`, then opens the Android installer. First time, Android asks to allow
  installing apps from Multi Agent — allow it, tap Update again.
- Manual check: drawer → **Check for updates** (shows current version).
- Every update MUST be signed with the same keystore:
  `~/workspace/multi-agent-android/keystore/multi-agent.keystore`
  (alias `multi-agent`). Never commit the keystore or its password to the repo.

## Publish a new version
1. Make + push the website change first; verify Vercel byte-identical.
2. Bump `app-version.json` (`versionCode` +1, `versionName`) and
   `android/app/build.gradle` (`versionCode`/`versionName`) to match.
3. Build: `cd ~/workspace/multi-agent-android && npm run build && npx cap sync android && ./build-apk.sh`
   APK: `android/app/build/outputs/apk/release/app-release.apk`
4. Base64-encode APK to repo `app-update/multi-agent.apk.b64` (`base64 -w0 app-release.apk > app-update/multi-agent.apk.b64`); app decodes it natively and update
   `app-update/version.json`:
   `{"versionCode":N,"versionName":"x.y.z","apkUrl":"https://multi-agent-prototype.vercel.app/app-update/multi-agent.apk.b64","notes":"what changed"}`
5. Push repo (approval card). Vercel serves both files.
6. Installed apps see the update on next launch (or drawer → Check for updates).

## Notes
- Keys/chats/settings live only on the phone (WebView localStorage in app data).
- Voice uses Android SpeechRecognizer + TextToSpeech (mic permission on first call).
- Uninstalling deletes app data; updating keeps it.
