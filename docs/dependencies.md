# Latchpin native dependency review

Original application code is [GPL-3.0-only](../LICENSE). The project owner confirms ownership of the Pulse clasp artwork. The Latchpin logo, outlined wordmark, launcher artwork and project icons are also licensed under [GPL-3.0-only](../LICENSE). No trademark rights are granted. Dependencies and fonts retain their respective terms. See [bundled notices](../app/src/main/assets/licenses/) or Settings → Privacy policy → Open-source licenses.

## RC1 provenance review

Reviewed [v1.0.0-rc1](https://github.com/latchpin/latchpin-android/tree/v1.0.0-rc1), build 16. The signed APK checked locally had SHA-256 `96f493b7e85913d0a76e8010d2f358af91769171c4e27cdf495ab153f78ba5b1`.

* [Runtime inventory](rc1-runtime.csv) lists all 60 AARs and 17 JARs resolved offline for `releaseRuntimeClasspath`, their local SHA-256 digests and Maven license declarations. This excludes platforms without artifacts, build plugins and test dependencies. It describes build inputs. Shrinking and packaging can remove code.
* The two Google artifacts inherit Apache-2.0 from `auto-parent:7` via `auto-value-parent:1.6.3` and `guava-parent:26.0-android`. SQLCipher gives a license URL. CameraX lists both Apache and BSD. No proprietary runtime SDK was identified.
* All 24 shared objects in the signed APK matched their AAR entries byte for byte across the five native inputs below. The five archive hashes matched this inventory. All seven license assets matched the tagged source. These checks establish local lineage only.
* **Attribution correction after RC1.** The [CameraX 1.5.3 POM](https://dl.google.com/dl/android/maven2/androidx/camera/camera-core/1.5.3/camera-core-1.5.3.pom) identifies libyuv. The [image processing build](https://github.com/androidx/androidx/blob/androidx-main/camera/camera-core/src/main/cpp/CMakeLists.txt) links it. The [BSD notice](https://chromium.googlesource.com/libyuv/libyuv/+/refs/heads/main/LICENSE) was missing from RC1's license assets. The full text is now in Native-notices.txt for subsequent builds. CI checks the copyright line. Supply the notice alongside any further RC1 distribution. The published binary remains unchanged.

### Artwork and fonts

Compared the supplied Latchpin Pulse clasp kit as data. The repository's 512 px PNG matches the kit's store icon exactly. All 16 supplied drawable vectors match the kit's path geometry, including the notification mark and wordmark. The additional overflow icon is three squares defined in XML. Adaptive icon wrappers reference the project vectors. The kit contained no standalone art license. The ownership confirmation and grant above cover the project artwork.

The five bundled Latin-subset TTFs matched the kit except for font modification timestamps and associated checksum fields. All five matched the signed APK exactly. Both copyright and [SIL OFL 1.1](https://openfontlicense.org/open-font-license-official-text/) files match the kit and ship offline. Neither supplied copyright header specifies a reserved font name. Keep the fonts under OFL. The original subsetting recipe was unavailable.

## Build inputs

Review with `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`. App dependencies resolve from Google Maven and Maven Central. The runtime graph includes AndroidX (Compose, CameraX, lifecycle, Room and SQLite), Kotlin, kotlinx, annotations, Guava interfaces, Matrix, JNA and SQLCipher. No commercial SQLCipher dependency or license server is required. See [Apache's GPLv3 compatibility statement](https://www.apache.org/licenses/GPL-compatibility.html).

Native dependency inventory below records the local AAR SHA-256 values for comparison. These are observations from a development build, not an independent verification of upstream binaries.

* `net.zetetic:sqlcipher-android:4.22.0` — [Android sources](https://github.com/sqlcipher/sqlcipher-android/tree/v4.22.0) at 3645fc3dd799365fffa611a16132887f479a0631 and [SQLCipher Community](https://github.com/sqlcipher/sqlcipher/tree/v4.22.0). Retain both BSD-style [notices](https://www.zetetic.net/sqlcipher/license/). AAR `a3e7a7b853436fb00114b27e3e61724b1fe8dc67a03cdc24f62047d235839615`.
* `org.matrix.rustcomponents:crypto-android:26.12.17` — [Kotlin bindings](https://github.com/matrix-org/matrix-rust-components-kotlin/tree/crypto-v26.12.17) at 8c5d81f9e68fe552b3d4fe995af5569d7c0debf3 reference this [Rust SDK revision](https://github.com/matrix-org/matrix-rust-sdk/tree/997dd25af8db25ae7464a55f9bef20052bfb8185). Apache-2.0. AAR `2ea9266faf0903113542ad418860ad3011b240bfff2ff25a9782fe534523b252`.
* `net.java.dev.jna:jna:5.18.1` — [JNA](https://github.com/java-native-access/jna/tree/5.18.1) offers Apache-2.0 or LGPL. Use Apache-2.0 here. AAR `7f053e3ec99e14dd71259c82c1c8a02738d64a13c31226b2acc170f3060951e0`.
* Space Grotesk and JetBrains Mono retain their SIL Open Font License texts. See the artwork grant above.

## RC1 native library inventory

The universal APK contains six shared libraries for each of arm64-v8a, armeabi-v7a, x86 and x86_64. The unsigned APK check rejects missing or unexpected libraries. The build excludes JNA’s obsolete armeabi, mips and mips64 directories. The AAR hashes below identify the additional AndroidX inputs.

| Maven artifact | Packaged library | AAR SHA-256 |
| --- | --- | --- |
| `androidx.camera:camera-core:1.5.3` | `libimage_processing_util_jni.so`, `libsurface_util_jni.so` | `54e3d6dc7e19546e782bf8677f1fbc315633dc0205127c5ea00c41e1fc4c88dd` |
| `androidx.graphics:graphics-path:1.0.1` | `libandroidx.graphics.path.so` | `8ca4032b6d79b351f0b59ad4b580eddbb9423e1652f7c958830687f1eee2ec03` |

SQLCipher supplies `libsqlcipher.so`, Matrix Rust supplies `libmatrix_sdk_crypto_ffi.so` and JNA supplies `libjnidispatch.so`. See the coordinates and hashes above. Matching packaged bytes to Maven artifacts establishes the binary inputs. Independent builds from native sources, transitive licensing review and F-Droid verification remain open.

## Before F-Droid submission

No incompatible license was identified in the resolved runtime declarations. Check the [inclusion policy](https://f-droid.org/docs/Inclusion_Policy/), repeat the F-Droid scans and independent clean build from the public tag. Review embedded Rust, crypto, AndroidX and other native components for additional attribution or source requirements. Preserve corresponding source for distributed versions. Validate repository tooling and any applicable service disclosures. A successful local unsigned build does not establish F-Droid acceptance or reproducibility. Keep production signing keys out of CI.

## 0.9.1 native notices and local checks

[Native notices](../app/src/main/assets/licenses/Native-notices.txt) include the [SQLCipher LibTomCrypt submodule](https://github.com/sqlcipher/libtomcrypt/tree/476a9579ae94f32b9ea9e2747bfb04b302370259), [JNA and libffi](https://github.com/java-native-access/jna/tree/5.18.1/native/libffi), and a conservative list from the [Matrix Rust SDK Cargo.lock](https://github.com/matrix-org/matrix-rust-sdk/blob/997dd25af8db25ae7464a55f9bef20052bfb8185/Cargo.lock). Starting at matrix-sdk-crypto-ffi, 432 package nodes were reachable, including workspace packages, two Git dependencies and 419 registry packages. The latter archives were checked against the lockfile checksums. No package build scripts were run. The inventory can include unused platform, development and optional dependencies.

Identical license texts are grouped. Root license files missing in published crates were supplemented with shared MPL or Apache text where applicable and upstream MIT notices from [Ruma](https://github.com/ruma/ruma/tree/cc0bdeae8043f07d8c2232a4e8a3d6030f3255e1), [decancer](https://github.com/null8626/decancer/tree/46af8e3538b1ac28110278c47abd6be443fa85d0) and [Valuable](https://github.com/tokio-rs/valuable/tree/v0.1.0). The two pinned Git dependencies are [async-compat](https://github.com/element-hq/async-compat/tree/5a27c8b290f1f1dcfc0c4ec22c464e38528aa591) and [const_panic](https://github.com/jplatte/const_panic/tree/e0b317a9a7bde2d48a7d15b6a60d70e4a41d3b5f).

F-Droid Server 2.4.6 was run on a disposable source copy and the unsigned APK. Its source scanner removes the Gradle wrapper in the disposable copy. Use the matching external Gradle 9.4.1 there. A clean rebuild used the same host and cached Maven artifacts. Exact Rust feature resolution and nested or vendored attribution remain open. Independent native rebuilds would increase confidence. The inclusion policy allows qualifying FLOSS prebuilts from trusted repositories. Confirm acceptance with F-Droid and test an independent infrastructure build.
