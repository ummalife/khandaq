// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTNewMemberHistory.h"
#import "OCTNewMemberHistoryStore.h"

NS_ASSUME_NONNULL_BEGIN

@class OCTGroupFileRecordFile;
@class OCTGroupFileRecordPlan;

/// KHANDAQ (inbox #137): a row of the group as a serve sends it, read out of the profile before the serve starts: the
/// tag of each OCTNewMemberHistoryRow the server is given.
@interface OCTNewMemberHistoryServeItem : NSObject
/// The row's unique identifier in the profile.
@property (nonatomic, copy) NSString *messageId;
@property (nonatomic, assign) uint64_t ts;
/// The author's key in the group, upper case; empty for a row whose author is not known.
@property (nonatomic, copy) NSString *authorKey;
@property (nonatomic, copy) NSString *authorName;
@property (nonatomic, copy, nullable) NSString *filePath;
@property (nonatomic, copy, nullable) NSString *fileName;
@property (nonatomic, assign) uint64_t fileSize;
/// The 32-byte id of the group file, upper-case hex.
@property (nonatomic, copy, nullable) NSString *msgIdHex;
/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): the id of a text in the group, as toxcore gave it; 0 for a file.
@property (nonatomic, assign) uint32_t textId;
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): its file as a record (02 53) may name it; nil
/// for a row a record never names.
@property (nonatomic, strong, nullable) OCTGroupFileRecordFile *recordFile;
/// Where its row stands among the rows of the serve, as the server was given them; the server sets it.
@property (nonatomic, assign) NSUInteger order;
/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): for a text that is a part of a whole whose every part is here
/// under its id, the row of the whole's first part and its map as a serve sends it (02 6E), both read as the rows of
/// the session were; nil for any other row. The session sends the map once, before the first of its parts it sends.
@property (nonatomic, copy, nullable) NSString *wholeFirst;
@property (nonatomic, copy, nullable) NSData *wholeMap;
@end

/// KHANDAQ (inbox #137): what the battery says when a member is asked (rule 22).
@interface OCTNewMemberHistoryBattery : NSObject
@property (nonatomic, assign) BOOL charging;
@property (nonatomic, assign) NSInteger percent;
/// The system's battery saving mode (Khandaq has none of its own on iOS).
@property (nonatomic, assign) BOOL saver;
@end

/**
 * KHANDAQ (inbox #137): a member asked for the history of a new member (docs/DESIGN-history-new-members.md, sections 2
 * and 3), Android's NewMemberHistoryServer. It answers `02 61` with its verdict at once, on a queue of its own, and when
 * it serves sends the rows on another, one serve at a time on the device: texts and files up to 36,701 bytes as history
 * sync sends them today, voice notes up to 1 MiB as `02 63` and `02 64` at the pace of group files, pictures as a JPEG
 * preview of at most 320 px and 36,701 bytes (`02 62`), then `02 65`. A picture counts at its most (36,701 bytes) in the
 * walk of rule 11 and its preview is made when its turn comes, as on Android: making them all before the answer would
 * decode up to 500 pictures for nothing.
 */
@interface OCTNewMemberHistoryServer : NSObject

- (instancetype)initWithStore:(OCTNewMemberHistoryStore *)store NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// Asked on the main thread, with the request.
@property (nonatomic, copy, nullable) NSString *_Nullable (^chatIdForGroupNumberBlock)(uint32_t groupNumber);
@property (nonatomic, copy, nullable) NSString *_Nullable (^peerKeyBlock)(uint32_t groupNumber, uint32_t peerId);
@property (nonatomic, copy, nullable) BOOL (^selfIsObserverBlock)(uint32_t groupNumber);
@property (nonatomic, copy, nullable) OCTNewMemberHistoryBattery *_Nullable (^batteryBlock)(void);

