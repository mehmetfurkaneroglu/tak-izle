#!/bin/bash
# Draws the promo images from promo.html with Google Chrome, and copies the TV screenshots. Needs ffmpeg.
set -euo pipefail
cd "$(dirname "$0")"
CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
WORK=$(mktemp -d)
mkdir -p ../../docs/images

draw() {   # id in promo.html, width, height, scale, output
    local shot="$WORK/$1-$4.png"
    "$CHROME" --headless=new --hide-scrollbars --no-first-run --allow-file-access-from-files \
        --user-data-dir="$WORK/$1-$4" --force-device-scale-factor="$4" --window-size="$2,$(($3 + 200))" \
        --virtual-time-budget=3000 --screenshot="$shot" "file://$PWD/promo.html#$1" 2>/dev/null
    ffmpeg -v error -y -i "$shot" -vf "crop=$(($2 * $4)):$(($3 * $4)):0:0" -pix_fmt rgb24 "$5"
}

draw kapak 1280 640 2 ../../docs/images/kapak.png &
draw adimlar 1600 620 1 ../../docs/images/adimlar.png &
draw kapak 1280 640 1 ../github-sosyal-1280x640.png &
draw ozellik 1024 500 1 ../ozellik-grafigi-1024x500.png &
draw tv-afis 1280 720 1 ../tv-afisi-1280x720.png &
draw simge 512 512 1 ../simge-512.png &
wait
n=1
for k in list series player connect; do
    cp "$k.jpg" "../ekran-$n-1920x1080.jpg"
    n=$((n + 1))
done
