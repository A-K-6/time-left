#!/usr/bin/env bash
# Synthetic native-calendar acceptance. Run where EDS is installed, using its own D-Bus and HOME.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
profile=$(mktemp -d /tmp/time-left-eds.XXXXXXXX)
trap 'rm -rf -- "$profile"' EXIT
mkdir "$profile"/{config,cache,data,run,services}
cp /usr/share/dbus-1/services/org.gnome.evolution.dataserver.{Calendar*,Sources*}.service "$profile/services/"
cat > "$profile/bus.conf" <<END
<busconfig>
  <type>session</type><keep_umask/>
  <listen>unix:tmpdir=$profile/run</listen><auth>EXTERNAL</auth>
  <servicedir>$profile/services</servicedir>
  <policy context="default"><allow send_destination="*"/><allow receive_sender="*"/><allow own="*"/></policy>
</busconfig>
END
env -i HOME="$profile" XDG_CONFIG_HOME="$profile/config" XDG_CACHE_HOME="$profile/cache" \
  XDG_DATA_HOME="$profile/data" XDG_RUNTIME_DIR="$profile/run" PATH=/usr/bin:/bin \
  LANG=C.UTF-8 TZ=Asia/Tehran GSETTINGS_BACKEND=memory GI_TYPELIB_PATH="${GI_TYPELIB_PATH:-}" \
  timeout 45 dbus-run-session --config-file="$profile/bus.conf" -- /usr/bin/python3 -I - <<'PY'
from datetime import datetime
import gi, json, os, runpy, subprocess
gi.require_version("ECal", "2.0")
from gi.repository import ECal, EDataServer, ICalGLib

assert os.environ["DBUS_SESSION_BUS_ADDRESS"].startswith("unix:path=" + os.environ["XDG_RUNTIME_DIR"] + "/")
assert os.path.samefile(os.path.dirname(os.environ["XDG_RUNTIME_DIR"]), os.environ["HOME"])
registry = EDataServer.SourceRegistry.new_sync(None)
sources = registry.list_enabled(EDataServer.SOURCE_EXTENSION_CALENDAR)
extension = EDataServer.SOURCE_EXTENSION_CALENDAR
local, = [s for s in sources if s.get_extension(extension).get_backend_name() == "local"]
hidden = [s.get_uid() for s in sources if s != local]
color = local.get_extension(extension).get_color()
client = ECal.Client.connect_sync(local, ECal.ClientSourceType.EVENTS, (1 << 32) - 1, None)
for uid, title, start, end, extra in [
    ("design", "جلسه · Design", ":20261220T080000Z", ":20261220T083000Z", "RRULE:FREQ=DAILY;COUNT=2"),
    ("free", "Open", ":20261220T090000Z", ":20261220T110000Z", "TRANSP:TRANSPARENT"),
    ("cancel", "Cancelled", ":20261220T090000Z", ":20261220T100000Z", "STATUS:CANCELLED"),
    ("day", "Day", ";VALUE=DATE:20261221", ";VALUE=DATE:20261222", "TRANSP:OPAQUE"),
]:
    raw = (f"BEGIN:VEVENT\r\nUID:{uid}@tl.invalid\r\nSUMMARY:{title}\r\n"
           f"DTSTART{start}\r\nDTEND{end}\r\n{extra}\r\nEND:VEVENT\r\n")
    ok, _ = client.create_object_sync(ICalGLib.Component.new_from_string(raw), ECal.OperationFlags.NONE, None)
    assert ok

def time(day, h=0, m=0):
    return int(datetime(2026, 12, day, h, m).timestamp() * 1000)

def read(skip):
    request = {"ranges": [[time(20), time(22)]], "hidden": skip}
    output = subprocess.check_output(["/usr/bin/python3", "-I", "desktop/src/main/resources/calendars.py",
                                      "Asia/Tehran"], input=json.dumps(request), text=True, timeout=20)
    source, = [s for s in json.loads(output) if s["id"] == local.get_uid()]
    return source

data = read(hidden)
events = data["events"]
assert len(events) == 4 and all(e["title"] != "Cancelled" for e in events)
assert sorted(e["start"] for e in events if e["title"] == "جلسه · Design") == [time(d, 11, 30) for d in [20, 21]]
assert {e["id"] for e in events if e["title"] == "جلسه · Design"} == {"design@tl.invalid"}
assert len({(e["id"], e["start"]) for e in events}) == 4
assert sorted((e["id"], e["start"]) for e in read(hidden)["events"]) == sorted((e["id"], e["start"]) for e in events)
assert any(e["title"] == "Open" and e["busy"] is False for e in events)
assert any(e["allDay"] and e["start"] == time(21) and e["end"] == time(22) for e in events)
assert read(hidden + [local.get_uid()])["events"] == []
assert data["color"] == color
# Local calendars often have no owner. Exercise the same parser with an explicit synthetic owner.
declined = runpy.run_path("desktop/src/main/resources/calendars.py")["declined_by_owner"]
invite = ICalGLib.Component.new_from_string(
    "BEGIN:VEVENT\r\nUID:invite@tl.invalid\r\n"
    "ATTENDEE;PARTSTAT=ACCEPTED:mailto:attending@tl.invalid\r\n"
    "ATTENDEE;PARTSTAT=DECLINED:mailto:away@tl.invalid\r\nEND:VEVENT\r\n")
assert declined(invite, "AWAY@tl.invalid")
assert not declined(invite, "attending@tl.invalid")
assert not declined(invite, "other@tl.invalid")
assert not declined(invite, None)
print("EDS passed · stable IDs, recurrence, timezone, free, all-day, cancelled, declined, visibility and color")
PY
