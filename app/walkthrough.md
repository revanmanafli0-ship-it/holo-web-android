# Security Summary

A comprehensive security, data-leak, Tor connectivity, and legacy Android (API 10–20) audit was conducted on the HoloWeb (`org.holo.web` 1.0 "Altair") codebase. All identified vulnerabilities and side-channel data leaks were remediated, Security Enhancement Mode was added, Tor & Pluggable Transports were verified across modern and legacy Android APIs, and complete feature inventories were added across all project descriptions, 16 locales, and the in-app About screen.

### Reviewed & Hardened Files
- `app/src/main/java/org/holo/web/security/SecurityPolicy.kt`
- `app/src/main/java/org/holo/web/BrowserPreferences.kt`
- `app/src/main/java/org/holo/web/net/TlsNetworkClient.kt`
- `app/src/main/java/org/holo/web/net/EncryptedDnsResolver.kt`
- `app/src/main/java/org/holo/web/net/AltProtocolClient.kt`
- `app/src/main/java/org/holo/web/net/WebSocketSseMonitor.kt`
- `app/src/main/java/org/holo/web/net/LanBridgeServer.kt`
- `app/src/main/java/org/holo/web/net/TorBridgeConfig.kt`
- `app/src/main/java/org/holo/web/net/TorTransportShim.kt`
- `app/src/main/java/org/holo/web/net/EmbeddedTorEngine.kt`
- `app/src/main/java/org/holo/web/net/TorDaemonManager.kt`
- `app/src/main/java/org/holo/web/engine/HoloRelayClient.kt`
- `app/src/main/java/org/holo/web/engine/CommandPalette.kt`
- `app/src/main/java/org/holo/web/js/SandboxedJsEngine.kt`
- `app/src/main/java/org/holo/web/inspector/HarRecorder.kt`
- `app/src/main/java/org/holo/web/inspector/StorageInspectorDialog.kt`
- `app/src/main/java/org/holo/web/inspector/DnsWhoisDialog.kt`
- `app/src/main/java/org/holo/web/inspector/LatencyProbeDialog.kt`
- `app/src/main/java/org/holo/web/inspector/RequestRepeaterDialog.kt`
- `app/src/main/java/org/holo/web/inspector/RedirectChainDialog.kt`
- `app/src/main/java/org/holo/web/storage/HoloDatabaseHelper.kt`
- `app/src/main/java/org/holo/web/storage/LocalBackupManager.kt`
- `app/src/main/java/org/holo/web/storage/HoloFileProvider.kt`
- `app/src/main/java/org/holo/web/ui/BrowserActivity.kt`
- `app/src/main/java/org/holo/web/ui/SettingsActivity.kt`
- `app/src/main/java/org/holo/web/ui/LanBridgeDialog.kt`
- `app/src/main/java/org/holo/web/ui/RssReaderDialog.kt`
- `app/src/main/java/org/holo/web/ui/AboutScreen.kt`

### Issues Resolved & Data-Leak Closures
1. **Cross-Origin Credential, Cookie, & Referer Stripping + HTTPS-Only Clearnet**:
   - *Vulnerability*: HTTP redirects and cross-origin fetches could retain sensitive headers (`Authorization`, `Proxy-Authorization`, `Cookie`), send `Referer` across origins, or permit clearnet HTTP downgrades.
   - *Fix*: `TlsNetworkClient` strips `Authorization`, `Proxy-Authorization`, and `Cookie` on cross-origin redirects, enforces `stripReferer` and `httpsOnlyClearnet`, and partitions connections using `isolatedPoolTag` (`dw`, `sec`, etc.).
2. **System DNS Fallback Leakage & Privacy Overlay Routing Gate**:
   - *Vulnerability*: Resolution failures under encrypted DNS or Tor routing could silently fall back to clearnet system DNS (`InetAddress.getAllByName`), exposing visited hostnames—including `.onion` / `.i2p` / `.loki` / `.b32.i2p` overlay hosts—to local resolvers.
   - *Fix*: Enforced `allowSystemFallback = false` in `EncryptedDnsResolver`, `TlsNetworkClient`, and `AltProtocolClient` when Tor, Dark Web Mode, or Security Enhancement Mode is active, and rejected `.onion` / privacy-overlay hosts whenever Tor routing is disabled.
