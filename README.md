# DeceptiGuard AI: Intelligent Detection of Digital Scams and Social Engineering

**B.Tech Computer Science and Engineering — Capstone Project (CSE439)**  
**School of Computer Science and Engineering, Lovely Professional University**

---

## 1. Objectives
- Detect social engineering, smishing, phishing links, fraudulent UPI/QR requests, scam images/receipts, and vishing cues across mobile communication channels.
- Protect user privacy by sanitizing sensitive personal data locally on the device before external threat scoring.
- Maintain continuous protection even when the backend server is unreachable by providing a synchronized on-device heuristic fallback.
- Reduce alert fatigue through SHA-256 deduplication, independent SMS/WhatsApp controls, and user-driven false-positive whitelisting.

## 2. Problem Statement
Attackers increasingly combine urgent emotional pressure, authority impersonation, deceptive short or lookalike URLs, fraudulent QR/UPI payment prompts, and forged screenshots across SMS, messaging apps, and phone calls. Single-channel tools often miss cross-vector scams, while sending raw messages containing OTPs, account numbers, or personal phone details to external services creates privacy risks.

## 3. Proposed Solution
**DeceptiGuard AI** provides a multi-modal mobile defense platform built around a **Kotlin and Jetpack Compose** Android client paired with a **Python FastAPI** threat intelligence service. Incoming payloads are sanitized on-device by `PiiSanitizer` (masking sensitive personal fields while preserving URLs for inspection), checked against SHA-256 duplicate fingerprints, scored via FastAPI (with an automatic fallback to `LocalHeuristics` on timeout or offline state), and recorded in a local Room SQLite database (`DeceptiGuardDatabase`) via `ThreatRepository`.

## 4. Technologies Used
- **Android Client:** Kotlin, Jetpack Compose (Material 3), Kotlin Coroutines & `StateFlow`, Room SQLite (`ThreatEventEntity`, `WhitelistEntryEntity`), Google ML Kit (Text Recognition & Barcode Scanning), CameraX, and `MediaProjection` / overlay services.
- **Backend & Testing:** Python with FastAPI, Uvicorn, and Pydantic (`backend-api/main.py`), plus `pytest` and FastAPI `TestClient` (`backend-api/tests/test_main.py`).
- **Build & Tooling:** Gradle (`build.gradle.kts`, `libs.versions.toml`), Android Debug Bridge (`adb`), and Git/GitHub.

## 5. System Architecture & Workflow
1. **Signal Capture:** Captures incoming SMS (`SmsReceiver`), messaging/WhatsApp/RCS notifications (`RcsNotificationListenerService`), shared/gallery/screen images (`ImageScannerEngine`, `FloatingScannerService`, `ScreenCaptureActivity`), and call-state/transcript cues (`VoiceCallGuard`).
2. **On-Device PII Redaction & Deduplication:** `PiiSanitizer` masks sensitive personal identifiers locally while keeping URLs intact, and SHA-256 hashing suppresses duplicate message processing and increments occurrence counts on repeated events.
3. **Hybrid Threat Scoring (0–100):** `ThreatAnalyzer` sends sanitized payloads to FastAPI endpoints (`/analyze/sms`, `/analyze/text`, `/analyze/link`, `/analyze/qr`) within a timeout and falls back to `LocalHeuristics` when offline or unreachable, mapping scores to `SAFE` (0–49), `LOW` (50–59), `MEDIUM` (60–79), `HIGH` (80–89), and `CRITICAL` (90–100).
4. **Persistence, UI & Alerts:** `ThreatRepository` stores events and whitelist entries in Room (`deceptiguard.db`), updates dashboard metrics, and surfaces notifications and detail views for elevated threats.

