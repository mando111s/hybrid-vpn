package com.hybrid.vpn.data

import android.os.Parcel
import android.os.Parcelable
import kotlinx.serialization.Serializable

/**
 * Configuration for Yggstack (Yggdrasil) component
 */
@Serializable
data class YggstackConfig(
    val connectionMethod: YggstackConnectionMethod = YggstackConnectionMethod.DIRECT,
    val peers: List<String> = emptyList(),
    val localAddress: String = "127.0.0.1",
    val localPort: Int = 1080,
    val privateKey: String = "",
    val listenAddresses: List<String> = emptyList(),
    val multicastEnabled: Boolean = false,
    val multicastInterface: String = "",
    val logLevel: String = "info",
    val enableSocks: Boolean = true,
    val enableHttp: Boolean = false,
    val httpPort: Int = 8080,
    val dnsServer: String = "",
    val powerSaveEnabled: Boolean = false,
    val powerSaveIdleTimeout: Int = 60,
    val powerSaveSleepOnPortsIdle: Boolean = true,
) : Parcelable {
    constructor(parcel: Parcel) : this(
        connectionMethod = YggstackConnectionMethod.valueOf(parcel.readString()!!),
        peers = parcel.createStringArrayList()!!,
        localAddress = parcel.readString()!!,
        localPort = parcel.readInt(),
        privateKey = parcel.readString()!!,
        listenAddresses = parcel.createStringArrayList()!!,
        multicastEnabled = parcel.readByte() != 0,
        multicastInterface = parcel.readString()!!,
        logLevel = parcel.readString()!!,
        enableSocks = parcel.readByte() != 0,
        enableHttp = parcel.readByte() != 0,
        httpPort = parcel.readInt(),
        dnsServer = parcel.readString()!!,
        powerSaveEnabled = parcel.readByte() != 0,
        powerSaveIdleTimeout = parcel.readInt(),
        powerSaveSleepOnPortsIdle = parcel.readByte() != 0,
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(connectionMethod.name)
        parcel.writeStringList(peers)
        parcel.writeString(localAddress)
        parcel.writeInt(localPort)
        parcel.writeString(privateKey)
        parcel.writeStringList(listenAddresses)
        parcel.writeByte(if (multicastEnabled) 1 else 0)
        parcel.writeString(multicastInterface)
        parcel.writeString(logLevel)
        parcel.writeByte(if (enableSocks) 1 else 0)
        parcel.writeByte(if (enableHttp) 1 else 0)
        parcel.writeInt(httpPort)
        parcel.writeString(dnsServer)
        parcel.writeByte(if (powerSaveEnabled) 1 else 0)
        parcel.writeInt(powerSaveIdleTimeout)
        parcel.writeByte(if (powerSaveSleepOnPortsIdle) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<YggstackConfig> = object : Parcelable.Creator<YggstackConfig> {
            override fun createFromParcel(parcel: Parcel): YggstackConfig = YggstackConfig(parcel)
            override fun newArray(size: Int): Array<YggstackConfig?> = arrayOfNulls(size)
        }
    }
}

enum class YggstackConnectionMethod {
    DIRECT,       // Direct connection to peers
    PROXY,        // Via SOCKS/HTTP proxy
    MULTICAST,    // Multicast peer discovery
}

/**
 * Configuration for sing-box component
 */
@Serializable
data class SingBoxConfig(
    val configJson: String = "",  // Raw JSON config from user
    val profileName: String = "default",
    val enabled: Boolean = true,
) : Parcelable {
    constructor(parcel: Parcel) : this(
        configJson = parcel.readString()!!,
        profileName = parcel.readString()!!,
        enabled = parcel.readByte() != 0,
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(configJson)
        parcel.writeString(profileName)
        parcel.writeByte(if (enabled) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<SingBoxConfig> = object : Parcelable.Creator<SingBoxConfig> {
            override fun createFromParcel(parcel: Parcel): SingBoxConfig = SingBoxConfig(parcel)
            override fun newArray(size: Int): Array<SingBoxConfig?> = arrayOfNulls(size)
        }
    }
}

/**
 * Configuration for SocksTun (VpnService) component
 */
@Serializable
data class SocksTunConfig(
    val socksAddress: String = "127.0.0.1",
    val socksUdpAddress: String = "",
    val socksPort: Int = 1080,
    val socksUsername: String = "",
    val socksPassword: String = "",
    val dnsIpv4: String = "8.8.8.8",
    val dnsIpv6: String = "2001:4860:4860::8888",
    val remoteDns: Boolean = true,
    val udpOverTcp: Boolean = false,
    val globalMode: Boolean = false,
    val allowedApps: List<String> = emptyList(),  // Package names for per-app mode
    val tunnelMtu: Int = 1500,
    val tunnelIpv4Address: String = "10.0.0.2",
    val tunnelIpv4Prefix: Int = 24,
    val tunnelIpv6Address: String = "fd00::2",
    val tunnelIpv6Prefix: Int = 64,
    val enableIpv4: Boolean = true,
    val enableIpv6: Boolean = true,
    val taskStackSize: Int = 8192,
    val mappedDns: String = "10.0.0.1",
) : Parcelable {
    constructor(parcel: Parcel) : this(
        socksAddress = parcel.readString()!!,
        socksUdpAddress = parcel.readString()!!,
        socksPort = parcel.readInt(),
        socksUsername = parcel.readString()!!,
        socksPassword = parcel.readString()!!,
        dnsIpv4 = parcel.readString()!!,
        dnsIpv6 = parcel.readString()!!,
        remoteDns = parcel.readByte() != 0,
        udpOverTcp = parcel.readByte() != 0,
        globalMode = parcel.readByte() != 0,
        allowedApps = parcel.createStringArrayList()!!,
        tunnelMtu = parcel.readInt(),
        tunnelIpv4Address = parcel.readString()!!,
        tunnelIpv4Prefix = parcel.readInt(),
        tunnelIpv6Address = parcel.readString()!!,
        tunnelIpv6Prefix = parcel.readInt(),
        enableIpv4 = parcel.readByte() != 0,
        enableIpv6 = parcel.readByte() != 0,
        taskStackSize = parcel.readInt(),
        mappedDns = parcel.readString()!!,
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(socksAddress)
        parcel.writeString(socksUdpAddress)
        parcel.writeInt(socksPort)
        parcel.writeString(socksUsername)
        parcel.writeString(socksPassword)
        parcel.writeString(dnsIpv4)
        parcel.writeString(dnsIpv6)
        parcel.writeByte(if (remoteDns) 1 else 0)
        parcel.writeByte(if (udpOverTcp) 1 else 0)
        parcel.writeByte(if (globalMode) 1 else 0)
        parcel.writeStringList(allowedApps)
        parcel.writeInt(tunnelMtu)
        parcel.writeString(tunnelIpv4Address)
        parcel.writeInt(tunnelIpv4Prefix)
        parcel.writeString(tunnelIpv6Address)
        parcel.writeInt(tunnelIpv6Prefix)
        parcel.writeByte(if (enableIpv4) 1 else 0)
        parcel.writeByte(if (enableIpv6) 1 else 0)
        parcel.writeInt(taskStackSize)
        parcel.writeString(mappedDns)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<SocksTunConfig> = object : Parcelable.Creator<SocksTunConfig> {
            override fun createFromParcel(parcel: Parcel): SocksTunConfig = SocksTunConfig(parcel)
            override fun newArray(size: Int): Array<SocksTunConfig?> = arrayOfNulls(size)
        }
    }
}

/**
 * General application settings
 */
@Serializable
data class GeneralSettings(
    val autostartOnBoot: Boolean = false,
    val watchdogCheckInterval: Int = 10,      // seconds
    val watchdogRestartDelay: Int = 5,        // seconds
    val showNotification: Boolean = true,
    val keepScreenOn: Boolean = false,
) : Parcelable {
    constructor(parcel: Parcel) : this(
        autostartOnBoot = parcel.readByte() != 0,
        watchdogCheckInterval = parcel.readInt(),
        watchdogRestartDelay = parcel.readInt(),
        showNotification = parcel.readByte() != 0,
        keepScreenOn = parcel.readByte() != 0,
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeByte(if (autostartOnBoot) 1 else 0)
        parcel.writeInt(watchdogCheckInterval)
        parcel.writeInt(watchdogRestartDelay)
        parcel.writeByte(if (showNotification) 1 else 0)
        parcel.writeByte(if (keepScreenOn) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<GeneralSettings> = object : Parcelable.Creator<GeneralSettings> {
            override fun createFromParcel(parcel: Parcel): GeneralSettings = GeneralSettings(parcel)
            override fun newArray(size: Int): Array<GeneralSettings?> = arrayOfNulls(size)
        }
    }
}

/**
 * Complete application configuration
 */
@Serializable
data class AppConfig(
    val yggstack: YggstackConfig = YggstackConfig(),
    val singbox: SingBoxConfig = SingBoxConfig(),
    val sockstun: SocksTunConfig = SocksTunConfig(),
    val general: GeneralSettings = GeneralSettings(),
    val lastUpdated: Long = System.currentTimeMillis(),
)

/**
 * Status of each cascade stage
 */
enum class CascadeStage {
    YGGSTACK,
    SINGBOX,
    SOCKSTUN,
}

/**
 * State of each cascade stage
 */
enum class StageState {
    WAITING("Ожидание"),
    STARTING("Запуск…"),
    RUNNING("Работает"),
    ERROR("Ошибка");

    val displayName: String
    constructor(displayName: String) { this.displayName = displayName }
}

/**
 * Health check result for a stage
 */
data class HealthCheckResult(
    val stage: CascadeStage,
    val success: Boolean,
    val message: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

/**
 * Failure record for history
 */
data class FailureRecord(
    val stage: CascadeStage,
    val reason: String,
    val timestamp: Long = System.currentTimeMillis(),
    val restartAttempt: Int = 0,
)

/**
 * Traffic statistics
 */
data class TrafficStats(
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val rxSpeed: Long = 0,  // bytes/sec
    val txSpeed: Long = 0,  // bytes/sec
)