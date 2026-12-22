// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import LinkPresentation
import UIKit

/// KHANDAQ (task 46, docs/LINKS.md section 5): one of our links to another app through the share sheet, with the
/// preview the sheet shows over its apps made on the phone: the name as its title and the tile as its icon
/// (LPLinkMetadata, given by the item itself). Nothing is fetched: there is no LPMetadataProvider, so the page the link
/// opens is not read and nothing goes to a server. The tile, never a photo: a group's photo is for its members
/// (docs/GROUP-PHOTO.md, rules 39 and 40), and one's own stays out of it too. Without a name the sheet shows the words.
final class KhandaqLinkShareItem: NSObject, UIActivityItemSource {
    /// What the other app gets: the words with the link.
    let text: String
    /// The preview: nil without a name.
    let metadata: LPLinkMetadata?

    init(text: String, link: String, title: String?, tile: UIImage?) {
        self.text = text
        self.metadata = KhandaqLinkShareItem.metadata(link: link, title: title, tile: tile)
        super.init()
    }

    /// The preview of `link`: `title` over it and `tile` beside it; nil without a title.
    static func metadata(link: String, title: String?, tile: UIImage?) -> LPLinkMetadata? {
        guard let title = title, !title.isEmpty else {
            return nil
        }
        let metadata = LPLinkMetadata()
        metadata.title = title
        if let url = URL(string: link) {
            metadata.originalURL = url
            metadata.url = url
        }
        if let tile = tile {
            metadata.iconProvider = NSItemProvider(object: tile)
        }
        return metadata
    }

    func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any {
        return text
    }

    func activityViewController(_ activityViewController: UIActivityViewController,
                                itemForActivityType activityType: UIActivity.ActivityType?) -> Any? {
        return text
    }

    func activityViewControllerLinkMetadata(_ activityViewController: UIActivityViewController) -> LPLinkMetadata? {
        return metadata
    }
}

enum KhandaqLinkShare {
    /// One's own link with the words of Share profile ("Add me on Khandaq: <link>"), one's name as other apps show it
    /// and one's tile, as My profile draws it.
    static func own(link: String, name: String?, traits: UITraitCollection) -> KhandaqLinkShareItem {
        let shown = NameDisplay.clean(name)
        return KhandaqLinkShareItem(text: linkAsItIs(String(localized: "link_share_text_format", link), link: link),
                                    link: link,
                                    title: shown,
                                    tile: shown.isEmpty ? nil : tile(.me(initials: AirInitials.from(shown)), traits: traits))
    }

    /// An open group's link with the words of its dossier's Share link, its name (`name`, nil for none) and its tile
    /// (`style`: its initials on its tone, Khandaq Community's logo).
    static func group(link: String, name: String?, style: AirTileView.Style,
                      traits: UITraitCollection) -> KhandaqLinkShareItem {
        let shown = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return KhandaqLinkShareItem(text: groupText(name: shown, link: link),
                                    link: link,
                                    title: shown,
                                    tile: shown.isEmpty ? nil : tile(style, traits: traits))
    }

    /// "Join «G» on Khandaq: <link>", the name isolated as every name put into a sentence (docs/NAMES.md 6.2); "Join
    /// the group on Khandaq: <link>" without a name.
    static func groupText(name: String, link: String) -> String {
        let words = name.isEmpty ? String(localized: "link_group_share_text_unnamed_format", link)
                                 : String(localized: "link_group_share_text_format", NameDisplay.isolate(name), link)
        return linkAsItIs(words, link: link)
    }

    /// `words` with `link` in them as it is. In a language written right to left our words put a text with Latin
    /// letters in between isolates (AppLanguage.format), and the apps the words go to, like our own readers
    /// (KhandaqLink.find), take a link from "https://" to the next space: between isolates it would be read with them,
    /// or not at all. The words keep the rest, a right-to-left mark before words that start with a Latin word too, as
    /// Android's do.
    static func linkAsItIs(_ words: String, link: String) -> String {
        return words.replacingOccurrences(of: "\u{2068}" + link + "\u{2069}", with: link)
    }

    /// The system's sheet over `item`; on an iPad a popover from `source`.
    static func sheet(_ item: KhandaqLinkShareItem, from source: UIView) -> UIActivityViewController {
        let share = UIActivityViewController(activityItems: [item], applicationActivities: nil)
        share.popoverPresentationController?.sourceView = source
        share.popoverPresentationController?.sourceRect = source.bounds
        return share
    }

    /// The tile of `style` as the head of a dossier draws it (96 points), in the light or the dark of `traits`.
    static func tile(_ style: AirTileView.Style, traits: UITraitCollection) -> UIImage {
        let saved = KQPalette.current
        // The side of `traits` on both sides of the palette while the tile is made and drawn: a view outside a window
        // does not resolve its colours in the style it is given (as a theme card, AirThemeCards.image).
        KQPalette.current = saved.onlySide(dark: traits.userInterfaceStyle == .dark)
        defer {
            KQPalette.current = saved
        }
        let side = KQSize.avatarLarge
        let tile = AirTileView(side: side, initialsFont: KQFont.font(.display), cornerRadius: side * KQRatio.avatarCorner)
        tile.overrideUserInterfaceStyle = traits.userInterfaceStyle
        tile.configure(style: style, photo: nil)
        tile.frame = CGRect(x: 0, y: 0, width: side, height: side)
        tile.setNeedsLayout()
        tile.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat.preferred()
        if traits.displayScale > 0 {
            format.scale = traits.displayScale
        }
        format.opaque = false
        return UIGraphicsImageRenderer(size: tile.bounds.size, format: format).image { context in
            tile.traitCollection.performAsCurrent {
                tile.layer.render(in: context.cgContext)
            }
        }
    }
}
