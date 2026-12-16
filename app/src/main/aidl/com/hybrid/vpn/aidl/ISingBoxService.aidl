package com.hybrid.vpn.aidl;

import com.hybrid.vpn.aidl.SingBoxConfig;
import com.hybrid.vpn.aidl.HealthCheckResult;

/**
 * AIDL interface for communicating with sing-box service in :singbox process
 */
interface ISingBoxService {
    /** Start sing-box with the given configuration */
    void start(in SingBoxConfig config);

    /** Stop sing-box */
    void stop();

    /** Check if sing-box is running */
    boolean isRunning();

    /** Perform health check */
    HealthCheckResult healthCheck();

    /** Get traffic stats */
    long[] getTrafficStats();  // [rxBytes, txBytes]

    /** Register callback for status updates */
    void registerCallback(ISingBoxCallback callback);

    /** Unregister callback */
    void unregisterCallback(ISingBoxCallback callback);
}