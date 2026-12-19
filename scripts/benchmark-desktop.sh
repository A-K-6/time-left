#!/usr/bin/env bash
# Run under xvfb-run after :desktop:installDist. Accepts an older distribution's lib directory.
set -euo pipefail
cd "$(dirname "$0")/.."
lib=${1:-desktop/build/install/time-left/lib}
runs=${2:-10}
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
javac -d "$work" scripts/DesktopProbe.java
for ((i=1; i<=runs; i++)); do
    export XDG_STATE_HOME="$work/state-$i"
    mkdir "$XDG_STATE_HOME"
    touch "$XDG_STATE_HOME/.benchmark"
    extra=()
    if [[ $i == "$runs" ]]; then extra=(15000); fi
    timeout 60 java -cp "$lib/*:$work" DesktopProbe "${extra[@]}"
done
