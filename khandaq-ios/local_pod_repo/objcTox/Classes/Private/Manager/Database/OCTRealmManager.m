// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Realm/Realm.h>
#include <unistd.h>
#if TARGET_OS_IPHONE
#import <os/proc.h>
#endif

#import "OCTRealmManager.h"
#import "OCTFriend.h"
#import "OCTFriendRequest.h"
#import "OCTChat.h"
#import "OCTCall.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTMessageCall.h"
#import "OCTGroupPeer.h"
#import "OCTGroupMember.h"
#import "OCTChatBadge.h"
#import "OCTGroupWholeReceiver.h"
#import "OCTGroupReactions.h"
#import "OCTAutoDeleteBook.h"
#import "OCTNgcHistoryCatchUp.h"
#import "OCTSettingsStorageObject.h"
#import "OCTNgcKeyValue.h"
#import "OCTKeepHistory+Private.h"
#import "OCTForumTopicPlaces.h"
#import "OCTForumTopicBook.h"
#import "OCTForumTopicRules.h"
#import "OCTPersonTextPlace.h"
#import "OCTToxConstants.h"
#import "OCTGroupPhoto.h"
#import "OCTGroupCaptionFields.h"
#import "OCTLogging.h"
#import "OCTPushRows.h"

// KHANDAQ (#55): 34 adds OCTMessageAbstract.groupPrivatePeerPubkey (nullable string).
// KHANDAQ (#60): 35 adds OCTMessageAbstract.groupSyncDedupTimestamp (double, defaults 0).
// KHANDAQ (#82): 36 adds OCTMessageFile.groupPeerName + groupSenderPubkey (nullable strings).
// KHANDAQ (#192): 37 adds OCTMessageAbstract.reactionsJSON (nullable string) + reactionsPending
// (BOOL, defaults NO). All additive auto-migrations (existing rows get nil/0); no enumerate block.
static const uint64_t kCurrentSchemeVersion = 61; // 61: +OCTMessageText.pushRow (task 57, 01.01.2027, a text a push showed stands in its chat as a row from a push until its text comes over Tox, docs/PUSH_PREVIEWS.md "A text's preview in its chat"; additive, 0 on every row before it); 60: +OCTMessageAbstract.beginCaptionOf and +OCTMessageFile.beginCaptionTail (GRP-37, 29.12.2026 the caption of a member's file that came in the fields of its BEGIN or of the tail of its record, docs/LARGE-FILES.md 11.4; additive, nil on existing rows: no caption came so before, nothing to rewrite); 59: +OCTMessageAbstract.groupWholeFirst/groupWholeIndex and +OCTMessageText.groupWholeWords/groupWholeMap (task 50 MSG-44, 26.12.2026 the wholes of a group, the parts of a long text after their map, docs/LONG-TEXTS.md 7.9; additive, nil and 0 on existing rows: a text stored before was a message of its own, nothing to rewrite); 58: +OCTMessageAbstract.forumTopic/forumTopicTaken and +OCTForumTopicDated table (GRP-16, 24.12.2026 where a row of a group stands, put once as it is stored, and the times of the rows of a group with topics by their second, docs/DESIGN-group-topics.md 12.8 rules 33 and 34; additive, nil and NO on existing rows and a new CLASS: a row stored before stands in General, as it stood, and no group is known to have topics, nothing to rewrite); 57: +OCTGroupMember.firstSeenDateInterval (C6, 23.12.2026 when this device first saw a member online in the group, which the long catch-up serves it by, docs/NETWORK.md rule 36; additive, 0 on existing rows: a member kept before is first seen when it is online again, nothing to rewrite); 56: +OCTMessageFile.fileSigTs/fileSha256/fileSig/fileTailSha256/fileTail (GRP-28, 23.12.2026 a member's file whose record its author's signature proved, DESIGN-ngc-signed-history-sync.md section 12 rule 11; additive, 0 and nil on existing rows: no row kept a file's signature, nothing to rewrite); 55: +OCTMessageText.authorSigTs/authorSig and +OCTMessageAbstract.groupRelayerPubkey (GRP-27, 23.12.2026 another member's text with its author's signature and the member who relayed a row of the history, DESIGN-ngc-signed-history-sync.md section 11 rules 5 and 9; additive, 0 and nil on existing rows: no row kept a signature or its relayer, nothing to rewrite); 54: +OCTFriend.hidesOnline/OCTGroupMember.hidesOnline (PRS-02, 22.12.2026 who asks not to be shown online, docs/DESIGN-online-badge.md 12.5; additive, NO on existing rows: nobody asked before, nothing to rewrite); 53: +OCTMessageAbstract.earlierVersionsJSON (inbox #185, 21.12.2026 the words the edits of a message replaced, design/DESIGN.md "The history of an edit"; additive, nil on existing rows: nobody kept the words of an edit made before, nothing to rewrite); 52: +OCTChat.groupPhotoSetAt/groupPhotoSize/groupPhotoHash/groupPhotoData (GRP-25, 17.12.2026 the photo of a group, docs/GROUP-PHOTO.md rule 29; additive, 0 and nil on existing chats: no group held a photo, nothing to rewrite); 51: +OCTMessageAbstract.autoDeleteExpires/autoDeleteSource/autoDeleteSent/autoDeletePeriod (task 31, 13.12.2026 the end of a message, docs/AUTO-DELETE.md; additive, 0 on existing rows: no message stored before goes by a timer, nothing to rewrite); 50: +OCTMessageAbstract.restoredFromBackup (PRF-02, 12.12.2026 a row a backup restored, which the history never serves; additive, NO on existing rows, nothing to rewrite); 49: +OCTChatBadge table (task 19 B, 04.12.2026 the marks of the chat list, docs/DESIGN-chatlist-badges.md — new CLASS, no existing row rewritten, nothing backfilled: the reactions and mentions stored before are not new); 48: +OCTMessageText.groupSystemPayload (30.11.2026 the names of a group's system row and their keys; additive, nil on existing rows, nothing to rewrite); 47: +OCTFriend.address (29.11.2026 a contact's whole ID, DESIGN-contact-ids.md; additive, nil on existing friends, nothing to rewrite); 46: +OCTGroupMember table (inbox #50, 29.11.2026 the members of a group by key over a start — new CLASS, no existing row rewritten; seeded from the OCTGroupPeer rows with a key); 45: +OCTMessageFile.replyHeader (28.11.2026 a file sent as a reply keeps it; additive, nil on existing files, nothing to rewrite); 44: +OCTMessageFile.transferredBytes (0.2.57 transfers that resume after the connection comes back; additive, 0 on existing files, nothing to rewrite); 43: +OCTFriend.seenWatermark/seenReportedDateInterval/seenPendingPacket (0.2.57 read receipts; additive, 0 and nil on existing friends, nothing to rewrite); 42: +OCTMessageText.groupSenderPubkey (nullable string, additive — the author a signature is checked against, mirroring OCTMessageFile.groupSenderPubkey from 36); 41: +OCTNgcKeyValue table (audit#2 finding 1 — new CLASS, no existing row touched); 40: +OCTMessageAbstract.sortTimestamp (#H5 stable cross-device chat order) w/ backfill; 39: +edited/editedTimestamp/editPending (#208); 38: +OCTMessageFile.fileIdHex
static NSString *kSettingsStorageObjectPrimaryKey = @"kSettingsStorageObjectPrimaryKey";
/// KHANDAQ (GRP-16): marks the queue of a realm manager, whose reads of the profile's values go on at once on it.
static char kOCTRealmManagerQueueKey;
/// KHANDAQ (GRP-16, task 48): the queue of the walk of the rows of groups stored before their labels.
static char kOCTRealmManagerTopicWalkQueueKey;
/// KHANDAQ (docs/KEEP-HISTORY.md): 1 from the first build that leaves a database of a schema above kCurrentSchemeVersion
/// as it is and stops the start (OCTKeepHistory, -initWithDatabaseFileURL:encryptionKey:error:). Set once, beside the
/// schema: tools/keep-history/check_store_schema.py records it for each build uploaded, and OCTKeepHistoryTests holds it
/// to that behaviour.
static const NSInteger kOCTKeepsNewerDatabase = 1;
/// The pause between two writes of that walk, for the writes of the app.
static const useconds_t kOCTTopicWalkPauseMicroseconds = 20000;
/// KHANDAQ (inbox #10, 27.11): the OCTNgcKeyValue row of a chat's removed messages that replies may quote.
static NSString *const kOCTDeletedReplyTargetsKeyPrefix = @"kq_reply_deleted:";
// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): the keys muted in a group, by the chat; its value the
// lowercase keys joined by commas.
static NSString *const kOCTGroupMutedMembersKeyPrefix = @"kqgroupmuted:";
// KHANDAQ (X-3, section 8, rule 2): a group left with its history, by the chat.
static NSString *const kOCTGroupLeftKeyPrefix = @"kqgroupleft:";
// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): the line of a group that removed or banned us, by the chat.
static NSString *const kOCTGroupOutKeyPrefix = @"kqgroupout:";
/// The newest removals a chat keeps; a reply to an older one shows its quote again.
static const NSUInteger kOCTDeletedReplyTargetsPerChat = 500;

/// KHANDAQ (task 48): a profile's file smaller than this is not compacted (+compactDatabaseIfNeededAtURL:encryptionKey:).
static const unsigned long long kOCTCompactionMinimumFileSize = 64ull * 1024 * 1024;

/// KHANDAQ (task 48): the compactions of a file the app did not live through (the system or the person ended it during
/// one) after which the file is no longer compacted, lest a start that is ended in it every time never comes up.
static const NSInteger kOCTCompactionMaxUnfinished = 2;

/// The mark, beside the file, of a compaction begun and not ended: the number of them.
static NSString *const kOCTCompactionMarkSuffix = @".compacting";

/// The file as it was before a compaction, beside it until the compaction ends: a hard link, no copy.
static NSString *const kOCTCompactionOriginalSuffix = @".precompact";

/// KHANDAQ (task 48): the rows of a window of time whose words a lookup of a text's copy compares, at most, the nearest
/// in time first (-rowOfWindowPredicate:nearDateInterval:withText:senderName:). The window of a text that comes into a
/// group holds the group's texts of a few minutes, a few hundred at most where people write; more is a flood, in which
/// a copy farther in time than this many texts is taken for a text of its own.
static const NSUInteger kOCTTextLookupWindowRows = 1000;

/// KHANDAQ (task 48): whether a row is a text with these exact words, of this sender's name and this author when given
/// (the key compared ignoring case). Compared here, on the rows a query leaves, and not by the query: Realm reads a
/// linked object's field for each row it tries, in the order the conditions come, and in an encrypted file every page
/// read stays decrypted while it is open.
static BOOL OCTRowHasText(OCTMessageAbstract *row, NSString *text, NSString *senderName, NSString *authorKeyHex)
{
    OCTMessageText *messageText = row.messageText;
    NSString *author = messageText.groupSenderPubkey;

    return [messageText.text isEqualToString:text]
        && (! senderName || [messageText.groupPeerName isEqualToString:senderName])
        && (! authorKeyHex || (author && [author caseInsensitiveCompare:authorKeyHex] == NSOrderedSame));
}

/// KHANDAQ (task 48): puts back the file as it was before a compaction that did not end. Realm writes a compacted file
/// in its streaming form and makes it whole only after it took the place of the file; an app ended between the two
/// (Realm Core before 13.17.1, realm-core#6807) left a file no open reads, which the open moves aside with the whole
/// history. Returns whether it was put back; a compaction that had not yet replaced the file leaves only its link.
static BOOL OCTPutBackFileOfUnfinishedCompaction(NSString *path)
{
    NSString *originalPath = [path stringByAppendingString:kOCTCompactionOriginalSuffix];
    NSFileManager *fileManager = [NSFileManager defaultManager];
    NSDictionary<NSFileAttributeKey, id> *original = [fileManager attributesOfItemAtPath:originalPath error:nil];

    if (! original) {
        return NO;
    }

    NSDictionary<NSFileAttributeKey, id> *current = [fileManager attributesOfItemAtPath:path error:nil];

    if ([current[NSFileSystemFileNumber] isEqual:original[NSFileSystemFileNumber]]) {
        unlink(originalPath.fileSystemRepresentation);
        return NO;
    }

    if (rename(originalPath.fileSystemRepresentation, path.fileSystemRepresentation) != 0) {
        OCTLogCCWarn(@"compaction: the file as it was before a compaction that did not end was not put back (errno %d)", errno);
        return NO;
    }

    OCTLogCCWarn(@"compaction: the file as it was before a compaction that did not end is put back");
    return YES;
}

/// KHANDAQ (task 48): whether compacting a file of `fileSize` bytes fits in what the system still lets the app take.
/// Each page the compaction reads stays decrypted in the app's memory until it ends: 1.1 to 1.35 times the data it
/// keeps when the data lies together (files of 1 to 3 GB in the tests), and nearly the whole file when the data is
/// spread over it (97% of a file of 336 MB with a text of 1 KB in each of its pages). So the file, the most it can read,
/// may take three quarters at most; the rest is the app's while it starts. Unknown (no limit, as in the simulator): yes.
static BOOL OCTCompactionFitsInMemory(unsigned long long fileSize)
{
#if TARGET_OS_IPHONE
    if (@available(iOS 13.0, *)) {
        const size_t available = os_proc_available_memory();
        return available == 0 || fileSize <= available - available / 4;
    }
#endif
    return YES;
}

/// Whether a person's text written in the whole second tssent and stored at arrival came live (2.4.3): within the
/// window (kOCTLiveTextWindow, 16.12.2026), a clock of its author's ahead of ours too. A text that says no second stands
/// where it came as well.
static BOOL OCTTextCameLive(UInt32 tssent, NSTimeInterval arrival)
{
    return tssent == 0 || arrival - (NSTimeInterval)tssent <= kOCTLiveTextWindow;
}

static NSTimeInterval OCTChatBadgeOrderOfMessage(OCTMessageAbstract *message);

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): when `row` came to this device. A row the history of a
/// group brings says another time (dateInterval) and keeps when it came in tsrcvd, where it stands; any other row came
/// at its dateInterval, as a row of the history stored before did, which keeps no such time.
static NSTimeInterval OCTArrivalOfRow(OCTMessageAbstract *row)
{
    return row.groupHistorySync && row.tsrcvd > 0 ? row.tsrcvd : row.dateInterval;
}

/// KHANDAQ (GRP-16, task 48): the mark of a walk of the rows of groups stored before their labels, the one thing of the
/// realm manager that walk holds: set as the realm manager goes, the walk stops before its next write.
@interface OCTRealmManagerTopicWalk : NSObject

@property (atomic, assign) BOOL stopped;

@end

@implementation OCTRealmManagerTopicWalk
@end

@interface OCTRealmManager ()

@property (strong, nonatomic) dispatch_queue_t queue;
@property (strong, nonatomic) RLMRealm *realm;
@property (strong, nonatomic) dispatch_queue_t topicWalkQueue;
@property (strong, nonatomic) OCTRealmManagerTopicWalk *topicWalk;

@end

@implementation OCTRealmManager
@synthesize settingsStorage = _settingsStorage;

#pragma mark -  Class methods

+ (BOOL)migrateToEncryptedDatabase:(NSString *)databasePath
                     encryptionKey:(NSData *)encryptionKey
                             error:(NSError **)error
{
    NSString *tempPath = [databasePath stringByAppendingPathExtension:@"tmp"];

    @autoreleasepool {
        RLMRealm *old = [OCTRealmManager createRealmWithFileURL:[NSURL fileURLWithPath:databasePath]
                                                  encryptionKey:nil
                                                          error:error];

        if (! old) {
            return NO;
        }

        if (! [old writeCopyToURL:[NSURL fileURLWithPath:tempPath] encryptionKey:encryptionKey error:error]) {
            return NO;
        }
    }

    if (! [[NSFileManager defaultManager] removeItemAtPath:databasePath error:error]) {
        return NO;
    }

    if (! [[NSFileManager defaultManager] moveItemAtPath:tempPath toPath:databasePath error:error]) {
        return NO;
    }

    return YES;
}

+ (uint64_t)currentSchemaVersion
{
    return kCurrentSchemeVersion;
}

+ (BOOL)keepsNewerDatabase
{
    return kOCTKeepsNewerDatabase == 1;
}

+ (NSString *)putBackUnfinishedCompactionAtURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey
{
    NSString *path = fileURL.path;
    NSString *originalPath = [path stringByAppendingString:kOCTCompactionOriginalSuffix];
    NSFileManager *fileManager = [NSFileManager defaultManager];
    NSDictionary<NSFileAttributeKey, id> *original = [fileManager attributesOfItemAtPath:originalPath error:nil];
    NSDictionary<NSFileAttributeKey, id> *current = [fileManager attributesOfItemAtPath:path error:nil];

    if (! original || ! current || [current[NSFileSystemFileNumber] isEqual:original[NSFileSystemFileNumber]]) {
        // Nothing to keep: no file of a compaction, the file itself, or no file it would replace.
        OCTPutBackFileOfUnfinishedCompaction(path);
        return nil;
    }

    NSString *folder = path.stringByDeletingLastPathComponent;
    NSString *kept = [OCTKeepHistory nameForBase:path.lastPathComponent
                                            kind:kOCTKeepHistoryKindKept
                                            date:[NSDate date]
                                        existing:[fileManager contentsOfDirectoryAtPath:folder error:nil] ?: @[]];
    NSString *keptPath = [folder stringByAppendingPathComponent:kept];

    if (link(path.fileSystemRepresentation, keptPath.fileSystemRepresentation) != 0) {
        OCTLogWarn(@"compaction: the file a compaction left cannot be kept aside (errno %d); nothing is put back", errno);
        return nil;
    }
    if (rename(originalPath.fileSystemRepresentation, path.fileSystemRepresentation) != 0) {
        OCTLogWarn(@"compaction: the file as it was before a compaction was not put back (errno %d)", errno);
        unlink(keptPath.fileSystemRepresentation);
        return nil;
    }
    OCTLogWarn(@"compaction: the file as it was before a compaction is put back; the file it replaces is %@", kept);

    NSError *markError = nil;

    if (! [OCTKeepHistory writeValues:@{kOCTKeepHistoryFallbackKey : kept}
                   intoDatabaseAtPath:path
                        encryptionKey:encryptionKey
                                error:&markError]) {
        OCTLogWarn(@"compaction: the file put back does not name %@ (%@); a start takes it in as any copy", kept, markError);
    }
    return kept;
}

#pragma mark -  Lifecycle

- (instancetype)initWithDatabaseFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey
{
    return [self initWithDatabaseFileURL:fileURL encryptionKey:encryptionKey error:nil];
}

- (instancetype)initWithDatabaseFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey error:(NSError **)error
{
    NSParameterAssert(fileURL);

    self = [super init];

    if (! self) {
        return nil;
    }

    OCTLogInfo(@"init with fileURL %@", fileURL);

    _queue = dispatch_queue_create("OCTRealmManager queue", NULL);
    // KHANDAQ (GRP-16): the place of a row is put in the write that stores it, on this queue, where the groups of
    // the session read the profile's values (-ngcValueForKey:) to tell whether the author of a row is proved.
    dispatch_queue_set_specific(_queue, &kOCTRealmManagerQueueKey, (__bridge void *)self, NULL);
    // KHANDAQ (GRP-16, task 48): the walk of the rows of a group stored before its label keeps their times in writes of
    // its own, on a queue of its own, in a realm of its own for each of them: the main thread, where the realm of the
    // manager lives, writes on meanwhile.
    _topicWalkQueue = dispatch_queue_create("OCTRealmManager topic walk",
                                            dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL,
                                                                                    QOS_CLASS_USER_INITIATED, 0));
    dispatch_queue_set_specific(_topicWalkQueue, &kOCTRealmManagerTopicWalkQueueKey, &kOCTRealmManagerTopicWalkQueueKey,
                                NULL);
    _topicWalk = [OCTRealmManagerTopicWalk new];

    __weak OCTRealmManager *weakSelf = self;
    __block NSError *stopError = nil;
    dispatch_sync(_queue, ^{
        __strong OCTRealmManager *strongSelf = weakSelf;

        NSString *path = fileURL.path;
        NSArray<NSString *> *sideFilesMade = [OCTKeepHistory sideFilesMissingBesideDatabaseAtPath:path];
        NSError *realmError = nil;
        self->_realm = [OCTRealmManager createRealmWithFileURL:fileURL encryptionKey:encryptionKey error:&realmError];

        if (! self->_realm) {
            // KHANDAQ (#6, docs/KEEP-HISTORY.md): the contacts come back from the save into a database made anew
            // (-[OCTSubmanagerFriends configure]), the history only from the file it was in. A file a newer version
            // wrote, or one that cannot be reached now, stays as it is and the start stops; a file that never opens
            // goes aside under a name of its own, never over an earlier copy, and a start takes it back once it can.
            const OCTKeepHistoryFailure failure = [OCTKeepHistory failureOfOpenOfDatabaseAtPath:path
                                                                                  encryptionKey:encryptionKey
                                                                                          error:realmError];
            if (failure != OCTKeepHistoryFailureUnopenable) {
                OCTLogError(@"Realm open failed (%@); the database stays as it is", realmError);
                [OCTKeepHistory removeSideFiles:sideFilesMade];
                stopError = [OCTKeepHistory stopErrorWithCode:failure == OCTKeepHistoryFailureNewer
                             ? OCTManagerInitErrorDatabaseNewerThanApp : OCTManagerInitErrorDatabaseUnavailable
                                              underlyingError:realmError];
                return;
            }

            NSError *asideError = nil;
            NSString *kept = [OCTKeepHistory keepAsideDatabaseAtPath:path error:&asideError];

            if (! kept) {
                OCTLogError(@"Realm open failed (%@); the database cannot go aside (%@) and stays as it is", realmError,
                            asideError);
                stopError = [OCTKeepHistory stopErrorWithCode:OCTManagerInitErrorDatabaseUnavailable underlyingError:realmError];
                return;
            }
            OCTLogError(@"Realm open failed (%@); the database is kept aside as %@ and made anew", realmError, kept);

            NSError *freshError = nil;
            self->_realm = [OCTRealmManager createRealmWithFileURL:fileURL encryptionKey:encryptionKey error:&freshError];

            if (! self->_realm) {
                // The file goes back to its place, over what the failed open left there; a start tries again.
                NSString *keptPath = [path.stringByDeletingLastPathComponent stringByAppendingPathComponent:kept];

                if (rename(keptPath.fileSystemRepresentation, path.fileSystemRepresentation) != 0) {
                    OCTLogError(@"the database stays aside as %@ (errno %d); a start takes it back", kept, errno);
                }
                stopError = [OCTKeepHistory stopErrorWithCode:OCTManagerInitErrorDatabaseUnavailable underlyingError:freshError];
                return;
            }

            // The database made in place of the copy names it, which a start then takes back in its place, and the
            // chat list tells once that the history was kept.
            NSError *markError = nil;
            [self->_realm beginWriteTransaction];
            [@{kOCTKeepHistoryFallbackKey : kept, kOCTKeepHistoryNoticeKey : kOCTKeepHistoryNoticeKept}
                enumerateKeysAndObjectsUsingBlock:^(NSString *key, NSString *value, BOOL *stop) {
                OCTNgcKeyValue *row = [OCTNgcKeyValue new];
                row.uniqueIdentifier = key;
                row.value = value;
                [self->_realm addOrUpdateObject:row];
            }];

            if (! [self->_realm commitWriteTransaction:&markError]) {
                OCTLogError(@"the database made anew does not name %@ (%@); a start takes it in as any copy", kept, markError);
            }
        }

        [strongSelf createSettingsStorage];
        // KHANDAQ (GRP-16, task 48): the groups this device knows to have topics, by their labels alone, before a
        // row of the profile is stored.
        [OCTForumTopicPlaces readGroupsWithTopicsInRealm:self->_realm];
        // A walk of the rows stored before a label that the profile left, as the app went, goes on where it stopped.
        if ([OCTForumTopicPlaces walksWaitInRealm:self->_realm]) {
            [self keepTopicTimesInBackground];
        }
    });

    // KHANDAQ (docs/KEEP-HISTORY.md): no realm manager over a database left as it is.
    if (stopError) {
        if (error) {
            *error = stopError;
        }
        return nil;
    }

    // KHANDAQ (crash fix): a few legacy group-file helpers query via RLMObject CLASS methods
    // (`+objectsWithPredicate:`) which hit the DEFAULT Realm — not our encrypted `self.realm`. They run
    // on background (Tox file-transfer) threads, where `self.realm` (confined to the init thread) isn't
    // reachable, so they were always no-ops against an empty default realm. After bumping the schema
    // (isSavedMessages/isCaption), the stale on-disk `default.realm` from an older build needed a
    // migration the default config didn't provide → `+[RLMRealm defaultRealm]` THREW → the app crashed
    // on ANY group file transfer (send photo/voice, retry) on a real device (fresh sims have no stale
    // default.realm, hence no repro). Make the default config self-healing (it holds no real data) so
    // `defaultRealm` always opens cleanly; the helpers keep their prior harmless no-op behaviour.
    // KHANDAQ (15.12.2026, MED-18): those helpers run on the main thread now, where the Realm lives (the file transfer
    // hands every block to it), and read `self.realm`: nothing here reads the default Realm any more.
    RLMRealmConfiguration *defaultConfig = [RLMRealmConfiguration defaultConfiguration];
    defaultConfig.schemaVersion = kCurrentSchemeVersion;
    defaultConfig.deleteRealmIfMigrationNeeded = YES;
    [RLMRealmConfiguration setDefaultConfiguration:defaultConfig];

    [self convertAllCallsToMessages];

    return self;
}

- (void)dealloc
{
    // KHANDAQ (GRP-16, task 48): the walk stops before its next write, and the write it may be in ends before the
    // profile may go. Nothing of the walk waits for this thread, so the wait ends.
    _topicWalk.stopped = YES;
    if (_topicWalkQueue != nil && dispatch_get_specific(&kOCTRealmManagerTopicWalkQueueKey) == NULL) {
        dispatch_sync(_topicWalkQueue, ^{});
    }
}

#pragma mark -  The walk of the rows of a group stored before its label

/// KHANDAQ (GRP-16, task 48): the walk of the rows stored before a label, after a write of a row of the group of the
/// chat `chatId` that put the label of the group.
- (void)walkTopicTimesIfWantedOfChat:(nullable NSString *)chatId
{
    if ([OCTForumTopicPlaces takeWalkWantedOfChat:chatId]) {
        [self keepTopicTimesInBackground];
    }
}

/// The walks that wait in the profile, in the background: the configuration of the profile and the mark of the walk go
/// to its queue, nothing of the realm of this manager.
- (void)keepTopicTimesInBackground
{
    RLMRealmConfiguration *configuration = self.realm.configuration;
    OCTRealmManagerTopicWalk *walk = self.topicWalk;
    if (configuration == nil || walk == nil || walk.stopped) {
        return;
    }
    dispatch_async(self.topicWalkQueue, ^{
        [OCTRealmManager walkTopicTimesWithConfiguration:configuration walk:walk];
    });
}

/// The walks of the rows of groups stored before their labels, one write after another (OCTForumTopicPlaces
/// keepTimesOfWaitingRowsInRealm:), each in a realm of the profile of its own, let go of after it, with a pause between
/// two for the writes of the app, until none waits or the walk is stopped. Nothing of the realm manager or of the main
/// thread is waited for.
+ (void)walkTopicTimesWithConfiguration:(RLMRealmConfiguration *)configuration walk:(OCTRealmManagerTopicWalk *)walk
{
    while (! walk.stopped) {
        BOOL more = NO;
        @autoreleasepool {
            NSError *error = nil;
            RLMRealm *realm = [RLMRealm realmWithConfiguration:configuration error:&error];
            if (realm == nil) {
                OCTLogWarn(@"the walk of the rows stored before a label: the profile did not open (%@)", error);
                return;
            }
            more = [OCTForumTopicPlaces keepTimesOfWaitingRowsInRealm:realm];
            [realm invalidate];
        }
        if (! more) {
            return;
        }
        usleep(kOCTTopicWalkPauseMicroseconds);
    }
}

#pragma mark -  Public

- (NSURL *)realmFileURL
{
    return self.realm.configuration.fileURL;
}

#pragma mark -  Basic methods

- (id)objectWithUniqueIdentifier:(NSString *)uniqueIdentifier class:(Class)class
{
    NSParameterAssert(uniqueIdentifier);
    NSParameterAssert(class);

    __block OCTObject *object = nil;
    void (^read)(void) = ^{
        object = [class objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
    };
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): on the queue already (the write that places a row of a caption asks
    // the groups of the session whether it names its author, which look its file up here) the read goes on at once,
    // as a read of the profile's values does (ngcValueForKey:): a dispatch_sync onto the queue it runs on would never
    // return.
    if (dispatch_get_specific(&kOCTRealmManagerQueueKey) == (__bridge void *)self) {
        read();
    }
    else {
        dispatch_sync(self.queue, read);
    }

    return object;
}

- (nullable NSString *)ngcValueForKey:(NSString *)key
{
    if (key.length == 0) {
        return nil;
    }

    __block NSString *value = nil;
    void (^read)(void) = ^{
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        // Copied out while still inside the queue: the row is a live Realm object and must not
        // escape to a caller that might read it on another thread.
        value = row ? [row.value copy] : nil;
    };
    // KHANDAQ (GRP-16): on the queue already (the write that places a row asks the groups of the session, which read
    // here) the read goes on at once: a dispatch_sync onto the queue it runs on would never return.
    if (dispatch_get_specific(&kOCTRealmManagerQueueKey) == (__bridge void *)self) {
        read();
    }
    else {
        dispatch_sync(self.queue, read);
    }
    return value;
}

- (BOOL)setNgcValue:(NSString *)value forKey:(NSString *)key
{
    if (key.length == 0 || value == nil) {
        return NO;
    }

    __block BOOL ok = NO;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        if (row) {
            row.value = value;
        }
        else {
            row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = key;
            row.value = value;
            [self.realm addObject:row];
        }
        [self.realm commitWriteTransaction];

        // Read back rather than trust the write. Everything this table holds is security state, and
        // a silent failure here degrades to "nobody can be verified" — which looks exactly like a
        // network of old clients and would go unnoticed.
        OCTNgcKeyValue *check = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        ok = check != nil && [check.value isEqualToString:value];
    });
    return ok;
}

- (NSDictionary<NSString *, NSString *> *)ngcValuesWithKeyPrefix:(NSString *)prefix
{
    NSMutableDictionary<NSString *, NSString *> *values = [NSMutableDictionary new];
    if (prefix.length == 0) {
        return values;
    }

    dispatch_sync(self.queue, ^{
        RLMResults *rows = [OCTNgcKeyValue objectsInRealm:self.realm where:@"uniqueIdentifier BEGINSWITH %@", prefix];
        for (OCTNgcKeyValue *row in rows) {
            // Copied while still inside the queue, as -ngcValueForKey: does.
            if (row.uniqueIdentifier.length > 0 && row.value != nil) {
                values[[row.uniqueIdentifier copy]] = [row.value copy];
            }
        }
    });
    return values;
}

- (void)removeNgcValueForKey:(NSString *)key
{
    if (key.length == 0) {
        return;
    }

    dispatch_sync(self.queue, ^{
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        if (row == nil) {
            return;
        }
        [self.realm beginWriteTransaction];
        [self.realm deleteObject:row];
        [self.realm commitWriteTransaction];
    });
}

