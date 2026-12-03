package org.oops.vivonet;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import rikka.shizuku.Shizuku;

/**
 * Launcher screen. The main UI only works with a running ShizukuPlus instance and
 * a granted permission, so this activity states the missing prerequisite and
 * performs the permission request itself.
 */
public final class PermissionActivity extends Activity {

    private static final int REQUEST_SHIZUKU = 1001;
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextView messageView;
    private Button grantButton;
    private Button openButton;
    private boolean launched;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            () -> mainHandler.post(this::refresh);
    private final Shizuku.OnBinderDeadListener binderDeadListener =
            () -> mainHandler.post(this::refresh);
    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> mainHandler.post(() -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    openMain();
                } else {
                    refresh(R.string.perm_denied);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_permission);

        messageView = findViewById(R.id.message);
        grantButton = findViewById(R.id.grant);
        openButton = findViewById(R.id.open_shizuku);

        grantButton.setOnClickListener(v -> requestPermission());
        openButton.setOnClickListener(v -> openShizuku());

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionListener);

        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        super.onDestroy();
    }

    private boolean isRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isGranted() {
        try {
            return isRunning()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void refresh() {
        refresh(0);
    }

    private void refresh(int overrideMessage) {
        if (isGranted()) {
            openMain();
            return;
        }
        boolean running = isRunning();
        boolean preV11 = false;
        try {
            preV11 = Shizuku.isPreV11();
        } catch (Throwable ignored) {
            // Binder went away between the two calls; treat as unsupported.
        }
        boolean supported = running && !preV11;
        grantButton.setVisibility(supported ? View.VISIBLE : View.GONE);
        openButton.setVisibility(!running && hasShizukuApp() ? View.VISIBLE : View.GONE);

        if (overrideMessage != 0) {
            messageView.setText(overrideMessage);
        } else if (!running) {
            messageView.setText(R.string.perm_shizuku_missing);
        } else if (!supported) {
            messageView.setText(R.string.perm_pre_v11);
        } else {
            messageView.setText(R.string.perm_not_granted);
        }
    }

    private void requestPermission() {
        if (!isRunning()) {
            refresh();
            return;
        }
        try {
            Shizuku.requestPermission(REQUEST_SHIZUKU);
        } catch (Throwable t) {
            messageView.setText(getString(R.string.perm_request_failed, t.toString()));
        }
    }

    private boolean hasShizukuApp() {
        return getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null;
    }

    private void openShizuku() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        if (intent != null) startActivity(intent);
    }

    private void openMain() {
        if (launched) return;
        launched = true;
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