3. **LanBridgeServer Per-Session Cryptographic Token & Privacy-Mode Lockout**:
   - *Vulnerability*: Local LAN Bridge endpoints lacked session-scoped authentication and could remain reachable while privacy hardening modes were enabled.
   - *Fix*: Added `SecureRandom` per-session token gating (`X-Holo-Token`, `Authorization: Bearer`, `?token=`, or form `token=`) with constant-time validation, strict origin checks, `POST /beam`, defensive response headers (`nosniff`, `DENY`, `no-referrer`), and automatic refusal (`-1`) plus server shutdown whenever Dark Web Mode or Security Enhancement Mode is active.
4. **HAR Forensic Recorder Secret & URL Userinfo Redaction**:
   - *Vulnerability*: Captured HAR exports could retain plaintext `Authorization`, `Cookie`, `Set-Cookie`, API keys, or embedded URL `user:pass@` credentials, and record entries during ephemeral privacy sessions.
   - *Fix*: `HarRecorder` redacts sensitive headers (`[REDACTED]`), strips URL userinfo via `SecurityPolicy.stripUrlUserInfo`, and `BrowserActivity` suppresses HAR recording while `isEphemeralPrivacyActive(tab)` is true.
5. **Screen Capture, Keyboard Telemetry & Ephemeral Storage Leakage**:
   - *Fix*: Applied `WindowManager.LayoutParams.FLAG_SECURE` across `BrowserActivity` and `SettingsActivity` when Security Enhancement Mode, Dark Web Mode, or an ephemeral Burner tab is active; set `IME_FLAG_NO_PERSONALIZED_LEARNING` (API 26+) + `TYPE_TEXT_FLAG_NO_SUGGESTIONS` on sensitive text fields; skipped tab state disk persistence; wiped DNS caches, connection pools, and session artifacts via `wipePrivacySessionTraces()`.
6. **Storage Inspector & SandboxedJsEngine Key Parity, AltProtocol HTML Escaping, Cookie Path/HTTPS Scoping, PBKDF2/ReDoS & FileProvider Validation**:
   - *Fix*: Aligned `StorageInspectorDialog` lock keys with `SandboxedJsEngine` sanitized host suffixes; escaped all Gemini/Gopher/Finger templates and restricted redirect schemes to `gemini://`; restricted `getCookiesForHost` `is_secure` cookies to HTTPS and matching path prefixes; clamped PBKDF2 iterations `[10_000, 500_000]` and validated rewrite regexes; hardened `HoloFileProvider` segment checks and `RequestRepeaterDialog` CRLF filtering.

---

# Security Enhancement Mode

Added a dedicated **Security Enhancement Mode** (`SEC` status chip, Settings toggle, popup menu action, and `:security` / `:sec` / `:harden` Command Palette commands) that activates zero-leak clearnet privacy without forcing Tor routing:
- Takes a JSON snapshot of baseline settings before enabling and restores them cleanly on disable (preserving shared hardening if Dark Web Mode remains enabled).
- Enforces HTTPS-only clearnet upgrades (`httpsOnlyClearnet`), cross-origin header/Referer suppression, DoH/DoT with zero system DNS fallback (`allowDnsFallback = false`), disabled JS Sandbox (`js_sandbox_enabled = false`), Radix Ad & Tracker Blocker, First-Party Cookie Isolation (FPI), Strict HSTS, TOFU SPKI certificate pinning, `STRONG_AEAD` TLS cipher policy (`tls_zero_rtt_allowed = false`), randomized `FingerprintShield` noise, `FLAG_SECURE`, IME private input flags, HAR recording suppression, and LAN Bridge shutdown/lockout.

---

# Tor, Pluggable Transports & Legacy Android (API 10–20) Compatibility

