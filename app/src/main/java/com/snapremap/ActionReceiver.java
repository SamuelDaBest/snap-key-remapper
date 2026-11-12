package com.snapremap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.atomic.AtomicBoolean;

/** Actions that need an app context rather than a shell command. Sent by RemapService. */
public class ActionReceiver extends BroadcastReceiver {

    private static final String TAG = "SnapRemap";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getStringExtra("action");
        if ("torch".equals(action)) {
            toggleTorch(context, goAsync());
        } else if ("ringer".equals(action)) {
            cycleRinger(context);
        }
    }

    private static void toggleTorch(Context context, PendingResult result) {
        CameraManager cm = context.getSystemService(CameraManager.class);
        String id = flashCamera(cm);
        if (id == null) {
            result.finish();
            return;
        }
        Handler handler = new Handler(Looper.getMainLooper());
        AtomicBoolean handled = new AtomicBoolean();
        // Registering reports the current torch state right away; flip it from there.
        CameraManager.TorchCallback callback = new CameraManager.TorchCallback() {
            @Override
            public void onTorchModeChanged(String cameraId, boolean enabled) {
                if (!cameraId.equals(id) || !handled.compareAndSet(false, true)) return;
                cm.unregisterTorchCallback(this);
                try {
                    cm.setTorchMode(id, !enabled);
                } catch (CameraAccessException | RuntimeException e) {
                    Log.w(TAG, "setTorchMode failed", e);
                }
                result.finish();
            }

            @Override
            public void onTorchModeUnavailable(String cameraId) {
                if (!cameraId.equals(id) || !handled.compareAndSet(false, true)) return;
                cm.unregisterTorchCallback(this);
                result.finish();
            }
        };
        cm.registerTorchCallback(callback, handler);
        handler.postDelayed(() -> {
            if (handled.compareAndSet(false, true)) {
                cm.unregisterTorchCallback(callback);
                result.finish();
            }
        }, 2000);
    }

    private static String flashCamera(CameraManager cm) {
        try {
            String fallback = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                if (!Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
                if (fallback == null) fallback = id;
            }
            return fallback;
        } catch (CameraAccessException e) {
            return null;
        }
    }

    private static void cycleRinger(Context context) {
        AudioManager am = context.getSystemService(AudioManager.class);
        int next;
        switch (am.getRingerMode()) {
            case AudioManager.RINGER_MODE_NORMAL:
                next = AudioManager.RINGER_MODE_VIBRATE;
                break;
            case AudioManager.RINGER_MODE_VIBRATE:
                next = AudioManager.RINGER_MODE_SILENT;
                break;
            default:
                next = AudioManager.RINGER_MODE_NORMAL;
        }
        try {
            am.setRingerMode(next);
        } catch (SecurityException e) {
            // Silent needs Do Not Disturb access; skip straight back to ring.
            next = AudioManager.RINGER_MODE_NORMAL;
            am.setRingerMode(next);
        }
        String label = next == AudioManager.RINGER_MODE_NORMAL ? "Ring"
                : next == AudioManager.RINGER_MODE_VIBRATE ? "Vibrate" : "Silent";
        Toast.makeText(context, label, Toast.LENGTH_SHORT).show();
    }
}
