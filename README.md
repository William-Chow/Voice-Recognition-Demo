# Tutur: Speech to Text Notes

Non-stop dictation into notes: speak, pause, carry on, and the words land at the cursor. Notes are
saved on the phone, searchable, and can be copied, shared, exported as .txt or searched on the web.
Jetpack Compose + Material 3, single Activity, no backend of its own. Package `com.kotlin.voice`
(on Play since 2023 as "Voice Recognition Demo", then a voice-search app; renamed in 7.0).

## What it does

- Dictation keeps going across pauses: the device `SpeechRecognizer` ends a session at the first
  silence, so the app starts the next one by itself until you tap stop or stay quiet ~1 minute
- Words heard but not yet final are never dropped (committed on stop, on a pause, on leaving)
- Inserts at the cursor or replaces a selection, with typist spacing and sentence capitals
- Spoken punctuation ("comma", "titik", "逗号"…) in en, ms, id, zh, es, pt; engine formatting on 13+
- One-tap switching between recently used speech languages; falls back to on-device recognition
  when the network is unreachable
- Notes stored as JSON in private storage (atomic writes; a damaged file is set aside, never
  overwritten), included in Android backup; export all as one .txt through the share sheet
- Launcher shortcut "New voice note"; keeps the screen on while dictating (setting)
- UI in English, Malay, Indonesian, Simplified and Traditional Chinese, Spanish, Brazilian Portuguese
- One banner ad, on the note list only (never on the dictation screen), behind UMP consent

## Building

Two files are required but **not** in the repository:

| File | Needed for | Without it |
|---|---|---|
| `key.properties` (repo root) | release signing | release builds are unsigned |
| `app/google-services.json` | Crashlytics | builds fine, no crash reporting |

`key.properties` format:

```properties
storeFile=app/keystore/your-keystore.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Both are git-ignored, and `app/build.gradle` applies the Firebase plugins only when
`google-services.json` is present, so a fresh clone builds without either.

```bash
./gradlew :app:assembleDebug
```

Debug builds use Google's AdMob **test** ad IDs (`app/src/debug/res/values/strings.xml`) and keep
Crashlytics collection off, so development never touches live ads or the crash dashboard.

## Testing

```bash
./gradlew :app:testDebugUnitTest
```

91 unit tests: text assembly (spoken punctuation, spacing, capitals, cursor insertion), the notes
store (restart, damaged file), settings, URL building, the in-app update policy, and the ViewModel
driven through a fake `SpeechEngine` (restart across pauses, partial words kept, silence timeout,
offline/busy/language fallbacks, autosave, delete + undo). Robolectric is used where an Android API
is unavoidable; storage tests run against throwaway files.

## Architecture

```
MainActivity            splash, dynamic colour, Crashlytics gate, in-app update host, shortcut intent
ui/VoiceApp             note list or editor, mic permission flow, effects, settings sheet
ui/NotesListScreen      dictate button, search, notes; the only banner ad lives here
ui/EditorScreen         text field, live partial text, language chips, mic button
DictationViewModel      RecognitionListener, restart loop, autosave, UI state + effects
dictation/SpeechEngine  thin wrapper over SpeechRecognizer (faked in tests)
dictation/TextAssembly  spoken punctuation, spacing/capitals, insertion at the cursor
notes/NotesRepository   notes.json in filesDir via AtomicFile
SettingsRepository      DataStore: engine, speech language + recents, theme, dictation toggles
SpeechLanguages         asks the recognition service what it supports
AdsConsent              UMP consent gate; ads SDK starts only once consent allows
SearchEngine            enum of search targets, URL-encodes the query
InAppUpdate             Play in-app updates, priority-driven
```

## Privacy

Audio goes to the device's speech recognition service and is never stored or uploaded by this
app. Notes stay on the device and go only into the user's own Android backup (see
`app/src/main/res/xml/data_extraction_rules.xml`); the settings file is kept out of cloud backup.
See [PRIVACY.md](PRIVACY.md).

## Before a release

Done once, and still in place (checked 2026-11-28; 6.2 is live on Google Play):

- [x] A GDPR message is published in the AdMob console (Privacy & messaging). Without one,
      `canRequestAds()` stays false in the EEA and no banner is shown there.
- [x] PRIVACY.md is linked from the Play listing.
- [x] Play Data safety declares crash logs, diagnostics, device or other IDs, app interactions
      and approximate location; the microphone audio is not stored, so it is not declared.

Every release:

- [ ] Bump `versionCode` / `versionName` in `app/build.gradle`.
- [ ] Confirm `uploadCrashlyticsMappingFileRelease` ran, or release stack traces stay obfuscated.
