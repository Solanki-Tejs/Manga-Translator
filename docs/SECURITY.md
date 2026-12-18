# Security & Privacy Architecture (MangaTranslator)

## Gemini API Key Storage & Handling
- **No hardcoded keys:** No Gemini API keys are stored in source control, Gradle files, or assets.
- **Encrypted local persistence:** User-supplied keys are encrypted using `AndroidKeystoreCipher` (AES/GCM/NoPadding backed by the Android Keystore) and written to app-private `noBackupFilesDir/secure/gemini_api_key.enc` with owner-only file permissions.
- **Header authentication:** Requests to the Gemini Developer API send the key solely in the `x-goog-api-key` HTTP header over HTTPS (`generativelanguage.googleapis.com`), never in query URLs or logs.
- **Non-logging policy:** Neither API keys, authentication headers, nor raw manga dialogue are written to Android logs.
- **Corrupted/invalidated key recovery:** If Keystore material is invalidated or encrypted data fails integrity verification, the stored file is deleted and the user is prompted to re-enter a key.

### Client-Side API Key Security Limitation
Any API key stored inside a client-side Android application cannot be guaranteed secret against a sufficiently determined attacker with root/physical control or instrumentation access to the device/app. For personal use, user-supplied keys encrypted with Android Keystore provide appropriate local protection; production multi-user distribution would require a backend proxy so credentials never reside on client devices.

## Translation Privacy Boundaries
- **Online AI (Gemini):** Transmits recognized OCR dialogue text (plus user-configured previous dialogue/glossary preferences when enabled) to Google's Gemini API over HTTPS using the user's configured key. Original manga screenshots are never uploaded.
- **Offline Translation (Google ML Kit):** Performs Japanese-to-English inference entirely on-device after the Japanese language pack is explicitly downloaded. No OCR dialogue is sent to Gemini or any cloud translation service when offline ML Kit is selected, and there is no automatic fallback from offline ML Kit to online Gemini (or vice versa).
