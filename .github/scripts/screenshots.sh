#!/bin/bash
# REZ VPN: install the debug APK on the emulator and take screenshots of the
# main states.  The test profile points to 192.0.2.1 (TEST-NET-1, RFC 5737),
# a documentation address that is never routed, so no real server is contacted.
set -x
mkdir -p shots
APK=$(ls apk/*.apk | head -1)
PKG=com.rez.vpn
adb install -r -g "$APK" || exit 0
adb shell settings put global window_animation_scale 1
# the software GPU of the emulator is slow: never let a system "isn't
# responding" dialog cover the app
adb shell settings put global hide_error_dialogs 1
dismiss_anr() {
  for i in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
    grep -q "t responding" ui.xml || return 0
    B=$(python3 - <<'PY'
import re
x=open('ui.xml',encoding='utf-8').read()
for key in ('Wait','Close app'):
    for m in re.finditer(r'<node [^>]*>', x):
        n=m.group(0)
        if 'text="%s"'%key in n:
            b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
            x1,y1,x2,y2=map(int,b.groups()); print((x1+x2)//2,(y1+y2)//2); raise SystemExit
PY
)
    [ -n "$B" ] && adb shell input tap $B
    sleep 1
  done
}
shot() { sleep "${2:-2}"; dismiss_anr; adb exec-out screencap -p > "shots/$1.png"; }
tap_desc() {
  dismiss_anr
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
  B=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read()
key=sys.argv[1]
for m in re.finditer(r'<node [^>]*>', x):
    n=m.group(0)
    if ('content-desc="%s"'%key in n) or ('text="%s"'%key in n):
        b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
        if b:
            x1,y1,x2,y2=map(int,b.groups()); print((x1+x2)//2,(y1+y2)//2); break
PY
)
  [ -n "$B" ] && adb shell input tap $B
}
adb shell am start -W -n $PKG/org.strongswan.android.rez.RezActivity
shot 01_home_no_profile 8
tap_desc "Routes"; shot 02_routes 3
tap_desc "Activity"; shot 03_activity 3
tap_desc "Settings"; shot 04_settings 3
tap_desc "Home"; shot 05_home_again 3
# manual entry + subscription link (REZ styled), nothing is saved
tap_desc "Routes"; sleep 2
tap_desc "Add manually"; shot 05b_manual_entry 3
adb shell input keyevent KEYCODE_BACK; sleep 2
tap_desc "Subscription link"; shot 05c_subscription_link 2
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_desc "Home"; sleep 1

import_profile() {
  adb push "$1" /data/local/tmp/p.sswan
  adb shell run-as $PKG sh -c "'mkdir -p cache/qr && cp /data/local/tmp/p.sswan cache/qr/profile.sswan'" || \
    adb shell "run-as $PKG sh -c 'mkdir -p cache/qr && cat > cache/qr/profile.sswan'" < "$1"
  adb shell am start -W -a android.intent.action.VIEW -d content://$PKG.files/qr/profile.sswan -n $PKG/org.strongswan.android.ui.VpnProfileImportActivity
}

# 1) a profile like the user's (server given as an IP address, no location):
#    the server is only looked up with GeoIP, never contacted
cat > geo.sswan <<'J'
{"uuid":"7d2e8a51-3c4b-4f6e-8a9d-0b1c2d3e4f50","name":"REZ VPN","type":"ikev2-eap","remote":{"addr":"13.49.94.28"},"local":{"eap_id":"rez"}}
J
import_profile geo.sswan
shot 06_import_geoip 8
tap_desc "Show password" ; sleep 1
tap_desc "Import"
sleep 3
adb shell am start -W -n $PKG/org.strongswan.android.rez.RezActivity
shot 06b_home_geoip_profile 5

# 1b) subscription links (V2rayNG-like groups), served by a local web server on
#     the runner (the emulator reaches the host as 10.0.2.2): a panel-like
#     /s/<token> page with /s/<token>/profiles.json (3 profiles), a panel link
#     with only /s/<token>/profile.sswan, a web page without a profile and a 404.
#     All servers are TEST-NET documentation addresses, never contacted.
mkdir -p subfix/s/AbC123_x subfix/s/Single subfix/plain
cat > subfix/s/AbC123_x/index.html <<'H'
<!doctype html><html lang="fa" dir="rtl"><head><meta charset="utf-8"><title>REZ</title></head><body>
<button class="cp" data-v="rez">copy</button><button id="pwcp" class="cp" data-v="S3cret-pass">copy</button>
<a href="/s/AbC123_x/profile.mobileconfig">iOS</a><a href="/s/AbC123_x/profile.sswan">Android</a></body></html>
H
cp subfix/s/AbC123_x/index.html subfix/s/Single/index.html
P_STO='{"uuid":"5a1d0c2e-9b7f-4e21-8c3d-2f6a7b8c9d01","name":"REZ Stockholm","type":"ikev2-eap","remote":{"addr":"192.0.2.21","certreq":false},"local":{"eap_id":"rez"},"location":{"city":"Stockholm","country":"Sweden","lat":59.33,"lon":18.07}}'
P_FRA='{"uuid":"5a1d0c2e-9b7f-4e21-8c3d-2f6a7b8c9d02","name":"REZ Frankfurt","type":"ikev2-eap","remote":{"addr":"192.0.2.22","certreq":false},"local":{"eap_id":"rez"},"location":{"city":"Frankfurt","country":"Germany","lat":50.11,"lon":8.68}}'
P_AMS='{"uuid":"5a1d0c2e-9b7f-4e21-8c3d-2f6a7b8c9d03","name":"REZ Amsterdam","type":"ikev2-eap","remote":{"addr":"192.0.2.23","certreq":false},"local":{"eap_id":"rez"},"location":{"city":"Amsterdam","country":"Netherlands","lat":52.37,"lon":4.9}}'
P_HEL='{"uuid":"5a1d0c2e-9b7f-4e21-8c3d-2f6a7b8c9d04","name":"REZ Helsinki","type":"ikev2-eap","remote":{"addr":"192.0.2.24","certreq":false},"local":{"eap_id":"rez"},"location":{"city":"Helsinki","country":"Finland","lat":60.17,"lon":24.94}}'
echo "{\"name\":\"REZ Panel\",\"profiles\":[$P_STO,$P_FRA,$P_AMS]}" > subfix/s/AbC123_x/profiles.json
echo "$P_STO" > subfix/s/AbC123_x/profile.sswan
echo '{"uuid":"6b2e1d3f-0c8a-4f32-9d4e-3a7b8c9d0e11","name":"REZ Single","type":"ikev2-eap","remote":{"addr":"192.0.2.31","certreq":false},"local":{"eap_id":"rez"},"location":{"city":"Stockholm","country":"Sweden","lat":59.33,"lon":18.07}}' > subfix/s/Single/profile.sswan
echo '<!doctype html><html><body><p>Welcome</p></body></html>' > subfix/plain/index.html
python3 -m http.server 8765 --bind 0.0.0.0 --directory subfix > subfix.log 2>&1 < /dev/null &
SUBFIX_PID=$!
sleep 2
sub_link() {
  adb shell am start -W -n $PKG/org.strongswan.android.rez.RezActivity
  sleep 2
  tap_desc "Routes"; sleep 2
  tap_desc "Subscription link"; sleep 2
  tap_desc "https://" ; sleep 1
  adb shell input text "$1" ; sleep 1
  shot "$2_dialog" 1
  tap_desc "Add"
}
sub_link "http://10.0.2.2:8765/s/AbC123_x" 06d_sub_multi
shot 06d_sub_multi_routes 8
sub_link "http://10.0.2.2:8765/s/Single" 06e_sub_single
shot 06e_sub_single_routes 8
adb shell input swipe 540 1700 540 700 300 ; shot 06e_sub_single_routes_scrolled 2
adb shell input swipe 540 700 540 1700 300 ; sleep 1
# the provider changes the list: Frankfurt removed, Helsinki added, then "Update all"
echo "{\"name\":\"REZ Panel\",\"profiles\":[$P_STO,$P_AMS,$P_HEL]}" > subfix/s/AbC123_x/profiles.json
tap_desc "Update all" ; shot 06f_sub_updating 1
shot 06f_sub_updated 6
adb shell input swipe 540 1700 540 700 300 ; shot 06f_sub_updated_scrolled 2
sub_link "http://10.0.2.2:8765/plain/" 06g_sub_webpage
shot 06g_sub_webpage_error 6
tap_desc "Cancel" ; sleep 2
sub_link "http://10.0.2.2:8765/s/missing" 06h_sub_404
shot 06h_sub_404_error 6
tap_desc "Cancel" ; sleep 2
cp subfix.log shots/subfix_server.log || true
# the web server must not outlive the script (it would keep the CI step open)
kill $SUBFIX_PID 2>/dev/null || true
tap_desc "Home" ; sleep 2

# 2) the test profile that is connected (TEST-NET address, never answers)
cat > test.sswan <<'J'
{"uuid":"3f1c6a7e-2b7d-4c8e-9a51-6d2f0b9e1a11","name":"REZ Stockholm (test)","type":"ikev2-eap","remote":{"addr":"192.0.2.1"},"local":{"eap_id":"test"}}
J
import_profile test.sswan
shot 06c_import_test 4
tap_desc "Import"
sleep 3
adb shell am start -W -n $PKG/org.strongswan.android.rez.RezActivity
shot 07_home_profile 4
tap_desc "Connect"
sleep 3
shot 08_after_connect_tap 1
# password prompt of the EAP profile, then Android's VPN permission dialog
shot 09a_prompt 1
adb shell input text test ; sleep 1
tap_desc "CONNECT" || tap_desc "Connect"
sleep 3
shot 09b_permission 1
tap_desc "OK" ; sleep 3
# strongSwan asks to ignore battery optimizations (own dialog + system dialog)
tap_desc "OK" ; sleep 3
tap_desc "Allow" || tap_desc "ALLOW" ; sleep 1
shot 10_connecting 1
shot 11_connecting_arc 3
shot 11b_connecting_arc 1
shot 12_connecting_later 4
shot 12b_connecting_later 6
shot 12c_connecting_later 6
adb shell cmd statusbar expand-notifications ; shot 13_notification_connecting 2
adb shell cmd statusbar collapse ; sleep 1
# the TEST-NET address never answers: charon gives up after its retransmits
shot 14_after_timeout 170
# connected look of the globe (debug-only preview extra, no server involved):
# arc arrival ring/flash at Stockholm and the polar light lines
adb shell am force-stop $PKG ; sleep 2
adb shell am start -n $PKG/org.strongswan.android.rez.RezActivity --ez rez_preview_connected true
# burst without UI dumps (v14 timings): turn (1.8 s) + arc (1.3 s), then the
# aurora scene reveal (1.3 s: cosmic sky, moon, flare, aurora, rings, mountains, lake)
for i in $(seq -w 1 24); do adb exec-out screencap -p > shots/15_burst_$i.png; sleep 0.25; done
shot 15a_preview_scene 1
shot 15b_preview_scene 2
shot 15c_preview_scene 3
shot 15d_preview_scene 4
# low power (Battery Saver): static scene, no rings, no reflection
adb shell dumpsys battery unplug ; adb shell cmd power set-mode 1 || adb shell settings put global low_power 1 ; sleep 1
shot 15e_preview_lowpower 6
adb shell cmd power set-mode 0 || adb shell settings put global low_power 0 ; adb shell dumpsys battery reset ; sleep 1
shot 15f_preview_scene_again 8
# launcher icon (app drawer)
adb shell input keyevent KEYCODE_HOME ; sleep 2
shot 16a_home_launcher 1
adb shell input swipe 540 1900 540 500 400 ; sleep 2
shot 16b_app_drawer 2
adb logcat -d | grep -iE "rez|charon|AndroidRuntime|GeoIp" | tail -300 > shots/logcat.txt
exit 0
