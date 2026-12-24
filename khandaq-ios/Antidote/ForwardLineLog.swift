// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the lines of the forwarded files of one chat's
/// log (ForwardLine), read from the stored ids whenever the log changes. Nothing of it is stored. A file says "Forwarded
/// from" and the name over itself from its line; the row of the line is drawn by its file, the way a merged caption is,
/// and its words are the caption of a photo or a video. An album draws its own: its caption is its line
/// (MediaAlbumLog). Main queue.
final class ForwardLineLog {
    static let empty = ForwardLineLog(lines: [:], files: [:], newestFileDate: nil)

    /// The line of each file, by the unique identifier of the file.
    private let lineOfFile: [String: OCTMessageAbstract]
    /// The file of each line, by the unique identifier of the line.
    private let fileOfLine: [String: OCTMessageAbstract]
    /// What the lines are made of, to tell a change of them from a change of what their rows show.
    let signature: String
    /// KHANDAQ (task 48 A): when the newest file the reading took that a line may follow came (its dateInterval); nil
    /// for none. A text that comes more than ForwardLine.lineMs after it is no line, where lines go by time
    /// (AlbumLogGate).
    let newestFileDate: TimeInterval?

    private init(lines: [String: OCTMessageAbstract], files: [String: OCTMessageAbstract], newestFileDate: TimeInterval?) {
        lineOfFile = lines
        fileOfLine = files
        self.newestFileDate = newestFileDate
        signature = lines.keys.sorted().map { file in
            let line = lines[file]
            let text = line.flatMap { $0.isInvalidated ? nil : $0.messageText?.text } ?? ""
            return file + ":" + (line?.uniqueIdentifier ?? "") + ":" + text
        }.joined(separator: ";")
    }

    var isEmpty: Bool {
        return lineOfFile.isEmpty
    }

    /// The line `file` was forwarded with; nil for none.
    func line(of file: OCTMessageAbstract) -> OCTMessageAbstract? {
        guard !file.isInvalidated, let id = file.uniqueIdentifier, let line = lineOfFile[id], !line.isInvalidated else {
            return nil
        }
        return line
    }

    /// The file whose line `message` is; nil for a row that is no line.
    func file(ofLine message: OCTMessageAbstract) -> OCTMessageAbstract? {
        guard !message.isInvalidated, let id = message.uniqueIdentifier, let file = fileOfLine[id], !file.isInvalidated else {
            return nil
        }
        return file
    }

