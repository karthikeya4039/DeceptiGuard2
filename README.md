# DeceptiGuard AI: Intelligent Detection of Digital Scams and Social Engineering

**B.Tech Computer Science and Engineering — Capstone Project (CSE439)**  
**School of Computer Science and Engineering, Lovely Professional University**

---

## 1. Objectives
- Detect social engineering, smishing, phishing links, fraudulent UPI/QR requests, scam images/receipts, and vishing cues across mobile communication channels.
- Protect user privacy by performing all threat scoring **100% on-device** without sending data to cloud APIs or external servers.
- Redact sensitive personal data (phone numbers, OTPs, PAN/Aadhaar IDs, and UPI IDs) locally before scoring content.
- Reduce duplicate alerts through SHA-256 body fingerprinting and time-window deduplication (`MessageDeduplicator`).

## 2. Problem Statement
Attackers increasingly combine urgent emotional pressure, authority impersonation, deceptive short or lookalike URLs, fraudulent QR/UPI payment prompts, and forged screenshots across SMS, messaging apps, and phone calls. Single-channel tools often miss cross-vector scams, while sending raw messages containing OTPs, account numbers, or personal phone details to external services creates privacy risks.

## 3. Proposed Solution
**DeceptiGuard AI** provides a multi-modal mobile defense platform built entirely in **Kotlin and Jetpack Compose** for Android. Incoming payloads are sanitized on-device by `PiiSanitizer` (masking sensitive personal fields while preserving URLs for inspection), deduplicated via SHA-256 body fingerprinting (`MessageDeduplicator`), scored locally by `LocalHeuristics` and `ExtraRules`, and recorded in a local Room SQLite database (`DeceptiGuardDatabase`) via `ThreatRepository`.

## 4. Technologies Used
- **Android Client:** Kotlin, Jetpack Compose (Material 3), Kotlin Coroutines, `StateFlow`, Mutex concurrency control.
- **Local Database:** Room SQLite (`ThreatEventEntity`, `WhitelistEntryEntity`, `ThreatDao`).
- **Vision & Scanning:** Google ML Kit (Text Recognition & Barcode Scanning), CameraX, and `MediaProjection` overlay service (`FloatingScannerService`).
- **Build & Tooling:** Gradle Kotlin DSL (`build.gradle.kts`), Android Debug Bridge (`adb`), JUnit 4, and Git/GitHub.

## 5. System Architecture & Workflow
1. **Signal Capture:** Captures incoming SMS (`SmsReceiver`), messaging/WhatsApp/RCS notifications (`RcsNotificationListenerService`), shared/gallery/screen images (`ImageScannerEngine`, `FloatingScannerService`, `ScreenCaptureActivity`), and call-state/transcript cues (`VoiceCallGuard`).
2. **On-Device PII Redaction & Deduplication:** `PiiSanitizer` masks sensitive personal identifiers locally while keeping URLs intact. `MessageDeduplicator` computes SHA-256 body fingerprints to suppress duplicate message processing and prevent duplicate alerts.
3. **On-Device Threat Scoring (0–100):** `ThreatAnalyzer` processes sanitized text through `LocalHeuristics` and `ExtraRules` on `Dispatchers.Default`, evaluating digital arrest threats, electricity disconnection notices, multilingual OTP theft, lookalike domains, and UPI lures. Scores are mapped to `SAFE` (0–49), `LOW` (50–59), `MEDIUM` (60–79), `HIGH` (80–89), and `CRITICAL` (90–100).
4. **Persistence & Alerts:** `ThreatRepository` safely persists events and whitelist entries in Room (`deceptiguard.db`) protected by a `Mutex`. Threat scores $\ge 50$ trigger system alert notifications, while manual or chat notification threats with scores $\ge 80$ display an in-app warning sheet (`ThreatDetailSheet`).

## 6. Key Features & Implementation Details
- **SMS & Chat Detector (`SmsReceiver.kt`, `RcsNotificationListenerService.kt`, `BootReceiver.kt`):** Intercepts SMS broadcasts and messaging notifications with independent SMS and WhatsApp reading toggles, cross-receiver handoff, and 60-second time-window deduplication (`MessageDeduplicator.kt`).
- **URL & UPI Inspector (`LocalHeuristics.kt`, `ExtraRules.kt`):** Evaluates links and `upi://` payloads for unencrypted HTTP, raw IP hosts, URL shorteners, high-risk TLDs, punycode (`xn--`), lookalike/typosquatted domains, APK links, `upi://collect` requests, missing payee IDs, and UPI PIN/refund lures. High-risk single indicators (such as `upi://collect` or URL shorteners) score $\ge 50$ and raise an alert directly.
- **Image OCR & QR Scanner (`ImageScannerEngine.kt`, `FloatingScannerService.kt`, `ScreenCaptureActivity.kt`):** Extracts text via ML Kit OCR, decodes QR/barcodes, and routes extracted text and URLs through local threat scoring.
- **Voice Call Guard (`VoiceCallGuard.kt`, `VoiceCallGuardScreen.kt`):** Tracks call states (`RINGING`, `ACTIVE / OFFHOOK`, `IDLE`) via `TelephonyManager` callbacks and evaluates caller-ID patterns alongside vishing script cues. Audio recording files display *"Not checked"* as on-device speech-to-text transcription is not built into the app.
- **Deduplicated Audit Log & Whitelisting (`ThreatRepository.kt`, `RoomDatabase.kt`):** Deduplicates repeated items using content hashes, tracks occurrence counts, and allows users to whitelist trusted senders or content hashes.

## 7. Privacy, Logging & Disclaimers
- **100% On-Device Analysis:** No `INTERNET` permission is declared; no message data is sent to external servers or cloud services.
- **Logging Policy:** Raw message text, phone numbers, and OTPs are **never** logged. System logcat entries log component lifecycle events, event IDs, SHA-256 content hashes, threat scores, occurrence counts, and exception class names (e.g., `Log.e(TAG, "Exception: ${e.javaClass.simpleName}")`).
- **Accuracy Disclaimer:** Scam detection rules were tuned on specific test message vectors. No accuracy figures or statistical performance guarantees are claimed.

## 8. Four-Member Team & Responsibilities
| Member | Name & Registration No. | Assigned Modules & Responsibilities |
| :--- | :--- | :--- |
| Member 1 | `[Name 1]` (`[Reg No 1]`) | Core state & storage (`ThreatRepository`, Room DB), Jetpack Compose UI, independent SMS/WhatsApp toggles, and alert flows |
| Member 2 | `[Name 2]` (`[Reg No 2]`) | SMS & notification capture (`SmsReceiver`, `RcsNotificationListenerService`), duplicate message suppression, `MessageDeduplicator`, and `BootReceiver` |
| Member 3 | `[Name 3]` (`[Reg No 3]`) | Privacy redaction (`PiiSanitizer`), `ThreatAnalyzer`, `LocalHeuristics`, `ExtraRules`, and JVM test suite |
| Member 4 | `[Name 4]` (`[Reg No 4]`) | Visual/screen & call modules (`ImageScannerEngine`, `FloatingScannerService`, `ScreenCaptureActivity`, `VoiceCallGuard`), Gradle setup, and QA |

## 9. How to Run & Test
### Build Debug APK
```powershell
cd android-app
.\gradlew :app:assembleDebug
```

### Run Unit Tests
```powershell
cd android-app
.\gradlew :app:testDebugUnitTest
```
