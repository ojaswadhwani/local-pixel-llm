# Development and release

## Architecture

The Android module owns the file picker, app-private imports, inference lifecycle, and diff review. It explicitly requests the NPU backend and uses the vendor dispatch libraries from the Google Maven dependencies. A tool round-trip probes the model template before the agent is enabled. When native tool calling fails the probe, the app tries the same protocol using validated JSON.

The Kotlin JVM core owns ZIP validation, source search, exact replacement validation, and unified diff generation. The model can request search, bounded line reads, and one replacement. The core enforces the eight-call limit. A valid proposal ends the run. The model never generates a raw patch for direct application.

Model inference and file operations run off the Android main thread. The cancel button calls LiteRT-LM cancellation during active generation through coroutine cancellation. Imported files are staged and replaced only after validation. The app retains the imported model and snapshot across restarts. A new app process reruns the TPU probe before accepting tasks.

Product decisions and operating constraints belong in this guide or the README in the same change as the behavior they describe. Put reproducible device evidence in the verification log. Keep any screenshots, logs, and fixtures used in public release notes free of private project data.

## Tests and CI

Run `./gradlew :core:test :app:assembleDebug`. The core tests use temporary archives, a scripted model, and real `git apply` against generated patches. GitHub Actions runs the same commands and makes the debug APK available as a workflow artifact. Hardware verification uses the procedure in the [verification log](verification.md).

## GitHub prerelease

1. Confirm the target GitHub owner, repository, and visibility. Push the tested source and require a passing workflow before release.
2. Build with `./gradlew :app:assembleRelease`. Sign the release APK using a stable Android app signing key held outside the checkout. The debug build has a separate application ID so both variants can be installed.
3. Use Android SDK Build Tools to check the artifact with `apksigner verify --verbose --print-certs local-pixel-llm-v0.1.0.apk`. Generate `local-pixel-llm-v0.1.0.apk.sha256` using `sha256sum`. Sideload that exact signed APK and complete the Pixel verification procedure.
4. Tag the tested commit `v0.1.0`. Create a GitHub prerelease with the signed APK, checksum, known limitations, and device results. Link to the official model. Keep the signing key and model weights outside GitHub.

[Android signing](https://developer.android.com/studio/publish/app-signing) · [GitHub releases](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)
