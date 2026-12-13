# Device verification

## Prepare the fixture

From the project root, make a temporary Git repo containing the deliberately failing fixture.

```sh
fixture_dir=$(mktemp -d)
cp fixtures/slug/*.py "$fixture_dir/"
git -C "$fixture_dir" init
git -C "$fixture_dir" add slug.py test_slug.py
git -C "$fixture_dir" -c user.name=Fixture -c user.email=fixture@example.invalid commit -m "Add slug fixture"
git -C "$fixture_dir" archive --format=zip -o "$fixture_dir/repo.zip" HEAD
(cd "$fixture_dir" && python3 -m unittest -v)
adb push "$fixture_dir/repo.zip" /sdcard/Download/
```

Before applying a patch, the whitespace test must fail and the lowercase test must pass.

## Verify on the Pixel

1. Prepare the Pixel and install the candidate APK and model using the README. Enable airplane mode and verify Wi-Fi stays off. USB ADB can remain connected.
2. Run **Test TPU and tools**. Record whether the device selected native or JSON tools. Check runtime logs for the Google Tensor dispatch path. The app deliberately selects the NPU backend without an app-level CPU/GPU fallback.
3. Import `repo.zip`. Enter the task below and record the time to first model output and total run time shown in the app. Total time starts when the request is submitted and includes model initialization and all turns.

   > Fix the failing slug test by changing only the implementation. The input has leading spaces, then Hello, then a tab and multiple spaces, then WORLD and trailing spaces. The failing assertion expects exactly hello-world. Preserve lowercase behavior.

4. Export the reviewed patch. Copy it to the fixture directory and run `git apply --check change.patch`, `git apply change.patch`, and `python3 -m unittest -v`. Both tests must pass. Use a fresh checkout at the same commit and a fresh app session for each of three runs.
5. Record the Pixel OS build, app tag, model revision, runtime versions, timings, patch applicability, and test outcome. For release acceptance, use the signed release APK intended for GitHub.

## Results

The debug APK built successfully, and all eight core tests passed, including `git apply --check` and both Python tests after applying the reference patch. The APK contained the arm64 Google Tensor dispatch library and installed on a Pixel 10 Pro XL running Android build `CP3A.261005.005`. The app imported the two-file Git snapshot through the Android file picker.

The model bundle at revision `0cf3bf1bda4b23e529296ca85ea8ba97807e027c` passed its published SHA-256 check. LiteRT-LM 0.12.0 failed to initialize the bundle. With LiteRT-LM 0.20.1 and LiteRT 2.4.2, the TPU probe generated text, completed a native tool-call round trip, and logged dispatch delegation for prefill and decode.

The initial prompt omitted the expected result. Early attempts asked for a file path or submitted an incorrect edit. The verification prompt above includes the failing assertion. Successful runs used airplane mode with Wi-Fi off and a fresh app process. Each exported patch was checked against fixture commit `d02f6ac17f3492948043a6137a1ff5201327e1ef`.

The verified debug APK has SHA-256 `3a82488b9c767451371fade7f48b75315a7ec032c9b2b839e9d6c5a5700843d5`. Signed release verification remains pending.

| Build | Device | Model / runtime | Tool mode | First output | Total | Applies | Tests |
|---|---|---|---|---|---|---|---|
| Initial debug attempt | Pixel 10 Pro XL | Gemma 4 E2B Tensor G5 / LiteRT-LM 0.20.1 | Native | 2.80 s | 6.23 s | — | — |
| Debug run 1 | Pixel 10 Pro XL | Gemma 4 E2B Tensor G5 / LiteRT-LM 0.20.1 | Native | 3.01 s | 8.80 s | Yes | 2/2 |
| Debug run 2 | Pixel 10 Pro XL | Gemma 4 E2B Tensor G5 / LiteRT-LM 0.20.1 | Native | 3.10 s | 8.89 s | Yes | 2/2 |
| Debug run 3 | Pixel 10 Pro XL | Gemma 4 E2B Tensor G5 / LiteRT-LM 0.20.1 | Native | 2.88 s | 8.64 s | Yes | 2/2 |
