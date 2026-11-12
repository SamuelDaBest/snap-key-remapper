package com.snapremap;

import android.app.Application;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONObject;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import rikka.shizuku.Shizuku;

/** Keeps the Shizuku user service bound and pushes settings to it. */
public class App extends Application {

    private static final String TAG = "SnapRemap";

    private static App instance;

    private final Set<Runnable> listeners = new CopyOnWriteArraySet<>();
    private volatile IRemapService service;
    private boolean binding;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            binding = false;
            if (binder != null && binder.pingBinder()) {
                service = IRemapService.Stub.asInterface(binder);
                if (Prefs.isEmpty(App.this)) {
                    // Fresh install or cleared data: pick up the settings the service kept.
                    try {
                        Prefs.importJson(App.this, service.getConfig());
                    } catch (RemoteException | RuntimeException e) {
                        Log.w(TAG, "getConfig failed", e);
                    }
                }
                pushConfig();
            }
            notifyChanged();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binding = false;
            service = null;
            notifyChanged();
        }
    };

    static App get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Shizuku.addBinderReceivedListenerSticky(() -> {
            ensureBound();
            notifyChanged();
        });
        Shizuku.addBinderDeadListener(() -> {
            binding = false;
            service = null;
            notifyChanged();
        });
        Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
            ensureBound();
            notifyChanged();
        });
    }

    boolean shizukuRunning() {
        return Shizuku.pingBinder();
    }

    boolean hasPermission() {
        try {
            return shizukuRunning() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    void requestPermission() {
        Shizuku.requestPermission(1);
    }

    void ensureBound() {
        if (service != null || binding || !hasPermission()) return;
        binding = true;
        try {
            Shizuku.bindUserService(serviceArgs(), connection);
        } catch (Throwable t) {
            binding = false;
            Log.w(TAG, "bindUserService failed", t);
        }
    }

    private Shizuku.UserServiceArgs serviceArgs() {
        // Tie the service version to the install time so an updated APK replaces the running service.
        int version = BuildConfig.VERSION_CODE;
        try {
            long updated = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
            version = (int) ((updated / 1000) % Integer.MAX_VALUE);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return new Shizuku.UserServiceArgs(new ComponentName(getPackageName(), RemapService.class.getName()))
                .daemon(true)
                .processNameSuffix("remap")
                .debuggable(BuildConfig.DEBUG)
                .version(version);
    }

    void pushConfig() {
        IRemapService s = service;
        if (s == null) return;
        try {
            s.applyConfig(Prefs.toJson(this));
        } catch (RemoteException e) {
            Log.w(TAG, "applyConfig failed", e);
        }
    }

    /** Listener status from the service, or null while it isn't connected. */
    JSONObject status() {
        IRemapService s = service;
        if (s == null) return null;
        try {
            return new JSONObject(s.getStatus());
        } catch (Exception e) {
            return null;
        }
    }

    void addListener(Runnable r) {
        listeners.add(r);
    }

    void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private void notifyChanged() {
        for (Runnable r : listeners) r.run();
    }
}
