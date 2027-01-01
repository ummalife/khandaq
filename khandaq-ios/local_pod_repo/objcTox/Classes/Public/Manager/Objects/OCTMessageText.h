// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"
#import "OCTToxConstants.h"

@class OCTToxConstants;

/**
 * Simple text message.
 *
 * Please note that all properties of this object are readonly.
 * You can change some of them only with appropriate method in OCTSubmanagerObjects.
 */
@interface OCTMessageText : OCTObject

/**
 * The text of the message.
 */
@property (nullable) NSString *text;

/**
 * Indicate if message is delivered. Actual only for outgoing messages.
 */
@property BOOL isDelivered;

/**
 * Type of the message.
 */
@property OCTToxMessageType type;

@property OCTToxMessageId messageId;

/**
 * msgV3 Hash as uppercase Hexstring.
 *
 * May be empty if message is not v3.
 */
@property (nullable) NSString *msgv3HashHex;

/**
 * Indicate if message has triggered a push notification.
 */
@property BOOL sentPush;

/**
 * Display name of NGC peer (incoming group messages only).
 */
@property (nullable) NSString *groupPeerName;

/**
 * Public key of the author, frozen at insert time, uppercase hex (incoming group messages only).
 *
 * The same thing OCTMessageFile.groupSenderPubkey already stores, and for the same reason: the only
 * other handle on the author is groupSenderPeerId, which NGC re-issues on leave/rejoin, so a later
 * lookup can legitimately answer with a different person. On a history-synced row this is an
 * UNSIGNED claim made by the peer that relayed it — it is what the signature check is checked
 * AGAINST, never evidence on its own.
 *
 * KHANDAQ (inbox #74): one row of ours has it too, a text of ours the group's history brought back under a key we had
 * in the group before, as the ledger of what we sent proves (OCTRealmManager -addGroupOwnRelayedMessageWithText:...):
 * the key it went under. Our rows sent from here keep none.
 */
@property (nullable) NSString *groupSenderPubkey;

/**
 * KHANDAQ (30.11.2026, system rows): on a local system row of a group (OCTMessageAbstract.groupSystemMessage) that names
 * members, what the row is made of, as JSON (OCTSubmanagerGroupsImpl +groupSystemPayloadWithFormatKey:names:publicKeys:):
 * {"format": "<key in Localizable.strings>", "names": [{"key": "<public key in the group, upper-case hex, or empty>",
 * "name": "<the name then>"}], "v": 1}, one name per placeholder, in the order of the arguments. The app draws the row
 * from it, each name where its placeholder stands and opening that member by the key; `text` keeps the row as words
 * for everything else. nil on older rows and on rows that name no member. Written on this device only: the group's
 * history never carries a system row.
 */
@property (nullable) NSString *groupSystemPayload;

/**
 * Count of hist-sync delivery confirmations for outgoing group messages.
 */
@property int32_t groupSyncConfirmations;

/**
 * Pubkeys of peers who confirmed delivery via hist-sync (dedup, up to 3 stored).
 */
@property (nullable) NSString *groupSyncPeerKey1;
@property (nullable) NSString *groupSyncPeerKey2;
@property (nullable) NSString *groupSyncPeerKey3;

/**
 * KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rules 2 and 9; schema 55): on a member's text that came
 * live, the signature its author sent right after it (02 51), kept when it verified over these words with the key this
 * device learned for that member (OCTNgcHskDirectory): the time the author's own row of the text holds, in whole
 * seconds (the 8 bytes of the packet as they came, as Android keeps them in a long), and the 64 bytes of the signature.
 * A serve of the row sends them as the author's 02 02 (rule 3). authorSig is nil, and authorSigTs 0, on every other row,
 * and from an edit that changed the words until the author's signature of the new words comes
 * (-[OCTMessageAbstract applyEditWithText:editedAt:]).
 */
@property int64_t authorSigTs;
@property (nullable) NSData *authorSig;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9; schema 59): on the text of the first part of a whole of a group
 * (OCTMessageAbstract groupWholeFirst), the whole's words, the block of a topic its first part opens with and its
 * parts put together without theirs, and its map (02 6E) as it came. nil on every other text, and on every text
 * stored before schema 59.
 */
@property (nullable) NSString *groupWholeWords;
@property (nullable) NSData *groupWholeMap;

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push (OCTPushRowState): 0 for a
 * text that came over Tox and for anything else, 1 for a row that says a whole text a push showed, 2 for one that says
 * the start of its text. The text that comes over Tox takes the row in place and sets it to 0. Schema 61.
 */
@property NSInteger pushRow;

@end

RLM_ARRAY_TYPE(OCTMessageText)
