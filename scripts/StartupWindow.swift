import AppKit
import CoreGraphics
import Foundation

// Inspect only the geometry of the test process's regular windows.
let pid = Int(CommandLine.arguments[1])!
if CommandLine.arguments.contains("--quiet") {
    guard let app = NSRunningApplication(processIdentifier: pid_t(pid)) else { fatalError("Missing login process") }
    guard app.bundleIdentifier == "dev.calendarquiet.desktop" else { fatalError("Unexpected login app identity") }
    print("Login activation policy \(app.activationPolicy.rawValue), active \(app.isActive)")
    if app.isActive || app.activationPolicy == .regular { exit(1) }
}
let windows = CGWindowListCopyWindowInfo(.optionOnScreenOnly, kCGNullWindowID) as? [[String: Any]]
guard let windows else { fatalError("Window server unavailable") }
for window in windows {
    guard let owner = window[kCGWindowOwnerPID as String] as? NSNumber, owner.intValue == pid,
          let layer = window[kCGWindowLayer as String] as? NSNumber, layer.intValue == 0,
          let bounds = window[kCGWindowBounds as String] as? [String: NSNumber],
          let width = bounds["Width"], let height = bounds["Height"],
          width.intValue >= 100, height.intValue >= 60 else { continue }
    print("visible")
    exit(0)
}
print("hidden")
