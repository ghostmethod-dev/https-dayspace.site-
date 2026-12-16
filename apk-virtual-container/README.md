# APK Virtual Container

An Android app (Kotlin, Jetpack Compose, Material 3, dark theme) that takes an app the user picks
from those already installed, extracts its APK files (base and every split), and packages them
**unmodified** inside a brand-new, independently signed **host APK** with its own package name,
name and icon. On launch the host verifies the embedded files and runs a *virtual runtime*. The
runtime uses only public Android APIs to load the embedded app's resources and code into the
host's own process.

> **Read this first.** Fully running an arbitrary installed app inside another app is **not
> possible with public Android APIs**. This project does **not** claim to do it. What the host
> really does, and why it cannot go further without bypassing Android's protections, is
> described below. Every packaged app also gets its own compatibility report on the device.

---

## 1. Feasibility research (done before implementation)

| Approach | How it works | Usable here? |
|---|---|---|
| **Hook-based virtualization**: VirtualApp, VirtualXposed, BlackBox and similar | Declares stub activities, services and providers, then redirects the framework to them by hooking `ActivityThread`, `Instrumentation`, `LoadedApk` and system-service binder proxies through reflection on **non-SDK (hidden) APIs**. | **No.** Since Android 9 these interfaces are restricted. Making them work needs deliberate hidden-API bypasses (meta-reflection, `setHiddenApiExemptions`), which is circumventing a platform protection. The open-source projects are largely unmaintained. VirtualApp's open-source edition is GPLv3 and newer versions are commercial. |
| **Plugin frameworks that need no hidden APIs**: Tencent Shadow (BSD-3); RePlugin (Apache-2) | The plugin APK is compiled against the framework: bytecode transforms replace `Activity` with framework classes. | **No.** They only run apps built for them, not already-installed third-party APKs. |
| **Android Virtualization Framework** (pKVM / Microdroid) | Protected VMs running native payloads. | **No.** Needs a privileged/system permission, does not run Android apps, and is not available to third-party apps. |
| **Work profile / multi-user / OEM "dual apps"** | The system installs a second copy of the app in another user or profile. | Legitimate, but it **installs** the app, which this project's requirements rule out. It is system-level, not something an app can do inside its own window. |
| **Public APIs only** *(chosen)* | `PackageManager.getPackageArchiveInfo`, `getResourcesForApplication(ApplicationInfo)`, `DexClassLoader`, `LayoutInflater` with a custom `Context`. | **Yes, partially.** Parsing, resource loading, code loading and executing the app's View code all work. Starting the app's components does not. |

### Why full execution is impossible without bypassing protections

1. **Components must be declared by the running package.** `ActivityManagerService` only starts
   activities, services and providers that appear in the manifest of an *installed* package. The
   host cannot declare a foreign app's components in advance.
2. **Process bootstrap is private.** A custom `Application`, `LoadedApk`,
   `Application.attach`, `Activity.attach` and the `ContextImpl` wiring are not public API.
3. **Identity.** Code in the host runs under the host's UID, package name and signing
   certificate. Signature checks, Play Integrity/licensing, Google Sign-In, FCM and any
   per-package server registration fail.
4. **Permissions.** Runtime permissions are granted per package. The host cannot hold permissions
   it does not declare.

So the architecture stops exactly where Android's public API stops, and says so on screen.

---

## 2. What the project does

### Packager app (`:app`)
- **Installed apps explorer:** icon, name, package and version for every installed app. Search,
  a system-apps filter, a split-APKs-only filter, and sorting by name, size or last update.
- **APK extraction:** copies `sourceDir` and every `splitSourceDirs` entry read-only into private
  storage. Each copy is SHA-256-hashed while it is written and re-hashed from disk; the two values
  must match, and the extraction fails if the source changes size during the copy.
- **Split APK handling:** the base APK and every split are embedded and recorded by split name
  (`config.arm64_v8a`, `config.xxhdpi`, feature splits…).
