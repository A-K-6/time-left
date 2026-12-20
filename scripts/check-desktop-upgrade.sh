#!/usr/bin/env bash
# Synthetic desktop 0.4.x data. Use a disposable user or XDG_STATE_HOME only.
set -euo pipefail
state=${2:?expected seed or check and a test state directory}
timer="$state/timer.properties"
case "$1" in
    seed)
        # Refuse to seed an existing profile, even an empty directory.
        mkdir "$state"
        now=$(($(date +%s) * 1000))
        echo "$now" > "$state/.test-epoch"
        cat > "$timer" <<EOF
# Time Left
kind=FOCUS
title=Upgrade check
id=5d27b844-b779-472b-8123-a2d039caf9c2
completed=false
startedAt=$((now-180000))
endsAt=$((now-120000))
history=$((now-3600000))
focus=41
break=9
longBreak=22
every=3
sound=false
EOF
        echo '{"appointments":[],"choices":{"time-left:local":false},"useDevice":false}' > "$state/calendar.json"
        echo "{\"updates\":\"true\",\"checkedAt\":\"$now\"}" > "$state/updates.json"
        ;;
    check)
        now=$(cat "$state/.test-epoch")
        for _ in {1..100}; do
            if grep -qx 'completed=true' "$timer"; then break; fi
            sleep 0.1
        done
        for line in completed=true focus=41 break=9 longBreak=22 every=3 sound=false \
                "history=$((now-3600000)),$((now-120000))"; do
            grep -qFx "$line" "$timer" || { echo "Upgrade failed to preserve $line" >&2; exit 1; }
        done
        grep -qF '"time-left:local":false' "$state/calendar.json"
        grep -qF '"updates":"true"' "$state/updates.json"
        echo "Recovered expired focus exactly once and retained history, presets, calendar choice and update preference"
        ;;
    *) exit 2 ;;
esac
