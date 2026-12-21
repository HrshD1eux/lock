# Privacy Policy

**Effective Date:** January 1, 2026  
**Last Updated:** October 22, 2026

**One Tap Lock** ("the Application", "we", "us", or "our") is an open-source, offline utility developed by **HrshD1eux**. This Privacy Policy explains our practices regarding user information and device permissions.

---

## 1. Zero Data Collection Policy

* **No Personal Data Collected**: We do not collect, transmit, store, sell, or share any personal information, device identifiers, IP addresses, location data, usage statistics, or telemetry.
* **No Network Permission**: The Application does not declare the `android.permission.INTERNET` permission in its manifest. It is architecturally unable to communicate over the internet.
* **No Third-Party SDKs or Trackers**: The Application contains zero advertisements, analytics SDKs (e.g., Firebase, Google Analytics), or third-party tracking frameworks.

---

## 2. Privileged Permissions Usage

To fulfill its sole functionality (locking the device screen), the Application provides two optional, user-configured locking methods:

### A. Accessibility Service (`BIND_ACCESSIBILITY_SERVICE`)
* **Purpose**: Used strictly to call `performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)` on Android 9+ devices, allowing the screen to lock while preserving biometric unlock methods (fingerprint and face recognition).
* **Scope**: 
  * `canRetrieveWindowContent` is explicitly set to `false`.
  * The Application does **not** read screen contents, capture text, monitor keystrokes, observe user interactions, or monitor other applications.
  * No accessibility events are logged or processed.

### B. Device Administrator (`BIND_DEVICE_ADMIN`)
* **Purpose**: Used strictly to invoke `DevicePolicyManager.lockNow()`.
* **Scope**: 
  * The Application requests exclusively the `<force-lock />` administrative policy.
  * It does not request policies for password resets, storage wipe, camera disabling, or encryption management.

### C. Optional Battery Threshold Alert (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `WAKE_LOCK`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)
* **Purpose**: Used strictly when the user enables the optional Battery Alert feature to monitor local battery percentage while charging (`ACTION_BATTERY_CHANGED`) and play a local alarm + TextToSpeech announcement when the configured threshold is reached. `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is requested only via user consent on Android 12+ so the OS allows automatic activation when a charger is plugged in; the monitoring service stops completely upon unplugging (`0%` idle drain).
* **Scope**:
  * All threshold settings are stored locally using Android Jetpack DataStore Preferences.
  * No battery telemetry, charging history, or device data ever leaves the device.

---

## 3. Data Protection Compliance

* **GDPR (General Data Protection Regulation)**: As no personal data is collected or processed, user data is neither stored nor transferred.
* **India Digital Personal Data Protection Act (DPDP) 2023**: The Application does not process digital personal data.
* **Children’s Online Privacy Protection Act (COPPA)**: The Application does not collect information from anyone, including children under 13.

---

## 4. Contact & Developer Information

If you have questions, feedback, or concerns regarding this Privacy Policy or the security of the Application, you may contact the developer via:

* **GitHub Repository**: [https://github.com/HrshD1eux/lock](https://github.com/HrshD1eux/lock)
* **Issues / Inquiries**: [https://github.com/HrshD1eux/lock/issues](https://github.com/HrshD1eux/lock/issues)