- (BOOL)applyNgcValues:(NSDictionary<NSString *, NSString *> *)values removingKeys:(NSArray<NSString *> *)removedKeys
{
    if (values.count == 0 && removedKeys.count == 0) {
        return YES;
    }

    __block BOOL ok = NO;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        for (NSString *key in removedKeys) {
            if (key.length == 0 || values[key] != nil) {
                continue;
            }

            OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];

            if (row) {
                [self.realm deleteObject:row];
            }
        }

        for (NSString *key in values) {
            if (key.length == 0) {
                continue;
            }

            NSString *value = values[key];
            OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];

            if (row) {
                if (! [row.value isEqualToString:value]) {
                    row.value = value;
                }
            }
            else {
                row = [OCTNgcKeyValue new];
                row.uniqueIdentifier = key;
                row.value = value;
                [self.realm addObject:row];
            }
        }

        NSError *commitError = nil;

        if (! [self.realm commitWriteTransaction:&commitError]) {
            OCTLogWarn(@"key-value rows not written: %@", commitError);

            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
            return;
        }

        // Read back, as -setNgcValue:forKey: does.
        ok = YES;

        for (NSString *key in values) {
            OCTNgcKeyValue *check = key.length > 0 ? [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key] : nil;

            if (key.length > 0 && (check == nil || ! [check.value isEqualToString:values[key]])) {
                ok = NO;
                break;
            }
        }
    });
    return ok;
}

- (RLMResults *)objectsWithClass:(Class)class predicate:(NSPredicate *)predicate
{
    NSParameterAssert(class);

    __block RLMResults *results;

    dispatch_sync(self.queue, ^{
        results = [class objectsInRealm:self.realm withPredicate:predicate];
    });

    return results;
}

- (void)updateObject:(OCTObject *)object withBlock:(void (^)(id theObject))updateBlock
{
    NSParameterAssert(object);
    NSParameterAssert(updateBlock);

    // OCTLogInfo(@"updateObject %@", object);

    dispatch_sync(self.queue, ^{
        // KHANDAQ: skip if the object was deleted/invalidated — e.g. its group/chat was left or
        // removed while a file transfer was still updating its progress. Modifying an invalidated
        // Realm object throws and crashed the app ("выход/удалить группу во время отправки фото").
        if (object.isInvalidated) {
            return;
        }

        [self.realm beginWriteTransaction];

        updateBlock(object);

        // KHANDAQ (GRP-16, task 48): a row of a group with topics keeps its times as they stand after the change (a
        // member's file is dated by its offer after it is stored).
        if ([object isKindOfClass:[OCTMessageAbstract class]]) {
            [OCTForumTopicPlaces keepTimesOfRow:(OCTMessageAbstract *)object realm:self.realm];
        }

        [self.realm commitWriteTransaction];
    });
}

- (void)updateObjectsWithClass:(Class)class
                     predicate:(NSPredicate *)predicate
                   updateBlock:(void (^)(id theObject))updateBlock
{
    NSParameterAssert(class);
    NSParameterAssert(updateBlock);

    // OCTLogInfo(@"updating objects of class %@ with predicate %@", NSStringFromClass(class), predicate);

    dispatch_sync(self.queue, ^{
        RLMResults *results = [class objectsInRealm:self.realm withPredicate:predicate];

        [self.realm beginWriteTransaction];
        for (id object in results) {
            updateBlock(object);
        }
        [self.realm commitWriteTransaction];
    });
}

- (void)addObject:(OCTObject *)object
{
    NSParameterAssert(object);

    // OCTLogInfo(@"add object %@", object);

    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        [self.realm addObject:object];

        [self.realm commitWriteTransaction];
    });
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): a row of the group of `chat`, added with where it
/// stands, put in the write that adds it (OCTForumTopicPlaces): what decides it is set on the row before.
- (void)addPlacedMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    NSParameterAssert(message);
    NSParameterAssert(chat);

    // KHANDAQ (GRP-16, task 48): the chat of the row, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.isInvalidated ? nil : chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        [OCTForumTopicPlaces placeRow:message inChat:chat realm:self.realm];
        [self.realm addObject:message];

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });
}

- (void)deleteObject:(OCTObject *)object
{
    NSParameterAssert(object);

    // OCTLogInfo(@"delete object %@", object);

    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        [self.realm deleteObject:object];

        [self.realm commitWriteTransaction];
    });
}

#pragma mark -  Other methods

/// The configuration every open of a profile's file uses: -createRealmWithFileURL:encryptionKey:error: and the
/// compaction before it (KHANDAQ, task 48).
+ (RLMRealmConfiguration *)configurationWithFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey
{
    RLMRealmConfiguration *configuration = [RLMRealmConfiguration defaultConfiguration];
    configuration.fileURL = fileURL;
    configuration.schemaVersion = kCurrentSchemeVersion;
    // KHANDAQ (0.2.57): the copy of the default configuration carries deleteRealmIfMigrationNeeded, which init
    // sets for the stray default.realm once the first profile of the process is open. Realm then deletes, not
    // migrates, a profile of an older schema opened after that one (switching profiles, logging in again),
    // and the migration block is never run. A profile always migrates; a file Realm cannot open is moved
    // aside by init.
    configuration.deleteRealmIfMigrationNeeded = NO;
    configuration.migrationBlock = [self realmMigrationBlock];
    configuration.encryptionKey = encryptionKey;

    return configuration;
}

+ (BOOL)compactDatabaseIfNeededAtURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey
{
    NSString *path = fileURL.path;
    // Before anything reads the file, keeping the file it replaces (docs/KEEP-HISTORY.md).
    [self putBackUnfinishedCompactionAtURL:fileURL encryptionKey:encryptionKey];

    const unsigned long long sizeBefore = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil].fileSize;

    if (sizeBefore < kOCTCompactionMinimumFileSize) {
        return NO;
    }

    // A profile of another schema is left to the open, which migrates it as it did.
    NSError *error = nil;
    const uint64_t version = [RLMRealm schemaVersionAtURL:fileURL encryptionKey:encryptionKey error:&error];

    if (error || version != kCurrentSchemeVersion) {
        OCTLogInfo(@"compaction: the profile is left as it is (schema %llu, error %@)", version, error);
        return NO;
    }

    // A compaction the app did not live through left its mark: after kOCTCompactionMaxUnfinished of them the file is
    // left as it is, and the start goes on as it did before task 48.
    NSString *markPath = [path stringByAppendingString:kOCTCompactionMarkSuffix];
    const NSInteger unfinished = [[NSString stringWithContentsOfFile:markPath encoding:NSUTF8StringEncoding error:nil] integerValue];

    if (unfinished >= kOCTCompactionMaxUnfinished) {
        OCTLogWarn(@"compaction: %ld of them did not end; the profile is left as it is", (long)unfinished);
        return NO;
    }

    __block BOOL compacting = NO;
    __block NSUInteger countedBytes = 0;
    __block NSUInteger usedBytes = 0;
    RLMRealmConfiguration *configuration = [self configurationWithFileURL:fileURL encryptionKey:encryptionKey];
    // Realm asks only when it opens the file afresh, and with the file open anywhere else (another Realm of it alive,
    // in this process or another) it leaves it as it is. It counts the file as far as its data may reach: less than
    // the file once Realm has moved the data toward the start itself, which the file shows from its next open.
    configuration.shouldCompactOnLaunch = ^BOOL(NSUInteger totalBytes, NSUInteger bytesUsed) {
        countedBytes = totalBytes;
        usedBytes = bytesUsed;
        compacting = totalBytes >= kOCTCompactionMinimumFileSize && bytesUsed <= totalBytes / 2
            && OCTCompactionFitsInMemory(totalBytes);
        return compacting;
    };

    // The file as it was stays beside it until the compaction has ended (OCTPutBackFileOfUnfinishedCompaction).
    NSString *originalPath = [path stringByAppendingString:kOCTCompactionOriginalSuffix];

    if (link(path.fileSystemRepresentation, originalPath.fileSystemRepresentation) != 0) {
        OCTLogWarn(@"compaction: the file as it was cannot be kept beside it (errno %d); the profile is left as it is", errno);
        return NO;
    }

    const CFAbsoluteTime started = CFAbsoluteTimeGetCurrent();
    [[NSString stringWithFormat:@"%ld", (long)(unfinished + 1)] writeToFile:markPath
                                                                  atomically:YES
                                                                    encoding:NSUTF8StringEncoding
                                                                       error:nil];

    NSError *openError = nil;

    @autoreleasepool {
        RLMRealm *realm = [RLMRealm realmWithConfiguration:configuration error:&openError];
        [realm invalidate];
    }

    if (openError) {
        // Whatever the compaction did to the file, the file as it was goes back.
        OCTPutBackFileOfUnfinishedCompaction(path);
    }
    else {
        unlink(originalPath.fileSystemRepresentation);
    }

    [[NSFileManager defaultManager] removeItemAtPath:markPath error:nil];

    if (openError) {
        OCTLogWarn(@"compaction: the profile did not open: %@", openError);
        return NO;
    }

    const unsigned long long sizeAfter = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil].fileSize;
    OCTLogInfo(@"compaction: %@, file %llu -> %llu bytes, %lu in use of %lu Realm counts, %.2f s",
               compacting ? @"done" : @"not needed",
               sizeBefore,
               sizeAfter,
               (unsigned long)usedBytes,
               (unsigned long)countedBytes,
               CFAbsoluteTimeGetCurrent() - started);

    return compacting && sizeAfter < sizeBefore;
}

+ (RLMRealm *)createRealmWithFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey error:(NSError **)error
{
    RLMRealmConfiguration *configuration = [self configurationWithFileURL:fileURL encryptionKey:encryptionKey];

    RLMRealm *realm = [RLMRealm realmWithConfiguration:configuration error:error];

    if (! realm && error) {
        OCTLogInfo(@"Cannot create Realm, error %@", *error);
    }

    return realm;
}

- (void)createSettingsStorage
{
    _settingsStorage = [OCTSettingsStorageObject objectInRealm:self.realm
                                                 forPrimaryKey:kSettingsStorageObjectPrimaryKey];

    if (! _settingsStorage) {
        OCTLogInfo(@"no _settingsStorage, creating it");
        _settingsStorage = [OCTSettingsStorageObject new];
        _settingsStorage.uniqueIdentifier = kSettingsStorageObjectPrimaryKey;

        [self.realm beginWriteTransaction];
        [self.realm addObject:_settingsStorage];
        [self.realm commitWriteTransaction];
    }
}

- (OCTFriend *)friendWithPublicKey:(NSString *)publicKey
{
    NSAssert(publicKey, @"Public key should be non-empty.");
    __block OCTFriend *friend;

    dispatch_sync(self.queue, ^{
        friend = [[OCTFriend objectsInRealm:self.realm where:@"publicKey == %@", publicKey] firstObject];
    });

    return friend;
}

- (OCTChat *)getOrCreateChatWithFriend:(OCTFriend *)friend
{
    __block OCTChat *chat = nil;

    dispatch_sync(self.queue, ^{
        // TODO add this (friends.@count == 1) condition. Currentry Realm doesn't support collection queries
        // See https://github.com/realm/realm-cocoa/issues/1490
        chat = [[OCTChat objectsInRealm:self.realm where:@"ANY friends == %@", friend] firstObject];

        if (chat) {
            return;
        }

        OCTLogInfo(@"creating chat with friend %@", friend);

        chat = [OCTChat new];
        chat.lastActivityDateInterval = [[NSDate date] timeIntervalSince1970];

        [self.realm beginWriteTransaction];

        [self.realm addObject:chat];
        [chat.friends addObject:friend];

        [self.realm commitWriteTransaction];
    });

    return chat;
}

- (OCTChat *)getOrCreateSavedMessagesChat
{
    __block OCTChat *chat = nil;

    dispatch_sync(self.queue, ^{
        // The saved-messages chat is flagged explicitly so it can't be confused with a 1:1 chat
        // whose friend was deleted (that one is also friend-less).
        RLMResults *flagged = [OCTChat objectsInRealm:self.realm where:@"isSavedMessages == YES"];
        if (flagged.count > 0) {
            chat = [flagged firstObject];
            return;
        }

        chat = [OCTChat new];
        chat.isSavedMessages = YES;
        chat.lastActivityDateInterval = [[NSDate date] timeIntervalSince1970];

        [self.realm beginWriteTransaction];
        [self.realm addObject:chat];
        [self.realm commitWriteTransaction];
    });

    return chat;
}

- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text toChat:(OCTChat *)chat
{
    return [self addSavedTextMessage:text msgv3HashHex:nil toChat:chat];
}

- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text
                               msgv3HashHex:(nullable NSString *)msgv3HashHex
                                     toChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text ?: @"";
    messageText.isDelivered = YES;
    messageText.type = OCTToxMessageTypeNormal;
    // KHANDAQ (16.12.2026): the caption of an album kept in Saved Messages keeps the tag of its caption, as a caption
    // sent with it keeps it.
    if (msgv3HashHex.length == 64 && [msgv3HashHex rangeOfCharacterFromSet:[[NSCharacterSet
            characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet]].location == NSNotFound) {
        messageText.msgv3HashHex = msgv3HashHex.uppercaseString;
    }

    OCTMessageAbstract *message = [self addMessageAbstractWithChat:chat sender:nil messageText:messageText messageFile:nil messageCall:nil tssent:0 tsrcvd:0];
    [self markSavedChatRead:chat upTo:message];
    return message;
}

- (void)markMessageAsCaption:(OCTMessageAbstract *)message
{
    if (! message) {
        return;
    }
    [self updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.isCaption = YES;
    }];
}

// Saved Messages are always your own — never let them count as "unread" in the chats badge.
- (void)markSavedChatRead:(OCTChat *)chat upTo:(OCTMessageAbstract *)message
{
    if (! message) {
        return;
    }
    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastReadDateInterval = message.dateInterval;
    }];
}

- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                               toChat:(OCTChat *)chat
{
    return [self addSavedFileMessageWithPath:filePath
                                    fileName:fileName
                                    fileSize:fileSize
                                     fileUTI:fileUTI
                                   fileIdHex:nil
                                      toChat:chat];
}

- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                          fileIdHex:(nullable NSString *)fileIdHex
                                               toChat:(OCTChat *)chat
{
    NSParameterAssert(filePath);
    NSParameterAssert(chat);

    OCTMessageFile *messageFile = [OCTMessageFile new];
    messageFile.internalFileNumber = kOCTToxFileNumberFailure;
    messageFile.fileType = OCTMessageFileTypeReady;
    messageFile.fileSize = fileSize;
    messageFile.fileName = fileName;
    [messageFile internalSetFilePath:filePath];
    messageFile.fileUTI = fileUTI;
    // KHANDAQ (task 30): a circle kept in Saved Messages keeps its tag, as the id a file sent with it keeps.
    if (fileIdHex.length == 64 && [fileIdHex rangeOfCharacterFromSet:[[NSCharacterSet
            characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet]].location == NSNotFound) {
        messageFile.fileIdHex = fileIdHex.uppercaseString;
    }

    OCTMessageAbstract *message = [self addMessageAbstractWithChat:chat sender:nil messageText:nil messageFile:messageFile messageCall:nil tssent:0 tsrcvd:0];
    [self markSavedChatRead:chat upTo:message];
    return message;
}

- (OCTChat *)chatWithGroupNumber:(uint32_t)groupNumber
{
    __block OCTChat *chat = nil;

    dispatch_sync(self.queue, ^{
        chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];
    });

    return chat;
}

- (OCTChat *)chatWithGroupChatIdHex:(NSString *)chatIdHex
{
    NSAssert(chatIdHex.length > 0, @"Group chat id hex should be non-empty.");
    __block OCTChat *chat = nil;
    NSString *normalized = chatIdHex.uppercaseString;

    dispatch_sync(self.queue, ^{
        chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupChatIdHex ==[c] %@", normalized] firstObject];
    });

    return chat;
}

- (RLMResults *)groupChats
{
    __block RLMResults *chats = nil;

    dispatch_sync(self.queue, ^{
        chats = [OCTChat objectsInRealm:self.realm where:@"isGroup == YES"];
    });

    return chats;
}

- (NSArray<OCTChat *> *)groupChatsSnapshot
{
    __block NSMutableArray<OCTChat *> *snapshot = [NSMutableArray array];

    dispatch_sync(self.queue, ^{
        RLMResults *results = [OCTChat objectsInRealm:self.realm where:@"isGroup == YES"];
        NSUInteger count = results.count;

        for (NSUInteger idx = 0; idx < count; idx++) {
            [snapshot addObject:results[idx]];
        }
    });

    return snapshot;
}

- (OCTChat *)getOrCreateGroupChatWithGroupNumber:(uint32_t)groupNumber
                                      chatIdHex:(NSString *)chatIdHex
                                      groupName:(NSString *)groupName
                                   privacyState:(OCTToxGroupPrivacyState)privacyState
{
    NSParameterAssert(chatIdHex);

    __block OCTChat *chat = nil;

    dispatch_sync(self.queue, ^{
        chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

        if (! chat && chatIdHex.length > 0) {
            NSString *normalized = chatIdHex.uppercaseString;
            chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupChatIdHex ==[c] %@", normalized] firstObject];
        }

        if (chat) {
            [self.realm beginWriteTransaction];
            chat.groupNumber = (int32_t)groupNumber;
            // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 4): a group left with its history and joined again is
            // the same chat, ours again.
            OCTNgcKeyValue *left = [OCTNgcKeyValue objectInRealm:self.realm
                                                   forPrimaryKey:[kOCTGroupLeftKeyPrefix stringByAppendingString:chat.uniqueIdentifier]];
            if (left) {
                [self.realm deleteObject:left];
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 39): in the group again, the line of its removal goes
            // with the mark of a group left.
            OCTNgcKeyValue *out = [OCTNgcKeyValue objectInRealm:self.realm
                                                  forPrimaryKey:[kOCTGroupOutKeyPrefix stringByAppendingString:chat.uniqueIdentifier]];
            if (out) {
                [self.realm deleteObject:out];
            }
            if (chatIdHex.length > 0) {
                chat.groupChatIdHex = chatIdHex.uppercaseString;
            }
            if (groupName.length > 0) {
                chat.groupName = groupName;
            }
            chat.groupPrivacyState = (int32_t)privacyState;
            [self.realm commitWriteTransaction];
            return;
        }

        OCTLogInfo(@"creating group chat number=%u chatId=%@ name=%@", groupNumber, chatIdHex, groupName);

        chat = [OCTChat new];
        chat.isGroup = YES;
        chat.groupNumber = (int32_t)groupNumber;
        chat.groupChatIdHex = chatIdHex.length > 0 ? chatIdHex.uppercaseString : nil;
        chat.groupName = groupName.length > 0 ? groupName : nil;
        chat.groupPrivacyState = (int32_t)privacyState;
        chat.lastActivityDateInterval = [[NSDate date] timeIntervalSince1970];

        [self.realm beginWriteTransaction];
        [self.realm addObject:chat];
        [self.realm commitWriteTransaction];
    });

    return chat;
}

- (RLMResults *)groupPeersForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    NSAssert(chatUniqueIdentifier.length > 0, @"Chat unique identifier should be non-empty.");
    __block RLMResults *peers = nil;

    dispatch_sync(self.queue, ^{
        peers = [[OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier]
                 sortedResultsUsingKeyPath:@"peerName" ascending:YES];
    });

    return peers;
}

- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(NSString *)peerName peerRole:(OCTToxGroupRole)peerRole peerPublicKeyHex:(NSString *)peerPublicKeyHex
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];
    NSString *normalizedPubkey = peerPublicKeyHex.length > 0 ? peerPublicKeyHex.lowercaseString : nil;

    dispatch_sync(self.queue, ^{
        OCTGroupPeer *peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! peer) {
            [self.realm beginWriteTransaction];

            peer = [OCTGroupPeer new];
            peer.uniqueIdentifier = uniqueIdentifier;
            peer.chatUniqueIdentifier = chat.uniqueIdentifier;
            peer.peerId = (int32_t)peerId;
            peer.peerRole = (int32_t)peerRole;

            NSString *resolvedName = peerName;
            // KHANDAQ (#101): peerId is volatile — it changes when a member reconnects or after an app
            // restart, so a returning member gets a brand-new OCTGroupPeer with an empty name (until
            // toxcore re-syncs it) and shows the "Peer N" fallback. Inherit the last-known name from any
            // existing row in this chat with the SAME (stable) public key. The old peerId row is still
            // present here — removeGroupPeersForChat: runs only after every upsert in refreshPeersForChat.
            if (resolvedName.length == 0 && normalizedPubkey.length > 0) {
                RLMResults *known = [OCTGroupPeer objectsInRealm:self.realm where:
                                     @"chatUniqueIdentifier == %@ AND peerPublicKeyHex == %@ AND peerName != nil",
                                     chat.uniqueIdentifier, normalizedPubkey];
                for (OCTGroupPeer *candidate in known) {
                    if (candidate.peerName.length > 0) {
                        resolvedName = candidate.peerName;
                        break;
                    }
                }
            }

            if (resolvedName.length > 0) {
                peer.peerName = resolvedName;
            }

            if (normalizedPubkey.length > 0) {
                peer.peerPublicKeyHex = normalizedPubkey;
                // KHANDAQ (X-3, section 7, rule 2): muted by the key, whatever number the peer has.
                peer.peerNotificationsSilent =
                    [[self mutedMemberKeysInQueueForChatUniqueIdentifier:chat.uniqueIdentifier] containsObject:normalizedPubkey];
            }

            [self.realm addObject:peer];
            [self.realm commitWriteTransaction];
            return;
        }

        // KHANDAQ (task 48): a peer as it was writes nothing. Each join, name and role of a member came here, and an
        // empty commit is a new version of the whole profile on disk all the same.
        if (! (peerName.length > 0 && ! [peer.peerName isEqualToString:peerName])
            && peer.peerRole == (int32_t)peerRole
            && ! (normalizedPubkey.length > 0 && ! [peer.peerPublicKeyHex isEqualToString:normalizedPubkey])) {
            return;
        }

        [self.realm beginWriteTransaction];

        if (peerName.length > 0 && ! [peer.peerName isEqualToString:peerName]) {
            peer.peerName = peerName;
        }

        if (peer.peerRole != (int32_t)peerRole) {
            peer.peerRole = (int32_t)peerRole;
        }

        if (normalizedPubkey.length > 0 && ! [peer.peerPublicKeyHex isEqualToString:normalizedPubkey]) {
            // KHANDAQ (X-3, section 7, rule 2): another member took the number: their own mute, by their key.
            const BOOL muted =
                [[self mutedMemberKeysInQueueForChatUniqueIdentifier:chat.uniqueIdentifier] containsObject:normalizedPubkey];
            peer.peerPublicKeyHex = normalizedPubkey;
            peer.peerNotificationsSilent = muted;
        }

        [self.realm commitWriteTransaction];
    });
}

- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(NSString *)peerName peerRole:(OCTToxGroupRole)peerRole
{
    [self upsertGroupPeerForChat:chat peerId:peerId peerName:peerName peerRole:peerRole peerPublicKeyHex:nil];
}

- (NSSet<NSString *> *)knownGroupMemberPublicKeyHexesForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    __block NSMutableSet<NSString *> *pubkeys = [NSMutableSet set];

    dispatch_sync(self.queue, ^{
        RLMResults *peers = [OCTGroupPeer objectsInRealm:self.realm
                                                   where:@"chatUniqueIdentifier == %@ AND peerPublicKeyHex != nil",
                                                         chat.uniqueIdentifier];

        for (OCTGroupPeer *peer in peers) {
            if (peer.peerPublicKeyHex.length > 0) {
                [pubkeys addObject:peer.peerPublicKeyHex.lowercaseString];
            }
        }
    });

    return pubkeys;
}

- (void)updateGroupPeerLastSeenDateInterval:(NSTimeInterval)dateInterval forChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (dateInterval <= 0) {
        return;
    }

    NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];

    dispatch_sync(self.queue, ^{
        OCTGroupPeer *peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! peer) {
            return;
        }

        if (peer.peerLastSeenDateInterval >= dateInterval) {
            return;
        }

        [self.realm beginWriteTransaction];
        peer.peerLastSeenDateInterval = dateInterval;
        [self.realm commitWriteTransaction];
    });
}

- (NSTimeInterval)groupPeerLastSeenDateIntervalForChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    NSParameterAssert(chat);

    __block NSTimeInterval lastSeen = 0;

    dispatch_sync(self.queue, ^{
        NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];
        OCTGroupPeer *peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
        lastSeen = peer.peerLastSeenDateInterval;
    });

    return lastSeen;
}

- (NSUInteger)groupSystemMessageCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    __block NSUInteger count = 0;

    dispatch_sync(self.queue, ^{
        count = [OCTMessageAbstract objectsInRealm:self.realm
                                             where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                   chat.uniqueIdentifier].count;
    });

    return count;
}

- (NSUInteger)removeGroupSystemMessagesInChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    __block NSUInteger count = 0;

    dispatch_sync(self.queue, ^{
        RLMResults *messages = [OCTMessageAbstract objectsInRealm:self.realm
                                                            where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                                  chat.uniqueIdentifier];
        count = messages.count;

        if (count == 0) {
            return;
        }

        [self.realm beginWriteTransaction];
        [self removeMessagesWithSubmessages:messages];

        RLMResults *remaining = [OCTMessageAbstract objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];
        remaining = [remaining sortedResultsUsingDescriptors:[self lastMessageSortDescriptorsOfChat:chat]];
        chat.lastMessage = remaining.lastObject;

        [self.realm commitWriteTransaction];
    });

    return count;
}

- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(NSString *)peerName
{
    OCTGroupPeer *existingPeer = [self groupPeerForChat:chat peerId:peerId];
    OCTToxGroupRole role = existingPeer ? (OCTToxGroupRole)existingPeer.peerRole : OCTToxGroupRoleUser;

    [self upsertGroupPeerForChat:chat peerId:peerId peerName:peerName peerRole:role];
}

- (void)setGroupPeerRole:(OCTToxGroupRole)peerRole peerId:(uint32_t)peerId chat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self upsertGroupPeerForChat:chat peerId:peerId peerName:nil peerRole:peerRole];
}

- (void)setGroupNotificationsSilent:(BOOL)silent forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupNotificationsSilent = silent;
    }];
}

- (void)setGroupPeerNotificationsSilent:(BOOL)silent peerId:(uint32_t)peerId chat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self upsertGroupPeerForChat:chat peerId:peerId peerName:nil];

    NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];
    __block NSString *key = nil;

    dispatch_sync(self.queue, ^{
        OCTGroupPeer *peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! peer) {
            return;
        }

        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): a peer whose key is known is muted by the key.
        if (peer.peerPublicKeyHex.length > 0) {
            key = [peer.peerPublicKeyHex copy];
            return;
        }

        [self.realm beginWriteTransaction];
        peer.peerNotificationsSilent = silent;
        [self.realm commitWriteTransaction];
    });

    if (key.length > 0) {
        [self setGroupMemberMuted:silent publicKeyHex:key chat:chat];
    }
}

/// In the queue: the keys muted in the chat, lowercase. While the profile keeps no list for it yet, the keys of the rows
/// of its peers that say they are muted (kept by the peer number before).
- (NSMutableSet<NSString *> *)mutedMemberKeysInQueueForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm
                                          forPrimaryKey:[kOCTGroupMutedMembersKeyPrefix stringByAppendingString:chatUniqueIdentifier]];
    NSMutableSet<NSString *> *keys = [NSMutableSet set];

    if (row) {
        for (NSString *key in [row.value componentsSeparatedByString:@","]) {
            if (key.length > 0) {
                [keys addObject:key.lowercaseString];
            }
        }
        return keys;
    }

    for (OCTGroupPeer *peer in [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier]) {
        if (peer.peerNotificationsSilent && peer.peerPublicKeyHex.length > 0) {
            [keys addObject:peer.peerPublicKeyHex.lowercaseString];
        }
    }
    return keys;
}

/// In a write of the queue: every row of a peer of the chat with a key says whether that key is muted.
- (void)applyMutedMemberKeys:(NSSet<NSString *> *)keys toPeersInQueueOfChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    for (OCTGroupPeer *peer in [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier]) {
        if (peer.peerPublicKeyHex.length == 0) {
            continue;
        }
        const BOOL muted = [keys containsObject:peer.peerPublicKeyHex.lowercaseString];

        if (peer.peerNotificationsSilent != muted) {
            peer.peerNotificationsSilent = muted;
        }
    }
}

- (BOOL)isGroupMemberMutedWithPublicKeyHex:(NSString *)publicKeyHex chat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    NSString *key = publicKeyHex.lowercaseString;
    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;

    if (key.length == 0 || chatUniqueIdentifier.length == 0) {
        return NO;
    }

    __block BOOL muted = NO;
    dispatch_sync(self.queue, ^{
        muted = [[self mutedMemberKeysInQueueForChatUniqueIdentifier:chatUniqueIdentifier] containsObject:key];
    });
    return muted;
}

- (NSSet<NSString *> *)groupMutedMemberKeysForChat:(OCTChat *)chat
{
    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;

    if (chatUniqueIdentifier.length == 0) {
        return [NSSet set];
    }

    __block NSSet<NSString *> *keys = nil;
    dispatch_sync(self.queue, ^{
        keys = [[self mutedMemberKeysInQueueForChatUniqueIdentifier:chatUniqueIdentifier] copy];
    });
    return keys ?: [NSSet set];
}

- (void)setGroupMemberMuted:(BOOL)muted publicKeyHex:(NSString *)publicKeyHex chat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *key = publicKeyHex.lowercaseString;
    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;

    if (key.length == 0 || chatUniqueIdentifier.length == 0) {
        return;
    }

    dispatch_sync(self.queue, ^{
        NSMutableSet<NSString *> *keys = [self mutedMemberKeysInQueueForChatUniqueIdentifier:chatUniqueIdentifier];

        if (muted) {
            [keys addObject:key];
        }
        else {
            [keys removeObject:key];
        }

        NSString *storeKey = [kOCTGroupMutedMembersKeyPrefix stringByAppendingString:chatUniqueIdentifier];
        NSString *value = [[keys.allObjects sortedArrayUsingSelector:@selector(compare:)] componentsJoinedByString:@","];

        [self.realm beginWriteTransaction];
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:storeKey];

        if (row) {
            row.value = value;
        }
        else {
            row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = storeKey;
            row.value = value;
            [self.realm addObject:row];
        }
        [self applyMutedMemberKeys:keys toPeersInQueueOfChatUniqueIdentifier:chatUniqueIdentifier];
        [self.realm commitWriteTransaction];
    });
}

- (void)markGroupLeftKeepingHistoryForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;

    dispatch_sync(self.queue, ^{
        OCTChat *stored = [OCTChat objectInRealm:self.realm forPrimaryKey:chatUniqueIdentifier];

        if (! stored || stored.isInvalidated) {
            return;
        }

        NSString *storeKey = [kOCTGroupLeftKeyPrefix stringByAppendingString:chatUniqueIdentifier];

        [self.realm beginWriteTransaction];
        stored.groupNumber = -1;

        if (! [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:storeKey]) {
            OCTNgcKeyValue *row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = storeKey;
            row.value = @"1";
            [self.realm addObject:row];
        }
        [self.realm commitWriteTransaction];
    });
}

- (BOOL)isGroupLeftForChat:(OCTChat *)chat
{
    NSString *chatUniqueIdentifier = chat.isInvalidated ? nil : chat.uniqueIdentifier;

    if (chatUniqueIdentifier.length == 0) {
        return NO;
    }

    __block BOOL left = NO;
    dispatch_sync(self.queue, ^{
        left = [OCTNgcKeyValue objectInRealm:self.realm
                               forPrimaryKey:[kOCTGroupLeftKeyPrefix stringByAppendingString:chatUniqueIdentifier]] != nil;
    });
    return left;
}

