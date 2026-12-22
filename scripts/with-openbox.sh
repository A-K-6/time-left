#!/bin/sh
# Called inside check.py's private Xvfb display. Leave Alt+drag and Alt+Escape to the tests.
set -eu
[ "${TIME_LEFT_TEST_WM:-}" = openbox ] || { echo "Run scripts/check.py instead." >&2; exit 1; }

profile=$(mktemp -d)
wm=
cleanup() {
    if [ -n "${wm:-}" ]; then
        kill "$wm" 2>/dev/null || true
        wait "$wm" || true
    fi
    rm -rf -- "$profile"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
printf '%s\n' '<openbox_config xmlns="http://openbox.org/3.4/rc"><keyboard/><mouse/></openbox_config>' > "$profile/rc.xml"
HOME="$profile" XDG_CACHE_HOME="$profile" XDG_CONFIG_HOME="$profile" \
    openbox --sm-disable --config-file "$profile/rc.xml" &
wm=$!
attempt=0
until xprop -root _NET_SUPPORTING_WM_CHECK | grep -q 'window id'; do
    kill -0 "$wm"
    attempt=$((attempt + 1))
    [ "$attempt" -lt 100 ] || { echo "Openbox did not start." >&2; exit 1; }
    sleep 0.05
done
"$@"
