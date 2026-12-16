package com.hybrid.vpn.aidl;

import com.hybrid.vpn.aidl.YggstackConfig;
import com.hybrid.vpn.aidl.HealthCheckResult;

/**
 * AIDL interface for communicating with Yggstack service in :ygg process
 */
interface IYggstackService {
    /** Start Yggstack with the given configuration */
    void start(in YggstackConfig config);

    /** Stop Yggstack */
    void stop();

    /** Check if Yggstack is running */
    boolean isRunning();

    /** Perform health check */
    HealthCheckResult healthCheck();

    /** Get current Yggdrasil address */
    String getAddress();

    /** Get current peer count */
    int getPeerCount();

    /** Get traffic stats */
    long[] getTrafficStats();  // [rxBytes, txBytes]

    /** Register callback for status updates */
    void registerCallback(IYggstackCallback callback);

    /** Unregister callback */
    void unregisterCallback(IYggstackCallback callback);
}