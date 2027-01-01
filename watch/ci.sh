#!/bin/bash
# Runs inside the container of the "Watch app" workflow: builds the app, runs its tests and takes pictures.
set -u
device=fr255
mkdir -p bin
which monkeyc monkeydo connectiq xvfb-run Xvfb import xwd xdotool convert python3
env | grep -i -E 'ciq|connect|display|home|path'
ls ~ / "$(dirname "$(which monkeyc)")" | head -60
ls ~/.Garmin/ConnectIQ/Devices 2>/dev/null | tr '\n' ' '
monkeyc --version
monkeyc -f monkey.jungle -d $device -o bin/MyHealthApp.prg -y developer_key.der -w -r || exit 1
