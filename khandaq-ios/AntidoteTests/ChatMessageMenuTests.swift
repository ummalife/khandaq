// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import MobileCoreServices
import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026): the long-press menu of a message as Telegram has it (owner's screenshots): your own text
 Reply, Edit, Pin, Copy Text, Translate, Forward, Delete, Select; someone else's the same without Edit; in a group
 Report on someone else's before Select. An item a message or the device has no use for is left out.
 */
final class ChatMessageMenuTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The items

    func testYourOwnTextHasTheItemsOfTelegramInTheirOrder() {
        var facts = text("See you at six")
        facts.canEdit = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .edit, .pin, .copyText, .translate, .forward, .saveToSaved, .delete, .select])
    }

    func testSomeoneElsesTextHasNoEdit() {
        XCTAssertEqual(ChatMessageMenu.items(for: text("Salam")),
                       [.reply, .pin, .copyText, .translate, .forward, .saveToSaved, .delete, .select])
    }

    /// Before iOS 17.4 the system has no translation of its own, and the app sends the words nowhere.
    func testWithoutTheSystemsTranslationThereIsNoTranslate() {
        var facts = text("Salam")
        facts.canTranslate = false

        XCTAssertFalse(ChatMessageMenu.items(for: facts).contains(.translate))
        XCTAssertTrue(ChatMessageMenu.items(for: facts).contains(.copyText))
    }

    func testThePinnedMessageOffersUnpin() {
        var facts = text("Salam")
        facts.isPinned = true

        let items = ChatMessageMenu.items(for: facts)
        XCTAssertEqual(items.filter { $0 == .pin || $0 == .unpin }, [.unpin])
        XCTAssertEqual(items.firstIndex(of: .unpin), 1)
    }

    /// A photo without words copies the photo and has nothing to translate; one with a caption copies the caption.
    func testAPhotoCopiesItselfAndItsCaptionCopiesTheWords() {
        var photo = ChatMessageMenuFacts()
        photo.copied = .photo(path: "/tmp/photo.jpg")
        photo.isFile = true
        photo.canTranslate = true
        XCTAssertEqual(ChatMessageMenu.items(for: photo),
                       [.reply, .pin, .copyPhoto, .forward, .saveToSaved, .delete, .select])

        XCTAssertEqual(ChatMessageMenu.items(for: text("From the trip")).filter { $0 == .copyText || $0 == .copyPhoto },
                       [.copyText])
    }

    /// A voice message or a file without words: no Copy and no Translate.
    func testAFileWithoutWordsHasNoCopyAndNoTranslate() {
        var facts = ChatMessageMenuFacts()
        facts.isFile = true
        facts.canTranslate = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.reply, .pin, .forward, .saveToSaved, .delete, .select])
    }

    func testInAGroupReportOnSomeoneElsesMessageStandsBeforeSelect() {
        var facts = text("Salam")
        facts.canReport = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyText, .translate, .forward, .saveToSaved, .delete, .report, .select])
    }

    /// A file of Khandaq Community that waits for Accept is not passed on; a private entry of a member who left takes
    /// no reply.
    func testWhatAMessageCannotDoIsLeftOut() {
        var facts = text("Salam")
        facts.canForward = false
        facts.canReply = false

        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.pin, .copyText, .translate, .delete, .select])
    }

    func testTheRowsSayTheirWordsAndOnlyDeleteIsRed() {
        var facts = text("Salam")
        facts.canEdit = true
        facts.canReport = true
        let items = ChatMessageMenu.items(for: facts)
        var picked: [ChatMessageMenuItem] = []
        let actions = ChatMessageMenu.actions(for: items) { picked.append($0) }

        XCTAssertEqual(actions.map { $0.title },
                       ["Reply", "Edit", "Pin", "Copy Text", "Translate", "Forward", "Save to Saved Messages", "Delete",
                        "Report", "Select"])
        XCTAssertEqual(actions.filter { $0.destructive }.map { $0.title }, ["Delete"])
        XCTAssertEqual(actions.map { $0.systemImageName }, items.map { $0.glyph })
        actions[3].handler()
        actions[7].handler()
        XCTAssertEqual(picked, [.copyText, .delete])
    }

    func testTheRussianWordsAreTheOnesOfTelegram() {
        AppLanguage.set("ru")
        var facts = text("Салам")
        facts.canEdit = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts).map { $0.title },
                       ["Ответить", "Изменить", "Закрепить", "Копировать текст", "Перевести", "Переслать", "В Избранное",
                        "Удалить", "Выделить"])
        XCTAssertEqual(ChatMessageMenuItem.copyPhoto.title, "Копировать фото")
        XCTAssertEqual(ChatMessageMenuItem.unpin.title, "Открепить")
    }

    // MARK: - Forward (X-1)

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1, item 8): Forward only for what can go on: a file not here (offered
    /// and not taken, still coming, stopped, deleted from the disk) has none, where the picker refused it with a toast;
    /// a text without words to show has none either.
    func testForwardIsOfferedOnlyForWhatIsHere() {
        var file = ChatMessageMenuFacts()
        file.isFile = true
        file.isHere = false
        XCTAssertEqual(ChatMessageMenu.items(for: file), [.reply, .pin, .delete, .select])
        file.isHere = true
        XCTAssertEqual(ChatMessageMenu.items(for: file), [.reply, .pin, .forward, .saveToSaved, .delete, .select])

        var captioned = text("From the trip")
        captioned.isFile = true
        captioned.isHere = false
        XCTAssertEqual(ChatMessageMenu.items(for: captioned), [.reply, .pin, .copyText, .translate, .delete, .select])

        XCTAssertEqual(ChatMessageMenu.items(for: ChatMessageMenuFacts()), [.reply, .pin, .delete, .select],
                       "a text with no words to show")
    }

    // MARK: - Save to Saved Messages (version 2)

    /// KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.1, item 9): right after Forward, wherever Forward
    /// is, and nowhere Forward is not.
    func testSaveToSavedMessagesStandsRightAfterForwardWhereverForwardIs() {
        let items = ChatMessageMenu.items(for: text("Salam"))
        let forward = items.firstIndex(of: .forward)
        XCTAssertNotNil(forward)
        XCTAssertEqual(items.firstIndex(of: .saveToSaved), forward.map { $0 + 1 })

        var file = ChatMessageMenuFacts()
        file.isFile = true
        file.isHere = false
        XCTAssertFalse(ChatMessageMenu.items(for: file).contains(.saveToSaved), "a file not here")

        var held = text("Salam")
        held.canForward = false
        XCTAssertFalse(ChatMessageMenu.items(for: held).contains(.saveToSaved), "a file of Khandaq Community held")

        var readOnly = text("Salam")
        readOnly.canReply = false
        readOnly.canReport = true
        XCTAssertEqual(ChatMessageMenu.items(for: readOnly),
                       [.pin, .copyText, .translate, .forward, .saveToSaved, .delete, .report, .select],
                       "where we may only read")
    }

    /// Section 2.4: in Saved Messages the message is kept already; Forward stays.
    func testSavedMessagesHasNoSaveToSavedMessages() {
        var note = text("A note")
        note.canEdit = true
        note.inSavedMessages = true
        XCTAssertEqual(ChatMessageMenu.items(for: note),
                       [.reply, .edit, .pin, .copyText, .translate, .forward, .delete, .select])
    }

    /// Section 2.5: the private chat with a member of a group has it too (it has Forward), without Select.
    func testTheMenuOfAPrivateMessageOfAGroupSavesItToo() {
        var facts = text("Only to you")
        facts.canReport = true
        facts.canSelect = false
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyText, .translate, .forward, .saveToSaved, .delete, .report])
    }

    /// Section 2.3: an album keeps it after Forward and before its own items, for the whole album.
    func testAnAlbumSavesWholeBeforeItsOwnItems() {
        var facts = ChatMessageMenuFacts()
        facts.album = ChatMessageMenuAlbum(caption: "Trip", canSave: true, canDownload: false, canShowAll: false,
                                           canSendAgain: true, isHere: true, canCancelSending: false)
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyCaption, .forward, .saveToSaved, .saveAll, .sendAgain, .delete, .select])
    }

    /// Section 2.2: the toast says it is saved, over what Forward says of a message deleted meanwhile; when nothing was
    /// kept, Forward's words alone.
    func testTheToastSaysItIsSavedOverWhatForwardSays() {
        let saved = ForwardTargets.Result(open: "saved", lines: [], held: false, sound: true)
        XCTAssertEqual(MessageForwarder.savedToastText(saved), "Saved to Saved Messages")

        let deleted = ForwardTargets.ToastLine(kind: .deleted, count: 0, title: "", refusal: "")
        let partly = ForwardTargets.Result(open: "saved", lines: [deleted], held: false, sound: true)
        XCTAssertEqual(MessageForwarder.savedToastText(partly),
                       "Saved to Saved Messages\nA deleted message was not forwarded")

        let none = ForwardTargets.Result(open: nil, lines: [deleted], held: false, sound: false)
        XCTAssertEqual(MessageForwarder.savedToastText(none), "A deleted message was not forwarded")
    }

    /// The words of the item and of its toast, as Android has them: the Russian item is the owner's own word.
    func testSaveToSavedMessagesSaysItsWordsInEveryLanguageOfTheApp() {
        let words: [String: (item: String, toast: String)] = [
            "en": ("Save to Saved Messages", "Saved to Saved Messages"),
            "ru": ("\u{0412} \u{0418}\u{0437}\u{0431}\u{0440}\u{0430}\u{043D}\u{043D}\u{043E}\u{0435}",
                   "\u{0421}\u{043E}\u{0445}\u{0440}\u{0430}\u{043D}\u{0435}\u{043D}\u{043E} \u{0432} "
                   + "\u{00AB}\u{0418}\u{0437}\u{0431}\u{0440}\u{0430}\u{043D}\u{043D}\u{043E}\u{0435}\u{00BB}"),
            "ar": ("\u{062D}\u{0641}\u{0638} \u{0641}\u{064A} "
                   + "\u{00AB}\u{0627}\u{0644}\u{0631}\u{0633}\u{0627}\u{0626}\u{0644} "
                   + "\u{0627}\u{0644}\u{0645}\u{062D}\u{0641}\u{0648}\u{0638}\u{0629}\u{00BB}",
                   "\u{062A}\u{0645} \u{0627}\u{0644}\u{062D}\u{0641}\u{0638} \u{0641}\u{064A} "
                   + "\u{00AB}\u{0627}\u{0644}\u{0631}\u{0633}\u{0627}\u{0626}\u{0644} "
                   + "\u{0627}\u{0644}\u{0645}\u{062D}\u{0641}\u{0648}\u{0638}\u{0629}\u{00BB}"),
            "zh": ("\u{4FDD}\u{5B58}\u{5230}\u{6536}\u{85CF}\u{5939}",
                   "\u{5DF2}\u{4FDD}\u{5B58}\u{5230}\u{6536}\u{85CF}\u{5939}")]
        for (code, expected) in words {
            AppLanguage.set(code)
            XCTAssertEqual(ChatMessageMenuItem.saveToSaved.title, expected.item, code)
            XCTAssertEqual(String(localized: "air_msg_saved_to_saved"), expected.toast, code)
        }
        XCTAssertEqual(ChatMessageMenuItem.saveToSaved.glyph, "bookmark")
        XCTAssertNotNil(UIImage(systemName: ChatMessageMenuItem.saveToSaved.glyph), "no SF Symbol of the glyph")
        XCTAssertNotNil(ChatReactionPopup.sharedGlyph(for: ChatMessageMenuItem.saveToSaved.glyph),
                        "no glyph of the kit")
        XCTAssertFalse(ChatMessageMenuItem.saveToSaved.isDestructive)
    }

    /// KHANDAQ (19.12.2026, the RTL audit): Reply and Forward of the menu, and of the Select bar, mirror right to left as
    /// the kit's reply and forward do, whatever the direction of the moment their glyph is made in; the others stand as
    /// they are. They pointed as left to right on both phones in Arabic.
    func testReplyAndForwardMirrorRightToLeft() {
        for direction in [UITraitEnvironmentLayoutDirection.leftToRight, .rightToLeft] {
            let moment = UITraitCollection(traitsFrom: [UITraitCollection.current, UITraitCollection(layoutDirection: direction)])
            moment.performAsCurrent {
                for symbol in ["arrowshape.turn.up.left", "arrowshape.turn.up.right"] {
                    XCTAssertEqual(ChatReactionPopup.sharedGlyph(for: symbol)?.flipsForRightToLeftLayoutDirection, true,
                                   "\(direction.rawValue) \(symbol)")
                    XCTAssertEqual(ChatReactionPopup.sharedGlyph(for: symbol, side: KQSize.icon)?.flipsForRightToLeftLayoutDirection,
                                   true, "\(direction.rawValue) \(symbol) at the side of a bar's icon")
                }
                for symbol in ["doc.on.doc", "trash", "pin", "bookmark"] {
                    XCTAssertEqual(ChatReactionPopup.sharedGlyph(for: symbol)?.flipsForRightToLeftLayoutDirection, false,
                                   "\(direction.rawValue) \(symbol)")
                }
            }
        }
    }

    // MARK: - Save to phone

    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.1, item 10): a photo or a video alone that is
    /// here has Save to phone right after Save to Saved Messages, ours too and in Saved Messages too; a picture not
    /// here, a file that is no picture and an album (Save all) have none.
    func testSaveToPhoneStandsRightAfterSaveToSavedForAPictureThatIsHere() {
        var photo = ChatMessageMenuFacts()
        photo.isFile = true
        photo.isHere = true
        photo.isPicture = true
        photo.copied = .photo(path: "/tmp/photo.jpg")
        XCTAssertEqual(ChatMessageMenu.items(for: photo),
                       [.reply, .pin, .copyPhoto, .forward, .saveToSaved, .saveToPhone, .delete, .select])

        var saved = photo
        saved.inSavedMessages = true
        XCTAssertEqual(ChatMessageMenu.items(for: saved),
                       [.reply, .pin, .copyPhoto, .forward, .saveToPhone, .delete, .select], "in Saved Messages too")

        var away = photo
        away.isHere = false
        away.copied = .nothing
        XCTAssertFalse(ChatMessageMenu.items(for: away).contains(.saveToPhone), "a picture not here")

        var file = photo
        file.isPicture = false
        file.copied = .nothing
        XCTAssertFalse(ChatMessageMenu.items(for: file).contains(.saveToPhone), "a file that is no picture")

        var album = photo
        album.album = ChatMessageMenuAlbum(caption: nil, canSave: true, canDownload: false, canShowAll: false,
                                           canSendAgain: false, isHere: true, canCancelSending: false)
        XCTAssertFalse(ChatMessageMenu.items(for: album).contains(.saveToPhone), "an album keeps Save all")
        XCTAssertTrue(ChatMessageMenu.items(for: album).contains(.saveAll))
    }

    /// A picture is a photo or a video by the name the log draws it by, a round one too; a voice note and a file are
    /// not.
    func testAPictureIsAPhotoOrAVideoByItsName() throws {
        XCTAssertTrue(ChatMessageMenu.isPicture(try fileMessage(path: "/tmp/a.jpg", name: "IMG_0001.jpg")))
        XCTAssertTrue(ChatMessageMenu.isPicture(try fileMessage(path: "/tmp/a.mp4", name: "clip.mp4")))
        XCTAssertFalse(ChatMessageMenu.isPicture(try fileMessage(path: "/tmp/a.pdf", name: "route-plan.pdf")))
        XCTAssertFalse(ChatMessageMenu.isPicture(try textMessage("Salam")))
    }

    /// KHANDAQ (28.12.2026, docs/MESSAGE-MENU.md "Save to phone"): a picture is a file the log draws as one, by the
    /// type the file kept or its name's (ChatFileMediaLoader isDrawnImage and isVideoFile), past the lists of names
    /// of VideoMessage.kindOfName: a .3gpp, a .3g2, an .mpg and a .qt the log draws as a video, and a .tiff and a
    /// .bmp it draws as a photo, had no Save at all, their bubble carrying none of its own. Audio, a voice note and a
    /// document are none.
    func testAPictureIsOneTheLogDrawsSoPastTheListsOfNames() throws {
        for name in ["clip.3gpp", "clip.3g2", "film.mpg", "old.qt", "scan.tiff", "a.bmp"] {
            XCTAssertTrue(ChatMessageMenu.isPicture(try fileMessage(path: "/tmp/" + name, name: name)), name)
        }
        for name in ["song.mp3", "track.m4a", "book.m4b", "voice_1A2B3C4D.file.m4a", "route-plan.pdf"] {
            XCTAssertFalse(ChatMessageMenu.isPicture(try fileMessage(path: "/tmp/" + name, name: name)), name)
        }
    }

    /// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 10): a picture named without a known extension is a picture by
    /// its bytes once they are here, as the log draws it and the gallery reads it: ours and theirs, with the type
    /// the system made up for its name (a person's file) or with none (a member's). Bytes that are no picture,
    /// theirs still on their way and a name of a type that is no picture's are not.
    func testAPictureNamedWithoutAKnownExtensionIsAPictureByItsBytesOnceHere() throws {
        for name in ["Photo_20261204_101112", "photo.kqx"] {
            let madeUp = try madeUpType(of: name)
            for type in [madeUp, nil] {
                let what = "\(name), type \(type ?? "none")"
                let ours = try fileMessage(path: picture(name), name: name, type: type)
                let theirs = try fileMessage(path: picture(name), name: name, type: type, theirs: .ready)
                let coming = try fileMessage(path: picture(name), name: name, type: type, theirs: .loading)
                let text = try fileMessage(path: noPicture(name), name: name, type: type)
                XCTAssertTrue(ChatMessageMenu.isPicture(ours), "\(what): ours")
                XCTAssertTrue(ChatMessageMenu.isPicture(theirs), "\(what): theirs, here")
                XCTAssertFalse(ChatMessageMenu.isPicture(coming), "\(what): theirs, on their way")
                XCTAssertFalse(ChatMessageMenu.isPicture(text), "\(what): bytes that are no picture")
            }
        }
        XCTAssertFalse(ChatMessageMenu.isPicture(try fileMessage(path: picture("song.mp3"), name: "song.mp3")),
                       "a picture's bytes under the name of a song")
    }

    /// KHANDAQ (MED-29): the menu of such a picture, its bytes here and its facts read as both chats read them,
    /// offers Copy Photo and Save to phone where a photo has them; with bytes that are no picture it is the menu of
    /// a file.
    func testTheMenuOfAPictureNamedWithoutAKnownExtensionCopiesAndSavesIt() throws {
        let name = "Photo_20261204_101112"
        let type = try madeUpType(of: name)
        let items = { (message: OCTMessageAbstract) -> [ChatMessageMenuItem] in
            let inferred = message.messageFile.flatMap { ChatFileMediaLoader.inferredUTI(for: $0) }
            var facts = ChatMessageMenuFacts()
            facts.copied = ChatMessageCopy.of(message, caption: nil, fileUTI: inferred)
            facts.isFile = message.messageFile != nil
            facts.isHere = ChatMessageMenu.isHere(message)
            facts.isPicture = ChatMessageMenu.isPicture(message)
            return ChatMessageMenu.items(for: facts)
        }
        XCTAssertEqual(items(try fileMessage(path: picture(name), name: name, type: type, theirs: .ready)),
                       [.reply, .pin, .copyPhoto, .forward, .saveToSaved, .saveToPhone, .delete, .select])
        XCTAssertEqual(items(try fileMessage(path: noPicture(name), name: name, type: type, theirs: .ready)),
                       [.reply, .pin, .forward, .saveToSaved, .delete, .select], "bytes that are no picture")
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): the menu of an SVG, its bytes here, is the menu of a file, by
    /// its name or by the type it kept: no Copy Photo and no Save to phone, as on every client. The system draws no
    /// picture from such a file, and the menu offered both.
    func testTheMenuOfAnSVGIsTheMenuOfAFile() throws {
        let svg = Data("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"8\" height=\"8\"/>".utf8)
        let items = { (message: OCTMessageAbstract) -> [ChatMessageMenuItem] in
            let inferred = message.messageFile.flatMap { ChatFileMediaLoader.inferredUTI(for: $0) }
            var facts = ChatMessageMenuFacts()
            facts.copied = ChatMessageCopy.of(message, caption: nil, fileUTI: inferred)
            facts.isFile = message.messageFile != nil
            facts.isHere = ChatMessageMenu.isHere(message)
            facts.isPicture = ChatMessageMenu.isPicture(message)
            return ChatMessageMenu.items(for: facts)
        }
        let rows: [(name: String, type: String?)] = [("drawing.svg", nil), ("Plan.SVG", nil),
                                                     ("drawing", "public.svg-image")]
        let file: [ChatMessageMenuItem] = [.reply, .pin, .forward, .saveToSaved, .delete, .select]
        XCTAssertEqual(try rows.map { row in
                           items(try fileMessage(path: kept(svg, as: row.name), name: row.name, type: row.type,
                                                 theirs: .ready))
                       },
                       Array(repeating: file, count: rows.count))
    }

    /// KHANDAQ (MED-29): Save to phone names such a picture by its own name with the extension of its bytes, as the
    /// system writes it (a JPEG's is .jpeg, where Android writes .jpg); a name of its type, and bytes that are no
    /// picture, keep their names.
    func testSaveToPhoneNamesAPictureNamedWithoutAKnownExtensionByItsBytes() throws {
        XCTAssertEqual(MediaAlbumActions.savedName(ofFileAt: try picture("photo.kqx")), "photo.kqx.png")
        XCTAssertEqual(MediaAlbumActions.savedName(ofFileAt: try picture("Photo_20261204_101112", jpeg: true)),
                       "Photo_20261204_101112.jpeg")
        XCTAssertNil(MediaAlbumActions.savedName(ofFileAt: try picture("IMG_0001.jpg", jpeg: true)),
                     "a name of its type")
        XCTAssertNil(MediaAlbumActions.savedName(ofFileAt: try noPicture("notes")), "bytes that are no picture")
    }

    /// KHANDAQ (MED-29): the sheet of Save to phone is given such a picture as a link to it under that name, in a
    /// folder of its own, or beside the copy of the second space it opens from; a file whose name gives its type
    /// goes as it is. The links go with the sheet, the files stay.
    func testTheSheetOfSaveToPhoneIsGivenSuchAPictureUnderTheNameOfItsBytes() throws {
        let parent = { (path: String) -> String in (path as NSString).deletingLastPathComponent }
        let photo = try picture("photo.kqx")
        let named = try picture("IMG_0001.jpg", jpeg: true)
        var links: SheetPictureLinks? = SheetPictureLinks()
        let files = MediaAlbumActions.sheetFiles([photo, named], links: try XCTUnwrap(links))
        XCTAssertEqual(files.count, 2)
        let link = files.first ?? photo
        XCTAssertEqual((link as NSString).lastPathComponent, "photo.kqx.png")
        XCTAssertEqual(FileManager.default.contents(atPath: link), FileManager.default.contents(atPath: photo),
                       "the bytes of the picture")
        XCTAssertEqual(parent(parent(link)), (NSTemporaryDirectory() as NSString).standardizingPath,
                       "in a folder of its own")
        XCTAssertEqual(files.last, named, "a name of its type goes as it is")
        let beside = try XCTUnwrap(links).file(for: photo, besideIt: true)
        XCTAssertEqual((beside as NSString).lastPathComponent, "photo.kqx.png")
        XCTAssertEqual(parent(parent(beside)), parent(photo), "beside a copy of the second space")

        links = nil
        XCTAssertFalse(FileManager.default.fileExists(atPath: link), "a link outlived its sheet")
        XCTAssertFalse(FileManager.default.fileExists(atPath: beside), "a link beside a copy outlived its sheet")
        XCTAssertTrue(FileManager.default.fileExists(atPath: photo))
        XCTAssertTrue(FileManager.default.fileExists(atPath: named))
    }

    /// The item and its question say Android's words; the glyph is the one of Save all.
    func testSaveToPhoneSaysItsWordsInEveryLanguageOfTheApp() {
        let words: [String: String] = [
            "en": "Save to the phone",
            "ru": "\u{0421}\u{043E}\u{0445}\u{0440}\u{0430}\u{043D}\u{0438}\u{0442}\u{044C} \u{043D}\u{0430} "
                + "\u{0442}\u{0435}\u{043B}\u{0435}\u{0444}\u{043E}\u{043D}",
            "ar": "\u{062D}\u{0641}\u{0638} \u{0639}\u{0644}\u{0649} \u{0627}\u{0644}\u{0647}\u{0627}\u{062A}\u{0641}",
            "zh": "\u{4FDD}\u{5B58}\u{5230}\u{624B}\u{673A}"]
        for (code, expected) in words {
            AppLanguage.set(code)
            XCTAssertEqual(ChatMessageMenuItem.saveToPhone.title, expected, code)
        }
        AppLanguage.set("en")
        XCTAssertEqual(String(localized: "air_file_export_title"), "Save a copy to the phone?")
        XCTAssertEqual(String(localized: "air_file_export_message"),
                       "The copy is kept outside Khandaq and is not encrypted.")
        XCTAssertEqual(String(localized: "air_file_export_action"), "Save")
        XCTAssertEqual(ChatMessageMenuItem.saveToPhone.glyph, ChatMessageMenuItem.saveAll.glyph)
        XCTAssertNotNil(UIImage(systemName: ChatMessageMenuItem.saveToPhone.glyph), "no SF Symbol of the glyph")
        XCTAssertFalse(ChatMessageMenuItem.saveToPhone.isDestructive)
    }

    // MARK: - What Copy takes

    func testCopyTakesTheVisibleWordsOfAReply() throws {
        var quoted = MessageReplyHelper.ReplyMeta()
        quoted.localMessageId = 3
        quoted.senderName = "Amina"
        quoted.previewText = "Where?"
        let message = try textMessage(MessageReplyHelper.encode(quoted, bodyText: "  At the library \n"))

        XCTAssertEqual(ChatMessageCopy.of(message, caption: nil, fileUTI: nil), .text("At the library"))
    }

    func testCopyOfAPhotoTakesItsCaptionElseThePhoto() throws {
        let path = FileManager.default.temporaryDirectory.appendingPathComponent("menu-\(UUID().uuidString).jpg").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data([0xFF, 0xD8, 0xFF]), attributes: nil))
        defer {
            try? FileManager.default.removeItem(atPath: path)
        }
        let photo = try fileMessage(path: path)

        XCTAssertEqual(ChatMessageCopy.of(photo, caption: try textMessage("From the trip"), fileUTI: "public.jpeg"),
                       .text("From the trip"))
        XCTAssertEqual(ChatMessageCopy.of(photo, caption: nil, fileUTI: "public.jpeg"), .photo(path: path))
        XCTAssertEqual(ChatMessageCopy.of(photo, caption: nil, fileUTI: "public.mpeg-4"), .nothing, "a video copied as a photo")
        XCTAssertEqual(ChatMessageCopy.of(try fileMessage(path: path + ".gone"), caption: nil, fileUTI: "public.jpeg"), .nothing,
                       "a photo that is gone was offered")
        XCTAssertEqual(ChatMessageCopy.of(try textMessage("   "), caption: nil, fileUTI: nil), .nothing)
    }

    /// KHANDAQ (MED-29): Copy of a picture named without a known extension takes the picture by its bytes once they
    /// are here, with the type the system made up for its name or with none, and puts it on the pasteboard; bytes
    /// that are no picture, theirs still on their way and a type that says what the file is take nothing.
    func testCopyOfAPictureNamedWithoutAKnownExtensionTakesItByItsBytes() throws {
        for name in ["Photo_20261204_101112", "photo.kqx"] {
            let madeUp = try madeUpType(of: name)
            for type in [madeUp, nil] {
                let what = "\(name), type \(type ?? "none")"
                let path = try picture(name)
                let photo = try fileMessage(path: path, name: name, type: type)
                let text = try fileMessage(path: noPicture(name), name: name, type: type)
                let coming = try fileMessage(path: picture(name), name: name, type: type, theirs: .loading)
                XCTAssertEqual(ChatMessageCopy.of(photo, caption: nil, fileUTI: type), .photo(path: path), what)
                XCTAssertEqual(ChatMessageCopy.of(text, caption: nil, fileUTI: type), .nothing,
                               "\(what): bytes that are no picture")
                XCTAssertEqual(ChatMessageCopy.of(coming, caption: nil, fileUTI: type), .nothing,
                               "\(what): theirs, on their way")
            }
        }
        let song = try fileMessage(path: picture("song.mp3"), name: "song.mp3")
        XCTAssertEqual(ChatMessageCopy.of(song, caption: nil, fileUTI: "public.mp3"), .nothing,
                       "a picture's bytes under the type of a song")

        let board = UIPasteboard.Name("khandaq.tests.menu-photo.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: board, create: true))
        defer {
            UIPasteboard.remove(withName: board)
        }
        let copied = ChatMessageCopy.of(try fileMessage(path: picture("photo.kqx"), name: "photo.kqx"), caption: nil,
                                        fileUTI: nil)
        copied.copyToPasteboard(pasteboard)
        XCTAssertNotNil(pasteboard.image, "no picture on the pasteboard")
    }

    // MARK: - Copy Link

    /// KHANDAQ (01.12.2026): words with a link have Copy Link right under Copy Text, as in Telegram; words without one,
    /// a photo and a file have none.
    func testWordsWithALinkHaveCopyLinkUnderCopyText() {
        var facts = text("Join us: https://t.me/+2Mq8Om-abc")
        facts.canEdit = true
        facts.link = facts.copied.link(pressed: nil)

        XCTAssertEqual(facts.link, "https://t.me/+2Mq8Om-abc")
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .edit, .pin, .copyText, .copyLink, .translate, .forward, .saveToSaved, .delete, .select])

        var plain = text("See you at six near the gate, call me at +90 555 000 00 00")
        plain.link = plain.copied.link(pressed: nil)
        XCTAssertNil(plain.link)
        XCTAssertEqual(ChatMessageMenu.items(for: plain),
                       [.reply, .pin, .copyText, .translate, .forward, .saveToSaved, .delete, .select])

        var photo = ChatMessageMenuFacts()
        photo.copied = .photo(path: "/tmp/photo.jpg")
        photo.link = photo.copied.link(pressed: "https://example.com")
        XCTAssertNil(photo.link)
        XCTAssertFalse(ChatMessageMenu.items(for: photo).contains(.copyLink))
        XCTAssertNil(ChatMessageCopy.nothing.link(pressed: nil))
    }

    /// The links the bubble shows (its data detector) and links written as Markdown, copied as the words write them.
    func testTheLinksOfTheWords() {
        func addresses(_ words: String) -> [String] {
            return ChatMessageLinks.links(in: words).map { $0.address }
        }

        XCTAssertEqual(addresses("https://t.me/+2Mq8Om-abc"), ["https://t.me/+2Mq8Om-abc"])
        XCTAssertEqual(addresses("My profile: https://khandaq.org/u#1A5A1A5A, add me."), ["https://khandaq.org/u#1A5A1A5A"])
        XCTAssertEqual(addresses("The shop is at example.com now"), [], "a domain without a scheme is no link (decision X-4)")
        XCTAssertEqual(addresses("Write to amina@example.com"), ["amina@example.com"])
        XCTAssertEqual(addresses("https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}"),
                       ["https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}"],
                       "a link in Russian letters is copied readable, not encoded")
        XCTAssertEqual(addresses("Old https://example.com/old and new https://example.org/new"),
                       ["https://example.com/old", "https://example.org/new"])
        XCTAssertEqual(addresses("Salam! See you at six near the gate."), [])

        let markdown = "Read [the plan](https://example.com/plan) first, then https://example.org/map"
        let links = ChatMessageLinks.links(in: markdown)
        XCTAssertEqual(links.map { $0.address }, ["https://example.com/plan", "https://example.org/map"])
        XCTAssertEqual(links.first?.range, (markdown as NSString).range(of: "[the plan](https://example.com/plan)"),
                       "a press on the label of a Markdown link does not take its address")
        XCTAssertEqual(addresses("[not a link](just words)"), [])
    }

    /// KHANDAQ (MSG-17): where a web address in the words starts and ends, against every case of
    /// tools/links/url_end_vectors.json (docs/LINKS.md section 16), as Android and the desktop read them: what the bubble
    /// shows (ChatMessageLinks.shown), what Copy Link takes from (ChatMessageLinks.links) and WebAddress itself. The data
    /// detector still finds an e-mail address and an address of another scheme the words write, cut at the end as an
    /// address is; since decision X-4 (10.12.2026) nothing else: no domain without a scheme, telephone, time or place.
    func testEveryCaseOfWhereAWebAddressEnds() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/links/url_end_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 126)
        XCTAssertEqual(Set((vectors["ending"] as? String ?? "").unicodeScalars), WebAddress.ending)
        var failures: [String] = []
        for one in cases {
            let text = one["text"] as? String ?? ""
            let expected = one["links"] as? [String] ?? []
            let words = text as NSString
            let shown = ChatMessageLinks.shown(in: text).map { $0.address }
            let copied = ChatMessageLinks.links(in: text).map { $0.address }
            let found = WebAddress.find(in: text).map { words.substring(with: $0) }
            if shown != expected || copied != expected || found != expected {
                failures.append("\(one["id"] ?? ""): \(expected), shown \(shown), copied \(copied), found \(found)")
            }
        }
        XCTAssertEqual(failures, [])

        func shown(_ text: String) -> [String] {
            return ChatMessageLinks.shown(in: text).map { "\($0.address) \($0.url.absoluteString)" }
        }
        XCTAssertEqual(shown("Write to amina@example.com."), ["amina@example.com mailto:amina@example.com"])
        // KHANDAQ (decision X-4): a domain without a scheme is no link, as on Android and the desktop.
        XCTAssertEqual(shown("The shop is at example.com/page: come!"), [])
        XCTAssertEqual(shown("see example.org/q? now"), [])
        XCTAssertEqual(shown("Call +1 555 010 0199 at 19:30 on 12 December, 1 Infinite Loop, Cupertino"), [])
        // Another scheme the words write is still a link, cut at the end as an address is.
        XCTAssertEqual(ChatMessageLinks.shown(in: "Files at ftp://example.com/pub: take them").map { $0.address },
                       ["ftp://example.com/pub"])
        XCTAssertEqual(shown("\u{00AB}www.example.com/news\u{00BB}"), ["www.example.com/news http://www.example.com/news"])
        let russian = try XCTUnwrap(ChatMessageLinks.shown(in: "\u{00AB}https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}"
                                                          + "\u{0432}\u{0430}\u{00BB}").first)
        XCTAssertEqual(russian.address, "https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}")
        XCTAssertEqual(russian.url.host, "ru.wikipedia.org", "a link in Russian letters opens nothing")
    }

    /// Of several links Copy Link takes the one the long press was on, else the first.
    func testCopyLinkTakesThePressedLinkElseTheFirst() {
        let words = ChatMessageCopy.text("Old site https://example.com/old, new one https://khandaq.org/u#1A5A1A5A")

        XCTAssertEqual(words.link(pressed: "https://khandaq.org/u#1A5A1A5A"), "https://khandaq.org/u#1A5A1A5A")
        XCTAssertEqual(words.link(pressed: "https://example.com/old"), "https://example.com/old")
        XCTAssertEqual(words.link(pressed: nil), "https://example.com/old")
        XCTAssertEqual(words.link(pressed: "https://example.net/elsewhere"), "https://example.com/old",
                       "a link that is not of these words was copied")
    }

    func testCopyLinkSaysItsWordsInEveryLanguageOfTheApp() {
        let titles = ["en": "Copy Link", "ru": "\u{041A}\u{043E}\u{043F}\u{0438}\u{0440}\u{043E}\u{0432}\u{0430}\u{0442}\u{044C} "
                      + "\u{0441}\u{0441}\u{044B}\u{043B}\u{043A}\u{0443}",
                      "ar": "\u{0646}\u{0633}\u{062E} \u{0627}\u{0644}\u{0631}\u{0627}\u{0628}\u{0637}",
                      "zh": "\u{590D}\u{5236}\u{94FE}\u{63A5}"]
        for (code, title) in titles {
            AppLanguage.set(code)
            XCTAssertEqual(ChatMessageMenuItem.copyLink.title, title, code)
        }
        XCTAssertEqual(ChatMessageMenuItem.copyLink.glyph, "link")
        XCTAssertNotNil(UIImage(systemName: ChatMessageMenuItem.copyLink.glyph), "no SF Symbol of the glyph")
    }

    // MARK: - The footer

    /// KHANDAQ (13.12.2026, MSG-31): the line under the menu writes the bubble's time on the system's clock: on one of
    /// 12 hours "today at 3:32" with the half of the day, never "15:32" ("jmm" took the clock of the app's language).
    func testTheFooterWritesTheTimeOnTheSystemsClock() {
        let now = date(2026, 11, 30, 18, 0)
        let twelve = footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now, twentyFourHours: false)?.text ?? ""
        XCTAssertEqual(AppDigitsTests.numbers(in: twelve), [3, 32], twelve)
        let morning = footer(.seen, seenAt: date(2026, 11, 30, 3, 32), now: now, twentyFourHours: false)?.text ?? ""
        XCTAssertNotEqual(twelve, morning)
        let twentyFour = footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now, twentyFourHours: true)?.text ?? ""
        XCTAssertEqual(AppDigitsTests.numbers(in: twentyFour), [15, 32], twentyFour)
    }

    func testTheFooterOfAReadMessageSaysWhenItWasRead() {
        let now = date(2026, 11, 30, 18, 0)

        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now),
                       ChatMessageMenuFooter(status: .seen, text: "today at 15:32"))
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 29, 9, 5), now: now)?.text, "yesterday at 09:05")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 12, 15, 32), now: now)?.text, "12 Nov at 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2025, 11, 12, 15, 32), now: now)?.text, "12 Nov 2025 at 15:32")
    }

    /// KHANDAQ (MSG-46; design/DESIGN.md, "Who reacted"): a row of Who reacted says when its reaction was given as the
    /// line under the menu writes a moment, on the system's clock; nothing for a reaction no time was kept for.
    func testWhoReactedSaysWhenEachWasGivenAsTheLineUnderTheMenuWritesAMoment() {
        let now = date(2026, 11, 30, 18, 0)
        let english = Locale(identifier: "en_GB")
        let given = { (at: Date, twentyFourHours: Bool) -> String? in
            AirWhoReactedController.Row.given(at: Int64(at.timeIntervalSince1970), now: now,
                                              calendar: ChatMessageMenuTests.calendar, locale: english,
                                              twentyFourHours: twentyFourHours)
        }
        XCTAssertEqual(given(date(2026, 11, 30, 15, 32), true), "today at 15:32")
        XCTAssertEqual(given(date(2026, 11, 29, 9, 5), true), "yesterday at 09:05")
        XCTAssertEqual(given(date(2026, 11, 12, 15, 32), true), "12 Nov at 15:32")
        XCTAssertEqual(given(date(2025, 11, 12, 15, 32), true), "12 Nov 2025 at 15:32")
        let twelve = given(date(2026, 11, 30, 15, 32), false) ?? ""
        XCTAssertEqual(AppDigitsTests.numbers(in: twelve), [3, 32], twelve)
        XCTAssertNil(AirWhoReactedController.Row.given(at: 0, now: now, calendar: ChatMessageMenuTests.calendar,
                                                      locale: english))
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the count of the line of reactions is a plural in every language the
    /// app offers, the text of Android's air_reactions_count: never the key, never a bare format, and its number in the
    /// digits of the language.
    func testTheCountOfTheLineOfReactionsIsAPluralInEveryLanguage() {
        let words = { (count: Int) in AirReactionLine(count: count, emoji: ["👍"], faces: []).words }
        XCTAssertEqual(words(1), "1 reaction")
        XCTAssertEqual(words(3), "3 reactions")
        AppLanguage.set("ru")
        XCTAssertEqual(words(1), "1 реакция")
        XCTAssertEqual(words(2), "2 реакции")
        XCTAssertEqual(words(5), "5 реакций")
        XCTAssertEqual(words(21), "21 реакция")
        for language in AppLanguage.supportedCodes {
            AppLanguage.set(language)
            for count in [1, 2, 3, 5, 11, 21, 102] {
                let said = words(count)
                let what = "\(language) \(count): \(said)"
                XCTAssertFalse(said.contains("air_reactions_count") || said.contains("%"), what)
                XCTAssertTrue(said.contains(AppDigits.number(count)), what)
            }
        }
    }

    /// Read before this device kept the moments of receipts: read, without a time.
    func testAMessageReadBeforeTheMomentsWereKeptSaysReadWithoutATime() {
        XCTAssertEqual(footer(.seen, seenAt: nil, deliveredAt: date(2026, 11, 30, 15, 0), now: date(2026, 11, 30, 18, 0)),
                       ChatMessageMenuFooter(status: .seen, text: "read"))
    }

    func testTheFooterOfADeliveredMessageSaysWhenItArrived() {
        let now = date(2026, 11, 30, 18, 0)

        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 30, 15, 30), now: now),
                       ChatMessageMenuFooter(status: .delivered, text: "delivered at 15:30"))
        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 29, 15, 30), now: now)?.text, "delivered yesterday at 15:30")
        XCTAssertEqual(footer(.delivered, seenAt: date(2026, 11, 30, 16, 0), deliveredAt: nil, now: now)?.text, "delivered",
                       "a delivered message took the time of a read receipt")
    }

    func testTheFooterOfAMessageOnItsWay() {
        XCTAssertEqual(footer(.sent), ChatMessageMenuFooter(status: .sent, text: "sent"))
        XCTAssertEqual(footer(.sending), ChatMessageMenuFooter(status: .sending, text: "sending"))
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3.2): the amber clock of the log for one that waits for the person.
        XCTAssertEqual(footer(.transit), ChatMessageMenuFooter(status: .transit, text: "sending"))
        XCTAssertNil(footer(.failed), "a failed message offers Retry in the log, not a line in the menu")
        XCTAssertNil(footer(.none))
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3.2): the line starts with the mark of the log in its colour: the amber
    /// clock of a message that waits for the person (it drew the faint one), the faint clock of one leaving now.
    func testTheLineStartsWithTheMarkOfTheLogInItsColour() throws {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let window = UIWindow(frame: host.frame)
        window.addSubview(host)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        for (status, colour) in [(AirEntryStatus.transit, KQColor.transit), (.seen, KQColor.markSeen)] {
            let popup = ChatReactionPopup()
            let footer = try XCTUnwrap(ChatMessageMenuFooter.make(status: status, seenAt: nil, deliveredAt: nil))
            popup.presentMenu(in: host, aroundRect: CGRect(x: 40, y: 300, width: 200, height: 60), currentEmoji: nil,
                              dark: false, actions: [], footer: footer, onPick: { _ in })
            defer {
                popup.dismiss(animated: false)
            }
            let row = try XCTUnwrap(ChatMessageMenuTests.view(identified: "chat.menu.footer", in: host), "no line")
            let mark = try XCTUnwrap(row.subviews.compactMap { $0 as? UIImageView }.first)
            XCTAssertEqual(mark.tintColor?.resolvedColor(with: host.traitCollection),
                           colour.resolvedColor(with: host.traitCollection), "\(status)")
        }
    }

    private static func view(identified identifier: String, in view: UIView) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for subview in view.subviews {
            if let found = self.view(identified: identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    func testTheFooterInRussian() {
        AppLanguage.set("ru")
        let now = date(2026, 11, 30, 18, 0)
        let russian = Locale(identifier: "ru_RU")

        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now, locale: russian)?.text, "сегодня в 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 29, 15, 32), now: now, locale: russian)?.text, "вчера в 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 12, 15, 32), now: now, locale: russian)?.text, "12 нояб. в 15:32")
        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 30, 15, 30), now: now, locale: russian)?.text,
                       "доставлено в 15:30")
        XCTAssertEqual(footer(.sending, locale: russian)?.text, "отправляется")
        XCTAssertEqual(footer(.seen, locale: russian)?.text, "прочитано")
    }

    // MARK: - Helpers

    private func text(_ words: String) -> ChatMessageMenuFacts {
        var facts = ChatMessageMenuFacts()
        facts.copied = .text(words)
        facts.canTranslate = true
        return facts
    }

    private static var calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Istanbul") ?? TimeZone.current
        return calendar
    }()

    private func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int) -> Date {
        let components = DateComponents(year: year, month: month, day: day, hour: hour, minute: minute)
        return ChatMessageMenuTests.calendar.date(from: components) ?? Date.distantPast
    }

    private func footer(_ status: AirEntryStatus,
                        seenAt: Date? = nil,
                        deliveredAt: Date? = nil,
                        now: Date = Date(),
                        locale: Locale = Locale(identifier: "en_GB"),
                        twentyFourHours: Bool = true) -> ChatMessageMenuFooter? {
        return ChatMessageMenuFooter.make(status: status, seenAt: seenAt, deliveredAt: deliveredAt, now: now,
                                          calendar: ChatMessageMenuTests.calendar, locale: locale,
                                          twentyFourHours: twentyFourHours)
    }

    /// objcTox is linked into this bundle as well as into the app, and the two copies do not mix
    /// (OwnCaptionOrderTests): every objcTox object of the test is made from the class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func textMessage(_ words: String) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = messageText
        return message
    }

    private func fileMessage(path: String, name: String = "photo.jpg", type: String? = nil,
                             theirs transfer: OCTMessageFileType? = nil) throws -> OCTMessageAbstract {
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = name
        messageFile.internalFilePath = path
        messageFile.fileUTI = type
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageFile = messageFile
        // Theirs came from someone, and its transfer stands where `transfer` says.
        if let transfer = transfer {
            messageFile.fileType = transfer
            message.senderUniqueIdentifier = "a-contact"
        }
        return message
    }

    /// The type the system makes up for the extension of `name`, which objcTox keeps for a person's file ("dyn.").
    private func madeUpType(of name: String) throws -> String {
        let ext = (name as NSString).pathExtension as CFString
        let type = try XCTUnwrap(UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext, nil)?
            .takeRetainedValue() as String?)
        XCTAssertTrue(ChatGalleryReading.isMadeUpType(type), "\(name): the system knows a type for it: \(type)")
        return type
    }

    /// A picture's bytes, a PNG or with `jpeg` a JPEG, under `name` in a folder of its own, gone after the test.
    private func picture(_ name: String, jpeg: Bool = false) throws -> String {
        let image = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        let bytes = jpeg ? UIImageJPEGRepresentation(image, 0.9) : UIImagePNGRepresentation(image)
        return try kept(try XCTUnwrap(bytes), as: name)
    }

    /// Bytes that are no picture under `name`, in a folder of its own, gone after the test.
    private func noPicture(_ name: String) throws -> String {
        return try kept(Data("not a picture".utf8), as: name)
    }

    private func kept(_ bytes: Data, as name: String) throws -> String {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("menu-\(UUID().uuidString)",
                                                                                   isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: folder)
        }
        let url = folder.appendingPathComponent(name)
        try bytes.write(to: url)
        return url.path
    }
}

