#!/usr/bin/env bash
# Real JVM clients, two private bridges and a relay with no published port.
set -euo pipefail
cd "$(dirname "$0")/.."
jre=${TEST_IMAGE:-eclipse-temurin:17-jre}
python=${RELAY_TEST_IMAGE:-python:3.12-alpine}
docker image inspect "$jre" "$python" >/dev/null
./gradlew --offline :core:nearbyProbes
prefix=time-left-links-$$
signals=$(mktemp -d)
clients=()
networks=()
cleanup() {
    for client in "${clients[@]}"; do
        docker logs "$client" || true
        docker rm -f "$client" >/dev/null || true
    done
    for network in "${networks[@]}"; do docker network rm "$network" >/dev/null || true; done
    rm -rf -- "$signals"
}
trap cleanup EXIT
trap 'exit 143' TERM
wait_for() {
    for _ in {1..700}; do
        [[ -e "$signals/$1" ]] && return
        sleep 0.1
    done
    echo "Missing signal $1" >&2
    exit 1
}
both() {
    wait_for "$1-tablet"
    wait_for "$1-mac"
}
for side in home away; do
    docker network create --internal "$prefix-$side" >/dev/null
    networks+=("$prefix-$side")
done
docker run --name "$prefix-relay" -d --cap-drop ALL --network "$prefix-home" --network-alias rendezvous \
  --user "$(id -u):$(id -g)" -v "$PWD/relay:/relay:ro" --entrypoint python3 "$python" \
  -B /relay/server.py --host 0.0.0.0 >/dev/null
clients+=("$prefix-relay")
docker network connect --alias rendezvous "$prefix-away" "$prefix-relay"
for role in phone mac tablet; do
    docker run --name "$prefix-$role" -d --network "$prefix-home" --cap-drop ALL \
        --user "$(id -u):$(id -g)" -v "$PWD/core/build/nearby-probes:/app:ro" \
        -v "$signals:/signals" --entrypoint java "$jre" -cp '/app:/app/*' \
        dev.calendarquiet.core.LinkedDevicesProbe "$role" >/dev/null
    clients+=("$prefix-$role")
done
both move
docker network disconnect "$prefix-home" "$prefix-tablet"
docker network connect "$prefix-away" "$prefix-tablet"
touch "$signals/different-networks"
both relayed
docker stop -t 1 "$prefix-relay" >/dev/null
touch "$signals/relay-down"
both pending
docker start "$prefix-relay" >/dev/null
touch "$signals/relay-up"
both return
docker network disconnect "$prefix-away" "$prefix-tablet"
docker network connect "$prefix-home" "$prefix-tablet"
touch "$signals/same-network"
for role in phone mac tablet; do
    [[ $(timeout 100s docker wait "$prefix-$role") == 0 ]]
done
