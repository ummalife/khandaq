// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// What a text relayed to us is to the ledger (+verdictForRelayed:...).
typedef NS_ENUM(NSInteger, OCTGroupOwnSentLedgerVerdict) {
    /// Not a relayed text under one of our previous keys: it goes the way any other does (spec B5, B6).
    OCTGroupOwnSentLedgerVerdictNotOurs = 0,
    /// One of ours, as the ledger holds it (spec B2).
    OCTGroupOwnSentLedgerVerdictOurs = 1,
    /// Under one of our previous keys, and the ledger does not hold it: of an author not confirmed (spec B3).
    OCTGroupOwnSentLedgerVerdictUnproved = 2,
};

/// An entry of the ledger as read from its row: chat id, key and hash in lower case, the message id as 8 hex digits.
@interface OCTGroupOwnSentLedgerEntry : NSObject

@property (nonatomic, copy, readonly) NSString *chatIdHex;
@property (nonatomic, copy, readonly) NSString *messageIdHex;
@property (nonatomic, assign, readonly) int64_t seq;
@property (nonatomic, assign, readonly) int64_t sentSeconds;
@property (nonatomic, copy, readonly) NSString *authorKey;
@property (nonatomic, copy, readonly) NSString *sha256Hex;

- (instancetype)initWithChatIdHex:(NSString *)chatIdHex
                     messageIdHex:(NSString *)messageIdHex
                              seq:(int64_t)seq
                      sentSeconds:(int64_t)sentSeconds
                        authorKey:(NSString *)authorKey
                        sha256Hex:(NSString *)sha256Hex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// A text of ours as it went to toxcore, for the ledger: its exact bytes, the id toxcore gave it, our key in the group
/// then, and when it went (seconds).
@interface OCTGroupOwnSentLedgerText : NSObject

@property (nonatomic, copy, readonly) NSData *textData;
@property (nonatomic, assign, readonly) uint32_t messageId;
@property (nonatomic, copy, readonly) NSString *authorKey;
@property (nonatomic, assign, readonly) int64_t sentSeconds;

- (instancetype)initWithTextData:(NSData *)textData
                       messageId:(uint32_t)messageId
                       authorKey:(NSString *)authorKey
                     sentSeconds:(int64_t)sentSeconds NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

typedef NSString *_Nullable (^OCTGroupOwnSentLedgerGetValueBlock)(NSString *key);
/// Writes `values` and deletes `removedKeys` (a key in both is written) at once: all of it holds or none does. NO when
/// it did not hold.
typedef BOOL (^OCTGroupOwnSentLedgerApplyBlock)(NSDictionary<NSString *, NSString *> *values, NSArray<NSString *> *removedKeys);

/**
 * KHANDAQ (inbox #74, spec D2-D4): the ledger of the texts this profile sent in each group, to know our own old texts
 * when the members hand them back after a leave and a rejoin.
 *
 * Every join gives us a new key in the group (OCTGroupOwnKeys), and the history the members relay names our old texts by
 * the key we had. A key alone never makes a row ours (K-01): every member saw our old key, anybody can put it on a
 * relayed record, and nothing of the history sync is signed by its author. What we sent is proof only this device has,
 * so a relayed text under one of our previous keys is ours when an entry here holds it (+verdictForRelayed:...), and
 * nobody's when none does.
 *
 * An entry for every text that went to toxcore, once toxcore gave it its message id: one per part of a long text (the
 * app splits it, each part is sent on its own), its bytes as they went, a reply header and a block of mentions included.
 * It holds the group's chat id, the message id, our key in the group then, the SHA-256 of the UTF-8 bytes and the time in
 * seconds; never the text.
 *
 * Bounds: the newest +maxEntriesPerGroup entries of a group, in at most +maxGroups groups; a new group past that drops
 * the group written to least recently. Rows of the profile's key-value table (OCTNgcKeyValue) only, named as Android
 * names its g_opts rows, one per entry and found by its key (no table of its own, no migration):
 * - `kqownsent_<chat id>|<message id>`: `<seq>:<seconds>:<our key>:<sha256>`, the entry. A text that comes back is
 *   looked up by this one row.
 * - `kqownslot_<chat id>|<seq mod maxEntriesPerGroup>`: `<seq>:<message id>`, the ring that says which entry a new one
 *   pushes out.
 * - `kqownmeta_<chat id>`: `<next seq>:<last written, seconds>`.
 * - `kqowngroups`: the chat ids with entries, written only when a group comes or goes.
 * - `kqownbackfill`: `1` once the texts of the history this device keeps were taken in.
 * A text sent writes three small rows (four for a group's first) and, once the ring of its group is full, removes the
 * entry it pushes out, in one write: no row grows with the history, nothing is written over whole (spec D4). A leave
 * and a deleted chat leave the rows (spec D3): they go only with the profile.
 *
 * The decisions are pure and unit-tested, the bounds of the rows too (OwnSentLedgerTests). Thread-safe; the submanager
 * calls it on the main thread, where every Realm write of this client happens.
 */