/// The blocks below up to packetsBlock reach the profile's Realm: the server asks them on the main thread, where the Realm
/// lives, waiting for them from its queues (05.12.2026, #713); the store too.
/// The rows of the group from `since` on, in the order they were stored, each tagged with its OCTNewMemberHistoryServeItem.
@property (nonatomic, copy, nullable) NSArray<OCTNewMemberHistoryRow *> *_Nonnull (^rowsBlock)(uint32_t groupNumber, uint64_t since);
/// The time of the oldest first-hand row this device holds in the group; 0 when there is none (rule 21).
@property (nonatomic, copy, nullable) uint64_t (^oldestFirstHandBlock)(uint32_t groupNumber);
/// Before a serve: whatever the packets of the history need (the signing key of the group).
@property (nonatomic, copy, nullable) void (^prepareBlock)(uint32_t groupNumber);
/// The packets of a text or of a file up to 36,701 bytes, as history sync sends them today: its signed twin first when
/// there is one, the record last. Empty when the row is gone or cannot go.
@property (nonatomic, copy, nullable) NSArray<NSData *> *_Nonnull (^packetsBlock)(uint32_t groupNumber, OCTNewMemberHistoryServeItem *item);
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4; rule 9 there): after prepareBlock, the records of
/// the files of the window of the serve to the member `asker` (OCTGroupFileRecordPlan, every tail withheld), which go
/// before the row after them, each after its end. Nil, or nil for a serve, sends none.
@property (nonatomic, copy, nullable) OCTGroupFileRecordPlan *_Nullable (^recordsBlock)(uint32_t groupNumber, NSString *asker, NSArray<OCTGroupFileRecordFile *> *files);
/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): whether the row of `item` still goes, by the entries of the
/// group's moderation held now. Asked as each row goes, for a text or a file sent whole in the hop of packetsBlock,
/// before it, and for a voice note or a preview in the hop of servedRecordsBlock; one that does not go sends nothing
/// and counts for nothing. Nil: every row goes.
@property (nonatomic, copy, nullable) BOOL (^servesItemBlock)(uint32_t groupNumber, OCTNewMemberHistoryServeItem *item);
/// KHANDAQ (GRP-33, rule 37): of the records of files due before a row, or left at the end, those that still go, asked
/// once for them all. Nil: all of them go.
@property (nonatomic, copy, nullable) NSArray<OCTGroupFileRecordFile *> *_Nonnull (^servedRecordsBlock)(uint32_t groupNumber, NSArray<OCTGroupFileRecordFile *> *files);
/// The blocks below are asked on the queues of the server: they reach toxcore, never the Realm.
/// A private lossless packet to the member of that key, one try; NO when toxcore did not take it.
@property (nonatomic, copy, nullable) BOOL (^sendBlock)(NSString *chatIdHex, NSString *peerKey, NSData *packet);
/// Whether the member of that key is in the group.
@property (nonatomic, copy, nullable) BOOL (^presentBlock)(NSString *chatIdHex, NSString *peerKey);
/// Whether toxcore reaches the member over a TCP relay (64 KiB/s for a voice note, docs/LARGE-FILES.md).
@property (nonatomic, copy, nullable) BOOL (^relayedBlock)(NSString *chatIdHex, NSString *peerKey);
/// Unix seconds now; the system clock when nil.
@property (nonatomic, copy, nullable) NSTimeInterval (^clockBlock)(void);
/// Seconds between two tries of a packet toxcore refused (rule 23: 1 s); a test makes them shorter.
@property (nonatomic, assign) NSTimeInterval retryDelay;

/// Whether this device serves a session now.
@property (atomic, assign, readonly, getter=isServing) BOOL serving;

/// Whether this build serves the history of new members: YES in every build and configuration since the checks with two
/// clients (#713, 5 December 2026). When NO, handleRequest answers nothing at all.
+ (BOOL)servesInThisBuild;

/// A `02 60` from a peer of a group, on the main thread.
- (void)handleRequest:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId;

/**
 * The preview of the picture at `path`: a JPEG of at most 320 px on its longest side and 36,701 bytes, its sides in
 * `width` and `height`; nil for a file that is not a picture, one over 64 MiB, or one that does not shrink enough.
 */
+ (nullable NSData *)previewJPEGOfFileAtPath:(nullable NSString *)path
                                       width:(nullable NSInteger *)width
                                      height:(nullable NSInteger *)height
    NS_SWIFT_NAME(previewJPEG(path:width:height:));

@end

NS_ASSUME_NONNULL_END
