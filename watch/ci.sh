#!/bin/bash
# Runs inside the container of the "Watch app" workflow: builds the app, runs its tests and takes pictures.
set -u
device=fr255
mkdir -p bin

build() { monkeyc -d $device -y developer_key.der "$@" 2>&1 | grep -v 'container access\|container assignment'; return "${PIPESTATUS[0]}"; }
build -f monkey.jungle -o bin/MyHealthApp.prg -w -r || exit 1
build -f test.jungle -o bin/test.prg -t || exit 1
build -f sample.jungle -o bin/sample.prg || exit 1
ls -l bin/*.prg

# Xvfb keeps its picture in a file, so no screenshot program is needed.
Xvfb :9 -screen 0 1000x1000x24 -fbdir /tmp >/dev/null 2>&1 &
export DISPLAY=:9
sleep 2
connectiq >/tmp/simulator.log 2>&1 &
sleep 8
timeout 90 monkeydo bin/test.prg $device -t | tee /tmp/test.log
grep -q '^PASSED' /tmp/test.log || { echo "The tests did not pass"; failed=1; }

timeout 60 monkeydo bin/sample.prg $device &
python3 -I picture.py /tmp/Xvfb_screen0 bin 80,184,260,260
exit ${failed:-0}
