// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (inbox #106, task 14): asking a person for a file again, docs/LARGE-FILES.md section 10. Between two people
 * the receiver cannot pull a file: Download again asks its sender to offer it again under its Tox file id.
 *
 * The ask is a friend custom lossless packet, A4 4B 51 01 and the Tox file id, 36 bytes (packetWithFileId:). The
 * sender offers the file again only when servesOfferedToThem:... says so and its OCTFileReofferBudget of that person
 * allows it; the asker keeps its asks of each person in an OCTFileReofferAsks. The same rules on every client:
 * AntidoteTests runs them against tools/large-files/large_file_vectors.json.
 */
FOUNDATION_EXPORT const uint8_t kOCTFileReofferPacketId;
FOUNDATION_EXPORT const NSUInteger kOCTFileReofferPacketLength;
FOUNDATION_EXPORT const NSTimeInterval kOCTFileReofferFileGap;
FOUNDATION_EXPORT const NSTimeInterval kOCTFileReofferWindow;
FOUNDATION_EXPORT const NSUInteger kOCTFileReofferWindowMax;
FOUNDATION_EXPORT const NSTimeInterval kOCTFileReofferWait;

@interface OCTFileReoffer : NSObject

/// The ask for the file of this Tox file id (32 bytes); nil for another id.
+ (nullable NSData *)packetWithFileId:(NSData *)fileId NS_SWIFT_NAME(packet(fileId:));
/// The Tox file id an ask names; nil for any other packet (another length, id, mark or version).
+ (nullable NSData *)fileIdOfPacket:(NSData *)packet NS_SWIFT_NAME(fileId(packet:));
/**
 * Whether the sender offers the file again: one it offered to that person, still at its path as it went (its size and
 * its last change), not one it cancelled itself, to a person still its friend and not blocked, and not one whose
 * message it deleted from its own history.
 */
+ (BOOL)servesOfferedToThem:(BOOL)offeredToThem
                       here:(BOOL)here
                       same:(BOOL)same
              cancelledHere:(BOOL)cancelledHere
           friendNotBlocked:(BOOL)friendNotBlocked
                deletedHere:(BOOL)deletedHere
    NS_SWIFT_NAME(serves(offeredToThem:here:same:cancelledHere:friendNotBlocked:deletedHere:));

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * The asks of one person the sender answers: one file once in kOCTFileReofferFileGap at most, and
 * kOCTFileReofferWindowMax asks in kOCTFileReofferWindow in all. Times of a steady clock, in seconds.
 */
@interface OCTFileReofferBudget : NSObject

/// Whether the ask for the file of this key at `now` is answered; one that is is counted.
- (BOOL)answerFileKey:(NSString *)fileKey at:(NSTimeInterval)now NS_SWIFT_NAME(answer(fileKey:at:));

@end

/**
 * The files of one person asked for again, by the key of their Tox file id, on the asker's side: each ask goes while
 * the person is online (dueFileKeys, then markWent:at:), at once or once they are back. One that no offer answered
 * within kOCTFileReofferWait of its ask is said once (unansweredFileKeysAt:), and an offer of it later is still taken
 * (takeFileKey:). A tap on one asked for already asks once more; past kOCTFileReofferAsksLimit the oldest goes.
 */
FOUNDATION_EXPORT const NSUInteger kOCTFileReofferAsksLimit;

@interface OCTFileReofferAsks : NSObject

- (void)askFileKey:(NSString *)fileKey NS_SWIFT_NAME(ask(fileKey:));
/// The files whose ask has yet to go.
- (NSArray<NSString *> *)dueFileKeys NS_SWIFT_NAME(dueFileKeys());
/// The ask for this file went at `now`.
- (void)markWent:(NSString *)fileKey at:(NSTimeInterval)now NS_SWIFT_NAME(markWent(fileKey:at:));
/// The files whose ask no offer answered by `now`, each once.
- (NSArray<NSString *> *)unansweredFileKeysAt:(NSTimeInterval)now NS_SWIFT_NAME(unansweredFileKeys(at:));
/// Whether this file was asked for; its ask ends.
- (BOOL)takeFileKey:(NSString *)fileKey NS_SWIFT_NAME(take(fileKey:));
@property (nonatomic, readonly) BOOL isEmpty;

@end

NS_ASSUME_NONNULL_END