## 6. Key Features & Implementation Details
- **SMS & Chat Shield (`SmsReceiver.kt`, `RcsNotificationListenerService.kt`, `ShieldForegroundService.kt`, `BootReceiver.kt`):** Intercepts SMS broadcasts and messaging notifications with independent SMS and WhatsApp reading toggles, duplicate message checks, and persistent foreground notification support.
- **URL & UPI Inspector (`backend-api/main.py`, `LocalHeuristics.kt`, `ThreatAnalyzer.kt`):** Evaluates links and `upi://` payloads for unencrypted HTTP, IP hosts, URL shorteners, high-risk TLDs, punycode (`xn--`), brand impersonation on non-official domains, APK links, and `collect` or PIN/refund lures.
- **Image OCR & QR Scanner (`ImageScannerEngine.kt`, `FloatingScannerService.kt`, `ScreenCaptureActivity.kt`):** Extracts text via ML Kit OCR, decodes QR/barcodes, checks receipt/EXIF cues, and routes extracted text, URLs, and UPI payloads through threat analysis.
- **Voice Call Guard (`VoiceCallGuard.kt`):** Tracks call states (`RINGING`, `ACTIVE / OFFHOOK`, `IDLE`) via `TelephonyCallback` / `PhoneStateListener` and evaluates caller-ID patterns alongside vishing script cues (such as OTP/PIN requests, arrest/police/customs threats, or remote-access apps).
- **Deduplicated Audit Log & Whitelisting (`ThreatRepository.kt`, `RoomDatabase.kt`):** Deduplicates repeated items using SHA-256 content hashes, tracks occurrence counts, and allows users to mark false positives safe and whitelist trusted senders/hashes.

## 7. Expected Outcomes & Current Status
- **Implemented:** Multi-screen Jetpack Compose UI, Room persistence and migration/whitelisting support, SMS and notification interception with independent SMS/WhatsApp toggles, SHA-256 duplicate suppression, local PII sanitization, FastAPI endpoints with `pytest` coverage and `LocalHeuristics` fallback, QR/OCR image scanning, and call-state/vishing cue evaluation.
- **Ongoing / Platform Constraints:** Standard Android restrictions on raw downlink call audio limit live call-stream inspection to call-state and transcript/note cue checks, and OEM background/notification policies (such as ColorOS) may require manual permission allowance during testing.

## 8. Four-Member Team & Responsibilities
| Member | Name & Registration No. | Assigned Modules & Responsibilities |
| :--- | :--- | :--- |
| Member 1 | `[Name 1]` (`[Reg No 1]`) | Core state & storage (`ThreatRepository`, Room DB), Jetpack Compose UI, independent SMS/WhatsApp toggles, and alert flows |
| Member 2 | `[Name 2]` (`[Reg No 2]`) | SMS & notification capture (`SmsReceiver`, `RcsNotificationListenerService`), duplicate message suppression, `BootReceiver`, and `ShieldForegroundService` |
| Member 3 | `[Name 3]` (`[Reg No 3]`) | Privacy redaction (`PiiSanitizer`), `ThreatAnalyzer`, `LocalHeuristics`, FastAPI backend (`main.py`), and `pytest` tests |
| Member 4 | `[Name 4]` (`[Reg No 4]`) | Visual/screen & call modules (`ImageScannerEngine`, `FloatingScannerService`, `ScreenCaptureActivity`, `VoiceCallGuard`), Gradle setup, and QA |

## 9. How to Run
### Backend API
```powershell
cd backend-api
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements-dev.txt
pytest -v
uvicorn main:app --host 0.0.0.0 --port 8000 --reload

Android App
adb reverse tcp:8000 tcp:8000
cd android-app
.\gradlew :app:assembleDebug

### Save and Push to GitHub
1. Open `README.md` (`notepad README.md`), paste the text above, replace `[Name 1]`–`[Name 4]` and `[Reg No 1]`–`[Reg No 4]`, and save[cite: 1, 7].
2. Run in PowerShell inside `D:\DeceptiGuard-Complete-Fixed\DeceptiGuard-Phase1`:
   ```powershell
   git add README.md
   git commit -m "Update README with project details, architecture, and Q&A"
   git push