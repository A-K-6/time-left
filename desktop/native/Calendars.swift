import EventKit
import Foundation

struct Request: Decodable {
    let ranges: [[Int64]]
    let hidden: Set<String>
}
struct Event: Encodable {
    let title: String
    let start, end: Int64
    let busy, allDay: Bool
}
struct CalendarData: Encodable {
    let id, name: String
    let events: [Event]
}

let store = EKEventStore()
let request = try JSONDecoder().decode(Request.self, from: FileHandle.standardInput.readDataToEndOfFile())
let handleAccess: (Bool, Error?) -> Void = { granted, _ in
    guard granted else { exit(2) }
    var calendars: [CalendarData] = []
    for calendar in store.calendars(for: .event) {
        let id = calendar.calendarIdentifier
        var events: [Event] = []
        if !request.hidden.contains(id) {
            for span in request.ranges {
                let predicate = store.predicateForEvents(
                    withStart: Date(timeIntervalSince1970: Double(span[0]) / 1000),
                    end: Date(timeIntervalSince1970: Double(span[1]) / 1000), calendars: [calendar])
                for event in store.events(matching: predicate) where event.status != .canceled {
                    if event.attendees?.contains(where: { $0.isCurrentUser && $0.participantStatus == .declined }) == true {
                        continue
                    }
                    events.append(Event(title: event.title ?? "Busy",
                        start: Int64(event.startDate.timeIntervalSince1970 * 1000),
                        end: Int64(event.endDate.timeIntervalSince1970 * 1000),
                        busy: event.availability != .free, allDay: event.isAllDay))
                    if events.count > 20000 { exit(3) }
                }
            }
        }
        calendars.append(CalendarData(id: id, name: calendar.title, events: events))
    }
    guard let data = try? JSONEncoder().encode(calendars) else { exit(3) }
    FileHandle.standardOutput.write(data)
    exit(0)
}
if #available(macOS 14, *) {
    store.requestFullAccessToEvents(completion: handleAccess)
} else {
    store.requestAccess(to: .event, completion: handleAccess)
}
dispatchMain()
