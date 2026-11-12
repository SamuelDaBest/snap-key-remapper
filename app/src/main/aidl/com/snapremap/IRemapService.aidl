package com.snapremap;

interface IRemapService {
    // Called by the Shizuku server when the service is being replaced or removed.
    void destroy() = 16777114;

    void exit() = 1;

    // Settings as JSON, see Prefs.toJson().
    void applyConfig(String json) = 2;

    // Listener state as JSON: device, grabbed, errors, last gesture.
    String getStatus() = 3;

    // The settings the service is running with, as last saved by applyConfig().
    String getConfig() = 4;
}
