// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// What a conversation row says and counts, shared by the iPad chat list (ChatListTableManager) and
/// the phone's Air list (AirListDataSource), so both read a chat the same way and no two counters
/// disagree.
enum ChatListContent {
    struct Preview: Equatable {
        enum Kind: Equatable {
            case message
            case draft
            case typing
        }

        let text: String
        let kind: Kind
    }

    /// The line under a conversation's name: "typing" while the friend types, then an unsent draft,
    /// then the last message as the person sees it (reply and mention markup removed).
    static func preview(in chat: OCTChat, friend: OCTFriend?) -> Preview {
        if let friend = friend, friend.isTyping {
            return Preview(text: String(localized: "chat_is_typing_text"), kind: .typing)
        }

        if let draft = chat.enteredText?.trimmingCharacters(in: .whitespacesAndNewlines),
           !draft.isEmpty,
           draft != "(null)" {
            // KHANDAQ (task 27): as drawn, without the emoji the rules hide.
            var body = EmojiShown.drawn(draft).replacingOccurrences(of: "\n", with: " ")
            if body.count > 120 {
                let endIndex = body.index(body.startIndex, offsetBy: 117)
                body = String(body[..<endIndex]) + "..."
            }
            return Preview(text: String(localized: "chat_draft_prefix", body), kind: .draft)
        }

        guard let message = shownLastMessage(in: chat) else {
            return Preview(text: "", kind: .message)
        }

        // KHANDAQ (30.11.2026, system rows): a group's system line as the conversation draws it (AirSystemLine), never
        // read as a message: a member named like a quote or a place stays words (NAMES.md §6.3).
        if message.groupSystemMessage {
            return Preview(text: AirSystemLine.of(message).text, kind: .message)
        }

        if message.messageText != nil {
            // KHANDAQ (#109): show the clean visible body in the list preview, not the reply and mention
            // wire markup ([KQ|...] ... [KQ/end]).
            let body = MessageReplyHelper.plainBody(for: message) ?? message.messageText?.text ?? ""
            // KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:...".
            // KHANDAQ (task 27): the words as drawn, "Emoji hidden" when nothing visible is left.
            return Preview(text: LocationMessage.parse(body) == nil ? EmojiShown.line(body) : LocationMessage.title,
                           kind: .message)
        }
        else if let file = message.messageFile {
            // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle by its length, "Video message, 0:12".
            if let ms = VideoMessage.circleMs(of: message, isGroup: chat.isGroup) {
                return Preview(text: VideoMessageWords.line(lengthMs: ms), kind: .message)
            }
            // KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an album by its caption, else by what it holds.
            if let album = MediaAlbumLog.listPreview(of: message, in: chat) {
                return Preview(text: EmojiShown.line(album), kind: .message)
            }
            return Preview(text: fileLine(fileName: file.fileName, outgoing: message.isOutgoing()), kind: .message)
        }
        else if let call = message.messageCall {
            return callPreview(call, outgoing: message.isOutgoing())
        }

        return Preview(text: "", kind: .message)
    }

