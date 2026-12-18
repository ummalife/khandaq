// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (redesign v2, C05; Android's air_media_length with air_media_length_play): the length of a video on its
/// picture, a photo's bubble or a cell of an album: the kit's filled play, as tall as the words beside it, then the
/// length in tabular digits, light on a plate of the media shade with round ends. A time, so the glyph stands before
/// the digits in every language; the plate itself stands at the picture's start corner, which the cell mirrors. A
/// plate narrower than it asked for (a small cell of an album) drops the glyph and keeps the length, shrunk to fit.
final class AirMediaLengthView: UIView {
    /// From the plate's edges to the glyph and the words (AirEntryMeta.mediaPadding).
    static let padding = CGSize(width: KQSpace.x6, height: KQSpace.x2)
    /// Between the glyph and the words.
    static let gap = KQSpace.x4

    let words = UILabel()
    private let glyph = UIImageView()
    /// Whether the plate holds the glyph; a cell of an album drops it where its mark in the middle needs the room.
    var showsGlyph = true {
        didSet {
            if showsGlyph != oldValue {
                invalidateIntrinsicContentSize()
                setNeedsLayout()
            }
        }
    }

    var text: String? {
        get {
            return words.text
        }
        set {
            words.text = newValue
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        semanticContentAttribute = .forceLeftToRight
        backgroundColor = KQColor.mediaShade
        clipsToBounds = true
        glyph.image = AirIcon.image("play-filled")
        glyph.tintColor = KQColor.fixedWhite
        glyph.contentMode = .scaleAspectFit
        addSubview(glyph)
        words.textColor = KQColor.fixedWhite
        words.textAlignment = .left
        words.semanticContentAttribute = .forceLeftToRight
        addSubview(words)
        refreshFont()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The font of the moment's text size, made again when it changes.
    func refreshFont() {
        words.font = KQFont.tabular(KQFont.font(.caption))
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// The glyph is as tall as the words' size (Android: the size of the time's text).
    var glyphSide: CGFloat {
        return ceil(words.font.pointSize)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let unbounded = CGFloat.greatestFiniteMagnitude
        let measured = words.sizeThatFits(CGSize(width: unbounded, height: unbounded))
        let padding = AirMediaLengthView.padding
        let glyphRoom = showsGlyph ? glyphSide + AirMediaLengthView.gap : 0
        return CGSize(width: 2 * padding.width + glyphRoom + ceil(measured.width),
                      height: max(ceil(measured.height), ceil(words.font.lineHeight), glyphSide) + 2 * padding.height)
    }

    override var intrinsicContentSize: CGSize {
        return sizeThatFits(.zero)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let padding = AirMediaLengthView.padding
        let side = glyphSide
        glyph.isHidden = !showsGlyph || bounds.width < sizeThatFits(.zero).width - 0.5
        let top = ((bounds.height - side) / 2).rounded(.down)
        glyph.frame = CGRect(x: padding.width, y: top, width: side, height: side)
        let start = glyph.isHidden ? padding.width : padding.width + side + AirMediaLengthView.gap
        words.frame = CGRect(x: start, y: padding.height, width: max(0, bounds.width - start - padding.width),
                             height: max(0, bounds.height - 2 * padding.height))
        layer.cornerRadius = min(KQRadius.round, bounds.height / 2)
    }
}
