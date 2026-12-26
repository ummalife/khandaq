// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTNgcHistoryDowngradePolicy.h"
#import "OCTGroupFileRecord.h"

NS_ASSUME_NONNULL_BEGIN

typedef BOOL (^OCTNgcSignedHistorySendPrivateBlock)(uint32_t groupNumber, uint32_t peerId, NSData *packet);
typedef NSString *_Nullable (^OCTNgcSignedHistoryGroupIdBlock)(uint32_t groupNumber);
typedef NSString *_Nullable (^OCTNgcSignedHistorySelfGroupPubBlock)(uint32_t groupNumber);
typedef NSString *_Nullable (^OCTNgcSignedHistorySelfToxPubBlock)(void);
typedef NSString *_Nullable (^OCTNgcSignedHistoryGetValueBlock)(NSString *key);
typedef BOOL (^OCTNgcSignedHistorySetValueBlock)(NSString *key, NSString *value);
/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): the row of the history a verdict stored now proves: its group's
/// chat id, its message id as the packet carries it (4 bytes, big-endian), its author's key in the group and the words
/// signed.
typedef void (^OCTNgcSignedHistoryVerdictStoredBlock)(NSString *groupId,
                                                      NSData *messageId,
                                                      NSString *authorPubHex,
                                                      NSString *_Nullable text);

/**
 * KHANDAQ (external audit #2, finding 1, step 3) — history-sync text signed by its author.
 *
 * WHO CAN SIGN shapes everything here. The signature covers
 * "KQ-HISTSYNC-1" || group_id || author_pub || msg_id || ts || sha256(text) and is made with the
 * AUTHOR's key. A peer relaying someone else's message cannot produce it — that is exactly the
 * property being bought, since today's relayed history carries an author field nobody signed. So a
 * client can only sign rows it wrote itself; rows written by others keep travelling as they do now
 * until their authors also run a signing build.
 *
 * WHY BOTH PACKETS GO OUT during the transition: version 0x02 is dropped by every shipped parser,
 * so sending only the signed form would make our history vanish for every client in the field —
 * a far worse failure than the one being fixed. The unsigned packet is sent exactly as before and
 * the signed one goes beside it. The extra packet is the cost of not breaking history for old
 * clients and can be dropped once the transition ends (§8).
 *
 * The timestamp is signed FULL WIDTH. The unsigned format transmits only its low four bytes — a
 * latent 2038-class truncation — and signing the truncated value would produce signatures nobody
 * could reproduce.
 */
/**
 * Posted on the main queue right after a verdict is stored, with the group's chat-id hex as `object`.
 *
 * The row a verdict proves was inserted and drawn milliseconds earlier by the unsigned copy that
 * travels beside the signed one, and it still carries the "sender not verified" marker. The verdict
 * lives in its own table, so no message-level Realm notification fires for it — without this, the
 * marker would sit there, wrong, until the chat was reopened. (Android does the same thing through
 * schedule_group_verified_refresh.)
 *
 * KHANDAQ (inbox #72): posted too, the same way, when the author's live copy has proved a relayed
 * row (-recordLiveCopyProofForGroupId:...).
 */
extern NSString *const kOCTNgcSignedHistoryVerdictStoredNotification;

@interface OCTNgcSignedHistory : NSObject

- (instancetype)initWithSendPrivateBlock:(OCTNgcSignedHistorySendPrivateBlock)sendPrivateBlock
                            groupIdBlock:(OCTNgcSignedHistoryGroupIdBlock)groupIdBlock
                       selfGroupPubBlock:(OCTNgcSignedHistorySelfGroupPubBlock)selfGroupPubBlock
                         selfToxPubBlock:(OCTNgcSignedHistorySelfToxPubBlock)selfToxPubBlock
                           getValueBlock:(OCTNgcSignedHistoryGetValueBlock)getValueBlock
                           setValueBlock:(OCTNgcSignedHistorySetValueBlock)setValueBlock;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): called where the packet is handled, the main thread, right after
 * a verdict is stored and before kOCTNgcSignedHistoryVerdictStoredNotification goes: the row it proves names its author
 * from now on, and an event in it is read again. Not for a verdict stored already, nor for the proof of a live copy,
 * which the groups submanager hands over itself.
 */
