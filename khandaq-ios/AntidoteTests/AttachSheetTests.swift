// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C04, the kit's attachments; Android AttachSheet): the menu of the paperclip as the kit's sheet from
 below: on the surface at the bottom of the screen with the phone's sheet radius on its top corners over the scrim, its
 grip, "Attachments" with the close at its end, a group's limit under the title and over the items, the items of
 ChatAttachMenu as round plates of the tint with the glyph in the action colour and the word under it, all in one row
 (two a row at the accessibility text sizes); the close and a tap beside the sheet put it away, an item does what it
 says once the sheet went.
 */
final class AttachSheetTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheSheetStandsAtTheBottomWithItsTitleAndItsCloseAsTheKits() throws {
        let sheet = try menu(camera: true, note: "A group takes files up to 200 MB")
        sheet.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        sheet.view.layoutIfNeeded()

        XCTAssertEqual(sheet.view.subviews.first?.backgroundColor, KQColor.scrim, "no scrim under the sheet")
        XCTAssertEqual(sheet.sheet.backgroundColor, KQColor.surface)
        XCTAssertEqual(sheet.sheet.layer.cornerRadius, KQRadius.sheetPhone)
        XCTAssertEqual(sheet.sheet.layer.maskedCorners, [.layerMinXMinYCorner, .layerMaxXMinYCorner], "not the top corners")
        XCTAssertEqual(sheet.sheet.frame.maxY, 844, accuracy: 0.5, "the sheet does not stand at the bottom")
        XCTAssertEqual(sheet.sheet.frame.width, 390, accuracy: 0.5)

        let title = try XCTUnwrap(view(in: sheet.view, "air.attach.title") as? UILabel)
        XCTAssertEqual(title.text, String(localized: "attachments_title"))
        XCTAssertNotEqual(title.accessibilityTraits & UIAccessibilityTraitHeader, 0)
        let close = try XCTUnwrap(view(in: sheet.view, "air.attach.close") as? AirIconButton)
        XCTAssertEqual(close.accessibilityLabel, String(localized: "alert_cancel"))
        XCTAssertGreaterThanOrEqual(close.bounds.width, KQSize.targetIos)
        XCTAssertGreaterThanOrEqual(close.bounds.height, KQSize.targetIos)

        let note = try XCTUnwrap(view(in: sheet.view, "air.attach.note"))
        let items = ["air.attach.gallery", "air.attach.camera", "air.attach.file", "air.attach.location"]
            .compactMap { view(in: sheet.view, $0) as? UIButton }
        XCTAssertEqual(items.count, 4)
        let frames = items.map { $0.convert($0.bounds, to: sheet.view) }
        XCTAssertGreaterThan(note.convert(note.bounds, to: sheet.view).minY, title.convert(title.bounds, to: sheet.view).maxY - 0.5,
                             "the limit does not stand under the title")
        XCTAssertLessThan(note.convert(note.bounds, to: sheet.view).maxY, frames[0].minY + 0.5, "the limit does not stand over the items")
        XCTAssertEqual(Set(frames.map { $0.minY.rounded() }).count, 1, "the four items are not one row")
        XCTAssertEqual(frames.map { $0.minX }, frames.map { $0.minX }.sorted(), "the items are out of their order")
        for frame in frames {
            XCTAssertEqual(frame.width, frames[0].width, accuracy: 0.5, "the items are not of one width")
            XCTAssertGreaterThanOrEqual(frame.height, KQSize.targetIos)
        }
    }

    func testAnItemIsARoundPlateOfTheTintWithTheGlyphInTheActionColourAndItsWord() throws {
        let sheet = try menu(camera: false, note: nil)
        sheet.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        sheet.view.layoutIfNeeded()
        let gallery = try XCTUnwrap(view(in: sheet.view, "air.attach.gallery") as? UIButton)
        let plate = try XCTUnwrap(views(in: gallery).first { $0.backgroundColor == KQColor.selected }, "no plate of the tint")
        XCTAssertEqual(plate.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(plate.layer.cornerRadius, KQSize.targetIos / 2, "the plate is not round")
        let glyph = try XCTUnwrap(views(in: plate).compactMap { $0 as? UIImageView }.first)
        XCTAssertEqual(glyph.tintColor, KQColor.accent)
        XCTAssertNotNil(glyph.image)
        let word = try XCTUnwrap(views(in: gallery).compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(word.text, String(localized: "attach_gallery"))
        XCTAssertGreaterThan(word.convert(word.bounds, to: gallery).minY, plate.convert(plate.bounds, to: gallery).maxY - 0.5,
                             "the word is not under the plate")
        XCTAssertEqual(gallery.accessibilityLabel, String(localized: "attach_gallery"))
        XCTAssertNil(view(in: sheet.view, "air.attach.note"), "a chat with a person says a group's limit")
    }

    func testTheItemsStandTwoARowAtTheAccessibilitySizes() {
        XCTAssertEqual(AttachmentMenuController.itemsPerRow(count: 4, accessibilitySizes: false), 4)
        XCTAssertEqual(AttachmentMenuController.itemsPerRow(count: 3, accessibilitySizes: false), 3)
        XCTAssertEqual(AttachmentMenuController.itemsPerRow(count: 4, accessibilitySizes: true), 2)
        XCTAssertEqual(AttachmentMenuController.itemsPerRow(count: 1, accessibilitySizes: true), 1)
        XCTAssertEqual(AttachmentMenuController.itemsPerRow(count: 0, accessibilitySizes: false), 1)
    }

    func testTheCloseAndAnItemPutTheSheetAwayAndTheItemThenDoesWhatItSays() throws {
        var done: [ChatAttachMenu.Item] = []
        let items = AttachmentMenuController.items(for: ChatAttachMenu.items(camera: false, location: true)) { done.append($0) }
        let host = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = host
        window.isHidden = false
        self.window = window

        let first = AttachmentMenuController(theme: try theme(), items: items, sourceView: UIView())
        host.present(first, animated: false, completion: nil)
        let close = try XCTUnwrap(view(in: first.view, "air.attach.close") as? UIControl)
        close.sendActions(for: .touchUpInside)
        wait(until: { host.presentedViewController == nil }, "the close left the sheet")
        XCTAssertTrue(done.isEmpty)

        let second = AttachmentMenuController(theme: try theme(), items: items, sourceView: UIView())
        host.present(second, animated: false, completion: nil)
        let file = try XCTUnwrap(view(in: second.view, "air.attach.file") as? UIControl)
        file.sendActions(for: .touchUpInside)
        wait(until: { host.presentedViewController == nil && !done.isEmpty }, "File did nothing")
        XCTAssertEqual(done, [.file])
    }

    // MARK: - Helpers

    private func menu(camera: Bool, note: String?) throws -> AttachmentMenuController {
        let items = AttachmentMenuController.items(for: ChatAttachMenu.items(camera: camera, location: true)) { _ in }
        let menu = AttachmentMenuController(theme: try theme(), items: items, note: note, sourceView: UIView())
        menu.loadViewIfNeeded()
        return menu
    }

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func wait(until done: @escaping () -> Bool, _ message: String) {
        let deadline = Date().addingTimeInterval(5)
        while !done() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(done(), message)
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }
}
