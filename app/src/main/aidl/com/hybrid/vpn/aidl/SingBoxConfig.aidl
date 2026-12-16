package com.hybrid.vpn.aidl;

parcelable SingBoxConfig {
    String profileName;
    String logLevel;
    boolean enableSocks;
    String socksListen;
    int socksPort;
    boolean enableHttp;
    String httpListen;
    int httpPort;
    boolean enableTun;
    String tunAddress;
    int tunMtu;
    boolean tunAutoRoute;
    boolean tunStrictRoute;
    String[] outboundsJson;
    String[] rulesJson;
    String finalOutbound;
    String[] dnsServers;
}