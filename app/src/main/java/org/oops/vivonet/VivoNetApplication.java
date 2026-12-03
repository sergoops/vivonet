package org.oops.vivonet;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/**
 * Holds the single Shizuku user-service connection for the whole application
 * lifecycle. Binding once here (instead of re-binding on every Activity
 * rotation) keeps one :netmode app_process instead of churning a new process
 * on every configuration change.
 */
public class VivoNetApplication extends Application {

    private static final String TAG = "VivoNetMode";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile INetworkModeService networkModeService;
    private volatile Shizuku.UserServiceArgs userServiceArgs;
    private final List<Runnable> connectedListeners = new ArrayList<>();
    private int startedActivities;

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            networkModeService = INetworkModeService.Stub.asInterface(binder);
            // A bind still in flight when the last activity stopped cannot be
            // cancelled; destroy the service as soon as it arrives.
            if (startedActivities == 0) {
                unbindUserService();
                return;
            }
            mainHandler.post(() -> {
                Log.d(TAG, "Privileged user service connected.");
                notifyConnectedListeners();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            networkModeService = null;
            Shizuku.UserServiceArgs args = userServiceArgs;
            userServiceArgs = null;
            // Unbind first (cleanup attempt on the dead binder), then rebind.
            if (args != null) {
                try {
                    Shizuku.unbindUserService(args, userServiceConnection, true);
                } catch (Throwable ignored) {
                    // Shizuku is already gone.
                }
            }
            mainHandler.post(() -> {
                Log.d(TAG, "Privileged user service disconnected.");
                // An explicit unbind while backgrounded also kills the binder;
                // rebinding here would defeat it and leave a :netmode process.
                if (startedActivities == 0) return;
                bindUserServiceIfReady();
            });
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(Activity activity) {
                startedActivities++;
                bindUserServiceIfReady();
            }

            @Override
            public void onActivityStopped(Activity activity) {
                int remaining = --startedActivities;
                if (remaining > 0 || activity.isChangingConfigurations()) return;
                unbindUserService();
            }

            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
            }
        });
    }

    /** (Re)binds the privileged user service unless a bind is already in flight. */
    public void bindUserServiceIfReady() {
        if (networkModeService != null || userServiceArgs != null) return;
        if (!Shizuku.pingBinder()
                || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), NetworkModeService.class.getName()))
                .daemon(false)
                .processNameSuffix("netmode")
                .debuggable(false)
                .version(5);
        try {
            Shizuku.bindUserService(args, userServiceConnection);
            userServiceArgs = args;
            Log.d(TAG, "Binding privileged user service...");
        } catch (Throwable t) {
            userServiceArgs = null;
            Log.e(TAG, "User service bind failed: " + t.toString(), t);
        }
    }

    /** Unbinds the privileged user service. Safe to call when already unbound. */
    public void unbindUserService() {
        Shizuku.UserServiceArgs args = userServiceArgs;
        if (args != null && networkModeService == null) {
            // The bind is still in flight; onServiceConnected will destroy it.
            return;
        }
        userServiceArgs = null;
        networkModeService = null;
        if (args != null) {
            try {
                Shizuku.unbindUserService(args, userServiceConnection, true);
            } catch (Throwable ignored) {
                // Shizuku is already gone.
            }
        }
    }

    /** The privileged service binder, or null while it is connecting/unavailable. */
    public INetworkModeService getNetworkModeService() {
        return networkModeService;
    }

    public void addConnectedListener(Runnable listener) {
        synchronized (connectedListeners) {
            connectedListeners.add(listener);
            if (networkModeService != null) {
                mainHandler.post(listener);
            }
        }
    }

    public void removeConnectedListener(Runnable listener) {
        synchronized (connectedListeners) {
            connectedListeners.remove(listener);
        }
    }

    private void notifyConnectedListeners() {
        List<Runnable> copy;
        synchronized (connectedListeners) {
            copy = new ArrayList<>(connectedListeners);
        }
        for (Runnable listener : copy) {
            listener.run();
        }
    }
}
