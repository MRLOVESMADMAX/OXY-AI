# OXY 4.1 — Open-Source Autonomous AI Agent (Android)

Created by **MR_GAMING1141** • **Zero API Keys** • **16K Editable Context** • **100% Offline & Cloud Failover**

OXY 4.1 is a native Kotlin + Jetpack Compose AI assistant built to rival flagship chat apps with full local open-source model support, live tool execution, and zero mandatory API keys.

---

## Key Capabilities

- **On-Device Offline AI (`.task`)**: Download open-source **OXY 4.1 Local / Feather / Nano / R1** models directly inside the app and run 100% offline via MediaPipe Tasks GenAI (LiteRT) — no internet, no Termux, and no cloud required.
- **Local Server & 16K Editable Context (`.gguf` / Ollama)**: Auto-scan localhost & Wi-Fi LAN for **Ollama**, **Termux `llama-server`**, **LM Studio**, or custom Python servers with editable `2K–32K` context (`16,384` tokens default), temperature, and max output tuning.
- **Frontier Agent Tools (`SKILL.md` Powered)**:
  - **Deep Research**: Searches the live web and reads top pages in parallel with cited sources.
  - **GitHub Repo Explorer**: Inspects repository metadata, file trees, manifests, and READMEs.
  - **Web Link Reader & Vision**: Extracts readable webpage text and analyzes attached images/documents inline.
- **ChatGPT-Grade UX**:
  - Rich Markdown, syntax-highlighted code blocks, tables, and sandboxed **Live HTML Preview**.
  - Edit & resend any turn, regenerate responses, auto-continue long replies without cutting off mid-sentence, smart follow-up chips, and hands-free voice chat with auto read-aloud.
  - Charcoal Dark, OLED Pitch-Black, and Crisp Light themes + full JSON workspace backup/restore.

---

## Download APK (GitHub Releases)

1. Open the **Releases** tab of this GitHub repository (or **Actions -> Android CI & Release APK**).
2. Download `OXY-4.1-debug.apk` (or signed `OXY-4.1-release.apk` when signing secrets are configured).
3. Install on Android 7.0+ (`minSdk 24`).

### Automated GitHub Actions APK Builds

Every push to `main` / `master` or version tag (`v*`) triggers `.github/workflows/android-release.yml` to:
- Run the full unit & Robolectric test suite (`./gradlew testDebugUnitTest`).
- Build the downloadable APK artifact (`OXY-4.1-debug.apk`).
- Automatically publish a GitHub Release with the APK attached when pushing a tag like `git tag v4.1.0 && git push origin v4.1.0` (or manually via **Run workflow**).

*(Optional Release Signing: add `KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` in GitHub Repository Secrets to also attach a release-signed APK.)*

---

## Run Locally on Your Phone (No Cloud Needed)

1. Open **Models & Settings** (or tap **OXY 4.1** in the top bar).
2. Under **On-Device Offline Models**, tap **Download** on **OXY 4.1 Local (1.5B Int8)** or **OXY 4.1 Feather (135M)** — it downloads and activates automatically.
3. Or download a **16K `.gguf`** model and export the 1-tap `Modelfile`, `launch_oxy_termux.sh`, and `SKILL.md` from **OXY 4.1 Model Hub**.

---

## Tech Stack

- **UI**: Kotlin, Jetpack Compose, Material Design 3 (Adaptive + Edge-to-Edge)
- **Offline Inference**: MediaPipe Tasks GenAI (`.task` / LiteRT), OkHttp SSE/NDJSON (Ollama / `llama.cpp`)
- **Cloud Backup & Sync**: Firebase AI Logic (zero-key App Check), Firebase Auth (Google Sign-In + Local Guest Mode), Cloud Firestore
- **Testing**: JUnit 4, Robolectric, Compose UI Test