/**
 KHANDAQ (wave 1, 30.11.2026): the card of the menu as Telegram draws it, on the tokens: the icon before the words, the
 sheet radius and the lift, Delete in the danger colour, the footer under a rule; it comes in the state time on the out
 curve from 0.96, and with Reduce Motion only fades, within 120 ms.
 */
final class ChatMessageMenuCardTests: XCTestCase {
    private var window: UIWindow?
    private var popup: ChatReactionPopup?

    override func tearDown() {
        popup?.dismiss(animated: false)
        popup = nil
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheCardDrawsTheIconBeforeTheWordsOnTheTokens() throws {
        let (host, card) = try presentMenu(titles: ["Reply", "Copy Text", "Delete"], footer: nil)

        // KHANDAQ (redesign v2, C03 menu): the kit's card at the radius of a card of the phone.
        XCTAssertEqual(card.layer.cornerRadius, KQRadius.cardPhone)
        XCTAssertEqual(card.layer.shadowOffset, CGSize(width: KQElevation.lift.x, height: KQElevation.lift.y))
        XCTAssertEqual(card.layer.shadowRadius, KQElevation.lift.blur / 2)
        XCTAssertGreaterThan(card.layer.shadowOpacity, 0)
        let rows = card.descendants.compactMap { $0 as? UIButton }
        XCTAssertEqual(rows.map { $0.accessibilityLabel ?? "" }, ["Reply", "Copy Text", "Delete"])
        for row in rows {
            let label = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first)
            let icon = try XCTUnwrap(row.subviews.compactMap { $0 as? UIImageView }.first)
            let labelFrame = label.convert(label.bounds, to: host)
            let iconFrame = icon.convert(icon.bounds, to: host)
            XCTAssertLessThan(iconFrame.maxX, labelFrame.minX, "\(row.accessibilityLabel ?? ""): the icon is not before the words")
            // The icon in the action colour and the words in ink; Delete both in danger.
            let traits = UITraitCollection(userInterfaceStyle: .light)
            let delete = row.accessibilityLabel == "Delete"
            XCTAssertEqual(icon.tintColor, (delete ? KQColor.danger : KQColor.accent).resolvedColor(with: traits),
                           row.accessibilityLabel ?? "")
            XCTAssertEqual(label.textColor, (delete ? KQColor.danger : KQColor.ink).resolvedColor(with: traits),
                           row.accessibilityLabel ?? "")
        }
        let hairlines = card.descendants.filter { $0.accessibilityIdentifier == "chat.menu.hairline" }
        XCTAssertEqual(hairlines.count, rows.count - 1, "a hairline between each two rows")
        XCTAssertEqual(hairlines.first?.frame.height, KQStroke.hairline)
        let delete = try XCTUnwrap(rows.last?.subviews.compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(delete.textColor, ChatReactionPopup.dangerColor(dark: false))
        XCTAssertEqual(ChatReactionPopup.dangerColor(dark: false),
                       KQColor.danger.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)))
        XCTAssertNotEqual(rows.first?.subviews.compactMap { $0 as? UILabel }.first?.textColor, delete.textColor)
    }

    /// KHANDAQ (MSG-46): an item not chosen is a button to VoiceOver by the trait the menu gives it, as the line of
    /// reactions is; the system gives a plain button that role only where its accessibility has loaded in the app.
    func testAnItemNotChosenIsAButtonByTheTraitTheMenuGivesIt() throws {
        let (_, card) = try presentMenu(titles: ["Reply", "Delete"], footer: nil)

        let reply = card.descendants.compactMap { $0 as? UIButton }.first { $0.accessibilityLabel == "Reply" }
        XCTAssertTrue((reply?.accessibilityTraits ?? 0) & UIAccessibilityTraitButton != 0,
                      "an item not chosen is no button")
    }

    func testTheFooterStandsUnderTheRows() throws {
        let footer = ChatMessageMenuFooter(status: .seen, text: "today at 15:32")
        let (host, card) = try presentMenu(titles: ["Reply", "Delete"], footer: footer)

        let row = try XCTUnwrap(card.descendants.first { $0.accessibilityIdentifier == "chat.menu.footer" })
        XCTAssertTrue(row.isAccessibilityElement)
        XCTAssertTrue(row.accessibilityLabel?.hasSuffix("today at 15:32") == true, row.accessibilityLabel ?? "")
        XCTAssertNotNil(row.subviews.compactMap { $0 as? UIImageView }.first?.image, "the footer has no mark")
        let lastRow = try XCTUnwrap(card.descendants.compactMap { $0 as? UIButton }.last)
        XCTAssertGreaterThanOrEqual(row.convert(row.bounds, to: host).minY, lastRow.convert(lastRow.bounds, to: host).maxY)
        XCTAssertEqual(card.bounds.height, ChatReactionPopup.menuRowHeight * 2 + ChatReactionPopup.menuFooterHeight)
    }

    /// KHANDAQ (21.12.2026, main): in a room too short for all of its rows the card is lower than they are, the rows
    /// stay in it and scroll, and the last of them takes a tap. They came out twice as high as the card: the last ones
    /// hung under it, where a tap closed the menu, and nothing scrolled.
    func testTheRowsOfALowCardStayInItAndScrollToTheLast() throws {
        let footer = ChatMessageMenuFooter(status: .seen, text: "today at 15:32")
        let (host, card) = try presentMenu(titles: (1...16).map { "Row \($0)" }, footer: footer)
        let rows = try XCTUnwrap(card.subviews.compactMap { $0 as? UIScrollView }.first)
        let whole = ChatReactionPopup.menuRowHeight * 16 + ChatReactionPopup.menuFooterHeight
        XCTAssertLessThan(card.bounds.height, whole, "the room holds every row")
        XCTAssertEqual(rows.frame, card.bounds, "the rows do not stand in the card")
        XCTAssertEqual(rows.contentSize, CGSize(width: card.bounds.width, height: whole))
        XCTAssertTrue(rows.isScrollEnabled)
        XCTAssertTrue(rows.clipsToBounds)

        rows.contentOffset = CGPoint(x: 0, y: rows.contentSize.height - rows.bounds.height)
        rows.layoutIfNeeded()
        let room = card.convert(card.bounds, to: host)
        let last = try XCTUnwrap(card.descendants.compactMap { $0 as? UIButton }.last)
        XCTAssertEqual(last.accessibilityLabel, "Row 16")
        let place = last.convert(last.bounds, to: host)
        XCTAssertTrue(room.contains(place), "the last row at \(place) in the card at \(room)")
        XCTAssertTrue(host.hitTest(CGPoint(x: place.midX, y: place.midY), with: nil) === last,
                      "a tap misses the last row")
        let line = try XCTUnwrap(card.descendants.first { $0.accessibilityIdentifier == "chat.menu.footer" })
        XCTAssertEqual(line.convert(line.bounds, to: host).maxY, room.maxY, accuracy: 0.5, "the line of delivery")

        let (_, all) = try presentMenu(titles: ["Reply", "Delete"], footer: footer)
        let few = try XCTUnwrap(all.subviews.compactMap { $0 as? UIScrollView }.first)
        XCTAssertEqual(few.frame, all.bounds)
        XCTAssertFalse(few.isScrollEnabled, "a card that holds every row scrolls")
    }

    /// KHANDAQ (21.12.2026, main): the card is as wide as its longest words, 250 at least, and stays within the screen,
    /// where words longer still take a second line in their row.
    func testTheCardIsAsWideAsItsLongestWordsWithinTheScreen() throws {
        let words = "Enregistrer dans « Messages enregistrés »"
        func label(_ card: UIView) throws -> UILabel {
            return try XCTUnwrap(card.descendants.compactMap { $0 as? UILabel }.first { $0.text == words })
        }
        let line = KQFont.unscaled(.body).lineHeight

        let (_, short) = try presentMenu(titles: ["Reply", "Delete"], footer: nil)
        XCTAssertEqual(short.bounds.width, ChatReactionPopup.menuCardWidth)

        let (_, wide) = try presentMenu(titles: ["Reply", words], footer: nil, width: 430)
        XCTAssertGreaterThan(wide.bounds.width, ChatReactionPopup.menuCardWidth)
        XCTAssertLessThan(wide.bounds.width, 430 - 2 * ChatContextMenuLayout.sideMargin)
        XCTAssertEqual(try label(wide).bounds.height, line, accuracy: 1, "the words are not on one line")

        let (_, narrow) = try presentMenu(titles: ["Reply", words], footer: nil, width: 320)
        XCTAssertEqual(narrow.bounds.width, 320 - 2 * ChatContextMenuLayout.sideMargin)
        XCTAssertEqual(try label(narrow).bounds.height, 2 * line, accuracy: 1, "the words are not on two lines")

        let footer = ChatMessageMenuFooter(status: .delivered, text: "delivered on Wednesday, the 30th of September at 15:32")
        let (_, noted) = try presentMenu(titles: ["Reply", "Delete"], footer: footer, width: 430)
        XCTAssertGreaterThan(noted.bounds.width, ChatReactionPopup.menuCardWidth, "the line of delivery is not measured")
    }

    /// No item loses its words or runs over the edge of the card in any language, on the narrowest phone either. In a
    /// card laid out twice as wide as it was, Save to Saved Messages ran over the edge in most of them.
    func testTheWordsOfEveryItemStayInTheCardInEveryLanguage() throws {
        let saved = [AppLanguage.storageKey, AppLanguage.systemLanguagesKey].map {
            (key: $0, value: UserDefaults.standard.object(forKey: $0))
        }
        defer {
            saved.forEach { UserDefaults.standard.set($0.value, forKey: $0.key) }
            AppLanguage.applyAtLaunch()
        }
        for language in AppLanguage.supportedCodes {
            AppLanguage.set(language)
            for width in [320, 402] as [CGFloat] {
                let (host, card) = try presentMenu(titles: ChatMessageMenuItem.allCases.map { $0.title }, footer: nil,
                                                   width: width)
                let room = card.convert(card.bounds, to: host)
                XCTAssertGreaterThanOrEqual(room.minX, ChatContextMenuLayout.sideMargin, language)
                XCTAssertLessThanOrEqual(room.maxX, width - ChatContextMenuLayout.sideMargin, language)
                for row in card.descendants.compactMap({ $0 as? UIButton }) {
                    let label = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first)
                    let what = "\(language), \(width) wide: \(label.text ?? "")"
                    let place = label.convert(label.bounds, to: card)
                    XCTAssertGreaterThanOrEqual(place.minX, KQSpace.x16 - 0.5, what)
                    XCTAssertLessThanOrEqual(place.maxX, card.bounds.width - KQSpace.x16 + 0.5, what)
                    // Two lines of Noto Naskh Arabic (Sindhi) stand 2 out of a row over and under it, their ink 3 in.
                    XCTAssertLessThanOrEqual(label.bounds.height, row.bounds.height + 4, what)
                    let open = CGRect(x: 0, y: 0, width: label.bounds.width, height: .greatestFiniteMagnitude)
                    XCTAssertLessThanOrEqual(label.textRect(forBounds: open, limitedToNumberOfLines: 0).height,
                                             label.bounds.height + 0.5, "\(what) is cut")
                }
            }
        }
    }

    /// The parts come in the state time of the tokens on a curve, not on a spring of their own.
    func testTheMenuComesOnTheTokens() throws {
        try XCTSkipIf(UIAccessibilityIsReduceMotionEnabled(), "Reduce Motion is on: testTheMotionOfTheMenu covers it")
        let (_, card) = try presentMenu(titles: ["Reply", "Delete"], footer: nil)

        let animations = (card.layer.animationKeys() ?? []).compactMap { card.layer.animation(forKey: $0) }
        XCTAssertFalse(animations.isEmpty, "the card came without moving")
        for animation in animations {
            XCTAssertFalse(animation is CASpringAnimation, "the card came on a spring")
            XCTAssertEqual(animation.duration, KQMotion.state, accuracy: 0.001)
        }
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6; design/DESIGN.md, "Who reacted"): the line of reactions is a row as
    /// an item after the items, past a rule and over the line of the time left: its emoji where an item has its icon,
    /// its words where an item has its words, and its faces at the end as large as an icon, each 4 under the one before
    /// it on a ring of the card's fill, the first on top. One button to a screen reader, read after the items, with the
    /// system's hint; a tap closes the menu, its message let go, and then opens the list.
    func testTheLineOfReactionsIsARowAfterTheItemsOverTheTimeLeft() throws {
        var events: [String] = []
        let faces = [AirReactionFace(actor: ChatReactionsFormat.ownActor, name: "Me", isYou: true,
                                     style: .me(initials: "M"), photo: nil),
                     AirReactionFace(actor: String(repeating: "A1", count: 32), name: "Author", isYou: false,
                                     style: .person(initials: "A", tone: 1), photo: nil),
                     AirReactionFace(actor: String(repeating: "B2", count: 32), name: "Reader", isYou: false,
                                     style: .person(initials: "R", tone: 2), photo: nil)]
        let spoken = "👍 3 reactions, You, Author, Reader"
        let counted = AirReactionLine(count: 3, emoji: ["👍"], faces: faces.map { $0.actor })
        let line = ChatMenuReactionsLine(line: counted, faces: faces, spoken: spoken) { events.append("opened") }
        let (host, card) = try presentMenu(titles: ["Reply", "Delete"], footer: nil, reactionsLine: line,
                                           deletesIn: "Deletes in 6 days", onDismiss: { events.append("let go") })
        let rowH = ChatReactionPopup.menuRowHeight
        let named = { (view: UIView, name: String) in view.descendants.first { $0.accessibilityIdentifier == name } }
        let row = try XCTUnwrap(named(card, "chat.menu.reactions") as? UIButton, "the menu has no line of reactions")
        let place = row.convert(row.bounds, to: card)
        XCTAssertEqual(place.minY, 2 * rowH, accuracy: 0.5, "the line is not right after the items")
        XCTAssertEqual(place.height, rowH, accuracy: 0.5)
        XCTAssertEqual(place.width, card.bounds.width, accuracy: 0.5)
        let rule = try XCTUnwrap(named(card, "chat.menu.reactions.rule"))
        XCTAssertEqual(rule.convert(rule.bounds, to: card).minY, 2 * rowH, accuracy: 0.5)
        let timeLeft = try XCTUnwrap(named(card, "chat.menu.autodelete"))
        XCTAssertEqual(timeLeft.convert(timeLeft.bounds, to: card).minY, 3 * rowH, accuracy: 0.5)
        XCTAssertEqual(card.bounds.height, 3 * rowH + ChatReactionPopup.menuFooterHeight, accuracy: 0.5)

        // The emoji where an item has its icon, the words where an item has its words.
        let reply = try XCTUnwrap(card.descendants.compactMap { $0 as? UIButton }.first)
        let replyLabel = try XCTUnwrap(reply.subviews.compactMap { $0 as? UILabel }.first)
        let replyWords = replyLabel.convert(replyLabel.bounds, to: card)
        let emoji = try XCTUnwrap(named(row, "chat.menu.reactions.emoji") as? UILabel)
        let words = try XCTUnwrap(named(row, "chat.menu.reactions.words") as? UILabel)
        XCTAssertEqual(emoji.text, "👍")
        XCTAssertEqual(words.text, line.line.words)
        let emojiPlace = emoji.convert(emoji.bounds, to: card)
        XCTAssertEqual(emojiPlace.minX, KQSpace.x16, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(emojiPlace.width, KQSize.icon - 0.5)
        XCTAssertEqual(words.convert(words.bounds, to: card).minX, max(replyWords.minX, emojiPlace.maxX + KQSpace.x16),
                       accuracy: 0.5)
        XCTAssertEqual(words.textColor, KQColor.ink.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)))

        // The faces at the end, as large as an icon, each 4 under the one before it, the first on top.
        let shownFaces = try XCTUnwrap(named(row, "chat.menu.reactions.faces"))
        XCTAssertEqual(shownFaces.subviews.count, 3)
        let ring = AirReactionChipsView.faceRing
        let frames = shownFaces.subviews.reversed().map { $0.convert($0.bounds, to: card) }
        for frame in frames {
            XCTAssertEqual(frame.width, KQSize.icon + 2 * ring, accuracy: 0.5)
            XCTAssertEqual(frame.height, KQSize.icon + 2 * ring, accuracy: 0.5)
        }
        XCTAssertEqual(frames[1].minX - frames[0].minX, KQSize.icon - AirReactionChipsView.faceOverlap, accuracy: 0.5)
        XCTAssertEqual(frames[2].maxX - ring, card.bounds.width - KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(frames[0].midY, place.midY, accuracy: 0.5)
        XCTAssertEqual(shownFaces.subviews.first?.backgroundColor, ChatReactionPopup.cardFill(dark: false))

        // One button, read after the items and before the time left, with the system's hint.
        XCTAssertEqual(row.accessibilityLabel, spoken)
        XCTAssertTrue(row.accessibilityTraits & UIAccessibilityTraitButton != 0, "the line is no button")
        XCTAssertNil(row.accessibilityHint)
        let parts: [UIView] = [emoji, words, shownFaces]
        XCTAssertFalse(parts.contains { $0.isAccessibilityElement }, "a part of the line is read alone")
        let stack = try XCTUnwrap(row.superview as? UIStackView)
        XCTAssertEqual(stack.arrangedSubviews.map { $0.accessibilityLabel ?? "" },
                       ["Reply", "Delete", spoken, "Deletes in 6 days"])
        let tap = row.convert(row.bounds, to: host)
        XCTAssertTrue(host.hitTest(CGPoint(x: tap.midX, y: tap.midY), with: nil) === row, "a tap misses the line")

        row.sendActions(for: .touchUpInside)
        XCTAssertEqual(events, ["let go", "opened"])
        XCTAssertFalse(try XCTUnwrap(popup).isVisible, "the menu stayed")
    }

    func testTheMotionOfTheMenu() {
        let full = ChatMenuMotion.appearing(reduceMotion: false)
        XCTAssertEqual(full.duration, KQMotion.state)
        XCTAssertEqual(full.startScale, 0.96)
        XCTAssertTrue(full.movesMessage)

        let reduced = ChatMenuMotion.appearing(reduceMotion: true)
        XCTAssertLessThanOrEqual(reduced.duration, 0.12)
        XCTAssertEqual(reduced.startScale, 1, "with Reduce Motion the menu grew")
        XCTAssertFalse(reduced.movesMessage, "with Reduce Motion the message moved")

        let going = ChatMenuMotion.going(reduceMotion: false)
        XCTAssertEqual(going.duration, KQMotion.tap)
        XCTAssertEqual(going.startScale, 1)
        XCTAssertFalse(ChatMenuMotion.going(reduceMotion: true).movesMessage)
        XCTAssertLessThanOrEqual(ChatMenuMotion.going(reduceMotion: true).duration, 0.12)
    }

    // MARK: - Helpers

    /// The host and the card of a menu with `titles`; the menu shown before it goes. KHANDAQ (MSG-46): with the line of
    /// reactions, the line of the time left and what letting the message go does, when given.
    private func presentMenu(titles: [String], footer: ChatMessageMenuFooter?,
                             width: CGFloat = 390, reactionsLine: ChatMenuReactionsLine? = nil,
                             deletesIn: String? = nil, onDismiss: (() -> Void)? = nil) throws -> (UIView, UIView) {
        popup?.dismiss(animated: false)
        self.window?.isHidden = true
        let host = UIView(frame: CGRect(x: 0, y: 0, width: width, height: 844))
        let window = UIWindow(frame: host.frame)
        window.addSubview(host)
        window.isHidden = false
        self.window = window
        let actions = titles.map { title in
            ChatContextMenuAction(title: title, systemImageName: title == "Delete" ? "trash" : "doc.on.doc",
                                  destructive: title == "Delete") {}
        }
        let popup = ChatReactionPopup()
        popup.presentMenu(in: host, aroundRect: CGRect(x: 40, y: 300, width: 200, height: 60), currentEmoji: nil,
                          dark: false, actions: actions, footer: footer, reactionsLine: reactionsLine,
                          deletesIn: deletesIn, onPick: { _ in }, onDismiss: onDismiss)
        self.popup = popup
        host.layoutIfNeeded()
        let card = try XCTUnwrap(host.descendants.first { $0.accessibilityIdentifier == "chat.menu.card" }, "no card")
        card.layoutIfNeeded()
        return (host, card)
    }
}

