// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 13): the words of the moderation. English, Russian, Arabic and Chinese
 are the contract's table word for word, %@ the name where it has %1; every word is in each language the app offers,
 with the name where English has it, as Android's words of each language say. The sheet's title is today's question of
 Delete (section 2, rule 7), one message or several, the forms of a count in the language's own (Localizable.stringsdict
 where the language has one).
 */
final class GroupModerationWordsTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    /// The contract's table (section 13), in its order.
    static let table: [(key: String, en: String, ru: String, ar: String, zh: String)] = [
        ("air_group_moderation_more_actions", "More actions", "Ещё действия", "إجراءات أخرى", "更多操作"),
        ("air_group_moderation_delete_all_from", "Delete all from %@", "Удалить всё от %@", "حذف كل رسائل %@",
         "删除 %@ 的全部消息"),
        ("air_group_moderation_ban_who", "Ban %@", "Заблокировать %@", "حظر %@", "封禁 %@"),
        ("air_group_moderation_continue", "Continue", "Продолжить", "متابعة", "继续"),
        ("air_group_moderation_banned_toast", "%@ is banned", "Пользователь %@ заблокирован", "تم حظر %@", "已封禁 %@"),
        ("air_group_moderation_ban", "Ban", "Заблокировать", "حظر", "封禁"),
        ("air_group_moderation_ban_question", "Ban %@?", "Заблокировать %@?", "حظر %@؟", "要封禁 %@ 吗？"),
        ("air_group_moderation_ban_message",
         "They are removed from the group, and removed again whenever they come back with this key. Their messages stay. "
            + "Joining again with a new key is not stopped.",
         "Участника исключат из группы и будут исключать снова каждый раз, когда он вернётся с этим ключом. Его сообщения "
            + "останутся. Повторному входу с новым ключом это не помешает.",
         "ستتم إزالته من المجموعة، ثم إزالته مجددًا كلما عاد بهذا المفتاح. تبقى رسائله. لا يُمنع من الانضمام مجددًا بمفتاح "
            + "جديد.",
         "对方会被移出群组，并且每次用这个密钥回来时都会再次被移出。对方的消息会保留。用新密钥重新加入不会被阻止。"),
        ("air_group_moderation_unban", "Unban", "Разблокировать", "إلغاء الحظر", "解除封禁"),
        ("air_group_moderation_unban_question", "Unban %@?", "Разблокировать %@?", "إلغاء حظر %@؟", "要解除封禁 %@ 吗？"),
        ("air_group_moderation_unbanned_toast", "%@ is no longer banned", "Пользователь %@ разблокирован", "لم يعد %@ محظورًا",
         "已解除对 %@ 的封禁"),
        ("air_group_moderation_banned_list", "Banned", "Заблокированные", "المحظورون", "已封禁"),
        ("air_group_moderation_no_one_banned", "No one is banned", "Никто не заблокирован", "لا أحد محظور", "没有人被封禁"),
        ("air_group_moderation_removed", "You were removed from this group.", "Вас исключили из этой группы.",
         "تمت إزالتك من هذه المجموعة.", "你已被移出该群组。"),
        ("air_group_moderation_banned", "You were banned from this group.", "Вас заблокировали в этой группе.",
         "تم حظرك من هذه المجموعة.", "你已被禁止加入该群组。"),
        ("air_group_moderation_founder_no_answer", "The founder did not answer", "Основатель не ответил", "لم يرد المؤسس",
         "创建者没有回复"),
        ("air_group_moderation_not_done", "Not done. Try again.", "Не выполнено. Попробуйте снова.", "لم يتم ذلك. حاول مرة أخرى.",
         "未完成。请重试。"),
    ]

    /// The question of Delete that the sheet takes for its title: one message, and several with their count.
    static let question = "air_delete_message_question"
    static let questionOfSeveral = "air_delete_messages_question"

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheWordsAreTheContractsTableInItsFourLanguages() throws {
        for (language, column) in [("en", 0), ("ru", 1), ("ar", 2), ("zh", 3)] {
            let table = try XCTUnwrap(strings(of: language), language)
            for row in GroupModerationWordsTests.table {
                let wanted = [row.en, row.ru, row.ar, row.zh][column]
                XCTAssertEqual(table[row.key], wanted, "\(language) \(row.key)")
            }
        }
    }

    func testEveryWordIsInEveryLanguageTheAppOffersWithTheNameWhereEnglishHasIt() throws {
        let keys = GroupModerationWordsTests.table.map { $0.key }
            + [GroupModerationWordsTests.question, GroupModerationWordsTests.questionOfSeveral]
        let english = try XCTUnwrap(strings(of: "en"))
        XCTAssertEqual(AppLanguage.supportedCodes.count, 37)
        for language in AppLanguage.supportedCodes {
            guard let table = strings(of: language) else {
                XCTFail("no Localizable.strings for \(language)")
                continue
            }
            XCTAssertEqual(keys.filter { (table[$0] ?? "").isEmpty || table[$0] == $0 }, [], "\(language): no words")
            let unlike = keys.filter { key in
                guard let words = table[key], let theirs = english[key] else {
                    return false
                }
                return places(of: words) != places(of: theirs)
            }
            XCTAssertEqual(unlike, [], "\(language): the name or the count not where English has it")
        }
    }

    func testTheTitleOfTheSheetIsTodaysQuestionWithTheFormsOfItsCount() throws {
        use("en")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.question), "Delete this message?")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 1), "Delete 1 message?")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 3), "Delete 3 messages?")
        use("ru")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.question), "Удалить сообщение?")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 3), "Удалить 3 сообщения?")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 5), "Удалить 5 сообщений?")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 21), "Удалить 21 сообщение?")
        use("ar")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 2), "حذف ٢ رسالتين؟")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 3), "حذف ٣ رسائل؟")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 11), "حذف ١١ رسالة؟")
        use("zh")
        XCTAssertEqual(String(localized: GroupModerationWordsTests.questionOfSeveral, 3), "删除 3 条消息？")

        // Its forms where the language has a table of them, as the other counts of the app.
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), language)
            guard let forms = NSDictionary(contentsOfFile: path + "/Localizable.stringsdict") as? [String: Any] else {
                continue
            }
            let entry = forms[GroupModerationWordsTests.questionOfSeveral] as? [String: Any]
            XCTAssertTrue((entry?["NSStringLocalizedFormatKey"] as? String)?.contains("%#@") == true, language)
        }
    }

    // MARK: - Helpers

    private func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// A language's table as the app ships it.
    private func strings(of language: String) -> [String: String]? {
        guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                          forLocalization: language) else {
            return nil
        }
        return NSDictionary(contentsOfFile: path) as? [String: String]
    }

    /// The places a format fills, in their order: the name and the count.
    private func places(of words: String) -> [String] {
        let pattern = try? NSRegularExpression(pattern: "%(?:[0-9]+\\$)?[@d]")
        let range = NSRange(words.startIndex..., in: words)
        return pattern?.matches(in: words, range: range).compactMap { match in
            Range(match.range, in: words).map { String(words[$0]).replacingOccurrences(of: "1$", with: "") }
        } ?? []
    }
}
