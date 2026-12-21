// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import MapKit

class ChatBaseTextCell: ChatMovableDateCell {
    private static let mapSnapshotCache = NSCache<NSString, UIImage>()

    /// KHANDAQ (TestFlight 143031): the unit tests ask MapKit for no map. Its map comes from the network or from
    /// MapKit's cache on the machine, when it comes at all, and lands whenever it lands: a snapshot of a place showed
    /// the map in one run and the glyph of the map still being made in the next, and a map made for one test stood in
    /// for the glyph in the next test that showed the place. A test that wants a map puts it in place itself
    /// (applyLocationMapSnapshot). The UI tests run the app as it is.
    static let makesMapSnapshots = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil

    var bubbleView: BubbleView!
    /// KHANDAQ (location row): the place this cell shows the map of, nil on any other row.
    private var shownLocationKey: NSString?

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let textModel = model as? ChatBaseTextCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }

        canBeCopied = true
        canBeReacted = true
        // KHANDAQ (#208): only own outgoing text messages expose "Изменить"
        canBeEdited = textModel.canEdit
        bubbleView.onLocationTap = nil
        bubbleView.onReplyQuoteTap = nil
        bubbleView.setLocationMapImage(nil)
        shownLocationKey = nil
        bubbleView.bindReplyQuote(textModel.replyMeta, theme: theme, inGroup: textModel.inGroup)
        bubbleView.onReplyQuoteTap = textModel.onReplyQuoteTap
        // KHANDAQ (#192): reaction chips. KHANDAQ (21.12.2026): a tap on a chip toggles ours with its emoji (the
        // delegate), as on Android; it opened the bar of quick reactions.
        bubbleView.bindReactions(textModel.reactionChips)
        bubbleView.onReactionTap = { [weak self] emoji in
            guard let cell = self else { return }
            cell.delegate?.chatMovableDateCellReactionTapped(cell, emoji: emoji)
        }

        if textModel.hasLocation,
           let latitude = textModel.locationLatitude,
           let longitude = textModel.locationLongitude {
            bubbleView.onLocationTap = { [weak self] in
                self?.openLocationInMaps(latitude: latitude, longitude: longitude)
            }
            loadLocationMapSnapshot(latitude: latitude, longitude: longitude)
        }
        showMessage(textModel, theme: theme)
    }

    /// Shows the words of the message, and what else the subclass puts in the bubble, once the quote, the reactions and
    /// the map are in place.
    func showMessage(_ model: ChatBaseTextCellModel, theme: Theme) {
        bubbleView.text = model.message
    }

    /// The key a place's map snapshot is cached and matched under.
    static func mapSnapshotKey(latitude: Double, longitude: Double) -> NSString {
        return NSString(string: String(format: "%.5f,%.5f", latitude, longitude))
    }

    /// KHANDAQ (location row): the snapshot comes late, and by then the table may have given this cell
    /// another row, so it goes on only while the cell still shows the place it was made for. Without
    /// the check one row's map was drawn on the next row of the log (TestFlight 1.4.33 (142993)).
    func applyLocationMapSnapshot(_ image: UIImage, forKey key: NSString) {
        guard shownLocationKey == key else {
            return
        }
        bubbleView.setLocationMapImage(image)
    }

    fileprivate func loadLocationMapSnapshot(latitude: Double, longitude: Double) {
        let cacheKey = ChatBaseTextCell.mapSnapshotKey(latitude: latitude, longitude: longitude)
        shownLocationKey = cacheKey

        if let cachedImage = ChatBaseTextCell.cachedMapSnapshot(latitude: latitude, longitude: longitude) {
            bubbleView.setLocationMapImage(cachedImage)
            return
        }

        // The row is measured now, before the snapshot exists: the tile takes the map's place from the
        // start and the snapshot only fills it in.
        bubbleView.showLocationMapPlaceholder()

        ChatBaseTextCell.makeMapSnapshot(latitude: latitude, longitude: longitude) { [weak self] image in
            self?.applyLocationMapSnapshot(image, forKey: cacheKey)
        }
    }

    /// The size of a place's map snapshot, in points.
    static let mapSnapshotSize = CGSize(width: 260, height: 120)

    /// KHANDAQ (task 18, I9): another space opens: the maps of the places its messages showed go.
    static func forgetMapSnapshots() {
        mapSnapshotCache.removeAllObjects()
    }

    /// KHANDAQ (inbox #28, 28.11): the map of a place made before, by a row of a conversation or by the preview of a
    /// chat, which show one place by one snapshot.
    static func cachedMapSnapshot(latitude: Double, longitude: Double) -> UIImage? {
        return mapSnapshotCache.object(forKey: mapSnapshotKey(latitude: latitude, longitude: longitude))
    }

    /// Makes the map of a place and keeps it for the next row that shows the place. `completion` gets the map on the
    /// main queue, and never runs when no map could be made (no network), nor in the unit tests (makesMapSnapshots).
    static func makeMapSnapshot(latitude: Double, longitude: Double, completion: @escaping (UIImage) -> Void) {
        guard makesMapSnapshots else {
            return
        }
        let cacheKey = mapSnapshotKey(latitude: latitude, longitude: longitude)
        let options = MKMapSnapshotter.Options()
        options.region = MKCoordinateRegionMakeWithDistance(
            CLLocationCoordinate2D(latitude: latitude, longitude: longitude),
            800,
            800)
        options.size = mapSnapshotSize
        options.scale = UIScreen.main.scale

        MKMapSnapshotter(options: options).start { snapshot, _ in
            guard let snapshot = snapshot else {
                return
            }
            let place = snapshot.point(for: CLLocationCoordinate2D(latitude: latitude, longitude: longitude))
            let image = drawPin(on: snapshot.image, at: place)

            mapSnapshotCache.setObject(image, forKey: cacheKey)

            DispatchQueue.main.async {
                completion(image)
            }
        }
    }

    /// KHANDAQ (owner, 28.11): the pin of the place on its map, drawn into the snapshot, so the conversation and the
    /// preview of a chat show where on the map it is (the map alone left that to guess): a red head with a white
    /// dot and a white edge, its point on the place, a soft shadow under the point. Android draws its marker into
    /// its map the same way (LocationMapSnapshot.drawMarker).
    static func drawPin(on map: UIImage, at place: CGPoint) -> UIImage {
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = map.scale
        return UIGraphicsImageRenderer(size: map.size, format: format).image { context in
            map.draw(at: .zero)
            let cg = context.cgContext

            let radius: CGFloat = 10
            let head = CGPoint(x: place.x, y: place.y - 2.2 * radius)
            // The two sides run from the point to where they touch the head: there the radius is square to them.
            let spread = acos(radius / (place.y - head.y))
            let pin = UIBezierPath()
            pin.move(to: place)
            pin.addArc(withCenter: head, radius: radius,
                       startAngle: .pi / 2 + spread, endAngle: 2.5 * .pi - spread, clockwise: true)
            pin.close()

            cg.setFillColor(UIColor.black.withAlphaComponent(0.22).cgColor)
            cg.fillEllipse(in: CGRect(x: place.x - 5, y: place.y - 2, width: 10, height: 4))

            cg.saveGState()
            cg.setShadow(offset: CGSize(width: 0, height: 1), blur: 3, color: UIColor.black.withAlphaComponent(0.3).cgColor)
            KQColor.dangerFill.setFill()
            pin.fill()
            cg.restoreGState()

            KQColor.fixedWhite.setStroke()
            pin.lineWidth = 1.5
            pin.stroke()

            KQColor.fixedWhite.setFill()
            UIBezierPath(arcCenter: head, radius: 3.5, startAngle: 0, endAngle: 2 * .pi, clockwise: true).fill()
        }
    }

    fileprivate func openLocationInMaps(latitude: Double, longitude: Double) {
        let coordinate = CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
        let placemark = MKPlacemark(coordinate: coordinate)
        let mapItem = MKMapItem(placemark: placemark)
        mapItem.name = LocationMessage.title
        mapItem.openInMaps()
    }

    override func createViews() {
        super.createViews()

        bubbleView = BubbleView()
        contentView.addSubview(bubbleView)
    }

    override var bubble: BubbleView? {
        return bubbleView
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)

        bubbleView.isUserInteractionEnabled = !editing
    }

}

