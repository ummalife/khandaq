// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTMessageAbstract;
@class OCTRealmManager;
@class RLMRealm;

NS_ASSUME_NONNULL_BEGIN

/// The key of the time this device first ran with the switch on, in Unix seconds, in the profile's rows.
FOUNDATION_EXPORT NSString *const kOCTGroupCaptionFieldsSinceKey;
/// The prefix of the key of the bytes kept for the BEGINs of a file of ours: it and the uniqueIdentifier of its row.
FOUNDATION_EXPORT NSString *const kOCTGroupCaptionFieldsKeptPrefix;
/// The most kept bytes of rows gone that one start sweeps.
FOUNDATION_EXPORT const NSUInteger kOCTGroupCaptionFieldsSweptMost;
/// How many times, and how far apart, the queue of a send looks for the answer of the main thread as it takes the way
/// of a caption: never on the main thread.
FOUNDATION_EXPORT const NSUInteger kOCTGroupCaptionFieldsWayTries;
FOUNDATION_EXPORT const uint64_t kOCTGroupCaptionFieldsWayPauseMs;

/// The way the caption of a file of ours took as its first BEGIN went, as the row of the file keeps it.
typedef NS_ENUM(NSInteger, OCTGroupCaptionWay) {
    /// No BEGIN of it went with the switch on yet.
    OCTGroupCaptionWayNotTaken = 0,
    /// As texts of the group, as before; and for a file with no caption, and one whose caption did not go.
    OCTGroupCaptionWayTexts = 1,
    /// In the fields of every BEGIN of it, the bytes kept for them.
    OCTGroupCaptionWayFields = 2,
};

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a group file of ours, and the line of a forward
 * of it, in the fields of the file's BEGIN, where rule 7 decides for the file as its first BEGIN goes
 * (DESIGN-ngc-signed-history-sync.md section 12 rule 7), as Android's GroupCaptionFields writes them.
 *
 * Behind the switch of the app (LargeFileRules.groupCaptionFieldsSend, OCTSubmanagerGroups groupCaptionFieldsSend),
 * off until the readers of iOS and the desktop are in the stores; with it off, nothing here is asked and a caption goes
 * as section 12 rule 7 says it goes now.
 *
 * The way of a caption is taken once, as the file's first BEGIN goes, and every BEGIN of the file goes that way. The
 * row of the file keeps it in beginCaptionTail, read and written here alone: nil while no way is taken; empty for a
 * caption that goes as texts, for a file with none and for one whose caption did not go; else the SHA-256 of the bytes
 * the caption went in, kept for every BEGIN of the file under kOCTGroupCaptionFieldsKeptPrefix. Each row of a caption
 * in the fields, and of one that did not go, keeps the uniqueIdentifier of the row of its file in beginCaptionOf,
 * waits for nothing and is delivered, as a text of ours to the group is once it went: no flush of the group, no Send
 * again and no serve sends it, and no push wake waits for it. A caption written after the first BEGIN of its file
 * went did not go.
 */
@interface OCTGroupCaptionFields : NSObject

/// The way the row of our file `fileRow` keeps; not taken for no row.
+ (OCTGroupCaptionWay)wayOfFileRow:(nullable OCTMessageAbstract *)fileRow NS_SWIFT_NAME(way(fileRow:));

/// The key of the bytes kept for the BEGINs of our file of the row of `uniqueIdentifier`.
+ (NSString *)keptKeyOfFileRowIdentifier:(NSString *)uniqueIdentifier NS_SWIFT_NAME(keptKey(fileRowIdentifier:));

/// The bytes kept for the BEGINs of our file `fileRow`, when its row keeps the way of the fields and their SHA-256 is
/// the one it keeps; else nil. Main thread: it reads the Realm.
+ (nullable NSData *)keptOfFileRow:(nullable OCTMessageAbstract *)fileRow realmManager:(OCTRealmManager *)realmManager
    NS_SWIFT_NAME(kept(fileRow:realmManager:));

/// Whether a caption of `messages`, each a message of the group as it goes, has room in the fields of a BEGIN of
/// `version`: a field of at most 14 messages, which in a tail of v1 leaves its poster 0 bytes or more. The rule of
/// OCTBeginCaption +captionOfMessages:hasRoomInVersion:, which the app weighs a caption by (GRP-37 Too long).
+ (BOOL)messages:(nullable NSArray<NSData *> *)messages haveRoomInVersion:(uint8_t)version
    NS_SWIFT_NAME(hasRoom(messages:version:));

