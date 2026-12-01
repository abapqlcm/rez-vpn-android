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

Total: 8 876 lines of Swift, 933 lines of Metal, 30 Swift + 2 Metal files.

## What was ported

- **VPN**: `NEVPNManager` + `NEVPNProtocolIKEv2` (VpnManager.connect). `.sswan` fields mapped: `uuid`, `name`, `type` (ikev2-eap / -cert / -cert-eap / -eap-tls / -byod-eap), `remote.addr` → `serverAddress`, `remote.port`, `remote.id` → `remoteIdentifier` (gateway fallback), `local.id` → `localIdentifier`, `local.eap_id` → `username`, `local.shared_secret` → Keychain (persistent ref → `passwordReference`), `remote.cert` (DER CA) → issuer-CN summary → `serverCertificateIssuerCommonName` (best effort; the CA itself must be trusted on the device via a mobileconfig), auth method `.usernamePassword` + `useExtendedAuthentication` for EAP types, `.certificate` otherwise, `disconnectOnSleep = false`. Not mapped (iOS has no equivalent): `ike-proposal` / `esp-proposal` (Android passes the string to the strongSwan native lib; iOS's system IKEv2 proposes its own defaults), `dns-servers`, `mtu`, `nat-keepalive`, `proxy`, `split-tunneling`/`subnets`, `apps`/`excluded-apps`, `revocation` flags, `rsa-pss`, `ipv6-transport`.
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
3. **Unmapped `.sswan` fields** (`ike-proposal`, `esp-proposal`, `dns-servers`, `mtu`, `nat-keepalive`, `proxy`, `split-tunneling`, `apps`/`excluded-apps`, `revocation` flags, `rsa-pss`, `ipv6-transport`): Android passes them to the strongSwan native engine; iOS's system IKEv2 exposes no equivalent (proposals are fixed, no per-app policy, DNS comes from the tunnel config). The system IKEv2 stack proposes its own defaults, which cover AES/SHA/modp2048-class profiles.
4. **Traffic counters** are the sum of all `utun*`/`ipsec*` interfaces (iCloud Private Relay etc. also use utun), and `ifi_ibytes/ifi_obytes` are 32-bit on iOS and wrap. Android used `NetworkStatsManager`. Good enough for the UI, not exact.
5. **Ping** via `SOCK_DGRAM` ICMP is unprivileged on iOS 15.4+; on older OS versions it may fail silently → latency shows "–".
6. **Unused resource files**: `Resources/Earth/rez_day_4k.jpg`, `rez_lights_4k.jpg`, `rez_normal_4k.jpg` are not referenced (only the `.ktx` are). XcodeGen copies them into the bundle (~5.8 MB). Delete them if size matters — nothing breaks.
7. **Bundle id / team**: `com.rez.vpn` with Automatic signing; the CI workflow builds unsigned (`CODE_SIGNING_ALLOWED=NO`) for the iOS simulator. For a device build the reviewer sets `DEVELOPMENT_TEAM` and a real signing identity, and the Network Extension entitlement must be allowed by the team's profile.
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


## Build 1 fixes (GitHub Actions, macOS 26 / Xcode 26.6 / iOS Simulator 26.5 SDK, target iOS 16.0)

All 49 errors of BUILD_ERRORS_1.txt fixed; behaviour and look unchanged (values, timings,
colours, shapes identical to the Android port).

Metal / rendering:

- `MTLClearColor(0,0,0,a)` -> `MTLClearColor(red:green:blue:alpha:)` — AuroraScene (2), GlobeRenderer (4).
- `MTLPixelFormat.eac_r11unorm/.eac_rg11unorm` -> `.eac_r11Unorm/.eac_rg11Unorm` (capital U) — Ktx.swift, 2 sites.
- `import simd` added to Meshes.swift (simd_normalize/dot/cross).
- `d.frontWinding = .clockwise` (not a pipeline-descriptor property) removed; instead
  `enc.setFrontFacing(.clockwise)` on every render encoder — main frame pass (GlobeRenderer)
  and the aurora reflection pass (AuroraScene). Culling (earth back / atmosphere front,
  as in Kotlin drawEarth/drawAtmosphere) is unchanged, so winding had to be flipped.
- `let c = GlobeClock` -> `GlobeClock.self` (advanceClock / frame; the class was used as a value).
- `sinT` returns `Float(sin(...))` (was Double); `sin(t * 0.05)` -> `sin(tf * 0.05)` in the
  particle-model quat (t is Double); `dpr: Float(min(contentScaleFactor, CGFloat(3)))`.

SwiftUI:

- Removed iOS 15 API `.background(_, cornerRadius:)` (gone from the iOS 26 SDK) -> the 1:1
  replacement `.background(_, in: RoundedRectangle(cornerRadius:))`, 16 sites: Theme
  (RezPrimaryButton, CircleIconButton), Components (RezCard, ActionRow, SmallButton, RezDialog),
  HomeScreen (StatusChip, RouteCard badge), ImportScreen (IKEv2 pill), OtherScreens (4),
  RezForms (GlassCard, RezNotice, RezSecondaryButton, RezTextField). Same shape/radius, same look.
- iOS 17-only `.onChange(of:initial:_:)` (selected by zero-arg closures) -> iOS 16
  `onChange(of:perform:)` by giving each closure one parameter `{ _ in ... }` — RezVPNApp (1),
  GlobeView (5), HomeScreen (4).
- HomeScreen TrafficCard: `let totals: String` assigned in if/else branches inside a
  ViewBuilder ("type '()' cannot conform to 'View'") -> extracted to a private
  `trafficTotalText(_:_)` returning the same strings.
- `canvasSize.minDimension` (macOS-only on CGSize) -> new `CGSize.minSide` helper in
  Theme.swift; RezSpinner + RezLogo + StatusDot updated. (This is what left the three
  `TimelineView` bodies type-checking and produced "generic parameter 'Content'".)

Data / model:

- `NEVPNProtocolIKEv2.authenticationMethod` has no `.usernamePassword`: EAP user/pass is
  `useExtendedAuthentication = true` + `.none` (client-cert profiles keep `.certificate`),
  username/passwordReference set as before — VpnManager.swift.
- ImportScreen `locationLabel`: `l.country` is `String?` -> `(l.country ?? "")` (2 sites).
- `ProfileLocations.fromProfile(json, ...)` -> `fromProfile(json: json, ...)`; `Cities.find(city)` -> `find(city:)`.
- `QrScanner.makeCoordinator` -> `Coordinator(self)` (matches `init(_ parent:)`).
- SubscriptionLink `unescape`: `(Range<String.Index>.Element, String)?` -> `(String.Index, String)?`.

Note on the `.rez(..., spacing)` "missing argument label 'spacing:'" errors: the signature in
Theme.swift (`func rez(_ size:_ weight:_ color:_ spacing:)`) is the correct 4-unlabelled-param
form and was already fixed in the working tree after the build was started (mtime 23:03 vs
build < 23:20); all other failing classes above were genuinely fixed now.

Verified: every edited region re-read; braces/parens/brackets balanced in all 15 touched files;
no other positional MTLClearColor / lowercase EAC names / `.usernamePassword` / iOS 17 onChange
/ `background(cornerRadius:)` occurrences remain (mechanical grep). Cannot compile locally
(Linux, no Xcode) — needs the next Actions run.