- (nullable NSString *)groupOutLineForChat:(OCTChat *)chat
{
    NSString *chatUniqueIdentifier = chat.isInvalidated ? nil : chat.uniqueIdentifier;

    if (chatUniqueIdentifier.length == 0) {
        return nil;
    }
    return [self ngcValueForKey:[kOCTGroupOutKeyPrefix stringByAppendingString:chatUniqueIdentifier]];
}

- (BOOL)setGroupOutLine:(NSString *)line forChat:(OCTChat *)chat
{
    NSString *chatUniqueIdentifier = chat.isInvalidated ? nil : chat.uniqueIdentifier;

    if (chatUniqueIdentifier.length == 0 || line.length == 0) {
        return NO;
    }
    return [self setNgcValue:line forKey:[kOCTGroupOutKeyPrefix stringByAppendingString:chatUniqueIdentifier]];
}

- (void)setGroupPeerPrivateLastReadDateInterval:(NSTimeInterval)interval peerId:(uint32_t)peerId chat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self upsertGroupPeerForChat:chat peerId:peerId peerName:nil];

    NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];

    dispatch_sync(self.queue, ^{
        OCTGroupPeer *peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! peer) {
            return;
        }

        [self.realm beginWriteTransaction];
        peer.privateLastReadDateInterval = interval;
        [self.realm commitWriteTransaction];
    });
}

// KHANDAQ (#54): clear the in-group private-message unread count for the WHOLE chat by stamping every
// stored peer row's read date. Robust to NGC peer-id churn — a private message kept under a peer's
// OLD (volatile) peer id used to stay "unread" forever because reading marked only the peer's CURRENT
// id. Sweeping all peer rows covers the historical ids too, so the count reliably reaches zero.
- (void)markAllGroupPrivateThreadsReadForChat:(OCTChat *)chat dateInterval:(NSTimeInterval)interval
{
    NSParameterAssert(chat);

    dispatch_sync(self.queue, ^{
        RLMResults *peers = [OCTGroupPeer objectsInRealm:self.realm
                                                   where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];

        if (peers.count == 0) {
            return;
        }

        [self.realm beginWriteTransaction];
        for (OCTGroupPeer *peer in peers) {
            peer.privateLastReadDateInterval = interval;
        }
        [self.realm commitWriteTransaction];
    });
}

- (int32_t)unreadPrivateMessageCountForPeerId:(uint32_t)peerId chat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    OCTGroupPeer *peer = [self groupPeerForChat:chat peerId:peerId];
    // KHANDAQ (inbox #79, 29.11.2026): a private message is read once its group is: it stands in the group's feed, and
    // opening the group marks it read (ChatGroupController.updateLastReadDate). The mark of the peer row alone was not
    // enough. The row is of a volatile peer number: refreshPeersForChat drops it when toxcore lists the number no more,
    // and makes it again, with no mark, when toxcore gives the number back to the member or to the next one who joins.
    // Every private message kept under that number then counted again, and the row of a group read a minute before
    // showed 3, then 2, as its members came and went (Khandaq Community, iPhone 1.4.34). The moment goes as an
    // NSNumber: NSPredicate keeps a %f as a float, whose steps are 128 s at today's times.
    NSTimeInterval lastRead = MAX(peer ? peer.privateLastReadDateInterval : 0, chat.lastReadDateInterval);

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND groupPrivatePeerId == %u AND groupSenderPeerId == %u AND dateInterval > %@",
                              chat.uniqueIdentifier, peerId, peerId, @(lastRead)];

    __block int32_t count = 0;

    dispatch_sync(self.queue, ^{
        count = (int32_t)[OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate].count;
    });

    return count;
}

- (nullable OCTGroupPeer *)groupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    NSParameterAssert(chat);

    NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];

    __block OCTGroupPeer *peer = nil;

    dispatch_sync(self.queue, ^{
        peer = [OCTGroupPeer objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
    });

    return peer;
}

- (void)removeGroupPeersForChat:(OCTChat *)chat notInPeerIds:(NSSet<NSNumber *> *)peerIds
{
    NSParameterAssert(chat);

    dispatch_sync(self.queue, ^{
        RLMResults *peers = [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];

        [self.realm beginWriteTransaction];

        for (OCTGroupPeer *peer in peers) {
            NSNumber *peerIdNumber = @(peer.peerId);

            if (! [peerIds containsObject:peerIdNumber]) {
                [self.realm deleteObject:peer];
            }
        }

        [self.realm commitWriteTransaction];
    });
}

#pragma mark - Group members known by key (inbox #50)

- (RLMResults *)groupMembersForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    NSAssert(chatUniqueIdentifier.length > 0, @"Chat unique identifier should be non-empty.");
    __block RLMResults *members = nil;

    dispatch_sync(self.queue, ^{
        members = [OCTGroupMember objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier];
    });

    return members;
}

- (NSString *)groupMemberIdentifierForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier publicKeyHex:(NSString *)publicKeyHex
{
    return [NSString stringWithFormat:@"%@:%@", chatUniqueIdentifier, publicKeyHex.lowercaseString];
}

- (void)rememberGroupMembers:(NSArray<NSDictionary *> *)members forChat:(OCTChat *)chat at:(NSTimeInterval)dateInterval
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;

    if (members.count == 0 || chatUniqueIdentifier.length == 0) {
        return;
    }

    dispatch_sync(self.queue, ^{
        BOOL writing = NO;

        for (NSDictionary *entry in members) {
            NSString *publicKeyHex = [entry[@"publicKeyHex"] lowercaseString];

            if (publicKeyHex.length != 64) {
                continue;
            }

            NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chatUniqueIdentifier
                                                                               publicKeyHex:publicKeyHex];
            OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
            NSString *name = entry[@"name"];
            NSNumber *role = entry[@"role"];
            const BOOL online = [entry[@"online"] boolValue];
            // A name of now; a role toxcore gave; seen online, to the minute: the dossier says how long ago in minutes.
            const BOOL renamed = name.length > 0 && ! [member.name isEqualToString:name];
            const BOOL roleChanged = member != nil && role != nil && member.role != role.intValue;
            const BOOL seen = online && dateInterval - member.lastSeenDateInterval >= 60.0;
            // KHANDAQ (docs/NETWORK.md C6 rule 36): and the first time it is seen online, whatever the minute says.
            const BOOL firstSeen = online && dateInterval > 0 && member.firstSeenDateInterval <= 0;

            if (member && ! renamed && ! roleChanged && ! seen && ! firstSeen) {
                continue;
            }

            if (! writing) {
                [self.realm beginWriteTransaction];
                writing = YES;
            }

            if (! member) {
                member = [OCTGroupMember new];
                member.uniqueIdentifier = uniqueIdentifier;
                member.chatUniqueIdentifier = chatUniqueIdentifier;
                member.publicKeyHex = publicKeyHex;
                member.role = role != nil ? role.intValue : (int32_t)OCTToxGroupRoleUser;
                [self.realm addObject:member];
            }

            if (renamed) {
                member.name = name;
            }

            if (roleChanged) {
                member.role = role.intValue;
            }

            if (seen) {
                member.lastSeenDateInterval = dateInterval;
            }

            if (firstSeen) {
                member.firstSeenDateInterval = dateInterval;
            }
        }

        if (writing) {
            [self.realm commitWriteTransaction];
        }
    });
}

- (NSTimeInterval)groupMemberFirstSeenDateIntervalForChat:(OCTChat *)chat publicKeyHex:(NSString *)publicKeyHex
{
    NSParameterAssert(chat);

    if (publicKeyHex.length != 64 || chat.uniqueIdentifier.length == 0) {
        return 0;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chat.uniqueIdentifier
                                                                       publicKeyHex:publicKeyHex];
    __block NSTimeInterval firstSeen = 0;

    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
        firstSeen = member ? member.firstSeenDateInterval : 0;
    });

    return firstSeen;
}

- (void)noteGroupMemberSeenWithPublicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat at:(NSTimeInterval)dateInterval
{
    NSParameterAssert(chat);

    if (publicKeyHex.length != 64 || chat.uniqueIdentifier.length == 0) {
        return;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chat.uniqueIdentifier publicKeyHex:publicKeyHex];

    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! member || member.lastSeenDateInterval >= dateInterval) {
            return;
        }

        [self.realm beginWriteTransaction];
        member.lastSeenDateInterval = dateInterval;
        [self.realm commitWriteTransaction];
    });
}

- (void)forgetGroupMemberWithPublicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (publicKeyHex.length != 64 || chat.uniqueIdentifier.length == 0) {
        return;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chat.uniqueIdentifier publicKeyHex:publicKeyHex];

    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! member) {
            return;
        }

        [self.realm beginWriteTransaction];
        [self.realm deleteObject:member];
        [self.realm commitWriteTransaction];
    });
}

- (void)forgetGroupMemberFirstSeenWithPublicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (publicKeyHex.length != 64 || chat.uniqueIdentifier.length == 0) {
        return;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chat.uniqueIdentifier publicKeyHex:publicKeyHex];

    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! member || member.firstSeenDateInterval <= 0) {
            return;
        }

        [self.realm beginWriteTransaction];
        member.firstSeenDateInterval = 0;
        [self.realm commitWriteTransaction];
    });
}

- (BOOL)setGroupMemberHidesOnline:(BOOL)hidesOnline
          forChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
                     publicKeyHex:(NSString *)publicKeyHex
{
    if (publicKeyHex.length != 64 || chatUniqueIdentifier.length == 0) {
        return NO;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chatUniqueIdentifier publicKeyHex:publicKeyHex];

    __block BOOL found = NO;
    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        if (! member) {
            return;
        }
        found = YES;
        if (member.hidesOnline == hidesOnline) {
            return;
        }

        [self.realm beginWriteTransaction];
        member.hidesOnline = hidesOnline;
        [self.realm commitWriteTransaction];
    });
    return found;
}

- (NSNumber *)groupMemberHidesOnlineForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
                                               publicKeyHex:(NSString *)publicKeyHex
{
    if (publicKeyHex.length != 64 || chatUniqueIdentifier.length == 0) {
        return nil;
    }

    NSString *uniqueIdentifier = [self groupMemberIdentifierForChatUniqueIdentifier:chatUniqueIdentifier publicKeyHex:publicKeyHex];

    __block NSNumber *hides = nil;
    dispatch_sync(self.queue, ^{
        OCTGroupMember *member = [OCTGroupMember objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];
        hides = member ? @(member.hidesOnline) : nil;
    });
    return hides;
}

- (NSArray<NSString *> *)groupMemberKeysHidingOnlineForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    if (chatUniqueIdentifier.length == 0) {
        return @[];
    }

    NSMutableArray<NSString *> *keys = [NSMutableArray new];
    dispatch_sync(self.queue, ^{
        RLMResults *members = [OCTGroupMember objectsInRealm:self.realm
                                                       where:@"chatUniqueIdentifier == %@ AND hidesOnline == YES", chatUniqueIdentifier];
        for (OCTGroupMember *member in members) {
            if (member.publicKeyHex.length > 0) {
                [keys addObject:member.publicKeyHex];
            }
        }
    });
    return keys;
}

- (BOOL)storeGroupPeers:(NSArray<NSDictionary *> *)entries
                forChat:(OCTChat *)chat
              peerCount:(int32_t)peerCount
                 seenAt:(NSTimeInterval)dateInterval
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;
    __block BOOL writing = NO;

    dispatch_sync(self.queue, ^{
        RLMResults *stored = [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier];
        NSMutableDictionary<NSString *, OCTGroupPeer *> *peersById = [NSMutableDictionary dictionaryWithCapacity:stored.count];
        // KHANDAQ (#101): the last name a key had in this chat, for a row made anew for it on another peer id.
        NSMutableDictionary<NSString *, NSString *> *namesByKey = [NSMutableDictionary dictionary];

        for (OCTGroupPeer *peer in stored) {
            peersById[peer.uniqueIdentifier] = peer;

            if (peer.peerPublicKeyHex.length > 0 && peer.peerName.length > 0 && namesByKey[peer.peerPublicKeyHex] == nil) {
                namesByKey[peer.peerPublicKeyHex] = peer.peerName;
            }
        }

        void (^beginWriting)(void) = ^{
            if (! writing) {
                [self.realm beginWriteTransaction];
                writing = YES;
            }
        };

        NSMutableSet<NSString *> *listed = [NSMutableSet setWithCapacity:entries.count];

        for (NSDictionary *entry in entries) {
            uint32_t peerId = [entry[@"peerId"] unsignedIntValue];
            NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%u", chatUniqueIdentifier, peerId];
            NSString *name = entry[@"name"];
            int32_t role = (int32_t)[entry[@"role"] integerValue];
            NSString *key = [entry[@"peerPublicKeyHex"] length] > 0 ? [entry[@"peerPublicKeyHex"] lowercaseString] : nil;
            const BOOL online = [entry[@"online"] boolValue];
            [listed addObject:uniqueIdentifier];

            OCTGroupPeer *peer = peersById[uniqueIdentifier];

            if (! peer) {
                beginWriting();
                peer = [OCTGroupPeer new];
                peer.uniqueIdentifier = uniqueIdentifier;
                peer.chatUniqueIdentifier = chatUniqueIdentifier;
                peer.peerId = (int32_t)peerId;
                peer.peerRole = role;
                NSString *resolvedName = name.length > 0 ? name : (key.length > 0 ? namesByKey[key] : nil);

                if (resolvedName.length > 0) {
                    peer.peerName = resolvedName;
                }

                if (key.length > 0) {
                    peer.peerPublicKeyHex = key;
                }

                if (online && dateInterval > 0) {
                    peer.peerLastSeenDateInterval = dateInterval;
                }

                [self.realm addObject:peer];
                continue;
            }

            const BOOL renamed = name.length > 0 && ! [peer.peerName isEqualToString:name];
            const BOOL roleChanged = peer.peerRole != role;
            const BOOL keyChanged = key.length > 0 && ! [peer.peerPublicKeyHex isEqualToString:key];
            // Seen online, to the minute: the dossier says how long ago in minutes and a month apart counts.
            const BOOL seen = online && dateInterval - peer.peerLastSeenDateInterval >= 60.0;

            if (! renamed && ! roleChanged && ! keyChanged && ! seen) {
                continue;
            }

            beginWriting();

            if (renamed) {
                peer.peerName = name;
            }

            if (roleChanged) {
                peer.peerRole = role;
            }

            if (keyChanged) {
                peer.peerPublicKeyHex = key;
            }

            if (seen) {
                peer.peerLastSeenDateInterval = dateInterval;
            }
        }

        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): a member's mute follows their key, not the peer number,
        // which toxcore gives to the next member who joins.
        NSSet<NSString *> *mutedKeys = [self mutedMemberKeysInQueueForChatUniqueIdentifier:chatUniqueIdentifier];

        for (OCTGroupPeer *peer in [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier]) {
            if (peer.peerPublicKeyHex.length == 0) {
                continue;
            }
            const BOOL muted = [mutedKeys containsObject:peer.peerPublicKeyHex.lowercaseString];

            if (peer.peerNotificationsSilent != muted) {
                beginWriting();
                peer.peerNotificationsSilent = muted;
            }
        }

        NSMutableArray<OCTGroupPeer *> *gone = [NSMutableArray array];

        for (NSString *uniqueIdentifier in peersById) {
            if (! [listed containsObject:uniqueIdentifier]) {
                [gone addObject:peersById[uniqueIdentifier]];
            }
        }

        if (gone.count > 0) {
            beginWriting();
            [self.realm deleteObjects:gone];
        }

        OCTChat *storedChat = [OCTChat objectInRealm:self.realm forPrimaryKey:chatUniqueIdentifier];

        if (storedChat && storedChat.groupPeerCount != peerCount) {
            beginWriting();
            storedChat.groupPeerCount = peerCount;
        }

        if (writing) {
            [self.realm commitWriteTransaction];
        }
    });

    return writing;
}

- (void)updateGroupMetadataForChat:(OCTChat *)chat
                             topic:(NSString *)topic
                              name:(NSString *)groupName
                          password:(NSString *)password
                  topicLockEnabled:(BOOL)topicLockEnabled
                         peerLimit:(int32_t)peerLimit
                      privacyState:(OCTToxGroupPrivacyState)privacyState
                        voiceState:(OCTToxGroupVoiceState)voiceState
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;
    NSString *newTopic = topic.length > 0 ? topic : nil;
    NSString *newPassword = password.length > 0 ? password : nil;

    dispatch_sync(self.queue, ^{
        OCTChat *stored = [OCTChat objectInRealm:self.realm forPrimaryKey:chatUniqueIdentifier];

        if (! stored || stored.isInvalidated) {
            return;
        }

        // The single updates' rules: a topic is kept only when there is one, and names a group with no name yet; a
        // name only when toxcore has one (#15).
        const BOOL topicChanged = newTopic != nil && ! [stored.groupTopic isEqualToString:newTopic];
        NSString *name = groupName.length > 0 ? groupName : (stored.groupName.length == 0 ? newTopic : nil);
        const BOOL nameChanged = name.length > 0 && ! [stored.groupName isEqualToString:name];
        const BOOL passwordChanged = ! (stored.groupPassword == newPassword || [stored.groupPassword isEqualToString:newPassword]);
        const BOOL topicLockChanged = stored.groupTopicLockEnabled != topicLockEnabled;
        const BOOL peerLimitChanged = stored.groupPeerLimit != peerLimit;
        const BOOL privacyChanged = stored.groupPrivacyState != (int32_t)privacyState;
        const BOOL voiceChanged = stored.groupVoiceState != (int32_t)voiceState;

        if (! topicChanged && ! nameChanged && ! passwordChanged && ! topicLockChanged && ! peerLimitChanged
            && ! privacyChanged && ! voiceChanged) {
            return;
        }

        [self.realm beginWriteTransaction];

        if (topicChanged) {
            stored.groupTopic = newTopic;
        }

        if (nameChanged) {
            stored.groupName = name;
        }

        if (passwordChanged) {
            stored.groupPassword = newPassword;
        }

        if (topicLockChanged) {
            stored.groupTopicLockEnabled = topicLockEnabled;
        }

        if (peerLimitChanged) {
            stored.groupPeerLimit = peerLimit;
        }

        if (privacyChanged) {
            stored.groupPrivacyState = (int32_t)privacyState;
        }

        if (voiceChanged) {
            stored.groupVoiceState = (int32_t)voiceState;
        }

        [self.realm commitWriteTransaction];
    });
}

- (void)updateGroupPeerCount:(int32_t)peerCount forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupPeerCount = peerCount;
    }];
}

- (OCTCall *)createCallWithChat:(OCTChat *)chat status:(OCTCallStatus)status
{
    __block OCTCall *call = nil;

    dispatch_sync(self.queue, ^{

        call = [[OCTCall objectsInRealm:self.realm where:@"chat == %@", chat] firstObject];

        if (call) {
            return;
        }

        OCTLogInfo(@"creating call with chat %@", chat);

        call = [OCTCall new];
        call.status = status;
        call.chat = chat;

        [self.realm beginWriteTransaction];
        [self.realm addObject:call];
        [self.realm commitWriteTransaction];
    });

    return call;
}

- (OCTCall *)getCurrentCallForChat:(OCTChat *)chat
{
    __block OCTCall *call = nil;

    dispatch_sync(self.queue, ^{

        call = [[OCTCall objectsInRealm:self.realm where:@"chat == %@", chat] firstObject];
    });

    return call;
}

- (void)removeMessages:(NSArray<OCTMessageAbstract *> *)removed
{
    NSParameterAssert(removed);

    OCTLogInfo(@"removing messages %lu", (unsigned long)removed.count);

    dispatch_sync(self.queue, ^{
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a file takes the rows of the caption that came in the fields of
        // its BEGIN with it, whichever way it goes: for everyone, by a moderator, at its end or for this device.
        NSArray<OCTMessageAbstract *> *messages = [self messagesWithTheirBeginCaptions:removed];

        [self.realm beginWriteTransaction];

        NSMutableSet *changedChats = [NSMutableSet new];
        NSMutableSet *removedIdentifiers = [NSMutableSet new];
        for (OCTMessageAbstract *message in messages) {
            [changedChats addObject:message.chatUniqueIdentifier];
            if (message.uniqueIdentifier) {
                [removedIdentifiers addObject:message.uniqueIdentifier];
            }
        }
        // KHANDAQ (inbox #61): the chats whose last message goes, taken before it does.
        NSMutableSet *chatsLosingLastMessage = [NSMutableSet new];
        for (NSString *chatUniqueIdentifier in changedChats) {
            OCTChat *chat = [OCTChat objectInRealm:self.realm forPrimaryKey:chatUniqueIdentifier];
            NSString *lastIdentifier = chat.lastMessage.uniqueIdentifier;
            if (lastIdentifier && [removedIdentifiers containsObject:lastIdentifier]) {
                [chatsLosingLastMessage addObject:chatUniqueIdentifier];
            }
        }

        // KHANDAQ (inbox #10, 27.11): in the same write, so that the chat redraws its replies knowing it.
        [self recordDeletedReplyTargetsOfMessages:messages];
        // KHANDAQ (task 19 B): the marks of the chat list on these messages go with them (§2.3).
        if (removedIdentifiers.count > 0) {
            [self.realm deleteObjects:[OCTChatBadge objectsInRealm:self.realm
                                                             where:@"messageUniqueIdentifier IN %@", removedIdentifiers.allObjects]];
        }
        [self removeMessagesWithSubmessages:messages];

        for (NSString *chatUniqueIdentifier in changedChats) {
            OCTChat *chat = [OCTChat objectInRealm:self.realm forPrimaryKey:chatUniqueIdentifier];
            RLMResults *messages = [OCTMessageAbstract objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier];
            messages = [messages sortedResultsUsingDescriptors:[self lastMessageSortDescriptorsOfChat:chat]];

            // KHANDAQ (30.12.2026, docs/CHATLIST-LINE.md rule 8): a chat with a person keeps the last its adds left
            // it, which is not always the row written last (lastMessageOfPersonChatAmongRows:).
            OCTMessageAbstract *written = messages.lastObject;
            chat.lastMessage = chat.isGroup ? written : [self lastMessageOfPersonChatAmongRows:messages];
            // KHANDAQ (inbox #61): the list shows a chat at the time of its last message and orders the chats by it.
            // A chat whose last message was removed (for everyone or for this device, here or by the friend) kept
            // the time of the removed one. It takes the time of the message now last, as a message that comes
            // gives the chat its own, and no time once none is left, as a contact nobody has written to yet.
            // KHANDAQ (GRP-16): the time it came, which a row of the history keeps apart from the time it says.
            // KHANDAQ (30.12.2026): of the row written last, as the adds gave the chat its time.
            if ([chatsLosingLastMessage containsObject:chatUniqueIdentifier]) {
                chat.lastActivityDateInterval = written ? OCTArrivalOfRow(written) : 0;
            }
        }

        [self.realm commitWriteTransaction];
    });
}

- (BOOL)writeOwnCaptionWayOfFileRow:(OCTMessageAbstract *)fileRow
                        captionRows:(NSArray<OCTMessageAbstract *> *)captionRows
                               mark:(NSData *)mark
                             values:(NSDictionary<NSString *, NSString *> *)values
{
    if (! fileRow || fileRow.isInvalidated || ! fileRow.messageFile || fileRow.uniqueIdentifier.length == 0 || ! mark) {
        return NO;
    }
    NSString *fileRowId = fileRow.uniqueIdentifier;

    __block BOOL ok = NO;
    dispatch_sync(self.queue, ^{
        // As updateObject:withBlock: does: nothing is written of a row gone meanwhile, nor half of the way.
        if (fileRow.isInvalidated || ! fileRow.messageFile) {
            return;
        }
        for (OCTMessageAbstract *row in captionRows) {
            if (row.isInvalidated) {
                return;
            }
        }

        [self.realm beginWriteTransaction];
        for (NSString *key in values) {
            OCTNgcKeyValue *stored = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
            if (stored) {
                if (! [stored.value isEqualToString:values[key]]) {
                    stored.value = values[key];
                }
            }
            else {
                stored = [OCTNgcKeyValue new];
                stored.uniqueIdentifier = key;
                stored.value = values[key];
                [self.realm addObject:stored];
            }
        }
        for (OCTMessageAbstract *row in captionRows) {
            row.beginCaptionOf = fileRowId;
            row.groupPendingSend = NO;
            // As a text of ours to the group is once it went: nothing waits for a receipt of it (PushWake).
            row.messageText.isDelivered = YES;
        }
        fileRow.messageFile.beginCaptionTail = mark;

        NSError *commitError = nil;
        if (! [self.realm commitWriteTransaction:&commitError]) {
            OCTLogWarn(@"the way of a caption not written: %@", commitError);
            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
            return;
        }

        // Read back, as -applyNgcValues:removingKeys: does.
        ok = ! fileRow.isInvalidated && [fileRow.messageFile.beginCaptionTail isEqualToData:mark];
        for (NSString *key in values) {
            OCTNgcKeyValue *check = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
            ok = ok && check != nil && [check.value isEqualToString:values[key]];
        }
        for (OCTMessageAbstract *row in captionRows) {
            ok = ok && ! row.isInvalidated && [row.beginCaptionOf isEqualToString:fileRowId] && ! row.groupPendingSend
                && row.messageText.isDelivered;
        }
    });
    return ok;
}

- (NSUInteger)sweepOwnCaptionKept
{
    __block NSUInteger swept = 0;
    dispatch_sync(self.queue, ^{
        RLMResults *kept = [OCTNgcKeyValue objectsInRealm:self.realm
                                                    where:@"uniqueIdentifier BEGINSWITH %@",
                                                          kOCTGroupCaptionFieldsKeptPrefix];
        if (kept.count == 0) {
            return;
        }
        [self.realm beginWriteTransaction];
        swept = [OCTGroupCaptionFields sweepKeptInRealm:self.realm];
        NSError *commitError = nil;
        if (! [self.realm commitWriteTransaction:&commitError]) {
            OCTLogWarn(@"the bytes kept of rows gone not swept: %@", commitError);
            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
            swept = 0;
        }
    });
    return swept;
}

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): `messages` and, after them, the rows of the caption that came in the
/// fields of a BEGIN of each file among them (OCTMessageAbstract beginCaptionOf), each row once. On the queue.
- (NSArray<OCTMessageAbstract *> *)messagesWithTheirBeginCaptions:(NSArray<OCTMessageAbstract *> *)messages
{
    NSMutableSet<NSString *> *files = nil;
    NSMutableSet<NSString *> *taken = [NSMutableSet new];
    for (OCTMessageAbstract *message in messages) {
        if (message.isInvalidated || message.uniqueIdentifier.length == 0) {
            continue;
        }
        [taken addObject:message.uniqueIdentifier];
        // KHANDAQ (GRP-37): a file of ours that kept the way of texts, an empty mark, takes the rows of its caption
        // that did not go with it.
        if (message.messageFile.beginCaptionTail != nil) {
            files = files ?: [NSMutableSet new];
            [files addObject:message.uniqueIdentifier];
        }
    }
    if (! files) {
        return messages;
    }
    NSMutableArray<OCTMessageAbstract *> *all = [messages mutableCopy];
    RLMResults *captions = [OCTMessageAbstract objectsInRealm:self.realm
                                                        where:@"beginCaptionOf IN %@", files.allObjects];
    for (OCTMessageAbstract *row in captions) {
        if (row.uniqueIdentifier && ! [taken containsObject:row.uniqueIdentifier]) {
            [taken addObject:row.uniqueIdentifier];
            [all addObject:row];
        }
    }
    return all;
}

- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat
{
    NSParameterAssert(chat);

    OCTLogInfo(@"removing chat with all messages %@", chat);

    dispatch_sync(self.queue, ^{
        RLMResults *messages = [OCTMessageAbstract objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];
        // KHANDAQ (inbox #10, 27.11): every reply goes, and what they quoted with them.
        OCTNgcKeyValue *deletedReplyTargets =
            [OCTNgcKeyValue objectInRealm:self.realm
                            forPrimaryKey:[kOCTDeletedReplyTargetsKeyPrefix stringByAppendingString:chat.uniqueIdentifier]];

        [self.realm beginWriteTransaction];

        if (deletedReplyTargets) {
            [self.realm deleteObject:deletedReplyTargets];
        }
        // KHANDAQ (task 19 B): clearing the history, leaving the group or deleting the chat takes its marks (§2.3).
        [self.realm deleteObjects:[OCTChatBadge objectsInRealm:self.realm
                                                         where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier]];
        [self removeMessagesWithSubmessages:messages];
        // KHANDAQ (GRP-16): the times of its rows go; its label with the chat alone (rule 21).
        [OCTForumTopicPlaces forgetRowsOfChat:chat removingLabel:removeChat realm:self.realm];
        if (removeChat) {
            // KHANDAQ (inbox #50): the members known in a group you left or removed go with it.
            if (chat.isGroup) {
                [self.realm deleteObjects:[OCTGroupMember objectsInRealm:self.realm
                                                                   where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier]];
                // KHANDAQ (X-3, docs/GROUP-SETTINGS.md sections 7 and 8): its members' mutes and the mark of a group left.
                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): the line of a group that removed or banned us.
                for (NSString *prefix in @[kOCTGroupMutedMembersKeyPrefix, kOCTGroupLeftKeyPrefix, kOCTGroupOutKeyPrefix]) {
                    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm
                                                          forPrimaryKey:[prefix stringByAppendingString:chat.uniqueIdentifier]];
                    if (row) {
                        [self.realm deleteObject:row];
                    }
                }
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 21): and the topics the profile holds for it, whoever
                // deletes it; a history cleared keeps them.
                [OCTForumTopicBook forgetGroupId:chat.groupChatIdHex realm:self.realm];
            }
            [self.realm deleteObject:chat];
        }
        else {
            NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
            chat.lastMessage = nil;
            chat.lastActivityDateInterval = now;
            chat.lastReadDateInterval = now;

            RLMResults *peers = [OCTGroupPeer objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];

            for (OCTGroupPeer *peer in peers) {
                peer.privateLastReadDateInterval = now;
            }
        }

        [self.realm commitWriteTransaction];
    });
}

- (void)convertAllCallsToMessages
{
    RLMResults *calls = [OCTCall allObjectsInRealm:self.realm];

    OCTLogInfo(@"removing %lu calls", (unsigned long)calls.count);

    for (OCTCall *call in calls) {
        [self addMessageCall:call];
    }

    [self.realm beginWriteTransaction];
    [self.realm deleteObjects:calls];
    [self.realm commitWriteTransaction];
}

- (OCTMessageAbstract *)addMessageWithText:(NSString *)text
                                      type:(OCTToxMessageType)type
                                      chat:(OCTChat *)chat
                                    sender:(OCTFriend *)sender
                                 messageId:(OCTToxMessageId)messageId
                              msgv3HashHex:(NSString *)msgv3HashHex
                                  sentPush:(BOOL)sentPush
                                    tssent:(UInt32)tssent
                                    tsrcvd:(UInt32)tsrcvd
{
    return [self addMessageWithText:text
                               type:type
                               chat:chat
                             sender:sender
                          messageId:messageId
                       msgv3HashHex:msgv3HashHex
                           sentPush:sentPush
                             tssent:tssent
                             tsrcvd:tsrcvd
                   sentDateInterval:0];
}