@property (nonatomic, copy, nullable) OCTNgcSignedHistoryVerdictStoredBlock verdictStoredBlock;

/**
 * Resolves (and mints on first use) this group's signing key, caching it in memory.
 *
 * MUST be called before any buildSignedText… for that group, and MUST be called from outside the
 * profile database's own queue. The store reaches the database through a serial queue, while the
 * packets are built from inside an enumeration ALREADY running on that queue — looking the key up
 * there is a dispatch_sync onto a queue the current thread owns, which libdispatch turns into an
 * immediate crash and which would take the shipped unsigned history path down with it.
 *
 * @return YES if a key is available; when NO, buildSignedText… simply produces nothing.
 */
- (BOOL)prepareKeyForGroupNumber:(uint32_t)groupNumber;

/**
 * Builds the signed packet for one of OUR OWN messages.
 *
 * Uses only the key cached by -prepareKeyForGroupNumber: and never touches the database, so it is
 * safe to call from inside a database enumeration.
 *
 * @param authorPubHex the row's author. Anything that is not our own key in this group returns nil:
 *                     a signature is a claim about authorship and we can only make it about
 *                     ourselves.
 * @return the packet, or nil. Never partial — a malformed signed packet is worse than none, because
 *         a receiver counts it as a failed verification rather than as an old client.
 */
- (nullable NSData *)buildSignedTextForGroupNumber:(uint32_t)groupNumber
                                      authorPubHex:(nullable NSString *)authorPubHex
                                         messageId:(uint32_t)messageId
                                         timestamp:(uint64_t)timestampSeconds
                                          peerName:(nullable NSString *)peerName
                                              text:(nullable NSString *)text;

/** Sends the signed copy to one peer, in addition to the unsigned packet the caller already sent. */
- (BOOL)sendSignedTextToGroupNumber:(uint32_t)groupNumber
                             peerId:(uint32_t)peerId
                       authorPubHex:(nullable NSString *)authorPubHex
                          messageId:(uint32_t)messageId
                          timestamp:(uint64_t)timestampSeconds
                           peerName:(nullable NSString *)peerName
                               text:(nullable NSString *)text;

/**
 * KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 1): the signature of a text of ours that went to
 * the group with `messageId`, its row at `timestampSeconds`: our signing key's, over the pre-image of section 4.3 of our
 * key in the group, that id, that time and the words. It resolves the key first (-prepareKeyForGroupNumber:), so it is
 * never called from inside the profile database's own queue.
 *
 * @return the 64 bytes, or nil: no key in the group, no words, or words longer than a signed copy carries.
 */
- (nullable NSData *)liveSignatureForGroupNumber:(uint32_t)groupNumber
                                       messageId:(uint32_t)messageId
                                       timestamp:(uint64_t)timestampSeconds
                                            text:(nullable NSString *)text;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the signature of the map of a whole of ours to the group, whose
 * bytes 8 to 41 + 2N are `signedBytes` (OCTGroupWholeMap): our signing key's, over "KQ-WHOLE-1", the group's chat id,
 * our key in the group and those bytes. It resolves the key first (-prepareKeyForGroupNumber:), so it is never called
 * from inside the profile database's own queue.
 *
 * @return the 64 bytes, or nil: no key in the group, or no signed bytes.
 */
- (nullable NSData *)wholeMapSignatureForGroupNumber:(uint32_t)groupNumber signedBytes:(nullable NSData *)signedBytes;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): our signing key's signature of the pre-image of
 * rule 1 of a file of ours in the group `groupIdHex`; nil while -prepareKeyForGroupNumber: found no key for the group.
 * It reads only the key prepared before, never the store, so any thread calls it: a file is signed on the queue that
 * sends it, once that queue read it for its hash.
 */
- (nullable NSData *)ownFileSignatureOfPreimage:(nullable NSData *)preimage groupIdHex:(nullable NSString *)groupIdHex;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): our signing key in the group `groupIdHex`, the
 * public half of the one -prepareKeyForGroupNumber: found; nil before it found one. It reads only what that prepared, so
 * any thread calls it.
 */
- (nullable NSData *)ownSigningKeyForGroupIdHex:(nullable NSString *)groupIdHex;

/**
 * KHANDAQ (GRP-27, rule 2): the signing key the member of `authorPubHex` announced in the group, as this device learned it
 * live (OCTNgcHskDirectory, section 4.2); nil when it never learned one.
 */
