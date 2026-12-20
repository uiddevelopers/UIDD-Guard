<p align="center">
  <img src="docs/icon.svg" width="128" height="128" alt="UIDD Guard icon">
</p>

<h1 align="center">UIDD Guard</h1>

<p align="center">
  <b>An all-in-one AI security toolkit for Android</b><br>
  AI detection camera · Photo &amp; file forensics · Malware &amp; spyware scanner · Teach AI
</p>

<p align="center">
  <a href="https://github.com/uiddevelopers/UIDD-Guard/releases/latest"><img src="https://img.shields.io/github/v/release/uiddevelopers/UIDD-Guard?label=release&color=0EA5E9" alt="Latest release"></a>
  <a href="https://github.com/uiddevelopers/UIDD-Guard/releases"><img src="https://img.shields.io/github/downloads/uiddevelopers/UIDD-Guard/total?color=19244A" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 7.0+">
  <img src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/AI-on--device-38BDF8" alt="On-device AI">
</p>

<p align="center">
  <a href="https://github.com/uiddevelopers/UIDD-Guard/releases/latest"><b>⬇ Download the latest APK</b></a>
</p>

<p align="center">
  <img src="docs/uidd-logo.png" width="22" height="22" alt="UIDD logo" align="absmiddle">
  Developed by <a href="https://uiddevelopers.com"><b>UIDD — UI Designers and Developers</b></a>
</p>

---

UIDD Guard brings an AI detection camera, photo and screenshot analysis, file forensics and malware/spyware scanning into one app. All analysis runs **on the phone**. Photos, files and results are never uploaded.

