# REZ VPN for Android

REZ VPN is an IKEv2 VPN client for Android: a new **Kotlin + Jetpack Compose**
interface with a living OpenGL ES "orbit globe", built on top of the unchanged
**strongSwan** VPN core (Java `VpnService` + native `charon`/libipsec).

* Real state only: the UI is driven by strongSwan's `VpnStateService`;
  traffic numbers come from byte counters of the TUN device (native, per
  connection); latency is an ICMP echo through the tunnel. Unavailable values
  are shown as `–`.
* Profiles are imported exactly like strongSwan: `.sswan` file, QR code,
  subscription (https) link, or created manually. Nothing is preloaded.
* On connect the globe turns to Iran and draws a route arc from Tehran to the
  server's location (known for imported profiles; manual profiles show none).
* Persistent notification while connected shows the traffic in MB.

Source layout: the app lives in `src/frontends/android`
(`app/src/main/java/org/strongswan/android/rez/` for the new Kotlin code).
The original strongSwan README is in [README.strongswan.md](README.strongswan.md).

## Building

GitHub Actions (`.github/workflows/android-apk.yml`) builds the debug APK,
including OpenSSL's libcrypto and the native charon libraries for all ABIs
(same approach as strongSwan's upstream Android CI), and uploads it as the
`rez-vpn-debug-apk` artifact.

Locally (Linux, JDK 21+, Android SDK + NDK `27.3.13750724`):

```
TEST=android ./scripts/test.sh deps
ANDROID_NDK_ROOT=... TEST=android ./scripts/test.sh build-deps   # OpenSSL
ANDROID_NDK_ROOT=... TEST=android ANDROID_GRADLE_TASKS=assembleDebug ./scripts/test.sh
```

## License

GNU General Public License v2 or later (see `COPYING`/`LICENSE`), like
strongSwan. Earth textures are derived from NASA Earth Observatory imagery
(public domain; no endorsement implied). Inter Tight font: SIL OFL 1.1.
REZ VPN is not affiliated with the strongSwan project.