/**
 KHANDAQ (inbox #186, 21.12.2026; design/DESIGN.md, "Under the menu only the message is clear"): what the dim of the menu
 of a message covers is blurred with it, all of the menu's view, by a Gaussian of 9.5 points with its edges clamped. The
 blur comes and goes with the dim, and it is of the log as it is now. Its pictures are ChatContextMenuSnapshotTest's.
 */
final class ChatMenuBlurTests: XCTestCase {
    private var window: UIWindow?
    private var popup: ChatReactionPopup?

    override func tearDown() {
        popup?.dismiss(animated: false)
        popup = nil
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The step from black to white in the middle of a screen comes out as the rise of a Gaussian of 9.5 points, alike
    /// at the top, in the middle and at the bottom, and both sides keep their colour to the edges of the screen. The
    /// dim and the menu over the screen are not in it.
    func testTheScreenUnderTheDimGoesThroughAGaussianWithItsEdgesClamped() throws {
        let host = screen()
        white(CGRect(x: 200, y: 0, width: 200, height: 800), in: host)
        openMenu(in: host)

        let blur = try XCTUnwrap(ChatMenuBlurTests.blur(in: host), "the screen is not blurred")
        XCTAssertEqual(blur.frame, host.bounds)
        XCTAssertTrue(host.subviews.suffix(2).first === blur, "the blur does not stand right under the dim")
        let picture = try XCTUnwrap(blur.blurred)
        XCTAssertTrue(blur.layer.contents as AnyObject === picture)
        XCTAssertEqual([picture.width, picture.height], [400, 800], "one pixel a point")
        for y in [0, 400, 799] {
            let line = ChatMenuBlurTests.line(of: picture, y: y)
            XCTAssertEqual([line.first, line.last], [0, 255], "an edge took another colour in row \(y)")
            let rise = ChatMenuBlurTests.rise(of: line)
            XCTAssertEqual(rise.at, 200, accuracy: 0.5, "row \(y)")
            XCTAssertEqual(rise.deviation, 9.5, accuracy: 0.1, "row \(y)")
        }
    }

    /// The radius comes from the screen as it is by steps, in the time and on the curve of the dim, and goes back with
    /// it; then nothing of the menu is left. A menu that goes without moving takes the blur with it at once.
    func testTheBlurComesAndGoesWithTheDim() throws {
        let host = screen()
        white(CGRect(x: 200, y: 0, width: 200, height: 800), in: host)
        openMenu(in: host)

        let reduced = UIAccessibilityIsReduceMotionEnabled()
        let blur = try XCTUnwrap(ChatMenuBlurTests.blur(in: host), "the screen is not blurred")
        let dim = try XCTUnwrap(host.subviews.last)
        XCTAssertEqual(blur.alpha, 1)
        XCTAssertEqual(dim.backgroundColor, UIColor.black.withAlphaComponent(0.28))
        let dims = (dim.layer.animationKeys() ?? []).compactMap { dim.layer.animation(forKey: $0) }
        XCTAssertFalse(dims.isEmpty, "the dim came at once")
        for animation in dims {
            XCTAssertEqual(animation.duration, ChatMenuMotion.appearing(reduceMotion: reduced).duration, accuracy: 0.001)
        }
        try assertTheRadiusGoes(through: [0, 3.46, 6.48, 9.49], showing: [0, 1, 1], of: blur,
                                over: ChatMenuMotion.appearing(reduceMotion: reduced).duration, on: [0.2, 0.8, 0.2, 1])

        popup?.dismiss(animated: true)
        XCTAssertEqual(blur.alpha, 0)
        XCTAssertEqual(dim.backgroundColor, UIColor.black.withAlphaComponent(0))
        try assertTheRadiusGoes(through: [9.49, 6.48, 3.46, 0], showing: [1, 1, 0], of: blur,
                                over: ChatMenuMotion.going(reduceMotion: reduced).duration, on: [0, 0, 0.58, 1])
        let gone = expectation(for: NSPredicate { _, _ in host.subviews.count == 1 }, evaluatedWith: nil)
        wait(for: [gone], timeout: 5)

        openMenu(in: host)
        XCTAssertNotNil(ChatMenuBlurTests.blur(in: host))
        popup?.dismiss(animated: false)
        XCTAssertEqual(host.subviews.count, 1, "the menu left something behind")
    }

    /// The log under the menu is the live log: once it scrolls, or something in it changes in its place, it is drawn
    /// again, without the dim and the menu over it; as the menu goes it is left as it was.
    func testTheBlurIsOfTheLogAsItIsNow() throws {
        let host = screen()
        let log = UIScrollView(frame: host.bounds)
        log.contentInsetAdjustmentBehavior = .never
        log.contentSize = CGSize(width: 400, height: 1600)
        let below = white(CGRect(x: 0, y: 400, width: 400, height: 1200), in: log)
        host.addSubview(log)
        openMenu(in: host)

        let blur = try XCTUnwrap(ChatMenuBlurTests.blur(in: host), "the screen is not blurred")
        func rise() throws -> (at: Double, deviation: Double) {
            return ChatMenuBlurTests.rise(of: ChatMenuBlurTests.column(of: try XCTUnwrap(blur.blurred), x: 200))
        }
        XCTAssertEqual(try rise().at, 400, accuracy: 0.5)

        log.contentOffset = CGPoint(x: 0, y: 150)
        waitForAnotherPicture(of: blur, "the log scrolled under a blur of it as it was")
        XCTAssertEqual(try rise().at, 250, accuracy: 0.5)
        XCTAssertEqual(try rise().deviation, 9.5, accuracy: 0.1, "the menu is in the picture under it")

        below.backgroundColor = .black
        waitForAnotherPicture(of: blur, "what changed in its place is not in the blur")
        XCTAssertEqual(ChatMenuBlurTests.column(of: try XCTUnwrap(blur.blurred), x: 200).max(), 0)

        popup?.dismiss(animated: true)
        let last = blur.blurred
        below.backgroundColor = .white
        RunLoop.current.run(until: Date().addingTimeInterval(AirMenuBlurView.drawnAgainAfter + 0.2))
        XCTAssertTrue(blur.blurred === last, "drawn again after the menu went")
    }

    /// The bar of reactions by itself leaves no message out of its dim: the screen is dimmed alone, as before.
    func testTheBarOfReactionsByItselfBlursNothing() {
        let host = screen()
        let popup = ChatReactionPopup()
        popup.present(in: host, aboveRect: CGRect(x: 40, y: 300, width: 200, height: 60), currentEmoji: nil, dark: false,
                      onPick: { _ in })
        self.popup = popup
        XCTAssertNil(ChatMenuBlurTests.blur(in: host))
        XCTAssertEqual(host.subviews.last?.backgroundColor, UIColor.black.withAlphaComponent(0.28))
    }

    // MARK: - Helpers

    /// The radii `radii` (their deviations) and the opacities `opacities`, one after another, `time` long on `curve`.
    private func assertTheRadiusGoes(through radii: [Double], showing opacities: [Double], of blur: AirMenuBlurView,
                                     over time: TimeInterval, on curve: [Float], line: UInt = #line) throws {
        let radius = try XCTUnwrap(blur.layer.animation(forKey: "radius") as? CAKeyframeAnimation, line: line)
        let shown = try XCTUnwrap(blur.layer.animation(forKey: "shown") as? CAKeyframeAnimation, line: line)
        XCTAssertEqual((shown.values ?? []).compactMap { ($0 as? NSNumber)?.doubleValue }, opacities, line: line)
        for animation in [radius, shown] {
            XCTAssertEqual(animation.duration, time, line: line)
            var (first, second) = ([Float](repeating: 0, count: 2), [Float](repeating: 0, count: 2))
            animation.timingFunction?.getControlPoint(at: 1, values: &first)
            animation.timingFunction?.getControlPoint(at: 2, values: &second)
            for (point, expected) in zip(first + second, curve) {
                XCTAssertEqual(point, expected, accuracy: 0.001, line: line)
            }
        }
        let pictures = (radius.values ?? []).map { $0 as! CGImage }
        XCTAssertEqual(pictures.count, radii.count, line: line)
        for (picture, expected) in zip(pictures, radii) {
            let rise = ChatMenuBlurTests.rise(of: ChatMenuBlurTests.line(of: picture, y: 400))
            XCTAssertEqual(rise.deviation, expected, accuracy: 0.1, line: line)
        }
    }

    /// Runs the main loop until `blur` draws the screen again, 5 seconds at most.
    private func waitForAnotherPicture(of blur: AirMenuBlurView, _ says: String, line: UInt = #line) {
        let before = blur.blurred
        let end = Date().addingTimeInterval(5)
        while blur.blurred === before, Date() < end {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertFalse(blur.blurred === before, says, line: line)
    }

    /// A black screen of 400 by 800 points.
    private func screen() -> UIView {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 400, height: 800))
        host.backgroundColor = .black
        let window = UIWindow(frame: host.frame)
        window.addSubview(host)
        window.isHidden = false
        self.window = window
        return host
    }

