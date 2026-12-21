#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p png
for size in 16 32 48 180 192 512 1024; do
  rsvg-convert --width "$size" --height "$size" --output "png/kairos-icon-${size}.png" kairos-app-icon.svg
done
for size in 16 32 48 72 96 144 180 192 512 1024; do
  rsvg-convert --width "$size" --height "$size" --output "png/kairos-mark-${size}.png" kairos-mark.svg
done
for size in 192 512; do
  rsvg-convert --width "$size" --height "$size" --output "png/kairos-maskable-${size}.png" kairos-maskable.svg
done
for size in 48 72 96 144 192; do
  rsvg-convert --width "$size" --height "$size" --output "png/kairos-android-legacy-${size}.png" kairos-app-icon.svg
done
rsvg-convert --width 432 --height 432 --output png/kairos-android-foreground-432.png kairos-adaptive-foreground.svg
rsvg-convert --width 432 --height 432 --output png/kairos-android-background-432.png kairos-background.svg
rsvg-convert --width 432 --height 432 --output png/kairos-android-monochrome-432.png kairos-adaptive-monochrome.svg

web=../../apps/web/public
res=../../apps/android/app/src/main/res
for size in 16 32 180 192 512; do
  cp "png/kairos-icon-$size.png" "$web/icon-$size.png"
done
for size in 192 512; do
  cp "png/kairos-maskable-$size.png" "$web/icon-maskable-$size.png"
done
for spec in mdpi:48:108 hdpi:72:162 xhdpi:96:216 xxhdpi:144:324 xxxhdpi:192:432; do
  density=${spec%%:*}
  sizes=${spec#*:}
  cp "png/kairos-android-legacy-${sizes%:*}.png" "$res/mipmap-$density/kairos_launcher.png"
  for layer in foreground monochrome; do
    rsvg-convert -w "${sizes#*:}" -o "$res/drawable-$density/kairos_icon_$layer.png" "kairos-adaptive-$layer.svg"
  done
done