    /// Whether the row of `message` is the line of a file, which that file draws.
    func hides(_ message: OCTMessageAbstract) -> Bool {
        return file(ofLine: message) != nil
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): how many of the messages `ids` (by unique
    /// identifier) count, as the down button counts what came below: a line whose file is among them counts with its
    /// file, once.
    func countedWithTheirFiles(_ ids: Set<String>) -> Int {
        return ids.filter { id in
            guard let file = fileOfLine[id], !file.isInvalidated, let fileId = file.uniqueIdentifier else {
                return true
            }
            return !ids.contains(fileId)
        }.count
    }

    // MARK: - Reading the rows

    /// The lines among `messages`, a chat's log sorted as the log is (newest first). `isGroup` reads the group's ids and
    /// its rule; `byTime`, the rule of a group in a chat whose texts keep no tag, Saved Messages (its notes are written
    /// right after their files); `withheld` says of a row of a group whether nobody confirmed its author.
    static func build(messages: Results<OCTMessageAbstract>, isGroup: Bool, byTime: Bool = false,
                      withheld: (OCTMessageAbstract) -> Bool) -> ForwardLineLog {
        let timed = isGroup || byTime
        let forward = ForwardLine.tagPrefixHex
        let circle = VideoMessage.tagPrefixHex
        let id = isGroup ? "messageFile.groupMsgIdHashHex" : "messageFile.fileIdHex"
        let files = messages.objects(with: NSPredicate(format: "%K BEGINSWITH[c] %@ OR %K BEGINSWITH[c] %@",
                                                       id, forward, id, circle))
        var picked: [OCTMessageAbstract] = []
        var seen = Set<String>()
        var windows: [(from: TimeInterval, to: TimeInterval)] = []
        for message in files.allObjects().reversed() {
            guard !message.isInvalidated, let id = message.uniqueIdentifier,
                  ForwardLine.saysALineFollows(idOf(message, isGroup: isGroup)), seen.insert(id).inserted else {
                continue
            }
            picked.append(message)
            windows.append((message.dateInterval, message.dateInterval + TimeInterval(ForwardLine.lineMs) / 1000))
        }
        guard !picked.isEmpty else {
            return .empty
        }
        let newestFileDate = windows.map { $0.from }.max()
        let texts: Results<OCTMessageAbstract>
        if timed {
            // A group's line has no tag: the texts within 5 s after a forwarded file are what may be one.
            let within = windows.map { window in
                NSPredicate(format: "dateInterval >= %@ AND dateInterval <= %@", NSNumber(value: window.from),
                            NSNumber(value: window.to))
            }
            texts = messages.objects(with: NSCompoundPredicate(andPredicateWithSubpredicates: [
                NSPredicate(format: "messageText != nil"),
                NSCompoundPredicate(orPredicateWithSubpredicates: within),
            ]))
        }
        else {
            texts = messages.objects(with: NSPredicate(format: "messageText.msgv3HashHex BEGINSWITH[c] %@", forward))
        }
        for message in texts.allObjects().reversed() {
            guard !message.isInvalidated, let id = message.uniqueIdentifier, seen.insert(id).inserted else {
                continue
            }
            picked.append(message)
        }
        // In the order the log reads them, oldest first.
        let ordered = picked.sorted { lhs, rhs in
            let left = (lhs.sortTimestamp > 0 ? lhs.sortTimestamp : lhs.dateInterval, lhs.dateInterval)
            let right = (rhs.sortTimestamp > 0 ? rhs.sortTimestamp : rhs.dateInterval, rhs.dateInterval)
            return left < right
        }
        let rows = ordered.map { row(of: $0, isGroup: isGroup, withheld: withheld) }
        let lines = ForwardLine.linesOf(rows, isGroup: timed)
        var lineOfFile: [String: OCTMessageAbstract] = [:]
        var fileOfLine: [String: OCTMessageAbstract] = [:]
        for (index, line) in lines.enumerated() {
            guard let line = line, let fileId = ordered[index].uniqueIdentifier,
                  let lineId = ordered[line].uniqueIdentifier else {
                continue
            }
            lineOfFile[fileId] = ordered[line]
            fileOfLine[lineId] = ordered[index]
        }
        return ForwardLineLog(lines: lineOfFile, files: fileOfLine, newestFileDate: newestFileDate)
    }

    /// The id `message` travels with: a file's to a person or in a group, a person's text's msgV3 id; nil for none.
    static func idOf(_ message: OCTMessageAbstract, isGroup: Bool) -> String? {
        if let file = message.messageFile {
            return isGroup ? file.groupMsgIdHashHex : file.fileIdHex
        }
        return isGroup ? nil : message.messageText?.msgv3HashHex
    }

    /// How `message` reads as a row of the search.
    static func row(of message: OCTMessageAbstract, isGroup: Bool,
                    withheld: (OCTMessageAbstract) -> Bool) -> ForwardLine.Row {
        let ms = Int64((message.dateInterval * 1000).rounded())
        let author = MediaAlbumLog.author(of: message, isGroup: isGroup, withheld: withheld)
        if message.messageFile != nil {
            return ForwardLine.Row(isFile: true, author: author, ms: ms, id: idOf(message, isGroup: isGroup), text: nil,
                                   aside: false)
        }
        let text = MessageReplyHelper.plainBody(for: message) ?? message.messageText?.text
        // KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): only a private message and a place are passed
        // over, as the reference of tools/forwards passes them; an action is a text of its author as any other. A
        // service line is a text of no member, never a line.
        let aside = message.groupPrivateMessage || message.groupSystemMessage || PushPreviewText.isLocation(text ?? "")
        return ForwardLine.Row(isFile: false, author: author, ms: ms, id: idOf(message, isGroup: isGroup), text: text,
                               aside: aside)
    }
}

extension ForwardLineLog {
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): of `messages`, the unread rows of one chat that
    /// count, how many are the line of a forwarded file among them, which counts with its file once.
    static func linesCountedWithTheirFiles(_ messages: [OCTMessageAbstract], isGroup: Bool,
                                           withheld: (OCTMessageAbstract) -> Bool) -> Int {
        let files = messages.contains { message in
            !message.isInvalidated && message.messageFile != nil
                && ForwardLineAlertGate.alertsWithItsLine(idOf(message, isGroup: isGroup))
        }
        guard files else {
            return 0
        }
        let ordered = messages.filter { !$0.isInvalidated }
            .sorted { ($0.sortTimestamp, $0.dateInterval) < ($1.sortTimestamp, $1.dateInterval) }
        let rows = ordered.map { row(of: $0, isGroup: isGroup, withheld: withheld) }
        return ForwardLine.linesCountedWithTheirFiles(rows, isGroup: isGroup)
    }

    /// KHANDAQ (task 48, C): of `messages`, some of the rows that count of one chat, how many are forwarded files that
    /// count with their line and find none among them (ChatListContent.unreadLowerBound).
    static func filesWithoutTheirLines(_ messages: [OCTMessageAbstract], isGroup: Bool,
                                       withheld: (OCTMessageAbstract) -> Bool) -> Int {
        let files = messages.filter { message in
            !message.isInvalidated && message.messageFile != nil
                && ForwardLineAlertGate.alertsWithItsLine(idOf(message, isGroup: isGroup))
        }.count
        guard files > 0 else {
            return 0
        }
        return files - linesCountedWithTheirFiles(messages, isGroup: isGroup, withheld: withheld)
    }
}

extension ForwardLineAlertGate {
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): whether a new row of someone else alerts, as far as the
    /// line of a forwarded file goes: a person's file and text by their ids, a group's file at its offer (which always
    /// alerts) and its text, a private message or a place aside. Its author as an album's gate names them.
    func alerts(for message: OCTMessageAbstract, isGroup: Bool, nowMs: Int64) -> Bool {
        guard !message.isInvalidated else {
            return true
        }
        let row = ForwardLineLog.row(of: message, isGroup: isGroup, withheld: { _ in false })
        let chat = message.chatUniqueIdentifier
        if row.isFile {
            if isGroup {
                groupFile(chat: chat, author: row.author, id: row.id, nowMs: nowMs)
                return true
            }
            return personFile(chat: chat, author: row.author, id: row.id, nowMs: nowMs)
        }
        if isGroup {
            return groupText(chat: chat, author: row.author, aside: row.aside, text: row.text, nowMs: nowMs)
        }
        return personText(chat: chat, author: row.author, id: row.id, nowMs: nowMs)
    }
}
