package com.example.sigrepro;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/**
 * Launch extras (apksim: {@code -- --ez install_handler false --es mode plain}):
 * <ul>
 *   <li>{@code install_handler} (default true): install a native SIGSEGV handler first, as
 *       Crashlytics NDK does.</li>
 *   <li>{@code chain} (default false): the handler calls the previous handler directly instead of
 *       treating the fault as fatal.</li>
 *   <li>{@code mode} (default {@code channel}): {@code channel} builds NotificationChannels the
 *       way androidx NotificationChannelCompat does, with a null vibration pattern. {@code plain}
 *       calls a method on a null String.</li>
 * </ul>
 * Each iteration throws a NullPointerException that is caught, which ART normally raises through
 * a SIGSEGV on an implicit null check.
 */
public class MainActivity extends Activity {

    private static final String TAG = "SigRepro";
    private static final int ITERATIONS = 200_000;

    static {
        System.loadLibrary("sigrepro");
    }

    private static native String installSegvHandler(boolean chain);

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        status = new TextView(this);
        status.setPadding(48, 96, 48, 48);
        setContentView(status);

        boolean installHandler = getIntent().getBooleanExtra("install_handler", true);
        String mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "channel";

        boolean chain = getIntent().getBooleanExtra("chain", false);
        String handlerInfo = installHandler
                ? installSegvHandler(chain) + (chain ? " (chaining)" : "")
                : "native SIGSEGV handler not installed";
        report(handlerInfo + "\nmode=" + mode + ", running " + ITERATIONS + " iterations...");

        String finalMode = mode;
        new Thread(() -> runLoop(finalMode), "repro-loop").start();
    }

    private void runLoop(String mode) {
        int caught = 0;
        for (int i = 1; i <= ITERATIONS; i++) {
            if (mode.equals("plain")) {
                try {
                    length(null);
                } catch (NullPointerException expected) {
                    caught++;
                }
            } else {
                // NotificationChannel.setVibrationPattern(null) catches the NPE from
                // VibrationEffect.createWaveform(null, -1) internally.
                NotificationChannel channel =
                        new NotificationChannel("repro", "Repro", NotificationManager.IMPORTANCE_LOW);
                channel.setVibrationPattern(null);
                caught++;
            }
            if (i % 20_000 == 0) {
                Log.i(TAG, "iteration " + i + ", NPEs so far: " + caught);
            }
        }
        report("Survived " + ITERATIONS + " iterations (" + caught + " NPEs handled). No crash.");
    }

    private static int length(String value) {
        return value.length();
    }

    private void report(String message) {
        Log.i(TAG, message);
        runOnUiThread(() -> status.setText(message));
    }
}