- (OCTMessageAbstract *)addMessageWithText:(NSString *)text
                                      type:(OCTToxMessageType)type
                                      chat:(OCTChat *)chat
                                    sender:(OCTFriend *)sender
                                 messageId:(OCTToxMessageId)messageId
                              msgv3HashHex:(NSString *)msgv3HashHex
                                  sentPush:(BOOL)sentPush
                                    tssent:(UInt32)tssent
                                    tsrcvd:(UInt32)tsrcvd
                          sentDateInterval:(NSTimeInterval)sentDateInterval
{
    NSParameterAssert(text);

    OCTLogInfo(@"adding messageText to chat %@", chat);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = NO;
    messageText.type = type;
    messageText.messageId = messageId;
    messageText.msgv3HashHex = msgv3HashHex;
    messageText.sentPush = sentPush;

    return [self addMessageAbstractWithChat:chat
                                     sender:sender
                                messageText:messageText
                                messageFile:nil
                                messageCall:nil
                                     tssent:tssent
                                     tsrcvd:tsrcvd
                           sentDateInterval:sentDateInterval];
}

- (OCTMessageAbstract *)addPersonText:(NSString *)text
                                 type:(OCTToxMessageType)type
                                 chat:(OCTChat *)chat
                               sender:(OCTFriend *)sender
                         msgv3HashHex:(NSString *)msgv3HashHex
                               tssent:(UInt32)tssent
                          linkStoodMs:(int64_t)linkStoodMs
                          quotedPlace:(NSTimeInterval (^)(void))quotedPlace
                                marks:(NSDictionary<NSString *, NSString *> *)marks
{
    NSParameterAssert(text);
    NSParameterAssert(sender);

    OCTLogInfo(@"adding a text of a person to chat %@", chat);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = NO;
    messageText.type = type;
    messageText.messageId = 0;
    messageText.msgv3HashHex = msgv3HashHex;
    messageText.sentPush = NO;

    return [self addMessageAbstractWithChat:chat
                                     sender:sender
                                messageText:messageText
                                messageFile:nil
                                messageCall:nil
                                     tssent:tssent
                                     tsrcvd:0
                           sentDateInterval:0
                                linkStoodMs:linkStoodMs
                                quotedPlace:quotedPlace
                                      marks:marks];
}

- (NSTimeInterval)placeOfMessageQuotedByText:(NSString *)text
                                      inChat:(OCTChat *)chat
                             personPublicKey:(NSString *)personPublicKey
                                ownPublicKey:(NSString *)ownPublicKey
{
    id<OCTPersonTextQuoteFinder> finder = OCTPersonTextPlace.quoteFinder;
    if (! finder || text.length == 0 || chat.isInvalidated || [finder quotedTimeMsOfText:text] <= 0) {
        return 0;
    }

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;
    __block NSTimeInterval place = 0;
    dispatch_sync(self.queue, ^{
        // The latest rows, by when they were stored here, as Android reads the latest by their ids.
        RLMResults *rows = [[OCTMessageAbstract objectsInRealm:self.realm
                                                         where:@"chatUniqueIdentifier == %@", chatUniqueIdentifier]
                            sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
        const NSUInteger count = MIN(rows.count, kOCTPersonTextQuotedRows);
        NSMutableArray<OCTMessageAbstract *> *latest = [NSMutableArray arrayWithCapacity:count];
        for (NSUInteger index = 0; index < count; index++) {
            [latest addObject:rows[index]];
        }
        OCTMessageAbstract *quoted = [finder messageQuotedByText:text
                                                    ownPublicKey:ownPublicKey
                                                 personPublicKey:personPublicKey
                                                           among:latest];
        if (quoted && ! quoted.isInvalidated) {
            place = (quoted.sortTimestamp > 0) ? quoted.sortTimestamp : quoted.dateInterval;
        }
    });
    return place;
}

- (OCTMessageAbstract *)addGroupMessageWithText:(NSString *)text
                                           type:(OCTToxMessageType)type
                                           chat:(OCTChat *)chat
                                         peerId:(uint32_t)peerId
                                       peerName:(NSString *)peerName
                                      messageId:(OCTToxMessageId)messageId
{
    return [self addGroupMessageWithText:text
                                    type:type
                                    chat:chat
                                  peerId:peerId
                                peerName:peerName
                               messageId:messageId
                            authorKeyHex:nil];
}

- (OCTMessageAbstract *)addGroupMessageWithText:(NSString *)text
                                           type:(OCTToxMessageType)type
                                           chat:(OCTChat *)chat
                                         peerId:(uint32_t)peerId
                                       peerName:(NSString *)peerName
                                      messageId:(OCTToxMessageId)messageId
                                   authorKeyHex:(NSString *)authorKeyHex
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTLogInfo(@"adding group messageText to chat %@ peer=%u", chat, peerId);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = (peerId == 0);
    messageText.type = type;
    messageText.messageId = messageId;
    messageText.groupPeerName = peerName.length > 0 ? peerName : nil;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5): group live = arrival
    // KHANDAQ (#60): live messages dedup on their own arrival time (== dateInterval here).
    messageAbstract.groupSyncDedupTimestamp = messageAbstract.dateInterval;
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = peerId;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;
    // KHANDAQ (audit, round 5): a member's text keeps its author's stable key on the row; ours keeps none.
    if (authorKeyHex.length > 0) {
        messageAbstract.groupPrivatePeerPubkey = authorKeyHex;
    }

    // KHANDAQ (task 48): the text, its author's key and its chat's last message and time go in one write transaction.
    // A member's text took three (the row, its chat, its key) and ours two, and the chat's readers were told of each.
    // KHANDAQ (GRP-16, task 48): the chat of the row, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.isInvalidated ? nil : chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where it stands, in the write that adds it.
        [OCTForumTopicPlaces placeRow:messageAbstract inChat:chat realm:self.realm];
        [self.realm addObject:messageAbstract];
        // As updateObject:withBlock: does: a chat left or removed meanwhile is not written.
        if (! chat.isInvalidated) {
            chat.lastMessage = messageAbstract;
            chat.lastActivityDateInterval = messageAbstract.dateInterval;
        }

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return messageAbstract;
}

- (NSArray<OCTMessageAbstract *> *)addBeginCaptionTexts:(NSArray<NSString *> *)texts
                                              ofFileRow:(OCTMessageAbstract *)fileRow
                                                 inChat:(OCTChat *)chat
                                             tailSha256:(NSData *)tailSha256
                                           authorKeyHex:(NSString *)authorKeyHex
                                          relayerKeyHex:(nullable NSString *)relayerKeyHex
{
    NSParameterAssert(chat);

    __block NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];

    if (texts.count == 0 || tailSha256.length == 0 || authorKeyHex.length == 0 || ! fileRow || fileRow.isInvalidated
        || ! chat || chat.isInvalidated || ! chat.isGroup) {
        return rows;
    }

    // KHANDAQ (GRP-16, task 48): the chat, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        OCTMessageFile *file = fileRow.isInvalidated ? nil : fileRow.messageFile;
        NSString *fileRowId = file ? fileRow.uniqueIdentifier : nil;
        // The hash of the tail of the caption the file took before this write, which decides the same tail and another.
        NSData *took = file.beginCaptionTail;
        // The caption of a tail once, and never on a row of ours: the mark goes in with the rows.
        if (! file || file.groupMsgIdHashHex.length == 0 || fileRowId.length == 0
            || [took isEqualToData:tailSha256] || [fileRow isOutgoing] || fileRow.groupPrivateMessage
            || ! [fileRow.chatUniqueIdentifier isEqualToString:chatId]) {
            return;
        }
        const BOOL history = fileRow.groupHistorySync;
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a caption of another tail the file took gives its place to this
        // one, as the groups submanager lets it (takeBeginCaption:ofRow:inChat:fromKey:): its rows go, with their marks
        // of the chat list, in the write that adds the new ones.
        NSMutableArray<OCTMessageAbstract *> *earlier = [NSMutableArray new];
        NSMutableArray<NSString *> *earlierIds = [NSMutableArray new];
        if (took.length > 0) {
            for (OCTMessageAbstract *row in [OCTMessageAbstract objectsInRealm:self.realm
                                                                         where:@"beginCaptionOf == %@", fileRowId]) {
                [earlier addObject:row];
                if (row.uniqueIdentifier.length > 0) {
                    [earlierIds addObject:row.uniqueIdentifier];
                }
            }
        }

        [self.realm beginWriteTransaction];

        if (earlier.count > 0) {
            [self.realm deleteObjects:[OCTChatBadge objectsInRealm:self.realm
                                                             where:@"messageUniqueIdentifier IN %@", earlierIds]];
            [self removeMessagesWithSubmessages:earlier];
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the file keeps the hash of the tail before its rows get their
        // place, in this write: the place of a row asks whether it names its author, which goes by the file that took
        // that tail (OCTSubmanagerGroupsImpl isBeginCaptionRowAttributable:inChat:), as it does once they are stored.
        file.beginCaptionTail = tailSha256;
        for (NSUInteger j = 0; j < texts.count; j++) {
            // At the row of the file plus 1 + j ms, as its author dates its own (docs/LONG-TEXTS.md 7.1).
            const NSTimeInterval after = (NSTimeInterval)(1 + j) / 1000.0;
            OCTMessageText *text = [OCTMessageText new];
            text.text = texts[j];
            text.isDelivered = history;
            text.type = OCTToxMessageTypeNormal;
            // It never went as a message of the group: no id of its own.
            text.messageId = 0;
            text.groupPeerName = file.groupPeerName.length > 0 ? file.groupPeerName : nil;

            OCTMessageAbstract *row = [OCTMessageAbstract new];
            row.dateInterval = fileRow.dateInterval + after;
            row.sortTimestamp = fileRow.sortTimestamp + after;
            row.groupSyncDedupTimestamp = (fileRow.groupSyncDedupTimestamp > 0 ? fileRow.groupSyncDedupTimestamp
                                                                                : fileRow.dateInterval) + after;
            if (fileRow.tssent > 0) {
                row.tssent = fileRow.tssent + after;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): they came with their file, as a row of the
            // history stands where it came.
            if (fileRow.tsrcvd > 0) {
                row.tsrcvd = fileRow.tsrcvd + after;
            }
            row.senderUniqueIdentifier = nil;
            row.groupSenderPeerId = fileRow.groupSenderPeerId;
            row.chatUniqueIdentifier = chatId;
            row.messageText = text;
            row.beginCaptionOf = fileRowId;
            // They end with the row of their file (docs/AUTO-DELETE.md), as it ends now; OCTAutoDeleteBook gives them
            // an end that comes later.
            row.autoDeleteExpires = fileRow.autoDeleteExpires;
            row.autoDeleteSource = fileRow.autoDeleteSource;
            row.autoDeleteSent = fileRow.autoDeleteSent;
            row.autoDeletePeriod = fileRow.autoDeletePeriod;
            if (history) {
                // As a text of the history: its author claimed on the text, the member that brought it on the row.
                row.groupHistorySync = YES;
                text.groupSenderPubkey = authorKeyHex.uppercaseString;
                row.groupRelayerPubkey = relayerKeyHex.length > 0 ? relayerKeyHex.uppercaseString : nil;
            }
            else {
                // As a live text of a member: its author's key on the row (groupTextSenderPubkeyToFreeze).
                row.groupPrivatePeerPubkey = authorKeyHex.lowercaseString;
            }
            row.groupPrivateMessage = NO;
            row.groupPrivatePeerId = 0;

            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where it stands, by the block of its
            // topic, in the write that adds it.
            [OCTForumTopicPlaces placeRow:row inChat:chat realm:self.realm];
            [self.realm addObject:row];
            [rows addObject:row];
        }
        OCTMessageAbstract *last = rows.lastObject;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): the chat's last is the row that stands last, and
        // the chat was active when that row came. A chat whose last was a row of a caption that gave its place lost it
        // with that row: the new rows stand where those stood.
        if (last && ! chat.isInvalidated
            && (! chat.lastMessage || OCTChatBadgeOrderOfMessage(chat.lastMessage) <= last.sortTimestamp)) {
            chat.lastMessage = last;
            chat.lastActivityDateInterval = OCTArrivalOfRow(last);
        }

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return rows;
}

- (OCTMessageAbstract *)addGroupPendingMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = NO;
    messageText.type = type;
    messageText.messageId = 0;
    messageText.groupPeerName = nil;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5)
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = 0;
    messageAbstract.groupPendingSend = YES;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastMessage = messageAbstract;
        theChat.lastActivityDateInterval = messageAbstract.dateInterval;
    }];

    return messageAbstract;
}

- (RLMResults *)pendingGroupMessagesForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    __block RLMResults *results = nil;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of a BEGIN never goes
        // as a text of the group.
        results = [[OCTMessageAbstract objectsInRealm:self.realm
                                                where:@"chatUniqueIdentifier == %@ AND groupPendingSend == YES"
                                                      @" AND beginCaptionOf == nil",
                                                      chat.uniqueIdentifier]
                   sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];
    });

    return results;
}

- (void)markGroupPendingMessageSent:(OCTMessageAbstract *)message messageId:(uint32_t)messageId
{
    NSParameterAssert(message);

    [self updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.groupPendingSend = NO;

        if (theMessage.messageText) {
            theMessage.messageText.isDelivered = YES;
            theMessage.messageText.messageId = messageId;
        }
    }];
}

/// KHANDAQ (task 50): a row of a part of a text of ours to the group, dated `ms`: one toxcore took with `messageId`, or
/// one that waits for the group.
static OCTMessageAbstract *OCTOwnGroupTextRow(NSString *text,
                                             OCTToxMessageType type,
                                             OCTChat *chat,
                                             BOOL went,
                                             OCTToxMessageId messageId,
                                             int64_t ms)
{
    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = went;
    messageText.type = type;
    messageText.messageId = went ? messageId : 0;
    messageText.groupPeerName = nil;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = (NSTimeInterval)ms / 1000.0;
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5)
    if (went) {
        // KHANDAQ (#60): live messages dedup on their own time (== dateInterval here).
        messageAbstract.groupSyncDedupTimestamp = messageAbstract.dateInterval;
    }
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = 0;
    messageAbstract.groupPendingSend = ! went;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;
    return messageAbstract;
}

- (NSArray<OCTMessageAbstract *> *)addOwnGroupTexts:(NSArray<NSString *> *)texts
                                               type:(OCTToxMessageType)type
                                               chat:(OCTChat *)chat
                                         messageIds:(NSArray<NSNumber *> *)messageIds
                                            firstMs:(int64_t)firstMs
{
    NSParameterAssert(texts);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:texts.count];
    [texts enumerateObjectsUsingBlock:^(NSString *text, NSUInteger k, BOOL *stop) {
        const BOOL went = k < messageIds.count;
        const OCTToxMessageId messageId = went ? (OCTToxMessageId)messageIds[k].unsignedIntValue : 0;
        [rows addObject:OCTOwnGroupTextRow(text, type, chat, went, messageId, firstMs + (int64_t)k)];
    }];
    if (rows.count == 0) {
        return rows;
    }

    // KHANDAQ (GRP-16, task 48): the chat, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.isInvalidated ? nil : chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        for (OCTMessageAbstract *row in rows) {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8): where each stands, in the write that adds it.
            [OCTForumTopicPlaces placeRow:row inChat:chat realm:self.realm];
            [self.realm addObject:row];
        }
        // As updateObject:withBlock: does: a chat left or removed meanwhile is not written.
        if (! chat.isInvalidated) {
            chat.lastMessage = rows.lastObject;
            chat.lastActivityDateInterval = rows.lastObject.dateInterval;
        }

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return rows;
}

- (NSArray<OCTMessageAbstract *> *)addOwnGroupCaptionTexts:(NSArray<NSString *> *)texts
                                                      chat:(OCTChat *)chat
                                                   firstMs:(int64_t)firstMs
{
    NSParameterAssert(texts);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:texts.count];
    [texts enumerateObjectsUsingBlock:^(NSString *text, NSUInteger j, BOOL *stop) {
        OCTMessageAbstract *row = OCTOwnGroupTextRow(text, OCTToxMessageTypeNormal, chat, NO, 0, firstMs + (int64_t)j);
        row.isCaption = (j == 0);
        [rows addObject:row];
    }];
    if (rows.count == 0) {
        return rows;
    }

    // KHANDAQ (GRP-16, task 48): the chat, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.isInvalidated ? nil : chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        for (OCTMessageAbstract *row in rows) {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8): where each stands, in the write that adds it.
            [OCTForumTopicPlaces placeRow:row inChat:chat realm:self.realm];
            [self.realm addObject:row];
        }
        // As updateObject:withBlock: does: a chat left or removed meanwhile is not written.
        OCTMessageAbstract *last = rows.lastObject;
        if (! chat.isInvalidated && last.dateInterval >= chat.lastActivityDateInterval) {
            chat.lastMessage = last;
            chat.lastActivityDateInterval = last.dateInterval;
        }

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return rows;
}

- (NSArray<OCTMessageAbstract *> *)splitGroupPendingMessage:(OCTMessageAbstract *)message
                                                  intoParts:(NSArray<NSString *> *)parts
                                                 messageIds:(NSArray<NSNumber *> *)messageIds
                                                       chat:(OCTChat *)chat
{
    NSParameterAssert(message);
    NSParameterAssert(parts);
    NSParameterAssert(chat);

    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:parts.count];

    // KHANDAQ (GRP-16, task 48): the chat, read before the write: a walk its label asks for starts after it.
    NSString *chatId = chat.isInvalidated ? nil : chat.uniqueIdentifier;
    dispatch_sync(self.queue, ^{
        if (message.isInvalidated || ! message.messageText || parts.count == 0) {
            return;
        }
        const int64_t firstMs = (int64_t)llround(message.dateInterval * 1000.0);
        const OCTToxMessageType type = message.messageText.type;

        [self.realm beginWriteTransaction];

        const BOOL firstWent = messageIds.count > 0;
        message.messageText.text = parts.firstObject;
        message.groupPendingSend = ! firstWent;
        if (firstWent) {
            message.messageText.isDelivered = YES;
            message.messageText.messageId = (OCTToxMessageId)messageIds.firstObject.unsignedIntValue;
        }
        [rows addObject:message];

        for (NSUInteger k = 1; k < parts.count; k++) {
            const BOOL went = k < messageIds.count;
            OCTMessageAbstract *row = OCTOwnGroupTextRow(parts[k], type, chat, went,
                                                         went ? (OCTToxMessageId)messageIds[k].unsignedIntValue : 0,
                                                         firstMs + (int64_t)k);
            // A text under a timer ends whole: each part keeps the end its text kept.
            row.autoDeleteExpires = message.autoDeleteExpires;
            row.autoDeleteSource = message.autoDeleteSource;
            row.autoDeleteSent = message.autoDeleteSent;
            row.autoDeletePeriod = message.autoDeletePeriod;
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8): where each stands, in the write that adds it.
            [OCTForumTopicPlaces placeRow:row inChat:chat realm:self.realm];
            [self.realm addObject:row];
            [rows addObject:row];
        }

        OCTMessageAbstract *last = rows.lastObject;
        if (! chat.isInvalidated && last.dateInterval >= chat.lastActivityDateInterval) {
            chat.lastMessage = last;
            chat.lastActivityDateInterval = last.dateInterval;
        }

        [self.realm commitWriteTransaction];
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return rows;
}

- (OCTMessageAbstract *)addGroupSystemMessageWithText:(NSString *)text inChat:(OCTChat *)chat
{
    return [self addGroupSystemMessageWithText:text payload:nil inChat:chat];
}

- (OCTMessageAbstract *)addGroupSystemMessageWithText:(NSString *)text payload:(NSString *)payload inChat:(OCTChat *)chat
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    // KHANDAQ (30.11.2026): the members the row names, with their keys (OCTMessageText.groupSystemPayload).
    messageText.groupSystemPayload = payload.length > 0 ? payload : nil;
    messageText.isDelivered = YES;
    messageText.type = OCTToxMessageTypeNormal;
    messageText.messageId = 0;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5)
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = 0;
    messageAbstract.groupSystemMessage = YES;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastMessage = messageAbstract;
        theChat.lastActivityDateInterval = messageAbstract.dateInterval;
    }];

    return messageAbstract;
}

- (OCTMessageAbstract *)addAutoDeleteLineWithText:(NSString *)text payload:(NSString *)payload inChat:(OCTChat *)chat
{
    NSParameterAssert(text);
    NSParameterAssert(payload);
    NSParameterAssert(chat);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.groupSystemPayload = payload;
    // Delivered, so that no path sends it as a text of ours that waits.
    messageText.isDelivered = YES;
    messageText.type = OCTToxMessageTypeNormal;
    messageText.messageId = 0;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.sortTimestamp = messageAbstract.dateInterval;
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = 0;
    messageAbstract.groupSystemMessage = YES;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastMessage = messageAbstract;
        theChat.lastActivityDateInterval = messageAbstract.dateInterval;
    }];

    return messageAbstract;
}

/// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 14 and 29): the state of a group's photo and its JPEG, or none, in place of
/// what the chat held, in one transaction: a JPEG and its state are written together, never half. NO when the chat is
/// gone or Realm did not take it.
- (BOOL)setGroupPhotoSetAt:(uint64_t)setAt
                      size:(uint32_t)size
                      hash:(NSData *)hash
                      jpeg:(nullable NSData *)jpeg
                   forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    __block BOOL written = NO;

    dispatch_sync(self.queue, ^{
        // The photo is kept for a group of a chat id alone (64 ASCII hex digits).
        if (chat.isInvalidated || ! [OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
            return;
        }

        [self.realm beginWriteTransaction];
        chat.groupPhotoSetAt = (int64_t)setAt;
        chat.groupPhotoSize = (int32_t)size;
        chat.groupPhotoHash = hash;
        chat.groupPhotoData = jpeg.length > 0 ? jpeg : nil;

        NSError *error = nil;
        written = [self.realm commitWriteTransaction:&error];

        if (! written) {
            OCTLogWarn(@"group photo: the chat's photo not written: %@", error.localizedDescription);
        }
    });

    return written;
}

- (void)updateGroupTopic:(NSString *)topic forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupTopic = topic.length > 0 ? topic : nil;
        // KHANDAQ (#15): the group NAME (set at creation, authoritative via tox_group_get_name)
        // and the TOPIC are distinct fields. Only seed the display name from the topic when there
        // is no real name yet — never overwrite an existing name, otherwise the chat list shows the
        // topic (often a hex/auto placeholder like "11AE2E") instead of the group's actual name.
        if (topic.length > 0 && theChat.groupName.length == 0) {
            theChat.groupName = topic;
        }
    }];
}

- (void)updateGroupName:(NSString *)groupName forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    // KHANDAQ (#15): authoritative group name from tox_group_get_name. Only apply a non-empty
    // value and only when it actually changed, so we don't clobber a good name with an empty
    // result before the group state has synced.
    if (groupName.length == 0) {
        return;
    }

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        if (![theChat.groupName isEqualToString:groupName]) {
            theChat.groupName = groupName;
        }
    }];
}

- (void)updateGroupPassword:(NSString *)password forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupPassword = password.length > 0 ? password : nil;
    }];
}

- (void)updateGroupTopicLockEnabled:(BOOL)enabled forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupTopicLockEnabled = enabled;
    }];
}

- (void)updateGroupPeerLimit:(int32_t)peerLimit forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupPeerLimit = peerLimit;
    }];
}

- (void)updateGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupPrivacyState = (int32_t)privacyState;
    }];
}

- (void)updateGroupVoiceState:(OCTToxGroupVoiceState)voiceState forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.groupVoiceState = (int32_t)voiceState;
    }];
}

static BOOL OCTRealmGroupSyncPubkeyEquals(NSString *stored, NSString *candidate)
{
    if (stored.length == 0 || candidate.length == 0) {
        return NO;
    }

    return [stored.uppercaseString isEqualToString:candidate.uppercaseString];
}

static void OCTRealmApplyGroupSyncConfirmation(int32_t *count,
                                               NSString **key1,
                                               NSString **key2,
                                               NSString **key3,
                                               NSString *ackerPubkeyHex)
{
    NSString *acker = ackerPubkeyHex.uppercaseString;

    if (OCTRealmGroupSyncPubkeyEquals(*key1, acker) ||
        OCTRealmGroupSyncPubkeyEquals(*key2, acker) ||
        OCTRealmGroupSyncPubkeyEquals(*key3, acker)) {
        return;
    }

    if (*count == 0) {
        *key1 = acker;
        *count = 1;
    }
    else if (*count == 1) {
        *key2 = acker;
        *count = 2;
    }
    else if (*count == 2) {
        *key3 = acker;
        *count = 3;
    }
    else {
        (*count)++;
    }
}

- (void)recordGroupSyncConfirmationForOutgoingTextMessageId:(uint32_t)messageId
                                           ackerPubkeyHex:(NSString *)ackerPubkeyHex
                                                   inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (ackerPubkeyHex.length == 0) {
        return;
    }

    // KHANDAQ (audit F-6): "ours" is peerId 0 AND not history-synced — a synced row whose author was
    // unresolvable at insert time also carries peerId 0, so a foreign ack could land on it and our own
    // message never went ticked. groupHistorySync is @NO on every pre-existing row (migration 20).
    // KHANDAQ (0.2.63): the id as the row keeps it, an int (groupTextMessageExistsInChat:messageId:peerId:text:).
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupSenderPeerId == 0 AND groupHistorySync == NO AND messageText != nil AND messageText.messageId == %d"
                              @" AND groupPrivateMessage == NO",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId];
    // KHANDAQ (29.11.2026): in the profile. The class method looked in the default Realm, which holds no messages (see
    // init), so a receipt never counted on a text of ours.
    OCTMessageAbstract *message = [self objectsWithClass:[OCTMessageAbstract class] predicate:predicate].firstObject;

    if (! message || ! message.messageText) {
        return;
    }

    [self updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        OCTMessageText *messageText = theMessage.messageText;
        int32_t count = messageText.groupSyncConfirmations;
        NSString *key1 = messageText.groupSyncPeerKey1;
        NSString *key2 = messageText.groupSyncPeerKey2;
        NSString *key3 = messageText.groupSyncPeerKey3;

        OCTRealmApplyGroupSyncConfirmation(&count, &key1, &key2, &key3, ackerPubkeyHex);

        messageText.groupSyncConfirmations = count;
        messageText.groupSyncPeerKey1 = key1;
        messageText.groupSyncPeerKey2 = key2;
        messageText.groupSyncPeerKey3 = key3;
    }];
}

- (void)recordGroupSyncConfirmationForOutgoingFileWithHashHex:(NSString *)msgIdHashHex
                                               ackerPubkeyHex:(NSString *)ackerPubkeyHex
                                                       inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (msgIdHashHex.length == 0 || ackerPubkeyHex.length == 0) {
        return;
    }

    // KHANDAQ (audit F-6): same "ours" narrowing as the text variant above — a synced file row can also
    // carry peerId 0, and letting an ack land there left our own file stuck without its delivery tick.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupSenderPeerId == 0 AND groupHistorySync == NO AND messageFile != nil AND messageFile.groupMsgIdHashHex ==[c] %@",
                              chat.uniqueIdentifier, msgIdHashHex];
    // KHANDAQ (15.12.2026, MED-18): in the profile, as the text variant above. The class method looked in the default
    // Realm, which holds no messages (see init), so a member's sync never confirmed a file of ours.
    OCTMessageAbstract *message = [self objectsWithClass:[OCTMessageAbstract class] predicate:predicate].firstObject;

    if (! message || ! message.messageFile) {
        return;
    }

    [self updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        OCTMessageFile *messageFile = theMessage.messageFile;
        int32_t count = messageFile.groupSyncConfirmations;
        NSString *key1 = messageFile.groupSyncPeerKey1;
        NSString *key2 = messageFile.groupSyncPeerKey2;
        NSString *key3 = messageFile.groupSyncPeerKey3;

        OCTRealmApplyGroupSyncConfirmation(&count, &key1, &key2, &key3, ackerPubkeyHex);

        messageFile.groupSyncConfirmations = count;
        messageFile.groupSyncPeerKey1 = key1;
        messageFile.groupSyncPeerKey2 = key2;
        messageFile.groupSyncPeerKey3 = key3;

        if (count > 0) {
            messageFile.isDelivered = YES;
        }
    }];
}

- (OCTMessageAbstract *)addGroupPrivateMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat
                                                peerId:(uint32_t)peerId
                                              peerName:(NSString *)peerName
                                        counterpartyId:(uint32_t)counterpartyId
                                    counterpartyPubkey:(NSString *)counterpartyPubkey
                                             messageId:(OCTToxMessageId)messageId
                                              isOutgoing:(BOOL)isOutgoing
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = isOutgoing;
    messageText.type = type;
    messageText.messageId = messageId;
    messageText.groupPeerName = peerName.length > 0 ? peerName : nil;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5)
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = isOutgoing ? 0 : peerId;
    messageAbstract.groupPrivateMessage = YES;
    messageAbstract.groupPrivatePeerId = counterpartyId;
    // KHANDAQ (#55): stable identity for the thread. Lowercase to match peerPublicKeyHex (Realm == is
    // case-sensitive; the tox API returns uppercase). nil when unresolved → peer-id fallback on read.
    messageAbstract.groupPrivatePeerPubkey = counterpartyPubkey.length > 0 ? counterpartyPubkey.lowercaseString : nil;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    return messageAbstract;
}

- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(NSString *)fileUTI
                                 groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress
{
    return [self addGroupMessageWithFileName:fileName
                                    fileSize:fileSize
                                    filePath:filePath
                                    fileType:fileType
                                        chat:chat
                                      peerId:peerId
                                     fileUTI:fileUTI
                           groupMsgIdHashHex:groupMsgIdHashHex
                       groupTransferProgress:groupTransferProgress
                                dateInterval:[[NSDate date] timeIntervalSince1970]];
}

- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(NSString *)fileUTI
                                 groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress
                                       dateInterval:(NSTimeInterval)dateInterval
{
    return [self addGroupMessageWithFileName:fileName
                                    fileSize:fileSize
                                    filePath:filePath
                                    fileType:fileType
                                        chat:chat
                                      peerId:peerId
                                     fileUTI:fileUTI
                           groupMsgIdHashHex:groupMsgIdHashHex
                       groupTransferProgress:groupTransferProgress
                                dateInterval:dateInterval
                             senderPubkeyHex:nil];
}

- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(NSString *)fileUTI
                                 groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress
                                       dateInterval:(NSTimeInterval)dateInterval
                                    senderPubkeyHex:(NSString *)senderPubkeyHex
{
    NSParameterAssert(fileName);
    NSParameterAssert(filePath);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTLogInfo(@"adding group messageFile to chat %@ peer=%u file=%@", chat, peerId, fileName);

    OCTMessageFile *messageFile = [OCTMessageFile new];
    messageFile.internalFileNumber = kOCTToxFileNumberFailure;
    messageFile.fileType = fileType;
    messageFile.fileSize = fileSize;
    messageFile.fileName = fileName;
    [messageFile internalSetFilePath:filePath];
    messageFile.fileUTI = fileUTI;
    messageFile.groupMsgIdHashHex = groupMsgIdHashHex.length > 0 ? groupMsgIdHashHex : nil;
    messageFile.groupTransferProgress = groupTransferProgress;
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): the key of a member's file goes into the write that
    // places it, as a member's text's does: where a file of a member hidden here stands reads it.
    if (senderPubkeyHex.length > 0) {
        messageFile.groupSenderPubkey = senderPubkeyHex.lowercaseString;
    }

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = dateInterval;
    messageAbstract.sortTimestamp = messageAbstract.dateInterval; // KHANDAQ (#H5)
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = peerId;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.messageFile = messageFile;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastMessage = messageAbstract;
        theChat.lastActivityDateInterval = messageAbstract.dateInterval;
    }];

    return messageAbstract;
}

- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat
{
    return [self groupMessagesForHistorySyncInChat:chat now:[[NSDate date] timeIntervalSince1970]];
}

- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat now:(NSTimeInterval)now
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    __block NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray new];

    dispatch_sync(self.queue, ^{
        static const NSTimeInterval kHistoryWindowSeconds = 130 * 60;
        static const uint64_t kMaxSyncFileBytes = 36701;
        NSTimeInterval since = now - kHistoryWindowSeconds;
        // KHANDAQ (audit): history sync serves the GROUP timeline only. A private member-to-member
        // message lives in the same chat row set (groupPrivateMessage == YES) and was matched here, so
        // asking us for history handed out other people's 1:1 threads to the whole group. System lines
        // (join/leave/create) are local UI artifacts every client writes for itself; re-broadcasting
        // them made them look like chat messages from us. Both are excluded at the source.
        // KHANDAQ (0.2.56): so is a row still waiting in the outbox (groupPendingSend). It has not gone: it
        // goes live once somebody is there, and its id, 0 until then, is what every receiver tells copies
        // apart by. The first member to join a group got each text its founder wrote alone twice, the
        // synced copy at the time it was written and the live one when it came, so out of order too.
        // KHANDAQ (23.12.2026): the moment goes as an NSNumber. NSPredicate keeps a %f as a float, whose steps are
        // 128 s at today's times: rows up to a minute older than the 130 minutes went, or rows up to a minute in did not.
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND dateInterval > %@ AND restoredFromBackup == NO AND "
                                  @"groupPrivateMessage == NO AND groupSystemMessage == NO AND groupPendingSend == NO AND "
                                  @"beginCaptionOf == nil AND "
                                  @"(messageText != nil OR (messageFile != nil AND messageFile.fileType == %d AND messageFile.fileSize <= %llu))",
                                  chat.uniqueIdentifier, @(since), (int)OCTMessageFileTypeReady, kMaxSyncFileBytes];
        RLMResults *results = [OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate];
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1): never a row past its end or with 60 s or less left.
        results = [results objectsWithPredicate:[OCTAutoDeleteBook servedPredicateAtMs:(int64_t)(now * 1000.0)]];
        // KHANDAQ (0.2.56): in the order the chat shows them, ties included (+chatOrderSortDescriptorsAscending:).
        RLMResults *sorted = [results sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:YES]];

        for (OCTMessageAbstract *message in sorted) {
            if (message.messageFile && message.messageFile.groupMsgIdHashHex.length == 0) {
                continue;
            }

            [messages addObject:message];
        }
    });

    return messages;
}

- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                         packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock
{
    return [self groupHistorySyncPacketsForGroupNumber:groupNumber
                                                   now:[[NSDate date] timeIntervalSince1970]
                                     packetFromMessage:packetBlock];
}

- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                                         now:(NSTimeInterval)now
                                           packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock
{
    NSParameterAssert(packetBlock);

    __block NSMutableArray<NSData *> *packets = [NSMutableArray new];

    dispatch_sync(self.queue, ^{
        OCTChat *chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

        if (! chat) {
            return;
        }

        static const NSTimeInterval kHistoryWindowSeconds = 130 * 60;
        static const uint64_t kMaxSyncFileBytes = 36701;
        NSTimeInterval since = now - kHistoryWindowSeconds;
        // KHANDAQ (audit): this is the predicate history sync actually serves from — keep it identical
        // to groupMessagesForHistorySyncInChat above, private and system rows excluded. A private DM
        // (text AND its attached file payload) must never leave this device towards the group; the
        // builder in OCTNgcGroupHistSync refuses one too, so neither layer alone can leak it.
        // KHANDAQ (0.2.56): and no row still waiting in the outbox, see above.
        // KHANDAQ (23.12.2026): the moment as an NSNumber, see above.
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND dateInterval > %@ AND restoredFromBackup == NO AND "
                                  @"groupPrivateMessage == NO AND groupSystemMessage == NO AND groupPendingSend == NO AND "
                                  @"beginCaptionOf == nil AND "
                                  @"(messageText != nil OR (messageFile != nil AND messageFile.fileType == %d AND messageFile.fileSize <= %llu))",
                                  chat.uniqueIdentifier, @(since), (int)OCTMessageFileTypeReady, kMaxSyncFileBytes];
        RLMResults *results = [OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate];
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1): never a row past its end or with 60 s or less left.
        results = [results objectsWithPredicate:[OCTAutoDeleteBook servedPredicateAtMs:(int64_t)(now * 1000.0)]];
        // KHANDAQ (0.2.56): in the order the chat shows them, ties included (+chatOrderSortDescriptorsAscending:).
        RLMResults *sorted = [results sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:YES]];

        for (OCTMessageAbstract *message in sorted) {
            if (message.messageFile && message.messageFile.groupMsgIdHashHex.length == 0) {
                continue;
            }

            NSData *packet = packetBlock(message);

            if (packet) {
                [packets addObject:packet];
            }
        }
    });

    return packets;
}

- (NSUInteger)groupHistoryLongPartForGroupNumber:(uint32_t)groupNumber
                                            part:(OCTNgcHistoryLongPart *)part
                                  rowFromMessage:(BOOL (^)(OCTMessageAbstract *message))rowBlock
{
    NSParameterAssert(rowBlock);

    // None of a member never seen, or seen first within the 130 minutes.
    if (! part.readsRows) {
        return 0;
    }

    __block NSUInteger given = 0;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (task 48): in a pool of its own, as the lookups of task 48: what the query leaves goes as the read
        // ends, not with the pool of the caller, a serve of the main queue. The walk stops early, at its cap or when
        // the part is full, and what it left kept the query, and Realm the versions of the file it ran at, while
        // that pool lasted.
        @autoreleasepool {
            OCTChat *chat = [[OCTChat objectsInRealm:self.realm
                                               where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

            if (! chat) {
                return;
            }

            // The rows of the 130 minutes are chosen as above; these are older, first-hand, not edited, not the asker's.
            // The serve checks each again. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): files
            // too, whose author's key is kept with the file.
            NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                      @"chatUniqueIdentifier == %@ AND dateInterval > %@ AND dateInterval <= %@ AND "
                                      @"restoredFromBackup == NO AND groupPrivateMessage == NO AND "
                                      @"groupSystemMessage == NO AND groupPendingSend == NO AND groupHistorySync == NO AND "
                                      @"edited == NO AND beginCaptionOf == nil AND "
                                      @"(messageText != nil OR messageFile != nil) AND "
                                      @"NOT (groupPrivatePeerPubkey ==[c] %@) AND "
                                      @"NOT (messageFile.groupSenderPubkey ==[c] %@)",
                                      chat.uniqueIdentifier, @(part.after), @(part.until), part.askerPubHex ?: @"",
                                      part.askerPubHex ?: @""];
            RLMResults *results = [OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate];
            results = [results objectsWithPredicate:[OCTAutoDeleteBook servedPredicateAtMs:(int64_t)(part.now * 1000.0)]];

            // KHANDAQ (docs/NETWORK.md rule 74): a part that holds no file reads texts alone, so that no file takes the
            // place of a text among the rows it reads.
            if (! part.holdsFiles) {
                results = [results objectsWithPredicate:[NSPredicate predicateWithFormat:@"messageFile == nil"]];
            }

            RLMResults *newestFirst =
                [results sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:NO]];

            for (OCTMessageAbstract *message in newestFirst) {
                if (given >= kOCTNgcHistoryCatchUpLongPartRead) {
                    break;
                }

                given++;

                if (! rowBlock(message)) {
                    break;
                }
            }
        }
    });

    return given;
}

- (NSTimeInterval)groupNewestHistoryRowDateIntervalForGroupNumber:(uint32_t)groupNumber
{
    __block NSTimeInterval newest = 0;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (GRP-36): in a pool of its own, as the lookups of task 48: what the query leaves goes as the read
        // ends, not with the pool of the caller, which can be the event of a member's join.
        @autoreleasepool {
            OCTChat *chat = [[OCTChat objectsInRealm:self.realm
                                               where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

            if (! chat) {
                return;
            }

            RLMResults *rows = [OCTMessageAbstract objectsInRealm:self.realm
                                                            where:@"chatUniqueIdentifier == %@ AND "
                                                                  @"groupPrivateMessage == NO AND groupSystemMessage == NO "
                                                                  @"AND (messageText != nil OR messageFile != nil)",
                                                                  chat.uniqueIdentifier];
            newest = MAX(0.0, [[rows maxOfProperty:@"dateInterval"] doubleValue]);
        }
    });

    return newest;
}

- (NSArray *)groupNewMemberHistoryRowsForGroupNumber:(uint32_t)groupNumber
                                               since:(NSTimeInterval)since
                                      rowFromMessage:(id _Nullable (^)(OCTMessageAbstract *message))rowBlock
{
    NSParameterAssert(rowBlock);

    NSMutableArray *rows = [NSMutableArray new];

    dispatch_sync(self.queue, ^{
        // KHANDAQ (task 48): in a pool of its own, as the read of a long part: what its queries leave goes as the read
        // ends, not with the pool of the caller: a serve of the main queue, for the plan of its records, or the session
        // of a new member.
        @autoreleasepool {
            OCTChat *chat = [[OCTChat objectsInRealm:self.realm
                                               where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

            if (! chat) {
                return;
            }

            NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                      @"chatUniqueIdentifier == %@ AND dateInterval >= %@ AND groupSystemMessage == NO AND "
                                      @"restoredFromBackup == NO AND beginCaptionOf == nil AND "
                                      @"(messageText != nil OR messageFile != nil)",
                                      chat.uniqueIdentifier, @(since)];
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1): never a row past its end or with 60 s or less left.
            predicate = [NSCompoundPredicate andPredicateWithSubpredicates:@[
                predicate,
                [OCTAutoDeleteBook servedPredicateAtMs:(int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0)]]];
            RLMResults *sorted = [[OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate]
                                  sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:YES]];

            for (OCTMessageAbstract *message in sorted) {
                id row = rowBlock(message);

                if (row) {
                    [rows addObject:row];
                }
            }
        }
    });

    return rows;
}

- (NSTimeInterval)oldestFirstHandGroupMessageDateForGroupNumber:(uint32_t)groupNumber
{
    __block NSTimeInterval oldest = 0;

    dispatch_sync(self.queue, ^{
        OCTChat *chat = [[OCTChat objectsInRealm:self.realm where:@"isGroup == YES AND groupNumber == %d", groupNumber] firstObject];

        if (! chat) {
            return;
        }

        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND groupHistorySync == NO AND groupSystemMessage == NO AND "
                                  @"restoredFromBackup == NO AND groupPrivateMessage == NO AND "
                                  @"(messageText != nil OR messageFile != nil)",
                                  chat.uniqueIdentifier];
        OCTMessageAbstract *first = [[[OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate]
                                      sortedResultsUsingKeyPath:@"dateInterval" ascending:YES] firstObject];
        oldest = first ? MAX(0, first.dateInterval) : 0;
    });

    return oldest;
}

- (NSArray<NSData *> *)groupHistoryPacketsForMessageWithUniqueIdentifier:(NSString *)uniqueIdentifier
                                                       packetsFromMessage:(NSArray<NSData *> *(^)(OCTMessageAbstract *message))packetsBlock
{
    NSParameterAssert(packetsBlock);

    __block NSArray<NSData *> *packets = @[];

    if (uniqueIdentifier.length == 0) {
        return packets;
    }

    dispatch_sync(self.queue, ^{
        OCTMessageAbstract *message = [OCTMessageAbstract objectInRealm:self.realm forPrimaryKey:uniqueIdentifier];

        // KHANDAQ (PRF-02): a row a backup restored is never served, asked for by its id or not. KHANDAQ (GRP-37,
        // docs/LARGE-FILES.md 11.4): nor a row of a caption that came in the fields of a BEGIN: the record of its file
        // carries it, in the tail.
        if (message && ! message.isInvalidated && ! message.restoredFromBackup && message.beginCaptionOf.length == 0) {
            packets = packetsBlock(message) ?: @[];
        }
    });

    return packets;
}

/// KHANDAQ (task 48 B): whether any text of the profile has the id `messageId`, as a text keeps it (an int, see
/// -groupTextMessageExistsInChat:messageId:peerId:text:), through the index of the id of a text (OCTMessageText). The
/// lookups of a group's text by its id ask it first: the id of a text that comes in is new, and the query of the chat's
/// rows by it compared the id of each of them to say so.
- (BOOL)anyTextHasMessageId:(OCTToxMessageId)messageId
{
    __block BOOL found = NO;

    dispatch_sync(self.queue, ^{
        @autoreleasepool {
            NSPredicate *predicate = [NSPredicate predicateWithFormat:@"messageId == %d", messageId];
            found = [OCTMessageText objectsInRealm:self.realm withPredicate:predicate].count > 0;
        }
    });

    return found;
}

- (nullable OCTMessageAbstract *)firstRowOfPredicate:(nonnull NSPredicate *)predicate
                                            withText:(nonnull NSString *)text
                                          senderName:(nullable NSString *)senderName
                                        authorKeyHex:(nullable NSString *)authorKeyHex
{
    __block OCTMessageAbstract *found = nil;

    dispatch_sync(self.queue, ^{
        @autoreleasepool {
            for (OCTMessageAbstract *row in [OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate]) {
                if (OCTRowHasText(row, text, senderName, authorKeyHex)) {
                    found = row;
                    break;
                }
            }
        }
    });

    return found;
}

/// KHANDAQ (task 48): -firstRowOfPredicate:withText:senderName:authorKeyHex: of the rows of a window of time around
/// `dateInterval`; of more than kOCTTextLookupWindowRows of them, of that many nearest to it in time, the nearest first.
- (nullable OCTMessageAbstract *)rowOfWindowPredicate:(NSPredicate *)predicate
                                     nearDateInterval:(NSTimeInterval)dateInterval
                                             withText:(NSString *)text
                                           senderName:(nullable NSString *)senderName
{
    __block OCTMessageAbstract *found = nil;

    dispatch_sync(self.queue, ^{
        @autoreleasepool {
            RLMResults<OCTMessageAbstract *> *rows = [OCTMessageAbstract objectsInRealm:self.realm withPredicate:predicate];

            // KHANDAQ (task 48 D2): the rows of the window are evaluated first, and their number taken from what Realm
            // evaluated. Asked of rows not yet evaluated, the number had Realm count them by a pass of its own over the
            // chat's rows, and the comparing then ran the query once more to hand them out: the query of the window
            // of each text that came into a group ran twice. The rows of a window of more than
            // kOCTTextLookupWindowRows are sorted by a query of their own, as before.
            if (rows.firstObject == nil) {
                return;
            }

            const NSUInteger count = rows.count;

            if (count <= kOCTTextLookupWindowRows) {
                for (OCTMessageAbstract *row in rows) {
                    if (OCTRowHasText(row, text, senderName, nil)) {
                        found = row;
                        break;
                    }
                }
                return;
            }

            RLMResults<OCTMessageAbstract *> *sorted = [rows sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];
            // The first row at the time or after it; the rows before it are compared down from it, those at or after it
            // up from there, whichever of the two next is nearer in time first.
            NSUInteger after = 0;
            NSUInteger high = count;

            while (after < high) {
                const NSUInteger middle = after + (high - after) / 2;

                if (sorted[middle].dateInterval < dateInterval) {
                    after = middle + 1;
                }
                else {
                    high = middle;
                }
            }

            NSUInteger before = after;

            for (NSUInteger compared = 0; compared < kOCTTextLookupWindowRows; compared++) {
                BOOL takeAfter = after < count;

                if (takeAfter && before > 0) {
                    const NSTimeInterval laterBy = sorted[after].dateInterval - dateInterval;
                    const NSTimeInterval earlierBy = dateInterval - sorted[before - 1].dateInterval;
                    takeAfter = laterBy <= earlierBy;
                }

                OCTMessageAbstract *row = takeAfter ? sorted[after++] : sorted[--before];

                if (OCTRowHasText(row, text, senderName, nil)) {
                    found = row;
                    break;
                }
            }

            OCTLogInfo(@"text lookup: %lu rows in the window of time, the %lu nearest compared at most",
                       (unsigned long)count, (unsigned long)kOCTTextLookupWindowRows);
        }
    });

    return found;
}

- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                           messageId:(uint32_t)messageId
                              peerId:(uint32_t)peerId
                                text:(NSString *)text
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    // KHANDAQ (audit): dedup only against the PUBLIC timeline. These checks answer "do we already have
    // this group message"; a private thread is a different conversation, so matching one there both
    // swallowed an honest public message and — because a match makes history sync answer with a
    // delivery receipt — let a peer probe whether a given text exists in someone's private DMs.
    //
    // KHANDAQ (0.2.63): the id goes in as the row keeps it. toxcore draws the id of a group text at random
    // from all 32 bits, and messageText.messageId is an OCTToxMessageId, an int, so every id from 0x80000000
    // on is kept negative; passed unsigned (%u) it never equalled the kept one, and half of the texts were
    // never found by their id. A text relayed from the group's history then came in a second time next to
    // its live copy whenever its name and time differed too (QA-Live of 0.2.63: a text from Windows twice
    // on the iPhone, once under the short key Android named its author by). The retraction, reaction and
    // edit lookups in OCTSubmanagerGroupsImpl already pass the id this way.
    // KHANDAQ (task 48): the words compared on the rows the query leaves, see
    // -firstRowOfPredicate:withText:senderName:authorKeyHex:.
    // KHANDAQ (task 48 B): no text has the id, no copy of it is kept (-anyTextHasMessageId:).
    if (! [self anyTextHasMessageId:(OCTToxMessageId)messageId]) {
        return NO;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND messageText != nil AND messageText.messageId == %d",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId];

    return [self firstRowOfPredicate:predicate withText:text senderName:nil authorKeyHex:nil] != nil;
}

- (BOOL)groupPrivateTextMessageExistsInChat:(OCTChat *)chat
                               authorPubkey:(NSString *)authorPubkeyHex
                                       text:(NSString *)text
{
    NSParameterAssert(chat);

    if (chat.uniqueIdentifier.length == 0 || authorPubkeyHex.length == 0 || text.length == 0) {
        return NO;
    }

    // A private message we got keeps its author, the counterparty, in groupPrivatePeerPubkey (lower case) and their
    // peer number in groupSenderPeerId; one we sent has 0 there and our own key is never an author the sync stores.
    // KHANDAQ (task 48): the words compared on the rows of this author the query leaves, see
    // -firstRowOfPredicate:withText:senderName:authorKeyHex:.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND groupSenderPeerId != 0 AND groupPrivatePeerPubkey == %@ AND messageText != nil",
                              chat.uniqueIdentifier, authorPubkeyHex.lowercaseString];

    return [self firstRowOfPredicate:predicate withText:text senderName:nil authorKeyHex:nil] != nil;
}

- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                           messageId:(uint32_t)messageId
                                text:(NSString *)text
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    if (messageId == 0 || text.length == 0) {
        return NO;
    }

    // KHANDAQ (audit): public-timeline scope, see the peerId variant above; the id as the row keeps it (0.2.63),
    // see there too. KHANDAQ (task 48): the words compared on the rows the query leaves.
    // KHANDAQ (task 48 B): no text has the id, no copy of it is kept (-anyTextHasMessageId:).
    if (! [self anyTextHasMessageId:(OCTToxMessageId)messageId]) {
        return NO;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND messageText != nil AND messageText.messageId == %d",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId];

    return [self firstRowOfPredicate:predicate withText:text senderName:nil authorKeyHex:nil] != nil;
}

- (RLMResults *)groupPublicTextRowsInChat:(OCTChat *)chat
                                messageId:(uint32_t)messageId
                             authorKeyHex:(NSString *)authorKeyHex
{
    NSParameterAssert(chat);

    // An id of 0 is no id (a text still on its way), and the dedup of #114 skips it too.
    // KHANDAQ (task 48 B): an id no text has, none of the chat's rows either (-anyTextHasMessageId:).
    if (messageId == 0 || authorKeyHex.length != 64 || ! [self anyTextHasMessageId:(OCTToxMessageId)messageId]) {
        return [self objectsWithClass:[OCTMessageAbstract class] predicate:[NSPredicate predicateWithValue:NO]];
    }

    // The id as the row keeps it (0.2.63), see -groupTextMessageExistsInChat:messageId:peerId:text:.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND groupSystemMessage == NO AND messageText != nil"
                              @" AND messageText.messageId == %d"
                              @" AND (messageText.groupSenderPubkey ==[c] %@ OR groupPrivatePeerPubkey ==[c] %@)",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId, authorKeyHex, authorKeyHex];
    return [self objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
}

- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    if (chat.uniqueIdentifier.length == 0 || text.length == 0 || dateInterval <= 0) {
        return NO;
    }

    NSTimeInterval lower = dateInterval - windowSeconds;
    NSTimeInterval upper = dateInterval + windowSeconds;
    // KHANDAQ (#60): match on EITHER the (possibly future-clamped) display dateInterval OR the stable
    // original groupSyncDedupTimestamp. This keeps the #42 cross-path dedup working for future-dated
    // re-syncs (clamp moved dateInterval to "now", so only the original-timestamp branch matches) while
    // legacy rows (groupSyncDedupTimestamp == 0) still match via dateInterval as before.
    // KHANDAQ (audit): public-timeline scope, see the messageId variants above.
    // KHANDAQ (task 48): the words compared on the rows of the window, see
    // -rowOfWindowPredicate:nearDateInterval:withText:senderName:.
    // KHANDAQ (23.12.2026): the bounds go as NSNumbers. NSPredicate keeps a %f as a float, whose steps are 128 s at
    // today's times: a window of 3 or 45 s shrank to a single moment, and a copy stayed (#42, #88), or it grew to
    // 128 s, and the same words written again within about two minutes were taken for a copy.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND messageText != nil AND ((dateInterval >= %@ AND dateInterval <= %@) OR (groupSyncDedupTimestamp > 0 AND groupSyncDedupTimestamp >= %@ AND groupSyncDedupTimestamp <= %@))",
                              chat.uniqueIdentifier, @(lower), @(upper), @(lower), @(upper)];

    return [self rowOfWindowPredicate:predicate nearDateInterval:dateInterval withText:text senderName:nil] != nil;
}

- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                          senderName:(NSString *)senderName
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    if (chat.uniqueIdentifier.length == 0 || text.length == 0 || dateInterval <= 0) {
        return NO;
    }

    NSTimeInterval lower = dateInterval - windowSeconds;
    NSTimeInterval upper = dateInterval + windowSeconds;
    // KHANDAQ (#88): same window match as the unscoped variant, but additionally scoped to the frozen
    // sender name (resolved by stable pubkey), so a delivery-retry storm from ONE sender is collapsed
    // while an identical short text from a DIFFERENT peer in the same window is preserved. When the
    // name is unresolved (nil/empty), fall back to the unscoped check rather than match every sender.
    if (senderName.length == 0) {
        return [self groupTextMessageExistsInChat:chat text:text nearDateInterval:dateInterval windowSeconds:windowSeconds];
    }

    // KHANDAQ (audit): public-timeline scope, see the messageId variants above.
    // KHANDAQ (task 48): the words and the name compared on the rows of the window, see
    // -rowOfWindowPredicate:nearDateInterval:withText:senderName:.
    // KHANDAQ (23.12.2026): the bounds as NSNumbers, see the unscoped variant.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND messageText != nil AND ((dateInterval >= %@ AND dateInterval <= %@) OR (groupSyncDedupTimestamp > 0 AND groupSyncDedupTimestamp >= %@ AND groupSyncDedupTimestamp <= %@))",
                              chat.uniqueIdentifier, @(lower), @(upper), @(lower), @(upper)];

    return [self rowOfWindowPredicate:predicate nearDateInterval:dateInterval withText:text senderName:senderName] != nil;
}

/**
 * KHANDAQ (0.2.56): where a row synced into a chat sorts. Its time comes in whole seconds, so the rows a member
 * wrote within one second, the parts of a long text, tied and showed in no given order. It sorts a millisecond
 * after the rows of its chat already stored within that second, which keeps the order they came in: the order
 * the member that synced them holds them in. sortTimestamp orders the timeline and nothing else; the time shown,
 * the unread count and the dedup keep dateInterval and groupSyncDedupTimestamp.
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): a row of a member the history brings stands where it
 * came now; this places a text of ours the history brings back, and a row of it made ours, at the time of ours.
 */
- (NSTimeInterval)sortTimestampOfSyncedRowAt:(NSTimeInterval)dateInterval inChat:(OCTChat *)chat
{
    const NSTimeInterval second = floor(dateInterval);
    __block NSTimeInterval latest = 0.0;

    dispatch_sync(self.queue, ^{
        // The bounds go as NSNumbers: NSPredicate keeps a %f as a float, whose steps are 128 s at today's times.
        RLMResults *sameSecond = [OCTMessageAbstract objectsInRealm:self.realm
                                                              where:@"chatUniqueIdentifier == %@ AND sortTimestamp >= %@ AND sortTimestamp < %@",
                                  chat.uniqueIdentifier, @(second), @(second + 1.0)];
        latest = [[sameSecond maxOfProperty:@"sortTimestamp"] doubleValue];
    });

    if (latest < dateInterval) {
        return dateInterval;
    }

    return MIN(latest + 0.001, second + 0.999);
}

/**
 * KHANDAQ (0.2.56): which message is a chat's last once some are removed: the one that came last, as when a
 * message is added, and of the ones that came within one second (the synced rows) the last in the chat's order.
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): in a group the last in the order of the chat, where a
 * row of the history stands where it came, whatever time it says.
 */
static NSArray<RLMSortDescriptor *> *OCTLastMessageSortDescriptorsOfChat(OCTChat *chat)
{
    if (chat.isGroup) {
        return [OCTMessageAbstract chatOrderSortDescriptorsAscending:YES];
    }
    return @[
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"dateInterval" ascending:YES],
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"sortTimestamp" ascending:YES],
    ];
}

- (NSArray<RLMSortDescriptor *> *)lastMessageSortDescriptorsOfChat:(OCTChat *)chat
{
    return OCTLastMessageSortDescriptorsOfChat(chat);
}

/**
 * KHANDAQ (30.12.2026, docs/CHATLIST-LINE.md rule 8): the last message of a chat with a person once some of its rows
 * are removed, `rows` all its rows left, sorted by lastMessageSortDescriptorsOfChat:. It is the one the adds left it
 * (addMessageAbstractWithChat:...): a row of the person takes the place as it is written, and a text or a file of ours
 * takes it unless it stands before the last of ours, as the rows of a text written after the row of a file sent right
 * after it do (docs/LONG-TEXTS.md 4.5). So: of the rows written after the newest of the person, the one that stands
 * last in the chat's order; the row written last when none was written after it. On the queue.
 */
static OCTMessageAbstract *OCTLastMessageOfPersonChatAmongRows(RLMResults *rows)
{
    NSNumber *theirs = [[rows objectsWhere:@"senderUniqueIdentifier != nil"] maxOfProperty:@"dateInterval"];
    RLMResults *since = theirs ? [rows objectsWhere:@"dateInterval > %@", theirs] : rows;
    return [since sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:YES]].lastObject
        ?: rows.lastObject;
}

- (OCTMessageAbstract *)lastMessageOfPersonChatAmongRows:(RLMResults *)rows
{
    return OCTLastMessageOfPersonChatAmongRows(rows);
}

+ (OCTMessageAbstract *)lastMessageOfChat:(OCTChat *)chat inRealm:(RLMRealm *)realm
{
    RLMResults *rows = [[OCTMessageAbstract objectsInRealm:realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier]
                        sortedResultsUsingDescriptors:OCTLastMessageSortDescriptorsOfChat(chat)];
    return chat.isGroup ? rows.lastObject : OCTLastMessageOfPersonChatAmongRows(rows);
}

- (OCTMessageAbstract *)addGroupSyncedMessageWithText:(NSString *)text
                                                 type:(OCTToxMessageType)type
                                                 chat:(OCTChat *)chat
                                               peerId:(uint32_t)peerId
                                             peerName:(NSString *)peerName
                                      senderPubkeyHex:(NSString *)senderPubkeyHex
                                            messageId:(OCTToxMessageId)messageId
                                         dateInterval:(NSTimeInterval)dateInterval
{
    return [self addGroupSyncedMessageWithText:text
                                          type:type
                                          chat:chat
                                        peerId:peerId
                                      peerName:peerName
                               senderPubkeyHex:senderPubkeyHex
                                     messageId:messageId
                                  dateInterval:dateInterval
                              relayerPubkeyHex:nil];
}

- (OCTMessageAbstract *)addGroupSyncedMessageWithText:(NSString *)text
                                                 type:(OCTToxMessageType)type
                                                 chat:(OCTChat *)chat
                                               peerId:(uint32_t)peerId
                                             peerName:(NSString *)peerName
                                      senderPubkeyHex:(NSString *)senderPubkeyHex
                                            messageId:(OCTToxMessageId)messageId
                                         dateInterval:(NSTimeInterval)dateInterval
                                     relayerPubkeyHex:(NSString *)relayerPubkeyHex
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTLogInfo(@"adding synced group messageText to chat %@ peer=%u", chat, peerId);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = YES;
    messageText.type = type;
    messageText.messageId = messageId;
    messageText.groupPeerName = peerName.length > 0 ? peerName : nil;
    // KHANDAQ (audit#2 finding 1): freeze the CLAIMED author. groupSenderPeerId is volatile (NGC
    // re-issues peer ids on leave/rejoin), so it cannot be what a signature is checked against later.
    messageText.groupSenderPubkey = senderPubkeyHex.length > 0 ? senderPubkeyHex.uppercaseString : nil;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    // KHANDAQ (#60): keep the ORIGINAL sender timestamp for dedup (stable across re-syncs), but show /
    // sort / compute-unread on a NON-FUTURE time. A clock-skewed sender's future-dated synced message
    // would otherwise keep lastMessage.dateInterval > lastReadDateInterval and re-flip a read chat unread.
    NSTimeInterval nowTimestamp = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval originalTimestamp = dateInterval > 0 ? dateInterval : nowTimestamp;
    messageAbstract.dateInterval = MIN(originalTimestamp, nowTimestamp);
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): it stands where it came, as on Android and the
    // desktop, and says it came then (tsrcvd); dateInterval keeps the time it says, which it shows and by which what is
    // unread is told.
    messageAbstract.sortTimestamp = nowTimestamp;
    messageAbstract.tsrcvd = nowTimestamp;
    messageAbstract.groupSyncDedupTimestamp = originalTimestamp;
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = peerId;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.groupHistorySync = YES;
    // KHANDAQ (GRP-27, section 11 rule 5): the member who relayed it.
    messageAbstract.groupRelayerPubkey = relayerPubkeyHex.length > 0 ? relayerPubkeyHex.uppercaseString : nil;
    // KHANDAQ (audit): a history-sync packet carries no private marker and never will — the relaying
    // peer is not the counterparty of anyone's 1:1 thread, so a synced row it hands us could only ever
    // be an unverifiable claim that two OTHER members said something in private. Pin the row public
    // here so no future field on the wire can promote second-hand content into a private thread.
    messageAbstract.groupPrivateMessage = NO;
    messageAbstract.groupPrivatePeerId = 0;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        // KHANDAQ (GRP-16, rule 33): the chat's last is the row that stands last, the one that came last, and the chat
        // was active when it came.
        if (! theChat.lastMessage || OCTChatBadgeOrderOfMessage(theChat.lastMessage) <= messageAbstract.sortTimestamp) {
            theChat.lastMessage = messageAbstract;
            theChat.lastActivityDateInterval = messageAbstract.tsrcvd;
        }
    }];

    return messageAbstract;
}

