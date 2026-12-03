# SkyLog

SkyLog is an Android 10–17 (API 29–37) Logcat console and per-application traffic
inspector. It is designed for debugging applications on rooted, Shizuku-managed and
unrooted devices without a desktop-side agent.

- **Current version:** `1.6.2` (`versionCode 9`)
- **ABIs:** `arm64-v8a`, `armeabi-v7a`
- **License:** MIT
- **Releases:** GitHub Releases (APK asset)

SkyLog does not contain telemetry. The `INTERNET` permission is used only by the optional
SkyLogMCP server and the opt-in update checker.

---

## What it does

### Logcat capture

- Reads the buffers used by the selected application only.
- Prefers the private `threadtime,uid` logcat format and filters by UID in the app process.
- Falls back to PID filtering for shared UIDs and system packages.
- Keeps lifecycle and crash context from `system_server` when it references the target
  package.
- Supports a per-app Service TAG.
- Handles app restarts and PID changes while capture remains active.
- In-memory ring buffer, level filtering, text search, pause, follow-tail, wrap and
  font-size controls.
- Long-press selects text using the native Compose selection handles.

### Traffic capture

Traffic capture is independent from Log Service. The app can run:

- Log Service only.
- Traffic Capture only.
- Both at the same time.

Stopping one does not stop the other. The traffic target is the app selected in the
Applications screen; only one traffic target is active at a time.

#### Root mode

When Root is verified, or a compatible `su`, Sui or Shizuku-root backend can be verified:

- `iptables` redirects all TCP from the target UID to a local transparent relay.
- IPv4 is supported; IPv6 is enabled through `ip6tables` when the device supports it.
- Loopback destinations are excluded to prevent redirect loops.
- The relay captures HTTP/1.x headers and bodies and TLS ClientHello metadata.
- Non-HTTP/TLS TCP is recorded as a generic `TCP` connection.
- Does not create a VPN, so Tailscale, ZeroTier and WireGuard can remain active.
- A Rust JNI helper reads `SO_ORIGINAL_DST` for IPv4/IPv6 so the relay can recover the
  original destination after redirection.

#### No-root mode

When Root is unavailable:

- Android `VpnService` is limited to the selected application with
  `addAllowedApplication`.
- `hev-socks5-tunnel` (MIT) connects the TUN interface to a local SOCKS5 server.
- TCP and UDP are preserved.
- TCP: HTTP/1.x, TLS, generic TCP.
- UDP: QUIC/HTTP3 Initial, generic UDP and DNS.
- No certificate is installed.
- Android asks for VPN permission once.

A VPN replaces other active VPN applications while it is running. Users who need
Tailscale/ZeroTier/WireGuard during capture should use Root mode.

### Protocol analysis

| Traffic | Captured |
| --- | --- |
| HTTP/1.x plaintext | URL, method, status, request/response headers, bodies up to 16 KB per direction |
| HTTPS | SNI, ALPN, TLS versions, cipher suites, byte counters, duration |
| QUIC v1 Initial | Version, DCID, SCID, SNI/ALPN when the public Initial keys decrypt the ClientHello, byte counters |
| Generic TCP | URL as `tcp://host:port`, duration, byte counters |
| Generic UDP | URL as `udp://host:port`, duration, byte counters |
| Encrypted/binary payload | `[Cifrado]` |

HTTPS and HTTP/3 application data is encrypted and cannot be reconstructed without a MITM
certificate or app instrumentation. SkyLog does not install a CA and does not break
certificate pinning. Root mode does not change this cryptographic boundary.

### Export

`SkyLog.txt` contains Logcat lines only. `SkyHTTP.txt` contains captured connections only.
Both files can be exported independently from the Logs screen.

Each connection in `SkyHTTP.txt` uses this block format:

```text
URL: https://example.com/api
Ms: 145 MS
Traffic: ↑1.2 KB | ↓8.4 KB
Response Code: 200 OK
Header:
GET /api HTTP/1.1
Host: example.com
...
Payload:
{"ok":true}
=========================
```

