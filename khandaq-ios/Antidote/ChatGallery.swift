// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md; redesign v2): the rules of the gallery of a chat, kept apart from its screen
/// and read by the vectors every phone reads (tools/chat-gallery/chat_gallery_vectors.json): the tab of a file, what is
/// shown, the order under the days, and where an item stands and what a tap on it does.
enum ChatGallery {
    /// The tabs, in their order from the start of the screen (section 3).
    enum Tab: String, CaseIterable {
        case media
        case files
        case voice
    }

    enum Kind: String {
        case photo
        case video
        case file
        case voice
        case circle
    }

    /// Where the bytes of an item are (section 5).
    enum Transfer: String {
        case done
        case offered
        case moving
        case waitsConnection
        case stopped
        case declined
        case preparing
    }

    enum State: String {
        case here
        case preparing
        case waiting
        case coming
        case stopped
        case unshown
    }

    /// What a tap on an item does (section 6).
    enum Tap: String {
        case view
        case open
        case play
        case message
    }

    /// What a tap on an item that is not here does where it stands, the gallery staying open (section 6, item 5; version
    /// 2): its download starts, as its entry's Download or Download again starts it; a file of Khandaq Community held
    /// here is shown, as its entry's Show shows it; one on its way waits, its progress drawn.
    enum InPlace: String {
        case download
        case show
        case wait
    }

    /// The mark the log puts over a day (section 4).
    enum DayMark: String {
        case today
        case yesterday
        case sameYear
        case otherYear
    }

    // MARK: Section 3: the tab

    /// The tab and the kind of a file message by its name, size and id, as the log draws its entry before its bytes: a
    /// circle by its tag (VideoMessage), a voice note by the one rule of its name (OCTPushPreview.isVoiceNoteName), a
    /// photo or a video by the letters of its name (LargeFileRules.kindBeforeBytes; an AVIF a photo only where it is
    /// decoded), anything else a file. Once its bytes are here the log reads a file whose name gives no type by its
    /// bytes, a difference of the client the vectors have no case of (section 10).
    static func tab(name: String?, size: Int64, fileIdHex: String?,
                    decodesAVIF: Bool = LargeFileRules.decodesAVIF) -> (tab: Tab, kind: Kind) {
        if VideoMessage.circleDurationMs(name: name, size: size, idHex: fileIdHex) != nil {
            return (.voice, .circle)
        }
        if OCTPushPreview.isVoiceNoteName(name) {
            return (.voice, .voice)
        }
        switch LargeFileRules.kindBeforeBytes(of: name, decodesAVIF: decodesAVIF) {
            case .photo:
                return (.media, .photo)
            case .video:
                return (.media, .video)
            case .file:
                return (.files, .file)
        }
    }

    // MARK: Section 2: what is shown

    /// A row of the chat's log that holds a file, as section 2 reads it.
    struct Row<ID: Hashable>: Equatable {
        let id: ID
        /// The end of its auto-delete, in milliseconds since 1970; nil without one.
        let endMs: Int64?
        let hiddenMember: Bool
        let tray: Bool

        init(id: ID, endMs: Int64? = nil, hiddenMember: Bool = false, tray: Bool = false) {
            self.id = id
            self.endMs = endMs
            self.hiddenMember = hiddenMember
            self.tray = tray
        }
    }

    /// The rows the gallery shows, in the order given: not past their end (an end at `nowMs` is past), not a hidden
    /// member's, not the In transit tray's; and the earliest end still to come among them, when to read again.
    static func shown<ID>(_ rows: [Row<ID>], nowMs: Int64) -> (ids: [ID], nextEndMs: Int64?) {
        let kept = rows.filter { !$0.hiddenMember && !$0.tray && ($0.endMs.map { $0 > nowMs } ?? true) }
        return (kept.map { $0.id }, kept.compactMap { $0.endMs }.min())
    }

    // MARK: Section 4: the order and the days

    /// An item of a tab in the log's order, with the time its entry shows and its place in an album.
    struct Item<ID: Hashable>: Equatable {
        let id: ID
        let timeMs: Int64
        let albumKey: String?
        let albumIndex: Int

        init(id: ID, timeMs: Int64, albumKey: String? = nil, albumIndex: Int = 0) {
            self.id = id
            self.timeMs = timeMs
            self.albumKey = albumKey
            self.albumIndex = albumIndex
        }
    }