- Version: 2.4 (versionCode 20400)
- Package: `com.uidd.guard`
- Supports: Android 7.0+ (API 24), targets Android 16 (API 36), arm64 phones (almost every phone made since 2017)
- Two editions: **GitHub** (APK, updates itself from Releases) and **Google Play** (AAB, updated by Play)
- Developer: UIDD, Galewela, Sri Lanka · [uiddevelopers.com](https://uiddevelopers.com)

---

## Features

### 📷 AI Detection Camera
- Live detection of **601 object types** (people, weapons, electronics, furniture, animals, vehicles…), using YOLOv8 trained on Google Open Images V7.
- **Suspicious-object alarm** for knives, guns, rifles, swords and other weapons: banner, alarm sound, vibration and a saved alert photo (`Pictures/UIDD Guard`).
- **Intruder mode:** alerts on any person or bag.
- **Auto-rotate:** detects correctly even when the phone is held sideways.
- **Analyze & make report:** takes a full-quality photo and makes a detailed PDF report.
- Objects you've taught the app appear as **★ name**.

### 🖼 Photo & Screenshot Analysis
Pick any image from the gallery and get:
- Every object, numbered on the image, plus scene labels.
- **Screen intelligence** for laptop, monitor, TV and phone screens:
  - AI tools in use (ChatGPT, Gemini, Claude, Copilot, DeepSeek…)
  - URLs and websites (risky links are flagged), plus searches
  - Browser, open apps and services, window/tab titles
  - Files, code (Python, JS, SQL…), emails, phone numbers, IP addresses and prices
  - Desktop icon and app names, grouped by category
- All text read by OCR (English).
- QR codes and barcodes, with phishing-link checks.
- Privacy warnings when passwords, OTPs or bank details are visible.

### 🧪 Files Lab
Analyzes any file:

| File type | Checks |
|---|---|
| Any file | Real type vs extension (fake/double extensions), SHA-256, known-malware hash, entropy (packed/encrypted), malware patterns (PowerShell, ransomware notes, keyloggers, process injection, obfuscated JS…), links |
| Photos | EXIF metadata, **GPS location**, editing software, data hidden after the image ends, embedded ZIP/EXE/scripts, **LSB steganography** check, **Remove hidden data** (saves a clean copy) |
| PDF | JavaScript, auto-run actions, /Launch, embedded files, forms, encryption, metadata, links, text of the first pages (OCR) |
| Word / Excel / PowerPoint | VBA macros, remote template injection, external content, hidden author metadata, document text |
| APK | App info, **known spyware package/signer**, permission risk score, dynamic code loading, root commands, hidden code in assets |
| ZIP / JAR | Contents, hidden programs, zip bombs, path traversal (Zip Slip) |
| Video / audio | Metadata, GPS, **AI scan of 8 frames** with a timeline, text seen in the video |

Each result can be checked on VirusTotal by hash.

### 🛡 Malware & Spyware Scanner
- **Installed apps:** compared against **149 known stalkerware families** (618 package names, 474 signing certificates) from the public Echap database, and scored on warning signs: accessibility abuse, device admin, notification/SMS access, overlay, hidden icon, installed from outside a store, spyware permission patterns.
- **Folder scan:** dangerous files, fake extensions, EICAR test file, known-malware hashes.
- **Device check:** screen lock, USB debugging, developer options, root indicators, security patch age, unknown sources.
- **Import hash list:** add your own SHA-256 malware lists (.txt/.csv).
- Actions: App info, Uninstall, accessibility and device admin settings.

### ★ Teach AI (on-device training)
- **Teach a new object:** type a name, take 5–10 photos (or pick them from the gallery), then tap **Train AI**.
- **Correct AI:** in any report, pick a wrongly labelled object and type the right name. The app learns from it.
- Taught objects are recognized in the camera, photo reports and video scans.
- Uses a MobileNetV3 image embedder with nearest-example matching (threshold 0.62). In tests, the same object matched at 0.82–0.95 and different objects at 0.34 or below.

### 🔄 Automatic updates (via GitHub Releases)
- The app checks **github.com/uiddevelopers/UIDD-Guard/releases/latest** every day.
- **App:** if the latest release has a newer version, it shows "Update available" and installs in one tap.
- **AI model:** if a release has a `detector.onnx` asset (plus `labels.json`), the app downloads and switches to it automatically.
- **Spyware database:** updates itself daily from the public stalkerware-indicators repo.
- HTTPS only, every download is checked against GitHub's SHA-256 digest, and Android only installs APKs signed with the UIDD key.

### 📄 Reports
Every analysis is saved as a PDF report (with UIDD branding) plus a text version. Open, share or delete them in **Saved Reports**.

### 🕶 Anonymous mode
While it's on:
- Reports and alert photos are not saved.
- Temporary files are wiped.
- Screenshots and screen recording of the app are blocked, and it's hidden in Recent apps.

---

## Navigation (☰ menu)

| Item | What it does |
|---|---|
| Home | The main tools |
| Teach AI | Your taught objects: add, add more photos, rename, delete |
| Updates | Versions, database date, **Check for updates now**, **Install update**, open GitHub releases |
| About UIDD | Company page: services and contact (website, email, call, WhatsApp, Facebook, Instagram) |
| Details | App version, AI model, databases, storage used, device info |
| About this system | How every tool works, privacy, limits, credits |
| Settings | Sensitivity, alarms, reports, updates, privacy |
| Anonymous mode | Turn privacy mode on or off |

### Settings
- **AI detection:** sensitivity (Low / Normal / High), start camera in Intruder mode
- **Alarms:** sound, vibration, save alert photos
- **Reports:** auto-delete after 7/30/90 days, delete all reports
- **Automatic updates:** on/off, Wi-Fi only, GitHub repository (default `uiddevelopers/UIDD-Guard`)
- **Privacy:** Anonymous mode, wipe temporary files

---

## Installing

1. Download the latest APK from [Releases](https://github.com/uiddevelopers/UIDD-Guard/releases/latest) and open it on the phone.
2. Allow **Install unknown apps** for your file manager or browser when Android asks.
3. Open **UIDD Guard**. It asks for camera permission the first time you use the camera.

Upgrading: install the new APK over the old one. Reports, taught objects and settings are kept.

---

## Permissions and why they're needed

| Permission | Used for |
|---|---|
| CAMERA | AI camera and Teach AI photos |
| QUERY_ALL_PACKAGES | Scanning installed apps for malware/spyware |
| REQUEST_DELETE_PACKAGES | "Uninstall" button for risky apps |
| REQUEST_INSTALL_PACKAGES | Installing app updates (always with your confirmation) |
| INTERNET, ACCESS_NETWORK_STATE | Automatic updates only. Analysis never uses the internet |
| VIBRATE | Alert vibration |

---

## Building from source

Requirements: JDK 17+, Android SDK (platform 34, build-tools 34), Gradle 8.7+.

```bash
echo "sdk.dir=/path/to/android/sdk" > local.properties

gradle assembleGithubRelease   # GitHub APK  → app/build/outputs/apk/github/release/app-github-release.apk
gradle bundlePlayRelease       # Google Play → app/build/outputs/bundle/playRelease/app-play-release.aab
```

| Edition | Output | Updates | Differences |
|---|---|---|---|
| `github` | APK | Self-updates from GitHub Releases | Has `REQUEST_INSTALL_PACKAGES` |
| `play` | AAB | Google Play | No APK self-update and no install permission (Play policy). Spyware DB and AI model still update |

Or open the folder in **Android Studio** and press Run.

### Signing
Release builds are signed with the **UIDD release key** when these are set (as environment variables or in `~/.gradle/gradle.properties`):

```
UIDD_KEYSTORE=/path/to/uidd-guard-release.jks
UIDD_KEYSTORE_PASSWORD=...
UIDD_KEY_ALIAS=uidd
UIDD_KEY_PASSWORD=...
```

Without them, the build uses the debug key, which is fine for testing. **Never commit the keystore or passwords.** Always sign releases with the same key, or phones will refuse the update.

---

## Publishing an update (GitHub Releases)

### Automatic (recommended)
The workflow in `.github/workflows/release.yml` builds, signs and publishes a release whenever you push a version tag.

**One-time setup:** Repository → Settings → Secrets and variables → Actions → add:

| Secret | Value |
|---|---|
| `UIDD_KEYSTORE_BASE64` | output of `base64 -w0 uidd-guard-release.jks` |
| `UIDD_KEYSTORE_PASSWORD` | keystore password |
| `UIDD_KEY_ALIAS` | `uidd` |
| `UIDD_KEY_PASSWORD` | key password |

**Every release:**
```bash
git add . && git commit -m "Describe the changes"
git tag v2.4
git push origin main --tags
```
GitHub Actions builds `UIDD-Guard-v2.4.apk` (versionName 2.4, versionCode 20400) and publishes the release. Installed apps see it within a day, or right away with **Updates › Check for updates now**.

### Manual
Build a signed APK with a higher version, create a release on GitHub with a tag like `v2.4`, and attach the `.apk`.

### Updating the AI model
Attach `detector.onnx` (YOLOv8 ONNX, 640×640 input, output `[1, 4+classes, 8400]`) and `labels.json` (a JSON array of class names) to a release. Apps install them automatically, with no app update needed. To train your own model:
```bash
yolo train data=your_dataset.yaml model=yolov8s.pt epochs=100
yolo export model=runs/detect/train/weights/best.pt format=onnx opset=12 simplify=True
```

---

## Project structure

```
app/src/main/
├── assets/
│   ├── detector.onnx         YOLOv8-s Open Images V7 (601 classes)
│   ├── labels.json           class names
│   ├── embedder.onnx         MobileNetV3 embedder for Teach AI
│   ├── stalkerware.tsv       bundled spyware database
│   └── malware_hashes.txt    known-bad hashes (EICAR test)
├── java/com/uidd/guard/
│   ├── MainActivity.kt       home screen, navigation drawer, image import
│   ├── CameraActivity.kt     live AI camera, alarms, capture
│   ├── OverlayView.kt        detection boxes
│   ├── Detector.kt           ONNX YOLO detector, class lists, thresholds
│   ├── Analyzer.kt           full image analysis pipeline
│   ├── ScreenIntel.kt        URLs, AI tools, searches, apps from screen text
│   ├── ReportActivity.kt     report screen, Correct AI
│   ├── ReportWriter.kt       text/HTML/PDF reports
│   ├── FileLab.kt            file forensics engine
│   ├── FileLabActivity.kt    Files Lab screen
│   ├── Scanner.kt            app scanner, spyware DB, folder scan, device check
│   ├── ScanActivity.kt       scanner screen
│   ├── Learning.kt           embedder and taught-object store
│   ├── TeachActivity.kt      Teach AI screens
│   ├── Updater.kt            GitHub Releases auto-update (app, model) + spyware DB, WorkManager job
│   ├── UpdatesActivity.kt    updates screen
│   ├── HistoryActivity.kt    saved reports
│   ├── CompanyActivity.kt    About UIDD
│   ├── InfoActivity.kt       Details and About this system
│   ├── SettingsActivity.kt   settings
│   └── Prefs.kt              settings, Anonymous mode, BaseActivity (edge-to-edge insets)
├── src/play/AndroidManifest.xml  Play edition: removes the install-packages permission
└── res/                      layouts, icons, menu, preferences
.github/workflows/release.yml  builds and publishes signed releases on version tags
docs/                          README images, PRIVACY.md (privacy policy)
```

---

## Technology

- Kotlin, Android Views, Material 3
- CameraX
- ONNX Runtime (YOLOv8 detector, MobileNetV3 embedder)
- Google ML Kit: text recognition, image labeling, object detection, barcode scanning
- WorkManager (background updates), AndroidX Preference, PdfDocument (reports)

---

## Limits

- AI can be wrong, so check important results yourself.
- OCR reads English text best. Take screen photos close up and straight on.
- The live camera runs at about 2–3 frames per second on mid-range phones.
- The scanner detects known spyware and warning signs. It is **not** a replacement for Google Play Protect or a full antivirus.
- The LSB steganography check is a statistical hint, not proof.
- Silent app installs aren't possible. Android always asks the user to confirm.

---

## Credits and licences

- **YOLOv8** by Ultralytics, **AGPL-3.0**, trained on Google Open Images V7.
  If you sell or distribute the app commercially, either publish the source code under AGPL-3.0 or buy an Ultralytics Enterprise licence.
- **MobileNetV3** (torchvision, BSD-3-Clause), ImageNet weights
- **Google ML Kit** (ML Kit Terms of Service)
- **ONNX Runtime** (MIT)
- **Stalkerware indicators** by Echap, [github.com/AssoEchap/stalkerware-indicators](https://github.com/AssoEchap/stalkerware-indicators) (CC BY 4.0)
- AndroidX / CameraX / Material Components (Apache 2.0)

---

## Privacy

All analysis runs on the device; nothing is uploaded. Read the full [privacy policy](docs/PRIVACY.md).

---

## Contact

<table>
  <tr>
    <td><img src="docs/uidd-logo.png" width="80" height="80" alt="UIDD logo"></td>
    <td>
      <b>UIDD — UI Designers and Developers</b><br>
      📍 Galewela, Sri Lanka<br>
      🌐 <a href="https://uiddevelopers.com">uiddevelopers.com</a><br>
      ✉️ <a href="mailto:uiddevelopersoffice@gmail.com">uiddevelopersoffice@gmail.com</a><br>
      📞 / WhatsApp: <a href="https://wa.me/94764353012">+94 76 435 3012</a><br>
      <a href="https://www.facebook.com/profile.php?id=61575013245619">Facebook</a> · <a href="https://instagram.com/uiddevelopers">Instagram @uiddevelopers</a>
    </td>
  </tr>
</table>

© 2026 UIDD. All rights reserved.
