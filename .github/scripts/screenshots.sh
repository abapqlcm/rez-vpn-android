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
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "shots/$1.png"; }
tap_desc() {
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
# import a test profile (TEST-NET address, never answers)
cat > test.sswan <<'J'
{"uuid":"3f1c6a7e-2b7d-4c8e-9a51-6d2f0b9e1a11","name":"REZ Stockholm (test)","type":"ikev2-eap","remote":{"addr":"192.0.2.1"},"local":{"eap_id":"test"}}
J
adb push test.sswan /data/local/tmp/test.sswan
adb shell run-as $PKG sh -c "'mkdir -p cache/qr && cp /data/local/tmp/test.sswan cache/qr/profile.sswan'" || \
  adb shell "run-as $PKG sh -c 'mkdir -p cache/qr && cat > cache/qr/profile.sswan'" < test.sswan
adb shell run-as $PKG ls -la cache/qr
adb shell am start -W -a android.intent.action.VIEW -d content://$PKG.files/qr/profile.sswan -n $PKG/org.strongswan.android.ui.VpnProfileImportActivity
sleep 4
shot 06_import 1
tap_desc "Import" || tap_desc "IMPORT"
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
shot 12_connecting_later 5
adb shell cmd statusbar expand-notifications ; shot 13_notification_connecting 2
adb shell cmd statusbar collapse ; sleep 1
# the TEST-NET address never answers: charon gives up after its retransmits
shot 14_after_timeout 170
adb logcat -d | grep -iE "rez|charon|AndroidRuntime" | tail -200 > shots/logcat.txt
exit 0
