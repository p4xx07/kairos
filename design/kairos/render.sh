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
