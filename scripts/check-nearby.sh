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
trap 'exit 143' TERM
for net in home office; do
    docker network create --internal "$prefix-$net" >/dev/null
    networks+=("$prefix-$net")
done
launch() {
    local role=$1 lan=$2 class=$3
    local build=$PWD/core/build/nearby-probes
    if [[ $role == old-* ]]; then build=$TL1_PROBES; fi
    shift 3
    docker run --name "$prefix-$role" -d --network "$prefix-$lan" --cap-drop ALL \
        --user "$(id -u):$(id -g)" -v "$build:/app:ro" \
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
pair() {
    local mode=$1 publisher=$2 scanner=$3
    mkdir "$data/$mode"
    launch "$publisher" home LanProbe "/signals/$mode" home /tmp/keys "$mode"
    launch "$scanner" home LanProbe "/signals/$mode" phone /tmp/keys "$mode"
}
pair timing publisher scanner
pair direct direct-publisher direct-scanner
# Optionally supply the unmodified nearbyProbes output from a TL1 release.
if [[ -n ${TL1_PROBES:-} ]]; then
    pair legacy publisher-legacy old-scanner
    pair old old-publisher scanner-legacy
fi
# Opt into the real two-minute expiry window without changing production clocks.
if [[ ${TL_TEST_EXPIRY:-0} == 1 ]]; then pair expiry expiry-publisher expiry-scanner; fi
wait_for direct/disconnect
docker network disconnect "$prefix-home" "$prefix-direct-scanner"
wait_for direct/offline
docker network connect "$prefix-home" "$prefix-direct-scanner"
for client in "${clients[@]}"; do [[ $(timeout 140s docker wait "$client") == 0 ]]; done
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
wait_for returned
touch "$data/end"
for client in "${clients[@]}"; do [[ $(timeout 140s docker wait "$client") == 0 ]]; done