    /// KHANDAQ (inbox #141): a file where the list and the peek of a chat read of it, as its notification names it
    /// (OCTPushPreview.kindForFileName) and as the lists of Android and the desktop do: a voice note, a photo and a
    /// video by what they are, any other file by its name. A voice note read "Incoming file:" and the name of its file,
    /// in a group from Android the group's id and a number ("<group id>_<number>.file.m4a").
    static func fileLine(fileName: String?, outgoing: Bool) -> String {
        switch PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: fileName)) {
            case .voice?:
                return String(localized: "voice_message_label")
            case .photo?:
                return String(localized: "media_label_photo")
            case .video?:
                return String(localized: "media_label_video")
            default:
                let name = NameDisplay.isolate(NameDisplay.fileName(fileName))
                return String(localized: outgoing ? "chat_outgoing_file" : "chat_incoming_file") + " \(name)"
        }
    }

    /// A call under a conversation's name says what its entry in the transcript says: "Call, 24:33",
    /// "Missed call", "No answer" (the forks' "Call finished - 24:33" stood here, a hyphen for a dash).
    static func callPreview(_ call: OCTMessageCall, outgoing: Bool) -> Preview {
        return Preview(text: AirCallText.entry(answered: call.callEvent == .answered, duration: call.callDuration, incoming: !outgoing),
                       kind: .message)
    }

    /// Time for today, a relative date for anything older (KHANDAQ 09.12.2026: our words for yesterday where the
    /// language's locale has none, DateFormatter.relativeString).
    static func timeText(for date: Date, timeFormatter: DateFormatter, dateFormatter: DateFormatter) -> String {
        let isToday = (Calendar.current as NSCalendar).compare(Date(), to: date, toUnitGranularity: .day) == .orderedSame

        return isToday ? timeFormatter.string(from: date) : dateFormatter.relativeString(from: date)
    }

    /// KHANDAQ (#46): the owner-changeable topic first (an NGC group's name cannot change after creation,
    /// so a "rename" changes the topic), then the immutable name. Khandaq Community is always "Khandaq
    /// Community" (KhandaqCommunity.displayName), whatever its topic.
    static func groupTitle(for chat: OCTChat) -> String {
        return namedGroupTitle(for: chat) ?? String(localized: "group_chat_default_title")
    }

    /// KHANDAQ (task 46): the group's own title, without the word that stands in for none: the name of its link and
    /// of Share link (LINKS §5); nil for a group with no name to show.
    static func namedGroupTitle(for chat: OCTChat) -> String? {
        if let fixed = KhandaqCommunity.displayName(for: chat) {
            return fixed
        }
        // KHANDAQ (names, docs/NAMES.md §8): display-safe text (no bidi or invisible controls, one line); a topic with
        // nothing left gives way to the name.
        // KHANDAQ (task 27): as drawn, without the emoji the rules hide.
        let title = NameDisplay.text(chat.groupTopic) ?? NameDisplay.text(chat.groupName)
        return title.map(EmojiShown.drawn).flatMap { EmojiRules.isBlank($0) ? nil : $0 }
    }

    // KHANDAQ (audit F-6): a history-synced row whose author could not be resolved at insert time
    // carries groupSenderPeerId == 0, exactly the shape isOutgoing() used to misread as "ours".
    // Correcting the alignment (it IS someone else's message) would otherwise make those rows start
    // counting, so a long-idle group would jump to a brand-new unread number purely on update. Keep
    // them out of the badge; attributable synced rows (peerId > 0) count exactly as they always did.
    // KHANDAQ (notification parity, 2026-11-20): peer id 0 is what the history sync gives every row whose author is
    // not in the group at that moment (left, or offline), and in Khandaq Community, where members come and go all
    // day, that was most of what it brought: new messages showed no unread. Such a row still names its author by the
    // public key frozen on it at insert, so it counts like the message of a member who is there; only a legacy
    // synced row with no key, which nobody can be named for, stays out. The badge keeps the same rule
    // (NotificationCoordinator.unreadChatsPredicate).
    static func countsAsUnread(_ message: OCTMessageAbstract) -> Bool {
        if message.isOutgoing() || message.groupSystemMessage {
            return false
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4): a message past its end counts for nothing, whether it went yet or not.
        if AutoDeleteSweeper.isHidden(message) {
            return false
        }
        // KHANDAQ (GRP-09): a hidden member's message, and one the hide marked read, count for nothing.
        if AirHiddenMembers.countsForNothing(message) {
            return false
        }

        guard message.groupHistorySync && message.groupSenderPeerId == 0 else {
            return true
        }
        return message.messageText?.groupSenderPubkey != nil || message.messageFile?.groupSenderPubkey != nil
    }

    /// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 1): the newest message the row of `chat` shows:
    /// its last one, unless that is of a member hidden here, then the newest of the others.
    static func shownLastMessage(in chat: OCTChat) -> OCTMessageAbstract? {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4): nor a message past its end, as after a delete.
        guard let last = chat.lastMessage, (chat.isGroup && AirHiddenMembers.hides(last)) || AutoDeleteSweeper.isHidden(last),
              let realm = chat.realm else {
            return chat.lastMessage
        }
        let all = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        let shown = AutoDeleteSweeper.shown(chat.isGroup ? AirHiddenMembers.shown(all) : all)
        return OCTMessageAbstract.objects(in: realm, with: shown)
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            .firstObject() as? OCTMessageAbstract
    }

    /// KHANDAQ (redesign v2, C02; on Android AirRowPreview): the member a group's row names before its preview: the
    /// author of the message shown there, when it is shown as a message (not a draft, not typing), is not ours and is
    /// not a system line (which names its member itself). Empty otherwise, and for an entry that kept no name.
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): "Author not confirmed" for a row its
    /// chat names nobody over (`confirmed`, OCTSubmanagerGroups isGroupMessageAttributable): only the bubble names the
    /// author such a row claims, and the member that relayed it; it named the author the row came with.
    static func previewAuthor(of message: OCTMessageAbstract?, shownAsMessage: Bool,
                              confirmed: (OCTMessageAbstract) -> Bool) -> String {
        guard shownAsMessage, let message = message, !message.isInvalidated, !message.isOutgoing(),
              !message.groupSystemMessage else {
            return ""
        }
        guard confirmed(message) else {
            return String(localized: "air_group_author_unconfirmed")
        }
        return AirGroupTranscript.authorName(of: message) ?? ""
    }

    /// KHANDAQ (GRP-09): whether `chat` holds a message after its read date that counts as unread (countsAsUnread).
    static func holdsUnread(_ chat: OCTChat, submanagerObjects: OCTSubmanagerObjects) -> Bool {
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@",
                                    chat.uniqueIdentifier,
                                    NSNumber(value: chat.lastReadDateInterval))
        guard let results = submanagerObjects.objects(for: .messageAbstract, predicate: predicate) else {
            return false
        }
        for index in 0..<results.count {
            if let message = results.object(at: index) as? OCTMessageAbstract, countsAsUnread(message) {
                return true
            }
        }
        return false
    }

    static func unreadCount(for chat: OCTChat,
                            submanagerGroups: OCTSubmanagerGroups,
                            submanagerObjects: OCTSubmanagerObjects) -> Int {
        // KHANDAQ (GRP-09): without those of the members hidden here.
        let privateUnread = chat.isGroup ? AirHiddenMembers.privateUnread(in: chat, groups: submanagerGroups,
                                                                          objects: submanagerObjects) : 0
        if privateUnread > 0 {
            return privateUnread
        }

        // KHANDAQ (#G8): do NOT gate on chat.hasUnreadMessages(). The core version is date-only and
        // disagrees with the app badge (which counts by lastMessage.dateInterval > lastReadDateInterval),
        // so a chat could show a badge yet no per-row pill. The predicate below already returns 0 for a
        // fully read chat, so the guard only introduced that inconsistency.
        // KHANDAQ (27.11): the moment of the reading as an NSNumber, to the second. With %f NSPredicate takes a float,
        // which holds today's dates only to 128 s: a message read up to a minute before counted unread, or one that
        // came up to a minute after the reading did not.
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@",
                                    chat.uniqueIdentifier,
                                    NSNumber(value: chat.lastReadDateInterval))
        guard let results = submanagerObjects.objects(for: .messageAbstract, predicate: predicate) else {
            return 0
        }
        var unread = [OCTMessageAbstract]()
        for index in 0..<results.count {
            guard let message = results.object(at: index) as? OCTMessageAbstract else {
                continue
            }
            unread.append(message)
        }
        // KHANDAQ (#41): only genuine incoming messages count: skip outgoing messages and "X joined"
        // system notices (isOutgoing() returns NO for system messages, so guard explicitly).
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an album with its caption counts once.
        return MediaAlbumLog.unreadCount(of: unread, isGroup: chat.isGroup, countsAsUnread: countsAsUnread) {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: submanagerGroups)
        }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1; docs/GROUP-SETTINGS.md section 8, rule 5): Delete of a group asks
    /// once, "Delete %1?": the group, its messages and its files go from this device, left first while we are a member.
    /// It asked to clear the history or to leave the group. The caller presents the sheet (E21: from below on the phone).
    static func groupDeleteQuestion(for chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, source: UIView?) -> UIAlertController {
        let name = NameDisplay.isolate(groupTitle(for: chat))
        return AirConfirm.sheet(title: String(localized: "air_group_delete_title_format", name),
                                message: String(localized: "air_group_delete_message"),
                                verb: String(localized: "alert_delete"),
                                source: source) { [weak submanagerGroups] in
            guard let submanagerGroups = submanagerGroups, !chat.isInvalidated else {
                return
            }
            leaveAndRemove(chat, submanagerGroups: submanagerGroups)
        }
    }

    // KHANDAQ (Figma): mass delete from the multi-select edit mode. 1:1 chats are removed with their
    // messages; groups are left (best effort) and removed: the same semantics as the row-level
    // destructive actions, applied without per-chat prompts (the caller confirms once for all).
    static func removeChats(_ chats: [OCTChat], submanagerChats: OCTSubmanagerChats, submanagerGroups: OCTSubmanagerGroups) {
        for chat in chats {
            if chat.isGroup {
                leaveAndRemove(chat, submanagerGroups: submanagerGroups)
            }
            else {
                // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
                ChatNotifications.chatWillBeDeleted(chat)
                submanagerChats.removeAllMessages(in: chat, removeChat: true)
            }
        }
    }

    /// The tile a chat has in the list: the bookmark of Saved Messages, the logo of the app for Khandaq Community, the
    /// initials of a group or a person in their tone. A person's photo, when there is one, goes over it.
    static func tileStyle(for chat: OCTChat, title: String) -> AirTileView.Style {
        if chat.isSavedMessages {
            return .saved
        }
        if chat.isGroup {
            if KhandaqCommunity.isCommunity(chat) {
                return .community
            }
            return .group(initials: AirInitials.from(title), tone: AirTone.index(for: chat.uniqueIdentifier))
        }
        let friend = chat.friends.lastObject() as? OCTFriend
        let key: String = friend?.publicKey ?? chat.uniqueIdentifier ?? ""
        return .person(initials: AirInitials.from(title), tone: AirTone.index(for: key))
    }

    /// The read-only conversation shown when a row is pressed and held. It has no side effects and
    /// does not mark anything read (KHANDAQ #13).
    /// KHANDAQ (inbox #24, 27.11): with the tile of the row (tileStyle), and in a group with the authors over the
    /// entries; a group's preview had letters in a circle instead of the logo of Khandaq Community, and bubbles
    /// without names, as the talk of two.
    /// KHANDAQ (inbox #28, 28.11): the entries quote the messages they answer and show photos, videos and places as the
    /// conversation does; submanagerChats tells which quoted messages were deleted here.
    static func previewController(for chat: OCTChat,
                                  theme: Theme,
                                  submanagerChats: OCTSubmanagerChats?,
                                  submanagerGroups: OCTSubmanagerGroups,
                                  submanagerObjects: OCTSubmanagerObjects) -> ChatPreviewController {
        let title: String
        var photo: UIImage?

        if chat.isSavedMessages {
            // KHANDAQ (#109/#110): the long-press peek of Saved Messages shows its own title and the
            // bookmark, not the 1:1 fallback "deleted contact" (Saved Messages has no friend).
            title = String(localized: "saved_messages_title")
        }
        else if chat.isGroup {
            title = groupTitle(for: chat)
            // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the preview of a long press stands under the group's photo.
            photo = AirGroupPhoto.image(of: chat)
        }
        else {
            let friend = chat.friends.lastObject() as? OCTFriend
            title = friend?.displayName ?? String(localized: "contact_deleted")
            photo = friend?.avatarData.flatMap { UIImage(data: $0) }
        }

        // KHANDAQ (0.2.56): in the conversation's order (OCTMessageAbstract.chatOrderSortDescriptors), so the
        // preview shows the parts of a long text as the conversation does. KHANDAQ (inbox #28): and the messages the
        // conversation shows: a group's notices only while its settings show them (ChatGroupController.makeMessagesResults).
        let showsNotices = !chat.isGroup || UserDefaultsManager().groupShowSystemMessages
        let format = showsNotices
            ? "chatUniqueIdentifier == %@"
            : "chatUniqueIdentifier == %@ AND (groupSystemMessage == NO OR \(AutoDeleteWords.lineFormat))"
        // KHANDAQ (GRP-09): and not the messages of the members hidden here. KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4;
        // the audit of MSG-34, 2k): nor a message past its end, as the conversation leaves it out.
        let allMessages = submanagerObjects.messages(predicate: AutoDeleteSweeper.shown(
            AirHiddenMembers.shown(NSPredicate(format: format, chat.uniqueIdentifier))))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))

        var recent = [OCTMessageAbstract]()
        let total = allMessages.count
        var index = max(0, total - 24)
        while index < total {
            recent.append(allMessages[index])
            index += 1
        }

        // A quote of a message deleted here says so, as in the conversation (inbox #10).
        let deletedReplyTargets = ChatDeletedReplyTargets(chat: chat, submanagerChats: submanagerChats)
        // KHANDAQ (inbox #81): the tiles of the members known as contacts show their photos, as in the conversation.
        let memberPhotos = AirMemberPhotos()
        if chat.isGroup {
            memberPhotos.reload(chat: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        }
        // KHANDAQ (names, docs/NAMES.md §9): a quote names its author as this device does, as in the conversation.
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): and says what the conversation says of it, the words
        // now of the message it quotes, by the rule of the conversation (MessageReplyHelper.namedHere): the names as
        // ChatPrivateController and ChatGroupController give them, our key as theirs.
        let person = chat.isGroup || chat.isSavedMessages ? nil : chat.friends.lastObject() as? OCTFriend
        let replyAuthorNames = chat.isGroup
            ? ReplyAuthorNames(people: AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups)
                .map { (key: $0.publicKey, name: $0.cleanName == "" ? "" : $0.name, alias: "") }, role: .member)
            : ReplyAuthorNames(people: [(key: person?.publicKey, name: person?.cleanName ?? "",
                                         alias: NameDisplay.clean(person?.nickname))], role: .contact)
        let ownTail = MessageReplyHelper.pubkeyTail(chat.isGroup ? submanagerGroups.groupSelfPublicKey(for: chat)
                                                                 : MessageForwarder.toxManager?.user.publicKey)
        let authors: ReplyTargetMatcher.Authors = chat.isGroup
            ? .group(ownTail: ownTail)
            : .direct(ownTail: ownTail, personTail: MessageReplyHelper.pubkeyTail(person?.publicKey))
        let entries = ChatPreviewController.entries(of: recent, in: chat, groups: submanagerGroups,
                                                    memberPhotos: memberPhotos.byMember) { reply, message in
            let headsChat = ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: allMessages) },
                                            reply: message,
                                            authors: authors,
                                            names: replyAuthorNames,
                                            ownTail: ownTail,
                                            isGroup: chat.isGroup,
                                            withholds: { message in
                                                chat.isGroup && AirGroupTranscript.withholdsAuthor(of: message, in: chat,
                                                                                                    groups: submanagerGroups)
                                            },
                                            deletedWithin: { deletedReplyTargets.deleted(fromMs: $0, toMs: $1) })
            return MessageReplyHelper.namedHere(deletedReplyTargets.marked(reply, of: message, in: allMessages),
                                                in: headsChat,
                                                ourReply: message.isOutgoing())
        }

        return ChatPreviewController(theme: theme,
                                     title: title,
                                     tile: tileStyle(for: chat, title: title),
                                     photo: photo,
                                     entries: entries,
                                     chatKey: ChatWallpaperTarget.key(of: chat))
    }

    /// The group is left (when toxcore still has it) and goes from this device with what it kept here.
    static func leaveAndRemove(_ chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) {
        // Read while the chat is still there: removing it below invalidates it.
        KhandaqCommunity.willLeave(chat)
        // KHANDAQ (mute for a time, 30.11.2026): and its muted_until and sound on this device.
        ChatNotifications.forget(chat)
        // KHANDAQ (task 16, stage 3, part 2): and its own wallpaper.
        ThemeAppearance.resetChatBackground(chat: ChatWallpaperTarget.key(of: chat))
        // KHANDAQ (0.2.60): our invitations to it that wait for their contacts go too.
        AirLocalStore.shared.dropOutgoingInvites(groupKey: chat.groupChatIdHex ?? "")
        // KHANDAQ (29.11.2026, inbox #70): and which of its members each contact said they are.
        AirLocalStore.shared.dropInviteMembers(groupKey: chat.groupChatIdHex ?? "")
        if chat.groupNumber >= 0 {
            do {
                try submanagerGroups.leaveGroup(withNumber: OCTToxGroupNumber(chat.groupNumber), partMessage: nil)
            }
            catch {
                // Still remove the local chat if the tox leave fails (already left, disconnected).
            }
        }
        submanagerGroups.removeAllMessages(in: chat, removeChat: true, leaveGroup: false)
    }
}

extension AirUnreadBand {
    /// KHANDAQ (ideas 1): the band over a conversation's messages, newest first, by the rule the unread
    /// count keeps: a message's dateInterval against the read date, and only what countsAsUnread counts
    /// (not your own messages, not the notices of a group, not a synced row nobody can be named for).
    init(messages: Results<OCTMessageAbstract>, lastRead: TimeInterval) {
        self.init(count: messages.count,
                  lastRead: lastRead,
                  arrival: { messages[$0].dateInterval },
                  countsAsUnread: { ChatListContent.countsAsUnread(messages[$0]) },
                  id: { messages[$0].uniqueIdentifier })
    }
}
