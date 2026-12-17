#!/bin/bash
# Compara el rendimiento de la versión publicada (old.apk) con la nueva (app.apk) en el emulador:
# arranque en frío (3 veces), memoria y CPU usada en el primer minuto. Resultado: shots/rendimiento.txt
OUT=shots; mkdir -p $OUT
PKG=com.silva.vidtube
A() { timeout 60 adb "$@"; }
R=$OUT/rendimiento.txt
measure() {
  local name=$1 apk=$2
  A uninstall $PKG >/dev/null 2>&1
  A install "$apk" >/dev/null || { echo "$name: no se pudo instalar" >> $R; return; }
  A shell am start -W -n $PKG/.MainActivity >/dev/null 2>&1; sleep 8  # primera vez (crea archivos)
  local times=""
  for i in 1 2 3; do
    A shell am force-stop $PKG; sleep 2
    t=$(A shell am start -W -n $PKG/.MainActivity | tr -d '\r' | awk -F': ' '/TotalTime/{print $2}')
    times="$times $t"; sleep 6
  done
  # Primer minuto de uso tras abrir (incluye las tareas de fondo que arrancan a los 20 s).
  # Sin internet: el Inicio sale de lo guardado y las dos versiones muestran exactamente lo mismo,
  # así la memoria compara la app y no las miniaturas que YouTube haya mandado en ese momento.
  A shell am force-stop $PKG; sleep 2
  A shell svc wifi disable; A shell svc data disable; sleep 3
  A shell am start -W -n $PKG/.MainActivity >/dev/null
  sleep 60
  local pid=$(A shell pidof $PKG | tr -d '\r')
  local cpu=$(A shell cat /proc/$pid/stat | tr -d '\r' | awk '{print ($14+$15)*10}')
  A shell dumpsys meminfo $PKG | tr -d '\r' > /tmp/mem.txt
  local pss=$(awk '/TOTAL PSS:/{print $3; exit} /^ *TOTAL /{print $2; exit}' /tmp/mem.txt)
  local wv=$(grep -o 'WebViews: *[0-9]*' /tmp/mem.txt | grep -o '[0-9]*$')
  # Desglose (KB): Java, nativa, código, gráficos
  local det=$(awk '/Java Heap:/{j=$3} /Native Heap:/{n=$3} /^ *Code:/{c=$2} /Graphics:/{g=$2} END{printf "Java %d · nativa %d · código %d · gráficos %d MB", j/1024, n/1024, c/1024, g/1024}' /tmp/mem.txt)
  A shell svc wifi enable; A shell svc data enable; sleep 5
  local avg=$(echo $times | awk '{s=0;for(i=1;i<=NF;i++)s+=$i;print int(s/NF)}')
  echo "$name: arranque en frío${times} ms (promedio $avg ms) · CPU primer minuto ${cpu} ms · memoria $((pss/1024)) MB · WebViews abiertos en el Inicio: ${wv:-?} · ($det)" | tee -a $R
}
: > $R
# Se alternan (publicada, nueva, publicada, nueva) para que el orden no favorezca a ninguna
for round in 1 2; do
  [ -f old.apk ] && measure "Versión publicada ($round)" old.apk
  measure "Versión nueva     ($round)" app.apk
done
[ -n "$GITHUB_STEP_SUMMARY" ] && { echo '### Rendimiento (emulador)'; sed 's/^/- /' $R; } >> "$GITHUB_STEP_SUMMARY"
exit 0
