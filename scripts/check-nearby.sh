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
recovery() {
    local mode=$1 count=$2
    mkdir "$data/$mode"
    for role in publisher scanner; do
        launch "$mode-$role" home RecoveryProbe "$role" "$count" "$mode"
    done
    if [[ $mode == loss ]]; then
        # The helper only sees the disposable scanner's isolated network namespace.
        # Never pass NET_ADMIN to a test client or touch a host interface.
        docker image inspect "$TL_NETEM_IMAGE" >/dev/null
        docker run --rm --network "container:$prefix-loss-scanner" --cap-drop ALL --cap-add NET_ADMIN \
            --entrypoint tc "$TL_NETEM_IMAGE" qdisc replace dev eth0 root netem delay 60ms loss 2% seed 42
    fi
    touch "$data/$mode/begin"
}
if [[ ${TL_TEST_CYCLES:-0} != 0 ]]; then recovery cycles "$TL_TEST_CYCLES"; fi
if [[ -n ${TL_NETEM_IMAGE:-} ]]; then recovery loss 5; fi
pair() {
    local mode=$1 publisher=$2 scanner=$3
    mkdir "$data/$mode"
    launch "$publisher" home LanProbe "/signals/$mode" home /tmp/keys "$mode"
    launch "$scanner" home LanProbe "/signals/$mode" phone /tmp/keys "$mode"
}
pair timing publisher scanner
pair direct direct-publisher direct-scanner
pair skew skew-publisher skew-scanner
pair refresh refresh-publisher refresh-scanner
# The publisher joins a second bridge while running. Only that interface
# reaches the scanner. Both clients have multicast unavailable.
mkdir "$data/dual"
launch dual-publisher office LanProbe /signals/dual home /tmp/keys dual
docker network connect "$prefix-home" "$prefix-dual-publisher"
touch "$data/dual/attached"
launch dual-scanner home LanProbe /signals/dual phone /tmp/keys dual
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
wait_for refresh/ready-home
wait_for refresh/ready-phone
for role in publisher scanner; do
    docker network disconnect "$prefix-home" "$prefix-refresh-$role"
    docker network connect "$prefix-office" "$prefix-refresh-$role"
done
touch "$data/refresh/moved"
for client in "${clients[@]}"; do [[ $(timeout 300s docker wait "$client") == 0 ]]; done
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
