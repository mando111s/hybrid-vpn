package com.hybrid.vpn.aidl;

parcelable HealthCheckResult {
    int stage;  // 0=YGGSTACK, 1=SINGBOX, 2=SOCKSTUN
    boolean success;
    String message;
    long timestamp;
}