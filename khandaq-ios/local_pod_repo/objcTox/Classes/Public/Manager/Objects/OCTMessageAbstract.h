// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"

@class OCTFriend;
@class OCTChat;
@class OCTMessageText;
@class OCTMessageFile;
@class OCTMessageCall;

/// KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): the most versions a message keeps, its
/// first words among them, and the most bytes (UTF-8) their words take.
extern const NSUInteger kOCTMostEarlierVersions;
extern const NSUInteger kOCTMostEarlierVersionsBytes;

/**
 * An abstract message that represents one chunk of chat history.
 *
 * Please note that all properties of this object are readonly.
 * You can change some of them only with appropriate method in OCTSubmanagerObjects.
 */
@interface OCTMessageAbstract : OCTObject

/**
 * The date interval when message was send/received.
 */
@property NSTimeInterval dateInterval;

/**
 * KHANDAQ (#H5): the timestamp the chat timeline SORTS by. Unlike `dateInterval` (local arrival/insert
 * time), this is the message's true chronological position: for 1:1 it's MIN(tssent, dateInterval) so a
 * late/offline-flushed message lands in its real slot (matching its displayed time) and the order is
 * identical across devices; for group live it equals dateInterval; for group history-sync it equals the
 * clamped original stamp. 0 = legacy/unset → callers fall back to dateInterval.
 * KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): a person's text that came live, no later than 2 s
 * after the start of its tssent second, sorts by dateInterval
 * (OCTRealmManager sortTimestampOfTextWrittenInSecond:arrivedAt:afterALiveRow:).
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): a row of a member the history of a group brings now
 * stands where it came, at the moment it came, which tsrcvd keeps too; the clamped original stamp is that of a row of
 * the history stored before, and of a text of ours the history brings back (OCTRealmManager
 * sortTimestampOfSyncedRowAt:inChat:).
 */
@property NSTimeInterval sortTimestamp;

/**
 * Unixtimestamp when messageV3 was sent or 0.
 */
@property NSTimeInterval tssent;

/**
 * Unixtimestamp when messageV3 was received or 0.
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): of a row of a member the history of a group brings, the
 * moment it came here, where it stands; 0 for a row of the history stored before, which stands at the time it says.
 */
@property NSTimeInterval tsrcvd;

/**
 * Unique identifier of friend that have send message.
 * If the message if outgoing senderUniqueIdentifier is nil.
 */
@property (nullable) NSString *senderUniqueIdentifier;

/**
 * NGC sender peer id. Zero for outgoing group messages; non-zero for incoming group messages.
 */
@property int32_t groupSenderPeerId;

/**
 * YES for messages inserted via NGC history sync (suppresses notification noise).
 */
@property BOOL groupHistorySync;

/**
 * YES for local system lines (join/leave/create) shown centered in the group timeline.
 */
@property BOOL groupSystemMessage;

/**
 * YES for outgoing group text queued while disconnected; flushed when the group connects.
 */
@property BOOL groupPendingSend;

/**
 * YES for NGC private messages between peers (hidden from main group timeline).
 */
@property BOOL groupPrivateMessage;

/**
 * Counterparty peer id for private group messages.
 */
@property int32_t groupPrivatePeerId;

/**
 * KHANDAQ (#55): stable LOWERCASE pubkey hex of the counterparty (the OTHER peer in a private
 * thread). The thread/identity is keyed by this so it survives volatile NGC peer-id reuse. nil for
 * legacy rows or when unresolved (group offline) — callers then fall back to groupPrivatePeerId.
 *
 * KHANDAQ (audit, round 5): for an INCOMING group row (groupSenderPeerId != 0) this is the frozen
 * pubkey of the message's AUTHOR — which for an incoming private message is exactly the counterparty
 * above, so the meaning is unchanged there, and it now carries the same identity for a public group
 * TEXT row (there is no other stable author key on OCTMessageText; groupPeerName is a nickname the
 * author can change and anyone can copy). The 0x42 retract / 0x41 edit gates authenticate against it.
 * Outgoing rows keep the old meaning (the recipient) and are never matched by those gates.
 */
@property (nullable) NSString *groupPrivatePeerPubkey;

/**
 * KHANDAQ (#60): the message's STABLE original timestamp, used ONLY for cross-path duplicate
 * detection — kept independent of `dateInterval`, which is clamped to "not in the future" for
 * display/unread so a clock-skewed sender's future-dated synced message can't keep a read chat
 * marked unread. 0 = unset (legacy rows / live messages fall back to dateInterval for dedup).
 */
