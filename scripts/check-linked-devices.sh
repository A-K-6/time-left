#!/usr/bin/env bash
# Three real JVM clients. No network has internet access or a published port.
set -euo pipefail
cd "$(dirname "$0")/.."
jre=${TEST_IMAGE:-eclipse-temurin:17-jre}
docker image inspect "$jre" >/dev/null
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
for role in phone mac tablet; do
    docker run --name "$prefix-$role" -d --network "$prefix-home" --cap-drop ALL \
        --user "$(id -u):$(id -g)" -v "$PWD/core/build/nearby-probes:/app:ro" \
        -v "$signals:/signals" --entrypoint java "$jre" -cp '/app:/app/*' \
        dev.calendarquiet.core.LinkedDevicesProbe "$role" >/dev/null
    clients+=("$prefix-$role")
done
both move
# Restore the exact same leases when they return home, as on a stable home LAN.
for role in mac tablet; do
    docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$prefix-$role" > "$signals/$role-ip"
done
docker network disconnect "$prefix-home" "$prefix-tablet"
docker network connect "$prefix-away" "$prefix-tablet"
touch "$signals/different-networks"
both pending
docker network disconnect "$prefix-home" "$prefix-mac"
docker network connect "$prefix-away" "$prefix-mac"
touch "$signals/office"
both return
for role in tablet mac; do
    docker network disconnect "$prefix-away" "$prefix-$role"
    docker network connect --ip "$(cat "$signals/$role-ip")" "$prefix-home" "$prefix-$role"
done
touch "$signals/same-network"
for role in phone mac tablet; do
    [[ $(timeout 100s docker wait "$prefix-$role") == 0 ]]
done
