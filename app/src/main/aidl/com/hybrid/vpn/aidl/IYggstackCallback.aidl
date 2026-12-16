package com.hybrid.vpn.aidl;

import com.hybrid.vpn.aidl.HealthCheckResult;

/**
 * Callback interface for Yggstack status updates
 */
interface IYggstackCallback {
    /** Called when Yggstack state changes */
    void onStateChanged(int state);  // 0=WAITING, 1=STARTING, 2=RUNNING, 3=ERROR

    /** Called when health check completes */
    void onHealthCheck(HealthCheckResult result);

    /** Called when traffic stats update */
    void onTrafficStats(long rxBytes, long txBytes);

    /** Called when peer count changes */
    void onPeerCountChanged(int count);

    /** Called when Yggdrasil address changes */
    void onAddressChanged(String address);

    /** Called when an error occurs */
    void onError(String error);
}