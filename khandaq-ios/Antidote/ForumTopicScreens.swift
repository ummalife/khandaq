// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 34, 42 to 52 and 10): what the screens of a group with
/// topics read. Red first: the names the tests call; a group has no topics here, a place keeps nothing, a topic has no
/// title and an event no line of its own.
enum ForumTopicScreens {
    static let generalGlyph = "#"
    static let feedKeyPrefix = "khandaq_topic_feed_"

    static func hasTopics(_ chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return false
    }

    static func forgetLeftGroups() {
    }

    static func openingPlace(of chat: OCTChat, groups: OCTSubmanagerGroups?, sharesText: Bool = false,
                             in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicPlace? {
        return .group
    }

    static func placeOfMessage(_ message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?,
                               in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicPlace {
        return .group
    }

    static func showsAsMessages(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> Bool {
        return false
    }

    static func setShowsAsMessages(_ on: Bool, chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }

    static func keptTopics(ofChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> [String] {
        return []
    }

    static func keeps(_ place: ForumTopicPlace, ofChat chatId: String,
                      in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }

    static func groupLeft(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }

    static func groupGone(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }

    static func held(of chat: OCTChat, groups: OCTSubmanagerGroups?) -> [String: OCTForumTopicHeld] {
        return [:]
    }

    static func heldChanged(groupId: String?) {
    }

    static func title(of held: OCTForumTopicHeld?) -> String {
        return ""
    }

    static func title(of place: ForumTopicPlace, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> String? {
        return nil
    }

    static func glyph(of held: OCTForumTopicHeld?, shownTitle: String) -> String {
        return ""
    }

    static func firstLetter(_ text: String) -> String {
        return ""
    }

    static func tone(of place: ForumTopicPlace, chatId: String) -> Int {
        return 0
    }

    static func isEventLine(_ message: OCTMessageAbstract) -> Bool {
        return false
    }

    static func isServiceLine(_ message: OCTMessageAbstract) -> Bool {
        return false
    }

    static func eventLine(of message: OCTMessageAbstract, in chat: OCTChat?, groups: OCTSubmanagerGroups?) -> String? {
        return nil
    }

    static func eventWords(_ op: String) -> String {
        return ""
    }
}