@property NSTimeInterval groupSyncDedupTimestamp;

/**
 * KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 5; schema 55): on a row the group's history
 * brought (groupHistorySync), a text or a file, the key in the group of the member whose packet stored it, upper case:
 * the member who relayed it. nil on every other row and on a row stored before schema 55, which names nobody as its
 * relayer.
 */
@property (nullable) NSString *groupRelayerPubkey;

/**
 * The chat message message belongs to.
 */
@property (nonnull) NSString *chatUniqueIdentifier;

/**
 * KHANDAQ: YES for a text message that is the caption of the immediately-preceding file message.
 * Local-only display hint (Telegram-style merged media+caption); not transmitted over Tox.
 */
@property BOOL isCaption;

/**
 * KHANDAQ (#192): message reactions as a JSON array [{"e":"<emoji>","p":["-OWN-","<PUBKEY>",...]},...].
 * One reaction per actor; own reactions stored as the "-OWN-" marker. nil = no reactions.
 */
@property (nullable) NSString *reactionsJSON;

/**
 * KHANDAQ (#192): own reaction state not yet delivered to the peer (reconnect flush rebuilds the
 * packet from the CURRENT state, so repeated toggles collapse into one delivery).
 */
@property BOOL reactionsPending;

/**
 * KHANDAQ (#208): message-edit state. `edited` flags an edited message (renders an «изменено»
 * marker); `editedTimestamp` is the last-write-wins clock (u32 seconds, byte-parity with Android's
 * 186/0x41 edit packet); `editPending` marks an own edit not yet delivered (reconnect flush).
 */
/**
 * KHANDAQ (PRF-02, 12.12.2026, docs/PROFILE-BACKUP.md 4.7): a row a backup restored. It is not first-hand: the history of
 * a group never serves it (the 130 minutes, a new member's history, a message asked for by its id). Schema 50; NO on
 * every row stored before.
 */
@property BOOL restoredFromBackup;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6): the end of this message, Unix milliseconds; 0 when it never goes by
 * a timer. Past it the message is shown nowhere and goes from this device (OCTAutoDeleteBook). Schema 51; 0 on every
 * row stored before.
 */
@property int64_t autoDeleteExpires;
/// Where that end came from, an OCTAutoDeleteSource: judged here (0, again at each change taken), relayed by a server of
/// a group's history (1), or final (2: its author's, or ours sent under a timer).
@property NSInteger autoDeleteSource;
/// The sent time (Unix seconds) and the period (seconds) of the end a packet carried or ours went with; 0 when judged.
@property int64_t autoDeleteSent;
@property int64_t autoDeletePeriod;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9; schema 59): on each row of a whole of a group, a text of more than
 * one message of the group that came as its parts after their map (7.4), the uniqueIdentifier of the message of its
 * first part, and the place of its part from 1. nil and 0 on every other row, and on every row stored before schema 59.
 * The whole's words and its map are on the first part's text (OCTMessageText groupWholeWords, groupWholeMap).
 */
@property (nullable) NSString *groupWholeFirst;
@property NSInteger groupWholeIndex;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4; schema 60): on a row of a caption that came in the fields of the
 * BEGIN of a member's file, or in the tail of the record of that file, the uniqueIdentifier of the row of that file.
 * Not the id of the file: two rows of a group can have one (a member's BEGIN with the id of another's file has a row of
 * its own), and each takes its own caption. Such a row never goes as a text of the group, no serve sends it, it has no
 * Edit, and a reply or a reaction to it is one to the row of its file. nil on every other row.
 */
@property (nullable) NSString *beginCaptionOf;

@property BOOL edited;
@property NSTimeInterval editedTimestamp;
@property BOOL editPending;

/**
 * KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): the words the edits of this message
 * replaced, as this device had them, the oldest first: [{"n":1,"t":"<words>","at":<Unix seconds>,"o":true},...]. "n" is
 * the place of a version among all the message had (1, 2, 3 as they were kept; one is missing where it went past the
 * bounds), "t" its words as they were stored (the header of a reply and a mention block included), "at" when they were
 * written, and "o" stands on the message's first words. Never sent, and not in the profile backup. In the message's own
 * row, so they go with it, whichever way it goes. Schema 53; nil while no edit replaced any.
 */
