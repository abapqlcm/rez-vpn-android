# REZ VPN for Android — implementation notes

Base: strongSwan Android client (`src/frontends/android`), GPLv2. The strongSwan
Java/C core (VpnService, VpnStateService, charon, libipsec, profile import,
certificates, settings, log, quick settings tile) is unchanged in behaviour.
The new UI is Kotlin + Jetpack Compose; the globe is OpenGL ES 2.0.

## 1. Implemented features

* Main screen (Home): header (REZ / VPN ring logo with subtle breathing, status
  pill, settings gear), orbit globe, status block, 4 statistics (Latency,
  Download, Upload, Session), route profile card with the Device → IKEv2 →
  Endpoint → Internet chain (lights up with the real connection progress),
  Live Traffic card (current speeds, totals received/sent, 2-series graph),
  bottom navigation (Home / Routes / Activity / Settings).
* Globe layers (independently switchable, `Layers` bit mask): space background,
  ambient particles, Earth surface (day texture, lighting/shadow), city lights,
  network links + city nodes, atmosphere shell + bloom halo (breathing), core
  glow + pulse rings, 3 inclined orbit tubes with flowing light, nodes moving
  along the orbits with short trails, HUD rings/axis/ticks/markers, route arc
  Tehran → server with pulse rings and travelling head.