/// The bytes a caption of `messages` goes in, in a BEGIN of `version` of our file at `filePath` named `fileName` with
/// the id `fileId`: in v1 the tail of its picture with its poster within what the field leaves (none when none is),
/// then the field, or a tail of kind 00 and the field for a file with no picture and one whose picture cannot be read;
/// in v2 the field. nil with no room for it. Reads the file: never on the main thread.
+ (nullable NSData *)keptOfMessages:(NSArray<NSData *> *)messages
                            version:(uint8_t)version
                           filePath:(NSString *)filePath
                           fileName:(NSString *)fileName
                             fileId:(NSData *)fileId NS_SWIFT_NAME(kept(messages:version:filePath:fileName:fileId:));

/// The BEGIN `begin` of our file of `version` with the bytes `kept` in place of all after its first 315 bytes (v1) or
/// after its 355 (v2); `begin` as it is for none. nil when `begin` is shorter than those.
+ (nullable NSData *)beginOfBegin:(NSData *)begin version:(uint8_t)version kept:(nullable NSData *)kept
    NS_SWIFT_NAME(begin(_:version:kept:));

/// The rows of the caption of our file `fileRow`, or of the line of a forward of it, as their dates tell them, as
/// Android's GroupCaptionRows tells them: texts of ours to the whole group from the row after it, the first a caption,
/// each 1 ms after the row before it. Main thread: it reads the Realm.
+ (NSArray<OCTMessageAbstract *> *)captionRowsOfOwnFileRow:(OCTMessageAbstract *)fileRow
                                              realmManager:(OCTRealmManager *)realmManager
    NS_SWIFT_NAME(captionRows(ownFileRow:realmManager:));

/// Whether the caption of `rows`, those of our file `fileRow`, goes as texts: none, or one of which a row went as a
/// text; else each of them waits to go, or keeps the mark of that file.
+ (BOOL)captionOfRows:(NSArray<OCTMessageAbstract *> *)rows goesAsTextsForFileRow:(OCTMessageAbstract *)fileRow
    NS_SWIFT_NAME(goesAsTexts(rows:fileRow:));

/// The way of the caption of our file `fileRow` in one write: with no `rows`, the way of texts; with `rows` and
/// `kept`, the bytes kept, each row with the mark of its file, and the SHA-256 of `kept` on the file's row last; with
/// `rows` and no `kept`, a caption that did not go: each row with the mark, and the way of texts on the file's row.
/// YES once each reads back so. Main thread.
+ (BOOL)writeWayOfFileRow:(OCTMessageAbstract *)fileRow
              captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     kept:(nullable NSData *)kept
             realmManager:(OCTRealmManager *)realmManager
    NS_SWIFT_NAME(writeWay(fileRow:captionRows:kept:realmManager:));

/// The rows `rows` of the caption of our file `fileRow`, written while rule 7 decides for it after its first BEGIN took
/// the way of its caption, as those of a caption that did not go (Android's GroupCaptionFields.wentWithout): each with
/// the mark of its file, in one write, the way on the file's row as it is. YES once each reads back so; NO, with
/// nothing written, for no rows and while no way is taken. Main thread.
+ (BOOL)writeWentWithoutOfFileRow:(OCTMessageAbstract *)fileRow
                      captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     realmManager:(OCTRealmManager *)realmManager
    NS_SWIFT_NAME(writeWentWithout(fileRow:captionRows:realmManager:));

/// When this device first ran with the switch on, in Unix seconds, kept once in the profile: `nowSeconds`, written,
/// when none is kept. 0 when it cannot be kept. Main thread.
+ (int64_t)sinceOfRealmManager:(OCTRealmManager *)realmManager nowSeconds:(int64_t)nowSeconds
    NS_SWIFT_NAME(since(realmManager:nowSeconds:));

/// The bytes kept of the rows of `messages` go with them: inside the write that deletes them, on the queue of the
/// Realm.
+ (void)removeKeptOfMessages:(id<NSFastEnumeration>)messages realm:(RLMRealm *)realm
    NS_SWIFT_NAME(removeKept(messages:realm:));

/// At most kOCTGroupCaptionFieldsSweptMost kept bytes of no file of ours that is there go: inside a write, on the queue
/// of the Realm. The number that went.
+ (NSUInteger)sweepKeptInRealm:(RLMRealm *)realm NS_SWIFT_NAME(sweepKept(realm:));

@end

NS_ASSUME_NONNULL_END
