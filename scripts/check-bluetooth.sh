#!/usr/bin/env bash
# No radios or external services. Never read or seed a real profile.
set -euo pipefail
cd "$(dirname "$0")/.."
jre=${TEST_IMAGE:-eclipse-temurin:17-jre}
docker image inspect "$jre" >/dev/null
./gradlew --offline :core:nearbyProbes
name="timeleft-bluetooth-$$"
signals=$(mktemp -d)
cleanup() {
    docker logs "$name" || true
    docker rm -f "$name" >/dev/null || true
    docker network rm "$name" >/dev/null || true
    rm -rf -- "$signals"
}
trap cleanup EXIT
trap 'exit 143' TERM
wait_for() {
    for _ in {1..600}; do
        [[ -e "$signals/$1" ]] && return
        sleep 0.1
    done
    echo "Missing signal $1" >&2
    exit 1
}
docker network create --internal "$name" >/dev/null
docker run -d --name "$name" --network "$name" --cap-drop ALL --user "$(id -u):$(id -g)" \
    -v "$PWD/core/build/nearby-probes:/app:ro" -v "$signals:/signals" --entrypoint java "$jre" \
    -cp '/app:/app/*' dev.calendarquiet.core.BluetoothProbe /signals >/dev/null
docker network disconnect "$name" "$name"
touch "$signals/offline"
wait_for attach
docker network connect "$name" "$name"
wait_for detach
docker network disconnect "$name" "$name"
test "$(timeout 90s docker wait "$name")" = 0
