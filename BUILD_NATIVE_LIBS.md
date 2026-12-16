# Building Native Libraries

This document describes how to build the native libraries required by Hybrid VPN.

## Required Libraries

| Library | Source | Output | Architectures |
|---------|--------|--------|---------------|
| **yggstack.aar** | gomobile build of Yggstack Go code | `app/libs/yggstack.aar` | arm64-v8a, armeabi-v7a |
| **libbox.aar** | sing-box gomobile build | `app/libs/libbox.aar` | arm64-v8a, armeabi-v7a |
| **libhev-socks5-tunnel.so** | NDK build (CMake) | `app/src/main/jniLibs/<arch>/libhev-socks5-tunnel.so` | arm64-v8a, armeabi-v7a |

---

## 1. Building yggstack.aar (Yggstack Go Engine)

### Prerequisites
- Go 1.22+
- gomobile (`go install golang.org/x/mobile/cmd/gomobile@latest`)
- Android NDK (matching `ndkVersion` in `gradle.properties`)

### Steps

```bash
# Clone Yggstack (or use the submodule at android_vpn/yggstack)
cd /path/to/yggstack

# Initialize gomobile
gomobile init -ndk <path-to-android-ndk>

# Build AAR for Android
gomobile bind -target=android -o yggstack.aar -v .

# Copy to hybrid_vpn
cp yggstack.aar /path/to/hybrid_vpn/app/libs/
```

### Notes
- The Yggstack Go package must export the functions needed by `YggstackService.kt` (Start, Stop, GetStatus, AddPeer, RemovePeer, etc.)
- Ensure the package name matches what's expected in `EngineFactory.kt` → `GoNativeEngine`

---

## 2. Building libbox.aar (sing-box Core)

### Prerequisites
- Go 1.22+
- gomobile (`go install golang.org/x/mobile/cmd/gomobile@latest`)
- Android NDK

### Steps

```bash
# Clone sing-box (or use the submodule at android_vpn/sing-box)
cd /path/to/sing-box

# Initialize gomobile
gomobile init -ndk <path-to-android-ndk>

# Build AAR for Android
# Note: sing-box may need specific build tags
gomobile bind -target=android -o libbox.aar -v -tags "with_gvisor,with_quic,with_wireguard,with_shadowsocks,with_vmess,with_trojan,with_hysteria2,with_tuic" ./libbox

# Copy to hybrid_vpn
cp libbox.aar /path/to/hybrid_vpn/app/libs/
```

### Notes
- The sing-box `libbox` package must be used (not the main package)
- Build tags enable required protocols (WireGuard, Shadowsocks, VMess, Trojan, Hysteria2, TUIC, QUIC, gVisor)
- Ensure the package exports the functions needed by `SingBoxService.kt` (Start, Stop, GetStatus, ReloadConfig, etc.)

---

## 3. Building libhev-socks5-tunnel.so (SocksTun Native)

### Prerequisites
- Android NDK r26+ (matching `ndkVersion` in `gradle.properties`)
- CMake 3.22+
- The source is in `app/src/main/cpp/` (hev-socks5-tunnel, hev-task-system, lwip)

### Steps

#### Option A: Using Gradle (Recommended)
```bash
cd /path/to/hybrid_vpn
./gradlew assembleDebug
# This will invoke CMake via externalNativeBuild and produce .so files in:
# app/build/intermediates/cxx/Debug/<arch>/libhev-socks5-tunnel.so

# Copy to jniLibs for packaging
mkdir -p app/src/main/jniLibs/arm64-v8a
mkdir -p app/src/main/jniLibs/armeabi-v7a
cp app/build/intermediates/cxx/Debug/arm64-v8a/libhev-socks5-tunnel.so app/src/main/jniLibs/arm64-v8a/
cp app/build/intermediates/cxx/Debug/armeabi-v7a/libhev-socks5-tunnel.so app/src/main/jniLibs/armeabi-v7a/
```

