# AirMotion (Honor X6c / MagicOS)

Hands-free, system-wide Android control powered by Kotlin, Jetpack Compose, CameraX, MediaPipe Tasks Vision, and `AccessibilityService`.

## Download the APK from GitHub Actions

1. Push this repository to the `main` branch on GitHub (or open the **Actions** tab and click **Build AirMotion Debug APK → Run workflow**).
2. Wait for the **Test & Build Debug APK** job to finish with a green checkmark. This automatically runs `:app:testDebugUnitTest` (`GestureClassifierTest` & `AirMotionStressTest`) and builds the debug APK.
3. Open the completed workflow run and scroll to **Artifacts**.
4. Download **`AirMotion-HonorX6c-Debug-APK`**, extract the `.zip`, and transfer `app-debug.apk` to your Honor X6c.

## Install & Configure on Honor X6c (MagicOS)

1. Tap `app-debug.apk` to install (allow **Install from unknown sources** for your file manager or browser when prompted).
2. Open **AirMotion** and tap **Fetch** on the Control screen to download the MediaPipe `.task` vision bundles (or bundle them offline in `app/src/main/assets/`).
3. Grant **Front Selfie Camera**, **Floating Status Pill** (overlay), and **Notifications** permissions.
4. Enable **AirMotion Gesture Control** under **Accessibility**:
   - If MagicOS shows **"Restricted setting"** for the sideloaded APK, open **Settings → Apps → AirMotion → ⋮ (top right) → Allow restricted settings**, then return to Accessibility and toggle AirMotion on.
5. Open the **MagicOS** tab inside AirMotion and complete the 4-step background stability checklist (Unrestricted battery, Manual App Launch, Lock in Recents, Disable pause if unused).
6. Tap **Start Global Control** on the Control tab.

## Local Build & Tests

```bash
chmod +x gradlew
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```
