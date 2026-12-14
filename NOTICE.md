# NOTICE

**Sparck** — third-party software notices and license audit.

- Project license: **Apache License 2.0** — see [`LICENSE`](./LICENSE)
- Last reviewed: **2026-09-18**
- Scope: every direct dependency declared in `app/build.gradle`, the
  `third_party/llama.cpp` git submodule, and the embedded Python runtime.
- Method: license identifiers were taken from each artifact's Maven POM
  (`<licenses>` block) in the Gradle cache. For components that do not declare a
  license in their POM, the upstream `LICENSE` file was read instead. Sources are
  listed in [Appendix A](#appendix-a--reproducing-this-audit).

---

## 1. Runtime dependencies (shipped in the release APK)

| Dependency | Version | License |
|---|---|---|
| `androidx.core:core-ktx` | 1.12.0 | Apache-2.0 |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.6.2 | Apache-2.0 |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.6.2 | Apache-2.0 |
| `androidx.lifecycle:lifecycle-process` | 2.6.2 | Apache-2.0 |
| `androidx.activity:activity-compose` | 1.8.0 | Apache-2.0 |
| `androidx.compose.ui:ui` | 1.5.0 | Apache-2.0 |
| `androidx.compose.ui:ui-tooling-preview` | 1.5.0 | Apache-2.0 |
| `androidx.compose.material:material-ripple` | 1.5.0 | Apache-2.0 |
| `androidx.compose.material3:material3` | 1.1.2 | Apache-2.0 |
| `androidx.compose.material:material-icons-extended` | 1.5.4 | Apache-2.0 |
| `androidx.navigation:navigation-compose` | 2.7.5 | Apache-2.0 |
| `androidx.room:room-runtime` | 2.6.1 | Apache-2.0 |
| `androidx.room:room-ktx` | 2.6.1 | Apache-2.0 |
| `androidx.work:work-runtime-ktx` | 2.9.0 | Apache-2.0 |
| `com.squareup.okhttp3:okhttp` (incl. `okio`) | 4.12.0 | Apache-2.0 |
| `com.google.code.gson:gson` | 2.10.1 | Apache-2.0 |
| `org.jsoup:jsoup` | 1.16.1 | MIT |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.3 | Apache-2.0 |
| `org.tukaani:xz` | 1.9 | Public Domain |
| `org.apache.pdfbox:pdfbox` (incl. `fontbox`) | 2.0.31 | Apache-2.0 |
| `org.apache.poi:poi` | 5.2.5 | Apache-2.0 |
| `org.apache.poi:poi-ooxml` | 5.2.5 | Apache-2.0 |
| `org.apache.poi:poi-scratchpad` | 5.2.5 | Apache-2.0 |
| `com.google.mlkit:text-recognition` | 16.0.0 | **ML Kit Terms of Service** (proprietary — <https://developers.google.com/ml-kit/terms>) |
| `com.google.mlkit:text-recognition-chinese` | 16.0.0 | **ML Kit Terms of Service** (proprietary) |
| `com.google.android.gms:play-services-tasks` | 18.1.0 | **Android Software Development Kit License** (proprietary — <https://developer.android.com/studio/terms>) |

> `org.tukaani:xz` is used to decompress the bundled inference engine
> (`assets/engine/<abi>/*.xz` → `filesDir/engine/<abi>/`).
> Google ML Kit and Google Play services are distributed under Google's own
> proprietary terms, not an open-source license; their terms apply to any
> redistribution of this application.

## 2. Native engine and submodules (shipped in the release APK)

| Component | Version / pin | License |
|---|---|---|
| [llama.cpp](https://github.com/ggml-org/llama.cpp) | submodule `third_party/llama.cpp`, commit `311d4211bf1611ff7ca6b67035a4a07c79766efc` (tag `b10889`) | **MIT** — `Copyright (c) 2023-2026 The ggml authors` |

llama.cpp is compiled by `app/src/main/cpp/CMakeLists.txt` into `libllama` /
`libggml*` plus the project's own JNI library `libllamajni`. The resulting shared
objects are shipped inside the APK as LZMA2-compressed assets and extracted to the
app's private storage on first use. The MIT copyright notice and permission notice
must be retained with the binary; the full text is in
`third_party/llama.cpp/LICENSE`.

## 3. Embedded runtimes (shipped in the release APK)

| Component | Version | License |
|---|---|---|
| [Chaquopy](https://chaquo.com/chaquopy/) (`com.chaquo.python:gradle`, `…:target`, `…runtime:bootstrap`) | 15.0.1 / 3.11.6-0 | **MIT** — `Copyright (c) 2017-2025 Chaquo Ltd and contributors` |
| CPython (Python interpreter embedded by Chaquopy) | 3.11.6 | **PSF License** (Python Software Foundation License Version 2) — <https://docs.python.org/3/license.html> |

## 4. Build-time-only dependencies (not distributed)

| Dependency | Version | License |
|---|---|---|
| `com.android.tools.build:gradle` (Android Gradle Plugin) | 8.1.0 | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin` | 1.9.0 | Apache-2.0 |
| `androidx.room:room-compiler` (kapt annotation processor) | 2.6.1 | Apache-2.0 (POM also lists a BSD licence) |
| `androidx.compose.ui:ui-tooling` (debug builds only) | 1.5.0 | Apache-2.0 |
| `androidx.compose.ui:ui-test-manifest` (debug builds only) | 1.5.0 | Apache-2.0 |

## 5. Test-only dependencies (not distributed)

| Dependency | Version | License |
|---|---|---|
| `junit:junit` | 4.13.2 | **Eclipse Public License 1.0** (weak copyleft; test scope only) |
| `org.mockito:mockito-core` | 5.11.0 | MIT |
| `org.mockito.kotlin:mockito-kotlin` | 5.2.1 | MIT |
| `androidx.arch.core:core-testing` | 2.2.0 | Apache-2.0 |
| `androidx.room:room-testing` | 2.6.1 | Apache-2.0 |
| `org.json:json` | 20231013 | **The JSON License** (includes the "shall be used for Good, not Evil" clause; not OSI-approved) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.7.3 | Apache-2.0 |

These artifacts are used only when compiling and running the unit test suite; they
are not packaged into any distributed APK.

## 6. Design references (no source reuse)

| Project | License | Relationship |
|---|---|---|
| [PocketPal AI](https://github.com/a-ghorbani/pocketpal-ai) | **MIT** — `Copyright (c) 2024 Asghar Ghorbani` | Served as a design reference for local-model resource management: memory estimation, free-space checks, and automatic model unload when the app goes to the background. As of this review no PocketPal source code has been copied into this repository; the repository-wide search for `pocketpal` matches only an ignored planning document under `.trae/`. Should code ever be ported, the MIT notice above applies. |
| `com.github.sealedtx:java-youtube-downloader` (Unlicense) | Unlicense | Used by earlier versions for video parsing; it is no longer a dependency — video parsing is now implemented in-house (`YouTubeInnerTube.kt`). No attribution obligation attaches to Unlicense code. |

## 7. Compliance summary

1. All third-party components shipped in the release APK are licensed under
   permissive terms (Apache-2.0, MIT, PSF, Public Domain), **except Google ML Kit
   (two artifacts) and `play-services-tasks`**, which are governed by Google's
   proprietary terms and are listed above with links to those terms.
2. Attribution obligations for llama.cpp (MIT), Chaquopy (MIT) and CPython (PSF)
   are recorded in sections 2 and 3. Consider surfacing these notices in the app's
   **About** screen so they reach users who only receive the APK.
3. Test-only dependencies include one weak-copyleft component (`junit:junit`,
   EPL-1.0) and one non-OSI license (`org.json:json`, JSON License). Neither is
   distributed in the APK, so neither affects the license of the distributed
   application. Replacing `org.json` in the test suite is recommended.
4. The project itself is licensed under Apache-2.0, which is compatible with all
   permissive components listed above.
5. Apache-2.0 components are used under the terms of the Apache License 2.0. Where
   an upstream project ships its own `NOTICE` file, that notice is preserved in the
   respective artifact.

## 8. Transitive dependencies

The following transitive dependencies were reviewed (2026-08-18) and are under
permissive licenses (Apache-2.0 / MIT / BSD):
`okio`, `fontbox`, `commons-codec`, `commons-collections4`, `commons-compress`,
`commons-io`, `commons-math3`, `commons-logging`, `xmlbeans`, `SparseBitSet`,
`curvesapi`, `log4j-api`, `kotlin-stdlib`, `kotlinx-coroutines-core`.

For a release build, running a full transitive scan with the Gradle
`licenseReport` plugin is recommended in place of this hand-maintained list.

---

## Appendix A — Reproducing this audit

```powershell
# 1) License identifiers declared by each dependency (Maven POM <licenses> block)
#    Parse the coordinates in app/build.gradle, then read the corresponding POM from
#    %USERPROFILE%\.gradle\caches\modules-2\files-2.1\<group>\<artifact>\<version>\*.pom

# 2) Submodule pin and license
git -C third_party\llama.cpp rev-parse HEAD      # 311d4211bf1611ff7ca6b67035a4a07c79766efc
git -C third_party\llama.cpp describe --tags     # b10889
Get-Content third_party\llama.cpp\LICENSE -TotalCount 3

# 3) Components without a POM license declaration, read from upstream
curl https://raw.githubusercontent.com/apache/pdfbox/2.0.31/LICENSE.txt
curl https://raw.githubusercontent.com/chaquo/chaquopy/master/LICENSE.txt
curl https://raw.githubusercontent.com/python/cpython/3.11/LICENSE
curl https://raw.githubusercontent.com/a-ghorbani/pocketpal-ai/main/LICENSE
```

---

## Appendix B — Feature phases and dependency changes

Updated whenever a feature phase adds, removes, or replaces a third-party component.
A phase that only uses platform APIs or already-listed dependencies records **none**.

| Phase | Feature | Dependency change | License impact | Status |
|---|---|---|---|---|
| **P1** | Expiry tracker (OCR → save → reminders) | **None** — ML Kit OCR, Room and WorkManager were already present | none | **shipped 2026-12-13** |
| P2 | AES-256 at-rest and backup encryption | None — `javax.crypto` + Android Keystore; PBKDF2 only for the backup passphrase | none | **shipped 2026-12-13** (P2a encrypted `.spbk` backups; P2b Keystore at-rest encryption for tokens, WebDAV password and API keys) |
| P3 | Append-only notes and Novels | None — Compose + Room | none | **shipped 2026-12-13** (bookshelf, chapter editor with undo/redo and image insert, append-only notebook) |
| P4 | Video → audio / GIF, image compression | **None** — platform `MediaExtractor`/`MediaMuxer`/`MediaMetadataRetriever` + in-house GIF89a encoder; output is M4A/AAC (no MP3 encoder ships with Android, so LAME was not added) | none | **shipped 2026-12-13** |
| P5 | Text → Markdown | None — reuses PDFBox / POI already listed in section 1 | none | **shipped 2026-12-13** (OCR, PDF, DOCX and pasted text to Markdown) |
| P6 | LAN transfer with pairing code | **None** — pure TCP sockets + PBKDF2/AES-GCM from `javax.crypto`; web download uses a **runtime-generated self-signed X.509 certificate** (hand-built DER, no BouncyCastle) and browser WebCrypto; QR/zxing was not added | none | **shipped 2026-12-13** (pairing-code transfer + NFC tag pairing + browser HTTPS download; mDNS/QR and Bluetooth deliberately out of scope) |
| P7 | Security monitoring (device admin, ADB-guided) | **None** — `UsageStatsManager`, `NetworkStatsManager`, `PackageManager`, `DevicePolicyManager` are platform APIs | none | **shipped 2026-12-13** |
| P8 | Expiry/warranty extension (purchase date, warranty months, category, home-screen widget, notification deep link) | **None** — platform `AppWidgetProvider`/`RemoteViews`; no new dependency | none | **shipped 2026-12-13** |

**Rule**: a phase does not ship until its row is complete (component, version, license and
the resulting NOTICE obligation). Any new dependency must also be verified to actually
resolve and run (compiled into the APK and exercised by a test or a manual check) before
the row is marked shipped.