#### Option B: Manual CMake Build
```bash
cd /path/to/hybrid_vpn/app/src/main/cpp

# For arm64-v8a
mkdir -p build_arm64 && cd build_arm64
cmake -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
      -DANDROID_ABI=arm64-v8a \
      -DANDROID_PLATFORM=android-24 \
      -DCMAKE_BUILD_TYPE=Release \
      ..
make -j$(nproc)
cp libhev-socks5-tunnel.so ../../../jniLibs/arm64-v8a/

# For armeabi-v7a
cd .. && mkdir -p build_armv7 && cd build_armv7
cmake -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
      -DANDROID_ABI=armeabi-v7a \
      -DANDROID_PLATFORM=android-24 \
      -DCMAKE_BUILD_TYPE=Release \
      ..
make -j$(nproc)
cp libhev-socks5-tunnel.so ../../../jniLibs/armeabi-v7a/
```

### Notes
- The CMakeLists.txt builds: hev-socks5-tunnel, hev-task-system, lwip
- Requires Android API 24+ (minSdk 24)
- The JNI bridge in `jni_bridge.c` expects the library to export: `TProxyStartService`, `TProxyStopService`, `TProxyIsRunning`, `TProxyGetStats`, `TProxySetLogCallback`

---

## 4. Verification

After building all libraries, verify the structure:

```bash
ls -la app/libs/
# Should show:
# yggstack.aar
# libbox.aar

ls -la app/src/main/jniLibs/
# Should show:
# arm64-v8a/libhev-socks5-tunnel.so
# armeabi-v7a/libhev-socks5-tunnel.so
```

---

## 5. CI/CD Notes

The GitHub Actions workflow (`.github/workflows/android-build.yml`) checks for these libraries before building. If missing, it will warn but continue (the build may fail later).

For production CI, you have two options:

### Option A: Pre-build and commit (not recommended for .so/.aar due to size)
- Build locally and commit to a separate `native-libs` branch
- Use `git lfs` for large files

### Option B: Build in CI (recommended)
Add build steps to the workflow before the main build:

```yaml
# Example additional steps for CI
- name: Build yggstack.aar
  run: |
    cd /tmp
    git clone https://github.com/yggstack/yggstack.git
    cd yggstack
    gomobile init -ndk $ANDROID_NDK_HOME
    gomobile bind -target=android -o yggstack.aar .
    cp yggstack.aar $GITHUB_WORKSPACE/app/libs/

- name: Build libbox.aar
  run: |
    cd /tmp
    git clone https://github.com/SagerNet/sing-box.git
    cd sing-box
    gomobile init -ndk $ANDROID_NDK_HOME
    gomobile bind -target=android -o libbox.aar -tags "with_gvisor,with_quic,with_wireguard,with_shadowsocks,with_vmess,with_trojan,with_hysteria2,with_tuic" ./libbox
    cp libbox.aar $GITHUB_WORKSPACE/app/libs/
```

---

## 6. Troubleshooting

### gomobile bind fails with "undefined symbol"
- Ensure all required Go packages are imported in the main package
- Check that build tags match what's needed
- Verify Go version compatibility

### CMake fails with "lwip not found"
- Ensure submodules are cloned recursively: `git clone --recursive`
- Check that `app/src/main/cpp/lwip/` exists

### NDK version mismatch
- Update `ndkVersion` in `gradle.properties` to match installed NDK
- Or install the exact version: `sdkmanager "ndk;26.1.10909125"`

### Architecture mismatch
- Ensure you build for both `arm64-v8a` and `armeabi-v7a`
- The app's `abiFilters` in `build.gradle.kts` specifies both

---

## 7. Updating Libraries

When upstream projects update:
1. Pull latest changes from Yggstack, sing-box, SocksTun repos
2. Rebuild the corresponding library
3. Replace the file in `app/libs/` or `app/src/main/jniLibs/`
4. Test thoroughly
5. Commit and push

The GitHub Actions will automatically pick up the new libraries on next build.