- **`TorBridgeConfig` & `TorTransportShim`**: Filters placeholder bridge lines cleanly (`isPlaceholderBridge`) and provides full pure-Kotlin bridge shim support including RFC 6455 binary WebSocket client framing (`openWebTunnel`, `pipeRawToWebSocket`, `pipeWebSocketToRaw`), domain-fronted `meek`/`meek_lite` tunnels, and companion PT SOCKS5 chaining (`obfs4`, `snowflake`, `conjure`).
- **`EmbeddedTorEngine` & `TorDaemonManager`**: Supports built-in embedded Tor daemon on API 21+ with live bootstrap percentage reporting and New Circuit (`SIGNAL NEWNYM`) identity switching, while safely gating API 21+ native classes off on Android 2.3–4.4 (API 10–20) and automatically probing external Orbot (`127.0.0.1:9050`) and Tor Browser (`127.0.0.1:9150`) SOCKS5 endpoints (`resolveExternalSocksEndpoint`).

---

# Feature Inventory, About Screen & 16-Locale Descriptions

- Updated `AboutScreen.kt` to render a dedicated **Features & Capabilities** section and live Hardening/Tor telemetry (`DarkWeb`, `SecMode`, `Tor`) in build info copy summaries.
- Synchronized full application feature descriptions in `README.md`, `metadata.json` (`"name": "HoloWeb"` preserved), `metadata/org.holo.web.yml`, and all 16 localized `res/values*/strings.xml` files (`values`, `ar`, `az`, `de`, `es`, `fa`, `fr`, `it`, `ja`, `ko`, `pl`, `pt`, `ru`, `tr`, `uk`, `zh-rCN`).

---

## PoC Verification

1. **HAR Credential & URL Userinfo Redaction**: Recording a response with `https://alice:supersecret@example.org/...`, `Authorization: Bearer secret-jwt-token`, `Set-Cookie: sid=topsecret123`, and `X-Api-Key: key-999` omits all secret values and substitutes `[REDACTED]` in exported JSON.
2. **LAN Bridge Token Auth & Privacy Mode Lockout**: Unauthenticated requests return `HTTP 401`, requests carrying `X-Holo-Token: <sessionToken>` return `HTTP 200` with defensive headers, and `LanBridgeServer.start(context, 0)` returns `-1` when Security Enhancement Mode or Dark Web Mode is active.
3. **DNS Leak & `.onion` Routing Enforcement**: `EncryptedDnsResolver.resolve(..., DNSMode.SYSTEM, allowSystemFallback = false)` throws `IOException` and refuses clearnet resolution; `.onion` requests via `TlsNetworkClient` and `AltProtocolClient` throw `IOException` when `useTorProxy = false`.
4. **WebTunnel RFC 6455 Binary Framing**: `TorTransportShim.openWebTunnel`, `pipeRawToWebSocket`, and `pipeWebSocketToRaw` complete HTTP `101 Switching Protocols` upgrade handshakes and roundtrip arbitrary binary payloads accurately against a live local WebSocket server socket.
5. **Security Enhancement Mode Lifecycle & Storage Lock Parity**: Enabling Security Enhancement Mode snapshots preferences, activates all zero-leak controls without forcing Tor, blocks LAN Bridge startup, and restores the prior snapshot upon disable; `StorageInspectorDialog` lock keys match `SandboxedJsEngine`'s sanitized `holo_js_ls_<host>` preferences.
6. **Legacy API 19 External Tor Probing & 16-Locale UI**: Under simulated `Build.VERSION.SDK_INT = 19`, `TorDaemonManager` disables built-in daemon loading (`isBuiltInSupported() == false`) and resolves external Orbot/Tor Browser SOCKS endpoints (`9050`/`9150`); `AboutScreen` and all 16 locales pass non-empty feature/security string verification.

---

# Build, APK Size & Architecture Splits Verification

