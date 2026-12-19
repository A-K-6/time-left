#!/usr/bin/env bash
# Two isolated bridges, no published ports, no external service.
# The only Docker input is a locally cached JRE 17 image.
set -euo pipefail
cd "$(dirname "$0")/.."
image=${TEST_IMAGE:-eclipse-temurin:17-jre}
docker image inspect "$image" >/dev/null 2>&1 || {
    echo "Missing Java runtime. Run docker pull $image once before running offline." >&2
    exit 1
}
./gradlew --offline :core:nearbyProbes
prefix="timeleft-test-$$"
data=$(mktemp -d)
clients=()
networks=()
cleanup() {
    for client in "${clients[@]}"; do
        docker logs "$client" || true
        docker rm -f "$client" >/dev/null || true
    done
    for net in "${networks[@]}"; do docker network rm "$net" >/dev/null || true; done
    rm -rf -- "$data"
}
trap cleanup EXIT
for net in home office; do
    docker network create --internal "$prefix-$net" >/dev/null
    networks+=("$prefix-$net")
done
launch() {
    local role=$1 lan=$2 class=$3
    shift 3
    docker run --name "$prefix-$role" -d --network "$prefix-$lan" --cap-drop ALL \
        --user "$(id -u):$(id -g)" -v "$PWD/core/build/nearby-probes:/app:ro" \
        -v "$data:/signals" --entrypoint java "$image" -cp '/app:/app/*' \
        "dev.calendarquiet.core.$class" "$@" >/dev/null
    clients+=("$prefix-$role")
}
wait_for() {
    for _ in {1..600}; do
        [[ -e "$data/$1" ]] && return
        sleep 0.1
    done
    echo "Missing signal $1" >&2
    exit 1
}
launch publisher home LanProbe /signals home /tmp/keys
launch scanner home LanProbe /signals phone /tmp/keys
for client in "${clients[@]}"; do [[ $(timeout 90s docker wait "$client") == 0 ]]; done
for role in home mac tablet phone; do launch "$role" home RoamingProbe "$role"; done
launch office office RoamingProbe office
for lan in office home; do
    wait_for "to-$lan"
    old=home
    if [[ $lan == home ]]; then old=office; fi
    docker network disconnect "$prefix-$old" "$prefix-phone"
    docker network connect "$prefix-$lan" "$prefix-phone"
done
for role in home tablet mac; do wait_for "received-$role"; done
touch "$data/end"
for client in "${clients[@]}"; do [[ $(timeout 90s docker wait "$client") == 0 ]]; done
