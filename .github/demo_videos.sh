#!/bin/bash
# Videos de prueba: una película con capítulos, una serie, un concierto y un video vertical de «cámara».
OUT=$1; mkdir -p "$OUT/Movies/Películas" "$OUT/Movies/Series" "$OUT/Movies/Conciertos" "$OUT/DCIM/Camera"
V="-c:v libx264 -preset ultrafast -crf 32 -pix_fmt yuv420p -c:a aac -b:a 48k"
cat > /tmp/caps.txt <<'X'
;FFMETADATA1
[CHAPTER]
TIMEBASE=1/1
START=0
END=45
title=El comienzo
[CHAPTER]
TIMEBASE=1/1
START=45
END=95
title=La tormenta
[CHAPTER]
TIMEBASE=1/1
START=95
END=140
title=El regreso a casa
[CHAPTER]
TIMEBASE=1/1
START=140
END=180
title=Final
X
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=640x272:r=24:d=180" -f lavfi -i "sine=frequency=330:duration=180" -i /tmp/caps.txt -map 0 -map 1 -map_metadata 2 -map_chapters 2 \
  -metadata title="La Gran Aventura" $V "$OUT/Movies/Películas/La Gran Aventura.mp4"
ffmpeg -loglevel error -y -f lavfi -i "smptehdbars=s=640x360:r=24:d=150" -f lavfi -i "sine=frequency=440:duration=150" $V "$OUT/Movies/Series/Temporada 1 Episodio 1.mp4"
ffmpeg -loglevel error -y -f lavfi -i "mandelbrot=s=640x360:r=24,trim=duration=40" -f lavfi -i "sine=frequency=550:duration=40" -shortest $V "$OUT/Movies/Conciertos/En vivo desde el foro.mp4"
ffmpeg -loglevel error -y -f lavfi -i "testsrc=s=360x640:r=30:d=20" -f lavfi -i "sine=frequency=660:duration=20" $V "$OUT/DCIM/Camera/VID_20261201_183000.mp4"
find "$OUT" -name "*.mp4" | wc -l