- `Response Code`, `Header` and `Payload` are omitted when no data exists.
- HTTPS, QUIC and binary bodies use `Payload: [Cifrado]`.
- `=========================` is always emitted at the end of every block.
- TCP/UDP generic entries contain URL, duration, traffic and the divider.

### SkyLogMCP

An optional MCP server is embedded in the app:

- Local: `http://127.0.0.1:8765/mcp`
- Remote: `http://<preferred-ip>:8765/mcp`
- Bearer token authentication.
- HTTP only; use Tailscale/ZeroTier/WireGuard for encrypted transport.
- Remote exposes one preferred interface: Wi-Fi/LAN or VPN.
- File exports are capped at 5 MB and use one-time download links.

The MCP surface includes 23 tools covering status, device information, application
inventory, Logcat, crash context, log statistics, application info, PID lookup, pinning,
Service TAGs, capture start/stop, HTTP/S access, HTTP/S export and optional app actions.

### Update checker

- Queries the public GitHub Releases API for `HZX65/SkyLog`.
- A release must contain an `.apk` asset.
- Release notes should include `VersionCode: N`; the app compares that value with its
  installed `BuildConfig.VERSION_CODE`.
- Automatic check every 6 hours, on boot and on app start.
- Posts a notification when a newer release exists.
- Settings → Updates provides **Check now** and **Download APK**.
- Downloads use Android `DownloadManager`; installation is performed by the system package
  installer and requires the user to allow installs from SkyLog.

---

## Architecture

```text
app/src/main/java/com/sky/log/
├── data/          settings, targets, log and connection repositories
├── http/          Root and VPN traffic capture, SOCKS5 relay, protocol parsers
├── mcp/           stateless MCP HTTP server, tools, auth and file downloads
├── privileged/    Root/Shizuku/Sui access, user service, shell helpers
├── service/       foreground Logcat capture service
├── ui/            Compose screens, view model and theme
├── update/        GitHub Releases client, scheduler, receivers and notifier
└── util/          log parsing, export, app actions
```

### Capture ownership

- `LogCaptureService`: owns the logcat process and the log buffer.
- `RootTrafficService`: tries the Root relay and falls back to `SkyVpnService`; owned by
  `TrafficController`.
- `SkyVpnService`: owns the no-root VPN and hev tunnel.
- `LogRepository`: bounded in-memory log ring buffer.
- `HttpRepository`: bounded in-memory connection ring buffer and capture state.
- `UpdateScheduler` / `UpdateCheckReceiver`: six-hour update polling.
- `McpServerService`: optional MCP HTTP server.

### Threading and state

- Logcat and traffic services run outside the UI process.
- Long-running privileged operations are bounded.
- Capture state is exposed through `StateFlow`; Compose collects it with lifecycle-aware
  collectors.
- Connection payload storage is bounded to 1,000 entries and 16 KB per direction to avoid
  unbounded memory growth.

### Rust helper

`rust/skylog-native` is a small JNI `cdylib`:

```text
Java_com_sky_log_http_NativeOriginalDst_getOriginalDst
```

It calls `getsockopt(SO_ORIGINAL_DST)` for IPv4 and `IP6T_SO_ORIGINAL_DST` for IPv6. It is
used only by Root mode; the VPN path does not need it.

Build:

```bash
rust/skylog-native/build-android.sh
```

---

## What is not captured

SkyLog does not claim 100% of all URLs. The following are deliberate limitations:

- HTTPS paths, query strings, headers and bodies are encrypted.
- HTTP/3 request headers and bodies are encrypted.
- HTTP/2/3 are recorded per connection, not per multiplexed stream.
- Root mode captures TCP; UDP/QUIC is captured only in VPN mode.
- IPv6 in VPN mode is not routed.
- Loopback traffic is excluded to avoid redirect loops.
- Shared-UID packages, traffic delegated to another application, and connections outside
  the selected UID are not attributed to the target.
- ECH hides SNI.
- Certificate pinning is not bypassed.

