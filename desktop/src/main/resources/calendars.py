"""Read enabled Evolution Data Server calendars using the desktop session."""
import json
import sys
import time
import gi

gi.require_version("ECal", "2.0")
from gi.repository import ECal, EDataServer, GLib, ICalGLib as ICal


def declined_by_owner(component, address):
    # Another guest's RSVP says nothing about the person using this calendar.
    if not address:
        return False
    kind = ICal.PropertyKind.ATTENDEE_PROPERTY
    attendee = component.get_first_property(kind)
    while attendee:
        status = attendee.get_first_parameter(ICal.ParameterKind.PARTSTAT_PARAMETER)
        if status and status.get_partstat() == ICal.ParameterPartstat.DECLINED:
            email = ECal.util_get_property_email(attendee)
            if email and ECal.util_email_addresses_equal(address, email):
                return True
        attendee = component.get_next_property(kind)
    return False


def read_calendar(source, ranges, hidden):
    key = source.get_uid()
    events = []
    extension = source.get_extension(EDataServer.SOURCE_EXTENSION_CALENDAR)
    calendar = {"id": key, "name": source.get_display_name(), "color": extension.get_color(),
                "events": events}
    if key in hidden:
        return calendar

    # The local file backend never has to establish a remote connection.
    # ECal's unsigned -1 sentinel skips only the remote connection wait.
    wait = GLib.MAXUINT32 if extension.get_backend_name() == "local" else 5
    client = ECal.Client.connect_sync(source, ECal.ClientSourceType.EVENTS, wait, None)
    zone = ICal.Timezone.get_builtin_timezone(sys.argv[1]) or ICal.Timezone.get_utc_timezone()
    client.set_default_timezone(zone)
    try:
        _, address = client.get_backend_property_sync(ECal.BACKEND_PROPERTY_CAL_EMAIL_ADDRESS, None)
    except GLib.Error:
        address = None

    def millis(value):
        if value.is_date():
            return int(time.mktime((value.get_year(), value.get_month(), value.get_day(),
                                    0, 0, 0, 0, 0, -1))) * 1000
        return value.as_timet_with_zone(value.get_timezone() or zone) * 1000

    def occurrence(component, start, end, *_):
        if component.get_status() == ICal.PropertyStatus.CANCELLED or declined_by_owner(component, address):
            return True
        prop = component.get_first_property(ICal.PropertyKind.TRANSP_PROPERTY)
        free = prop and prop.get_transp() in (ICal.PropertyTransp.TRANSPARENT,
                                              ICal.PropertyTransp.TRANSPARENTNOCONFLICT)
        events.append({"id": component.get_uid(), "title": component.get_summary() or "Busy", "start": millis(start),
                       "end": millis(end), "allDay": start.is_date(), "busy": not free})
        return len(events) <= 20000

    for start, end in ranges:
        client.generate_instances_sync(start // 1000, end // 1000, None, occurrence, None)
        if len(events) > 20000:
            raise ValueError("Too many events")
    return calendar


if __name__ == "__main__":
    request = json.load(sys.stdin)
    registry = EDataServer.SourceRegistry.new_sync(None)
    sources = registry.list_enabled(EDataServer.SOURCE_EXTENSION_CALENDAR)
    print(json.dumps([read_calendar(source, request["ranges"], request["hidden"]) for source in sources]))