    /// A day of the gallery: its local date, the mark over it and its items, the newest first.
    struct Section<ID: Hashable>: Equatable {
        let day: DateComponents
        let mark: DayMark
        let items: [ID]
    }

    /// The items of a tab (the oldest first, as the log stands them) as the gallery shows them: an album is one unit at
    /// the place of its earliest row, its items in its order; the units go newest first, each under the local day of
    /// its first row on `calendar`'s clock; the days newest first, a day once, under the log's mark of the day.
    static func sections<ID>(_ items: [Item<ID>], nowMs: Int64, calendar: Calendar) -> [Section<ID>] {
        var units: [(time: Int64, items: [Item<ID>])] = []
        var albums: [String: Int] = [:]
        for item in items {
            guard let key = item.albumKey else {
                units.append((item.timeMs, [item]))
                continue
            }
            if let place = albums[key] {
                units[place].items.append(item)
            }
            else {
                albums[key] = units.count
                units.append((item.timeMs, [item]))
            }
        }
        var days: [DateComponents: [ID]] = [:]
        var order: [DateComponents] = []
        for unit in units.reversed() {
            let day = localDay(unit.time, calendar: calendar)
            if days[day] == nil {
                days[day] = []
                order.append(day)
            }
            let inOrder = unit.items.sorted { $0.albumIndex < $1.albumIndex }
            days[day]?.append(contentsOf: inOrder.map { $0.id })
        }
        order.sort { (calendar.date(from: $0) ?? .distantPast) > (calendar.date(from: $1) ?? .distantPast) }
        let today = localDay(nowMs, calendar: calendar)
        return order.map { Section(day: $0, mark: mark(of: $0, today: today, calendar: calendar), items: days[$0] ?? []) }
    }

    /// The local date of `ms` on `calendar`'s clock.
    static func localDay(_ ms: Int64, calendar: Calendar) -> DateComponents {
        return calendar.dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: TimeInterval(ms) / 1000))
    }

    /// The log's mark of `day` (AirDayMark): today, yesterday, a date of this year or of another one.
    static func mark(of day: DateComponents, today: DateComponents, calendar: Calendar) -> DayMark {
        if day == today {
            return .today
        }
        if let date = calendar.date(from: today), let before = calendar.date(byAdding: .day, value: -1, to: date),
           calendar.dateComponents([.year, .month, .day], from: before) == day {
            return .yesterday
        }
        return day.year == today.year ? .sameYear : .otherYear
    }

    // MARK: Sections 5 and 6: where an item stands and what a tap does

    /// Ours is here once its copy for sending is made, whatever its sending does; theirs once its bytes are all here,
    /// and then still not shown in Khandaq Community until its Show (MED-11). A photo or a video that is here opens in
    /// the viewer, a file in its reader, a voice note plays in its row; anything not here, and a circle, goes to its
    /// message in the chat. The mark is nil for an item that is here.
    static func state(kind: Kind, ours: Bool, transfer: Transfer, unshown: Bool = false) -> (state: State, mark: State?, tap: Tap) {
        let state: State
        if ours {
            state = transfer == .preparing ? .preparing : .here
        }
        else if transfer == .done && unshown {
            state = .unshown
        }
        else {
            switch transfer {
                case .done:
                    state = .here
                case .offered:
                    state = .waiting
                case .moving, .waitsConnection:
                    state = .coming
                case .stopped, .declined:
                    state = .stopped
                case .preparing:
                    state = .preparing
            }
        }
        let tap: Tap
        if state == .here {
            switch kind {
                case .photo, .video:
                    tap = .view
                case .file:
                    tap = .open
                case .voice:
                    tap = .play
                case .circle:
                    tap = .message
            }
        }
        else {
            tap = .message
        }
        return (state, state == .here ? nil : state, tap)
    }

    /// Version 2 of section 6, item 5: what a tap on an item in `state` does in place; nil for one that is here, whose
    /// tap is `state(kind:ours:transfer:unshown:).tap`.
    static func inPlace(_ state: State) -> InPlace? {
        switch state {
            case .here:
                return nil
            case .waiting, .stopped:
                return .download
            case .unshown:
                return .show
            case .coming, .preparing:
                return .wait
        }
    }
}
