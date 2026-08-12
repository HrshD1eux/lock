# One Tap Lock 🔒

[![Android Target SDK](https://img.shields.io/badge/Target%20SDK-35-blue.svg)](https://developer.android.com/)
[![Minimum Android Version](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-green.svg)](https://developer.android.com/)
[![App Version](https://img.shields.io/badge/Version-1.0.1-orange.svg)](#automatic-release-versioning)
[![License](https://img.shields.io/badge/License-MIT-purple.svg)](LICENSE)
[![Security Level](https://img.shields.io/badge/Security-Least%20Privilege-red.svg)](#security-first-design)

A production-quality, high-performance, and privacy-first Android utility designed to lock the device screen instantly with a single tap. It functions as a lightweight software replacement for the physical power button, keeping resource utilization virtually zero.

---

## 🚀 Core Features

*   **Zero-UI Execution**: If either locking method is configured, launching the app locks the screen instantly with **no UI, animations, loading screens, or layouts**. The application finishes itself within milliseconds.
*   **Dual Lock Engine**:
    *   **Biometric-Friendly Lock (Accessibility)**: Locks the screen while keeping Fingerprint & Face Unlock active. (Recommended)
    *   **Standard Admin Lock (Device Administrator)**: Standard platform locking. (Forces PIN/Password on the next unlock due to Android OS security policies).
*   **Launcher Shortcut (Long-press)**: Static shortcut ("Lock Screen") visible when long-pressing the app icon. Can be dragged onto the home screen for layout-less instant locking.
*   **1x1 Home Screen Widget**: A premium, slate-dark gradient circular widget with high contrast and balanced spacing, triggering the lock on tap.
*   **Quick Settings Tile**: A "Lock Screen" tile that fits directly into the notification tray shortcuts, built with API 34+ compatible intent collapsing.
*   **Extremely Lightweight**: Built using vanilla Android APIs and Kotlin with minimal dependencies. The compiled release APK size is **under 50KB**.
*   **Offline & Private**: Absolutely no network permissions requested. Zero database initializations, background trackers, analytics, telemetry, or advertisements.

---

## ⚙️ How the App Works & Functioning Guide

Upon opening the app, you will find two configuration cards corresponding to the two locking methods:

### 1. Biometric-Friendly Lock (via Accessibility)
*   **How it Functions**: Triggering this method performs a system-level soft lock. Since it simulates pressing the physical power button, **Fingerprint and Face Unlock remain fully active** for your next unlock.
*   **How to Set Up**: Tap **Configure** on the first card. You will be redirected to the Android system **Accessibility Settings**. Find **One Tap Lock Service** in the list of installed services and toggle it **ON**.
*   **To Disable**: Tap **Disable** in the app setup UI, or go back to Accessibility Settings and toggle it **OFF**.

### 2. Standard Admin Lock (via Device Administrator)
*   **How it Functions**: Triggering this method performs an administrative policy lock. Due to Android's built-in platform security, using this method **temporarily disables biometrics**, meaning Android will strictly require your **PIN, Pattern, or Password** on the next unlock.
*   **How to Set Up**: Tap **Configure** on the second card. You will be redirected to the Android **Device Administrator** activation screen. Tap **Activate**.
*   **To Disable**: Tap **Disable** inside the app setup UI, or search for **"Device admin apps"** in your system settings and turn it **OFF**.

---

## ⚡ Execution Priority Queue
When you tap the Launcher Icon, Shortcut, Widget, or Quick Settings Tile:
1.  **First Priority**: Checks if the **Biometric-Friendly (Accessibility)** service is active. If yes, it locks the screen instantly preserving biometrics and terminates.
2.  **Second Priority**: If accessibility is inactive, checks if the **Standard Admin** permission is granted. If yes, it locks the screen instantly (PIN prompt on unlock) and terminates.
3.  **Fallback**: If neither permission is active, it opens the Setup UI to guide you through configuration.

---

## 🔒 Security-First Design

One Tap Lock requests the bare minimum permissions to perform its core promise:
1.  **Device Admin**: Requests **exclusively** the administrative `<force-lock />` policy.
2.  **Accessibility**: Disables window content tracking (`canRetrieveWindowContent="false"`). The service does **not** track your keys, screens, or notifications; it is only registered to receive the global lock command.
3.  **Offline**: Operates **100% offline**, ensuring that no administrative activity or lock telemetry leaves the device.

---

## 📂 Project Structure

```text
Lock/
├── app/
│   ├── build.gradle.kts       # Module build configuration (application ID, min/target SDKs, ProGuard, dynamic version task)
│   ├── proguard-rules.pro     # Obfuscation exclusion rules for receivers, widgets, and services
│   └── src/main/
│       ├── AndroidManifest.xml # Entry point declarations & component metadata mapping
│       ├── java/com/HrshD1eux/Lock/
│       │   ├── MainActivity.kt            # Launcher entry activity (executes lock or launches setup)
│       │   ├── SetupActivity.kt           # Admin configuration UI (slate-dark card interface)
│       │   ├── LockDeviceAdminReceiver.kt # Administrative event broadcast receiver
│       │   ├── LockAccessibilityService.kt # Accessibility lock execution service (biometric preservation)
│       │   ├── LockWidgetProvider.kt      # 1x1 widget layout controller & click receiver
│       │   └── LockTileService.kt         # Quick Settings tile service
│       └── res/
│           ├── layout/        # Setup layout (activity_setup.xml) & Widget design (lock_widget.xml)
│           ├── xml/           # Device Admin policies, Accessibility config, Widget metadata, and Launcher Shortcuts configuration
│           └── drawable/      # Premium vector gradient assets & status indicators
├── version.properties         # Stores versionCode and versionName dynamically
├── keystore.properties        # [Git Ignored] Release signing credentials
├── release.jks                # [Git Ignored] Production keystore
├── settings.gradle.kts        # Root dependency repositories listing
└── build.gradle.kts           # Root Gradle plugin definitions
```

---

## 📦 Build Instructions

This project is configured with a self-bootstrapping Gradle wrapper.

### Automatic Release Versioning
The version details are stored inside [`version.properties`](version.properties). A custom Gradle task `incrementVersion` automatically runs during release builds to increment the version name and version code. 

### Build Debug APK
Generate an unsigned debug package:
```cmd
.\gradlew.bat assembleDebug
```
Output path: `app/build/outputs/apk/debug/app-debug.apk`

### Build Signed Release APK
1.  The project relies on a `keystore.properties` configuration in the root directory:
    ```properties
    storeFile=app/release.jks
    storePassword=YOUR_KEYSTORE_PASSWORD
    keyAlias=lock-key
    keyPassword=YOUR_KEY_PASSWORD
    ```
2.  Compile, auto-increment versioning, and sign the release build:
    ```cmd
    .\gradlew.bat assembleRelease
    ```
    Output path: `app/build/outputs/apk/release/lock v1.0.2.apk` (automatically incremented per release compile).

---

## 📋 How to Use & Test

1.  **Grant Permission**: Open the app. Configure either the **Biometric-Friendly Lock** (Recommended) or the **Standard Admin Lock** (PIN enforced).
2.  **Lock Screen**:
    *   Tap the **One Tap Lock** app icon.
    *   Or, long-press the app icon and tap the **Lock Screen** shortcut (or drag it to your screen).
    *   Or, add the **1x1 widget** to your home screen.
    *   Or, edit your Quick Settings panel and add the **Lock Screen** tile.
3.  **Removal**: 
    *   To uninstall via the app: Open the app setup UI, disable both permissions, and uninstall the app normally.
    *   To disable Accessibility Service manually: 
        1. Open your device **Settings**.
        2. Go to **Accessibility** (or search for 'Accessibility' in settings).
        3. Select **Downloaded apps** (or **Installed services** on some Android versions).
        4. Tap **One Tap Lock Service**.
        5. Toggle the switch to **OFF**.
    *   To disable Device Admin manually: Search for **"Device admin apps"** in settings, find **One Tap Lock**, and toggle it **OFF**.
    *   Once both permissions are turned off, you can uninstall the app normally.

---

## 📄 License

This project is licensed under the **MIT License**.

```text
MIT License

Copyright (c) 2026 HrshD1eux

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
