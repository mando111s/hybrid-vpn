package com.hybrid.vpn.aidl;

parcelable YggstackConfig {
    int connectionMethod;  // 0=DIRECT, 1=PROXY, 2=MULTICAST
    String[] peers;
    String localAddress;
    int localPort;
    String privateKey;
    String[] listenAddresses;
    boolean multicastEnabled;
    String multicastInterface;
    String logLevel;
    boolean enableSocks;
    boolean enableHttp;
    int httpPort;
    String dnsServer;
    boolean powerSaveEnabled;
    int powerSaveIdleTimeout;
    boolean powerSaveSleepOnPortsIdle;
}