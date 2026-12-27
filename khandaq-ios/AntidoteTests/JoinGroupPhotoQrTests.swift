// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreImage
import XCTest
@testable import Antidote

/// The first view under `root`, itself included, with the accessibility identifier.
private func find(_ identifier: String, in root: UIView) -> UIView? {
    if root.accessibilityIdentifier == identifier {
        return root
    }
    for subview in root.subviews {
        if let found = find(identifier, in: subview) {
            return found
        }
    }
    return nil
}

/// The words a view shows, its own and those of the labels under it.
private func texts(in root: UIView) -> [String] {
    let own = (root as? UILabel)?.text.map { [$0] } ?? []
    return own + root.subviews.flatMap { texts(in: $0) }
}

/// A QR code that says `text`, ten points a module, on a white ground, as a photo of one is.
private func qrPhoto(saying text: String) throws -> UIImage {
    let filter = try XCTUnwrap(CIFilter(name: "CIQRCodeGenerator"))
    filter.setValue(Data(text.utf8), forKey: "inputMessage")
    filter.setValue("M", forKey: "inputCorrectionLevel")
    let code = try XCTUnwrap(filter.outputImage).transformed(by: CGAffineTransform(scaleX: 10, y: 10))
    let framed = code.composited(over: CIImage(color: CIColor(red: 1, green: 1, blue: 1))
        .cropped(to: code.extent.insetBy(dx: -40, dy: -40)))
    let picture = try XCTUnwrap(CIContext().createCGImage(framed, from: framed.extent))
    return UIImage(cgImage: picture)
}

/// KHANDAQ (redesign v2, C02; Android 174ff36d5): Join a group reads the code of a group from a photo too, beside Scan
/// QR as New contact has it: the codes read as New contact reads them (AirQrCodes, parity CNT-03), and what they give
/// taken as the camera's codes are (a group's link as its key); a photo with no code says the words of a key that is
/// none.
final class JoinGroupPhotoQrTests: XCTestCase {
    private let key = String(repeating: "A1B2C3D4", count: 8)
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testQrFromAPhotoStandsBesideScan() throws {
        let screen = try show(AirJoinGroupController())
        let scan = try XCTUnwrap(find("air.joinGroup.scan", in: screen.view) as? AirButton)
        let photo = try XCTUnwrap(find("air.joinGroup.photo", in: screen.view) as? AirButton, "no QR from a photo")
        XCTAssertFalse(photo.isHidden, "the simulator has a photo library")
        XCTAssertTrue(texts(in: photo).contains(String(localized: "air_nc_scan_photo")))
        let row = try XCTUnwrap(photo.superview as? UIStackView)
        XCTAssertTrue(scan.superview === row, "QR from a photo stands in Scan QR's row, as in New contact")
        XCTAssertEqual(row.arrangedSubviews.first, scan)
        XCTAssertEqual(row.axis, .horizontal)
    }

    func testAPhotoOfTheGroupsLinkPutsItsKeyInTheField() throws {
        let screen = try show(AirJoinGroupController())
        let field = try XCTUnwrap(find("air.joinGroup.key", in: screen.view) as? UITextView)
        let join = try XCTUnwrap(find("air.joinGroup.join", in: screen.view) as? AirButton)
        XCTAssertFalse(join.isEnabled)

        screen.takeQrPhoto(try qrPhoto(saying: "khandaq:group:" + key))
        XCTAssertEqual(field.text, AirKeyFormat.lines(key), "the group's link reads as its key")
        XCTAssertTrue(join.isEnabled, "a key from a photo is a key to join with")
        XCTAssertNil(find("air.toast", in: screen.view))
    }

    func testAPhotoOfABareKeyIsTakenAsTheScannerTakesIt() throws {
        let screen = try show(AirJoinGroupController())
        let field = try XCTUnwrap(find("air.joinGroup.key", in: screen.view) as? UITextView)
        screen.takeQrPhoto(try qrPhoto(saying: key))
        XCTAssertEqual(field.text, AirKeyFormat.lines(key))
    }

    func testAPhotoWithNoCodeSaysItHoldsNoKey() throws {
        let screen = try show(AirJoinGroupController())
        let field = try XCTUnwrap(find("air.joinGroup.key", in: screen.view) as? UITextView)
        let blank = UIGraphicsImageRenderer(size: CGSize(width: 200, height: 200)).image { context in
            KQColor.fixedWhite.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 200, height: 200))
        }
        screen.takeQrPhoto(blank)
        let toast = try XCTUnwrap(find("air.toast", in: screen.view), "a photo with no code says nothing")
        XCTAssertTrue(texts(in: toast).contains(String(localized: "air_join_key_not_key")))
        XCTAssertEqual(field.text, "", "the field keeps what it had")
    }

    private func show(_ screen: AirJoinGroupController) throws -> AirJoinGroupController {
        let navigation = UINavigationController(rootViewController: screen)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = navigation
        window.isHidden = false
        self.window = window
        screen.loadViewIfNeeded()
        screen.view.layoutIfNeeded()
        return screen
    }
}
