#!/bin/bash
# Pantallas a capturar en cada tamaño. El carrusel se toma en horizontal.
PKG=mx.mikescustoms.videovox
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
# El emulador a veces tarda en montar la memoria: se repite hasta que el sistema ya ve los videos.
for I in 1 2 3 4 5 6; do
  for D in Movies DCIM; do adb shell mkdir -p "/sdcard/$D"; adb push "demo/$D/." "/sdcard/$D/" >/dev/null; done
  adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null 2>&1
  sleep 8
  N=$(adb shell content query --uri content://media/external/video/media --projection _id | grep -c "Row:")
  echo "Videos de muestra: $N"; [ "$N" -ge 3 ] && break
done
[ "$N" -ge 3 ] || { echo "::error::El emulador no cargó los videos de muestra"; exit 1; }
SCREENS="seed tab0 ficha player capitulos tab1 ajustes"
shot() { adb exec-out screencap -p > "shots/$1.png"; }
run() { # nombre tamaño densidad escala_letra
  NAME=$1; adb shell wm size $2; adb shell wm density $3; adb shell settings put system font_scale $4
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
  adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/ultimo_error.txt; sleep 1
  adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 8
  for S in $SCREENS; do adb shell am start -n $PKG/.MainActivity --es demo $S >/dev/null; sleep 4; [ $S = seed ] || shot "$NAME-$S"; done
  adb shell settings put system user_rotation 1; sleep 3
  adb shell am start -n $PKG/.MainActivity --es demo carrusel >/dev/null; sleep 5; shot "$NAME-carrusel_horizontal"
  adb shell settings put system user_rotation 0; sleep 2
  adb shell am start -n $PKG/.MainActivity --es demo tab0 >/dev/null; sleep 2
  adb logcat -d -b crash > "shots/$NAME-crash.txt"; adb logcat -c -b crash
  adb shell run-as $PKG cat files/ultimo_error.txt > "shots/$NAME-ultimo_error.txt" 2>/dev/null
}
mkdir -p shots
run tel_chico 720x1280 320 1.0
run tel_normal 1080x2400 420 1.0
run tel_letra_grande 1080x2400 420 1.3
run tablet 1600x2560 320 1.0
adb shell wm size reset; adb shell wm density reset; adb shell settings put system font_scale 1.0
ls shots | wc -l