    @discardableResult
    private func white(_ frame: CGRect, in view: UIView) -> UIView {
        let part = UIView(frame: frame)
        part.backgroundColor = .white
        view.addSubview(part)
        return part
    }

    private func openMenu(in host: UIView) {
        let popup = ChatReactionPopup()
        let reply = ChatContextMenuAction(title: "Reply", systemImageName: "arrowshape.turn.up.left") {}
        popup.presentMenu(in: host, aroundRect: CGRect(x: 100, y: 300, width: 200, height: 60), currentEmoji: nil,
                          dark: false, actions: [reply], onPick: { _ in })
        self.popup = popup
    }

    private static func blur(in host: UIView) -> AirMenuBlurView? {
        return host.subviews.compactMap { $0 as? AirMenuBlurView }.first
    }

    /// How light the pixels of a row and of a column of `picture` are, 0 to 255: the red of each.
    private static func line(of picture: CGImage, y: Int) -> [Int] {
        let pixels = ChatWallpaperPhotos.pixels(picture)
        return (0..<picture.width).map { KQDerive.channels(pixels[y * picture.width + $0]).red }
    }

    private static func column(of picture: CGImage, x: Int) -> [Int] {
        let pixels = ChatWallpaperPhotos.pixels(picture)
        return (0..<picture.height).map { KQDerive.channels(pixels[$0 * picture.width + x]).red }
    }