- (nullable NSData *)learnedSigningKeyForGroupNumber:(uint32_t)groupNumber authorPubHex:(nullable NSString *)authorPubHex;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5; section 4.4 rule 2): what the record of a file
 * proves of its author. Not proved: it is unsigned, or this device never learned a signing key for its author. Proved:
 * that key's signature verifies over the pre-image of rule 1 made from the record's fields, with the hash of the tail
 * the record carries whether it sends the tail or withholds it. Forged: it does not.
 */
- (OCTGroupFileRecordProof)proofOfFileRecord:(nullable OCTGroupFileRecordPacket *)record
                                 groupNumber:(uint32_t)groupNumber;

/**
 * KHANDAQ (GRP-27, rule 2): whether `signature` is `signingKey`'s over the pre-image of section 4.3 of the author's key,
 * `messageId`, `timestampSeconds` and the words, as their UTF-8 bytes. A signature checked here is one kept with a row.
 */
- (BOOL)liveSignature:(nullable NSData *)signature
    verifiesForGroupNumber:(uint32_t)groupNumber
              authorPubHex:(nullable NSString *)authorPubHex
                 messageId:(uint32_t)messageId
                 timestamp:(uint64_t)timestampSeconds
                      text:(nullable NSString *)text
                signingKey:(nullable NSData *)signingKey;

/**
 * KHANDAQ (GRP-27, rule 3): the signed copy (02 02) of ANOTHER member's text, made of the signature its author sent with
 * it and this device kept (OCTMessageText.authorSig): the author's key, the message id, the kept time and signature, and
 * the name and words of the unsigned copy it goes before. A member cannot sign another's row; it carries the author's
 * signature, which every phone checks against the author's key as it checks the author's own copy. Never touches the
 * database, so it is safe inside its enumeration.
 *
 * @return the packet, or nil when a field has the wrong size.
 */
- (nullable NSData *)buildKeptSignedTextWithAuthorPubHex:(nullable NSString *)authorPubHex
                                               messageId:(uint32_t)messageId
                                               timestamp:(uint64_t)timestampSeconds
                                               signature:(nullable NSData *)signature
                                                peerName:(nullable NSString *)peerName
                                                    text:(nullable NSString *)text;

/**
 * Handles an incoming signed record. Inserts NOTHING: during the transition the unsigned packet
 * travels beside this one and does the inserting exactly as before, so this decides only whether
 * the authorship claim on that row is backed by a signature, and records the verdict. Keeping it
 * out of the insert path means the change cannot alter WHICH messages appear, only how confidently
 * they are attributed.
 *
 * A bad signature is dropped without a verdict. It cannot be an old client — old clients never send
 * 0x02 — so the honest outcome is the row staying unproved rather than being marked bad.
 *
 * @return YES if the packet was ours to consume.
 */
- (BOOL)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                                       data:(nullable NSData *)data;

/**
 * @return YES when a signature has proved THIS row: its author, its message id and its exact text.
 *         A missing row simply means "not proved", which is every message today. KHANDAQ (inbox
 *         #65, 29.11.2026): not its time, which on a row another member relayed is the time that
 *         member received it.
 *
 * @param text             the body being rendered. Passed in and re-hashed on every read, because a
 *                         verdict found under (group, msg_id, author) proves nothing on its own:
 *                         msg_id is four bytes the sender chooses.
 */
- (BOOL)isAuthorVerifiedForGroupId:(nullable NSString *)groupId
                         messageId:(uint32_t)messageId
                      authorPubHex:(nullable NSString *)authorPubHex
                              text:(nullable NSString *)text;

/**
 * KHANDAQ (inbox #72, K-01): the author's live copy of a row another member relayed.
 *
 * toxcore names the peer a live text came from, so a live text with this message id and these exact
 * words from the peer whose key a relayed row claims proves that row's author to this device. Kept
 * apart from the verdicts, under rows of its own, because it is not a signature: a verdict tells the
 * K-01 gate that the signed twin came (-downgradeDecisionForGroupNumber:..., which lets a later
 * unsigned copy of the row through with its receipt) and answers -isAuthorVerifiedForGroupId:...
 * ("a signature proves it"). A live copy only puts the author's name on the row here, through
 * -isAuthorProvedByLiveCopyForGroupId:...; it is never served on, and it vouches for nothing else.
 *
 * Stores the SHA-256 of the text under (group, message id, author), and the chat is told to draw the
 * group again (kOCTNgcSignedHistoryVerdictStoredNotification). The same proof found stored already
 * writes nothing and posts nothing.
 *
 * KHANDAQ (inbox #88): the author's own peer serving the row as history proves it the same way (syncerIsAuthor, as on
 * Android and the desktop), so that copy is stored here too.
 *
 * @return YES when the proof is stored, now or before.
 */