* States: no profile, disconnected, connecting, connected (SECURE),
  disconnecting, error (with strongSwan's error text and retry countdown).
* On connect the globe turns to Iran (Tehran faces the viewer, north up) and
  draws the arc to the server location; manual profiles only turn to Iran.
* Routes: real profiles from strongSwan's database (incl. managed profiles),
  select / connect / edit / delete, import via .sswan file, QR code (ZXing),
  subscription (https) link, or manual creation (strongSwan's editor).
* Activity: current session (duration, speeds, latency, bytes, packets, graph),
  history of finished sessions recorded on the device, link to the log.
* Settings: strongSwan settings, CA certificates, full profile manager, log,
  low power animation switch, open source licenses (NASA imagery credit).
* Persistent notification while connected: "Connected · <profile>" with
  "↓ x.x MB ↑ y.y MB", refreshed every 2 s.

## 2. Files created

```
src/frontends/android/app/src/main/java/org/strongswan/android/rez/
  RezActivity.kt              Compose activity, tabs, import sheet/flows, QR, link dialog
  RezLicensesActivity.kt      licenses and credits
  data/VpnRepository.kt       binds VpnStateService, state mapping, traffic sampler,
                              ping loop, profile list/selection, session recording
  data/ProfileLocations.kt    imported-profile flag + server location (+ city table)
  data/Pinger.kt              ICMP echo via /system/bin/ping
  data/SessionHistory.kt      local session history
  globe/GlobeConfig.kt        AnimationConfig (timings) + VisualPreset per state
  globe/GlobeRenderer.kt      GLSurfaceView.Renderer: all layers, state blending
  globe/GlobeView.kt          GLSurfaceView (Choreographer driven), Compose wrapper,
                              Compose Canvas fallback
  globe/Shaders.kt            GLSL ES 1.00 ports of the v12 three.js materials
  globe/Meshes.kt             sphere / tube / ring geometry, GPU buffers
  globe/GlMath.kt             allocation-free quaternion/matrix helpers
  ui/Theme.kt                 palette, Inter Tight, icons (v12 SVG paths)
  ui/Components.kt            formatting, cards, live traffic graph
  ui/HomeScreen.kt            Home
  ui/OtherScreens.kt          Routes, Activity, Settings
app/src/main/assets/earth/    rez_day_4k.jpg, rez_lights_4k.jpg (NASA EO derived),
                              rez_mask_2k.png (land mask from the day map + procedural clouds)
app/src/main/assets/licenses/InterTight-OFL.txt
app/src/main/res/font/inter_tight_{300,400,500,600}.ttf
app/src/main/res/xml/rez_file_paths.xml
app/src/main/res/mipmap-xxhdpi, mipmap-xxxhdpi, drawable-xxhdpi (new densities)
.github/workflows/android-apk.yml
README.md (REZ), README.strongswan.md (original), docs/REZ_IMPLEMENTATION.md
```

## 3. Files modified

```
src/frontends/android/build.gradle            Kotlin 2.4.21 + Compose compiler plugin
src/frontends/android/app/build.gradle        compose plugin, applicationId com.rez.vpn,
                                              minSdk 24 (Compose), Java 17, Compose deps,
                                              -PrezSkipNative switch
src/frontends/android/.gitignore              .kotlin/
app/src/main/AndroidManifest.xml              RezActivity launcher, licenses activity,
                                              FileProvider, provider authority from
                                              applicationId, ZXing orientation, GLES2
app/src/main/jni/libandroidbridge/backend/android_service.{c,h}
                                              TUN byte/packet counters (atomic)
app/src/main/jni/libandroidbridge/charonservice.c   JNI getTrafficCounters()
logic/CharonVpnService.java                   native decl, notification traffic + refresh,
                                              intents open RezActivity
logic/StrongSwanApplication.java              VpnRepository.init()
data/LogContentProvider.java                  authority from applicationId
ui/VpnProfileImportActivity.java              records import + location, opens RezActivity
ui/VpnTileService.java                        opens RezActivity
res/values*/strings.xml (app name), res/values/colors.xml, res/values/styles.xml,
launcher + notification icons (REZ ring)
scripts/test.sh                               ANDROID_GRADLE_TASKS / ANDROID_GRADLE_ARGS
.github/workflows/*                           upstream workflows removed
```

## 4. Rendering architecture

A full-screen `GLSurfaceView` sits behind the Compose UI. Compose reports the
bounds of the globe slot; the renderer maps a 30° perspective camera into that
slot (projection post-multiplied with a slot→screen NDC transform) so glows can
extend past the slot without clipping. Draw order: Earth (opaque, depth write)
→ additive layers with depth test (particles, links, city dots, atmosphere
shell, bloom billboard, HUD axis, orbit tubes, HUD rings/ticks, route arc,
surface pulse rings, one batched point-sprite draw for nodes/trails/markers)
→ core billboard + rings without depth test → the space gradient composited
*under* everything with `ONE_MINUS_DST_ALPHA` (same result as the transparent
WebGL canvas over the CSS background of the demo; falls back to drawing the
background first when the surface has no alpha). The Earth shader is a direct
port of the v12 shader including sRGB decode/encode. All meshes/textures are
created once; per frame only uniforms and one small sprite buffer are updated
(no allocations). If GL setup fails, a Compose Canvas fallback globe is shown.

## 5. Animation system

`GlobeClock` (process singleton) holds the elapsed time and all phases (Earth
spin, node phases, HUD phase, arc progress…). Phases are integrated with the
frame delta (clamped after pauses), so speed changes never jump and nothing
restarts on recomposition, state change, tab change or activity recreation.
State levels (`conn`, `on`, `turn`) ramp towards targets (0.6 s activate,
0.8 s connected, 1.6 s calm-down, 2.5 s turn, 1.8 s arc). Visual values come
from `GlobePresets` (DISCONNECTED / CONNECTING / CONNECTED) blended by these
levels. Timings (`AnimationConfig`): Earth 60 s, orbits 20/30/45 s, HUD 40 s,
breathing 4 s idle / 2.5 s active, core pulse 1.5 s connecting / 3 s connected.
Rendering is driven by Choreographer only while the activity is resumed and
Home is visible; low power mode renders every second vsync, drops particles and
links, uses a coarser sphere and half-resolution textures (auto-enabled in
battery saver).

## 6. VPN integration

`VpnRepository` binds `VpnStateService` and maps State/ErrorState to
NO_PROFILE / DISCONNECTED / CONNECTING / CONNECTED / DISCONNECTING / ERROR.
Connect = strongSwan's `VpnProfileControlActivity` (START_PROFILE: VPN
permission, password prompt, notification permission); disconnect =
`VpnStateService.disconnect()`. Taps while connecting cancel, so no parallel
attempts. Statistics: `CharonVpnService.getTrafficCounters()` returns
plaintext bytes/packets written to / read from the TUN device for the current
connection (reset when a connection is initiated), sampled every second
(EMA-smoothed rates, 60-sample ring buffer). Latency: ICMP echo to the server
through the tunnel every 4 s while the UI is visible.

## 7. State transitions

idle → connecting: pill/label switch immediately, activity level ramps up in
0.6 s (core pulse, brighter orbits, moving nodes with trails, breathing
atmosphere, HUD faster), globe turns to Iran in 2.5 s, then the arc draws.
connecting → connected: "connected" level ramps in 0.8 s (stable core,
brighter atmosphere, links), arc head loops, chain lights up, stats/graph go
live. connected → disconnecting → disconnected: everything ramps down over
1.6 s, arc fades in 1 s, globe slerps back into its idle spin (2.5 s).
Error: same calm-down, error text + retry countdown in the status line.

## 8. Missing backend capabilities

* strongSwan exposes no traffic statistics → added native TUN counters (they
  count plaintext IP bytes inside the tunnel, not ESP/UDP overhead).
* No latency measurement in strongSwan → ICMP echo through the tunnel; shows
  "–" if the server doesn't answer ping.
* No server location in strongSwan profiles → optional `"location"` object in
  the .sswan JSON, otherwise a known city name in the profile name/host
  (offline table), otherwise GeoIP of the server address. Manual profiles have
  no location.
* No connection history → recorded locally by the app (only sessions that end
  while the app process exists).
* No automatic route selection → the route card shows IMPORTED/MANUAL instead
  of "AUTO" (spec: don't claim features that don't exist).

## 9. Limitations

* Debug build only (unsigned for release); application id `com.rez.vpn`.
* minSdk raised 23 → 24 (required by Compose 1.12).
* Cloud layer of the demo came from an unlicensed texture; replaced by a
  procedural cloud mask (subtle difference).
* Point sprite sizes are clamped to the GPU's maximum point size.
* No QR scanner on devices without camera (other import paths work).

## 9b. Update 2026-11-30 (real phone feedback)

* **Server location / route arc**: profiles without a location (e.g. the
  server is an IP address) are located with GeoIP (`data/GeoIp.kt`): DNS →
  public IP → HTTPS GeoIP services in turn (ipwho.is, GeoJS, IP.SB, ipapi.co,
  ipinfo.io), cached per host (30 days; failures retried after 10 min and
  again through the tunnel once connected).  Offline fallbacks: cloud region
  codes in the host / reverse DNS name (`eu-north-1` → Stockholm), city names,
  ccTLD → country level location.  Applies to imported profiles (manual
  profiles still show no location, as specified).  The import screen shows and
  stores the location.  Subtitle: "Stockholm • IKEv2".
* **Route arc**: thicker core tube with flowing pulses (also while
  connecting) + a wide soft glow tube + a larger glowing head.
* **Earth**: Blue Marble NG *with topography and bathymetry* (July) at 8192 ×
  4096, ETC2 compressed with full mip chain (KTX 1.1; levels above
  GL_MAX_TEXTURE_SIZE are skipped, low power mode drops one level); relief
  normal map 4096 × 2048 (east/north/up) computed from the NASA/GEBCO_08
  topography + bathymetry maps; city lights 4K ETC2; 2K mask (water for
  specular, land, procedural clouds).  Shader: real sun lighting with a soft
  terminator and reddening, relief shading, sun glint + sky reflection on
  water, night side city lights, limb in-scattering, REZ rim glow.  OpenGL ES 3
  context (ETC2) with ES 2 fallback (4K JPEG day map, no relief).  Textures are
  rebuilt with `src/frontends/android/tools/earth/build_textures.py`.
* **Notification**: adaptive units (B/KB/MB/GB) and the chronometer keeps the
  connection start time (it restarted on every 2 s refresh before).
* **Import**: `VpnProfileImportActivity` keeps all parsing, validation and
  certificate handling but renders the REZ Compose screen
  (`ui/ImportScreen.kt`): profile card (name, server, GeoIP location, type),
  username, password with show/hide, warnings, certificates, Import button.
  QR and subscription links use the same screen; the link dialog, delete
  confirmation and the new manual entry screen (`RezManualProfileActivity`,
  IKEv2 EAP; "Advanced settings & certificates" opens strongSwan's editor) are
  REZ styled.  strongSwan's dialogs (password prompt, errors, confirmations)
  use the `RezAlertDialog` theme; remaining strongSwan screens use the REZ
  colors and Inter Tight.

## 9c. Update v13 (2026-11-30)

* **Subscription links** (`rez/data/SubscriptionLink.kt`, used by
  `VpnProfileImportActivity.ProfileLoader` for http(s) links): a panel link
  `/s/<token>` is fetched as `/s/<token>/profile.sswan`; the page itself is
  fetched too (best effort) to prefill the password from `#pwcp[data-v]`.  Any
  other link answering HTML (`text/html` or body starting with `<`) is searched
  for a `.sswan` link (resolved relative to the page URL); none → "This link is
  a web page, not a VPN profile".  404/410 → "Subscription link is invalid or
  was rotated", 429 → "Too many requests, try again in 30 s" (Retry-After
  honoured).  Errors show on the REZ import screen.  Location: GeoIP as before.
  JVM tests: `app/src/test/java/org/strongswan/android/rez/SubscriptionLinkTest.kt`
  (local HTTP server + fixtures in `app/src/test/resources/rez/`), run by the
  `kotlin` CI job; the emulator screenshots also import from a local fixture
  server (`10.0.2.2:8765`).
* **Logo**: the panel's shield + keyhole (`_logo.html`), cyan → teal: Compose
  `Logo()` (header, import, manual entry), adaptive launcher icon
  (`drawable/ic_launcher_shield_{bg,fg,mono}.xml`, legacy `mipmap-*/ic_app.png`),
  white vector small icon (`drawable/ic_notification*.xml`, stroke 2.2).
* **Notification**: accent `#3FD2FF`, live speed refreshed every second
  (TUN byte delta / elapsed, MB/s with 2 decimals, 1 MB = 1024²), expanded
  view adds "Stockholm • IKEv2" (imported profiles with a location), cyan
  Disconnect label; chronometer keeps the connection start.
* **Globe**: arc progress ease-in-out quad; the server ring restarts at phase 0
  on the frame the arc head arrives, the marker pops in then with a one-time
  flash ring + glow.  While connected 5 polar/inclined orbit light lines with
  comet heads fade in one after another and come and go (3 in low power mode).
  Debug builds: `am start ... --ez rez_preview_connected true` shows the
  connected globe without a server (used by the screenshots).

## 10–13. Build, tests, performance, how to build

See README.md. CI: `.github/workflows/android-apk.yml` (jobs: kotlin quick
check + unit tests, apk with native libs for armeabi-v7a/arm64-v8a/x86/x86_64).
The emulator screenshots job was removed in v1.4.0.

## v14: aurora connected scene, quicker reveal, subscription groups (2026-12-01)

### Connected scene (approved demo v14)
- `globe/AuroraScene.kt` + `globe/SceneShaders.kt`, drawn with GlobeRenderer's GL context (GLSL ES 1.00, ES 2 compatible).
  Earth textures and the Earth shader are unchanged.
- Passes: nebula / milky way baked once into a half resolution texture; aurora curtains rendered at half
  resolution every frame; full resolution sky composite (app gradient -> cosmic sky, stars, moon from the NASA SVS
  CGI Moon Kit, public domain); mountains + pines layer (`assets/scene/mountains_1024.webp`, straight alpha);
  three aurora ring walls around the globe (open cylinders, depth tested, so the Earth hides their back);
  warm sun flare at the globe limb; lake below the waterline sampling a 0.35x offscreen copy of sky + mountains +
  Earth + atmosphere + rings (blurred, rippled).
- Layout uses the demo's units: 390 units across, globe slot top = y 84, waterline 22 units below the slot.
- Compositing keeps the app's "background under the globe" order (destination alpha), so the disconnected look is
  unchanged; with the scene the cosmic sky and mountains are composited under, flare and lake on top.
- Compose: neon cyan -> violet borders on the route and traffic cards, SECURE pill behind the status (semi-opaque,
  Compose can't blur the GL layer), both following `SceneSignal.level` from the GL thread.
- Low power (user setting, Battery Saver, or "Remove animations"): static sky (aurora baked once, no star twinkle),
  mountains, dark lake, no rings, no reflection; 30 fps. 30 fps also once the scene has settled.

### Timings (user: the scene must come up faster)
- turn to Iran 2.5 -> 1.8 s, arc 1.8 -> 1.3 s (starts at 90 % of the turn), scene reveal starts when connected and
  the arc is at 85 % (or the turn is done for manual profiles without location) and takes 1.3 s
  (sky 0-0.70, aurora 0.08-0.82, rings 0.15-0.92, landscape/lake/neon 0.25-1.0 of the reveal). Fade out 0.9 s.

### Subscriptions (V2rayNG / Vtrust style)
- "Subscription link" saves the link as a subscription (`data/Subscriptions.kt`, SharedPreferences JSON), imports
  its profiles (`data/SswanImporter.kt`, same rules as strongSwan's import screen) and lists them under it in Routes.
- Update (per subscription) and Update all fetch the link again: same UUID = updated in place (selection kept),
  new ones added, ones no longer listed removed (never the profile in use). Last update time is ISO 8601 with offset.
- Password: profile `local.shared_secret` > list/page password (`#pwcp[data-v]`) > the password already saved.
- Profiles that need a user certificate can't be imported silently; a single such profile opens the import screen.

### Multi-profile format the app accepts (`GET /s/<token>/profiles.json`)
The app tries `/s/<token>/profiles.json` first; if it is missing (any non-2xx except 429), HTML, or not a list, it
falls back to `/s/<token>/profile.sswan` (+ password from the page), as before. Accepted bodies
(`Content-Type: application/json` recommended):

```json
{
  "name": "REZ Panel",
  "password": "optional, used for profiles without local.shared_secret",
  "profiles": [
    {"uuid": "5a1d0c2e-9b7f-4e21-8c3d-2f6a7b8c9d01", "name": "REZ Stockholm", "type": "ikev2-eap",
     "remote": {"addr": "vpn1.example.net", "certreq": false}, "local": {"eap_id": "user"},
     "location": {"city": "Stockholm", "country": "Sweden", "lat": 59.33, "lon": 18.07}},
    {"uuid": "...", "name": "...", "type": "ikev2-eap", "remote": {"addr": "..."}, "local": {"eap_id": "..."}}
  ]
}
```
or just the JSON array of profile objects. Each profile object is a normal strongSwan `.sswan` profile (uuid, name,
type, remote, local, optional proposals, dns-servers, split-tunneling, ... and REZ's optional `location`).
`uuid` must stay stable across updates. An empty list is reported as "The subscription has no profiles";
429 on profiles.json reports "Too many requests, try again in N s" (Retry-After).

## v1.4.0: optimised connected scene, release signing (2026-12-01)

### Connected scene performance (approved "Optimized" demo, demo4/v14_opt.html)
- Static sky: nebula / milky way and the three dense star layers (at their mean twinkle) are baked ONCE into a
  full resolution texture; re-baked only when the surface size or the globe slot changes. Only the sparse sparkle
  stars are animated in the per-frame sky composite. (ES 2 has no mipmaps for NPOT targets; the bake is sampled 1:1.)
- Sky aurora curtains: 1/4 resolution per axis, bilinear upscale.
- Lake reflection source: 1/4 resolution per axis, scissored to the strip the lake reflects (waterline - 370 .. +4
  demo units) and refreshed every other rendered frame.
- Offscreen targets are freed when the scene has faded out and on low memory (`onTrimMemory >= RUNNING_LOW`,
  `onLowMemory`); they are re-created on the next visible frame.
- Unchanged: Earth textures/shader, disconnected screen, timings, UI, 30 fps once settled, low power fallback.

### Release signing
- Release APKs are signed with one stable REZ release key so updates install over previous versions (debug APKs
  from CI are signed with a throwaway per-runner debug key and can't update each other).
- `app/build.gradle` signs the release build type when `REZ_KEYSTORE_FILE`, `REZ_KEYSTORE_PASSWORD`,
  `REZ_KEY_ALIAS`, `REZ_KEY_PASSWORD` are set. The keystore is never committed (`*.jks`, `*.keystore` ignored).
- Tag push `v*`: CI builds `assembleRelease`. With the repo secrets `REZ_KEYSTORE_BASE64`, `REZ_KEYSTORE_PASSWORD`,
  `REZ_KEY_ALIAS`, `REZ_KEY_PASSWORD` it signs and publishes `rez-vpn.apk` on the GitHub Release; without them it
  uploads `rez-vpn-release-unsigned-apk`, which is signed offline with the same key and attached to the Release.
- Release builds are not shrunk (no R8), so they run the same code as the tested debug builds.
- Stable download link: https://github.com/abapqlcm/rez-vpn-android/releases/latest/download/rez-vpn.apk

## v1.4.4: security backports (2026-12-09)
Native core = upstream master b5f17f2 (6.1.0 + 1 commit). Minimal backports from upstream 6.2.0, no full merge,
no UI or build changes (R8 stays off):
- CVE-2026-132811: no EAP credentials to a server whose IKE_AUTH response lacks AUTH (upstream d4654ad352).
- CVE-2026-132812: CRLs from CERT payloads ignored by default (`charon.accept_crls`), newest CRL/OCSP wins,
  cert-cache keeps newer entries (upstream 6.1.0 advisory patch = 7ef4816714 + e70dd65a9c + b7ec6aaeeb without the
  fetch-limit refactoring 5ef852efc0 it depends on).
- CVE-2026-132817: INFORMATIONAL requests on unestablished IKE SAs rejected (upstream 084e1cdab8).
- CVE-2026-132818: RSA public key parameter limits, incl. the openssl plugin used on Android (upstream 523a8ce9f4).
- CVE-2026-132820: ASN.1 OID prefixes of known OIDs rejected (upstream 97c331fab7).
- 3DES and SHA-1 removed from the default IKE/ESP proposals (upstream edfdf9c790); the REZ server offers neither.
