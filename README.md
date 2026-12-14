# apksim: app SIGSEGV handler breaks ART's implicit null checks

If an app installs its own native SIGSEGV handler, like Crashlytics NDK, Sentry Native or
Breakpad, it crashes at random under apksim. This is a minimal app to reproduce it.

Don't want to build it? The logs from my runs are in [logs/](logs), both apksim and a real device.

## What happens

ART doesn't check for null before a field read or a virtual call. It lets the access fault and
its SIGSEGV handler turns the fault into a `NullPointerException`. On a device, `libsigchain`
makes sure ART's handler always runs first.

Under apksim, the app's `sigaction` goes through the bionic shim (`libc_impl.dylib`), which calls
libSystem's `sigaction` directly (`nm -m` shows `_sigaction (from libSystem)`) and skips
`libsigchain.dylib`. So the app's handler replaces ART's. A crash reporter then sees a caught NPE
as a native crash and kills the process.

## Run

```sh
./gradlew :app:assembleDebug
APK=app/build/outputs/apk/debug/app-debug.apk
alias apksim='ANDROID_CLI_APKSIM=1 android apksim --'

apksim $APK --fresh --headless --timeout 45                                  # 1
apksim $APK --fresh --headless --timeout 45 -- --es mode plain               # 2
apksim $APK --fresh --headless --timeout 45 -- --ez install_handler false    # 3
apksim $APK --fresh --headless --timeout 45 -- --ez chain true               # 4
```

| Run | apksim (pack 1.1.17205650, macOS arm64) | Device (SM-G990E, Android 16) |
|---|---|---|
| 1 | Crashes on the first NPE, `fault addr=0x7000000008` ([log](logs/apksim-1-channel.log)) | Survives 200,000 NPEs ([log](logs/device-1-channel.log)) |
| 2 | Crashes on the first NPE, `fault addr=0x7000000000` ([log](logs/apksim-2-plain.log)) | Survives 200,000 NPEs ([log](logs/device-2-plain.log)) |
| 3 | Survives, no handler installed ([log](logs/apksim-3-no-handler.log)) | |
| 4 | Survives, but the handler is hit on every NPE ([log](logs/apksim-4-chain.log), trimmed) | |

The app also logs that the previous SIGSEGV handler was a `SA_SIGINFO` one, which is ART's. So
ours replaced it instead of getting chained behind it.

Run 1 calls `NotificationChannel.setVibrationPattern(null)`. The framework catches an NPE from
`VibrationEffect.createWaveform` inside it, and androidx `NotificationChannelCompat` always does
this when no pattern is set. Run 2 just calls `length()` on a null `String` inside try/catch.

## Expected

Same as on a device. The app's handler should never see an implicit null check fault.

## Why it matters

Our app ships Crashlytics NDK and crashes at random under apksim. The stack ends in
`bio_signal_relay`, then `libcrashlytics-common install_signal_handler`, then `pthread_kill`, with
fault addresses at or near null (`0x0`, `0x2b8`, `0x700000c000`). Stripping the Crashlytics NDK
libs from the APK makes it stable.