// Accessibility
extension ChatBaseTextCell {
    override var accessibilityValue: String? {
        get {
            var value = bubbleView.text!
            if let sValue = super.accessibilityValue {
                value += ", " + sValue
            }

            return value
        }
        set {}
    }
}

/// KHANDAQ (MSG-17, docs/LINKS.md section 16): a row whose words can hold the link a long press is on, for Copy Link:
/// a text (ChatBaseTextCell), and the caption of a photo, a video, a file or an album (ChatGenericFileCell). The menu
/// asked a text alone, and of a caption with several links Copy Link took the first, whichever was pressed.
protocol ChatPressedLinkFinding: AnyObject {
    /// The address of the link under `point`, in the row's coordinates; nil off a link.
    func link(at point: CGPoint) -> String?
}

extension ChatBaseTextCell: ChatPressedLinkFinding {
    /// KHANDAQ (01.12.2026): the address of the link under `point`, in the cell's coordinates (BubbleView.link(at:)).
    func link(at point: CGPoint) -> String? {
        return bubbleView.link(at: convert(point, to: bubbleView))
    }
}

// ChatEditable
extension ChatBaseTextCell {
    override func shouldShowMenu() -> Bool {
        return true
    }

    override func menuTargetRect() -> CGRect {
        return bubbleView.frame
    }

    override func willShowMenu() {
        super.willShowMenu()

        bubbleView.selectable = false
    }

    override func willHideMenu() {
        super.willHideMenu()

        bubbleView.selectable = true
    }
}
