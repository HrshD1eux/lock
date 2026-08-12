# One Tap Lock 🔒

[![Android Target SDK](https://img.shields.io/badge/Target%20SDK-35-blue.svg)](https://developer.android.com/)
[![Minimum Android Version](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-green.svg)](https://developer.android.com/)
[![License](https://img.shields.io/badge/License-MIT-purple.svg)](LICENSE)
[![Security Level](https://img.shields.io/badge/Security-Least%20Privilege-red.svg)](#security-first-design)

A production-quality, high-performance, and privacy-first Android utility designed to lock the device screen instantly with a single tap. It functions as a lightweight software replacement for the physical power button, keeping resource utilization virtually zero.

---

## 🚀 Core Features

*   **Zero-UI Execution**: If the required permissions are active, launching the app locks the screen instantly with **no UI, animations, loading screens, or layouts**. The application finishes itself within milliseconds.
*   **Launcher Shortcut (Long-press)**: Built-in static shortcut ("Lock Screen") visible when long-pressing the app icon. Can be dragged onto the home screen for layout-less instant locking.
*   **1x1 Home Screen Widget**: A premium, slate-dark gradient circular widget with high contrast and balanced spacing, triggering the lock on tap.
*   **Quick Settings Tile**: A "Lock Screen" tile that fits directly into the notification tray shortcuts, built with API 34+ compatible intent collapsing.
*   **Extremely Lightweight**: Built using vanilla Android APIs and Kotlin with minimal dependencies. The compiled release APK size is **under 50KB**.
*   **Offline & Private**: Absolutely no network permissions requested. Zero database initializations, background trackers, analytics, telemetry, or advertisements.

---

## 🛠️ Technology Stack & APIs

*   **Kotlin & Modern SDK**: Developed in Kotlin targeting Compile/Target SDK 35 (Android 15 / 16 compatibility) and Min SDK 24 (Android 7.0).
*   **Official Device Management**: Utilizes `DevicePolicyManager.lockNow()` via `DeviceAdminReceiver`. Avoids unsafe accessibility hacks or custom ROM exploits.
*   **Optimized Rendering**: Employs a custom translucent theme (`@android:style/Theme.Translucent.NoTitleBar`) with `excludeFromRecents="true"` to prevent visual flicker and avoid cluttering the Recent Apps menu.

---

## 🔒 Security-First Design

One Tap Lock requests the bare minimum permissions to perform its core promise:
1.  Requests **exclusively** the administrative `<force-lock />` policy.
2.  Does **not** request contacts, files, media, microphone, camera, location, notifications, or overlay permissions.
3.  Operates **100% offline**, ensuring that no administrative activity or lock telemetry leaves the device.

---

## 📂 Project Structure

```text
Lock/
├── app/
│   ├── build.gradle.kts       # Module build configuration (application ID, min/target SDKs, ProGuard)
│   ├── proguard-rules.pro     # Obfuscation exclusion rules for receivers, widgets, and services
│   └── src/main/
│       ├── AndroidManifest.xml # Entry point declarations & component metadata mapping
│       ├── java/com/HrshD1eux/Lock/
│       │   ├── MainActivity.kt            # Launcher entry activity (executes lock or launches setup)
│       │   ├── SetupActivity.kt           # Admin configuration UI (slate-dark card interface)
│       │   ├── LockDeviceAdminReceiver.kt # Administrative event broadcast receiver
│       │   ├── LockWidgetProvider.kt      # 1x1 widget layout controller & click receiver
│       │   └── LockTileService.kt         # Quick Settings tile service
│       └── res/
│           ├── layout/        # Setup layout (activity_setup.xml) & Widget design (lock_widget.xml)
│           ├── xml/           # Device Admin policies, Widget metadata, and Launcher Shortcuts configuration
│           └── drawable/      # Premium vector gradient assets & status indicators
├── keystore.properties        # [Git Ignored] Release signing credentials
├── release.jks                # [Git Ignored] Production keystore
├── settings.gradle.kts        # Root dependency repositories listing
└── build.gradle.kts           # Root Gradle plugin definitions
```

---

## 📦 Build Instructions

This project is configured with a self-bootstrapping Gradle wrapper.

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
2.  Compile and sign the release build:
    ```cmd
    .\gradlew.bat assembleRelease
    ```
    Output path: `app/build/outputs/apk/release/app-release.apk`

---

## 📋 How to Use & Test

1.  **Grant Permission**: Open the app for the first time. Tap **Enable Permission** on the setup screen and activate it as a Device Administrator.
2.  **Lock Screen**:
    *   Tap the **One Tap Lock** app icon.
    *   Or, long-press the app icon and tap the **Lock Screen** shortcut (or drag it to your screen).
    *   Or, add the **1x1 widget** to your home screen.
    *   Or, edit your Quick Settings panel and add the **Lock Screen** tile.
3.  **Removal**: Open the app setup UI again and tap **Disable Permission** to uninstall. Alternatively, if you wish to uninstall directly from the home screen, search for **"Device admin apps"** in your system Settings, disable the permission for **One Tap Lock**, and then proceed to uninstall the app normally.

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