- (OCTMessageAbstract *)addGroupOwnRelayedMessageWithText:(NSString *)text
                                                     type:(OCTToxMessageType)type
                                                     chat:(OCTChat *)chat
                                          authorPubkeyHex:(NSString *)authorPubkeyHex
                                                messageId:(OCTToxMessageId)messageId
                                             dateInterval:(NSTimeInterval)dateInterval
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSParameterAssert(authorPubkeyHex);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTLogInfo(@"adding a text of ours the history brought back to chat %@", chat);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = YES;
    messageText.type = type;
    messageText.messageId = messageId;
    messageText.groupPeerName = nil;
    messageText.groupSenderPubkey = authorPubkeyHex.uppercaseString;

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    NSTimeInterval nowTimestamp = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval sentTimestamp = dateInterval > 0 ? dateInterval : nowTimestamp;
    messageAbstract.dateInterval = MIN(sentTimestamp, nowTimestamp);
    messageAbstract.sortTimestamp = [self sortTimestampOfSyncedRowAt:messageAbstract.dateInterval inChat:chat];
    messageAbstract.groupSyncDedupTimestamp = sentTimestamp;
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = 0;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.groupHistorySync = NO;
    messageAbstract.groupPendingSend = NO;
    messageAbstract.groupPrivateMessage = NO;
    messageAbstract.groupPrivatePeerId = 0;
    messageAbstract.messageText = messageText;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        // KHANDAQ (GRP-16, rule 33): the chat's last only where it stands last, at its own time.
        if (! theChat.lastMessage || OCTChatBadgeOrderOfMessage(theChat.lastMessage) <= messageAbstract.sortTimestamp) {
            theChat.lastMessage = messageAbstract;
            theChat.lastActivityDateInterval = messageAbstract.dateInterval;
        }
    }];

    return messageAbstract;
}

- (void)makeGroupSyncedMessageOwn:(OCTMessageAbstract *)message
                  authorPubkeyHex:(NSString *)authorPubkeyHex
                     dateInterval:(NSTimeInterval)dateInterval
{
    NSParameterAssert(message);
    NSParameterAssert(authorPubkeyHex);

    if (message.isInvalidated || ! message.messageText) {
        return;
    }

    NSTimeInterval nowTimestamp = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval sentTimestamp = dateInterval > 0 ? dateInterval : message.dateInterval;
    NSTimeInterval shownTimestamp = MIN(sentTimestamp, nowTimestamp);
    OCTChat *chat = [self objectWithUniqueIdentifier:message.chatUniqueIdentifier class:[OCTChat class]];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): it goes from where it came to the time of ours, after
    // the rows of that second; a row of before that stands in the second of that time keeps its place.
    NSTimeInterval sortTimestamp = (chat && floor(shownTimestamp) != floor(OCTChatBadgeOrderOfMessage(message)))
        ? [self sortTimestampOfSyncedRowAt:shownTimestamp inChat:chat]
        : message.sortTimestamp;
    const BOOL wasLast = chat && [chat.lastMessage.uniqueIdentifier isEqualToString:message.uniqueIdentifier];

    [self updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.groupHistorySync = NO;
        theMessage.groupPendingSend = NO;
        theMessage.groupSenderPeerId = 0;
        theMessage.senderUniqueIdentifier = nil;
        theMessage.dateInterval = shownTimestamp;
        theMessage.sortTimestamp = sortTimestamp;
        // A text of ours came nowhere: it stands at its own time.
        theMessage.tsrcvd = 0;
        theMessage.groupSyncDedupTimestamp = sentTimestamp;
        theMessage.messageText.isDelivered = YES;
        theMessage.messageText.groupPeerName = nil;
        theMessage.messageText.groupSenderPubkey = authorPubkeyHex.uppercaseString;
    }];

    if (! wasLast) {
        return;
    }
    // KHANDAQ (GRP-16, rule 33): it was the chat's last where it came; the row that stands last now is, and the chat
    // was active when that one came.
    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        RLMResults *rows = [OCTMessageAbstract objectsInRealm:self.realm
                                                        where:@"chatUniqueIdentifier == %@", theChat.uniqueIdentifier];
        OCTMessageAbstract *last = [rows sortedResultsUsingDescriptors:[self lastMessageSortDescriptorsOfChat:theChat]]
                                   .lastObject;
        theChat.lastMessage = last;
        theChat.lastActivityDateInterval = last ? OCTArrivalOfRow(last) : 0;
    }];
}

- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                                  fileUTI:(NSString *)fileUTI
                                       groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
{
    return [self addGroupSyncedMessageWithFileName:fileName
                                          fileSize:fileSize
                                          filePath:filePath
                                          fileType:fileType
                                              chat:chat
                                            peerId:peerId
                                          peerName:peerName
                                   senderPubkeyHex:senderPubkeyHex
                                           fileUTI:fileUTI
                                 groupMsgIdHashHex:groupMsgIdHashHex
                                      dateInterval:dateInterval
                                  relayerPubkeyHex:nil];
}

- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                                  fileUTI:(NSString *)fileUTI
                                       groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(NSString *)relayerPubkeyHex
{
    return [self addGroupSyncedMessageWithFileName:fileName
                                          fileSize:fileSize
                                          filePath:filePath
                                          fileType:fileType
                                              chat:chat
                                            peerId:peerId
                                          peerName:peerName
                                   senderPubkeyHex:senderPubkeyHex
                                           fileUTI:fileUTI
                                 groupMsgIdHashHex:groupMsgIdHashHex
                                      dateInterval:dateInterval
                                  relayerPubkeyHex:relayerPubkeyHex
                                         fileBlock:nil];
}

- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                                  fileUTI:(NSString *)fileUTI
                                       groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(NSString *)relayerPubkeyHex
                                                fileBlock:(void (^)(OCTMessageFile *file))fileBlock
{
    NSParameterAssert(fileName);
    NSParameterAssert(filePath);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTLogInfo(@"adding synced group messageFile to chat %@ peer=%u file=%@", chat, peerId, fileName);

    OCTMessageFile *messageFile = [OCTMessageFile new];
    messageFile.internalFileNumber = kOCTToxFileNumberFailure;
    messageFile.fileType = fileType;
    messageFile.fileSize = fileSize;
    messageFile.fileName = fileName;
    [messageFile internalSetFilePath:filePath];
    messageFile.fileUTI = fileUTI;
    messageFile.groupMsgIdHashHex = groupMsgIdHashHex.length > 0 ? groupMsgIdHashHex : nil;
    // KHANDAQ (X-5): one that waits for a tap (Khandaq Community) has nothing of it here yet.
    messageFile.groupTransferProgress = fileType == OCTMessageFileTypeReady ? 1.0f : 0.0f;
    // KHANDAQ (audit F-6): freeze the sender label on the ROW (mirrors #82 and the synced-text path).
    // peerName was silently dropped here, so the file cell had to resolve its author through the shared
    // peer table — which is exactly why history sync used to poison that table with an unverified name.
    messageFile.groupPeerName = peerName.length > 0 ? peerName : nil;
    // KHANDAQ (audit F-6): and freeze the STABLE pubkey from the packet, like the live path (#82) does.
    // Without it the #170 re-serve had nothing to attribute this row to and fell back to the volatile
    // peerId — or, at peerId 0, to our own key. Lowercased to match the live path's stamp.
    messageFile.groupSenderPubkey = senderPubkeyHex.length > 0 ? senderPubkeyHex.lowercaseString : nil;
    if (fileBlock) {
        fileBlock(messageFile);
    }

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    // KHANDAQ (#60): same non-future clamp as the synced-text path (see addGroupSyncedMessageWithText).
    NSTimeInterval nowTimestamp = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval originalTimestamp = dateInterval > 0 ? dateInterval : nowTimestamp;
    messageAbstract.dateInterval = MIN(originalTimestamp, nowTimestamp);
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): it stands where it came, as on Android and the
    // desktop, and says it came then (tsrcvd); dateInterval keeps the time it says, which it shows and by which what is
    // unread is told.
    messageAbstract.sortTimestamp = nowTimestamp;
    messageAbstract.tsrcvd = nowTimestamp;
    messageAbstract.groupSyncDedupTimestamp = originalTimestamp;
    messageAbstract.senderUniqueIdentifier = nil;
    messageAbstract.groupSenderPeerId = peerId;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.groupHistorySync = YES;
    // KHANDAQ (GRP-27, section 11 rule 5): the member who relayed it, as for a text.
    messageAbstract.groupRelayerPubkey = relayerPubkeyHex.length > 0 ? relayerPubkeyHex.uppercaseString : nil;
    // KHANDAQ (audit): same as the synced-text path — a synced row is always a PUBLIC group row.
    messageAbstract.groupPrivateMessage = NO;
    messageAbstract.groupPrivatePeerId = 0;
    messageAbstract.messageFile = messageFile;

    [self addPlacedMessage:messageAbstract inChat:chat];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        // KHANDAQ (GRP-16, rule 33): as a text of the history, the chat's last where it came last.
        if (! theChat.lastMessage || OCTChatBadgeOrderOfMessage(theChat.lastMessage) <= messageAbstract.sortTimestamp) {
            theChat.lastMessage = messageAbstract;
            theChat.lastActivityDateInterval = messageAbstract.tsrcvd;
        }
    }];

    return messageAbstract;
}

- (nullable OCTMessageAbstract *)groupMessageWithGroupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                                              chat:(OCTChat *)chat
{
    return [self groupMessageWithGroupMsgIdHashHex:groupMsgIdHashHex senderPubkey:nil chat:chat];
}

// KHANDAQ (audit F-5): the hash no longer selects a single row — a file refused because its sender did
// not match is filed as ITS own row under the same hash, so plain firstObject could hand a caller the
// stranger's row and any sender check layered on top would then be evaluating the wrong row. Resolve
// ownership here instead, at the lookup.
- (nullable OCTMessageAbstract *)groupMessageWithGroupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                                      senderPubkey:(NSString *)senderPubkey
                                                              chat:(OCTChat *)chat
{
    if (groupMsgIdHashHex.length == 0 || chat.uniqueIdentifier.length == 0) {
        return nil;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                              chat.uniqueIdentifier, groupMsgIdHashHex];

    // KHANDAQ (15.12.2026, MED-18): in the profile. The class method looked in the default Realm, which holds no
    // messages (see init): no row was found by its id, so the row of a file left to a tap stayed Loading and its tap
    // fetched nothing, a file asked for again got a second row, its progress never showed, and the rule of a BEGIN
    // never saw a file that waits for its tap or that the person stopped.
    RLMResults *rows = [self objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    return [self groupFileRowOwnedBySenderPubkey:senderPubkey inResults:rows];
}

- (nullable OCTMessageAbstract *)groupIncompleteFileMessageForChat:(OCTChat *)chat
                                                            peerId:(uint32_t)peerId
                                                          fileName:(NSString *)fileName
{
    // KHANDAQ (#15): most recent NOT-ready incoming file message from this peer with this name. The
    // sender's retries change the file's msgIdHex between BEGIN and COMPLETE, so a hash lookup misses
    // the loading bubble and a duplicate "ready" copy gets created. Match by content instead to
    // update the existing loading bubble.
    if (chat.uniqueIdentifier.length == 0 || fileName.length == 0) {
        return nil;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
        @"chatUniqueIdentifier == %@ AND groupSenderPeerId == %u AND messageFile != nil AND messageFile.fileName ==[c] %@ AND messageFile.fileType != %d",
        chat.uniqueIdentifier, peerId, fileName, (int)OCTMessageFileTypeReady];

    // KHANDAQ (15.12.2026, MED-18): in the profile, not in the default Realm, which holds no messages (see init).
    RLMResults *rows = [self objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    return [rows sortedResultsUsingKeyPath:@"dateInterval" ascending:NO].firstObject;
}

// KHANDAQ (audit F-5): the msg-id hash rides in the clear in every group packet, so looking a row up by
// it alone let ANY member land its own payload on somebody else's loading bubble (both the chunked and
// the single-packet path end there). A row froze its sender's stable key at BEGIN, so skip the rows a
// different key is frozen on — the caller then files that file as its own message instead of dropping
// it. Rows with no frozen key (legacy, or a peer toxcore could not resolve) keep the old behaviour.
- (nullable OCTMessageAbstract *)groupFileRowOwnedBySenderPubkey:(NSString *)senderPubkey
                                                       inResults:(RLMResults<OCTMessageAbstract *> *)results
{
    for (OCTMessageAbstract *candidate in results) {
        NSString *rowPubkey = candidate.messageFile.groupSenderPubkey;

        if (rowPubkey.length > 0 && senderPubkey.length > 0 &&
            [rowPubkey caseInsensitiveCompare:senderPubkey] != NSOrderedSame) {
            continue;
        }

        return candidate;
    }

    return nil;
}

- (BOOL)markGroupIncomingFileReadyInChat:(OCTChat *)chat
                               msgIdHash:(NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(NSString *)senderPubkey
                                fileName:(NSString *)fileName
                                filePath:(NSString *)filePath
                                fileSize:(uint64_t)fileSize
{
    return [self markGroupIncomingFileReadyInChat:chat
                                        msgIdHash:msgIdHash
                                           peerId:peerId
                                     senderPubkey:senderPubkey
                                         fileName:fileName
                                         filePath:filePath
                                         fileSize:fileSize
                                    readyFilePath:NULL];
}

- (BOOL)markGroupIncomingFileReadyInChat:(OCTChat *)chat
                               msgIdHash:(NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(NSString *)senderPubkey
                                fileName:(NSString *)fileName
                                filePath:(NSString *)filePath
                                fileSize:(uint64_t)fileSize
                           readyFilePath:(NSString **)readyFilePath
{
    return [self markGroupIncomingFileReadyInChat:chat
                                        msgIdHash:msgIdHash
                                           peerId:peerId
                                     senderPubkey:senderPubkey
                                         fileName:fileName
                                         filePath:filePath
                                         fileSize:fileSize
                                            rowId:nil
                                    readyFilePath:readyFilePath];
}

/// KHANDAQ (GRP-16, docs/PARITY.md): the row of the file `msgIdHash` in `chat` whose id is `rowId`, the row written as
/// its offer came; nil for none, and for one that is no row of that file (any more). On the queue of the Realm.
- (nullable OCTMessageAbstract *)offeredGroupFileRowWithId:(nullable NSString *)rowId
                                                    inChat:(OCTChat *)chat
                                                 msgIdHash:(NSString *)msgIdHash
{
    if (rowId.length == 0 || msgIdHash.length == 0) {
        return nil;
    }

    OCTMessageAbstract *row = [OCTMessageAbstract objectInRealm:self.realm forPrimaryKey:rowId];
    NSString *rowMsgIdHash = (! row || row.isInvalidated) ? nil : row.messageFile.groupMsgIdHashHex;

    if (rowMsgIdHash.length == 0 || [rowMsgIdHash caseInsensitiveCompare:msgIdHash] != NSOrderedSame
        || ! [row.chatUniqueIdentifier isEqualToString:chat.uniqueIdentifier]) {
        return nil;
    }
    return row;
}

- (BOOL)markGroupIncomingFileReadyInChat:(OCTChat *)chat
                               msgIdHash:(NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(NSString *)senderPubkey
                                fileName:(NSString *)fileName
                                filePath:(NSString *)filePath
                                fileSize:(uint64_t)fileSize
                                   rowId:(NSString *)rowId
                           readyFilePath:(NSString **)readyFilePath
{
    if (readyFilePath) {
        *readyFilePath = nil;
    }

    // KHANDAQ (#15): find the loading bubble AND update it to ready ATOMICALLY on the manager's own
    // realm/queue. The previous approach looked up via the calling thread's default realm (which can
    // be a stale/separate instance) and then updated via this realm — so the lookup missed the
    // BEGIN's message (byHash=0/byContent=0) and a duplicate "ready" copy was created. Matching by
    // groupMsgIdHashHex first, then by sender+filename, both within this chat.
    if (chat.uniqueIdentifier.length == 0) {
        return NO;
    }

    __block BOOL handled = NO;
    // Set on the Realm's queue and handed out after it: the queue's autorelease pool must not own what the caller gets.
    __block NSString *foundReadyFilePath = nil;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (GRP-16): the row written as its offer came, by its id, the row of the file.
        OCTMessageAbstract *offered = [self offeredGroupFileRowWithId:rowId inChat:chat msgIdHash:msgIdHash];
        OCTMessageAbstract *existing = offered;

        if (! existing && msgIdHash.length > 0) {
            existing = [self groupFileRowOwnedBySenderPubkey:senderPubkey
                                                   inResults:[OCTMessageAbstract objectsInRealm:self.realm
                                                                                          where:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                                                              chat.uniqueIdentifier, msgIdHash]];
        }

        if (! existing && fileName.length > 0) {
            existing = [self groupFileRowOwnedBySenderPubkey:senderPubkey
                                                   inResults:[[OCTMessageAbstract objectsInRealm:self.realm
                                                                                           where:@"chatUniqueIdentifier == %@ AND groupSenderPeerId == %u AND messageFile != nil AND messageFile.fileName ==[c] %@ AND messageFile.fileType != %d",
                                                               chat.uniqueIdentifier, peerId, fileName, (int)OCTMessageFileTypeReady]
                                                              sortedResultsUsingKeyPath:@"dateInterval" ascending:NO]];
        }

        if (! existing || ! existing.messageFile || existing.isInvalidated) {
            return;
        }

        // KHANDAQ (audit, round 7): COMPLETE counterpart of the BEGIN guard in
        // -handleIncomingGroupFileBeginWithGroupNumber:. Both lookups above can land on OUR OWN outgoing
        // row — the msg-id hash is public, and the fileName lookup is only peer-scoped, which does not
        // exclude us when the incoming peer id is 0. Our own row carries no frozen author key, so the
        // ownership scan cannot reject it either. Letting an incoming COMPLETE finish it replaced our own
        // sent file's name/path/content with the sender's payload while the bubble still read as ours.
        // A row that is already Ready keeps the old behaviour (handled = YES, no write): that is the
        // #170 dedup which swallows a re-served copy of our own file instead of stacking a second one.
        if (! offered && existing.groupSenderPeerId == 0 && ! existing.groupHistorySync &&
            existing.messageFile.fileType != OCTMessageFileTypeReady) {
            return; // handled stays NO — the caller files the payload as the real sender's own row
        }

        handled = YES;

        if (existing.messageFile.fileType == OCTMessageFileTypeReady) {
            foundReadyFilePath = existing.messageFile.filePath;
            return;
        }

        [self.realm beginWriteTransaction];
        existing.messageFile.fileType = OCTMessageFileTypeReady;
        existing.messageFile.fileSize = fileSize;
        existing.messageFile.fileName = fileName;
        [existing.messageFile internalSetFilePath:filePath];
        existing.messageFile.groupTransferProgress = 1.0f;
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): here whole, a row of the history is no
        // longer one kept back, whichever lookup above found it (OCTMessageFilePausedByKeptBack).
        existing.messageFile.pausedBy &= ~OCTMessageFilePausedByKeptBack;
        // KHANDAQ: do NOT re-stamp the sender here. groupSenderPeerId was set at file BEGIN, when the
        // peer_id was valid for the real sender. NGC reuses peer_ids on leave/rejoin, so the peer_id
        // at COMPLETION time can belong to a different peer (or self) — overwriting it here made an
        // incoming voice/file show as another person's, or your own. Keep the begin-time attribution.
        (void)peerId;
        [self.realm commitWriteTransaction];
    });

    if (readyFilePath) {
        *readyFilePath = foundReadyFilePath;
    }

    return handled;
}

- (BOOL)markGroupIncomingFileInterruptedInChat:(OCTChat *)chat
                                     msgIdHash:(NSString *)msgIdHash
                                  senderPubkey:(NSString *)senderPubkey
{
    return [self markGroupIncomingFileInterruptedInChat:chat msgIdHash:msgIdHash senderPubkey:senderPubkey rowId:nil];
}

- (BOOL)markGroupIncomingFileInterruptedInChat:(OCTChat *)chat
                                     msgIdHash:(NSString *)msgIdHash
                                  senderPubkey:(NSString *)senderPubkey
                                         rowId:(NSString *)rowId
{
    if (chat.uniqueIdentifier.length == 0 || msgIdHash.length == 0) {
        return NO;
    }

    __block BOOL ended = NO;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (GRP-16): the row written as its offer came, by its id, while it is loading.
        OCTMessageAbstract *offered = [self offeredGroupFileRowWithId:rowId inChat:chat msgIdHash:msgIdHash];
        if (offered.messageFile.fileType != OCTMessageFileTypeLoading) {
            offered = nil;
        }
        OCTMessageAbstract *existing = offered ?:
            [self groupFileRowOwnedBySenderPubkey:senderPubkey
                                        inResults:[OCTMessageAbstract objectsInRealm:self.realm
                                                                               where:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ AND messageFile.fileType == %d",
                                                   chat.uniqueIdentifier, msgIdHash, (int)OCTMessageFileTypeLoading]];

        if (! existing || existing.isInvalidated || ! existing.messageFile) {
            return;
        }

        // Our own file is never ended here: the same test of "ours" as for a BEGIN and a COMPLETE. Our row
        // is loading for the whole upload, and its msg-id hash rides in the clear in every packet we send.
        if (! offered && existing.groupSenderPeerId == 0 && ! existing.groupHistorySync) {
            return;
        }

        [self.realm beginWriteTransaction];
        existing.messageFile.fileType = OCTMessageFileTypeCanceled;
        [self.realm commitWriteTransaction];
        ended = YES;
    });

    return ended;
}

- (BOOL)groupIncomingFileIsReadyInChat:(OCTChat *)chat
                             msgIdHash:(NSString *)msgIdHash
                          senderPubkey:(NSString *)senderPubkey
{
    if (chat.uniqueIdentifier.length == 0 || msgIdHash.length == 0) {
        return NO;
    }

    __block BOOL ready = NO;

    dispatch_sync(self.queue, ^{
        ready = [self groupFileRowOwnedBySenderPubkey:senderPubkey
                                            inResults:[OCTMessageAbstract objectsInRealm:self.realm
                                                                                   where:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ AND messageFile.fileType == %d",
                                                       chat.uniqueIdentifier, msgIdHash, (int)OCTMessageFileTypeReady]] != nil;
    });

    return ready;
}

// KHANDAQ (#170): strip the "NNN_" uniquifier prefixes that OCTFileTools/receivers prepend when
// storing a file under an already-taken name, so re-broadcast copies compare equal to the original.
NSString *OCTGroupFileBaseName(NSString *fileName)
{
    NSString *base = fileName ?: @"";
    NSRegularExpression *regex = [NSRegularExpression regularExpressionWithPattern:@"^[0-9]+_"
                                                                           options:0
                                                                             error:nil];
    for (int i = 0; i < 4; i++) {
        NSString *stripped = [regex stringByReplacingMatchesInString:base
                                                             options:0
                                                               range:NSMakeRange(0, base.length)
                                                        withTemplate:@""];
        if ([stripped isEqualToString:base]) {
            break;
        }
        base = stripped;
    }
    return base;
}

- (BOOL)groupReadyFileDuplicateExistsInChat:(OCTChat *)chat
                                   fileName:(NSString *)fileName
                                   fileSize:(uint64_t)fileSize
{
    return [self groupReadyFileDuplicateExistsInChat:chat
                                            fileName:fileName
                                            fileSize:fileSize
                                                 now:[[NSDate date] timeIntervalSince1970]];
}

- (BOOL)groupReadyFileDuplicateExistsInChat:(OCTChat *)chat
                                   fileName:(NSString *)fileName
                                   fileSize:(uint64_t)fileSize
                                        now:(NSTimeInterval)now
{
    if (chat.uniqueIdentifier.length == 0 || fileName.length == 0 || fileSize == 0) {
        return NO;
    }

    NSString *baseName = OCTGroupFileBaseName(fileName);

    if (baseName.length == 0) {
        return NO;
    }

    // 24h window: NGC group files are tiny (<=36KB); the same size + same base name arriving twice
    // within a day is a sync/re-broadcast duplicate, not a deliberate re-send of an old file.
    NSTimeInterval windowStart = now - 24.0 * 60.0 * 60.0;

    __block BOOL exists = NO;

    dispatch_sync(self.queue, ^{
        // KHANDAQ (23.12.2026): the moment as an NSNumber. NSPredicate keeps a %f as a float, whose steps are 128 s at
        // today's times: a file up to a minute older than a day was a copy, or one up to a minute younger was none.
        RLMResults *candidates = [OCTMessageAbstract
            objectsInRealm:self.realm
                     where:@"chatUniqueIdentifier == %@ AND messageFile != nil AND messageFile.fileType == %d AND messageFile.fileSize == %llu AND dateInterval > %@",
            chat.uniqueIdentifier, (int)OCTMessageFileTypeReady, fileSize, @(windowStart)];

        for (OCTMessageAbstract *candidate in candidates) {
            if ([OCTGroupFileBaseName(candidate.messageFile.fileName) caseInsensitiveCompare:baseName] == NSOrderedSame) {
                exists = YES;
                return;
            }
        }
    });

    return exists;
}

- (OCTMessageAbstract *)addMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                        fileType:(OCTMessageFileType)fileType
                                        fileSize:(OCTToxFileSize)fileSize
                                        fileName:(NSString *)fileName
                                        filePath:(NSString *)filePath
                                         fileUTI:(NSString *)fileUTI
                                            chat:(OCTChat *)chat
                                          sender:(OCTFriend *)sender
{
    return [self addMessageWithFileNumber:fileNumber
                                 fileType:fileType
                                 fileSize:fileSize
                                 fileName:fileName
                                 filePath:filePath
                                  fileUTI:fileUTI
                                     chat:chat
                                   sender:sender
                         sentDateInterval:0];
}

- (OCTMessageAbstract *)addMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                        fileType:(OCTMessageFileType)fileType
                                        fileSize:(OCTToxFileSize)fileSize
                                        fileName:(NSString *)fileName
                                        filePath:(NSString *)filePath
                                         fileUTI:(NSString *)fileUTI
                                            chat:(OCTChat *)chat
                                          sender:(OCTFriend *)sender
                                sentDateInterval:(NSTimeInterval)sentDateInterval
{
    OCTLogInfo(@"adding messageFile to chat %@, fileSize %lld", chat, fileSize);

    OCTMessageFile *messageFile = [OCTMessageFile new];
    messageFile.internalFileNumber = fileNumber;
    messageFile.fileType = fileType;
    messageFile.fileSize = fileSize;
    messageFile.fileName = fileName;
    [messageFile internalSetFilePath:filePath];
    messageFile.fileUTI = fileUTI;

    return [self addMessageAbstractWithChat:chat
                                     sender:sender
                                messageText:nil
                                messageFile:messageFile
                                messageCall:nil
                                     tssent:0
                                     tsrcvd:0
                           sentDateInterval:sentDateInterval];
}

- (OCTMessageAbstract *)addMessageCall:(OCTCall *)call
{
    OCTLogInfo(@"adding messageCall to call %@", call);

    OCTMessageCallEvent event;
    switch (call.status) {
        case OCTCallStatusDialing:
        case OCTCallStatusRinging:
            event = OCTMessageCallEventUnanswered;
            break;
        case OCTCallStatusActive:
            event = OCTMessageCallEventAnswered;
            break;
    }

    OCTMessageCall *messageCall = [OCTMessageCall new];
    messageCall.callDuration = call.callDuration;
    messageCall.callEvent = event;

    return [self addMessageAbstractWithChat:call.chat sender:call.caller messageText:nil messageFile:nil messageCall:messageCall tssent:0 tsrcvd:0];
}

#pragma mark -  Private

/// KHANDAQ (23.12.2026, TestFlight 1.4.34): the value `property` had in `oldObject`, a row of the profile as it was
/// before the update, or `absent` when the schema the profile was written with had no such property. The block below
/// runs every step above the profile's own version at once, so a step can meet a row older than the property it reads,
/// and a row asked for a property its schema lacks throws: a profile of schema 23 stopped the app at every start in
/// step 27, which read the confirmations of a file added in step 24. A step reads the row before the update through
/// this, or asks the old schema first as step 46 does; `absent` is what the step that added the property gave every
/// row, the value a profile updated one version at a time would hold.
static id OCTMigrationOldValue(RLMObject *oldObject, NSString *property, id absent)
{
    if (! oldObject || ! oldObject.objectSchema[property]) {
        return absent;
    }

    return oldObject[property];
}

