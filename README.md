# Local Pixel Coding Agent

An offline Kotlin coding agent for the Pixel 10 Pro XL. Import a committed Git snapshot, describe a small fix, review the generated diff, and export a patch. Gemma 4 E2B runs through LiteRT-LM on the Tensor G5 TPU. Repo data stays in the app on the phone during inference.

## Build and install

Requirements are JDK 21, Android SDK Platform 36, Build Tools 35.0.0, Android Platform Tools, and Git. Connect the unlocked Pixel when the APK and model are ready. Enable USB debugging and authorize the workstation.

```sh
./gradlew :core:test :app:assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat`. Download the [Gemma 4 E2B Tensor G5 bundle](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/blob/main/gemma-4-E2B-it_Google_Tensor_G5.litertlm) (about 3.21 GB). Copy it to the phone, leaving room for another copy in app-private storage.

```sh
adb push gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
```

Open the app, choose **Import Gemma model**, and select that file. Tap **Test TPU and tools**. This runs a real generation and tool-result round trip. The repo agent becomes available after the test passes and a repo is imported.

## Run against a repo

1. From the workstation checkout, export a commit with `git archive --format=zip -o repo.zip HEAD`. Transfer the ZIP to the Pixel and choose **Import Git snapshot**. The snapshot contains committed files.
2. Enter a focused task or paste test output, then tap **Propose patch**. Review the diff and its base commit, then choose **Export patch**.
3. Transfer the patch to the workstation. With a clean checkout at the displayed commit, run `git apply --check change.patch`, then `git apply change.patch` and the repo’s normal test command.

The first version handles one replacement in one existing UTF-8 file with LF line endings. It imports ZIPs up to 32 MiB compressed and 64 MiB declared uncompressed, with up to 4,000 entries. Text files larger than 256 KiB are skipped. Patch export accepts ASCII paths. The app works from the imported snapshot and has no shell, remote Git connection, or Android internet permission.

See [development and release](docs/development.md) and [device verification](docs/verification.md). App code is [Apache 2.0](LICENSE). Gemma weights are distributed by the model publisher under the terms on its model page.

## Author

[ojaswadhwani](https://github.com/ojaswadhwani)

## Status

The debug build generated an offline patch on the Pixel 10 Pro XL that applied and passed both fixture tests. Signed release verification and the first GitHub prerelease are pending. See the [verification log](docs/verification.md) for timings and test conditions.
