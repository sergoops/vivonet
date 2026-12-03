package org.oops.vivonet;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public final class SettingsActivity extends Activity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!hasShizukuAccess()) {
            openPermissionScreen();
            return;
        }
        setContentView(R.layout.activity_settings);
        CheckBox advancedBox = findViewById(R.id.advanced_mode);
        advancedBox.setChecked(Prefs.advancedMode(this));
        advancedBox.setOnCheckedChangeListener((buttonView, isChecked) ->
                Prefs.setAdvancedMode(this, isChecked));
        Button resetButton = findViewById(R.id.reset_both);
        resetButton.setOnClickListener(v -> confirmReset());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!hasShizukuAccess()) openPermissionScreen();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private boolean hasShizukuAccess() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void openPermissionScreen() {
        startActivity(new Intent(this, PermissionActivity.class));
        finish();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.reset_both)
                .setMessage(R.string.reset_both_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.reset_confirm, (dialog, which) -> resetBoth())
                .show();
    }

    private void resetBoth() {
        Button resetButton = findViewById(R.id.reset_both);
        resetButton.setEnabled(false);
        executor.execute(() -> {
            int failed = 0;
            String firstError = null;
            for (int index = 1; index <= 2; index++) {
                ShizukuShell.Result result = ShizukuShell.run(new String[]{"settings", "delete",
                        "global", "preferred_network_mode" + index});
                if (result.exitCode != 0) {
                    failed++;
                    if (firstError == null) firstError = firstLine(result.stderr);
                }
            }
            final int failures = failed;
            final String error = firstError;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (failures > 0) {
                    resetButton.setEnabled(true);
                    Toast.makeText(this, getString(R.string.reset_partial, failures, error),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(this, R.string.reset_done, Toast.LENGTH_LONG).show();
                ShizukuShell.run(new String[]{"sh", "-c", "sleep 2; reboot >/dev/null 2>&1 &"});
            });
        });
    }

    private static String firstLine(String text) {
        if (text == null) return "unknown error";
        String trimmed = text.trim();
        int newline = trimmed.indexOf('\n');
        return newline < 0 ? trimmed : trimmed.substring(0, newline);
    }
}
