# apksim: app SIGSEGV handlers pre-empt ART's implicit null checks

ART does not test for null before a field read, array length or virtual call. It lets the access
fault and its SIGSEGV handler turns the fault into a `NullPointerException`. On a device,
`libsigchain` intercepts `sigaction`, so ART's handler always runs before any handler an app's
native code installs (crash reporters such as Crashlytics NDK, Sentry Native, Breakpad).

Under apksim, an app's native `sigaction` goes through the bionic shim (`libc_impl.dylib`), which
calls libSystem's `sigaction` directly (`nm -m` shows `_sigaction (from libSystem)`), skipping
`libsigchain.dylib`. The app's handler replaces ART's at the front, so every implicit null check
reaches the app's handler first. A crash reporter treats that fault as a crash and kills the
process, even though the Java code catches the NPE.

## The app

One activity. It optionally installs a native SIGSEGV handler, then loops 200,000 times over code
that throws and catches a `NullPointerException`.

Launch extras:

| Extra | Default | Meaning |
|---|---|---|
| `install_handler` | `true` | Install the native SIGSEGV handler before the loop |
| `chain` | `false` | Handler calls the previous handler directly instead of treating the fault as fatal |
| `mode` | `channel` | `channel`: `NotificationChannel.setVibrationPattern(null)`, which catches an NPE from `VibrationEffect.createWaveform(null, -1)` internally (androidx `NotificationChannelCompat` always does this when no pattern is set). `plain`: call `length()` on a null `String` inside try/catch |

## Run

```sh
./gradlew :app:assembleDebug
APK=app/build/outputs/apk/debug/app-debug.apk
alias apksim='ANDROID_CLI_APKSIM=1 android apksim --'

apksim $APK --fresh --headless --timeout 45                                  # 1. crashes
apksim $APK --fresh --headless --timeout 45 -- --es mode plain               # 2. crashes
apksim $APK --fresh --headless --timeout 45 -- --ez install_handler false    # 3. survives
apksim $APK --fresh --headless --timeout 45 -- --ez chain true               # 4. survives, handler hit per NPE
```

## Observed (android CLI apksim pack 1.1.17205650, macOS arm64)

1. Dies on the first iteration (exit 139):
   `native SIGSEGV handler reached: fault addr=0x7000000008`. That is the length field (offset 8)
   of the null `long[]` passed to `VibrationEffect.createWaveform`.
2. Dies on the first iteration: `fault addr=0x7000000000`.
3. Runs until `--timeout` (exit 124). ART handles every NPE itself.
4. Runs until `--timeout`, but the app handler is reached 200,000 times, once per caught NPE.

`installSegvHandler` also reports that the previous SIGSEGV handler was a `SA_SIGINFO` handler
(ART's), confirming the app's handler replaced it rather than being chained behind it.

## Expected

As on a device: the app's handler is never reached by implicit null checks, and all four variants
run to completion. Checked on a Samsung SM-G990E (Android 16): with the handler installed, run 1
and run 2 both complete all 200,000 iterations and the handler is reached 0 times.

## Logs

Captured from the runs above, so the result can be checked without building the app. Home
directory paths are shortened to `~`.

| Run | apksim | Device (SM-G990E, Android 16) |
|---|---|---|
| 1. `channel` | [crashes](logs/apksim-1-channel.log) | [survives](logs/device-1-channel.log) |
| 2. `plain` | [crashes](logs/apksim-2-plain.log) | [survives](logs/device-2-plain.log) |
| 3. no handler | [survives](logs/apksim-3-no-handler.log) | |
| 4. `chain` | [survives, handler hit per NPE](logs/apksim-4-chain.log) (trimmed) | |

The apksim logs are the full console output of each run. The device logs are logcat filtered to
`SigRepro` and the crash tags (`AndroidRuntime`, `DEBUG`, `libc`), which stay empty.

## Real-world impact

Any app shipping Crashlytics NDK crashes at random under apksim. The crash stack ends in
`bio_signal_relay → libcrashlytics-common install_signal_handler → pthread_kill`, with fault
addresses at or near the null reference (`0x0`, `0x2b8`, `0x700000c000`).
