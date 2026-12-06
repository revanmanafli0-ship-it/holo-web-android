# HoloWeb

**HoloWeb 1.0 ("Altair")** is an independent, open-source Android web browser inspired by the classic **Android 4.x Holo** design language, engineered with zero AndroidX, AppCompat, Material, Firebase, or Play Services runtime dependencies.

## Features

- **Authentic Holo UI (API 10–36):** Pure AOSP `Activity` / `View` / `Canvas` interface featuring Holo Dark & Holo Light themes, OLED / E-Ink Ultra Eco high-contrast mode, classic tab strip, 2dp progress indicator, configurable top/bottom toolbar, and hardware key support (`MENU`, `SEARCH`, `BACK`, Volume-key scrolling).
- **Custom HTML5 / CSS3 Renderer & Reading Suite:** Viewport-culled native Canvas layout and text flow engine (`HtmlParser`, `CssEngine`, `HoloRenderSurfaceView`) with Reader Mode, Paginated E-Book mode, Split-Pane dual view, Classic Web & Desktop profiles, Markdown / Plaintext / Pretty-JSON-XML Tree viewers, On-Demand & Data-Saver RGB565 bitmap budgeting, automatic RAM tab hibernation, and System Text-to-Speech (`:tts`) voice reading.
- **Tor Network Engine, Bridges & Dark Web Mode:** Built-in Tor daemon & external Orbot / Tor Browser SOCKS5 (`127.0.0.1:9050` / `9150`) support on legacy and modern Android, Pluggable Transports (`obfs4`, RFC 6455 HTTPS `WebTunnel`, `Snowflake`, `meek`, `conjure`) + custom bridge lines (`:bridges`), automatic `.onion` routing, one-tap New Tor Circuit, and Dark Web Mode (`:darkweb`) for zero-trace hardened onion browsing.
- **Zero-Leak Security Enhancement Mode & Network Hardening:**
  - **Security Enhancement Mode (`SEC` / `:security`):** Hardens clearnet privacy without forcing Tor — enforces HTTPS-only clearnet upgrades, cross-origin `Authorization`/`Cookie`/`Referer` stripping, DoH/DoT encrypted DNS with system DNS leak blocking, JavaScript disabled/sandboxed, First-Party Cookie Isolation (FPI), Strict HSTS & TOFU SPKI certificate pinning, Strong AEAD cipher suites (TLS 1.3/1.2, 0-RTT disabled), `FLAG_SECURE` screen protection, private IME (`IME_FLAG_NO_PERSONALIZED_LEARNING` / `NO_SUGGESTIONS`), ephemeral cache/pool/HAR wiping, and `HarRecorder` secret header & URL userinfo redaction.
  - **Privacy & Blocking:** Domain Radix-tree Ad & Tracker Blocker (`DomainRadixBlocker`) + custom CSS/URL rules, query tracking parameter stripper (`utm_*`, `fbclid`, etc.), IDN homograph spoof detection, Canvas & Hardware Fingerprint Noise Shield (`:fp`), Burner tabs, Incognito tabs, and Cookie/localStorage read-only locks.
- **Alternative Protocols, Forensics & Power Tools:**
  - Native `gemini://`, `gopher://`, and `finger://` client (`AltProtocolClient`) with TOFU & zero-leak DNS checks.
  - Built-in Forensics & DevTools: TLS & Socket Dump (`:tls`), DoH/DoT DNS & WHOIS/RDAP inspector (`:dns`), Latency & TTFB Probe (`:ping`), Tech Stack Fingerprinter (`:stack`), SRI & Mixed Content Auditor (`:sri`), Passive Link/Endpoint Recon (`:links`), Live CSS/DOM Inspector (`:inspect`), HTTP Request Repeater (`:replay`), Redirect Chain Inspector (`:redirects`), WebSocket/SSE Monitor (`:ws`), HTML Table CSV/JSON Exporter (`:csv` / `:json`), Code Block Extractor (`:code`), Page Diff (`:diff`), Clipboard Diff (`:clipdiff`), Full-Page Canvas Screenshot (`:screenshot`), Canvas QR Scanner/Generator (`:qr`), Hash/Base64/Hex utility (`:hash`), and per-site docked Scratchpad Notes (`:note`).
- **Offline Vault, Bridges & Backups:** Save full offline archives in `.mht` and `.warc` formats with full-text search, manage Tampermonkey-compatible userscripts (`:scripts`) and RSS/Atom feeds (`:rss`), jump via Command Palette (`:help`) & Vimium link hints, beam tabs via a token-authenticated LAN Bridge & File Server (`LanBridgeServer`) or self-hosted HoloRelay (`HRW1`) transcoding bridge, save multi-tab Workspace Snapshots, and export/import AES-256-CBC + HMAC-SHA256 encrypted `.holobackup` files.
- **16-Language Localization:** Automatic system locale detection with English fallback across 16 languages (`az`, `tr`, `en`, `ru`, `de`, `fr`, `es`, `pt`, `it`, `fa`, `ar`, `uk`, `pl`, `ja`, `ko`, `zh-CN`), full RTL mirroring, and bundled Noto fallback fonts.

## Application Size & Architecture Splits

HoloWeb is engineered with zero heavy runtime UI libraries (no AndroidX UI, Material, or Play Services), keeping the **core browser engine at only ~2 MB**.

The download size depends on whether you install a per-architecture split APK or the single universal package:

- **Per-ABI Split APKs (~10–12 MB):**
  - `app-arm64-v8a-*.apk` (~12 MB): For modern 64-bit Android smartphones and tablets.
  - `app-armeabi-v7a-*.apk` (~12 MB): For older Android 2.3–4.4 devices and 32-bit hardware.
  - `app-x86-*.apk` / `app-x86_64-*.apk` (~13 MB): For Intel/AMD Android emulators and x86 devices.
  *Each split APK contains only the native Tor binary needed for that device, reducing download size by over 50%.*

- **Universal APK (~24 MB):**
  - Bundles all four native architectures (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) and offline Tor GeoIP databases.
  - Guarantees one-click offline installation across any Android device (API 10–36) without needing to inspect the CPU architecture.

- **Universal APK Size Breakdown:**
  - **Core Browser & Holo Engine:** ~2 MB (Native Canvas renderer, HTML5/CSS3 parser, SQLite DB, Radix adblocker, forensic devtools, cryptography).
  - **Embedded Tor Native Daemons (`libtor.so` across 4 ABIs):** ~17.5 MB.
  - **Offline Tor GeoIP & GeoIP6 Databases:** ~4.5 MB.

## Build & Test

```bash
# Build universal and per-ABI split APKs
gradle assembleDebug

# Build release APKs with R8 optimization & resource shrinking
gradle assembleRelease

# Run complete test suite (90 unit & Robolectric tests)
gradle :app:testDebugUnitTest
```

## License & Copyright

- **Client Application (`org.holo.web`):** Licensed under the **GNU General Public License v3.0 (GPL-3.0-or-later)**.
- **HoloRelay Bridge Spec:** **GNU Affero General Public License v3.0 (AGPL-3.0-or-later)**.
- **Copyright:** © 2026 **Revan Manaflı** (`revanmanafli0@gmail.com`).