+ (RLMMigrationBlock)realmMigrationBlock
{
    return ^(RLMMigration *migration, uint64_t oldSchemaVersion) {
               if (oldSchemaVersion < 1) {
                   // objcTox version 0.1.0
               }

               if (oldSchemaVersion < 2) {
                   // objcTox version 0.2.1
               }

               if (oldSchemaVersion < 3) {
                   // objcTox version 0.4.0
               }

               if (oldSchemaVersion < 4) {
                   // objcTox version 0.5.0
                   [self doMigrationVersion4:migration];
               }

               if (oldSchemaVersion < 5) {
                   // OCTMessageAbstract: chat property replaced with chatUniqueIdentifier
                   [self doMigrationVersion5:migration];
               }

               if (oldSchemaVersion < 6) {
                   // OCTSettingsStorageObject: adding genericSettingsData property.
               }

               if (oldSchemaVersion < 7) {
                   [self doMigrationVersion7:migration];
               }

               if (oldSchemaVersion < 8) {
                   [self doMigrationVersion8:migration];
               }

               if (oldSchemaVersion < 9) {}

               if (oldSchemaVersion < 10) {}

               if (oldSchemaVersion < 11) {
                   [self doMigrationVersion11:migration];
               }

               if (oldSchemaVersion < 12) {
                   [self doMigrationVersion12:migration];
               }

               if (oldSchemaVersion < 13) {
                   [self doMigrationVersion13:migration];
               }

               if (oldSchemaVersion < 14) {
                   [self doMigrationVersion14:migration];
               }

               if (oldSchemaVersion < 16) {
                   [self doMigrationVersion16:migration];
               }

               if (oldSchemaVersion < 17) {
                   [self doMigrationVersion17:migration];
               }

               if (oldSchemaVersion < 18) {
                   [self doMigrationVersion18:migration];
               }

               if (oldSchemaVersion < 19) {
                   [self doMigrationVersion19:migration];
               }

               if (oldSchemaVersion < 20) {
                   [self doMigrationVersion20:migration];
               }

               if (oldSchemaVersion < 21) {
                   [self doMigrationVersion21:migration];
               }

               if (oldSchemaVersion < 22) {
                   [self doMigrationVersion22:migration];
               }

               if (oldSchemaVersion < 23) {
                   [self doMigrationVersion23:migration];
               }

               if (oldSchemaVersion < 24) {
                   [self doMigrationVersion24:migration];
               }

               if (oldSchemaVersion < 25) {
                   [self doMigrationVersion25:migration];
               }

               if (oldSchemaVersion < 26) {
                   [self doMigrationVersion26:migration];
               }

               if (oldSchemaVersion < 27) {
                   [self doMigrationVersion27:migration];
               }

               if (oldSchemaVersion < 28) {
                   [self doMigrationVersion28:migration];
               }

               if (oldSchemaVersion < 29) {
                   [self doMigrationVersion29:migration];
               }

               if (oldSchemaVersion < 30) {
                   [self doMigrationVersion30:migration];
               }

               if (oldSchemaVersion < 31) {
                   [self doMigrationVersion31:migration];
               }

               if (oldSchemaVersion < 40) {
                   [self doMigrationVersion40:migration];
               }

               if (oldSchemaVersion < 46) {
                   [self doMigrationVersion46:migration];
               }

               // 41 adds the OCTNgcKeyValue table (audit #2 finding 1). Adding a CLASS is purely
               // additive: Realm creates an empty table and no existing object is read, rewritten
               // or enumerated, so there is deliberately nothing to do here. Left explicit rather
               // than absent so the next reader can see the version was considered, not skipped.

               // KHANDAQ (0.2.57): 43 adds three columns to OCTFriend for read receipts: seenWatermark and
               // seenReportedDateInterval (0 on every existing friend: nothing seen, nothing reported
               // yet) and seenPendingPacket (nil: nothing waits). Realm adds a column with its zero value
               // to every existing row by itself, and zero is the right start, so nothing is read or
               // rewritten here either (OCTSeenReceiptTests opens a schema-42 profile to prove it).

               // KHANDAQ (0.2.57): 44 adds OCTMessageFile.transferredBytes, the bytes a 1:1 transfer had moved
               // when the friend connection went, shown on the card of a file waiting for the connection. 0 on
               // every existing file is right (none of them waits that way yet), so nothing is read or
               // rewritten here (OCTFileResumeTests opens a schema-43 profile to prove it).

               // KHANDAQ (28.11.2026): 45 adds OCTMessageFile.replyHeader, the reply a voice note, a photo or any
               // file was sent as (packets 191 and 0x45). nil on every existing file is right: none of them was
               // sent as a reply, so nothing is read or rewritten here either.

               // KHANDAQ (task 19 B, 04.12.2026): 49 adds the OCTChatBadge table, a new class as in 41: Realm creates it
               // empty and no existing row is read or rewritten. Empty is the rule (docs/DESIGN-chatlist-badges.md
               // §2.1.8, §2.2.8): the reactions and mentions a profile held before are not new.

               // KHANDAQ (inbox #50, 29.11.2026): 46 adds the OCTGroupMember table, a new class as in 41: no
               // existing row is rewritten. It starts with what each group listed when the profile was last open
               // (doMigrationVersion46:), so the first start after the update shows those members too.

               // KHANDAQ (29.11.2026, DESIGN-contact-ids.md): 47 adds OCTFriend.address, a contact's whole ID for
               // Copy. nil on every existing friend is right: no client kept the ID a contact was added by, and
               // their packet 161 brings it once they are online, so nothing is read or rewritten here either
               // (ContactIdTests opens a schema-46 profile to prove it).

               // KHANDAQ (30.11.2026): 48 adds OCTMessageText.groupSystemPayload, the names of a group's system row
               // with the members' keys. nil on every existing row is right: the rows written before named nobody by
               // key, and they are drawn from their words as before, so nothing is read or rewritten here either.

               // KHANDAQ (GRP-25, 17.12.2026, docs/GROUP-PHOTO.md rule 29): 52 adds OCTChat.groupPhotoSetAt,
               // groupPhotoSize, groupPhotoHash and groupPhotoData, the state of a group's photo and its JPEG. 0 and nil
               // on every existing chat are right: no client kept a group's photo before, and a founder or moderator
               // gives it at the next join (rule 20), so nothing is read or rewritten here either
               // (GroupPhotoStoreTests opens a schema-51 profile to prove it).

               // KHANDAQ (inbox #185, 21.12.2026, design/DESIGN.md, "The history of an edit"): 53 adds
               // OCTMessageAbstract.earlierVersionsJSON, the words the edits of a message replaced. nil on every
               // existing row is right: nobody kept the words of an edit made before, and the sheet of such a message
               // says so, so nothing is read or rewritten here either (EditHistoryTests opens a schema-52 profile to
               // prove it).

               // KHANDAQ (PRS-02, 22.12.2026, docs/DESIGN-online-badge.md 12.5): 54 adds OCTFriend.hidesOnline and
               // OCTGroupMember.hidesOnline, that a contact or a member asks not to be shown online. NO on every
               // existing row is right: no client sent the request before, and who asks says it again at the first
               // connection, so nothing is read or rewritten here either (OnlineSeenVectorsTests opens a schema-53
               // profile to prove it).

               // KHANDAQ (C6, 23.12.2026, docs/NETWORK.md rule 36): 57 adds OCTGroupMember.firstSeenDateInterval, when
               // this device first saw a member online in the group, which the long catch-up serves it by. 0 on every
               // existing member is right: the time a member kept before was last seen may be another's (46 took it
               // from the peer rows, whose numbers toxcore gives again), so it is first seen when it is online again
               // and gets the 130 minutes alone until then; nothing is read or rewritten here either
               // (OldProfileMigrationTests opens a profile of every schema before to prove it).

               // KHANDAQ (GRP-16, 24.12.2026, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): 58 adds
               // OCTMessageAbstract.forumTopic and forumTopicTaken, where a row of a group stands and an event this
               // device took, and the OCTForumTopicDated table, the times of the rows of a group with topics. nil, NO
               // and an empty table are right: a row stored before stands in General, as it stood, and nothing moves
               // it (rule 34); no group is known to have topics before a row of a topic puts its label, which keeps the
               // times of the rows stored before it then. Nothing is read or rewritten here either
               // (OldProfileMigrationTests opens a profile of every schema before to prove it).

               // KHANDAQ (task 50, MSG-44, 26.12.2026, docs/LONG-TEXTS.md 7.9): 59 adds
               // OCTMessageAbstract.groupWholeFirst and groupWholeIndex, the whole of a group a row is a part of and
               // the place of its part, and OCTMessageText.groupWholeWords and groupWholeMap, the words and the map
               // of a whole on its first part. nil and 0 on every existing row are right: a text stored before was a
               // message of its own, as it showed, and nothing makes a whole of texts after their map waited (7.4),
               // so nothing is read or rewritten here either (OldProfileMigrationTests opens a profile of every
               // schema before to prove it). It follows 58, the topics of a group (GRP-16), above.

               // KHANDAQ (GRP-37, 29.12.2026, docs/LARGE-FILES.md 11.4): 60 adds OCTMessageAbstract.beginCaptionOf,
               // the row of the file a row of a caption that came in the fields of a BEGIN belongs to, and
               // OCTMessageFile.beginCaptionTail, the hash of the bytes that caption came in. nil on every existing
               // row is right: no client wrote such fields before, so every caption stored before came as a text of
               // the group and stays one; nothing is read or rewritten here either (OldProfileMigrationTests opens a
               // profile of every schema before to prove it).
    };
}

// KHANDAQ (inbox #50, 29.11.2026): the members known by key, from the OCTGroupPeer rows with a key of the groups the
// profile has: the members toxcore listed at the last refresh before the update. Not you (peer 0 of every group:
// toxcore numbers you first), not a row of a removed chat, one per key and group. A profile whose rows have no keys
// yet starts empty, and the members are known as they come.
+ (void)doMigrationVersion46:(RLMMigration *)migration
{
    // A profile older than the groups has no OCTGroupPeer: asked by subscript, a schema throws for a class it lacks.
    RLMObjectSchema *oldChat = [migration.oldSchema schemaForClassName:OCTChat.className];
    RLMObjectSchema *oldPeer = [migration.oldSchema schemaForClassName:OCTGroupPeer.className];

    if (! oldChat[@"isGroup"] || ! oldPeer[@"chatUniqueIdentifier"] || ! oldPeer[@"peerId"] || ! oldPeer[@"peerPublicKeyHex"]) {
        return;
    }

    const BOOL hasName = oldPeer[@"peerName"] != nil;
    const BOOL hasRole = oldPeer[@"peerRole"] != nil;
    const BOOL hasLastSeen = oldPeer[@"peerLastSeenDateInterval"] != nil;
    NSMutableSet<NSString *> *groups = [NSMutableSet set];

    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        NSString *uniqueIdentifier = oldObject[@"uniqueIdentifier"];

        if ([oldObject[@"isGroup"] boolValue] && uniqueIdentifier.length > 0) {
            [groups addObject:uniqueIdentifier];
        }
    }];

    NSMutableSet<NSString *> *seeded = [NSMutableSet set];

    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        NSString *chatUniqueIdentifier = oldObject[@"chatUniqueIdentifier"];
        NSString *publicKeyHex = [oldObject[@"peerPublicKeyHex"] lowercaseString];

        if ([oldObject[@"peerId"] intValue] == 0 || publicKeyHex.length != 64 || ! [groups containsObject:chatUniqueIdentifier]) {
            return;
        }

        NSString *uniqueIdentifier = [NSString stringWithFormat:@"%@:%@", chatUniqueIdentifier, publicKeyHex];

        if ([seeded containsObject:uniqueIdentifier]) {
            return;
        }

        [seeded addObject:uniqueIdentifier];

        NSString *name = hasName ? oldObject[@"peerName"] : nil;

        // Not the stand-in OCTTox gives a peer without a name ("Peer 7"): that number is not theirs once they are
        // offline.
        if ([name isEqualToString:[NSString stringWithFormat:@"Peer %d", [oldObject[@"peerId"] intValue]]]) {
            name = nil;
        }

        NSMutableDictionary *value = [NSMutableDictionary dictionaryWithDictionary:@{
            @"uniqueIdentifier" : uniqueIdentifier,
            @"chatUniqueIdentifier" : chatUniqueIdentifier,
            @"publicKeyHex" : publicKeyHex,
            @"role" : hasRole ? oldObject[@"peerRole"] : @(OCTToxGroupRoleUser),
            @"lastSeenDateInterval" : hasLastSeen ? oldObject[@"peerLastSeenDateInterval"] : @0,
            // KHANDAQ (PRS-02): a row made in a migration has every property of today's schema, the ones added after 46
            // too (a dynamic Realm has no defaults).
            @"hidesOnline" : @NO,
            @"firstSeenDateInterval" : @0,
        }];

        if (name.length > 0) {
            value[@"name"] = name;
        }

        [migration createObject:OCTGroupMember.className withValue:value];
    }];
}

// KHANDAQ (#H5): backfill sortTimestamp for existing rows. For old rows dateInterval was the local
// arrival stamp, so MIN(tssent, dateInterval) reproduces the sender time for late-delivered messages
// (fixing their misplacement) and the arrival time for normal/future-skewed ones — no wrong reordering
// of existing history; only the late-delivered rows move, into their true chronological slot.
+ (void)doMigrationVersion40:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        // A row older than 14 was sent at no second (14 gave every row 0).
        double ts = [OCTMigrationOldValue(oldObject, @"tssent", @0) doubleValue];
        double di = [OCTMigrationOldValue(oldObject, @"dateInterval", @0) doubleValue];
        newObject[@"sortTimestamp"] = @(ts > 0 ? MIN(ts, di) : di);
    }];
}

+ (void)doMigrationVersion4:(RLMMigration *)migration
{
    NSString *(^nonEmpty)(RLMObject *, NSString *) = ^NSString *(RLMObject *oldObject, NSString *property) {
        NSString *value = OCTMigrationOldValue(oldObject, property, nil);
        return value.length > 0 ? value : nil;
    };

    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"enteredText"] = nonEmpty(oldObject, @"enteredText");
    }];

    [migration enumerateObjects:OCTFriend.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"name"] = nonEmpty(oldObject, @"name");
        newObject[@"statusMessage"] = nonEmpty(oldObject, @"statusMessage");
    }];

    [migration enumerateObjects:OCTFriendRequest.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"message"] = nonEmpty(oldObject, @"message");
    }];

    [migration enumerateObjects:OCTMessageFile.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"fileName"] = nonEmpty(oldObject, @"fileName");
        newObject[@"fileUTI"] = nonEmpty(oldObject, @"fileUTI");
    }];

    [migration enumerateObjects:OCTMessageText.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"text"] = nonEmpty(oldObject, @"text");
    }];
}

+ (void)doMigrationVersion5:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        RLMObject *chat = OCTMigrationOldValue(oldObject, @"chat", nil);
        RLMObject *sender = OCTMigrationOldValue(oldObject, @"sender", nil);
        newObject[@"chatUniqueIdentifier"] = OCTMigrationOldValue(chat, @"uniqueIdentifier", nil);
        newObject[@"senderUniqueIdentifier"] = OCTMigrationOldValue(sender, @"uniqueIdentifier", nil);
    }];
}

+ (void)doMigrationVersion7:(RLMMigration *)migration
{
    // Before this version OCTMessageText.isDelivered was broken.
    // See https://github.com/Antidote-for-Tox/objcTox/issues/158
    //
    // After update it was fixed + resending of undelivered messages feature was introduced.
    // This fired resending all messages that were in history for all friends.
    //
    // To fix an issue and stop people suffering we mark all outgoing text messages as delivered.

    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        if (newObject[@"senderUniqueIdentifier"] != nil) {
            return;
        }

        RLMObject *messageText = newObject[@"messageText"];

        if (! messageText) {
            return;
        }

        messageText[@"isDelivered"] = @YES;
    }];
}

+ (void)doMigrationVersion8:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTFriend.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"pushToken"] = nil;
    }];
}

+ (void)doMigrationVersion11:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTFriend.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"msgv3Capability"] = @NO;
    }];
}

+ (void)doMigrationVersion12:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageText.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"msgv3HashHex"] = nil;
    }];
}

+ (void)doMigrationVersion13:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageText.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"sentPush"] = @YES;
    }];
}

+ (void)doMigrationVersion14:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"tssent"] = @0;
        newObject[@"tsrcvd"] = @0;
    }];
}

+ (void)doMigrationVersion16:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTFriend.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"capabilities2"] = nil;
    }];
}

+ (void)doMigrationVersion18:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupPeerCount"] = @0;
    }];
}

+ (void)doMigrationVersion19:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageFile.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupMsgIdHashHex"] = nil;
        newObject[@"groupTransferProgress"] = @0.0f;
    }];
}

+ (void)doMigrationVersion26:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupVoiceState"] = @0;
    }];
}

+ (void)doMigrationVersion28:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupSystemMessage"] = @NO;
    }];
}

+ (void)doMigrationVersion29:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupPendingSend"] = @NO;
    }];
}

+ (void)doMigrationVersion30:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"peerPublicKeyHex"] = nil;
    }];

    [migration enumerateObjects:OCTSettingsStorageObject.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupShowSystemMessages"] = @NO;
    }];
}

+ (void)doMigrationVersion31:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"peerLastSeenDateInterval"] = @0.0;
    }];
}

+ (void)doMigrationVersion27:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageFile.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        BOOL delivered = NO;

        // A file of a profile older than 24 had no confirmations counted (24 gave every file 0): none was delivered.
        if ([OCTMigrationOldValue(oldObject, @"fileType", nil) intValue] == OCTMessageFileTypeReady &&
            [OCTMigrationOldValue(oldObject, @"groupSyncConfirmations", @0) intValue] > 0) {
            delivered = YES;
        }

        newObject[@"isDelivered"] = @(delivered);
    }];
}

+ (void)doMigrationVersion25:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"privateLastReadDateInterval"] = @0.0;
    }];
}

+ (void)doMigrationVersion24:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupTopicLockEnabled"] = @NO;
        newObject[@"groupPeerLimit"] = @0;
    }];

    [migration enumerateObjects:OCTMessageText.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupSyncPeerKey1"] = nil;
        newObject[@"groupSyncPeerKey2"] = nil;
        newObject[@"groupSyncPeerKey3"] = nil;
    }];

    [migration enumerateObjects:OCTMessageFile.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupSyncConfirmations"] = @0;
        newObject[@"groupSyncPeerKey1"] = nil;
        newObject[@"groupSyncPeerKey2"] = nil;
        newObject[@"groupSyncPeerKey3"] = nil;
    }];
}

+ (void)doMigrationVersion23:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupTopic"] = nil;
        newObject[@"groupPassword"] = nil;
    }];

    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupPrivateMessage"] = @NO;
        newObject[@"groupPrivatePeerId"] = @0;
    }];

    [migration enumerateObjects:OCTMessageText.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupSyncConfirmations"] = @0;
    }];
}

+ (void)doMigrationVersion22:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"peerRole"] = @(OCTToxGroupRoleUser);
    }];
}

+ (void)doMigrationVersion21:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupNotificationsSilent"] = @NO;
    }];

    [migration enumerateObjects:OCTGroupPeer.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"peerNotificationsSilent"] = @NO;
    }];
}

+ (void)doMigrationVersion20:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupHistorySync"] = @NO;
    }];
}

+ (void)doMigrationVersion17:(RLMMigration *)migration
{
    [migration enumerateObjects:OCTChat.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"isGroup"] = @NO;
        newObject[@"groupNumber"] = @(-1);
        newObject[@"groupPrivacyState"] = @0;
    }];

    [migration enumerateObjects:OCTMessageAbstract.className block:^(RLMObject *oldObject, RLMObject *newObject) {
        newObject[@"groupSenderPeerId"] = @0;
    }];
}

/**
 * Only one of messageText, messageFile or messageCall can be non-nil.
 */
- (OCTMessageAbstract *)addMessageAbstractWithChat:(OCTChat *)chat
                                            sender:(OCTFriend *)sender
                                       messageText:(OCTMessageText *)messageText
                                       messageFile:(OCTMessageFile *)messageFile
                                       messageCall:(OCTMessageCall *)messageCall
                                            tssent:(UInt32)tssent
                                            tsrcvd:(UInt32)tsrcvd
{
    return [self addMessageAbstractWithChat:chat
                                     sender:sender
                                messageText:messageText
                                messageFile:messageFile
                                messageCall:messageCall
                                     tssent:tssent
                                     tsrcvd:tsrcvd
                           sentDateInterval:0];
}

+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow
{
    return [self sortTimestampOfTextWrittenInSecond:tssent
                                          arrivedAt:arrival
                                      afterALiveRow:afterALiveRow
                                        linkStoodMs:0
                                        quotedPlace:nil];
}

+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow
                                         linkStoodMs:(int64_t)linkStoodMs
                                         quotedPlace:(NSTimeInterval (^)(void))quotedPlace
{
    // A part of a long text after a part of its second that came live stands after it, though it came past the
    // window. KHANDAQ (MSG-47, version 11): and a text that came on a link that had stood for a minute: a clock of its
    // author's that runs behind ours put it at its second, over the texts of ours written before it.
    if (afterALiveRow || OCTTextCameLive(tssent, arrival) || linkStoodMs >= kOCTPersonTextLinkStoodMs) {
        return arrival;
    }
    // Rule 5: a reply to a message that stands after the start of its second stands where it came, under that message.
    if (quotedPlace && quotedPlace() > (NSTimeInterval)tssent) {
        return arrival;
    }
    return MIN((NSTimeInterval)tssent, arrival);
}

/// KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): whether the chat holds a text of this person written in
/// that second that came live. OCTMessageAbstract indexes none of these, so it is a pass over all the messages of the
/// store on its queue: asked for a text that came past the window only.
- (BOOL)holdsALiveTextInChat:(OCTChat *)chat
                  fromSender:(NSString *)senderUniqueIdentifier
             writtenInSecond:(UInt32)tssent
{
    NSPredicate *sameSecond = [NSPredicate predicateWithFormat:
        @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND tssent == %lf AND sortTimestamp > %lf",
        chat.uniqueIdentifier, senderUniqueIdentifier, (double)tssent, (double)tssent];
    __block BOOL holds = NO;
    dispatch_sync(self.queue, ^{
        holds = [OCTMessageAbstract objectsInRealm:self.realm withPredicate:sameSecond].count > 0;
    });
    return holds;
}

/**
 * @param sentDateInterval For a text this device sends, the moment it was sent, to the fraction of a
 *        second; for a file of ours to a person, the moment it was dated by (docs/LONG-TEXTS.md 4.5); 0 for anything
 *        else.
 */
- (OCTMessageAbstract *)addMessageAbstractWithChat:(OCTChat *)chat
                                            sender:(OCTFriend *)sender
                                       messageText:(OCTMessageText *)messageText
                                       messageFile:(OCTMessageFile *)messageFile
                                       messageCall:(OCTMessageCall *)messageCall
                                            tssent:(UInt32)tssent
                                            tsrcvd:(UInt32)tsrcvd
                                  sentDateInterval:(NSTimeInterval)sentDateInterval
{
    return [self addMessageAbstractWithChat:chat
                                     sender:sender
                                messageText:messageText
                                messageFile:messageFile
                                messageCall:messageCall
                                     tssent:tssent
                                     tsrcvd:tsrcvd
                           sentDateInterval:sentDateInterval
                                linkStoodMs:0
                                quotedPlace:nil
                                      marks:nil];
}

/**
 * @param linkStoodMs For a text of a person, how long the link to them had stood as it came, in ms (MSG-47); 0 when it
 *        was not up, is not known, and for anything else.
 * @param quotedPlace For a text of a person, where the message it quotes stands (MSG-47, rule 5), asked of a text that
 *        would come late otherwise, outside the queue; nil for anything else.
 * @param marks KHANDAQ (task 57): for a text of a person, the profile's key-value rows written in its one write, the
 *        keys it takes (docs/PUSH_PREVIEWS.md "A text's preview in its chat"); nil for anything else.
 */
- (OCTMessageAbstract *)addMessageAbstractWithChat:(OCTChat *)chat
                                            sender:(OCTFriend *)sender
                                       messageText:(OCTMessageText *)messageText
                                       messageFile:(OCTMessageFile *)messageFile
                                       messageCall:(OCTMessageCall *)messageCall
                                            tssent:(UInt32)tssent
                                            tsrcvd:(UInt32)tsrcvd
                                  sentDateInterval:(NSTimeInterval)sentDateInterval
                                       linkStoodMs:(int64_t)linkStoodMs
                                       quotedPlace:(NSTimeInterval (^)(void))quotedPlace
                                             marks:(NSDictionary<NSString *, NSString *> *)marks
{
    NSParameterAssert(chat);

    NSAssert( (messageText && ! messageFile && ! messageCall) ||
              (! messageText && messageFile && ! messageCall) ||
              (! messageText && ! messageFile && messageCall),
              @"Wrong options passed. Only one of messageText, messageFile or messageCall should be non-nil.");

    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.senderUniqueIdentifier = sender.uniqueIdentifier;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.tssent = tssent;
    messageAbstract.tsrcvd = tsrcvd;
    // KHANDAQ (#H5): sort by the sender's real send time (clamped non-future) so a late/offline-flushed
    // message lands in its true chronological slot — matching its displayed tssent label — and the order
    // is identical across devices. dateInterval == arrival here, so MIN keeps future-skewed senders put.
    // KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): a late one only; a text that came live stands
    // where it came, so the caption of a person's photo that came a moment before it stands under the photo.
    // Only a text that came past the window asks the store for a live part of its second. KHANDAQ (MSG-47): on a link
    // that had stood for a minute it came live, and asks nothing.
    BOOL afterALiveRow = NO;
    if (tssent > 0 && sentDateInterval <= 0 && sender.uniqueIdentifier.length > 0
        && !OCTTextCameLive(tssent, messageAbstract.dateInterval) && linkStoodMs < kOCTPersonTextLinkStoodMs) {
        afterALiveRow = [self holdsALiveTextInChat:chat fromSender:sender.uniqueIdentifier writtenInSecond:tssent];
    }
    messageAbstract.sortTimestamp = [OCTRealmManager sortTimestampOfTextWrittenInSecond:tssent
                                                                              arrivedAt:messageAbstract.dateInterval
                                                                          afterALiveRow:afterALiveRow
                                                                            linkStoodMs:linkStoodMs
                                                                            quotedPlace:quotedPlace];
    if (sentDateInterval > 0) {
        // KHANDAQ (caption above its own photo): a text this device sends sorts at the moment it was
        // sent, to the fraction of a second, as a file sorts by its own fractional time. By tssent,
        // whole seconds as msgV3 carries them, it sorted before a photo sent a moment earlier in the
        // same second, so a caption went above its photo and was not merged into it.
        // KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): also when that moment is still to come. The messages of a text
        // and a file sent right after it are dated a millisecond apart, past the clock when they go faster than that
        // (+[OCTSubmanagerChatsImpl datedMessages:inChat:]); the sooner of that moment and the moment of storing put
        // such a file among the messages of the text before it.
        messageAbstract.sortTimestamp = sentDateInterval;
    }
    messageAbstract.messageText = messageText;
    messageAbstract.messageFile = messageFile;
    messageAbstract.messageCall = messageCall;

    // KHANDAQ (task 48): a text of a person goes in with its chat's last message and time in one write transaction.
    // It waited for a second one, of the chat alone, which took a third of the time a text of theirs took to store.
    // A text of ours, a file and a call write their chat in a transaction of its own, as before.
    if (messageText && sender) {
        dispatch_sync(self.queue, ^{
            [self.realm beginWriteTransaction];

            [self.realm addObject:messageAbstract];
            // As updateObject:withBlock: does: a chat left or removed meanwhile is not written.
            if (! chat.isInvalidated) {
                chat.lastMessage = messageAbstract;
                chat.lastActivityDateInterval = messageAbstract.dateInterval;
            }
            // KHANDAQ (task 57): the keys the text takes, in the same write.
            [self writeNgcValuesInTransaction:marks removingKeys:@[]];

            [self.realm commitWriteTransaction];
        });
        return messageAbstract;
    }

    [self addObject:messageAbstract];

    [self updateObject:chat withBlock:^(OCTChat *theChat) {
        // KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): a text or a file of ours that stands before the last message of
        // ours in the chat does not take its place: the rows of a text are written after the row of a file sent right
        // after it, which stays the last.
        OCTMessageAbstract *last = theChat.lastMessage;
        const BOOL standsBefore = sentDateInterval > 0 && last != nil && ! last.isInvalidated
                                  && last.senderUniqueIdentifier == nil
                                  && last.sortTimestamp > messageAbstract.sortTimestamp;
        if (! standsBefore) {
            theChat.lastMessage = messageAbstract;
        }
        theChat.lastActivityDateInterval = messageAbstract.dateInterval;
    }];

    return messageAbstract;
}

/// KHANDAQ (task 57): the profile's key-value rows written and removed inside a write transaction on the queue, as
/// applyNgcValues:removingKeys: writes them in one of its own.
- (void)writeNgcValuesInTransaction:(NSDictionary<NSString *, NSString *> *)values removingKeys:(NSArray<NSString *> *)removedKeys
{
    for (NSString *key in removedKeys) {
        if (key.length == 0 || values[key] != nil) {
            continue;
        }
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        if (row) {
            [self.realm deleteObject:row];
        }
    }
    for (NSString *key in values) {
        if (key.length == 0) {
            continue;
        }
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];
        if (row) {
            row.value = values[key];
        }
        else {
            row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = key;
            row.value = values[key];
            [self.realm addObject:row];
        }
    }
}

- (OCTMessageAbstract *)addPushRowText:(NSString *)text
                                  chat:(OCTChat *)chat
                                sender:(OCTFriend *)sender
                          msgv3HashHex:(NSString *)msgv3HashHex
                                 state:(NSInteger)state
                                timeMs:(int64_t)timeMs
                                 marks:(NSDictionary<NSString *, NSString *> *)marks
                         removingMarks:(NSArray<NSString *> *)removedMarks
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSParameterAssert(sender);

    OCTMessageText *messageText = [OCTMessageText new];
    messageText.text = text;
    messageText.isDelivered = NO;
    messageText.type = OCTToxMessageTypeNormal;
    messageText.messageId = 0;
    messageText.msgv3HashHex = msgv3HashHex;
    messageText.pushRow = state;

    // It stands at its own time, as a text of theirs written then that came late stands (MSG-47), and came now.
    OCTMessageAbstract *messageAbstract = [OCTMessageAbstract new];
    messageAbstract.dateInterval = [[NSDate date] timeIntervalSince1970];
    messageAbstract.senderUniqueIdentifier = sender.uniqueIdentifier;
    messageAbstract.chatUniqueIdentifier = chat.uniqueIdentifier;
    messageAbstract.tssent = (NSTimeInterval)timeMs / 1000.0;
    messageAbstract.tsrcvd = 0;
    messageAbstract.sortTimestamp = (NSTimeInterval)timeMs / 1000.0;
    messageAbstract.messageText = messageText;

    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];

        [self.realm addObject:messageAbstract];
        // As a text of theirs goes in (addMessageAbstractWithChat:...): a chat left or removed meanwhile is not written.
        if (! chat.isInvalidated) {
            chat.lastMessage = messageAbstract;
            chat.lastActivityDateInterval = messageAbstract.dateInterval;
        }
        [self writeNgcValuesInTransaction:marks removingKeys:removedMarks];

        [self.realm commitWriteTransaction];
    });
    return messageAbstract;
}

- (void)takePushRow:(OCTMessageAbstract *)row
             inChat:(OCTChat *)chat
           withText:(NSString *)text
               type:(OCTToxMessageType)type
             sender:(OCTFriend *)sender
       msgv3HashHex:(NSString *)msgv3HashHex
             tssent:(UInt32)tssent
        linkStoodMs:(int64_t)linkStoodMs
        quotedPlace:(NSTimeInterval (^)(void))quotedPlace
              marks:(NSDictionary<NSString *, NSString *> *)marks
{
    NSParameterAssert(row);
    NSParameterAssert(chat);
    NSParameterAssert(text);

    if (row.isInvalidated || chat.isInvalidated) {
        return;
    }
    // Its place is the one a new text of theirs that came now gets (addMessageAbstractWithChat:...).
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    BOOL afterALiveRow = NO;
    if (tssent > 0 && sender.uniqueIdentifier.length > 0 && ! OCTTextCameLive(tssent, now)
        && linkStoodMs < kOCTPersonTextLinkStoodMs) {
        afterALiveRow = [self holdsALiveTextInChat:chat fromSender:sender.uniqueIdentifier writtenInSecond:tssent];
    }
    const NSTimeInterval sortTimestamp = [OCTRealmManager sortTimestampOfTextWrittenInSecond:tssent
                                                                                   arrivedAt:now
                                                                               afterALiveRow:afterALiveRow
                                                                                 linkStoodMs:linkStoodMs
                                                                                 quotedPlace:quotedPlace];
    NSString *chatId = chat.uniqueIdentifier;
    NSString *rowId = row.uniqueIdentifier;

    dispatch_sync(self.queue, ^{
        if (row.isInvalidated || chat.isInvalidated) {
            return;
        }
        // The parts of one second: where another row of the chat stands at that place, the row stands where it came,
        // now, after them, as a new text would; read before and with nothing else unread, the chat stays read.
        RLMResults *tied = [OCTMessageAbstract objectsInRealm:self.realm
                                                        where:@"chatUniqueIdentifier == %@ AND uniqueIdentifier != %@ AND sortTimestamp == %@",
                                                              chatId, rowId, @(sortTimestamp)];
        const BOOL comesNow = tied.count > 0;
        const NSTimeInterval lastRead = chat.lastReadDateInterval;
        BOOL staysRead = NO;
        if (comesNow && row.dateInterval <= lastRead) {
            RLMResults *unread = [OCTMessageAbstract objectsInRealm:self.realm
                                                             where:@"chatUniqueIdentifier == %@ AND uniqueIdentifier != %@ AND senderUniqueIdentifier != nil AND dateInterval > %@",
                                                                   chatId, rowId, @(lastRead)];
            staysRead = unread.count == 0;
        }

        [self.realm beginWriteTransaction];

        row.messageText.text = text;
        row.messageText.type = type;
        row.messageText.msgv3HashHex = msgv3HashHex;
        row.messageText.pushRow = OCTPushRowStateNone;
        row.tssent = tssent;
        row.sortTimestamp = sortTimestamp;
        if (comesNow) {
            row.dateInterval = now;
            if (staysRead) {
                chat.lastReadDateInterval = now;
            }
        }
        // It keeps when it came here otherwise: unread once, and no second alert. Which row is the chat's last is found
        // again, as after a removal.
        RLMResults *rows = [[OCTMessageAbstract objectsInRealm:self.realm where:@"chatUniqueIdentifier == %@", chatId]
                            sortedResultsUsingDescriptors:[self lastMessageSortDescriptorsOfChat:chat]];
        chat.lastMessage = [self lastMessageOfPersonChatAmongRows:rows];
        chat.lastActivityDateInterval = MAX(chat.lastActivityDateInterval, row.dateInterval);
        // The keys the text takes, in the same write.
        [self writeNgcValuesInTransaction:marks removingKeys:@[]];

        [self.realm commitWriteTransaction];
    });
}

