// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

class ChatListCellModel: BaseCellModel {
    var avatar: UIImage?

    var nickname: String = ""
    var message: String = ""
    var dateText: String = ""

    var status: UserStatus = .offline
    var connectionstatus: ConnectionStatus = .none

    var presenceText: String = ""
    var presenceIsOnline: Bool = false

    var isUnread: Bool = false
    var unreadCount: Int = 0
    var isDraft: Bool = false
    // KHANDAQ (#iOS favorite-marker): the chat is in the user's Favorites (ChatFavoritesStore) — the row
    // shows a small star so it's visible without opening the «Избранные» filter tab.
    var isFavorite: Bool = false
    /// KHANDAQ (wave 1, 30.11.2026): the chat is pinned at the top of the list (ChatPinsStore): the row shows a pin.
    var isPinned: Bool = false
    /// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §3): the marks of the chat, as the iPhone row shows them (the
    /// disc of the newest new reaction, the `@` of unread mentions); the pin gives way to them and to the count.
    var reactionCount: Int = 0
    var reactionEmoji: String?
    var mentionCount: Int = 0
    /// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rules 9 and 12): the glyph the message opens with, of a photo, a
    /// video, a voice message or an album, and what the message is when it says the words of a caption
    /// (ChatListMedia); nil for none.
    var messageGlyph: ChatListMedia.Glyph?
    var messageKind: String?
}
