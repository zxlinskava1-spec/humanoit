# Humanoit Native

Standalone native Android app (Java + OpenGL ES 3.0). It has no WebView, no Capacitor, no Unity
mesh, no PrivateAssets dependency and no network permission. Every bone, inverse bind matrix,
weight, proxy capsule and skin mesh is generated in code at boot.

## Build and checks

```bash
node tools/checks.mjs --core-only   # workflow lint, source audit, Java core self-tests
gradle assembleRelease              # release APK (Gradle 8.11.1, JDK 17/21, Android SDK 35)
node tools/checks.mjs               # full checks, including APK manifest/signature/WebView scan
```

The release APK path is exactly `app/build/outputs/apk/release/app-release.apk`.
`tools/build_apk.sh` is a local helper for the VM toolchain in `/tmp/tools`.

## Invariants and where they live

| Area | Files |
| --- | --- |
| Generated skeleton, IBM, twist/roll chains, proxies, mesh | `anatomy/SkeletonGenerator.java`, `anatomy/Skeleton.java`, `anatomy/MeshData.java`, `anatomy/Pose.java` |
| Separate data modules | `data/OsteologyData.java` (limits, radii, masses, `g=9.81`, friction), `data/MyologyData.java` (origins, insertions, fiber directions, fascia), `data/PresetData.java` (dimorphism ratios) |
| Solve order (a)-(f) | `physics/SolvePipeline.java` |
| (a) stance/IK | `physics/IkStanceSolver.java` |
| (b) swing-twist, cone/hinge clamps, spine/roll | `physics/JointClampSolver.java` |
| (c) muscle flex/bulge | `physics/MuscleFlexModel.java` |
| (d) collision separation + friction | `physics/CollisionSolver.java`, `physics/SkinLayerModel.java` |
| (e) layered skin response | `physics/SkinLayerModel.java` |
| (f) GPU dual-quaternion skinning | `physics/DualQuaternionSkinner.java`, `render/BodyRenderer.java` (GLSL `uReal[48]`/`uDual[48]`) |
| Tier/DPR/post-FX/drag/settle | `core/TierGovernor.java` |
| Texture caps + melanin/haemoglobin cache | `core/SkinBakeCache.java` |
| Defaults and saved preferences | `core/SoftTissueSettings.java`, `MainActivity.java` |
| UI controls | `MainActivity.java`: `Style > Scene > Soft tissue` switch/slider (0-100%), Body profile spinner, Smooth Orbit / Hero Settle toggle |
| Release workflow | `.github/workflows/android-release.yml` |
| Checks | `tools/checks.mjs`, `tools/NativeCoreSelfTest.java` |

## Fresh install defaults

Soft tissue is `true`, softness is `65%`, body profile is `neutral`, settle mode is `Hero Settle`.
Saved values are loaded only for keys that exist in SharedPreferences; explicit `false` or `0`
values are preserved across restarts.

## Release workflow

`.github/workflows/android-release.yml` uses `permissions: contents: write`,
`actions/checkout@v7`, `actions/setup-java@v6` (Temurin JDK 21) and `assembleRelease`.
Optional keystore secrets: `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`. Without them the build uses the standard debug key so the output name stays
deterministic.

The workflow finds exactly one `*.apk` at `app/build/outputs/apk/release/`, fails if missing or
ambiguous, validates `$TAG` from input, `refs/tags/*`, or `v0.1.0-android-${GITHUB_RUN_NUMBER}`,
stages a draft release if missing, then runs `gh release upload "$TAG" "$APK_PATH" --clobber`.
It verifies the asset through `gh release view "$TAG" --json assets` with its SHA-256 digest.
There is no `actions/upload-artifact`, no `exit 0` skip guard and no step-level `if` skip.

## Audit notes and remaining realism gaps

No bone, weight or proxy asset is missing for boot because all are generated. Realistic scanned
detail is limited by the absence of private production assets:

- No production skeleton or rig (`PrivateAssets` rig, IK targets, joint limit curves) is present.
  Bone lengths, proportions, masses and ROM limits come from generated tables.
- No scanned/private body mesh, skin weights or morph targets are present. The render mesh is a
  code-generated capsule/sphere proxy body with procedural weights (not a scanned human mesh).
- No private texture maps are present. Melanin/haemoglobin maps are procedural, size-capped and
  baked only on change; albedo/normal/SSS detail is not scanned art.
- No private animation clips, collision meshes or SDF volumes are present. Collision uses
  generated bone-paired capsules with a 2 mm bias, not production SDFs.
- The APK was built with the debug signing key locally because release secrets are not available.
  No GitHub repo/release was created from this VM because it has no GitHub credentials.
