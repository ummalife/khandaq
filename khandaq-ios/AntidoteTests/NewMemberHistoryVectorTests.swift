// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #137): the history for new members against the shared vectors of docs/DESIGN-history-new-members.md,
/// read where the repository keeps them (tools/history/new_member_history_vectors.json), never from a copy. Every case of
/// every part: the packets byte by byte, what a receiver reads or drops, the setting, the order of the candidates, a
/// serve, the verdict, a row against a session and the next request; and the words of section 6 in the four languages.
final class NewMemberHistoryVectorTests: XCTestCase {
    private static let verdicts = ["serving", "hidden", "unknown", "busy", "nothing"]
    private static let forms: [OCTNewMemberHistoryForm: String] = [.text: "text", .whole: "whole", .voice: "voice",
                                                                   .preview: "preview"]

    // MARK: - The cases

    func testTheConstantsAreTheContracts() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["rule"] as? String, "docs/DESIGN-history-new-members.md")
        let c = try XCTUnwrap(vectors["constants"] as? [String: Any])
        XCTAssertEqual(uint(c["windowSeconds"]), kOCTNewMemberHistoryWindowSeconds)
        XCTAssertEqual(int(c["mostRows"]), kOCTNewMemberHistoryMostRows)
        XCTAssertEqual(uint(c["serveBytes"]), kOCTNewMemberHistoryServeBytes)
        XCTAssertEqual(uint(c["wholeFileMax"]), kOCTNewMemberHistoryWholeFileMax)
        XCTAssertEqual(uint(c["previewMax"]), kOCTNewMemberHistoryPreviewMax)
        XCTAssertEqual(int(c["previewSideMax"]), kOCTNewMemberHistoryPreviewSideMax)
        XCTAssertEqual(uint(c["voiceMax"]), kOCTNewMemberHistoryVoiceMax)
        XCTAssertEqual(int(c["chunkPayload"]), Int(kOCTNewMemberHistoryChunkPayload))
        XCTAssertEqual(uint(c["clockSlackSeconds"]), kOCTNewMemberHistoryClockSlackSeconds)
        XCTAssertEqual(Double(int(c["answerWaitSeconds"])), kOCTNewMemberHistoryAnswerWait)
        XCTAssertEqual(Double(int(c["stallSeconds"])), kOCTNewMemberHistoryStall)
        XCTAssertEqual(int(c["servesPerAttempt"]), kOCTNewMemberHistoryServesPerAttempt)
        XCTAssertEqual(int(c["probesPerAttempt"]), kOCTNewMemberHistoryProbesPerAttempt)
        XCTAssertEqual(Double(int(c["attemptHours"]) * 3600), kOCTNewMemberHistoryAttemptLifetime)
        XCTAssertEqual(int(c["servesPerHour"]), kOCTNewMemberHistoryServesPerHour)
        XCTAssertEqual(int(c["servesPerDay"]), kOCTNewMemberHistoryServesPerDay)
        XCTAssertEqual(int(c["batteryMinPercent"]), kOCTNewMemberHistoryBatteryMinPercent)
        XCTAssertEqual(c["voiceSuffix"] as? String, kOCTNewMemberHistoryVoiceSuffix)
        XCTAssertEqual(c["communityChatId"] as? String, kOCTNewMemberHistoryCommunityChatIdHex)
        // One Community: objcTox's copy of its chat id is the app's (rule 4).
        XCTAssertEqual(kOCTNewMemberHistoryCommunityChatIdHex, KhandaqCommunity.chatIdHex)
        let photos = try XCTUnwrap(c["photoExtensions"] as? [String])
        XCTAssertEqual(photos.count, 7)
        for photo in photos {
            XCTAssertTrue(OCTNewMemberHistory.isPhoto("a." + photo), photo)
            XCTAssertTrue(OCTNewMemberHistory.isPhoto("a." + photo.uppercased()), photo)
        }
        XCTAssertFalse(OCTNewMemberHistory.isPhoto("a.bmp"))
        XCTAssertFalse(OCTNewMemberHistory.isPhoto(".jpg"))
        let sizes = try XCTUnwrap(c["packetSizes"] as? [String: Any])
        XCTAssertEqual(int(sizes["request"]), Int(kOCTNewMemberHistoryRequestSize))
        XCTAssertEqual(int(sizes["answer"]), Int(kOCTNewMemberHistoryAnswerSize))
        XCTAssertEqual(int(sizes["preview"]), Int(kOCTNewMemberHistoryPreviewHeader))
        XCTAssertEqual(int(sizes["voice"]), Int(kOCTNewMemberHistoryVoiceSize))
        XCTAssertEqual(int(sizes["part"]), Int(kOCTNewMemberHistoryPartHeader))
        XCTAssertEqual(int(sizes["end"]), Int(kOCTNewMemberHistoryEndSize))
        XCTAssertEqual(int(sizes["setting"]), Int(kOCTNewMemberHistorySettingSize))
    }

    func testEveryPacketIsBuiltByteByByteAndReadBack() throws {
        let cases = try part("packets")
        XCTAssertEqual(cases.count, 14)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let kind = try XCTUnwrap(c["kind"] as? String)
            let built = try build(kind, try XCTUnwrap(c["fields"] as? [String: Any]))
            XCTAssertEqual(OCTNewMemberHistory.upperHex(built), c["hex"] as? String, id)
            XCTAssertTrue(OCTNewMemberHistory.isNewMemberHistoryPacket(built), id)
            try readsAs(id, kind, built, c["read"])
        }
    }

    func testAReceiverDropsWhatTheContractDrops() throws {
        let cases = try part("drops")
        XCTAssertEqual(cases.count, 22)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            var data = try XCTUnwrap(OCTNewMemberHistory.data(hex: try XCTUnwrap(c["hex"] as? String)), id)
            data.append(Data(count: int(c["zeroBytesAfter"])))
            try readsAs(id, try XCTUnwrap(c["kind"] as? String), data, c["read"])
        }
    }

    func testTheSettingIsTakenFromTheFounderAloneAndCommunityIsVisible() throws {
        let cases = try part("setting")
        XCTAssertEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let data = try XCTUnwrap(OCTNewMemberHistory.data(hex: try XCTUnwrap(c["hex"] as? String)), id)
            let after = OCTNewMemberHistory.settingAfter(chatId: c["chatId"] as? String,
                                                         fromFounder: c["role"] as? String == "founder",
                                                         data: data,
                                                         held: setting(c["held"] as? String))
            XCTAssertEqual(after, setting(c["expect"] as? String), id)
        }
    }

    func testTheCandidatesAreAskedLowestKeyFirst() throws {
        let cases = try part("candidates")
        XCTAssertEqual(cases.count, 6)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let peers = try XCTUnwrap(c["peers"] as? [[String: Any]]).map { peer in
                OCTNewMemberHistoryPeer(key: peer["key"] as? String ?? "",
                                        observer: peer["role"] as? String == "observer",
                                        online: peer["online"] as? Bool ?? false,
                                        own: peer["own"] as? Bool ?? false)
            }
            let asked = try XCTUnwrap(c["asked"] as? [String])
            let expect = try XCTUnwrap(c["expect"] as? [String]).map { $0.uppercased() }
            XCTAssertEqual(OCTNewMemberHistory.candidates(peers: peers, asked: asked), expect, id)
        }
    }

    func testAServeSendsTheNewestRowsOfTheWindowInEightMiBOldestFirst() throws {
        let cases = try part("select")
        XCTAssertEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let rows = try XCTUnwrap(c["rows"] as? [[String: Any]]).map { row in
                OCTNewMemberHistoryRow(ts: uint(row["ts"]),
                                       text: row["kind"] as? String == "text",
                                       bytes: uint(row["bytes"]),
                                       filename: row["filename"] as? String,
                                       preview: row["preview"] is NSNull ? -1 : Int64(int(row["preview"])),
                                       firstHand: row["firstHand"] as? Bool ?? false,
                                       privateRow: row["private"] as? Bool ?? true,
                                       deleted: row["deleted"] as? Bool ?? true,
                                       pending: row["pending"] as? Bool ?? true,
                                       hasAuthor: row["author"] as? String != "-1",
                                       tag: row["id"] as? String)
            }
            let request = try XCTUnwrap(c["request"] as? [String: Any])
            let got = OCTNewMemberHistory.select(rows: rows, since: uint(request["since"]), until: uint(request["until"]),
                                                 most: int(request["most"]), now: uint(c["now"]))
            let expect = try XCTUnwrap(c["expect"] as? [String: Any])
            // The picks are objects of the app's copy of objcTox: read as an NSArray, never bridged to a Swift array of
            // the tests' copy of the class (as the rows of GroupRelayedHistoryTests are).
            let picks = (got as NSObject).value(forKey: "send") as? NSArray ?? NSArray()
            XCTAssertEqual(picks.count, int(expect["rows"]), id)
            XCTAssertEqual(got.bytes, uint(expect["bytes"]), id)
            let send = try XCTUnwrap(expect["send"] as? [[String: Any]])
            XCTAssertEqual(picks.count, send.count, id)
            for (index, pick) in send.enumerated() where index < picks.count {
                let picked = unsafeBitCast(picks.object(at: index) as AnyObject, to: OCTNewMemberHistoryPick.self)
                let place = "\(id) #\(index)"
                XCTAssertEqual(picked.row.tag as? String, pick["id"] as? String, place)
                XCTAssertEqual(Self.forms[picked.form], pick["form"] as? String, place)
                XCTAssertEqual(picked.bytes, uint(pick["bytes"]), place)
            }
        }
    }

    func testTheVerdictOfAMemberAsked() throws {
        let cases = try part("verdict")
        XCTAssertEqual(cases.count, 17)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let s = try XCTUnwrap(c["state"] as? [String: Any])
            let state = OCTNewMemberHistoryServerState()
            state.setting = setting(s["setting"] as? String)
            state.servingNow = s["servingNow"] as? Bool ?? false
            state.lastHour = int(s["lastHour"])
            state.lastDay = int(s["lastDay"])
            state.servedAskerToday = s["servedAskerToday"] as? Bool ?? false
            state.phone = s["phone"] as? Bool ?? false
            state.charging = s["charging"] as? Bool ?? false
            state.battery = int(s["battery"])
            state.saver = s["saver"] as? Bool ?? false
            state.rowsInWindow = int(s["rowsInWindow"])
            XCTAssertEqual(Self.verdicts[OCTNewMemberHistory.verdict(state: state).rawValue], c["expect"] as? String, id)
        }
    }

    func testARowAgainstAnOpenSession() throws {
        let cases = try part("accept")
        XCTAssertEqual(cases.count, 7)
        let names: [OCTNewMemberHistoryAccept: String] = [.today: "today", .session: "session", .drop: "drop"]
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let open = c["sessionOpen"] as? Bool ?? false
            let fromServer = c["fromServer"] as? Bool ?? false
            let got = OCTNewMemberHistory.accept(sessionOpen: open, fromServer: fromServer, since: uint(c["since"]),
                                                 now: uint(c["now"]), timestamp: uint(c["ts"]))
            XCTAssertEqual(names[got], c["expect"] as? String, id)

            // The session object a new member keeps says the same of a row from its server, or from another peer.
            guard open else {
                continue
            }
            let server = String(repeating: "5E", count: 32)
            let session = OCTNewMemberHistorySession(serverKey: server, since: uint(c["since"]))
            let peer = fromServer ? server.lowercased() : String(repeating: "07", count: 32)
            XCTAssertEqual(names[session.accept(peerKey: peer, timestamp: uint(c["ts"]), now: uint(c["now"]))],
                           c["expect"] as? String, id)
        }
    }

    func testWhatTheNewMemberAsksAfterAServe() throws {
        let cases = try part("next")
        XCTAssertEqual(cases.count, 12)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let r = try XCTUnwrap(c["request"] as? [String: Any])
            let request = OCTNewMemberHistoryRequest(session: 7, since: uint(r["since"]), until: uint(r["until"]),
                                                     most: int(r["most"]), flags: 0)
            let status: OCTNewMemberHistoryStatus
            switch c["status"] as? String {
                case "complete":
                    status = .complete
                case "stopped":
                    status = .stopped
                default:
                    status = .cut
            }
            let next = OCTNewMemberHistory.next(after: request, status: status, got: int(c["got"]), newest: uint(c["newest"]),
                                                answerRows: int(c["answerRows"]), coverFrom: uint(c["coverFrom"]),
                                                servesDone: int(c["servesDone"]), probesDone: int(c["probesDone"]))
            guard let expect = c["expect"] as? [String: Any] else {
                XCTAssertNil(next, id)
                continue
            }
            let asked = try XCTUnwrap(next, id)
            XCTAssertEqual(asked.since, uint(expect["since"]), id)
            XCTAssertEqual(asked.until, uint(expect["until"]), id)
            XCTAssertEqual(asked.most, int(expect["most"]), id)
            XCTAssertEqual(asked.session, 7, "the attempt keeps its session: \(id)")
        }
    }

    /// Section 6: the words of the founder's control and of a preview, in English, Russian, Arabic and Chinese, as the
    /// contract writes them; the visible note takes its two numbers as placeholders.
    func testTheWordsAreTheContractsInTheFourLanguages() throws {
        let words: [String: [String]] = [
            "en": ["History for new members", "Visible", "Hidden",
                   "New members get up to %1$d messages of the last %2$d days from a member who is online.",
                   "New members get only the messages of about the last 2 hours.",
                   "New members get no earlier messages.",
                   "Preview only: the picture was sent before you joined."],
            "ru": ["История для новых участников", "Видна", "Скрыта",
                   "Новые участники получат до %1$d сообщений за последние %2$d дней от участника в сети.",
                   "Новые участники получат только сообщения примерно за последние 2 часа.",
                   "Новые участники не получат более ранних сообщений.",
                   "Только превью: фото отправлено до того, как вы вступили."],
            "ar": ["السجل للأعضاء الجدد", "مرئي", "مخفي",
                   "يحصل الأعضاء الجدد على ما يصل إلى %1$d رسالة من آخر %2$d أيام من عضو متصل.",
                   "يحصل الأعضاء الجدد على رسائل آخر ساعتين تقريبًا فقط.",
                   "لا يحصل الأعضاء الجدد على الرسائل السابقة.",
                   "معاينة فقط: أُرسلت الصورة قبل انضمامك."],
            "zh": ["新成员的历史消息", "可见", "隐藏",
                   "新成员可从在线成员处获取最近 %2$d 天内最多 %1$d 条消息。",
                   "新成员只能获取大约最近 2 小时的消息。",
                   "新成员无法获取之前的消息。",
                   "仅预览：此图片在您加入前发送。"],
        ]
        let keys = ["air_group_settings_history", "air_group_settings_history_visible",
                    "air_group_settings_history_hidden", "air_group_settings_history_visible_note",
                    "air_group_settings_history_hidden_note_public", "air_group_settings_history_hidden_note_private",
                    "air_history_preview_only"]
        for (language, expected) in words {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            for (key, word) in zip(keys, expected) {
                XCTAssertEqual(table[key], word, "\(language) \(key)")
                XCTAssertFalse(table[key]?.contains("\u{2014}") ?? false, "\(language) \(key) has a long dash")
            }
        }
    }

    /// The founder's note says the contract's numbers, in the digits of the language: 500 and 7 in English, Arabic-Indic
    /// in Arabic; the hidden note of a public group keeps the 2 hours of today, that of a private group none.
    func testTheFoundersNoteSaysTheContractsNumbersInTheDigitsOfTheLanguage() {
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        XCTAssertEqual(AirNewMemberHistory.mostMessages, kOCTNewMemberHistoryMostRows)
        XCTAssertEqual(UInt64(AirNewMemberHistory.days) * 86_400, kOCTNewMemberHistoryWindowSeconds)

        AppLanguage.set("en")
        XCTAssertEqual(AirNewMemberHistory.note(visible: true, publicGroup: true),
                       "New members get up to 500 messages of the last 7 days from a member who is online.")
        XCTAssertEqual(AirNewMemberHistory.note(visible: true, publicGroup: false),
                       AirNewMemberHistory.note(visible: true, publicGroup: true))
        XCTAssertEqual(AirNewMemberHistory.note(visible: false, publicGroup: true),
                       "New members get only the messages of about the last 2 hours.")
        XCTAssertEqual(AirNewMemberHistory.note(visible: false, publicGroup: false), "New members get no earlier messages.")
        XCTAssertEqual(AirNewMemberHistory.previewOnly, "Preview only: the picture was sent before you joined.")

        AppLanguage.set("ar")
        XCTAssertEqual(AirNewMemberHistory.note(visible: true, publicGroup: true),
                       "يحصل الأعضاء الجدد على ما يصل إلى ٥٠٠ رسالة من آخر ٧ أيام من عضو متصل.")
        AppLanguage.set("ru")
        XCTAssertEqual(AirNewMemberHistory.note(visible: true, publicGroup: true),
                       "Новые участники получат до 500 сообщений за последние 7 дней от участника в сети.")
    }

    // MARK: - Helpers

    private func build(_ kind: String, _ f: [String: Any]) throws -> Data {
        let session = UInt32(uint(f["session"]))
        switch kind {
            case "request":
                return OCTNewMemberHistory.requestPacket(session: session, since: uint(f["since"]), until: uint(f["until"]),
                                                         most: int(f["most"]), flags: int(f["flags"]))
            case "answer":
                let verdict = try XCTUnwrap(Self.verdicts.firstIndex(of: f["verdict"] as? String ?? ""))
                return OCTNewMemberHistory.answerPacket(session: session,
                                                        verdict: try XCTUnwrap(OCTNewMemberHistoryVerdict(rawValue: verdict)),
                                                        coverFrom: uint(f["coverFrom"]), rows: int(f["rows"]),
                                                        bytes: uint(f["bytes"]))
            case "preview":
                let preview = OCTNewMemberHistoryPreview(session: session, msgId: try hex(f["msgId"]),
                                                         author: f["author"] as? String ?? "", ts: uint(f["ts"]),
                                                         name: f["name"] as? String ?? "",
                                                         filename: f["filename"] as? String ?? "", size: uint(f["size"]),
                                                         width: int(f["width"]), height: int(f["height"]),
                                                         jpeg: try hex(f["jpeg"]))
                return OCTNewMemberHistory.previewPacket(preview)
            case "voice":
                let voice = OCTNewMemberHistoryVoice(session: session, msgId: try hex(f["msgId"]),
                                                     author: f["author"] as? String ?? "", ts: uint(f["ts"]),
                                                     name: f["name"] as? String ?? "",
                                                     filename: f["filename"] as? String ?? "",
                                                     size: UInt32(uint(f["size"])), chunks: int(f["chunks"]),
                                                     sha256: try hex(f["sha256"]))
                return OCTNewMemberHistory.voicePacket(voice)
            case "part":
                let payload = try hex(f["payload"])
                return OCTNewMemberHistory.partPacket(session: session, msgId: try hex(f["msgId"]), index: int(f["index"]),
                                                      bytes: payload, offset: 0, length: UInt(payload.count))
            case "end":
                return OCTNewMemberHistory.endPacket(session: session,
                                                     status: f["status"] as? String == "complete" ? .complete : .stopped,
                                                     rows: int(f["rows"]), newest: uint(f["newest"]))
            case "setting":
                return OCTNewMemberHistory.settingPacket(visible: f["value"] as? String == "visible")
            default:
                throw NSError(domain: "NewMemberHistoryVectorTests", code: 1, userInfo: [NSLocalizedDescriptionKey: kind])
        }
    }

    /// What the reader of that kind makes of the bytes, against the expected fields (JSON null: dropped).
    private func readsAs(_ id: String, _ kind: String, _ data: Data, _ expected: Any?) throws {
        let e = expected as? [String: Any]
        switch kind {
            case "request":
                let r = OCTNewMemberHistory.readRequest(data)
                guard let e = e else {
                    return XCTAssertNil(r, id)
                }
                let read = try XCTUnwrap(r, id)
                XCTAssertEqual(UInt64(read.session), uint(e["session"]), id)
                XCTAssertEqual(read.since, uint(e["since"]), id)
                XCTAssertEqual(read.until, uint(e["until"]), id)
                XCTAssertEqual(read.most, int(e["most"]), id)
                XCTAssertEqual(read.flags, int(e["flags"]), id)
            case "answer":
                let a = OCTNewMemberHistory.readAnswer(data)
                guard let e = e else {
                    return XCTAssertNil(a, id)
                }
                let read = try XCTUnwrap(a, id)
                XCTAssertEqual(UInt64(read.session), uint(e["session"]), id)
                XCTAssertEqual(Self.verdicts[read.verdict.rawValue], e["verdict"] as? String, id)
                XCTAssertEqual(read.coverFrom, uint(e["coverFrom"]), id)
                XCTAssertEqual(read.rows, int(e["rows"]), id)
                XCTAssertEqual(read.bytes, uint(e["bytes"]), id)
            case "preview":
                let p = OCTNewMemberHistory.readPreview(data)
                guard let e = e else {
                    return XCTAssertNil(p, id)
                }
                let read = try XCTUnwrap(p, id)
                try fileRow(id, e, read)
                XCTAssertEqual(read.size, uint(e["size"]), id)
                XCTAssertEqual(read.width, int(e["width"]), id)
                XCTAssertEqual(read.height, int(e["height"]), id)
                XCTAssertEqual(read.jpeg.count, int(e["jpegBytes"]), id)
            case "voice":
                let v = OCTNewMemberHistory.readVoice(data)
                guard let e = e else {
                    return XCTAssertNil(v, id)
                }
                let read = try XCTUnwrap(v, id)
                try fileRow(id, e, read)
                XCTAssertEqual(UInt64(read.size), uint(e["size"]), id)
                XCTAssertEqual(read.chunks, int(e["chunks"]), id)
                XCTAssertEqual(read.sha256, try hex(e["sha256"]), id)
            case "part":
                let p = OCTNewMemberHistory.readPart(data)
                guard let e = e else {
                    return XCTAssertNil(p, id)
                }
                let read = try XCTUnwrap(p, id)
                XCTAssertEqual(UInt64(read.session), uint(e["session"]), id)
                XCTAssertEqual(read.msgId, try hex(e["msgId"]), id)
                XCTAssertEqual(read.index, int(e["index"]), id)
                XCTAssertEqual(read.payload.count, int(e["payloadBytes"]), id)
            case "end":
                let end = OCTNewMemberHistory.readEnd(data)
                guard let e = e else {
                    return XCTAssertNil(end, id)
                }
                let read = try XCTUnwrap(end, id)
                XCTAssertEqual(UInt64(read.session), uint(e["session"]), id)
                XCTAssertEqual(read.status == .complete ? "complete" : "stopped", e["status"] as? String, id)
                XCTAssertEqual(read.rows, int(e["rows"]), id)
                XCTAssertEqual(read.newest, uint(e["newest"]), id)
            case "setting":
                let value = OCTNewMemberHistory.readSetting(data)
                guard let e = e else {
                    return XCTAssertEqual(value, .unknown, id)
                }
                XCTAssertEqual(value, setting(e["value"] as? String), id)
            default:
                XCTFail("\(id): no reader for \(kind)")
        }
    }

    private func fileRow(_ id: String, _ e: [String: Any], _ row: OCTNewMemberHistoryFileRow) throws {
        XCTAssertEqual(UInt64(row.session), uint(e["session"]), id)
        XCTAssertEqual(row.msgId, try hex(e["msgId"]), id)
        XCTAssertEqual(row.author, e["author"] as? String, id)
        XCTAssertEqual(row.ts, uint(e["ts"]), id)
        XCTAssertEqual(row.name, e["name"] as? String, id)
        XCTAssertEqual(row.filename, e["filename"] as? String, id)
    }

    private func setting(_ name: String?) -> OCTNewMemberHistorySetting {
        switch name {
            case "visible":
                return .visible
            case "hidden":
                return .hidden
            default:
                return .unknown
        }
    }

    private func part(_ name: String) throws -> [[String: Any]] {
        return try XCTUnwrap(try Self.vectors()[name] as? [[String: Any]], name)
    }

    private func hex(_ value: Any?) throws -> Data {
        return try XCTUnwrap(OCTNewMemberHistory.data(hex: value as? String ?? ""), "\(String(describing: value)) is not hex")
    }

    private func uint(_ value: Any?) -> UInt64 {
        return (value as? NSNumber)?.uint64Value ?? 0
    }

    private func int(_ value: Any?) -> Int {
        return (value as? NSNumber)?.intValue ?? 0
    }

    /// tools/history/new_member_history_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/history/new_member_history_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}
