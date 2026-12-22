// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #122): a forward to several chats at once against the cases every client shares
/// (tools/forward-targets/forward_target_vectors.json, docs/DESIGN-forward-multi.md sections 4 to 6): the rows of the
/// picker, the taps, what goes to each chat, and what the person is told. Every case goes through ForwardTargets.
final class ForwardTargetVectorsTests: XCTestCase {
    func testTheCapIsTheOneOfTheRule() throws {
        XCTAssertEqual(ForwardTargets.maxChats, (try Self.vectors()["maxChats"] as? NSNumber)?.intValue)
    }

    /// The words of the contract (section 9), in each of the four languages of the app.
    func testTheWordsOfTheForwardAreTranslated() {
        let saved = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let savedApple = UserDefaults.standard.object(forKey: "AppleLanguages")
        defer {
            UserDefaults.standard.set(saved, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedApple, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        let words: [String: [String]] = [
            "en": ["Add a comment", "Send (3)", "Send to chats: 3", "You can choose up to 20 chats", "Forwarded to chats: 3",
                   "Not sent to L: R", "A deleted message was not forwarded", "Read only",
                   "Files that are not on this device yet can't be forwarded"],
            "ru": ["Добавить комментарий", "Отправить (3)", "Отправить в чаты: 3", "Можно выбрать не больше 20 чатов",
                   "Переслано в чаты: 3", "Не отправлено в L: R", "Удалённое сообщение не переслано", "Только чтение",
                   "Файлы, которых ещё нет на этом устройстве, переслать нельзя"],
            "ar": ["أضف تعليقًا", "إرسال (3)", "إرسال إلى الدردشات: 3", "يمكنك اختيار 20 دردشة كحد أقصى",
                   "تمت إعادة التوجيه إلى الدردشات: 3",
                   // KHANDAQ (task 25): a value with a Latin letter stands isolated in a sentence written right to left.
                   "لم يُرسل إلى \u{2068}L\u{2069}: \u{2068}R\u{2069}", "لم تتم إعادة توجيه رسالة محذوفة", "للقراءة فقط",
                   "لا يمكن إعادة توجيه ملفات ليست على هذا الجهاز بعد"],
            "zh": ["添加评论", "发送（3）", "发送到聊天：3", "最多可选择 20 个聊天", "已转发到聊天：3", "未发送到 L：R",
                   "已删除的消息未转发", "只读", "尚未下载到此设备的文件无法转发"],
        ]
        for (language, expected) in words {
            AppLanguage.set(language)
            let said = [String(localized: "air_forward_comment_hint"),
                        String(localizedKeepingDigits: "air_forward_send_format", 3),
                        String(localizedKeepingDigits: "air_forward_send_spoken", 3),
                        String(localizedKeepingDigits: "air_forward_full"),
                        String(localizedKeepingDigits: "air_forward_done_many", 3),
                        String(localized: "air_forward_not_sent", "L", "R"),
                        String(localized: "air_forward_deleted"),
                        String(localized: "air_forward_read_only"),
                        String(localized: "air_forward_files_away")]
            XCTAssertEqual(said, expected, language)
            for key in ["air_forward_title", "air_forward_search", "air_forward_none"] {
                XCTAssertNotEqual(String(localized: key), key, "\(language) \(key)")
            }
        }
    }

    func testEveryRowCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["rows"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let chats = try Self.chats(one["chats"])
            let privateOf = one["privateOf"] as? String
            let rows = ForwardTargets.rows(chats, privateOf: privateOf, query: one["query"] as? String)
                .map { $0.id + ($0.dimmed ? " dimmed" : "") }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], letter)
            let expected = try XCTUnwrap(expect["rows"] as? [[String: Any]], letter).map { row -> String in
                ((row["id"] as? String) ?? "") + (((row["dimmed"] as? Bool) ?? false) ? " dimmed" : "")
            }
            XCTAssertEqual(rows, expected, letter)
            XCTAssertEqual(ForwardTargets.marked(one["chosen"] as? [String] ?? [], chats: chats, privateOf: privateOf),
                           expect["chosen"] as? [String] ?? [], letter)
        }
    }

    /// KHANDAQ (22.12.2026, G11): the cases of a group we left are among the cases of the rows, and iOS lists such a
    /// group in none of them and keeps no mark of it (MessageForwarder.targets gives a group we left that `gone`).
    func testTheCasesOfAGroupWeLeftAreRun() throws {
        let cases = try XCTUnwrap(try Self.vectors()["rows"] as? [[String: Any]])
        var run: [String] = []
        for one in cases {
            let chats = try Self.chats(one["chats"])
            let left = chats.filter { $0.gone == .left }.map { $0.id }
            guard !left.isEmpty else {
                continue
            }
            let letter = one["letter"] as? String ?? "?"
            run.append(letter)
            let privateOf = one["privateOf"] as? String
            let rows = ForwardTargets.rows(chats, privateOf: privateOf, query: one["query"] as? String).map { $0.id }
            XCTAssertTrue(Set(rows).isDisjoint(with: left), letter)
            let marked = ForwardTargets.marked(one["chosen"] as? [String] ?? [], chats: chats, privateOf: privateOf)
            XCTAssertTrue(Set(marked).isDisjoint(with: left), letter)
        }
        XCTAssertTrue(run.contains("r5"), "the case of a group we left is not run: \(run)")
    }

    func testEveryChooseCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["choose"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            var byId: [String: ForwardTargets.Chat] = [:]
            for chat in try Self.chats(one["chats"]) {
                byId[chat.id] = chat
            }
            var chosen: [String] = []
            for step in try XCTUnwrap(one["expect"] as? [[String: Any]], letter) {
                let tap = step["tap"] as? String ?? ""
                let chat = try XCTUnwrap(byId[tap], "\(letter) \(tap)")
                let said = ForwardTargets.tap(&chosen, chat)
                XCTAssertEqual(said.rawValue, step["said"] as? String, "\(letter) \(tap)")
                XCTAssertEqual(chosen, step["chosen"] as? [String] ?? [], "\(letter) \(tap)")
            }
        }
    }

    func testEveryPlanCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["plan"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let chosen = try XCTUnwrap(one["chosen"] as? [[String: Any]], letter).map { chat -> ForwardTargets.Chat in
                let id = chat["id"] as? String ?? ""
                return ForwardTargets.Chat(id: id, kind: ForwardTargets.Kind(rawValue: chat["kind"] as? String ?? "") ?? .person,
                                           title: id, pinned: false, pinIndex: -1, latestMs: 0, refusal: "", gone: .none)
            }
            let messages = try XCTUnwrap(one["messages"] as? [[String: Any]], letter)
            let ids = messages.map { $0["id"] as? String ?? "" }
            let facts = try messages.map { message -> ForwardTargets.Fact in
                let kind = try XCTUnwrap(ForwardTargets.Fact.Kind(rawValue: message["kind"] as? String ?? ""), letter)
                return ForwardTargets.Fact(kind: kind, gone: message["gone"] as? Bool ?? false)
            }
            let plan = ForwardTargets.plan(chosen, messages: facts, comment: one["comment"] as? String)

            let expect = try XCTUnwrap(one["expect"] as? [String: Any], letter)
            XCTAssertEqual(plan.deleted, (expect["deleted"] as? NSNumber)?.intValue, letter)
            var expected: [String] = []
            for chat in try XCTUnwrap(expect["chats"] as? [[String: Any]], letter) {
                for send in chat["sends"] as? [[String: Any]] ?? [] {
                    expected.append((chat["id"] as? String ?? "") + " " + Self.expectedSend(send))
                }
            }
            var said: [String] = []
            for chat in plan.chats {
                for send in chat.sends {
                    said.append(chat.id + " " + Self.saidSend(send, ids: ids))
                }
            }
            XCTAssertEqual(said, expected, letter)
        }
    }

    func testEveryResultCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["result"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let outcomes = try XCTUnwrap(one["outcomes"] as? [[String: Any]], letter).map { outcome in
                ForwardTargets.Outcome(id: outcome["id"] as? String ?? "", title: outcome["title"] as? String ?? "",
                                       went: outcome["went"] as? Bool ?? false, refusal: outcome["refusal"] as? String ?? "")
            }
            let result = ForwardTargets.result(outcomes, deleted: (one["deleted"] as? NSNumber)?.intValue ?? 0)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], letter)
            XCTAssertEqual(result.open, expect["open"] as? String, letter)
            XCTAssertEqual(result.held, expect["held"] as? Bool, letter)
            XCTAssertEqual(result.sound, expect["sound"] as? Bool, letter)
            let expected = try XCTUnwrap(expect["lines"] as? [[Any]], letter).map { line -> ForwardTargets.ToastLine in
                switch line.first as? String {
                    case "forwarded":
                        return ForwardTargets.ToastLine(kind: .forwarded, count: (line[1] as? NSNumber)?.intValue ?? -1,
                                                        title: "", refusal: "")
                    case "notSent":
                        return ForwardTargets.ToastLine(kind: .notSent, count: 0, title: line[1] as? String ?? "",
                                                        refusal: line[2] as? String ?? "")
                    case "deleted":
                        return ForwardTargets.ToastLine(kind: .deleted, count: 0, title: "", refusal: "")
                    default:
                        XCTFail("\(letter): a line of no kind \(line)")
                        return ForwardTargets.ToastLine(kind: .deleted, count: -1, title: "?", refusal: "?")
                }
            }
            XCTAssertEqual(result.lines, expected, letter)
        }
    }

    // MARK: - Reading the cases

    static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/forward-targets/forward_target_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static func chats(_ value: Any?) throws -> [ForwardTargets.Chat] {
        return try XCTUnwrap(value as? [[String: Any]]).map { chat in
            ForwardTargets.Chat(id: chat["id"] as? String ?? "",
                                kind: ForwardTargets.Kind(rawValue: chat["kind"] as? String ?? "") ?? .person,
                                title: chat["title"] as? String ?? "",
                                pinned: chat["pinned"] as? Bool ?? false,
                                pinIndex: (chat["pinIndex"] as? NSNumber)?.intValue ?? -1,
                                latestMs: (chat["latestMs"] as? NSNumber)?.int64Value ?? 0,
                                refusal: chat["refusal"] as? String ?? "",
                                gone: (chat["gone"] as? String).flatMap { ForwardTargets.Gone(rawValue: $0) } ?? .none)
        }
    }

    private static func expectedSend(_ send: [String: Any]) -> String {
        let kind = send["send"] as? String ?? ""
        switch kind {
            case "comment":
                return "comment " + (send["words"] as? String ?? "")
            case "text":
                return "text " + (send["message"] as? String ?? "") + " " + (send["header"] as? String ?? "")
            default:
                return kind + " " + (send["message"] as? String ?? "")
        }
    }

    private static func saidSend(_ send: ForwardTargets.Send, ids: [String]) -> String {
        switch send.kind {
            case .comment:
                return "comment " + send.words
            case .text:
                return "text " + ids[send.message] + " " + (send.toSaved ? "saved" : "people")
            case .file:
                return "file " + ids[send.message]
            case .album:
                return "album " + ids[send.message]
        }
    }
}