#pragma mark -  Deleted messages that replies quote (inbox #10, 27.11)

- (NSArray<NSString *> *)deletedReplyTargetsInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    if (chatUniqueIdentifier.length == 0) {
        return @[];
    }
    NSString *value = [self ngcValueForKey:[kOCTDeletedReplyTargetsKeyPrefix stringByAppendingString:chatUniqueIdentifier]];
    if (value.length == 0) {
        return @[];
    }
    return [value componentsSeparatedByString:@"\n"];
}

/// Inside a write transaction, while the messages are still there: each one's date in milliseconds, as a reply to
/// it carries it (replyDateInterval: ChatReplyController.replyMeta), and its uniqueIdentifier, which a reply written
/// here names it by (MessageReplyHelper.stableLocalId), go into its chat's row.
/// KHANDAQ (27.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): one that came late (a member's text that waited,
/// MSG-35; a member's file, GRP-24; a person's text, inbox #198) is shown by when it was sent; kept by when it came,
/// hours from the head of a reply to it, a quote of it went on saying its words.
/// KHANDAQ (MSG-47, version 11): the head of a reply to a text of a person carries the second the text says, which its
/// bubble may not show (shownDateInterval: at most 2 s before it came); kept by the moment shown, a text from a clock
/// ahead of ours, or one that waited and came live, stood apart from that head, and its quote went on saying its words.
- (void)recordDeletedReplyTargetsOfMessages:(id)messages
{
    NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *byChat = [NSMutableDictionary new];
    for (OCTMessageAbstract *message in messages) {
        if (message.isInvalidated || message.chatUniqueIdentifier.length == 0 || message.uniqueIdentifier.length == 0) {
            continue;
        }
        long long dateMs = (long long)([message replyDateInterval] * 1000);
        if (dateMs <= 0) {
            continue;
        }
        NSMutableArray<NSString *> *lines = byChat[message.chatUniqueIdentifier];
        if (! lines) {
            lines = [NSMutableArray new];
            byChat[message.chatUniqueIdentifier] = lines;
        }
        [lines addObject:[NSString stringWithFormat:@"%lld %@", dateMs, message.uniqueIdentifier]];
    }

    [byChat enumerateKeysAndObjectsUsingBlock:^(NSString *chatUniqueIdentifier, NSMutableArray<NSString *> *added, BOOL *stop) {
        NSString *key = [kOCTDeletedReplyTargetsKeyPrefix stringByAppendingString:chatUniqueIdentifier];
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key];

        NSMutableOrderedSet<NSString *> *lines = [NSMutableOrderedSet new];
        if (row.value.length > 0) {
            [lines addObjectsFromArray:[row.value componentsSeparatedByString:@"\n"]];
        }
        [lines addObjectsFromArray:added];
        if (lines.count > kOCTDeletedReplyTargetsPerChat) {
            [lines removeObjectsInRange:NSMakeRange(0, lines.count - kOCTDeletedReplyTargetsPerChat)];
        }

        NSString *value = [lines.array componentsJoinedByString:@"\n"];
        if (row) {
            row.value = value;
        }
        else {
            row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = key;
            row.value = value;
            [self.realm addObject:row];
        }
    }];
}

#pragma mark -  KHANDAQ (task 50, MSG-44) the wholes of a group (docs/LONG-TEXTS.md 7.4 and 7.9)

/// Whether a row is a text of a member of the group of `author`, as a map of theirs takes one: no private message, no
/// line of the system, not ours. A live text keeps its author's key on its row; a row of the history the key it claims
/// on its text (7.5), proved or not. Ours keeps none on its row, and a text of ours the history brought back is no row
/// of the history (addGroupOwnRelayedMessageWithText), whatever key of ours it claims.
static BOOL OCTGroupWholeRowIsTextOfAuthor(OCTMessageAbstract *message, NSString *author)
{
    NSString *key = message.groupPrivatePeerPubkey;
    NSString *claimed = message.groupHistorySync ? message.messageText.groupSenderPubkey : nil;
    return message.messageText != nil && ! message.groupPrivateMessage && ! message.groupSystemMessage
        && ((key.length > 0 && [key caseInsensitiveCompare:author] == NSOrderedSame)
            || (claimed.length > 0 && [claimed caseInsensitiveCompare:author] == NSOrderedSame));
}

- (BOOL)bindGroupWholeRows:(NSArray<NSString *> *)rows
                    inChat:(OCTChat *)chat
                    author:(NSString *)author
                     words:(NSString *)words
                       map:(NSData *)map
{
    NSParameterAssert(rows);
    NSParameterAssert(chat);
    NSParameterAssert(author);
    NSParameterAssert(words);
    NSParameterAssert(map);

    __block BOOL bound = NO;
    dispatch_sync(self.queue, ^{
        if (rows.count < 2 || [NSSet setWithArray:rows].count != rows.count || chat.isInvalidated
            || author.length == 0 || words == nil || map == nil) {
            return;
        }
        NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray arrayWithCapacity:rows.count];
        NSMutableArray<NSData *> *texts = [NSMutableArray arrayWithCapacity:rows.count];
        for (NSString *row in rows) {
            OCTMessageAbstract *message = row.length > 0
                ? [OCTMessageAbstract objectInRealm:self.realm forPrimaryKey:row] : nil;
            if (message == nil || ! [message.chatUniqueIdentifier isEqualToString:chat.uniqueIdentifier]
                || ! OCTGroupWholeRowIsTextOfAuthor(message, author) || message.groupWholeFirst.length > 0) {
                return;
            }
            [messages addObject:message];
            [texts addObject:[message.messageText.text dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data]];
        }
        // 7.6a: a whole is made of its texts as they are when its last part comes, so a part edited while its map
        // waited, its new words in place of the old, makes none.
        if (! [[OCTGroupWholeReceiver wordsOfTexts:texts] isEqualToString:words]) {
            return;
        }

        OCTMessageAbstract *first = messages.firstObject;
        [self.realm beginWriteTransaction];
        NSInteger index = 1;
        for (OCTMessageAbstract *message in messages) {
            message.groupWholeFirst = first.uniqueIdentifier;
            message.groupWholeIndex = index++;
        }
        first.messageText.groupWholeWords = words;
        first.messageText.groupWholeMap = map;
        // One mark of a mention of us for the whole, on its first part: the mark of a part after it moves there.
        OCTChatBadge *moved = nil;
        for (NSUInteger i = 1; i < messages.count; i++) {
            NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindMention
                                           messageUniqueIdentifier:messages[i].uniqueIdentifier
                                                             actor:nil];
            OCTChatBadge *mark = [OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier];
            if (mark == nil) {
                continue;
            }
            if (moved == nil) {
                moved = [OCTChatBadge new];
                moved.actor = mark.actor;
                moved.cameDateInterval = mark.cameDateInterval;
            }
            [self.realm deleteObject:mark];
        }
        NSString *firstMark = [OCTChatBadge identifierForKind:OCTChatBadgeKindMention
                                      messageUniqueIdentifier:first.uniqueIdentifier
                                                        actor:nil];
        if (moved != nil && [OCTChatBadge objectInRealm:self.realm forPrimaryKey:firstMark] == nil) {
            moved.uniqueIdentifier = firstMark;
            moved.chatUniqueIdentifier = first.chatUniqueIdentifier ?: @"";
            moved.messageUniqueIdentifier = first.uniqueIdentifier;
            moved.kind = OCTChatBadgeKindMention;
            moved.emoji = @"";
            moved.messageOrder = OCTChatBadgeOrderOfMessage(first);
            [self.realm addObject:moved];
        }
        // 7.6 rule 4: the reactions that came on its later parts before it was one stand on it from now on, at its
        // first (kqGroupReactionsOfWhole); the later parts keep none. The list of chats marks a reaction to a message
        // we sent alone, and none of those is bound here, so no mark moves.
        NSMutableArray<NSString *> *reactions = [NSMutableArray array];
        for (NSUInteger i = 1; i < messages.count; i++) {
            if (messages[i].reactionsJSON.length > 0) {
                [reactions addObject:messages[i].reactionsJSON];
                messages[i].reactionsJSON = nil;
            }
        }
        if (reactions.count > 0) {
            first.reactionsJSON = kqGroupReactionsOfWhole(first.reactionsJSON, reactions);
        }
        [self.realm commitWriteTransaction];
        bound = YES;
    });
    return bound;
}

- (NSArray<OCTMessageAbstract *> *)groupWholeRowsOfFirst:(NSString *)first inChat:(OCTChat *)chat
{
    NSParameterAssert(first);
    NSParameterAssert(chat);

    __block NSArray<OCTMessageAbstract *> *rows = @[];
    dispatch_sync(self.queue, ^{
        if (first.length == 0 || chat.isInvalidated) {
            return;
        }
        rows = [self groupWholeRowsInRealmOfFirst:first chatUniqueIdentifier:chat.uniqueIdentifier];
    });
    return rows;
}

- (NSArray<OCTMessageAbstract *> *)messagesWithTheirGroupWholes:(NSArray<OCTMessageAbstract *> *)messages
{
    __block NSArray<OCTMessageAbstract *> *rows = @[];
    if (messages.count == 0) {
        return rows;
    }
    dispatch_sync(self.queue, ^{
        NSMutableArray<OCTMessageAbstract *> *taken = [NSMutableArray arrayWithCapacity:messages.count];
        NSMutableSet<NSString *> *identifiers = [NSMutableSet setWithCapacity:messages.count];
        for (OCTMessageAbstract *message in messages) {
            if (message.isInvalidated) {
                continue;
            }
            NSString *first = message.groupWholeFirst;
            NSArray<OCTMessageAbstract *> *whole = first.length > 0
                ? [self groupWholeRowsInRealmOfFirst:first chatUniqueIdentifier:message.chatUniqueIdentifier] : @[];
            for (OCTMessageAbstract *row in [whole arrayByAddingObject:message]) {
                if (row.isInvalidated || [identifiers containsObject:row.uniqueIdentifier ?: @""]) {
                    continue;
                }
                [identifiers addObject:row.uniqueIdentifier ?: @""];
                [taken addObject:row];
            }
        }
        rows = taken;
    });
    return rows;
}

- (void)unbindGroupWholeOfMessage:(OCTMessageAbstract *)message
              thenUpdateWithBlock:(void (^)(OCTMessageAbstract *theMessage))updateBlock
{
    NSParameterAssert(message);
    NSParameterAssert(updateBlock);

    dispatch_sync(self.queue, ^{
        // As updateObject:withBlock: does: a row deleted meanwhile is not written.
        if (message.isInvalidated) {
            return;
        }
        NSString *first = message.groupWholeFirst;
        NSArray<OCTMessageAbstract *> *rows = first.length > 0
            ? [self groupWholeRowsInRealmOfFirst:first chatUniqueIdentifier:message.chatUniqueIdentifier] : @[];

        [self.realm beginWriteTransaction];
        for (OCTMessageAbstract *row in rows) {
            if (row.groupWholeIndex == 1 && row.messageText != nil) {
                row.messageText.groupWholeWords = nil;
                row.messageText.groupWholeMap = nil;
            }
            row.groupWholeFirst = nil;
            row.groupWholeIndex = 0;
        }
        updateBlock(message);
        // KHANDAQ (GRP-16, task 48): the row keeps its times as they stand after the change, as every change of a row.
        [OCTForumTopicPlaces keepTimesOfRow:message realm:self.realm];
        [self.realm commitWriteTransaction];
    });
}

/// The rows of the chat whose whole's first part is `first`, in the order of their parts: by their places, then by
/// their dates, as the parts of a whole of ours whose rest waits are dated, their places 0 (7.1). In `realm`, on the
/// thread it is read on.
static NSArray<OCTMessageAbstract *> *OCTGroupWholeRowsInRealm(RLMRealm *realm,
                                                               NSString *first,
                                                               NSString *chatUniqueIdentifier)
{
    RLMResults<OCTMessageAbstract *> *found =
        [OCTMessageAbstract objectsInRealm:realm
                                     where:@"chatUniqueIdentifier == %@ AND groupWholeFirst == %@",
                                           chatUniqueIdentifier ?: @"", first];
    NSArray<RLMSortDescriptor *> *order = @[
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"groupWholeIndex" ascending:YES],
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"dateInterval" ascending:YES],
    ];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:found.count];
    for (OCTMessageAbstract *row in [found sortedResultsUsingDescriptors:order]) {
        [rows addObject:row];
    }
    return rows;
}

/// The rows of the chat whose whole's first part is `first`, in the order of their parts (OCTGroupWholeRowsInRealm).
/// On the queue.
- (NSArray<OCTMessageAbstract *> *)groupWholeRowsInRealmOfFirst:(NSString *)first
                                           chatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    return OCTGroupWholeRowsInRealm(self.realm, first, chatUniqueIdentifier);
}

+ (NSArray<OCTMessageAbstract *> *)groupWholeRowsOfRowInItsRealm:(OCTMessageAbstract *)row
{
    NSParameterAssert(row);

    if (row.isInvalidated || row.realm == nil || row.groupWholeFirst.length == 0) {
        return @[];
    }
    return OCTGroupWholeRowsInRealm(row.realm, row.groupWholeFirst, row.chatUniqueIdentifier);
}

/// Whether `rows`, those of a whole of ours in the order of its parts, are its parts all gone and placed not yet: two
/// at least, each a text that waits no more, of the place 0.
static BOOL OCTOwnGroupWholeWentWhole(NSArray<OCTMessageAbstract *> *rows)
{
    if (rows.count < 2) {
        return NO;
    }
    for (OCTMessageAbstract *row in rows) {
        if (row.isInvalidated || row.messageText == nil || row.groupPendingSend || row.groupWholeIndex != 0) {
            return NO;
        }
    }
    return YES;
}

- (void)bindOwnGroupWholeRows:(NSArray<OCTMessageAbstract *> *)rows map:(NSData *)map
{
    NSParameterAssert(rows);
    NSParameterAssert(map);

    dispatch_sync(self.queue, ^{
        if (rows.count < 2 || map.length == 0) {
            return;
        }
        OCTMessageAbstract *first = rows.firstObject;
        for (OCTMessageAbstract *row in rows) {
            if (row.isInvalidated || row.messageText == nil || row.groupWholeFirst.length > 0
                || ! [row.chatUniqueIdentifier isEqualToString:first.chatUniqueIdentifier]) {
                return;
            }
        }
        [self.realm beginWriteTransaction];
        for (OCTMessageAbstract *row in rows) {
            row.groupWholeFirst = first.uniqueIdentifier;
        }
        first.messageText.groupWholeMap = map;
        if (OCTOwnGroupWholeWentWhole(rows)) {
            [self placeOwnGroupWholeRowsInRealm:rows];
        }
        [self.realm commitWriteTransaction];
    });
}

- (void)completeOwnGroupWholeOfRow:(OCTMessageAbstract *)row
{
    NSParameterAssert(row);

    dispatch_sync(self.queue, ^{
        if (row.isInvalidated || row.groupWholeFirst.length == 0 || row.groupWholeIndex != 0) {
            return;
        }
        NSString *first = row.groupWholeFirst;
        NSArray<OCTMessageAbstract *> *rows = [self groupWholeRowsInRealmOfFirst:first
                                                            chatUniqueIdentifier:row.chatUniqueIdentifier];
        if (! [rows.firstObject.uniqueIdentifier isEqualToString:first] || ! OCTOwnGroupWholeWentWhole(rows)) {
            return;
        }
        [self.realm beginWriteTransaction];
        [self placeOwnGroupWholeRowsInRealm:rows];
        [self.realm commitWriteTransaction];
    });
}

/**
 * The rows of a whole of ours that all went, in the order of its parts, one message (7.1): the places of their parts
 * from 1, the first the words of the whole as a member reads them from its texts (OCTGroupWholeReceiver wordsOfTexts:,
 * its texts one after the other where they make none), and the reactions that came on its later parts on its first,
 * as when a whole of a member is bound (7.6 rule 4, kqGroupReactionsOfWhole). The mark of the list of chats of a
 * reaction to a later part goes to the first when the reaction of its member stands there now and did not before,
 * and goes else: where another of theirs stands, or where the first held the same one already, which is no new
 * one, whether its mark there was seen or not (docs/DESIGN-chatlist-badges.md 2.1 rule 1, as Android takes a copy
 * of a reaction). In a write transaction, on the queue.
 */
- (void)placeOwnGroupWholeRowsInRealm:(NSArray<OCTMessageAbstract *> *)rows
{
    OCTMessageAbstract *first = rows.firstObject;
    NSMutableArray<NSData *> *texts = [NSMutableArray arrayWithCapacity:rows.count];
    NSMutableString *joined = [NSMutableString string];
    NSInteger index = 1;
    for (OCTMessageAbstract *row in rows) {
        NSString *text = row.messageText.text ?: @"";
        [texts addObject:[text dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data]];
        [joined appendString:text];
        row.groupWholeIndex = index++;
    }
    first.messageText.groupWholeWords = [OCTGroupWholeReceiver wordsOfTexts:texts] ?: [joined copy];

    NSMutableArray<NSString *> *reactions = [NSMutableArray array];
    for (NSUInteger i = 1; i < rows.count; i++) {
        if (rows[i].reactionsJSON.length > 0) {
            [reactions addObject:rows[i].reactionsJSON];
            rows[i].reactionsJSON = nil;
        }
    }
    if (reactions.count == 0) {
        return;
    }
    NSString *before = first.reactionsJSON;
    first.reactionsJSON = kqGroupReactionsOfWhole(first.reactionsJSON, reactions);
    for (NSUInteger i = 1; i < rows.count; i++) {
        RLMResults<OCTChatBadge *> *found =
            [OCTChatBadge objectsInRealm:self.realm
                                   where:@"messageUniqueIdentifier == %@ AND kind == %ld",
                                         rows[i].uniqueIdentifier ?: @"", (long)OCTChatBadgeKindReaction];
        NSMutableArray<OCTChatBadge *> *marks = [NSMutableArray arrayWithCapacity:found.count];
        for (OCTChatBadge *mark in found) {
            [marks addObject:mark];
        }
        for (OCTChatBadge *mark in marks) {
            NSString *actor = mark.actor;
            NSString *emoji = mark.emoji;
            const NSTimeInterval came = mark.cameDateInterval;
            [self.realm deleteObject:mark];
            if (actor.length == 0 || ! [emoji isEqualToString:kqGroupReactionsActorEmoji(first.reactionsJSON, actor)]) {
                continue;
            }
            // KHANDAQ (MSG-46 iOS): the same reaction as the member's on the first before is no new one.
            if ([emoji isEqualToString:kqGroupReactionsActorEmoji(before, actor)]) {
                continue;
            }
            NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindReaction
                                           messageUniqueIdentifier:first.uniqueIdentifier
                                                             actor:actor];
            OCTChatBadge *kept = [OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier];
            if ([kept.emoji isEqualToString:emoji]) {
                continue;
            }
            if (kept != nil) {
                [self.realm deleteObject:kept];
            }
            OCTChatBadge *moved = [OCTChatBadge new];
            moved.uniqueIdentifier = identifier;
            moved.chatUniqueIdentifier = first.chatUniqueIdentifier ?: @"";
            moved.messageUniqueIdentifier = first.uniqueIdentifier;
            moved.kind = OCTChatBadgeKindReaction;
            moved.actor = actor;
            moved.emoji = emoji;
            moved.messageOrder = OCTChatBadgeOrderOfMessage(first);
            moved.cameDateInterval = came;
            [self.realm addObject:moved];
        }
    }
}

// Delete an NSArray, RLMArray, or RLMResults of messages from this Realm.
#pragma mark -  KHANDAQ (task 19 B) the marks of the chat list

static NSTimeInterval OCTChatBadgeOrderOfMessage(OCTMessageAbstract *message)
{
    return message.sortTimestamp > 0 ? message.sortTimestamp : message.dateInterval;
}

- (void)setChatBadgeReactionOnMessage:(OCTMessageAbstract *)message actor:(NSString *)actor emoji:(NSString *)emoji
{
    NSParameterAssert(message);
    NSParameterAssert(actor);

    dispatch_sync(self.queue, ^{
        if (message.isInvalidated || message.uniqueIdentifier.length == 0 || actor.length == 0) {
            return;
        }
        NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindReaction
                                       messageUniqueIdentifier:message.uniqueIdentifier
                                                         actor:actor];
        OCTChatBadge *kept = [OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier];
        if (! kept && emoji.length == 0) {
            return;
        }
        [self.realm beginWriteTransaction];
        if (kept) {
            [self.realm deleteObject:kept];
        }
        if (emoji.length > 0) {
            OCTChatBadge *badge = [OCTChatBadge new];
            badge.uniqueIdentifier = identifier;
            badge.chatUniqueIdentifier = message.chatUniqueIdentifier ?: @"";
            badge.messageUniqueIdentifier = message.uniqueIdentifier;
            badge.kind = OCTChatBadgeKindReaction;
            badge.actor = actor;
            badge.emoji = emoji;
            badge.messageOrder = OCTChatBadgeOrderOfMessage(message);
            badge.cameDateInterval = [[NSDate date] timeIntervalSince1970];
            [self.realm addObject:badge];
        }
        [self.realm commitWriteTransaction];
    });
}

- (void)addChatBadgeMentionOnMessage:(OCTMessageAbstract *)message author:(NSString *)author
{
    NSParameterAssert(message);

    dispatch_sync(self.queue, ^{
        if (message.isInvalidated || message.uniqueIdentifier.length == 0) {
            return;
        }
        NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindMention
                                       messageUniqueIdentifier:message.uniqueIdentifier
                                                         actor:nil];
        if ([OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier]) {
            return;
        }
        OCTChatBadge *badge = [OCTChatBadge new];
        badge.uniqueIdentifier = identifier;
        badge.chatUniqueIdentifier = message.chatUniqueIdentifier ?: @"";
        badge.messageUniqueIdentifier = message.uniqueIdentifier;
        badge.kind = OCTChatBadgeKindMention;
        badge.actor = author.uppercaseString ?: @"";
        badge.emoji = @"";
        badge.messageOrder = OCTChatBadgeOrderOfMessage(message);
        badge.cameDateInterval = [[NSDate date] timeIntervalSince1970];
        [self.realm beginWriteTransaction];
        [self.realm addObject:badge];
        [self.realm commitWriteTransaction];
    });
}

- (void)removeChatBadgeMentionOfMessage:(OCTMessageAbstract *)message
{
    NSParameterAssert(message);

    dispatch_sync(self.queue, ^{
        if (message.isInvalidated || message.uniqueIdentifier.length == 0) {
            return;
        }
        NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindMention
                                       messageUniqueIdentifier:message.uniqueIdentifier
                                                         actor:nil];
        OCTChatBadge *kept = [OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier];
        if (! kept) {
            return;
        }
        [self.realm beginWriteTransaction];
        [self.realm deleteObject:kept];
        [self.realm commitWriteTransaction];
    });
}

- (BOOL)hasChatBadgeMentionOnMessage:(OCTMessageAbstract *)message
{
    NSParameterAssert(message);

    __block BOOL has = NO;
    dispatch_sync(self.queue, ^{
        if (message.isInvalidated || message.uniqueIdentifier.length == 0) {
            return;
        }
        NSString *identifier = [OCTChatBadge identifierForKind:OCTChatBadgeKindMention
                                       messageUniqueIdentifier:message.uniqueIdentifier
                                                         actor:nil];
        has = [OCTChatBadge objectInRealm:self.realm forPrimaryKey:identifier] != nil;
    });
    return has;
}

- (void)removeChatBadgesInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
                          messageUniqueIdentifiers:(NSArray<NSString *> *)messageUniqueIdentifiers
                                              kind:(NSInteger)kind
{
    NSParameterAssert(chatUniqueIdentifier);

    dispatch_sync(self.queue, ^{
        NSMutableArray *parts = [NSMutableArray arrayWithObject:[NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@",
                                                                 chatUniqueIdentifier]];
        if (messageUniqueIdentifiers) {
            [parts addObject:[NSPredicate predicateWithFormat:@"messageUniqueIdentifier IN %@", messageUniqueIdentifiers]];
        }
        if (kind != 0) {
            [parts addObject:[NSPredicate predicateWithFormat:@"kind == %ld", (long)kind]];
        }
        RLMResults *gone = [OCTChatBadge objectsInRealm:self.realm
                                          withPredicate:[NSCompoundPredicate andPredicateWithSubpredicates:parts]];
        if (gone.count == 0) {
            return;
        }
        [self.realm beginWriteTransaction];
        [self.realm deleteObjects:gone];
        [self.realm commitWriteTransaction];
    });
}

- (void)removeChatBadgesOfActor:(NSString *)actor
{
    NSParameterAssert(actor);

    dispatch_sync(self.queue, ^{
        RLMResults *gone = [OCTChatBadge objectsInRealm:self.realm where:@"actor ==[c] %@", actor ?: @""];
        if (actor.length == 0 || gone.count == 0) {
            return;
        }
        [self.realm beginWriteTransaction];
        [self.realm deleteObjects:gone];
        [self.realm commitWriteTransaction];
    });
}

- (void)removeMessagesWithSubmessages:(id)messages
{
    for (OCTMessageAbstract *message in messages) {
        if (message.messageText) {
            [self.realm deleteObject:message.messageText];
        }
        if (message.messageFile) {
            [self.realm deleteObject:message.messageFile];
        }
        if (message.messageCall) {
            [self.realm deleteObject:message.messageCall];
        }
    }

    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the bytes kept for the BEGINs of a file of ours go with its row.
    [OCTGroupCaptionFields removeKeptOfMessages:messages realm:self.realm];
    // KHANDAQ (GRP-16): the times kept of the rows go with them.
    [OCTForumTopicPlaces removeTimesOfMessages:messages realm:self.realm];
    [self.realm deleteObjects:messages];
}

#pragma mark -  KHANDAQ (GRP-16) the topics held for each group (OCTForumTopicBook, docs/DESIGN-group-topics.md 12.5)

- (NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicsHeldOfGroupId:(NSString *)groupId
{
    if ([OCTForumTopicBook keyOfGroupId:groupId] == nil) {
        return @{};
    }
    __block NSDictionary<NSString *, OCTForumTopicHeld *> *held = @{};
    void (^read)(void) = ^{
        held = [OCTForumTopicBook heldOfGroupId:groupId realm:self.realm];
    };
    // On the queue already, the read goes on at once, as -ngcValueForKey: does.
    if (dispatch_get_specific(&kOCTRealmManagerQueueKey) == (__bridge void *)self) {
        read();
    }
    else {
        dispatch_sync(self.queue, read);
    }
    return held;
}

- (OCTForumTopicOffer *)offerForumTopic:(OCTForumTopicHeld *)topic
                                topicId:(NSString *)topicId
                                groupId:(NSString *)groupId
                             markingRow:(OCTMessageAbstract *)row
{
    if (topic == nil || [OCTForumTopicBook keyOfGroupId:groupId] == nil || ! [OCTForumTopicRules isTopicId:topicId]) {
        return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil];
    }

    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): the chat of the group, read before the write that
    // labels it once it takes the topic: the row of an event of a member hidden here labels nothing as it is stored, and
    // a topic held gives the group topics all the same. The walk its label asks for comes after the write.
    OCTChat *chat = [self chatWithGroupChatIdHex:groupId];
    NSString *chatId = (chat == nil || chat.isInvalidated) ? nil : chat.uniqueIdentifier;

    __block OCTForumTopicOffer *offer = nil;

    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];
        offer = [OCTForumTopicBook offerTopic:topic topicId:topicId groupId:groupId realm:self.realm];
        // Rule 9: the row of the event is kept as an event taken in the same write, unless its topic is past the limit
        // (rule 19). A row of another profile, or one gone, is left as it is.
        const BOOL marks = row != nil && ! row.isInvalidated && row.realm == self.realm && ! row.forumTopicTaken
                           && ! [offer.outcome isEqualToString:kOCTForumTopicOutcomeLimit];
        if (marks) {
            row.forumTopicTaken = YES;
        }
        const BOOL taken = [offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken];
        if (! marks && ! taken) {
            // Nothing changed: no write, and nobody is told of one.
            [self.realm cancelWriteTransaction];
            return;
        }
        // A topic taken labels its group, as a row of a topic and the topics of packets do.
        if (taken && chatId != nil && ! chat.isInvalidated) {
            [OCTForumTopicPlaces labelChat:chat realm:self.realm];
        }

        NSError *error = nil;
        if (! [self.realm commitWriteTransaction:&error]) {
            OCTLogWarn(@"forum topics: an offer not written: %@", error.localizedDescription);
            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
            offer = nil;
            return;
        }
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return offer;
}

- (nullable NSArray<OCTForumTopicOffer *> *)offerForumTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                                    topicIds:(NSArray<NSString *> *)topicIds
                                                     groupId:(NSString *)groupId
{
    if (topics.count != topicIds.count || [OCTForumTopicBook keyOfGroupId:groupId] == nil) {
        NSMutableArray<OCTForumTopicOffer *> *unchanged = [NSMutableArray arrayWithCapacity:topics.count];
        for (NSUInteger i = 0; i < topics.count; i++) {
            [unchanged addObject:[[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil]];
        }
        return unchanged;
    }
    if (topics.count == 0) {
        return @[];
    }
    OCTChat *chat = [self chatWithGroupChatIdHex:groupId];
    if (chat == nil) {
        return nil;
    }
    // KHANDAQ (GRP-16, task 48): the chat of the group, read before the write: the walk its label asks for comes after.
    NSString *chatId = chat.uniqueIdentifier;

    __block NSArray<OCTForumTopicOffer *> *offers = nil;

    dispatch_sync(self.queue, ^{
        [self.realm beginWriteTransaction];
        offers = [OCTForumTopicBook offerTopics:topics topicIds:topicIds groupId:groupId realm:self.realm];
        BOOL taken = NO;
        for (OCTForumTopicOffer *offer in offers) {
            taken = taken || [offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken];
        }
        if (! taken) {
            // Nothing changed: no write, and nobody is told of one.
            [self.realm cancelWriteTransaction];
            return;
        }
        // A topic taken labels its group, as a row of a topic does.
        [OCTForumTopicPlaces labelChat:chat realm:self.realm];

        NSError *error = nil;
        if (! [self.realm commitWriteTransaction:&error]) {
            OCTLogWarn(@"forum topics: the topics of packets not written: %@", error.localizedDescription);
            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
            offers = nil;
            return;
        }
        [self walkTopicTimesIfWantedOfChat:chatId];
    });

    return offers;
}

- (void)forgetForumTopicsOfGroupId:(NSString *)groupId
{
    NSString *key = [OCTForumTopicBook keyOfGroupId:groupId];
    if (key == nil) {
        return;
    }

    dispatch_sync(self.queue, ^{
        if ([OCTNgcKeyValue objectInRealm:self.realm forPrimaryKey:key] == nil) {
            return;
        }
        [self.realm beginWriteTransaction];
        [OCTForumTopicBook forgetGroupId:groupId realm:self.realm];
        NSError *error = nil;
        if (! [self.realm commitWriteTransaction:&error]) {
            OCTLogWarn(@"forum topics: the topics of a group left not forgotten: %@", error.localizedDescription);
            if (self.realm.inWriteTransaction) {
                [self.realm cancelWriteTransaction];
            }
        }
    });
}

@end
