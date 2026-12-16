package com.hybrid.vpn.aidl;

import com.hybrid.vpn.aidl.HealthCheckResult;

/**
 * Callback interface for SingBox status updates
 */
interface ISingBoxCallback {
    /** Called when SingBox state changes */
    void onStateChanged(int state);  // 0=STOPPED, 1=STARTING, 2=RUNNING, 3=ERROR

    /** Called when health check completes */
    void onHealthCheck(HealthCheckResult result);

    /** Called when traffic stats update */
    void onTrafficStats(long rxBytes, long txBytes);

    /** Called when profile changes */
    void onProfileChanged(String profileName);

    /** Called when an error occurs */
    void onError(String error);
}