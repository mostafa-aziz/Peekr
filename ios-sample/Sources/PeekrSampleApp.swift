import OSLog
import SQLite3
import SwiftUI
import UserNotifications

/// A tiny app with one button per thing Peekr can inspect on an iOS Simulator.
/// No Peekr code inside: Peekr reads everything from the outside.
@main
struct PeekrSampleApp: App {
    init() {
        Sample.shared.onLaunch()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in Sample.log.info("Opened deep link: \(url.absoluteString, privacy: .public)") }
        }
    }
}

/// The darkMode and fontScale prefs, as the screen applies them (never displayed).
struct Appearance: Equatable {
    var dark: Bool
    var fontScale: Double

    /// Peekr edits UserDefaults from outside the app, so re-sync with the preferences daemon
    /// before reading; otherwise this process could keep serving its cached values.
    static func current() -> Appearance {
        CFPreferencesAppSynchronize(kCFPreferencesCurrentApplication)
        let defaults = UserDefaults.standard
        let scale = defaults.double(forKey: "fontScale")
        return Appearance(dark: defaults.bool(forKey: "darkMode"), fontScale: scale > 0 ? min(max(scale, 0.5), 3) : 1)
    }
}

struct ContentView: View {
    @State private var status = "Open Peekr on your Mac, then tap a button."
    @State private var appearance = Appearance.current()
    /// External edits don't notify the app, so check about once a second.
    private let appearanceCheck = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationStack {
            List {
                Section { Text(status).foregroundStyle(.secondary) }
                Section("Peekr features") {
                    Button("Write logs") {
                        Sample.shared.writeLogs()
                        status = "Wrote 4 log lines"
                    }
                    Button("Insert database row") {
                        status = "notes.sqlite has \(Sample.shared.insertNote()) rows"
                    }
                    Button("Write preferences") {
                        Sample.shared.writePreferences()
                        status = "Updated UserDefaults"
                    }
                    Button("Allow notifications") {
                        Sample.shared.requestNotifications { granted in status = granted ? "Notifications allowed" : "Notifications denied" }
                    }
                    Button("Read feature flags") { status = Sample.shared.readFlags() }
                    Button("Crash the app", role: .destructive) { Sample.shared.crash() }
                }
            }
            .navigationTitle("Peekr Sample")
            .font(.system(size: 17 * appearance.fontScale))
        }
        .preferredColorScheme(appearance.dark ? .dark : .light)
        .onAppear { logAppearance() }
        .onReceive(appearanceCheck) { _ in
            let latest = Appearance.current()
            if latest != appearance {
                appearance = latest
                logAppearance()
            }
        }
    }

    private func logAppearance() {
        Sample.log.info("Appearance: dark=\(appearance.dark, privacy: .public), fontScale=\(appearance.fontScale, privacy: .public)")
    }
}

final class Sample {
    static let shared = Sample()
    static let log = Logger(subsystem: "dev.peekr.sample.ios", category: "sample")

    private let defaults = UserDefaults.standard

    func onLaunch() {
        Sample.log.info("Peekr sample launched")
        _ = readFlags()
        writePreferences()
        _ = insertNote()
        // Used by Peekr's CI test to produce a crash report: `simctl launch … -crash`.
        if ProcessInfo.processInfo.arguments.contains("-crash") {
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) { self.crash() }
        }
    }

    /// Wrap the normal flag lookup (e.g. Firebase Remote Config); Peekr's overrides win in debug builds.
    func readFlags() -> String {
        let onboarding = PeekrFlags.bool("new_onboarding", default: false)
        let title = PeekrFlags.string("welcome_title", default: "Welcome")
        let maxItems = PeekrFlags.number("max_items", default: 20)
        let line = "Flags: new_onboarding=\(onboarding), welcome_title=\(title), max_items=\(Int(maxItems))"
        Sample.log.info("\(line, privacy: .public)")
        return line
    }

    func writeLogs() {
        Sample.log.debug("Debug message from the sample")
        Sample.log.info("Info message from the sample")
        Sample.log.error("Error message from the sample")
        Sample.log.fault("Fault message from the sample")
    }

    func writePreferences() {
        defaults.set("peekr_ios", forKey: "username")
        defaults.set(defaults.integer(forKey: "launchCount") + 1, forKey: "launchCount")
        defaults.set(!defaults.bool(forKey: "darkMode"), forKey: "darkMode")
        defaults.set(1.15, forKey: "fontScale")
        defaults.set(["debug", "sample"], forKey: "tags")
        Sample.log.info("Wrote UserDefaults, launchCount=\(self.defaults.integer(forKey: "launchCount"))")
    }

    /// Inserts a row into Library/Application Support/notes.sqlite and returns the row count.
    func insertNote() -> Int {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var db: OpaquePointer?
        guard sqlite3_open(dir.appendingPathComponent("notes.sqlite").path, &db) == SQLITE_OK else { return 0 }
        defer { sqlite3_close(db) }
        sqlite3_exec(db, "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, created_at INTEGER NOT NULL)", nil, nil, nil)
        let title = "Note #\(Int.random(in: 1000...9999))"
        sqlite3_exec(db, "INSERT INTO notes (title, created_at) VALUES ('\(title)', \(Int(Date().timeIntervalSince1970)))", nil, nil, nil)
        var statement: OpaquePointer?
        var count = 0
        if sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM notes", -1, &statement, nil) == SQLITE_OK, sqlite3_step(statement) == SQLITE_ROW {
            count = Int(sqlite3_column_int(statement, 0))
        }
        sqlite3_finalize(statement)
        Sample.log.info("Inserted \(title, privacy: .public); notes now has \(count) rows")
        return count
    }

    func requestNotifications(_ done: @escaping (Bool) -> Void) {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { granted, _ in
            DispatchQueue.main.async { done(granted) }
        }
    }

    func crash() {
        Sample.log.fault("About to crash on purpose")
        fatalError("Peekr sample crash")
    }
}

/// Peekr feature-flag overrides (copied from Peekr's README). Debug builds read the value Peekr sets;
/// release builds always use the app's own value.
enum PeekrFlags {
    static func bool(_ key: String, default value: Bool) -> Bool {
        override(key).map { $0 == "true" } ?? value
    }
    static func string(_ key: String, default value: String) -> String { override(key) ?? value }
    static func number(_ key: String, default value: Double) -> Double { override(key).flatMap(Double.init) ?? value }

    private static func override(_ key: String) -> String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "peekr.flag.\(key)")
        #else
        return nil
        #endif
    }
}