@interface OCTGroupOwnSentLedger : NSObject

/// 2000, as on Android.
+ (NSUInteger)maxEntriesPerGroup;

/// 300, as on Android.
+ (NSUInteger)maxGroups;

/**
 * Spec B2 and B3. A text is ours when all four hold:
 * 1. it was relayed to us (`relayed`): by the history sync, never as a member's live message;
 * 2. its author key is one of our previous keys in the group (`previousOwnKey`, OCTGroupOwnKeys);
 * 3. the ledger holds this message id of this group under this very key (`entry`, the one -entryForChatIdHex:messageId:
 *    found);
 * 4. the SHA-256 of its exact bytes is the one the ledger holds.
 * When the first two hold and either of the others does not, it is nobody's: never ours (K-01), never another member's.
 * When either of the first two does not hold, it is none of the ledger's business.
 */
+ (OCTGroupOwnSentLedgerVerdict)verdictForRelayed:(BOOL)relayed
                                   previousOwnKey:(BOOL)previousOwnKey
                                            entry:(nullable OCTGroupOwnSentLedgerEntry *)entry
                                        chatIdHex:(nullable NSString *)chatIdHex
                                        messageId:(uint32_t)messageId
                                        authorKey:(nullable NSString *)authorKey
                                         textData:(nullable NSData *)textData;

/// Whether the entry's hash is the SHA-256 of exactly these bytes.
+ (BOOL)entry:(nullable OCTGroupOwnSentLedgerEntry *)entry coversTextData:(nullable NSData *)textData;

/// The SHA-256 of the bytes in lowercase hex; nil for nil.
+ (nullable NSString *)sha256HexOfData:(nullable NSData *)data;

/// A message id as the rows keep it: 8 hex digits in lower case, as it goes on the wire (big-endian).
+ (NSString *)messageIdHexForMessageId:(uint32_t)messageId;

+ (NSString *)entryRowForChatIdHex:(NSString *)chatIdHex messageIdHex:(NSString *)messageIdHex;
+ (NSString *)slotRowForChatIdHex:(NSString *)chatIdHex slot:(NSUInteger)slot;
+ (NSString *)metaRowForChatIdHex:(NSString *)chatIdHex;
+ (NSString *)groupsRow;
+ (NSString *)backfilledRow;

/// What the row of an entry holds; nil when any of it is not what an entry needs.
+ (nullable NSString *)entryValueWithSeq:(int64_t)seq
                             sentSeconds:(int64_t)sentSeconds
                               authorKey:(nullable NSString *)authorKey
                               sha256Hex:(nullable NSString *)sha256Hex;

/// The entry a row holds, or nil: an entry never comes from a row that cannot be read whole.
+ (nullable OCTGroupOwnSentLedgerEntry *)entryWithChatIdHex:(nullable NSString *)chatIdHex
                                               messageIdHex:(nullable NSString *)messageIdHex
                                                     stored:(nullable NSString *)stored;

/// The slot of the ring an entry takes: the one the entry +maxEntriesPerGroup before it took.
+ (NSUInteger)slotOfSeq:(int64_t)seq;

/// The group to drop when a new one comes and +maxGroups have entries: the one written to least recently, of two written
/// in the same second the one whose chat id sorts first. nil for none.
+ (nullable NSString *)leastRecentlyWrittenOf:(NSDictionary<NSString *, NSNumber *> *)lastWriteSecondsByChatIdHex;

- (instancetype)initWithGetValueBlock:(OCTGroupOwnSentLedgerGetValueBlock)getValueBlock
                           applyBlock:(OCTGroupOwnSentLedgerApplyBlock)applyBlock NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * A text toxcore took, with the message id it gave it (spec D2), in one write. NO when nothing was written: not a chat
 * id, not a key, message id 0 (a text still waiting has none), a time before 1970, or the write did not hold.
 */
- (BOOL)recordTextData:(NSData *)textData
             messageId:(uint32_t)messageId
             authorKey:(NSString *)authorKey
             chatIdHex:(NSString *)chatIdHex
           sentSeconds:(int64_t)sentSeconds;

/**
 * Texts of one group in the order they went, the oldest first, in ONE write (the backfill: a group's history at once).
 * A text that is no entry (as above) is left out. Returns how many went into the ledger: all the others, or none when
 * the write did not hold.
 */
- (NSUInteger)recordTexts:(NSArray<OCTGroupOwnSentLedgerText *> *)texts chatIdHex:(NSString *)chatIdHex;

/// The ledger's entry for this message id of this group, or nil: one row, found by its key.
- (nullable OCTGroupOwnSentLedgerEntry *)entryForChatIdHex:(nullable NSString *)chatIdHex messageId:(uint32_t)messageId;

/// Whether the texts of the history this device keeps were taken in (once per profile, spec D2).
- (BOOL)isBackfilled;

/// The row that says they were; written last, so a stop before it has the backfill start over.
- (BOOL)markBackfilled;

@end

NS_ASSUME_NONNULL_END