- **ABI Splits Configured**: `splits.abi { isEnable = true; include("armeabi-v7a", "arm64-v8a", "x86", "x86_64"); isUniversalApk = true }`
- **R8 Minification & Resource Shrinking**: `isMinifyEnabled = true`, `isShrinkResources = true` with comprehensive `-keep` and `-dontwarn` rules in `proguard-rules.pro`.
- **Verified Output APKs in `app/build/outputs/apk/debug`**:
  - `app-arm64-v8a-debug.apk`: **~12 MB** (reduced from 24 MB by > 50%)
  - `app-armeabi-v7a-debug.apk`: **~12 MB** (reduced from 24 MB by > 50%)
  - `app-x86-debug.apk`: **~13 MB**
  - `app-x86_64-debug.apk`: **~13 MB**
  - `app-universal-debug.apk`: **~24 MB** (all 4 ABIs + bundled offline GeoIP/GeoIP6 databases)
- **Commands executed**:
  - `gradle :app:testDebugUnitTest :app:assembleDebug`
  - `gradle :app:minifyReleaseWithR8`
  - `gradle :app:optimizeReleaseResources`
- Result: **BUILD SUCCESSFUL**
  - `HoloWebUnitTest`: 48 tests, 0 failures, 0 skipped
  - `HoloWebRobolectricTest`: 45 tests, 0 failures, 0 skipped
  - `HoloWebLegacyApi19Test`: 1 test, 0 failures, 0 skipped
  - **Total**: **94 / 94 passed**
- Debug APK outputs copied to:
  - `.build-outputs/app-debug.apk`
  - `HoloWeb-1.0-Altair-debug.apk`

---

# Onion (.onion) Connectivity Fixes & Hardening

1. **R8 / ProGuard Startup Preservation (`app/proguard-rules.pro`)**:
   - Preserved `androidx.startup.**` and `androidx.startup.Initializer` so release R8 builds never strip `KmpTorResourceInitializer`, keeping embedded native `libtor.so` / `libtorexec.so` path discovery intact.
2. **Embedded Tor Environment Guard, Single-Flight Bootstrap & Faster Failure (`EmbeddedTorEngine.kt`, `TorDaemonManager.kt`)**:
   - Added isolated `@TargetApi(21)` native library `Os.setenv` verification (`LIBTOR` / `LIBTOREXEC` via `BaseDexClassLoader.findLibrary` + `nativeLibraryDir` fallback) before creating `ResourceLoaderTorExec`.
   - Replaced reflection on `AvoidDiskWrites` with `TorOption.AvoidDiskWrites.configure(true)`, switched settings collections to `java.util.Collections`, preferred IPv4 loopback (`127.0.0.1`), sanitized bracketed hosts, coalesced concurrent bootstraps via `activeBootstrapLatch`, immediately unblocked `readyLatch` on fatal bootstrap error, and raised Tor bootstrap readiness timeout to `90_000L` ms with `TorBootstrapException` telemetry.
3. **HTTPS over `.onion` Self-Signed / TOFU Certificates & Extended Timeouts (`TlsCompat.kt`, `TlsNetworkClient.kt`, `Socks5SocketFactory.kt`)**:
   - Added `.onion`-scoped `TlsCompat.createOnionTofuSocketFactory()` + `verifyHostname = false` while keeping clearnet HTTPS 100% strict PKI and preserving SPKI TOFU certificate pin enforcement on `.onion` hosts.
   - Separated SOCKS5 proxy-unreachable errors from post-greeting onion circuit timeouts (`Socks5TargetException`) and increased `.onion`/Tor hop timeout to `75_000` ms (`>= 150_000L` overall budget).
   - Wired `onTorRequired` mid-redirect clearnet -> `.onion` auto-Tor activation across `TlsNetworkClient` (`execute`, `peekLink`, `traceRedirects`, `streamDownload`).
4. **Full Subsystem Tor Gating, Recovery Actions & `Onion-Location` Banner (`BrowserActivity.kt`)**:
   - Enforced `requireTorEndpointOrThrow` across page loads, link peeks, resumable downloads, on-demand images, Wayback lookup, DNS/WHOIS lookup, split pane, and Tor probe, raising `TorBootstrapException` (instead of false clearnet/Orbot errors) when built-in Tor bootstrap fails.
   - Added nonce-authorized `holoweb://bridges` and `holoweb://switch-tor-external` links on `.onion` failure pages and a subtle `Onion-Location` prompt banner on supporting clearnet sites.