    /// Where `line` turns from dark to light, and the deviation of its turn, 0 for a step: a step through a Gaussian
    /// rises as the Gaussian does.
    private static func rise(of line: [Int]) -> (at: Double, deviation: Double) {
        let steps = (1..<line.count).map { (at: Double($0), by: Double(line[$0] - line[$0 - 1])) }
        let whole = steps.reduce(0) { $0 + $1.by }
        guard whole != 0 else {
            return (0, 0)
        }
        let at = steps.reduce(0) { $0 + $1.at * $1.by } / whole
        let variance = steps.reduce(0) { $0 + ($1.at - at) * ($1.at - at) * $1.by } / whole
        return (at, max(0, variance).squareRoot())
    }
}

/**
 KHANDAQ (wave 1, 30.11.2026): when a read receipt and a delivery receipt came, kept by objcTox for the footer of the
 menu. A receipt that moves the friend's watermark gives every message it covered its moment, the first that did; a
 message read before these moments were kept has none; a delivery keeps its first moment; removing the chat forgets
 them. The chats submanager of objcTox, on a Realm of the test's own, with a stand-in for Tox.
 */
final class ReceiptMomentsTests: XCTestCase {
    private static let keys = ["KQSeenMoments", "KQDeliveredMoments"]
    private let friendKey = String(repeating: "B7", count: 32)
    private var stored: [String: Any] = [:]
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chat: OCTChat?
    private var friend: OCTFriend?
    /// The submanager as the app sees it, and as toxcore hands it the receipts.
    private var chats: OCTSubmanagerChats?
    private var receiver: OCTSubmanagerChatsImpl?
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        for key in ReceiptMomentsTests.keys {
            stored[key] = UserDefaults.standard.object(forKey: key)
        }
        do {
            try makeProfile()
        }
        catch {
            XCTFail("no profile: \(error)")
        }
    }

    override func tearDown() {
        chats = nil
        receiver = nil
        kept = []
        chat = nil
        friend = nil
        realmManager = nil
        for key in ReceiptMomentsTests.keys {
            UserDefaults.standard.set(stored[key], forKey: key)
        }
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testAReceiptGivesEveryMessageItCoveredTheMomentItCame() throws {
        let first = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let second = try storeOwnText(hash: hash(2), sentAt: 2_000)
        let third = try storeOwnText(hash: hash(3), sentAt: 3_000)
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: first), "a message nobody read has a read time")

        let before = Date()
        try seen(hash(2))
        let after = Date()
        let firstRead = try XCTUnwrap(try chatsImpl().seenDate(ofMessage: first))
        XCTAssertTrue(firstRead >= before.addingTimeInterval(-1) && firstRead <= after.addingTimeInterval(1))
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: second), firstRead)
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: third), "a message after the receipt took its time")

        Thread.sleep(forTimeInterval: 1.1)
        try seen(hash(3))
        let thirdRead = try XCTUnwrap(try chatsImpl().seenDate(ofMessage: third))
        XCTAssertGreaterThan(thirdRead, firstRead)
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: first), firstRead, "a later receipt moved an earlier read time")
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: second), firstRead, "a later receipt moved an earlier read time")
    }

    /// The friend had read up to the second message before this device kept the moments: those say read, no time.
    func testAMessageReadBeforeTheMomentsWereKeptHasNoTime() throws {
        let first = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let second = try storeOwnText(hash: hash(2), sentAt: 2_000)
        let third = try storeOwnText(hash: hash(3), sentAt: 3_000)
        try write { try XCTUnwrap(self.friend).seenWatermark = 2_000 }
        XCTAssertTrue(try XCTUnwrap(friend).hasSeenOutgoingMessage(second))

        try seen(hash(3))

        XCTAssertNil(try chatsImpl().seenDate(ofMessage: first))
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: second))
        XCTAssertNotNil(try chatsImpl().seenDate(ofMessage: third))
    }

    func testADeliveryKeepsItsFirstMoment() throws {
        let waiting = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let old = try storeOwnText(hash: hash(2), sentAt: 900, delivered: true)
        XCTAssertNil(try chatsImpl().deliveredDate(ofMessage: waiting))

        try delivered(hash(1))
        let firstMoment = try XCTUnwrap(try chatsImpl().deliveredDate(ofMessage: waiting))
        XCTAssertEqual(waiting.messageText?.isDelivered, true)
        Thread.sleep(forTimeInterval: 1.1)
        try delivered(hash(1))
        try delivered(hash(2))

        XCTAssertEqual(try chatsImpl().deliveredDate(ofMessage: waiting), firstMoment, "a second receipt moved the delivery")
        XCTAssertNil(try chatsImpl().deliveredDate(ofMessage: old), "a message delivered before took the time of a new receipt")
    }

    func testRemovingTheChatForgetsItsMoments() throws {
        let message = try storeOwnText(hash: hash(1), sentAt: 1_000)
        try seen(hash(1))
        try delivered(hash(1))
        let chatId = try XCTUnwrap(chat?.uniqueIdentifier)
        XCTAssertNotNil(try chatsImpl().seenDate(ofMessage: message))

        try chatsImpl().removeAllMessages(in: try XCTUnwrap(chat), removeChat: true)

        for key in ReceiptMomentsTests.keys {
            XCTAssertNil(UserDefaults.standard.dictionary(forKey: key)?[chatId], "\(key) kept the moments of a removed chat")
        }
    }

    // MARK: - Helpers

    private func hash(_ index: Int) -> String {
        return String(format: "%064X", index)
    }

    private func chatsImpl() throws -> OCTSubmanagerChats {
        return try XCTUnwrap(chats)
    }

    /// The friend's read receipt anchored on our text with `hash`, as toxcore hands it.
    private func seen(_ hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendSeenWithAnchorType: 1, anchorHex: hash, seenTime: 0, friendNumber: 5)
    }

    /// The friend's delivery receipt of our text with `hash` (msgV3), as toxcore hands it.
    private func delivered(_ hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendHighLevelACK: "", friendNumber: 5, msgv3HashHex: hash, sendTimestamp: 0)
    }

    private func write(_ body: () throws -> Void) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        try body()
        try realm.commitWriteTransaction()
    }

    private func storeOwnText(hash: String, sentAt: TimeInterval, delivered: Bool = false) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let message = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: try XCTUnwrap(chat), sender: nil,
                                                            messageId: 1, msgv3HashHex: hash, sentPush: false, tssent: 0,
                                                            tsrcvd: 0))
        try write {
            message.dateInterval = sentAt
            message.sortTimestamp = sentAt
            message.messageText?.isDelivered = delivered
        }
        return message
    }

    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("receipt-moments-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.friend = friend
        self.realmManager = realmManager

        let tox = MomentsTox(friendKey: friendKey)
        let dataSource = MomentsDataSource(tox: tox, realmManager: realmManager)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, chats]
        self.chats = try XCTUnwrap(chats as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl is no chats submanager")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        self.receiver = unsafeBitCast(chats, to: OCTSubmanagerChatsImpl.self)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test.
private final class MomentsTox: NSObject {
    private let friendKey: String

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == 5 ? friendKey : nil
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it takes a receipt or removes a chat.
private final class MomentsDataSource: NSObject {
    private let tox: MomentsTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: MomentsTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

private extension UIView {
    /// Every view under this one, hidden ones included.
    var descendants: [UIView] {
        return subviews + subviews.flatMap { $0.descendants }
    }
}

/**
 KHANDAQ (X-1, docs/MESSAGE-MENU.md section 6): every case of tools/message-menu/message_menu_vectors.json iOS has, against
 its own models: the menu of a message (ChatMessageMenu), the line under it (ChatMessageMenuFooter), the attach menu of
 a phone (ChatAttachMenu) and the menu of a chat's row (ChatRowMenu), the facts of each case mapped to iOS's.
 */
final class MessageMenuVectorsTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUpWithError() throws {
        try super.setUpWithError()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        vectors = try AppearanceCascadeTests.json("tools/message-menu/message_menu_vectors.json")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    private func cases(_ kind: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(vectors["cases"] as? [String: Any])
        return try XCTUnwrap(all[kind] as? [[String: Any]], "no \(kind) cases")
    }

    func testEveryMenuCaseGivesItsItems() throws {
        let cases = try self.cases("menu")
        XCTAssertGreaterThanOrEqual(cases.count, 36)
        // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 6): the items `pending` names for iOS, which it
        // does not offer yet by a decision of section 7, are left out of what each case expects, and nothing else.
        let pending = try XCTUnwrap(vectors["pending"] as? [String: [String]], "the vectors have no pending")
        let notYet = Set(pending["ios"] ?? [])
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let facts = try XCTUnwrap(vector["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            let flag = { (key: String) -> Bool in facts[key] as? Bool ?? false }
            let chat = facts["chat"] as? String ?? "person"
            let kind = facts["kind"] as? String ?? "text"
            let ours = chat == "saved" || flag("ours")
            let words = flag("words")
            let here = kind == "text" || flag("here")

            var menu = ChatMessageMenuFacts()
            menu.canReply = facts["canWrite"] as? Bool ?? true
            menu.canEdit = ours && flag("editable")
            menu.isPinned = flag("pinned")
            if words {
                menu.copied = .text("Salam https://khandaq.org")
            }
            else if kind == "photo" && here {
                menu.copied = .photo(path: "/tmp/photo.jpg")
            }
            menu.link = words && flag("link") ? "https://khandaq.org" : nil
            menu.canTranslate = flag("translates")
            menu.canReport = chat == "group" && !ours
            menu.isFile = kind == "photo" || kind == "file"
            menu.isHere = here
            // KHANDAQ (17.12.2026, version 3): a photo, or a file the chat draws as a picture (a video: "picture").
            menu.isPicture = kind == "photo" || (kind == "file" && flag("picture"))
            menu.inSavedMessages = chat == "saved"
            if kind == "album" {
                let album = facts["album"] as? [String: Bool] ?? [:]
                // The album's own items come from its cells: Send again and Cancel sending only from ours.
                menu.album = ChatMessageMenuAlbum(caption: words ? "Trip" : nil,
                                                  canSave: album["savable"] ?? false,
                                                  canDownload: album["waiting"] ?? false,
                                                  canShowAll: false,
                                                  canSendAgain: ours && (album["failed"] ?? false),
                                                  isHere: here,
                                                  canCancelSending: ours && (album["going"] ?? false))
            }
            let expected = try XCTUnwrap(expect["items"] as? [String], name).filter { !notYet.contains($0) }
            XCTAssertEqual(ChatMessageMenu.items(for: menu).map { MessageMenuVectorsTests.key(of: $0) }, expected, name)
            XCTAssertEqual(expect["reactions"] as? Bool, true, name)
        }
    }

    func testEveryFooterCaseGivesItsLine() throws {
        let cases = try self.cases("footer")
        XCTAssertGreaterThanOrEqual(cases.count, 23)
        let words = try XCTUnwrap(vectors["footerWords"] as? [String: String])
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let facts = try XCTUnwrap(vector["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            let chat = facts["chat"] as? String ?? "person"
            let zone = try XCTUnwrap(facts["zone"] as? Int, name)
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: zone * 60), name)
            let moment = { (key: String) -> Date? in
                let ms = (facts[key] as? NSNumber)?.int64Value ?? 0
                return ms > 0 ? Date(timeIntervalSince1970: TimeInterval(ms) / 1000) : nil
            }
            let now = try XCTUnwrap(moment("nowMs"), name)
            let status = try XCTUnwrap(MessageMenuVectorsTests.status(of: facts["mark"] as? String ?? "none"), name)
            let shown = ChatMessageMenuFooter.isShown(ours: facts["ours"] as? Bool ?? false, inGroup: chat == "group",
                                                      inSavedMessages: chat == "saved")
            let line = shown ? ChatMessageMenuFooter.line(status: status, seenAt: moment("readAtMs"),
                                                          deliveredAt: moment("deliveredAtMs"), now: now,
                                                          calendar: calendar) : nil
            XCTAssertEqual(line.map { MessageMenuVectorsTests.state(of: $0) } ?? "none", expect["state"] as? String, name)
            XCTAssertEqual(line.map { MessageMenuVectorsTests.mark(of: $0.status) }, expect["mark"] as? String, name)
            XCTAssertEqual(line?.words.rawValue, expect["words"] as? String, name)
            XCTAssertEqual(line?.day?.rawValue, expect["day"] as? String, name)
            let local = DateFormatter()
            local.locale = Locale(identifier: "en_US_POSIX")
            local.timeZone = calendar.timeZone
            local.dateFormat = "yyyy-MM-dd HH:mm"
            XCTAssertEqual(line?.at.map { local.string(from: $0) }, expect["local"] as? String, name)

            // The English words of the line are the vectors' (section 3.5), the time and the day as the language
            // writes them.
            guard let line = line, let template = words[line.words.rawValue] else {
                continue
            }
            let english = Locale(identifier: "en_GB")
            let time = line.at.map { at -> String in
                let formatter = DateFormatter()
                formatter.locale = english
                formatter.timeZone = calendar.timeZone
                formatter.setLocalizedDateFormatFromTemplate("jmm")
                return formatter.string(from: at)
            } ?? ""
            let day = line.at.map { at -> String in
                let formatter = DateFormatter()
                formatter.locale = english
                formatter.timeZone = calendar.timeZone
                formatter.setLocalizedDateFormatFromTemplate(line.day == .otherYear ? "yMMMd" : "dMMM")
                return formatter.string(from: at)
            } ?? ""
            let filled = template.contains("%2")
                ? template.replacingOccurrences(of: "%1", with: day).replacingOccurrences(of: "%2", with: time)
                : template.replacingOccurrences(of: "%1", with: time)
            XCTAssertEqual(ChatMessageMenuFooter.text(of: line, calendar: calendar, locale: english), filled, name)
        }
    }

    func testEveryAttachCaseOfAPhoneGivesItsItems() throws {
        var seen = 0
        for vector in try cases("attach") {
            let name = vector["name"] as? String ?? "?"
            let facts = try XCTUnwrap(vector["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            // iOS is a phone whose camera takes a photo and a video: the cases of a computer and of Android's camera
            // are the others'.
            guard facts["device"] as? String == "phone", !(facts["cameraOneKind"] as? Bool ?? false) else {
                continue
            }
            seen += 1
            let items = ChatAttachMenu.items(camera: facts["camera"] as? Bool ?? false,
                                             location: facts["location"] as? Bool ?? false)
            XCTAssertEqual(items.map { $0.rawValue }, expect["items"] as? [String], name)
            XCTAssertEqual(ChatAttachMenu.showsGroupLimit(inGroup: facts["chat"] as? String == "group"),
                           expect["groupLimit"] as? Bool, name)
        }
        XCTAssertEqual(seen, 4)
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6, version 5): every reactions case: the rows of Who reacted with when
    /// each was given (ChatReactionsFormat.whoReacted, AirReactionTimes) and the line of the menu (AirReactionLine), an
    /// album's reactions those of all its rows and its caption, as its chips merge them (MediaAlbum.mergedChips).
    func testEveryReactionsCaseListsAndLinesAsTheReferenceSays() throws {
        let pending = try XCTUnwrap(vectors["reactionsPending"] as? [String], "the vectors have no reactionsPending")
        XCTAssertFalse(pending.contains("ios"), "the vectors take iOS for one without the line")
        let cases = try self.cases("reactions")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        let isYou = { (actor: String) in actor == ChatReactionsFormat.ownActor }
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let facts = try XCTUnwrap(vector["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            let rows = try XCTUnwrap(facts["rows"] as? [Any], name).map { row -> String? in
                (try? JSONSerialization.data(withJSONObject: row)).flatMap { String(data: $0, encoding: .utf8) }
            }
            let chips: [AirReactionChip]
            if facts["kind"] as? String == "album" {
                chips = MediaAlbum.mergedChips(rows)
            }
            else {
                XCTAssertEqual(rows.count, 1, name)
                chips = ChatReactionsFormat.chips(from: rows.first ?? nil)
            }
            let line = AirReactionLine.menuLine(chips, inGroup: facts["chat"] as? String == "group",
                                                privateMessage: facts["privateMessage"] as? Bool ?? false, isYou: isYou)
            let listed = try XCTUnwrap(expect["rows"] as? [[Any]], name)
            guard let expected = expect["line"] as? [String: Any] else {
                XCTAssertNil(line, name)
                XCTAssertTrue(listed.isEmpty, name)
                continue
            }
            let nowSec = try XCTUnwrap((facts["nowSec"] as? NSNumber)?.int64Value, name)
            let times = AirReactionTimes(rows)
            let people = ChatReactionsFormat.whoReacted(chips, times: times, nowSec: nowSec, isYou: isYou)
            XCTAssertEqual(people.map { $0.actor }, listed.map { $0[0] as? String ?? "?" }, name)
            XCTAssertEqual(people.map { $0.emoji }, listed.map { $0[1] as? String ?? "?" }, name)
            XCTAssertEqual(people.map { $0.at }, listed.map { ($0[2] as? NSNumber)?.int64Value ?? -1 }, name)
            let made = try XCTUnwrap(line, name)
            XCTAssertEqual(made.count, (expected["count"] as? NSNumber)?.intValue, name)
            XCTAssertEqual(made.count, people.count, name)
            XCTAssertEqual(made.emoji, expected["emoji"] as? [String] ?? [], name)
            XCTAssertEqual(made.faces, expected["faces"] as? [String] ?? [], name)
        }
    }

    func testEveryRowCaseGivesItsItems() throws {
        let cases = try self.cases("row")
        XCTAssertGreaterThanOrEqual(cases.count, 11)
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let facts = try XCTUnwrap(vector["facts"] as? [String: Any], name)
            let kind = try XCTUnwrap(ChatRowMenuFacts.Kind(rawValue: facts["kind"] as? String ?? ""), name)
            var row = ChatRowMenuFacts(kind: kind)
            row.pinned = facts["pinned"] as? Bool ?? false
            row.favorite = facts["favorite"] as? Bool ?? false
            row.joined = facts["joined"] as? Bool ?? true
            row.renames = facts["renames"] as? Bool ?? false
            row.sharesKey = facts["sharesKey"] as? Bool ?? false
            XCTAssertEqual(ChatRowMenu.items(for: row).map { $0.rawValue }, vector["expect"] as? [String], name)
        }
    }

    /// The key of an item in the vectors; Show all stands for Download all, where a client holds files of Khandaq
    /// Community until their tap.
    private static func key(of item: ChatMessageMenuItem) -> String {
        switch item {
            case .reply: return "reply"
            case .edit: return "edit"
            case .pin: return "pin"
            case .unpin: return "unpin"
            case .copyText: return "copyText"
            case .copyLink: return "copyLink"
            case .copyPhoto: return "copyPhoto"
            case .translate: return "translate"
            case .forward: return "forward"
            case .saveToSaved: return "saveToSaved"
            case .saveToPhone: return "saveToPhone"
            case .delete: return "delete"
            case .report: return "report"
            case .select: return "select"
            case .copyCaption: return "copyCaption"
            case .saveAll: return "saveAll"
            case .downloadAll, .showAll: return "downloadAll"
            case .sendAgain: return "sendAgain"
            case .cancelSending: return "cancelSending"
        }
    }

    private static func status(of mark: String) -> AirEntryStatus? {
        let marks: [String: AirEntryStatus] = ["none": .none, "transit": .transit, "sending": .sending, "sent": .sent,
                                               "delivered": .delivered, "seen": .seen, "failed": .failed]
        return marks[mark]
    }

    private static func mark(of status: AirEntryStatus) -> String {
        switch status {
            case .none: return "none"
            case .transit: return "transit"
            case .sending: return "sending"
            case .sent: return "sent"
            case .delivered: return "delivered"
            case .seen: return "seen"
            case .failed: return "failed"
        }
    }

    private static func state(of line: ChatMessageMenuFooter.Line) -> String {
        switch line.words {
            case .sending: return "sending"
            case .sent: return "sent"
            case .delivered, .deliveredToday, .deliveredYesterday, .deliveredOn: return "delivered"
            case .read, .readToday, .readYesterday, .readOn: return "read"
        }
    }
}
