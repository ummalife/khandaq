// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): what the chat draws, for the place objcTox puts on a row
/// of a group as it stores it (OCTForumTopicPlaces): the file a caption or the line of a forwarded file goes with, as
/// the chat draws them together (MediaAlbum.assemble, ForwardLine.lineOf, the caption of a photo), and the message a
/// reply quotes, as the quote over the reply finds it (ReplyTargetMatcher.find), among the messages of the author its
/// head names. It is asked on the queue of the realm manager, in the write that stores the row: it reads only the rows
/// it is given and our own key in the group, never the profile through objcTox.
///
/// A row of the history that nobody proved here is taken as one whose author nobody confirmed: the proof is read from
/// the profile, which this write holds.
final class ForumTopicPlacer: NSObject, OCTForumTopicPlacer {
    static let shared = ForumTopicPlacer()

    /// The groups of the session: our own key in a group, from toxcore. nil before a profile is open.
    weak var groups: OCTSubmanagerGroups?

    /// Set once as the app starts, before a row is stored.
    static func install() {
    }

    func file(ofText text: OCTMessageAbstract, amongLatest latest: [OCTMessageAbstract]) -> OCTMessageAbstract? {
        return nil
    }

    func quotedTimeMs(ofText text: String?) -> Int64 {
        return 0
    }

    func message(quotedBy reply: OCTMessageAbstract, amongDated dated: [OCTMessageAbstract],
                 in chat: OCTChat) -> OCTMessageAbstract? {
        return nil
    }
}
