cmake_minimum_required(VERSION 3.18.1)
project("hev-socks5-tunnel" LANGUAGES C)

# Set C standard
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# Android configuration
if(ANDROID)
    set(CMAKE_ANDROID_NDK_TOOLCHAIN_VERSION "clang")
    set(ANDROID_STL "c++_shared")
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -fPIC -DANDROID")
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -march=armv8-a")
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -march=armv7-a -mfloat-abi=hard -mfpu=neon")
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -march=x86-64")
    elseif(ANDROID_ABI STREQUAL "x86")
        set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -march=i686")
    endif()
endif()

# Source root (hev-socks5-tunnel sources are expected here, downloaded by CI)
set(TUNNEL_SRC ${CMAKE_CURRENT_SOURCE_DIR}/hev-socks5-tunnel/src)

# Include directories
include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${TUNNEL_SRC}
    ${TUNNEL_SRC}/misc
    ${TUNNEL_SRC}/core
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/include
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/ports/include
    ${CMAKE_CURRENT_SOURCE_DIR}/hev-task-system/src
    ${CMAKE_CURRENT_SOURCE_DIR}/hev-task-system/include
    ${CMAKE_CURRENT_SOURCE_DIR}/yaml/src
    ${CMAKE_CURRENT_SOURCE_DIR}/yaml/include
)

# Compiler definitions
add_compile_definitions(
    LWIP_OPEN_SRC
    LWIP_IPV6=1
    LWIP_IPV4=1
    LWIP_TCP=1
    LWIP_UDP=1
    LWIP_RAW=1
    LWIP_DNS=1
    LWIP_DHCP=1
    LWIP_AUTOIP=1
    LWIP_IGMP=1
    LWIP_ICMP=1
    LWIP_NETIF_API=1
    LWIP_NETIF_HOSTNAME=1
    LWIP_NETIF_STATUS_CALLBACK=1
    LWIP_NETIF_LINK_CALLBACK=1
    LWIP_TCPIP_CORE_LOCKING=1
    LWIP_TCPIP_CORE_LOCKING_INPUT=1
    LWIP_SOCKET=1
    LWIP_COMPAT_SOCKETS=1
    LWIP_POSIX_SOCKETS_IO_NAMES=1
    LWIP_SO_RCVTIMEO=1
    LWIP_SO_RCVBUF=1
    LWIP_STATS=0
    LWIP_DEBUG=0
    MEM_ALIGNMENT=4
    MEM_SIZE=16384
    MEMP_NUM_PBUF=256
    MEMP_NUM_RAW_PCB=16
    MEMP_NUM_UDP_PCB=16
    MEMP_NUM_TCP_PCB=32
    MEMP_NUM_TCP_PCB_LISTEN=8
    MEMP_NUM_TCP_SEG=256
    MEMP_NUM_NETBUF=32
    MEMP_NUM_NETCONN=32
    MEMP_NUM_TCPIP_MSG_API=16
    MEMP_NUM_TCPIP_MSG_INPKT=16
    MEMP_NUM_SYS_TIMEOUT=32
    MEMP_NUM_NETDB=8
    PBUF_POOL_SIZE=256
    PBUF_POOL_BUFSIZE=1520
    LWIP_ARP=1
    IP_REASS_MAXAGE=15
    IP_REASS_MAX_PBUFS=10
    IP_FRAG_MAX_MTU=1500
    IP_FRAG=1
    IP_FORWARD=1
    IP_NAT=1
    LWIP_ND6_NUM_NEIGHBORS=10
    LWIP_ND6_NUM_DESTINATIONS=10
    LWIP_ND6_NUM_PREFIXES=5
    LWIP_ND6_NUM_ROUTERS=5
    LWIP_ND6_MAX_MULTICAST_SOLICIT=3
    LWIP_ND6_REACHABLE_TIME=30000
    LWIP_ND6_RETRANS_TIMER=1000
    LWIP_ND6_DELAY_FIRST_PROBE_TIME=5000
    LWIP_ND6_ALLOW_RA_UPDATES=1
    LWIP_DNS_SECURE=(LWIP_DNS_SECURE_RAND_XID | LWIP_DNS_SECURE_NO_MULTIPLE_OUTSTANDING | LWIP_DNS_SECURE_RAND_SRC_PORT)
    DNS_MAX_SERVERS=4
    DNS_MAX_RETRIES=4
    DNS_DOES_NAME_CHECK=1
    LWIP_TCP_KEEPALIVE=1
    LWIP_TCP_MAXRTX=12
    LWIP_TCP_SYNMAXRTX=6
    TCP_MSS=1460
    TCP_SND_BUF=5840
    TCP_SND_QUEUELEN=16
    TCP_SNDLOWAT=TCP_SND_BUF/2
    TCP_LISTEN_BACKLOG=1
    TCP_DEFAULT_LISTEN_BACKLOG=1
    LWIP_WND_SCALE=1
    TCP_RCV_SCALE=0
    LWIP_TCP_SACK_OUT=1
    LWIP_TCP_MAX_SACK_NUM=4
)

# Source files — hev-socks5-tunnel core (+ hev-socks5-core under src/core/)
file(GLOB_RECURSE TUNNEL_SOURCES
    ${TUNNEL_SRC}/*.c
    ${TUNNEL_SRC}/misc/*.c
    ${TUNNEL_SRC}/core/*.c
)

# lwip core + netif + api + port (hev / unix)
file(GLOB_RECURSE LWIP_CORE_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/core/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/core/ipv4/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/core/ipv6/*.c
)

file(GLOB_RECURSE LWIP_NETIF_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/netif/*.c
)

file(GLOB_RECURSE LWIP_API_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/api/*.c
)

file(GLOB_RECURSE LWIP_PORT_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/ports/hev/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/ports/unix/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/lwip/src/ports/unix/lib/*.c
)

# hev-task-system
file(GLOB_RECURSE HEV_TASK_SYSTEM_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/hev-task-system/src/*.c
)

# yaml
file(GLOB_RECURSE YAML_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/yaml/src/*.c
)

# Create static libraries
add_library(hev-task-system STATIC ${HEV_TASK_SYSTEM_SOURCES})
add_library(lwip STATIC ${LWIP_CORE_SOURCES} ${LWIP_NETIF_SOURCES} ${LWIP_API_SOURCES} ${LWIP_PORT_SOURCES})
add_library(yaml STATIC ${YAML_SOURCES})
add_library(hev-socks5-tunnel STATIC ${TUNNEL_SOURCES})

# Link dependencies
target_link_libraries(hev-socks5-tunnel PUBLIC hev-task-system lwip yaml)

# Main shared library for JNI
add_library(hev-socks5-tunnel-jni SHARED
    ${CMAKE_CURRENT_SOURCE_DIR}/jni_bridge.c
)

target_link_libraries(hev-socks5-tunnel-jni PUBLIC hev-socks5-tunnel)
target_link_libraries(hev-socks5-tunnel-jni PUBLIC log android)

# Install targets
install(TARGETS hev-socks5-tunnel-jni
    LIBRARY DESTINATION ${CMAKE_INSTALL_LIBDIR}
)