@property (nullable) NSString *earlierVersionsJSON;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34; schema 58): where a row of a group stands, put once
 * as it is stored (OCTForumTopicPlaces): the id of its topic, 16 small hex digits; nil for General, for a private message
 * and for every row of another chat. Nothing sets it again: the id is the topic, and nothing moves between topics. A row
 * stored before schema 58 stands in General, as it stood.
 */
@property (nullable) NSString *forumTopic;

/**
 * KHANDAQ (GRP-16, rule 9; schema 58): an event of a topic that this device took into the topics it holds. NO on every
 * other row, and on every row stored before schema 58.
 */
@property BOOL forumTopicTaken;

/**
 * Message has one of the following properties.
 */
@property (nullable) OCTMessageText *messageText;
@property (nullable) OCTMessageFile *messageFile;
@property (nullable) OCTMessageCall *messageCall;

/**
 * The date when message was send/received.
 */
- (nonnull NSDate *)date;

/**
 * Indicates if message is outgoing or incoming.
 * In case if it is incoming you can check `sender` property for message sender.
 */
- (BOOL)isOutgoing;

/**
 * KHANDAQ (0.2.57): when this device sent its own message or file, by its own clock: the time a read
 * receipt is measured by (OCTFriend.seenWatermark). sortTimestamp, the moment a text was sent or a file's
 * row was made, or dateInterval on a legacy row without one.
 */
- (NSTimeInterval)outgoingSentDateInterval;

/**
 * KHANDAQ (GRP-24, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the moment the message is dated by where it is shown and
 * where a group relays it, by the rule of the app's MessageClock.shownInterval: ours by dateInterval; another's by when
 * it says it was sent (tssent: the msgV3 trailer of a text of a person, the created of a member's file of a group),
 * never later than it came (dateInterval); by dateInterval when it says nothing.
 * KHANDAQ (MSG-47, version 11, rule 2): a text of a person that stands where it came (sortTimestamp == dateInterval)
 * never more than 2 s (kOCTLiveTextWindow) before it came: a clock of its author's that runs behind ours dated it a
 * minute back.
 */
- (NSTimeInterval)shownDateInterval;

/**
 * KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4, version 11): the moment the head of a reply to the message
 * carries (ChatReplyController.replyMeta), by which the device of its author finds it: a text of a person by the second
 * its trailer says (tssent), whatever moment it is shown at, or when it came when it says none; any other message by
 * the moment it is shown at (shownDateInterval). Android: HelperReply.replyDate.
 */
- (NSTimeInterval)replyDateInterval;

/**
 * KHANDAQ (inbox #185): the moment the words the message has now were written: the last edit's, or while nobody edited
 * it, or the edit came without its time, the one the message is shown at (shownDateInterval).
 */
- (NSTimeInterval)wordsDateInterval;

/**
 * KHANDAQ (inbox #185): an edit of this text is stored, ours as it is made and another's as it comes: `text` takes the
 * place of its words, and `editedAt`, the time its packet says, dates them. The words it replaced are kept
 * (earlierVersionsJSON) with the moment they were written (wordsDateInterval). An edit that leaves the words as they
 * were keeps nothing. Past the bounds (kOCTMostEarlierVersions, kOCTMostEarlierVersionsBytes) the oldest go, never the
 * first words nor the newest. Call it in a write. A text changed before it left is no edit: nobody saw the words before.
 * KHANDAQ (GRP-27): new words drop the signature of the old ones that the row kept (OCTMessageText.authorSig).
 */
- (void)applyEditWithText:(nonnull NSString *)text editedAt:(NSTimeInterval)editedAt;

/**
 * KHANDAQ (0.2.56): the order of a chat's messages, oldest first when ascending: by sortTimestamp, then by
 * dateInterval, when the row was stored. A message carries its send time in whole seconds (msgV3, the
 * history sync), so the parts of a long text, sent within one second, tied on sortTimestamp and showed in
 * no given order. They were stored in the order they came, and dateInterval keeps it.
 */
+ (nonnull NSArray<RLMSortDescriptor *> *)chatOrderSortDescriptorsAscending:(BOOL)ascending
    NS_SWIFT_NAME(chatOrderSortDescriptors(ascending:));

@end

RLM_ARRAY_TYPE(OCTMessageAbstract)
