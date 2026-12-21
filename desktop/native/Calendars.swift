import AppKit
import CoreGraphics
import EventKit
import Foundation
import ServiceManagement

// Resolve only bundle IDs already found for the selected day. No launch, calendar
// access, disk cache, or history in process arguments.
if CommandLine.arguments.dropFirst().first == "--app-names" {
    let data = FileHandle.standardInput.readDataToEndOfFile()
    guard let ids = try? JSONDecoder().decode([String].self, from: data), ids.count <= 1024 else { exit(2) }
    var labels: [String: String] = [:]
    for id in ids {
        guard let url = NSWorkspace.shared.urlForApplication(withBundleIdentifier: id) else { continue }
        let name = FileManager.default.displayName(atPath: url.path)
        labels[id] = name.hasSuffix(".app") ? String(name.dropLast(4)) : name
    }
    FileHandle.standardOutput.write(try JSONEncoder().encode(labels))
    exit(0)
}

// A per-user LaunchAgent also works on Monterey. It may not be registered
// until the next login. Never override a user or administrator's veto.
if CommandLine.arguments.dropFirst().first == "--login-status" {
    guard CommandLine.arguments.count == 3 else { exit(2) }
    if #available(macOS 13, *) {
        let url = URL(fileURLWithPath: CommandLine.arguments[2])
        if SMAppService.statusForLegacyPlist(at: url) == .requiresApproval {
            print("disabled")
            exit(0)
        }
    }
    print("allowed")
    exit(0)
}

// The foreground query never initializes EventKit or requests Calendar access.
if CommandLine.arguments.dropFirst().first == "--foreground" {
    guard let session = CGSessionCopyCurrentDictionary() as? [String: Any],
          let onConsole = session[kCGSessionOnConsoleKey as String] as? Bool else { exit(2) }
    let input: [CGEventType] = [.keyDown, .keyUp, .flagsChanged, .mouseMoved, .scrollWheel,
                                .leftMouseDown, .leftMouseUp, .leftMouseDragged,
                                .rightMouseDown, .rightMouseUp, .rightMouseDragged,
                                .otherMouseDown, .otherMouseUp, .otherMouseDragged, .tabletPointer]
    guard onConsole, session["CGSSessionScreenIsLocked"] as? Bool != true,
          input.contains(where: {
              CGEventSource.secondsSinceLastEventType(.combinedSessionState, eventType: $0) < 60
          }),
          let app = NSWorkspace.shared.frontmostApplication,
          app.activationPolicy == .regular,
          let id = app.bundleIdentifier ?? app.executableURL?.lastPathComponent else {
        print("{}")
        exit(0)
    }
    let item = ["id": id, "name": app.localizedName ?? id]
    FileHandle.standardOutput.write(try JSONEncoder().encode(item))
    exit(0)
}

struct Request: Decodable {
    let ranges: [[Int64]]
    let hidden: Set<String>
    let change: Change?
}
struct Change: Decodable {
    let calendar, title: String
    let id, version: String?
    let start, end: Int64
    let allDay: Bool
}
struct Event: Encodable {
    let id, version: String?
    let editable: Bool
    let title: String
    let start, end: Int64
    let busy, allDay: Bool
}
struct CalendarData: Encodable {
    let id, name: String
    let color: String?
    let writable: Bool
    let events: [Event]
}

func sourceColor(_ color: CGColor?) -> String? {
    guard let space = CGColorSpace(name: CGColorSpace.sRGB),
          let components = color?.converted(to: space, intent: .defaultIntent, options: nil)?.components,
          components.count >= 3 else { return nil }
    return "#" + components.prefix(3).map {
        String(format: "%02x", Int((max(0, min(1, $0)) * 255).rounded()))
    }.joined()
}

let store = EKEventStore()
// Watch only after a normal read obtained permission. A separate pipe lets
// the desktop stop this helper on disconnect, quit or unexpected parent exit.
if CommandLine.arguments.dropFirst().first == "--watch" {
    let access = EKEventStore.authorizationStatus(for: .event)
    if #available(macOS 14, *) {
        guard access == .fullAccess else { exit(2) }
    } else {
        guard access == .authorized else { exit(2) }
    }
    _ = store.calendars(for: .event)
    _ = NotificationCenter.default.addObserver(forName: .EKEventStoreChanged,
                                               object: store, queue: .main) { _ in
        FileHandle.standardOutput.write(Data([1]))
    }
    FileHandle.standardInput.readabilityHandler = { pipe in
        if pipe.availableData.isEmpty { exit(0) }
    }
    dispatchMain()
}

let request = try JSONDecoder().decode(Request.self, from: FileHandle.standardInput.readDataToEndOfFile())
func version(_ event: EKEvent) -> String? {
    event.lastModifiedDate.map { String($0.timeIntervalSinceReferenceDate.bitPattern) }
}

func mayEdit(_ event: EKEvent) -> Bool {
    event.calendar.allowsContentModifications && !event.hasAttendees &&
        !event.hasRecurrenceRules && !event.isDetached && event.status != .canceled &&
        event.eventIdentifier != nil && version(event) != nil
}

// Recheck permissions and the exact event in this fresh store. Never replace
// an event that disappeared, moved to another calendar or changed since display.
func save(_ change: Change) -> String {
    guard let calendar = store.calendar(withIdentifier: change.calendar),
          calendar.allowsContentModifications else { return "readonly" }
    guard change.end > change.start, !change.title.isEmpty else { return "invalid" }
    let event: EKEvent
    if let id = change.id {
        guard let existing = store.event(withIdentifier: id),
              existing.calendar.calendarIdentifier == change.calendar,
              existing.eventIdentifier == id, mayEdit(existing),
              version(existing) == change.version else { return "changed" }
        event = existing
    } else {
        guard change.version == nil else { return "changed" }
        event = EKEvent(eventStore: store)
        event.calendar = calendar
    }
    event.title = change.title
    event.isAllDay = change.allDay
    event.startDate = Date(timeIntervalSince1970: Double(change.start) / 1000)
    event.endDate = Date(timeIntervalSince1970: Double(change.end) / 1000)
    do {
        try store.save(event, span: .thisEvent, commit: true)
        return "saved"
    } catch { return "failed" }
}

let handleAccess: (Bool, Error?) -> Void = { granted, _ in
    guard granted else { exit(2) }
    if let change = request.change {
        print(save(change))
        exit(0)
    }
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
                    events.append(Event(id: event.eventIdentifier, version: version(event),
                        editable: mayEdit(event), title: event.title ?? "Busy",
                        start: Int64(event.startDate.timeIntervalSince1970 * 1000),
                        end: Int64(event.endDate.timeIntervalSince1970 * 1000),
                        busy: event.availability != .free, allDay: event.isAllDay))
                    if events.count > 20000 { exit(3) }
                }
            }
        }
        let account = calendar.source?.title ?? ""
        let title = calendar.title
        let name = account.isEmpty ? title : "\(title) · \(account)"
        calendars.append(CalendarData(id: id, name: name, color: sourceColor(calendar.cgColor),
            writable: calendar.allowsContentModifications, events: events))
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