For full plaintext HTTPS/HTTP3, use a MITM CA (not provided) or app instrumentation
(root-only, fragile, and outside SkyLog's default threat model).

---

## Security and privacy

- No analytics, telemetry, crash reporting or remote logging.
- The MCP Bearer token is generated locally and stored in app preferences.
- The GitHub token is **not** embedded in the app; update checks use the unauthenticated
  public Releases API.
- Captured logs and traffic can contain credentials, tokens and personal data. Treat
  `SkyLog.txt` and `SkyHTTP.txt` as sensitive.
- The release keystore and `keystore.properties` are intentionally excluded from git.
- Root mode modifies `iptables` rules. Stop traffic capture from the app before force
  stopping SkyLog; otherwise rules can remain until the next capture start or reboot.
- VPN mode replaces other active VPNs.

---

## Build

Requirements:

- JDK 17
- Android SDK 36
- Android NDK 28.2.13676358
- Rust targets `aarch64-linux-android` and `armv7-linux-androideabi`

```bash
./gradlew testReleaseUnitTest lintRelease assembleRelease
```

Rust helper:

```bash
rust/skylog-native/build-android.sh
```

Release signing reads `keystore.properties` when present. The file and the `.jks` are
git-ignored. For reproducible community builds, use your own keystore.

ABIs are limited in `app/build.gradle`:

```gradle
ndk { abiFilters 'arm64-v8a', 'armeabi-v7a' }
```

---

## Tests

The JVM suite covers:

- Logcat `threadtime`, `threadtime,uid`, `time`, `brief`, assert lines and malformed input.
- Level, query and limit filters.
- Target modes: ALL, PID, APP+TAG and TAG.
- UID parsing (`u0_a123`, `u10_a123`).
- MCP protocol, Bearer auth, HTTP transport, file downloads and resource links.
- HTTP request/status parsing and absolute URLs.
- TLS ClientHello SNI/ALPN parsing.
- QUIC Initial parsing and RFC 9001 HKDF keys.
- SOCKS5 TCP/HTTP, generic TCP and UDP/QUIC relay behavior.

Latest result: **44 tests, 0 failures**; lint **0 errors**.

```bash
./gradlew testReleaseUnitTest
```

---

## Versioning and releases

SkyLog uses `versionName`/`versionCode` in `app/build.gradle`. A GitHub release must:

1. Use a tag such as `v1.6.0`.
2. Include `VersionCode: 9` in the release notes.
3. Attach an APK asset named `SkyLog-1.6.0.apk`.

The update checker compares `VersionCode` first, then semantic `versionName`. Future
releases should increment `versionCode` even if the marketing version is unchanged.

### Changes since 1.5.0

- Fixed dark-mode text that rendered black inside transparent Scaffold/Surface containers.
- Added independent traffic capture, with Root and no-root backends.
- Added Root mode using `iptables` for all TCP, IPv4 and best-effort IPv6.
- Added no-root mode using `VpnService`, `hev-socks5-tunnel` and a local SOCKS5 server.
- Added TCP/UDP generic connection records, HTTP headers/bodies and TLS/QUIC metadata.
- Added QUIC v1 Initial parsing and SNI/ALPN extraction.
- Added `SkyLog.txt` / `SkyHTTP.txt` split exports.
- Added the per-URL block format with `URL`, `Ms`, `Traffic`, `Response Code`, `Header`,
  `Payload` and a closing `=========================`.
- Encrypted and binary payloads are shown as `[Cifrado]`.
- Added Rust `SO_ORIGINAL_DST` helper for IPv4/IPv6.
- Added 23 MCP tools, including HTTP/S read/export and independent traffic control.
- Added GitHub Releases update checker, notification, in-app APK download and system installer permission flow.
- Added a Traffic logs view; traffic-only opens it automatically, both modes keep Service Log with a Traffic button.
- Limited APK ABIs to arm64-v8a and armeabi-v7a.

---

## Third-party components

- Shizuku API — RikkaApps, MIT.
- NanoHTTPD — BSD-style license.
- `hev-socks5-tunnel` — hev, MIT.
- Rust `jni` crate — MIT OR Apache-2.0.

See `THIRD_PARTY_NOTICES.md` for details.
