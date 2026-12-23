#!/bin/bash
# Maneja la app con el control remoto y guarda una captura en cada paso.
mkdir -p capturas; n=0
P=com.example.animetv
shot() { n=$((n+1)); adb exec-out screencap -p > "capturas/$(printf %02d $n)-$1.png"; }
key() { for k in "$@"; do adb shell input keyevent "KEYCODE_$k"; sleep 0.5; done; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
sleep 75 # el emulador nuevo actualiza Google Play Services y cierra las apps
adb logcat -c
adb shell am start -n $P/.MainActivity
sleep 12; adb shell pidof $P >/dev/null || { echo "La app no estaba viva: se reabre"; adb shell am start -n $P/.MainActivity; }
sleep 6; shot carga
sleep 25; shot aviso; key BACK; sleep 2; shot destacado
sleep 15; shot destacado-2
key DPAD_DOWN; sleep 3; shot fila1
key DPAD_RIGHT DPAD_RIGHT; sleep 3; shot fila1-derecha
key DPAD_DOWN; sleep 3; shot fila2
key DPAD_DOWN DPAD_RIGHT; sleep 3; shot fila3
key DPAD_DOWN DPAD_DOWN; sleep 3; shot fila5
key DPAD_LEFT DPAD_LEFT; sleep 2; shot menu
key DPAD_RIGHT; sleep 1
for i in $(seq 1 14); do key DPAD_DOWN; done; sleep 3; shot final
key BACK; sleep 3; shot atras-destacado
key DPAD_RIGHT; sleep 1; shot boton2
key DPAD_CENTER; sleep 14; shot ficha
key BACK; sleep 3; shot vuelta
key DPAD_LEFT DPAD_CENTER; sleep 25; shot reproducir
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER; sleep 2; shot panel
key BACK; sleep 2; key BACK; sleep 3; key BACK; sleep 4; shot inicio-continuar
key DPAD_DOWN; sleep 3; shot continuar
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER; sleep 2; shot menu-tarjeta
key BACK; sleep 1; key BACK; sleep 2; key DPAD_LEFT; sleep 1; key DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 14; shot peliculas
key BACK; sleep 3; key DPAD_RIGHT; sleep 1
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_RIGHT; sleep 3; shot en-emision
key DPAD_CENTER; sleep 25; shot ficha-larga
key BACK; sleep 2; key BACK; sleep 2; key DPAD_CENTER; sleep 20
for i in $(seq 1 14); do adb shell input keyevent KEYCODE_DPAD_LEFT; done; key DPAD_CENTER; sleep 4; shot video-4s
sleep 25; shot video-30s
key PROG_RED; sleep 3; shot video-sin-cine
adb logcat -d > capturas/logcat.txt
grep -E "FATAL|AndroidRuntime|Scraper" capturas/logcat.txt | head -60 || true
adb shell dumpsys gfxinfo $P | grep -E "Total frames|Janky|percentile" || true
