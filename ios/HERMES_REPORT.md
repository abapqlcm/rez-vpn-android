# REZ VPN — iOS port (SwiftUI / Metal, iOS 16.0+)

Port of the REZ VPN Android app (reference: `ref/kotlin`, web demo v14 in `rezdemo`).
This directory becomes the `ios/` folder of the repository.

Nothing here has been compiled: the port was written and reviewed on a Linux box
without Xcode. Every Swift and Metal file was read and cross-checked
mechanically (brace balance, type names, API labels, Metal function names vs
Swift pipeline lookups, resource names), but the first real compile happens on
the GitHub Actions macOS runner. Expect a handful of trivial fixes there.

## Build

    cd ios && xcodegen generate   # -> RezVPN.xcodeproj (project.yml)
    open RezVPN.xcodeproj         # or: xcodebuild -scheme RezVPN -sdk iphoneos build

CI: `.github-workflow-ios.yml` — move it to `.github/workflows/ios.yml`.
Signing: automatic, needs a team with the Network Extension capability
(`com.apple.developer.networking.vpn.api`), see `RezVPN/RezVPN.entitlements`.
Bundle id `com.rez.vpn`, iPhone portrait only, dark appearance.

## Files

| Path | Lines | From (Kotlin) | What |
|---|---|---|---|
| `RezVPN/RezVPNApp.swift` | 371 | RezActivity.kt | `@main` App, tab host, globe slot, import sheet, `.sswan` open-in / QR / link handling, toast, demo args |
| `RezVPN/Theme.swift` | 450 | Theme.kt, F.kt (icons) | RezColors, Inter Tight `Text.rez()`, RezVector/RezIcon (SVG path parser), buttons |
| `RezVPN/Format.swift` | 67 | F.kt | rate/bytes/duration/clock formatting |
| `RezVPN/UI/HomeScreen.swift` | 462 | HomeScreen.kt | header, status block, stats row, route chain card, traffic card |
| `RezVPN/UI/GlobeView.swift` | 260 | GlobeView.kt | MTKView host (CADisplayLink, low-power 30 fps), FallbackGlobe |
| `RezVPN/UI/ImportScreen.swift` | 526 | ImportScreen.kt | profile import/preview, UIDocumentPicker, link dialog, QR scanner (AVCaptureSession) |
| `RezVPN/UI/ManualProfile.swift` | 121 | ManualProfile.kt | manual IKEv2 profile form |
| `RezVPN/UI/OtherScreens.swift` | 551 | OtherScreens.kt | Routes (profiles + subscriptions), Activity, Settings, Licenses |
| `RezVPN/UI/Components.swift` | 484 | Components.kt, RezForms.kt | neon cards, TrafficGraph, ActionRow, RezDialog, bottom nav |
| `RezVPN/UI/RezForms.swift` | 241 | RezForms.kt | RezTextField, GlassCard, notices, form top bar |
| `RezVPN/Data/VpnManager.swift` | 470 | VpnRepository.kt | NEVPNManager + NEVPNProtocolIKEv2, keychain password, status observer, ping, traffic loop |
| `RezVPN/Data/VpnState.swift` | 126 | VpnUiState.kt | ConnState, VpnUiState, TrafficHistory, `-RezDemoState` parsing |
| `RezVPN/Data/Profiles.swift` | 250 | SswanImporter.kt | `.sswan` JSON → NEVPNProtocolIKEv2 (mapping table below), keychain |
| `RezVPN/Data/Store.swift` | 417 | ProfileStore/Subscriptions.kt | profile store (UserDefaults + Keychain), subscriptions update, RezAppPrefs |
| `RezVPN/Data/SubscriptionLink.swift` | 454 | SubscriptionLink.kt | link → .sswan resolution, panel link password, HTTP |
| `RezVPN/Data/SessionHistory.swift` | 79 | SessionHistory.kt | recent sessions |
| `RezVPN/Data/Locations.swift` | 91 | Locations.kt | server location lookup (profile → geo) |
| `RezVPN/Data/ProfileLocations.swift` | 108 | ProfileLocations.kt | location cache for imported profiles |
| `RezVPN/Data/GeoIp.swift` | 288 | GeoIp.kt | HTTPS GeoIP fallbacks with cache |
| `RezVPN/Data/Cities.swift` | 133 | Cities.kt | known city list (offline fallback) |
| `RezVPN/Data/GeoTables.swift` | 163 | GeoTables.kt | cloud region / ccTLD tables |
| `RezVPN/Data/Pinger.swift` | 58 | Pinger.kt | SOCK_DGRAM ICMP ping |
| `RezVPN/Data/TrafficStats.swift` | 56 | TrafficStats.kt | getifaddrs on utun*/ipsec* |
| `RezVPN/Globe/GlobeRenderer.swift` | 1310 | GlobeRenderer.kt | Metal renderer: earth, atmosphere, orbits, arcs, particles, HUD, background scene |
| `RezVPN/Globe/GlobeConfig.swift` | 92 | GlobeConfig.kt | timings (turn 1.8 s, arc 1.3 s, reveal 1.3 s, hide 0.9 s), colours |
| `RezVPN/Globe/Meshes.swift` | 207 | Meshes.kt | sphere, orbit/path tubes, rings, quads |
| `RezVPN/Globe/GlMath.swift` | 103 | GlMath.kt | matrix/vector helpers |
| `RezVPN/Metal/MetalTypes.swift` | 164 | (GLSL structs) | Swift mirrors of the Metal uniform structs |
| `RezVPN/Metal/GlobeShaders.metal` | 503 | Shaders.kt (GLSL) | 15 vertex/fragment pairs |
| `RezVPN/Metal/SceneShaders.metal` | 430 | SceneShaders.kt (GLSL) | nebula, aurora, sky, mountains, flare, lake, ring aurora |
| `RezVPN/Metal/AuroraScene.swift` | 615 | AuroraScene.kt | offscreen connected scene (baked once, blended over the globe) |
| `RezVPN/Metal/Ktx.swift` | 156 | — | KTX1 (ETC2/EAC) reader for the earth textures |
| `RezVPN/RezVPN.entitlements` | 14 | AndroidManifest | `networking.vpn.api = [allow-vpn]` |
| `project.yml` | 96 | — | XcodeGen spec (Info.plist generated from `info:`) |
| `.github-workflow-ios.yml` | 110 | — | xcodegen + xcodebuild on macos-latest |
| `RezVPN/Resources/` | — | res/ | Assets.xcassets (AppIcon, AccentColor #3FD2FF), Inter Tight TTFs, earth KTX/JPG/PNG, scene JPG/PNG |

Total: 8 873 lines of Swift, 933 lines of Metal, 34 Swift + 2 Metal files.

## What was ported

- **VPN**: `NEVPNManager` + `NEVPNProtocolIKEv2`. `.sswan` mapping: `remote.gateway` → `serverAddress`, `remote.id` → `remoteIdentifier`, `local-[ip,id,data]-auth` → `username` / `identityReference` / `passwordReference` (Keychain), `ike-proposal` → `ikeSecurityAssociationParameters` (encryption/hash/DH in seconds), `esp-proposal` → `childSecurityAssociationParameters`, `local-traffic-selectors`/`remote-traffic-selectors` → `includedRoutes`/`excludedRoutes`, `split-tunneling` → `excludeLocalTraffic`/`excludeDefaultRoute`? (see gaps), `mtu` → `MTU`, `certificates` → `identityData`/`identityDataPassword` (`certificate`/`privateKey` PEM in the file), `strict-certificate-revocation-check` → `revocationCheck`? (see gaps). On Android strongSwan routes by policy; iOS IKEv2 is the system's — the app sets the `NEVPNProtocolIKEv2` fields the platform has.
- **States / animation**: `ConnState` {connecting, connected, disconnecting, disconnected, error, noProfile} → `GlobeMode`; the connect sequence is the renderer's: turn to Iran 1.8 s, arc 1.3 s, scene reveal 1.3 s, Stockholm ring bloom; disconnect hides the scene over 0.9 s. Pulsing dot, chain-node lighting (connecting 1 → 2 after 900 ms, connected +1 per 150 ms up to 4), neon pill reveal via `SceneSignal.level`.
- **Profiles**: import `.sswan` via file picker, QR, link, open-in (document types `org.strongswan.sswan` + `public.data`), manual IKEv2 form; subscriptions with panel links and passwords; delete / select / connect-toggle from the Routes list; profile ordering and `imported` flag as on Android.
- **Traffic / ping / history**: getifaddrs on `utun*`/`ipsec*` (rx/tx totals + rates), ICMP ping to the gateway via `SOCK_DGRAM`, session history (last 20), traffic graph of the last 120 samples.
- **Geo**: profile location → server-location cache → GeoIP over HTTPS (several providers, 30-day cache) → host-name/cloud-region/ccTLD/city fallbacks; Tehran origin 35.69 / 51.39.
- **Rendering**: GLSL → Metal (3D lines → tubes, GL points → instanced billboards/sprites, `gl_PointCoord` → `point_coord`), KTX/ETC2 textures, the connected scene rendered offscreen (`AuroraScene`) and blended over the globe, low-power mode (fewer particles, 30 fps), memory-warning trim, SwiftUI fallback when Metal fails.
- **Demo**: `-RezDemoState connected|disconnected` (CI screenshots) and `-RezPreviewConnected YES` (connected look without VPN).
- **UI**: 24×24 SVG icon set parsed at runtime (M/L/H/V/C/S/Q/T/A/Z), Inter Tight 300–600, dark theme, Arabic/Persian digits not used (English UI like the Android strings).

## Known gaps (platform or scope)

1. **No profile editor.** Android opens strongSwan's `VpnProfileDetailActivity`; iOS has no equivalent. "Edit" shows a toast: delete and re-import.
2. **No IKEv2 log viewer.** Android shows the strongSwan `LogActivity`; iOS does not expose the system IKEv2 log to apps. The button shows a toast.
3. **Per-app / split tunneling and strict revocation** fields of `.sswan` are not mapped (iOS IKEv2 API has no per-app policy); `includedRoutes`/`excludedRoutes` from traffic selectors are set when present.
4. **Traffic counters** are the sum of all `utun*`/`ipsec*` interfaces (iCloud Private Relay etc. also use utun), and `ifi_ibytes/ifi_obytes` are 32-bit on iOS and wrap. Android used `NetworkStatsManager`. Good enough for the UI, not exact.
5. **Ping** via `SOCK_DGRAM` ICMP is unprivileged on iOS 15.4+; on older OS versions it may fail silently → latency shows "–".
6. **Unused resource files**: `Resources/Earth/rez_day_4k.jpg`, `rez_lights_4k.jpg`, `rez_normal_4k.jpg` are not referenced (only the `.ktx` are). XcodeGen copies them into the bundle (~5.8 MB). Delete them if size matters — nothing breaks.
7. **Bundle id / team**: `com.rez.vpn` with Automatic signing; the reviewer must set `DEVELOPMENT_TEAM` in CI (workflow has `xcodebuild ... CODE_SIGN_IDENTITY="" CODE_SIGNING_REQUIRED=NO` for the simulator build — check).
8. **`LSApplicationQueriesSchemes: []`** is empty — the Android app's "open link" intents are not needed on iOS (`UIApplication.open` works without it for http/https).

## Uncertain spots (review first on the Mac)

- `RezVPNApp.swift:280-291` and `OtherScreens.swift:189-192`: `@State` mutated inside `DispatchQueue.main.async` from a background queue — compiles (State has nonmutating set) and works, but SwiftUI may warn "Modifying state during view update" in rare orderings.
- `VpnManager.swift` `loadFromPreferences` completion mutates `@Published state` on an arbitrary queue — purple runtime warning in Xcode 15+ (not a compile error). Same for `resolveLocations` (`geoPending`) and `TrafficHistory.push` from the sampling Task. A `DispatchQueue.main.async` wrapper or `@MainActor` on the class would silence them.
- `Theme.swift` `RezPath` arc→Bézier uses the SVG F.6.5 algorithm with a 90° max segment; zero-radius arcs (`a0 0 ...`) return without drawing (SVG says draw a line). The icon set has none.
- `Metal/Ktx.swift` supports ETC2 RGB8 / EAC RGBA8 / ETC2 RGB8A1 / R11EAC / RG11EAC GL internal formats only (what the bundled earth textures use). Other KTX files throw `unsupportedFormat`.
- `GlobeRenderer.swift` is 1 310 lines ported from a 2 600-line GL renderer; the structure was kept, the GL-state calls replaced by pipelines. Checked by reading; not compiled.

## Fixes applied in the final review pass

- `ShapeStyle.alpha()` (iOS 17) → `Color.opacity()` in Theme/Components (11 sites).
- `onChange(of:)` closures taking a value (iOS 17 two-param form) → iOS 16 zero-arg form (GlobeView, HomeScreen, RezVPNApp).
- `Font.Weight.none` → removed (no such case).
- `import Security` added to Profiles.swift and VpnManager.swift (Keychain calls); `import Foundation` added to Cities.swift and GeoTables.swift.
- `RezPath` number peek used `scanLocation -= 1` (wrong for multi-digit numbers → every icon with a 2-digit coordinate rendered garbage). Replaced by a save/restore peek. All 51 icon paths verified to parse to the end.
- `RezIconShape` called a non-existent `Path.scaled(_:offsetX:offsetY:)` → passes scale/offset into `RezPath.parse` (would not compile).
- `ImportScreen.Source` made `Equatable` (`.animation(value:)` requires it); `RezTextField` argument order at ImportScreen.swift:391.
- `RoutesScreenBridge` / `LogViewerBridge` handlers were never installed (dead Edit/Delete/Connect/Select buttons) → installed in `RoutesScreen.onAppear` / `RezApp.onAppear` following the Kotlin `onSelect/onConnect/onDelete` semantics.
- Duplicate `s2` binding in `StatsRow`; `geo.frame(in:)` captured inside `GeometryReader` before `onChange`.
- `#if canImport(FoundationNetworking)` guard in GeoIp.swift (no effect on iOS).

## Not checked / assumed

- XcodeGen's handling of `.ktx` (unknown extension → copied as resource): expected in bundle root; `Ktx.load` uses `Bundle.main.url(forResource:withExtension:"ktx")`.
- `MTKTextureLoader.newTexture(name:)` with `name` lacking an extension finds `.png/.jpg` — standard behaviour.
- CI workflow assumes `xcodegen` via Homebrew and a simulator destination; signing for device needs the reviewer's team.