- (BOOL)recordLiveCopyProofForGroupId:(nullable NSString *)groupId
                            messageId:(uint32_t)messageId
                         authorPubHex:(nullable NSString *)authorPubHex
                                 text:(nullable NSString *)text;

/**
 * KHANDAQ (inbox #72): whether the author's live copy proved THIS row: its author, its message id and
 * its exact text, re-hashed from the row being rendered; not its time (inbox #65).
 */
- (BOOL)isAuthorProvedByLiveCopyForGroupId:(nullable NSString *)groupId
                                 messageId:(uint32_t)messageId
                              authorPubHex:(nullable NSString *)authorPubHex
                                      text:(nullable NSString *)text;

/**
 * KHANDAQ (inbox #88, K-01): a relayed FILE row stored from its author's own copy (OCTNgcGroupHistSync
 * authorRelayedFileBlock). A file has no words to bind the proof to, so it is bound to the row it made: `rowId`, the
 * row's unique identifier, under (group, the file's message id hash, author). A row made again later from another
 * member's copy is another row and stays named by nobody. Kept apart from the verdicts and the live copies; it is
 * never served on, and it vouches for nothing else. The chat is told to draw the group again.
 *
 * @return YES when the proof is stored.
 */
- (BOOL)recordAuthorRelayedFileForGroupId:(nullable NSString *)groupId
                             msgIdHashHex:(nullable NSString *)msgIdHashHex
                             authorPubHex:(nullable NSString *)authorPubHex
                                    rowId:(nullable NSString *)rowId;

/** KHANDAQ (inbox #88): whether the author's own copy made THIS file row (-recordAuthorRelayedFileForGroupId:...). */
- (BOOL)isFileRowRelayedByAuthorForGroupId:(nullable NSString *)groupId
                              msgIdHashHex:(nullable NSString *)msgIdHashHex
                              authorPubHex:(nullable NSString *)authorPubHex
                                     rowId:(nullable NSString *)rowId;

/**
 * KHANDAQ (external audit 2026-08-21, K-01) — whether an UNSIGNED history row claiming `authorPubHex`
 * may be stored, or is a downgrade attempt against an author we know can sign.
 *
 * Everything the rule needs already lived here — the HSK directory, its row key, its decoder and the
 * verdict store — and nobody ever asked the question on the unsigned path. This is that question,
 * asked once, so the caller stays one line and the rule itself stays a pure function shared with
 * Android (see OCTNgcHistoryDowngradePolicy.h).
 *
 * Called on the packet-dispatch stack; it performs the same single blocking key-value read the 0x02
 * handler already performs there.
 */
- (OCTNgcDowngradeDecision)downgradeDecisionForGroupNumber:(uint32_t)groupNumber
                                              authorPubHex:(nullable NSString *)authorPubHex
                                                 messageId:(uint32_t)messageId
                                                      text:(nullable NSString *)text;

/**
 * KHANDAQ (audit round 3, F-03) — the same question for a record that CANNOT be signed.
 *
 * The file history packet (0x03) has no signed form: the parser knows only PKT_SIGNED_TEXT, so a
 * file record can never carry a verdict and the method above would be asked to look one up by a text
 * it does not have. Answering "is this author known to sign?" is the whole question there, and the
 * answer for an author with a live announced key is Reject — refusing exactly the downgrade that the
 * text path already refuses.
 *
 * Kept as its own method rather than passing nil text to the one above, so that a lookup MISS can
 * never be mistaken for a deliberate "unverifiable by construction".
 */
- (OCTNgcDowngradeDecision)downgradeDecisionForUnsignableRecordInGroupNumber:(uint32_t)groupNumber
                                                               authorPubHex:(nullable NSString *)authorPubHex;

@end

NS_ASSUME_NONNULL_END
