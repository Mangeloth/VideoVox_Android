#!/bin/bash
# Instala, abre la app y revisa si sigue viva; guarda el logcat. Prueba teléfono y "tablet" (ancho mínimo 600 dp).
API=$1
adb install -r -g app/build/outputs/apk/release/app-release.apk || adb install -r app/build/outputs/apk/release/app-release.apk
FAIL=0
for MODE in telefono tablet; do
  if [ $MODE = tablet ]; then adb shell wm size 1600x2560; adb shell wm density 320; else adb shell wm size reset; adb shell wm density reset; fi
  adb shell pm clear mx.mikescustoms.videovox >/dev/null; adb shell pm grant mx.mikescustoms.videovox android.permission.READ_EXTERNAL_STORAGE 2>/dev/null
  adb logcat -c
  adb shell am start -W -n mx.mikescustoms.videovox/.MainActivity
  sleep 12
  adb logcat -d > logcat-api$API-$MODE.txt
  if adb logcat -d -b crash | grep -q "mx.mikescustoms.videovox" || ! adb shell ps -A 2>/dev/null | grep -q mx.mikescustoms.videovox && ! adb shell ps 2>/dev/null | grep -q mx.mikescustoms.videovox; then
    echo "=== SE CERRÓ ($MODE, API $API) ==="; adb logcat -d -b crash | head -80; FAIL=1
    MSG=$( (adb logcat -d -b crash; adb logcat -d | grep -E "AndroidRuntime|FATAL") | grep -vE "^\s*$" | head -60 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    echo "::error title=Cierre $MODE API $API::$MSG"
  else echo "=== OK ($MODE, API $API) ==="; fi
  E=$(adb shell run-as mx.mikescustoms.videovox cat files/ultimo_error.txt 2>/dev/null | head -60 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
  [ -n "$E" ] && echo "::error title=ultimo_error $MODE API $API::$E"
done
exit $FAIL