- **Packaging:** builds a new APK from the runtime stub:
  - rewrites the compiled binary `AndroidManifest.xml` with the new **package name** and **label**
    (package-scoped provider authorities and permission names are renamed too; class names are not);
  - replaces the adaptive-icon foreground with the chosen **icon**: the app's icon, the app's icon
    with a badge, a picked image, or the default container icon;
  - embeds the selected APK files **byte-for-byte** as uncompressed assets, plus `container.json`
    listing their SHA-256 values;
  - signs with **APK Signature Scheme v2 + v3** (Google's `apksig`). v1 is also written but is not
    used on Android 7+. `apksig` 4-byte-aligns uncompressed entries.
  - re-opens the output and verifies the signature, the package name and label, and every
    embedded hash.
- **Export:** *Save to device…* (Storage Access Framework, with a read-back hash check),
  *Share*, *Install* (system installer, user-confirmed) and *Re-verify*.
- **Logs:** every action is logged on screen and to `files/logs/activity.log`, which can be shared.
- **Limits** tab: plain-language explanation of what is and is not possible.
- **Signing key:** a per-device RSA-2048 key in a PKCS#12 file. The file's random password is
  sealed with an AES-GCM key that stays inside the Android Keystore.

### Generated host APK (`:runtime` stub + `:engine`)
At launch the host runs this pipeline and shows each step live:
1. **Integrity:** reads `container.json` and copies each embedded APK into a private, **read-only**
   file, re-checking its SHA-256. A mismatch stops everything; nothing is executed.
2. **Parse:** `PackageManager.getPackageArchiveInfo` reads the archive, and a binary-manifest
   reader finds the launcher activity, `Application` class, processes and libraries.
3. **Resources:** `getResourcesForApplication(ApplicationInfo)` gives the app's own label, icon
   and resources without installing it.
4. **Compatibility analysis:** findings computed from the APK and the device (ABIs, minSdk,
   components, `sharedUserId`, dangerous permissions, Play services, extra processes, feature
   splits…).
5. **Isolated code loading:** a `DexClassLoader` over the base APK and all splits, whose parent is
   the boot class loader (no access to the host's classes). Native libraries for the device ABI
   are extracted for its library path. The launcher activity, `Application`,
   `AppComponentFactory`, activities and services are resolved **without running static
   initializers**, and their class hierarchies are shown.
6. **Layout preview (real execution):** enumerates the app's layout resources and inflates the
   one you pick with the **app's own** `Resources`, theme and class loader. This runs the
   embedded app's View code inside the host window. Layouts that need a hosting Activity
   (fragments, AppCompat delegates) fail, and the real exception is shown.

### What is not supported
- Starting the embedded app's activities, services, receivers or providers. **Every app is
  affected**: this is the platform limit described above.
- Apps whose native libraries have no ABI the device supports, and apps with a higher minSdk.
- Anything that depends on the app's identity: signature verification, Play Integrity, Google
  Sign-In, FCM, account and sync adapters, `sharedUserId`.
- Apps protected by DRM or anti-tamper checks. Those checks are not bypassed.

### Running an app: isolated work profile (`app/.../workprofile`)
Because no public API can run another app's components *inside* this app's window, the app offers
the official way to run a separate copy of an app: an **Android work profile** that this app
manages as its profile owner. This is the same mechanism as Android Enterprise and as the
open-source apps Shelter and Island.

1. **Profile → Set up work profile.** This launches Android's own `ACTION_PROVISION_MANAGED_PROFILE`
   flow, and the user confirms on system screens. The app requests **no device-wide policies**
   (`device_admin.xml` is empty).
2. **Apps → (an app) → Run isolated copy.** The work-profile copy of this app asks the user to
   confirm, then calls `DevicePolicyManager.installExistingPackage()`. Android makes the
   already-installed app available in the profile without copying an APK. The copy has its own
   data directory and accounts, and the original is not touched.
3. The copy starts in the profile and also appears in the launcher with a briefcase badge. From the
   **Profile** tab you can **Open**, **Freeze/Unfreeze** (`setApplicationHidden`) or **Remove** it
   (the system uninstall dialog, inside the profile only).

How the two copies of this app talk to each other: the personal copy sends intents that only
Android's cross-profile forwarder (package `android`) receives, through
`addCrossProfileIntentFilter`. They reach `ProfileBridgeActivity`, which is disabled in the
personal profile and enabled only in the work profile. Adding or removing an app always shows a
confirmation dialog, so no other app can use the bridge silently.

Limits:
- Needs Android 9+ for cloning and a device that allows work profiles. Only one work profile can
  exist; if another app such as a company MDM already owns one, setup is not allowed.
- The copy opens as its own app, not inside this app's window.
- Clones are tied to the installed original's APK: if the original is uninstalled, the copy's code
  goes with it on most devices.

---

## 3. Security and transparency rules (enforced in code)
- Only the app the user selects is packaged. Nothing is downloaded or added.
- Original APKs are only opened for reading. Embedded copies are byte-identical, which hashes
  check at extraction, before embedding, after signing and on every host launch.
- The host package name must differ from the original (`HostApkAssembler` refuses otherwise), so
  installing a host can never replace or update the original app.
- No code is injected into embedded apps, and no hidden APIs or reflection on framework internals
  are used.
- Every build writes a record listing the manifest changes, embedded hashes, signer fingerprint and
  verification results.

---

## 4. Project layout

```
apk-virtual-container/
├── container-format/   Pure Kotlin. container.json model, SHA-256 helpers, binary-XML (AXML) reader/writer
├── packager/           Pure Kotlin. ManifestRewriter, HostApkAssembler (assemble/sign/verify), SigningIdentity
├── engine/             Android library, no AndroidX. ArchiveInspector, ManifestFacts, CompatibilityAnalyzer,
│                       VirtualCodeLoader, EmbeddedContext/ResourceIndex/LayoutRenderer
├── runtime/            Android app: the stub every host APK is made from (framework Views only)
├── app/                Android app: the packager UI (Compose + Material 3)
└── dist/app-debug.apk  Prebuilt debug APK
```

`:app` embeds the `:runtime` release APK (unsigned) as the asset `runtime-stub.apk` through a
Gradle task registered with the Android Gradle Plugin's variant API.

### Build

Requirements: JDK 17+ (21 tested) and Android SDK platform 36 with build-tools 35+.

```bash
cd apk-virtual-container
./gradlew :app:assembleDebug           # → app/build/outputs/apk/debug/app-debug.apk
./gradlew :container-format:test :packager:test :engine:testDebugUnitTest
```

Or open the `apk-virtual-container` folder in Android Studio.

Toolchain: AGP 8.13.2, Gradle 8.14.3, Kotlin 2.2.21, compileSdk 36, targetSdk 35, minSdk 26.

---

## 5. Verification status: what has actually been tested

**Done in the build environment (no Android device or emulator was available; the build machine
has no hardware virtualization):**
- All modules compile. `:app:assembleDebug` produces the APK in `dist/`.
- Android Lint: 0 errors in `:app`, `:runtime` and `:engine`.
- 12 JVM unit tests pass. They include end-to-end builds of host APKs from the **real runtime
  stub**, with the **real app APK (multi-dex, 23 MB)** and a split as embedded inputs.
- The generated host APKs were checked with Google's SDK tools:
  - `apksigner verify`: *Verifies* (v2 + v3)
  - `zipalign -c -P 16 4`: *Verification successful*
  - `aapt2 dump badging`: shows the new package name and label
- Manifest rewriting was tested against the real app manifest: the package attribute, provider
  authorities (`…files`, `…androidx-startup`) and `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` were
  renamed, while class names were preserved.
- Tampering tests: an input changed after extraction is rejected, and the original package name is
  refused as the host package name.

**Not yet tested (needs a real device):**
- The on-device UI flows: listing apps, extracting, building, exporting and installing.
- Work-profile setup, cloning and launching. OEM provisioning screens differ, and some devices
  (e.g. Xiaomi/MIUI) restrict work profiles.
- The runtime stub on a device: staging, `getResourcesForApplication`, `DexClassLoader` and
  layout inflation. The code uses only documented APIs, but its behaviour across Android versions
  and OEM builds has not been observed.

Suggested device test:
1. `adb install dist/app-debug.apk`.
2. Pick an app and build it.
3. On the result screen, tap **Install** and then **Open host**.
4. Check the runtime pipeline, the findings and the layout preview.
5. Use **Copy runtime report** and the **Logs** tab to capture problems.

---

## 6. Known limitations of this implementation
- Builds run in a ViewModel coroutine. Leaving the app for a long time during a very large build
  can let the system kill the process; the build must then be restarted.
- Resource enumeration for the layout preview probes resource IDs through the public `Resources`
  name lookup. Apps with very sparse resource tables may show an incomplete list.
- The stub depends on AGP *not* shortening resource paths (`android.enableResourceOptimizations=false`
  in `gradle.properties`; AGP marks this property as deprecated). A unit test fails if the icon
  path is ever renamed.
