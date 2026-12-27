// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerFilesImpl.h"
#import "OCTSpaceFiles.h"
#import "OCTLargeFileRules.h"
#import "OCTSubmanagerChats.h"
#import "OCTSubmanagerChatsImpl.h"
#import "OCTSubmanagerFilesProgressSubscriber.h"
#import "OCTTox.h"
#import "OCTTox+Private.h"
#import "OCTToxConstants.h"
#import "OCTFileBaseOperation+Private.h"
#import "OCTFileDownloadOperation.h"
#import "OCTFileUploadOperation.h"
#import "OCTRealmManager.h"
#import "OCTLogging.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTFriend.h"
#import "OCTChat.h"
#import "OCTFileStorageProtocol.h"
#import "OCTFilePathInput.h"
#import "OCTFilePathOutput.h"
#import "OCTFileDataInput.h"
#import "OCTFileDataOutput.h"
#import "OCTFileTools.h"
#import "OCTNgcGroupFileTransfer.h"
#import "OCTSettingsStorageObject.h"
#import "OCTFileReplyPacket.h"
#import "OCTFileReoffer.h"
#import "OCTAutoDeleteBook.h"
#import "NSError+OCTFile.h"
#import <Security/Security.h>

#if TARGET_OS_IPHONE
@import MobileCoreServices;
#endif

static NSString *const kDownloadsTempDirectory = @"me.dvor.objcTox.downloads";

static NSString *const kProgressSubscribersKey = @"kProgressSubscribersKey";
static NSString *const kMessageIdentifierKey = @"kMessageIdentifierKey";

static const NSTimeInterval kReofferGraceInterval = 120.0;

NSNotificationName const kOCTFileOverTheirLimitNotification = @"kOCTFileOverTheirLimitNotification";
NSString *const kOCTFileOverTheirLimitPublicKeyKey = @"kOCTFileOverTheirLimitPublicKeyKey";

/// The time of an offer of ours and of the friend's answer to it, in ms since 1970 (offersNotTaken).
static int64_t OCTFilesNowMs(void)
{
    return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

@interface OCTSubmanagerFilesImpl ()

@property (strong, nonatomic, readonly) NSOperationQueue *queue;

@property (strong, nonatomic, readonly) NSObject *filesCleanupLock;
@property (assign, nonatomic) BOOL filesCleanupInProgress;

/// KHANDAQ (0.2.57): public key of a friend -> how many times they went online or offline, so a grace that began
/// while they were online ends nothing once they have gone away and come back since.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *friendLinkGenerations;
/// KHANDAQ (0.2.57): public key of a friend -> whether they were online at the last change of their connection.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *friendLinkConnected;
/// KHANDAQ (0.2.57): public key of a friend -> when an offer of theirs last came or a transfer of theirs to us last
/// ended (system uptime). The grace counts from then (endReofferGraceForFriendWithPublicKey:generation:).
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *friendIncomingActivity;
/// KHANDAQ (28.11.2026): the replies (packet 191) that came before the row of their file, by the friend's key and the
/// file id. On the main thread, as the Realm.
@property (strong, nonatomic, readonly) OCTFileReplyWaitingStore *fileRepliesWaiting;
/// KHANDAQ (inbox #106, task 14): the asks of ours for files of each person again, by their public key; on the main
/// thread, as the Realm.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, OCTFileReofferAsks *> *reofferAsks;
/// KHANDAQ (inbox #106, task 14): the asks of each person for files of ours we answer, by their public key.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, OCTFileReofferBudget *> *reofferBudgets;
/// KHANDAQ (inbox #106, task 14): the messages of files of theirs whose ask no offer answered in time.
@property (strong, nonatomic, readonly) NSMutableSet<NSString *> *notSentAgain;
/// KHANDAQ (task 26, 08.12.2026): the files of ours offered whose upload operation is not in the queue yet, by its
/// operation id, with the chunks the friend asked for meanwhile, each [position, length]. Under its own lock: the
/// friend's asks come on the thread of Tox, the offer on the main thread.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSMutableArray<NSArray<NSNumber *> *> *> *uploadsBeingQueued;
/// KHANDAQ (task 26, 08.12.2026): those of uploadsBeingQueued the friend called off meanwhile: their operation is never
/// queued. Under the lock of uploadsBeingQueued.
@property (strong, nonatomic, readonly) NSMutableSet<NSString *> *uploadsCancelledWhileQueued;
/// KHANDAQ (task 14, docs/LARGE-FILES.md section 8): each offer of ours the friend has not taken yet, by operation id:
/// [when it went (ms since 1970), its size]. Gone at their Resume or Cancel. Under the lock of uploadsBeingQueued.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSArray<NSNumber *> *> *offersNotTaken;
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the files of theirs that stalled and wait for the next offer with
/// their part, by message, with the generation of the friend's link they stalled in (friendLinkGenerations). The grace
/// of that link does not end them: their sender only paused, and offers them again on a new connection. Main thread.
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *stalledFileGenerations;

@end

@implementation OCTSubmanagerFilesImpl
@synthesize dataSource = _dataSource;
@synthesize reofferAutoAcceptPolicy = _reofferAutoAcceptPolicy;
@synthesize friendBlockedPolicy = _friendBlockedPolicy;

#pragma mark -  Lifecycle

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _queue = [NSOperationQueue new];
    _filesCleanupLock = [NSObject new];
    _friendLinkGenerations = [NSMutableDictionary new];
    _friendLinkConnected = [NSMutableDictionary new];
    _friendIncomingActivity = [NSMutableDictionary new];
    _fileRepliesWaiting = [OCTFileReplyWaitingStore new];
    _reofferAsks = [NSMutableDictionary new];
    _reofferBudgets = [NSMutableDictionary new];
    _notSentAgain = [NSMutableSet new];
    _uploadsBeingQueued = [NSMutableDictionary new];
    _uploadsCancelledWhileQueued = [NSMutableSet new];
    _offersNotTaken = [NSMutableDictionary new];
    _stalledFileGenerations = [NSMutableDictionary new];
    _reofferGraceInterval = kReofferGraceInterval;

    return self;
}

- (void)dealloc
{
    [self.dataSource.managerGetNotificationCenter removeObserver:self];
}

+ (BOOL)keepsWaitingAfterAStart:(OCTMessageFile *)file
{
    return file.fileType == OCTMessageFileTypeWaitingConfirmation && file.groupMsgIdHashHex.length > 0
           && file.groupSenderPubkey.length > 0;
}

+ (OCTMessageFilePausedBy)pausedByAfterAStart:(OCTMessageFile *)file
{
    if (file.groupMsgIdHashHex.length > 0 && file.groupSenderPubkey.length > 0) {
        return file.pausedBy | OCTMessageFilePausedByAppClosed;
    }
    return file.pausedBy;
}

- (void)configure
{
    [self.dataSource.managerGetNotificationCenter addObserver:self
                                                     selector:@selector(friendConnectionStatusChangeNotification:)
                                                         name:kOCTFriendConnectionStatusChangeNotification
                                                       object:nil];
    [self.dataSource.managerGetNotificationCenter addObserver:self
                                                     selector:@selector(userAvatarWasUpdatedNotification)
                                                         name:kOCTUserAvatarWasUpdatedNotification
                                                       object:nil];
    [self.dataSource.managerGetNotificationCenter addObserver:self
                                                     selector:@selector(scheduleFilesCleanup)
                                                         name:kOCTScheduleFileTransferCleanupNotification
                                                       object:nil];

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSSet<NSString *> *waiting = [self keepTransfersOfLastRunWaitingForTheConnection];
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of ours the last run was sending to a group waits for it
    // now, as one queued for it, and goes on from the place its send kept; the places of files that wait no more go.
    [self queueGroupFilesOfOursTheLastRunWasSending];
    [self dropOwnSendPlacesOfGroupFilesNotWaiting];
    NSSet<NSString *> *waitingForTheirGroup = [self groupFilesOfOursWaitingForTheirGroup];

    OCTLogInfo(@"cancelling pending files...");

    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"fileType == %d OR fileType == %d OR fileType == %d",
                              OCTMessageFileTypeWaitingConfirmation, OCTMessageFileTypeLoading, OCTMessageFileTypePaused];

    [realmManager updateObjectsWithClass:[OCTMessageFile class] predicate:predicate updateBlock:^(OCTMessageFile *file) {
        // KHANDAQ (0.2.57): a 1:1 transfer of the last run waits for the connection now (see above).
        if ([waiting containsObject:file.uniqueIdentifier]) {
            return;
        }

        // KHANDAQ (task 30, 13.12.2026): a file of ours queued for a group nobody in it could get it from yet (pending:
        // OCTSubmanagerGroupsImpl sends it once somebody can) keeps waiting as it is. Its bytes are all on this device,
        // as every file of ours: the salvage below took it for a group file that had come whole, marked it ready and
        // sent, and the queue then passed it over, so it never went (a circle into a group, then the app closed).
        if ([waitingForTheirGroup containsObject:file.uniqueIdentifier]) {
            OCTLogInfo(@"keeping a group file of ours waiting for its group %@", file);
            return;
        }

        // KHANDAQ (#81): a fully-downloaded NGC group file can be persisted as Loading (a lingering
        // BEGIN bubble whose COMPLETE finalized a sibling row, or a progress row not yet flipped to
        // Ready). The blanket cancel below then turned an already-downloaded & played group video into
        // "Загрузка не удалась" after every restart. If the bytes are actually complete on disk,
        // finalize it to Ready instead of cancelling. Only applies to group files (groupMsgIdHashHex);
        // genuinely interrupted 1:1 transfers (and incomplete group temp files) still cancel.
        if (file.groupMsgIdHashHex.length > 0 && file.fileSize > 0) {
            NSString *onDiskPath = [file storedFilePath];
            if (onDiskPath.length > 0) {
                NSDictionary *attrs = [[NSFileManager defaultManager] attributesOfItemAtPath:onDiskPath error:nil];
                if (attrs && [attrs fileSize] >= file.fileSize) {
                    file.fileType = OCTMessageFileTypeReady;
                    file.groupTransferProgress = 1.0f;
                    OCTLogInfo(@"salvaging completed group file %@", file);
                    return;
                }
            }
        }

        // KHANDAQ (#165): a file QUEUED for an offline friend (faux-offline: WaitingConfirmation
        // with the failure file number, stored as -1 in the signed int property) has no live tox
        // transfer to lose — keep it queued across restarts so the delivery watchdog can resend it
        // once the friend comes online. The blanket cancel below is only for transfers that were
        // actually in-flight when the app died.
        if (file.fileType == OCTMessageFileTypeWaitingConfirmation &&
            file.internalFileNumber == (int)kOCTToxFileNumberFailure &&
            file.groupMsgIdHashHex.length == 0) {
            OCTLogInfo(@"keeping offline-queued file %@", file);
            return;
        }

        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a file of a member that waits for a tap still waits after a
        // start: nothing of it came, and the tap asks its sender for it (fetchGroupFileForMessage). It said "The download
        // stopped" after every start.
        if ([OCTSubmanagerFilesImpl keepsWaitingAfterAStart:file]) {
            OCTLogInfo(@"keeping group file waiting for a tap %@", file);
            return;
        }

        // KHANDAQ (0.2.57): a group file that stopped coming leaves its bytes in its hidden file, never under its name
        // (OCTNgcGroupFileTransfer partialPathForGroupFilePath:msgIdHex:); nothing goes on with them.
        if (file.groupMsgIdHashHex.length > 0) {
            NSString *path = [file storedFilePath];
            if (path.length > 0) {
                NSString *partial = [OCTNgcGroupFileTransfer partialPathForGroupFilePath:path msgIdHex:file.groupMsgIdHashHex];
                [[NSFileManager defaultManager] removeItemAtPath:partial error:nil];
            }
        }

        // KHANDAQ (task 24, section 11.2): a member's group file under way says that the app closed on it.
        file.pausedBy = [OCTSubmanagerFilesImpl pausedByAfterAStart:file];
        file.fileType = OCTMessageFileTypeCanceled;
        OCTLogInfo(@"cancelling file %@", file);
    }];

    OCTLogInfo(@"cancelling pending files... done");

    NSFileManager *fileManager = [NSFileManager defaultManager];

    // KHANDAQ (0.2.57): 1:1 downloads keep their bytes next to the result now (OCTFilePathOutput
    // initWithResultFilePath:ownerIdentifier:), so a restart leaves them; this directory holds what older versions left.
    NSString *downloads = [self downloadsTempDirectory];
    OCTLogInfo(@"clearing downloads temp directory %@\ncontents %@",
               downloads,
               [fileManager contentsOfDirectoryAtPath:downloads error:nil]);
    [fileManager removeItemAtPath:downloads error:nil];

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): the parts a person's and a group's files left go out of the
    // iCloud backup, as a part does from its start now; a walk of the disk, off the main thread.
    NSString *received = [self downloadsDirectory];
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
        NSUInteger marked = [OCTFilePathOutput keepPartialFilesOutOfBackupUnderDirectory:received];
        OCTLogInfo(@"parts taken out of the backup: %lu", (unsigned long)marked);
    });

    [self scheduleFilesCleanup];
}

#pragma mark -  Public

- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    [self sendData:data withFileName:fileName replyHeader:nil toChat:chat failureBlock:failureBlock];
}

- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
     replyHeader:(nullable NSString *)replyHeader
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    [self sendData:data withFileName:fileName replyHeader:replyHeader fileIdHex:nil toChat:chat failureBlock:failureBlock];
}

- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
     replyHeader:(nullable NSString *)replyHeader
       fileIdHex:(nullable NSString *)fileIdHex
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    NSParameterAssert(data);
    NSParameterAssert(fileName);
    NSParameterAssert(chat);

    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): one over the cap is refused before it is written.
    if (! [OCTLargeFileRules withinCap:(uint64_t)data.length]) {
        OCTLogWarn(@"refused: %lu bytes are over the cap of a file", (unsigned long)data.length);
        if (failureBlock) {
            failureBlock([NSError sendFileErrorTooLarge]);
        }
        return;
    }

    NSString *filePath = [OCTFileTools createNewFilePathInDirectory:[self uploadsDirectory] fileName:fileName];

    if (! [data writeToFile:filePath atomically:NO]) {
        OCTLogWarn(@"cannot save data to uploads directory.");
        if (failureBlock) {
            failureBlock([NSError sendFileErrorCannotSaveFileToUploads]);
        }
        return;
    }

    [self sendFileAtPath:filePath
           moveToUploads:NO
             replyHeader:replyHeader
               fileIdHex:fileIdHex
                  toChat:chat
            failureBlock:failureBlock];
}

- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    [self sendFileAtPath:filePath moveToUploads:moveToUploads replyHeader:nil toChat:chat failureBlock:failureBlock];
}

- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    [self sendFileAtPath:filePath
           moveToUploads:moveToUploads
             replyHeader:replyHeader
               fileIdHex:nil
                  toChat:chat
            failureBlock:failureBlock];
}

- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
             fileIdHex:(nullable NSString *)fileIdHex
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    NSParameterAssert(filePath);
    NSParameterAssert(chat);

    NSString *fileName = [filePath lastPathComponent];
    NSError *error;

    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): one over the cap is refused before anything of it is moved,
    // copied or offered; a file of exactly the cap goes.
    NSDictionary *chosen = [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:nil];
    if (chosen && ! [OCTLargeFileRules withinCap:[chosen[NSFileSize] unsignedLongLongValue]]) {
        OCTLogWarn(@"refused: %@ is over the cap of a file", fileName);
        if (failureBlock) {
            failureBlock([NSError sendFileErrorTooLarge]);
        }
        return;
    }

    if (moveToUploads) {
        NSString *toPath = [OCTFileTools createNewFilePathInDirectory:[self uploadsDirectory] fileName:fileName];

        if (! [[NSFileManager defaultManager] moveItemAtPath:filePath toPath:toPath error:&error]) {
            OCTLogWarn(@"cannot move file to uploads %@", error);
            if (failureBlock) {
                failureBlock([NSError sendFileErrorCannotSaveFileToUploads]);
            }
            return;
        }

        filePath = toPath;
    }

    NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:nil];

    if (! attributes) {
        OCTLogWarn(@"cannot read file %@", filePath);
        if (failureBlock) {
            failureBlock([NSError sendFileErrorCannotReadFile]);
        }
        return;
    }

    OCTToxFileSize fileSize = [attributes[NSFileSize] longLongValue];
    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): in the open second space the file is kept sealed under the
    // space's key, and the transfer reads its plain copy; the message keeps the sealed one.
    NSString *keptPath = filePath;
    if ([OCTSpaceFiles isInSpace:filePath]) {
        if (! [OCTSpaceFiles sealFileAtPath:filePath toPath:filePath keepPlainCopy:YES]) {
            OCTLogWarn(@"cannot seal the file in uploads");
            if (failureBlock) {
                failureBlock([NSError sendFileErrorCannotSaveFileToUploads]);
            }
            return;
        }
        filePath = [OCTSpaceFiles transferPathForPath:keptPath] ?: keptPath;
    }
    OCTFriend *friend = [chat.friends firstObject];
    // KHANDAQ (media albums): an item of an album goes with its tag as its Tox file id; any other file lets toxcore
    // choose one.
    NSData *givenFileId = [self fileIdFromHex:fileIdHex];

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): under the chat's timer the file carries its end, sent (the moment its
    // entry is made) + period; its 166 goes right before each offer, so its Tox file id is chosen here.
    OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
    const int64_t autoDeleteNow = [autoDelete nowMs];
    const int64_t autoDeletePeriod = [autoDelete periodOfOursInChat:chat atMs:autoDeleteNow];
    const int64_t autoDeleteSent = autoDeleteNow / 1000;
    if (autoDeletePeriod > 0) {
        if (givenFileId == nil) {
            fileIdHex = [self newFileIdHex];
            givenFileId = [self fileIdFromHex:fileIdHex];
        }
        NSData *endPacket = givenFileId ? [OCTAutoDelete endPacketWithKind:OCTAutoDeleteKindFile
                                                                    anchor:givenFileId
                                                               sentSeconds:autoDeleteSent
                                                                    period:autoDeletePeriod] : nil;
        if (endPacket) {
            [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:endPacket error:nil];
        }
    }

    OCTToxFileNumber fileNumber = [[self.dataSource managerGetTox] fileSendWithFriendNumber:friend.friendNumber
                                                                                       kind:OCTToxFileKindData
                                                                                   fileSize:fileSize
                                                                                     fileId:givenFileId
                                                                                   fileName:fileName
                                                                                      error:&error];

    if (fileNumber == kOCTToxFileNumberFailure) {
        if ((error.code == OCTToxErrorFileSendFriendNotConnected) &&
            [self.dataSource managerUseFauxOfflineMessaging]) {
            OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

            // KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): dated after the messages of ours dated before it, so it
            // stands after the last message of a text sent right before it, whose row may be written after its own.
            const NSTimeInterval dated = [OCTSubmanagerChatsImpl datedMessages:1 inChat:chat];
            OCTMessageAbstract *queued = [realmManager addMessageWithFileNumber:kOCTToxFileNumberFailure
                                                                       fileType:OCTMessageFileTypeWaitingConfirmation
                                                                       fileSize:fileSize
                                                                       fileName:fileName
                                                                       filePath:keptPath
                                                                        fileUTI:[self fileUTIFromFileName:fileName]
                                                                           chat:chat
                                                                         sender:nil
                                                               sentDateInterval:dated];

            // KHANDAQ (0.2.64): the queued file takes its Tox file id now rather than at its first offer
            // (which passes this id, retrySendingFile), so the wake names the event the friend's device later
            // matches the arriving file to (docs/PUSH_PREVIEWS.md). KHANDAQ (media albums): the id given, an
            // album's tag, when there is one.
            if (givenFileId != nil) {
                NSString *givenHex = fileIdHex.uppercaseString;
                [self updateMessageFile:queued withBlock:^(OCTMessageFile *file) {
                    file.fileIdHex = givenHex;
                }];
            }
            [self stampNewFileIdHexOnMessage:queued];
            [autoDelete markOurs:queued sentSeconds:autoDeleteSent period:autoDeletePeriod];
            // KHANDAQ (28.11.2026): its reply goes with each offer (retrySendingFile), the first one too.
            [self keepReplyHeader:replyHeader onMessage:queued];
            [self wakeFriendForQueuedFile:queued inChat:chat];
            return;
        }

        OCTLogWarn(@"cannot send file %@", error);
        if (failureBlock) {
            failureBlock([NSError sendFileErrorFromToxFileSendError:error.code]);
        }
        return;
    }

    // KHANDAQ (task 26, 08.12.2026): a friend who takes files by themselves (the desktop does within a few ms) asks
    // for chunks before the operation is in the queue: they wait for it (holdChunkRequests...). The id the file went
    // with is read now, before a cancel can end the file and take it along: a circle keeps its tag.
    [self holdChunkRequestsOfFileNumber:fileNumber friendNumber:friend.friendNumber offeredSize:fileSize];
    NSString *sentFileIdHex = [self fileIdHexForFileNumber:fileNumber friendNumber:friend.friendNumber] ?: fileIdHex.uppercaseString;

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): dated after the messages of ours dated before it, as a file that
    // waits for the friend is.
    const NSTimeInterval dated = [OCTSubmanagerChatsImpl datedMessages:1 inChat:chat];
    OCTMessageAbstract *message = [realmManager addMessageWithFileNumber:fileNumber
                                                                fileType:OCTMessageFileTypeWaitingConfirmation
                                                                fileSize:fileSize
                                                                fileName:fileName
                                                                filePath:keptPath
                                                                 fileUTI:[self fileUTIFromFileName:fileName]
                                                                    chat:chat
                                                                  sender:nil
                                                        sentDateInterval:dated];
    if (! message) {
        OCTLogWarn(@"no row for the file offered %@: it is called off", fileName);
        [self dropHeldChunksOfFileNumber:fileNumber friendNumber:friend.friendNumber];
        if (failureBlock) {
            failureBlock([NSError sendFileErrorInternalError]);
        }
        return;
    }
    [self stampFileIdHex:sentFileIdHex onMessage:message];
    [autoDelete markOurs:message sentSeconds:autoDeleteSent period:autoDeletePeriod];
    // KHANDAQ (28.11.2026): the reply it answers, kept on our row and told to the friend right after the offer.
    [self keepReplyHeader:replyHeader onMessage:message];
    [self sendFileReplyOfMessage:message friendNumber:friend.friendNumber];

    NSDictionary *userInfo = [self fileOperationUserInfoWithMessage:message];
    OCTFilePathInput *input = [[OCTFilePathInput alloc] initWithFilePath:filePath];

    OCTFileUploadOperation *operation = [[OCTFileUploadOperation alloc] initWithTox:[self.dataSource managerGetTox]
                                                                          fileInput:input
                                                                       friendNumber:friend.friendNumber
                                                                         fileNumber:fileNumber
                                                                           fileSize:fileSize
                                                                           userInfo:userInfo
                                                                      progressBlock:[self fileProgressBlockWithMessage:message]
                                                                     etaUpdateBlock:[self fileEtaUpdateBlockWithMessage:message]
                                                                       successBlock:[self fileSuccessBlockWithMessage:message]
                                                                       failureBlock:[self   fileFailureBlockWithMessage:message
                                                                                                       userFailureBlock:failureBlock]];

    if (! operation) {
        [self dropHeldChunksOfFileNumber:fileNumber friendNumber:friend.friendNumber];
        if (failureBlock) {
            failureBlock([NSError sendFileErrorInternalError]);
        }
        return;
    }
    [self queueUploadOperation:operation ofMessage:message];
}

- (OCTMessageAbstract *)incomingMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                       friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey];
    OCTChat *chat = [[self.dataSource managerGetRealmManager] getOrCreateChatWithFriend:friend];

    if (! chat || ! friend) {
        return nil;
    }

    // KHANDAQ (0.2.57): only a transfer under way. toxcore gives the numbers out again, and a file that came
    // long ago keeps the number it came with: a cancel of a new transfer marked that old file failed.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageFile.internalFileNumber == %d AND messageFile.fileType IN %@",
                              chat.uniqueIdentifier, friend.uniqueIdentifier, (int)fileNumber,
                              @[@(OCTMessageFileTypeWaitingConfirmation), @(OCTMessageFileTypeLoading), @(OCTMessageFileTypePaused)]];

    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    return [[results sortedResultsUsingKeyPath:@"dateInterval" ascending:NO] firstObject];
}

- (BOOL)prepareIncomingFileForAccept:(OCTMessageAbstract *)message
                        failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    OCTMessageFileType type = message.messageFile.fileType;
    OCTFriend *friend = [self friendForMessage:message];
    OCTFileBaseOperation *operation = [self operationWithFileNumber:message.messageFile.internalFileNumber
                                                       friendNumber:friend.friendNumber];

    if (type == OCTMessageFileTypeReady) {
        OCTLogWarn(@"specified wrong message: file already downloaded. %@", message);
        if (failureBlock) {
            failureBlock([NSError acceptFileErrorWrongMessage:message]);
        }
        return NO;
    }

    if (type == OCTMessageFileTypeLoading || type == OCTMessageFileTypePaused) {
        if (operation && ! operation.isFinished) {
            return NO;
        }

        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = OCTMessageFilePausedByNone;
        }];

        if (operation) {
            [operation cancel];
        }
        return YES;
    }

    if (type == OCTMessageFileTypeCanceled) {
        // KHANDAQ (0.2.57): a canceled file has no transfer left: its number is toxcore's to give to another
        // file of the friend, whose transfer the cancel and the accept here used to hit. It waits for the friend
        // to offer it again (acceptFileTransfer).
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.internalFileNumber = (int)kOCTToxFileNumberFailure;
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = OCTMessageFilePausedByNone;
        }];
        return YES;
    }

    if (type != OCTMessageFileTypeWaitingConfirmation) {
        OCTLogWarn(@"specified wrong message: wrong file type %ld. %@", (long)type, message);
        if (failureBlock) {
            failureBlock([NSError acceptFileErrorWrongMessage:message]);
        }
        return NO;
    }

    if (operation && ! operation.isFinished) {
        [operation cancel];
    }

    return YES;
}

- (void)acceptFileTransfer:(OCTMessageAbstract *)message
              failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    if (! message.senderUniqueIdentifier) {
        OCTLogWarn(@"specified wrong message: no sender. %@", message);
        if (failureBlock) {
            failureBlock([NSError acceptFileErrorWrongMessage:message]);
        }
        return;
    }

    if (! message.messageFile) {
        OCTLogWarn(@"specified wrong message: no messageFile. %@", message);
        if (failureBlock) {
            failureBlock([NSError acceptFileErrorWrongMessage:message]);
        }
        return;
    }

    if (! [self prepareIncomingFileForAccept:message failureBlock:failureBlock]) {
        return;
    }

    OCTFriend *friend = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.senderUniqueIdentifier
                                                                                       class:[OCTFriend class]];

    // KHANDAQ (0.2.57): nothing live to accept (the connection went, or the app restarted, since the offer):
    // the person wants the file, and it goes on by itself once the friend offers it again.
    if (message.messageFile.internalFileNumber == (int)kOCTToxFileNumberFailure) {
        OCTToxFileSize kept = [self partialLengthOfMessage:message];
        OCTLogInfo(@"accepted with no live transfer, waiting for the friend to offer it again: %@", message);
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = OCTMessageFilePausedByConnection;
            file.transferredBytes = kept;
        }];
        [self beginReofferGraceForFriend:friend];
        // KHANDAQ (inbox #106, task 14): and its sender is asked to offer it again (packet 164), at once or once
        // they are online; an old build of theirs drops the ask, and the entry says so in time.
        [self askFileAgainForMessage:message friend:friend];
        return;
    }

    // KHANDAQ (0.2.57): the bytes go next to the result and outlive an interruption; a file accepted before
    // goes on into the same result from what it kept.
    NSString *resultFilePath = [message.messageFile storedFilePath];
    if (resultFilePath.length == 0) {
        resultFilePath = [self newDownloadPathForFileNamed:message.messageFile.fileName];
    }
    OCTToxFileSize resumePosition = [self resumePositionForMessage:message];

    // The message holds the name from now on (nothing is on disk under it before the last byte), and its partial
    // file is its own, so a cleanup in between takes neither.
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        [file internalSetFilePath:resultFilePath];
    }];

    OCTFilePathOutput *output = [[OCTFilePathOutput alloc] initWithResultFilePath:resultFilePath
                                                                  ownerIdentifier:message.uniqueIdentifier];

    NSDictionary *userInfo = [self fileOperationUserInfoWithMessage:message];

    OCTFileDownloadOperation *operation = [[OCTFileDownloadOperation alloc]
                                           initWithTox:self.dataSource.managerGetTox
                                              fileOutput:output
                                            friendNumber:friend.friendNumber
                                              fileNumber:message.messageFile.internalFileNumber
                                                fileSize:message.messageFile.fileSize
                                                userInfo:userInfo
                                           progressBlock:[self fileProgressBlockWithMessage:message]
                                          etaUpdateBlock:[self fileEtaUpdateBlockWithMessage:message]
                                            successBlock:[self fileSuccessBlockWithMessage:message]
                                            failureBlock:[self   fileFailureBlockWithMessage:message
                                                                            userFailureBlock:failureBlock]];
    operation.resumePosition = resumePosition;
    if (resumePosition > 0) {
        OCTLogInfo(@"resuming the download from byte %lld of %lld: %@", resumePosition, message.messageFile.fileSize, message);
    }

    [self.queue addOperation:operation];

    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeLoading;
        file.pausedBy = OCTMessageFilePausedByNone;
        file.transferredBytes = 0;
    }];
}

- (BOOL)cancelFileTransfer:(OCTMessageAbstract *)message error:(NSError **)error
{
    if (! message.messageFile) {
        OCTLogWarn(@"specified wrong message: no messageFile. %@", message);
        if (error) {
            *error = [NSError fileTransferErrorWrongMessage:message];
        }
        return NO;
    }

    OCTFriend *friend = [self friendForMessage:message];
    OCTMessageFileType type = message.messageFile.fileType;
    BOOL underWay = (type == OCTMessageFileTypeWaitingConfirmation ||
                     type == OCTMessageFileTypeLoading ||
                     type == OCTMessageFileTypePaused);
    BOOL live = underWay && message.messageFile.internalFileNumber != (int)kOCTToxFileNumberFailure;
    BOOL incoming = (message.senderUniqueIdentifier != nil);

    // KHANDAQ (0.2.57): a file waiting for the connection has no transfer to cancel, and its number is not
    // its own any more.
    if (live) {
        [self.dataSource.managerGetTox fileSendControlForFileNumber:message.messageFile.internalFileNumber
                                                       friendNumber:friend.friendNumber
                                                            control:OCTToxFileControlCancel
                                                              error:nil];

        OCTFileBaseOperation *operation = [self operationWithFileNumber:message.messageFile.internalFileNumber
                                                           friendNumber:friend.friendNumber];
        [operation cancel];
    }

    if (incoming) {
        [self removePartialFileOfMessage:message];
    }
    if (incoming && live) {
        [self noteIncomingTransferActivityOfFriend:friend];
    }

    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeCanceled;
        // KHANDAQ (0.2.57): theirs, cancelled while under way: every later offer of it is refused
        // (takeReofferOfMessage), across a restart too, never taken by itself, until the person asks for it again
        // ("Download again", acceptFileTransfer). With nothing live the cancel cannot tell them; with a transfer
        // live it may not reach them (the connection goes first), and they offer it again, or send it again.
        file.pausedBy = (incoming && underWay) ? OCTMessageFilePausedByConnection : OCTMessageFilePausedByNone;
        // KHANDAQ (task 14): ours, called off by the person, did not fail (OCTMessageFilePausedByUserCancel).
        if (! incoming) {
            file.pausedBy = OCTMessageFilePausedByUserCancel;
        }
        file.transferredBytes = 0;
    }];
    // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): ours, called off here (UserCancel marks the
    // friend's cancel too): an ask of theirs for it again is not answered, after a restart too, until it is sent again.
    if (! incoming && friend.publicKey.length > 0 && message.messageFile.fileIdHex.length > 0) {
        [[self.dataSource managerGetRealmManager] setNgcValue:@"1"
                                                       forKey:[self sendStoppedKeyOfFriend:friend
                                                                                 fileIdHex:message.messageFile.fileIdHex]];
    }

    return YES;
}

- (void)retrySendingFile:(nonnull OCTMessageAbstract *)message
            failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock
{
    NSParameterAssert(message);

    BOOL isPendingOffline = (message.messageFile.fileType == OCTMessageFileTypeWaitingConfirmation &&
                             message.messageFile.internalFileNumber == kOCTToxFileNumberFailure);
    BOOL isCanceled = (message.messageFile.fileType == OCTMessageFileTypeCanceled);

    if (! message.messageFile || (! isPendingOffline && ! isCanceled)) {
        OCTLogWarn(@"specified wrong message: no messageFile. %@", message);
        if (failureBlock) {
            failureBlock([NSError fileTransferErrorWrongMessage:message]);
        }
        return;
    }

    NSString *fileName = message.messageFile.fileName;
    // KHANDAQ (task 18, I8): a file of the second space goes from the transfer's plain copy.
    NSString *filePath = [OCTSpaceFiles transferPathForPath:[message.messageFile filePath]] ?: @"";

    // KHANDAQ (inbox #106, task 14): sent again here, it is ours to offer again when the person asks for it.
    OCTFriend *stoppedFriend = [self friendForMessage:message];
    if (stoppedFriend.publicKey.length > 0 && message.messageFile.fileIdHex.length > 0) {
        [[self.dataSource managerGetRealmManager] removeNgcValueForKey:[self sendStoppedKeyOfFriend:stoppedFriend
                                                                                          fileIdHex:message.messageFile.fileIdHex]];
    }

    NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:nil];

    if (! attributes) {
        OCTLogWarn(@"cannot read file %@", filePath);
        // KHANDAQ (0.2.57): a queued file whose bytes are gone can never leave: it fails instead of being tried
        // again on every tick of the delivery watchdog.
        if (isPendingOffline) {
            [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                file.fileType = OCTMessageFileTypeCanceled;
                file.pausedBy = OCTMessageFilePausedByNone;
                file.transferredBytes = 0;
            }];
        }
        if (failureBlock) {
            failureBlock([NSError sendFileErrorCannotReadFile]);
        }
        return;
    }

    OCTToxFileSize fileSize = [attributes[NSFileSize] longLongValue];
    OCTFriend *friend = [self friendForMessage:message];
    NSError *error;

    // KHANDAQ (0.2.57): one Tox file id for the whole life of the file: every offer after the first passes the
    // id the first one made (reconnect, restart, the delivery watchdog, "Send again"), so the friend's side
    // knows the file and goes on from the bytes it has instead of taking it again as a new one.
    NSData *fileId = [self fileIdFromHex:message.messageFile.fileIdHex];

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2 and 7.8): a file that ended while it waited never goes; one with an end
    // has it go right before each new offer.
    OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
    if ([OCTAutoDeleteBook isMessage:message hiddenAtMs:[autoDelete nowMs]]) {
        return;
    }
    NSData *endPacket = [autoDelete endPacketOfOurMessage:message];
    if (endPacket) {
        [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:endPacket error:nil];
    }

    OCTToxFileNumber fileNumber = [[self.dataSource managerGetTox] fileSendWithFriendNumber:friend.friendNumber
                                                                                       kind:OCTToxFileKindData
                                                                                   fileSize:fileSize
                                                                                     fileId:fileId
                                                                                   fileName:fileName
                                                                                      error:&error];

    if (fileNumber == kOCTToxFileNumberFailure) {
        if ((error.code == OCTToxErrorFileSendFriendNotConnected) &&
            [self.dataSource managerUseFauxOfflineMessaging]) {
            // KHANDAQ (0.2.57): "Send again" while the friend is away queues the file, as a new one is queued.
            if (isCanceled) {
                [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                    file.internalFileNumber = (int)kOCTToxFileNumberFailure;
                    file.fileType = OCTMessageFileTypeWaitingConfirmation;
                    file.pausedBy = OCTMessageFilePausedByNone;
                    file.transferredBytes = 0;
                }];
            }
            OCTChat *messageChat = [[self.dataSource managerGetRealmManager] getOrCreateChatWithFriend:friend];
            [self wakeFriendForQueuedFile:message inChat:messageChat];
            return;
        }

        OCTLogWarn(@"cannot send file %@", error);
        if (failureBlock) {
            failureBlock([NSError sendFileErrorFromToxFileSendError:error.code]);
        }
        return;
    }

    // KHANDAQ (task 26, 08.12.2026): as for a new file (sendFileAtPath).
    [self holdChunkRequestsOfFileNumber:fileNumber friendNumber:friend.friendNumber offeredSize:fileSize];
    NSString *sentFileIdHex = [self fileIdHexForFileNumber:fileNumber friendNumber:friend.friendNumber];

    [self updateMessageFile:message withBlock:^(OCTMessageFile *messageFile) {
        messageFile.internalFileNumber = fileNumber;
        messageFile.fileType = OCTMessageFileTypeWaitingConfirmation;
        messageFile.fileSize = fileSize;
        // A file that waited for the connection keeps saying so, and its bar, until the friend takes it again
        // (the Resume in fileReceiveControl).
        if (! (messageFile.pausedBy & OCTMessageFilePausedByConnection)) {
            messageFile.pausedBy = OCTMessageFilePausedByNone;
            messageFile.transferredBytes = 0;
        }
    }];
    // KHANDAQ (0.2.57): the friend knows the file by its id alone: their read receipt, reaction or delete for
    // it, and their side of a transfer that goes on after an interruption. A file queued from 0.2.64 on brought
    // its id from the queue and keeps it; one queued before leaves here without an id until this offer makes one.
    [self stampFileIdHex:sentFileIdHex onMessage:message];
    // KHANDAQ (28.11.2026): every offer of a file sent as a reply tells the reply again (packet 191): the friend's
    // device may have the file's row only from now on.
    [self sendFileReplyOfMessage:message friendNumber:friend.friendNumber];
    // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): and its caption, which waited for this offer.
    id<OCTSubmanagerChats> chats = [self chatsOfDataSource];
    if ([(id)chats respondsToSelector:@selector(sendCaptionOfOfferedFile:)]) {
        [(OCTSubmanagerChatsImpl *)chats sendCaptionOfOfferedFile:message];
    }

    NSDictionary *userInfo = [self fileOperationUserInfoWithMessage:message];
    OCTFilePathInput *input = [[OCTFilePathInput alloc] initWithFilePath:filePath];

    OCTFileUploadOperation *operation = [[OCTFileUploadOperation alloc] initWithTox:[self.dataSource managerGetTox]
                                                                          fileInput:input
                                                                       friendNumber:friend.friendNumber
                                                                         fileNumber:fileNumber
                                                                           fileSize:fileSize
                                                                           userInfo:userInfo
                                                                      progressBlock:[self fileProgressBlockWithMessage:message]
                                                                     etaUpdateBlock:[self fileEtaUpdateBlockWithMessage:message]
                                                                       successBlock:[self fileSuccessBlockWithMessage:message]
                                                                       failureBlock:[self   fileFailureBlockWithMessage:message
                                                                                                       userFailureBlock:failureBlock]];

    if (! operation) {
        [self dropHeldChunksOfFileNumber:fileNumber friendNumber:friend.friendNumber];
        if (failureBlock) {
            failureBlock([NSError sendFileErrorInternalError]);
        }
        return;
    }
    [self queueUploadOperation:operation ofMessage:message];
}

// KHANDAQ (task 14): a file that has ended, cancelled or here whole, neither pauses nor resumes, by the person or by
// the friend: the bits of pausedBy it carries (the person's no to a file of theirs) are no pause, and a control that
// comes late for it would show it paused or coming again.
static BOOL OCTMessageFileHasEnded(OCTMessageFile *file)
{
    return file.fileType == OCTMessageFileTypeCanceled || file.fileType == OCTMessageFileTypeReady;
}

- (BOOL)pauseFileTransfer:(BOOL)pause message:(nonnull OCTMessageAbstract *)message error:(NSError **)error
{
    if (! message.messageFile) {
        OCTLogWarn(@"specified wrong message: no messageFile. %@", message);
        if (error) {
            *error = [NSError fileTransferErrorWrongMessage:message];
        }
        return NO;
    }

    if (OCTMessageFileHasEnded(message.messageFile)) {
        OCTLogWarn(@"message has ended, no pause or resume %ld", (long)message.messageFile.fileType);
        return YES;
    }

    OCTToxFileControl control;
    OCTMessageFileType type;
    OCTMessageFilePausedBy pausedBy = message.messageFile.pausedBy;

    if (pause) {
        BOOL pausedByFriend = message.messageFile.pausedBy & OCTMessageFilePausedByFriend;

        if ((message.messageFile.fileType != OCTMessageFileTypeLoading) && ! pausedByFriend) {
            OCTLogWarn(@"message in wrong state %ld", (long)message.messageFile.fileType);
            return YES;
        }

        control = OCTToxFileControlPause;
        type = OCTMessageFileTypePaused;
        pausedBy |= OCTMessageFilePausedByUser;
    }
    else {
        BOOL pausedByUser = message.messageFile.pausedBy & OCTMessageFilePausedByUser;
        if ((message.messageFile.fileType != OCTMessageFileTypePaused) && ! pausedByUser) {
            OCTLogWarn(@"message in wrong state %ld", (long)message.messageFile.fileType);
            return YES;
        }

        control = OCTToxFileControlResume;
        pausedBy &= ~OCTMessageFilePausedByUser;

        type = (pausedBy == OCTMessageFilePausedByNone) ? OCTMessageFileTypeLoading : OCTMessageFileTypePaused;
    }

    OCTFriend *friend = [self friendForMessage:message];

    OCTFileBaseOperation *operation = [self operationWithFileNumber:message.messageFile.internalFileNumber
                                                       friendNumber:friend.friendNumber];

    if (! operation || operation.isFinished) {
        if (message.messageFile.fileType == OCTMessageFileTypeLoading ||
            message.messageFile.fileType == OCTMessageFileTypePaused) {
            [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                file.fileType = OCTMessageFileTypeWaitingConfirmation;
                file.pausedBy = OCTMessageFilePausedByNone;
            }];
        }
        return YES;
    }

    NSError *controlError = nil;
    if (! [self.dataSource.managerGetTox fileSendControlForFileNumber:message.messageFile.internalFileNumber
                                                         friendNumber:friend.friendNumber
                                                              control:control
                                                                error:&controlError]) {
        OCTLogWarn(@"cannot send file control %@, resetting transfer state", controlError);
        [operation cancel];
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = OCTMessageFilePausedByNone;
        }];
        return YES;
    }

    [self holdDownload:operation whilePausedBy:pausedBy];
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileType = type;
        file.pausedBy = pausedBy;
    }];

    return YES;
}

- (BOOL)addProgressSubscriber:(nonnull id<OCTSubmanagerFilesProgressSubscriber>)subscriber
              forFileTransfer:(nonnull OCTMessageAbstract *)message
                        error:(NSError **)error
{
    if (! message.messageFile) {
        if (error) {
            *error = [NSError fileTransferErrorWrongMessage:message];
        }
        return NO;
    }

    OCTFriend *friend = [self friendForMessage:message];

    OCTFileBaseOperation *operation = [self operationWithFileNumber:message.messageFile.internalFileNumber
                                                       friendNumber:friend.friendNumber];

    if (! operation) {
        return YES;
    }

    NSString *identifier = operation.userInfo[kMessageIdentifierKey];
    if (! [identifier isEqualToString:message.uniqueIdentifier]) {
        return YES;
    }

    [subscriber submanagerFilesOnProgressUpdate:operation.progress message:message];
    [subscriber submanagerFilesOnEtaUpdate:operation.eta bytesPerSecond:operation.bytesPerSecond message:message];

    NSHashTable *progressSubscribers = operation.userInfo[kProgressSubscribersKey];
    [progressSubscribers addObject:subscriber];

    return YES;
}

- (BOOL)removeProgressSubscriber:(nonnull id<OCTSubmanagerFilesProgressSubscriber>)subscriber
                 forFileTransfer:(nonnull OCTMessageAbstract *)message
                           error:(NSError **)error
{
    if (! message.messageFile) {
        if (error) {
            *error = [NSError fileTransferErrorWrongMessage:message];
        }
        return NO;
    }

    OCTFriend *friend = [self friendForMessage:message];

    OCTFileBaseOperation *operation = [self operationWithFileNumber:message.messageFile.internalFileNumber
                                                       friendNumber:friend.friendNumber];

    if (! operation) {
        return YES;
    }

    NSString *identifier = operation.userInfo[kMessageIdentifierKey];
    if (! [identifier isEqualToString:message.uniqueIdentifier]) {
        return YES;
    }

    NSHashTable *progressSubscribers = operation.userInfo[kProgressSubscribersKey];
    [progressSubscribers removeObject:subscriber];

    return YES;
}

#pragma mark -  OCTToxDelegate

- (void)     tox:(OCTTox *)tox fileReceiveControl:(OCTToxFileControl)control
    friendNumber:(OCTToxFriendNumber)friendNumber
      fileNumber:(OCTToxFileNumber)fileNumber
{
    OCTFileBaseOperation *operation;
    NSArray<NSNumber *> *offer;
    BOOL beingQueued;
    @synchronized(self.uploadsBeingQueued) {
        operation = [self operationWithFileNumber:fileNumber friendNumber:friendNumber];
        NSString *operationId = [OCTFileBaseOperation operationIdFromFileNumber:fileNumber friendNumber:friendNumber];
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 8): a Resume takes an offer of ours, a Cancel calls it off.
        offer = self.offersNotTaken[operationId];
        if (control != OCTToxFileControlPause) {
            [self.offersNotTaken removeObjectForKey:operationId];
        }
        beingQueued = (! operation && self.uploadsBeingQueued[operationId] != nil);
        if (beingQueued && control == OCTToxFileControlCancel) {
            // KHANDAQ (task 26, 08.12.2026): an offer of ours whose operation is on its way to the queue: called off,
            // it is never queued, and its row says so then (queueUploadOperation:ofMessage:); a Resume or a Pause
            // comes before any chunk, which the operation sends as they are asked.
            [self.uploadsCancelledWhileQueued addObject:operationId];
        }
    }
    if (control == OCTToxFileControlCancel) {
        OCTToxFileSize sent = [operation isKindOfClass:[OCTFileUploadOperation class]] ? operation.bytesDone : 0;
        [self tellIfOfferCancelledByTheirLimit:offer positionBytes:sent friendNumber:friendNumber];
    }
    if (beingQueued) {
        return;
    }

    NSString *identifier = operation.userInfo[kMessageIdentifierKey];
    OCTMessageAbstract *message;

    if (identifier) {
        message = [self.dataSource.managerGetRealmManager objectWithUniqueIdentifier:identifier
                                                                               class:[OCTMessageAbstract class]];
    }

    if (! message) {
        message = [self incomingMessageWithFileNumber:fileNumber friendNumber:friendNumber];
    }

    switch (control) {
        case OCTToxFileControlResume: {
            if (OCTMessageFileHasEnded(message.messageFile)) {
                break;
            }
            [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                // KHANDAQ (0.2.57): the friend took the file again: it no longer waits for the connection.
                file.pausedBy &= ~(OCTMessageFilePausedByFriend | OCTMessageFilePausedByConnection);
                file.fileType = (file.pausedBy == OCTMessageFilePausedByNone) ? OCTMessageFileTypeLoading : OCTMessageFileTypePaused;
                file.transferredBytes = 0;
            }];
            [self holdDownload:operation whilePausedBy:message.messageFile.pausedBy];
            break;
        }
        case OCTToxFileControlPause: {
            if (OCTMessageFileHasEnded(message.messageFile)) {
                break;
            }
            [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                file.pausedBy |= OCTMessageFilePausedByFriend;
                file.fileType = OCTMessageFileTypePaused;
            }];
            [self holdDownload:operation whilePausedBy:message.messageFile.pausedBy];
            break;
        }
        case OCTToxFileControlCancel: {
            if (operation) {
                [operation cancel];
            }

            if (message.senderUniqueIdentifier) {
                [self removePartialFileOfMessage:message];
                [self noteIncomingTransferActivityOfFriend:[self friendForMessage:message]];
            }

            // KHANDAQ (task 14): ours, called off by the friend, did not fail either (OCTMessageFilePausedByUserCancel).
            BOOL ours = (message.senderUniqueIdentifier == nil);
            [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                file.fileType = OCTMessageFileTypeCanceled;
                file.pausedBy = ours ? OCTMessageFilePausedByUserCancel : OCTMessageFilePausedByNone;
                file.transferredBytes = 0;
            }];
            break;
        }
    }
}

- (void)     tox:(OCTTox *)tox fileChunkRequestForFileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
        position:(OCTToxFileSize)position
          length:(size_t)length
{
    OCTFileBaseOperation *operation;
    @synchronized(self.uploadsBeingQueued) {
        operation = [self operationWithFileNumber:fileNumber friendNumber:friendNumber];
        NSMutableArray<NSArray<NSNumber *> *> *held =
            self.uploadsBeingQueued[[OCTFileBaseOperation operationIdFromFileNumber:fileNumber friendNumber:friendNumber]];
        if (! operation && held) {
            // An offer of ours whose operation is on its way to the queue: the ask waits for it.
            [held addObject:@[@(position), @(length)]];
            return;
        }
    }

    if ([operation isKindOfClass:[OCTFileUploadOperation class]]) {
        [(OCTFileUploadOperation *)operation chunkRequestWithPosition:position length:length];
    }
    else {
        OCTLogWarn(@"operation not found with fileNumber %d friendNumber %d", fileNumber, friendNumber);
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
    }
}

- (void)     tox:(OCTTox *)tox fileReceiveForFileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
            kind:(OCTToxFileKind)kind
        fileSize:(OCTToxFileSize)fileSize
        fileName:(NSString *)fileName
{
    switch (kind) {
        case OCTToxFileKindData:
            [self dataFileReceiveForFileNumber:fileNumber
                                  friendNumber:friendNumber
                                          kind:kind
                                      fileSize:fileSize
                                      fileName:fileName];
            break;
        case OCTToxFileKindAvatar:
            [self avatarFileReceiveForFileNumber:fileNumber
                                    friendNumber:friendNumber
                                            kind:kind
                                        fileSize:fileSize
                                        fileName:fileName];
            break;
    }
}

- (void)     tox:(OCTTox *)tox fileReceiveChunk:(NSData *)chunk
      fileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
        position:(OCTToxFileSize)position
{
    OCTFileBaseOperation *operation = [self operationWithFileNumber:fileNumber friendNumber:friendNumber];

    if ([operation isKindOfClass:[OCTFileDownloadOperation class]]) {
        [(OCTFileDownloadOperation *)operation receiveChunk:chunk position:position];
    }
    else {
        OCTLogWarn(@"operation not found with fileNumber %d friendNumber %d", fileNumber, friendNumber);
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
    }
}

#pragma mark -  NSNotification

- (void)friendConnectionStatusChangeNotification:(NSNotification *)notification
{
    OCTFriend *friend = notification.object;

    if (! friend) {
        OCTLogWarn(@"no friend received in notification %@, exiting", notification);
        return;
    }

    // KHANDAQ (0.2.57): only going online or offline is a new connection. A change between UDP and TCP, or the
    // same status again, keeps the grace that runs: a link that flipped between them more often than the grace
    // began it anew each time, and their file that waited never ended.
    BOOL linkChanged = YES;
    if (friend.publicKey.length > 0) {
        NSNumber *wasConnected = self.friendLinkConnected[friend.publicKey];
        linkChanged = (! wasConnected || wasConnected.boolValue != friend.isConnected);
        self.friendLinkConnected[friend.publicKey] = @(friend.isConnected);

        if (linkChanged) {
            NSUInteger generation = [self.friendLinkGenerations[friend.publicKey] unsignedIntegerValue];
            self.friendLinkGenerations[friend.publicKey] = @(generation + 1);
        }
    }

    [self sendAvatarToFriend:friend];

    if (friend.isConnected) {
        [self resendPendingOutgoingFilesToFriend:friend];
        if (linkChanged) {
            [self beginReofferGraceForFriend:friend];
        }
        // KHANDAQ (inbox #106, task 14): the asks for their files again that wait for them.
        [self sendFileAsksToFriend:friend];
    }
    else {
        [self requeueInFlightTransfersForDisconnectedFriend:friend];
    }
}

// KHANDAQ (#177): toxcore forgets every in-flight transfer when the friend connection drops, but
// nothing here reacted to the drop — an outgoing voice/file caught mid-flap kept its (now dead)
// fileNumber and spun in «Loading» forever while later messages flowed over the new connection.
// On disconnect: cancel the orphaned operation, then move OUTGOING transfers back into the proven
// faux-offline queue (internalFileNumber=-1 + WaitingConfirmation → auto-resent by the
// friend-connected hook / delivery watchdog).
// KHANDAQ (0.2.57): INCOMING ones wait too instead of being canceled, and keep the bytes that came. A transfer
// that was under way (ours offered, theirs accepted) is marked OCTMessageFilePausedByConnection with what had
// moved, for its bar: ours goes again with the same file id, and theirs, offered again with its id, goes on
// from the bytes kept here (dataFileReceiveForFileNumber).
- (void)requeueInFlightTransfersForDisconnectedFriend:(OCTFriend *)friend
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.fileType IN %@ AND messageFile.internalFileNumber != %d",
                              chat.uniqueIdentifier,
                              @[@(OCTMessageFileTypeWaitingConfirmation), @(OCTMessageFileTypeLoading), @(OCTMessageFileTypePaused)],
                              (int)kOCTToxFileNumberFailure];

    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        [messages addObject:message];
    }

    for (OCTMessageAbstract *message in messages) {
        BOOL outgoing = (message.senderUniqueIdentifier == nil);
        OCTMessageFile *messageFile = message.messageFile;
        BOOL underWay = (messageFile.fileType != OCTMessageFileTypeWaitingConfirmation) ||
                        (messageFile.pausedBy & OCTMessageFilePausedByConnection);

        OCTFileBaseOperation *operation = [self operationWithFileNumber:messageFile.internalFileNumber
                                                           friendNumber:friend.friendNumber];
        OCTToxFileSize moved = outgoing ? operation.bytesDone : [self partialLengthOfMessage:message];
        if (moved <= 0) {
            moved = messageFile.transferredBytes;
        }

        OCTLogInfo(@"requeue-on-disconnect: %@ transfer fileNumber %d friend %@, under way %d, %lld bytes moved",
                   outgoing ? @"outgoing" : @"incoming", messageFile.internalFileNumber, friend, underWay, moved);

        // A download keeps the bytes it wrote (OCTFilePathOutput initWithResultFilePath:ownerIdentifier:).
        [operation cancel];

        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.internalFileNumber = (int)kOCTToxFileNumberFailure;
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = underWay ? OCTMessageFilePausedByConnection : OCTMessageFilePausedByNone;
            file.transferredBytes = underWay ? moved : 0;
        }];
    }
}

- (void)resendPendingOutgoingFilesToFriend:(OCTFriend *)friend
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    // KHANDAQ (#165): internalFileNumber is a SIGNED int property — kOCTToxFileNumberFailure
    // (UINT32_MAX) is stored as -1. The old "%u" comparison put 4294967295 into the predicate,
    // which never matched, so files/voice queued for an offline friend were NEVER auto-resent
    // when the friend came online (neither by the connection-status hook nor by the watchdog).
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d",
                              chat.uniqueIdentifier, OCTMessageFileTypeWaitingConfirmation, (int)kOCTToxFileNumberFailure];

    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    // KHANDAQ: preserve intra-batch order — RLMResults is unsorted by default
    results = [results sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];

    for (OCTMessageAbstract *message in results) {
        OCTLogInfo(@"Resending pending file to friend %@", friend);
        [self retrySendingFile:message failureBlock:^(NSError *error) {
            OCTLogWarn(@"Cannot resend pending file to friend %@, error %@", friend, error);
        }];
    }
}

// KHANDAQ: periodic safety net (driven by the app's MessageDeliveryWatchdog) so files/voice queued
// while the recipient was offline actually deliver once they reconnect — the one-shot
// friendConnectionStatusChangeNotification: above can miss files added around the status flip.
// Reuses the proven per-friend resend; retrySendingFile only acts on WaitingConfirmation files with
// a failed file number, so this is idempotent and safe to call every tick.
- (void)resendPendingOutgoingFilesToAllOnlineFriends
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"connectionStatus != %d", OCTToxConnectionStatusNone];
    RLMResults *onlineFriends = [self.dataSource.managerGetRealmManager objectsWithClass:[OCTFriend class] predicate:predicate];

    for (OCTFriend *friend in onlineFriends) {
        [self resendPendingOutgoingFilesToFriend:friend];
    }
}

- (void)userAvatarWasUpdatedNotification
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"connectionStatus != %d", OCTToxConnectionStatusNone];
    RLMResults *onlineFriends = [self.dataSource.managerGetRealmManager objectsWithClass:[OCTFriend class] predicate:predicate];

    for (OCTFriend *friend in onlineFriends) {
        [self sendAvatarToFriend:friend];
    }
}

#pragma mark -  Private

- (void)scheduleFilesCleanup
{
    @synchronized(self.filesCleanupLock) {
        if (self.filesCleanupInProgress) {
            return;
        }
        self.filesCleanupInProgress = YES;
    }

    OCTLogInfo(@"cleanup: starting files cleanup");

    NSString *uploads = [self uploadsDirectory];
    NSString *downloads = [self downloadsDirectory];

    __weak OCTSubmanagerFilesImpl *weakSelf = self;
    dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_LOW, 0), ^{
        NSFileManager *fileManager = [NSFileManager defaultManager];

        NSMutableSet *allFiles = [NSMutableSet new];

        NSError *error;
        NSArray<NSString *> *uploadsContents = [fileManager contentsOfDirectoryAtPath:uploads error:&error];
        if (uploadsContents) {
            for (NSString *file in uploadsContents) {
                [allFiles addObject:[uploads stringByAppendingPathComponent:file]];
            }
        }
        else {
            OCTLogWarn(@"cleanup: cannot read contents of uploads directory %@, error %@", uploads, error);
        }

        NSArray<NSString *> *downloadsContents = [fileManager contentsOfDirectoryAtPath:downloads error:&error];
        if (downloadsContents) {
            for (NSString *file in downloadsContents) {
                [allFiles addObject:[downloads stringByAppendingPathComponent:file]];
            }
        }
        else {
            OCTLogWarn(@"cleanup: cannot read contents of download directory %@, error %@", downloads, error);
        }

        OCTLogInfo(@"cleanup: total number of files %lu", (unsigned long)allFiles.count);
        OCTToxFileSize freedSpace = 0;

        for (NSString *path in allFiles) {
            __strong OCTSubmanagerFilesImpl *strongSelf = weakSelf;
            if (! strongSelf) {
                OCTLogWarn(@"cleanup: submanager was killed, quiting");
            }

            // KHANDAQ (0.2.57): only files are swept. The files of groups live in the folder "group" here
            // (groupFilesDirectoryForChat:, groupUploadsDirectory), a name no message holds, so every start of the
            // app and every message deleted removed that folder whole: every photo, video and file of every group,
            // sent and received, while their cards still said they were there. A folder stays, with all it holds.
            BOOL isDirectory = NO;
            if ([fileManager fileExistsAtPath:path isDirectory:&isDirectory] && isDirectory) {
                continue;
            }

            __block BOOL exists = NO;

            dispatch_sync(dispatch_get_main_queue(), ^{
                // KHANDAQ (#125): a file is "bounded" if ANY message still references it. The stored
                // internalFilePath can be in three historical formats — container-relative
                // ("Documents/.../name"), tilde ("~/Documents/.../name"), or a legacy absolute path.
                // The old exact tilde-match stopped matching once paths were stored container-relative
                // (the #44 re-rooting fix), so cleanup wrongly treated every still-referenced upload as
                // unbounded and DELETED it — outgoing photos/videos/voice notes vanished on the next
                // launch and only an icon was left on re-entry. Match on the unique on-disk file name,
                // which all three formats share and which is immune to container-UUID drift; biasing
                // toward "keep" here is correct (an orphan wastes space, a false delete loses data).
                NSString *name = [path lastPathComponent];
                OCTRealmManager *realmManager = strongSelf.dataSource.managerGetRealmManager;
                BOOL (^isBound)(NSString *) = ^BOOL (NSString *fileName) {
                    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                              @"internalFilePath ENDSWITH %@ OR internalFilePath == %@",
                                              [@"/" stringByAppendingString:fileName], fileName];
                    return [realmManager objectsWithClass:[OCTMessageFile class] predicate:predicate].count > 0;
                };

                exists = isBound(name);

                // KHANDAQ (0.2.57): ".<message id>.part" holds the bytes of a download of that message that waits
                // for the connection (OCTFilePathOutput initWithResultFilePath:ownerIdentifier:); it goes when its
                // message goes.
                NSString *owner = [OCTFilePathOutput ownerIdentifierOfPartialFileName:name];
                if (! exists && owner.length > 0) {
                    exists = [realmManager objectWithUniqueIdentifier:owner class:[OCTMessageAbstract class]] != nil;
                }
            });

            if (exists) {
                continue;
            }

            OCTLogInfo(@"cleanup: found unbounded file, removing it. Path %@", path);

            NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:&error];
            if (! attributes) {
                OCTLogWarn(@"cleanup: cannot read file at path %@, error %@", path, error);
            }

            if ([fileManager removeItemAtPath:path error:&error]) {
                freedSpace += [attributes[NSFileSize] longLongValue];
            }
            else {
                OCTLogWarn(@"cleanup: cannot remove file at path %@, error %@", path, error);
            }
        }

        OCTLogInfo(@"cleanup: done. Freed %lld bytes.", freedSpace);

        __strong OCTSubmanagerFilesImpl *strongSelf = weakSelf;
        @synchronized(strongSelf.filesCleanupLock) {
            strongSelf.filesCleanupInProgress = NO;
        }
    });
}

- (OCTFileBaseOperation *)operationWithFileNumber:(OCTToxFileNumber)fileNumber friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *operationId = [OCTFileBaseOperation operationIdFromFileNumber:fileNumber friendNumber:friendNumber];

    for (OCTFileBaseOperation *operation in [self.queue operations]) {
        if ([operation.operationId isEqualToString:operationId]) {
            return operation;
        }
    }

    return nil;
}

- (void)createDirectoryIfNeeded:(NSString *)path
{
    NSFileManager *fileManager = [NSFileManager defaultManager];

    BOOL isDirectory;
    BOOL exists = [fileManager fileExistsAtPath:path isDirectory:&isDirectory];

    if (exists && ! isDirectory) {
        [fileManager removeItemAtPath:path error:nil];
        exists = NO;
    }

    if (! exists) {
        [fileManager createDirectoryAtPath:path withIntermediateDirectories:YES attributes:nil error:nil];
    }
}

- (NSString *)downloadsDirectory
{
    id<OCTFileStorageProtocol> fileStorage = self.dataSource.managerGetFileStorage;

    NSString *path = fileStorage.pathForDownloadedFilesDirectory;
    [self createDirectoryIfNeeded:path];

    return path;
}

- (NSString *)uploadsDirectory
{
    id<OCTFileStorageProtocol> fileStorage = self.dataSource.managerGetFileStorage;

    NSString *path = fileStorage.pathForUploadedFilesDirectory;
    [self createDirectoryIfNeeded:path];

    return path;
}

- (NSString *)downloadsTempDirectory
{
    id<OCTFileStorageProtocol> fileStorage = self.dataSource.managerGetFileStorage;

    NSString *path = [fileStorage.pathForTemporaryFilesDirectory stringByAppendingPathComponent:kDownloadsTempDirectory];
    [self createDirectoryIfNeeded:path];

    return path;
}

- (NSString *)fileUTIFromFileName:(NSString *)fileName
{
    // KHANDAQ (names, docs/NAMES.md §8): the type of the name as it is shown, not of what a bidi control hides.
    NSString *extension = [[OCTFileTools displaySafeFileName:fileName] pathExtension];

    if (! extension) {
        return nil;
    }

    return (__bridge_transfer NSString *)UTTypeCreatePreferredIdentifierForTag(
        kUTTagClassFilenameExtension,
        (__bridge CFStringRef)extension,
        NULL);
}

- (void)updateMessageFile:(OCTMessageAbstract *)message withBlock:(void (^)(OCTMessageFile *))block
{
    if (! message) {
        DDLogWarn(@"no message to update");
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    [realmManager updateObject:message.messageFile withBlock:block];

    // Workaround to force Realm to update OCTMessageAbstract when OCTMessageFile was updated.
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *message) {
        message.dateInterval = message.dateInterval;
    }];
}

- (OCTFileBaseOperationProgressBlock)fileProgressBlockWithMessage:(OCTMessageAbstract *)message
{
    return ^(OCTFileBaseOperation *__nonnull operation) {
               NSHashTable *progressSubscribers = operation.userInfo[kProgressSubscribersKey];

               for (id<OCTSubmanagerFilesProgressSubscriber> subscriber in progressSubscribers) {
                   [subscriber submanagerFilesOnProgressUpdate:operation.progress message:message];
               }
    };
}

- (OCTFileBaseOperationProgressBlock)fileEtaUpdateBlockWithMessage:(OCTMessageAbstract *)message
{
    return ^(OCTFileBaseOperation *__nonnull operation) {
               NSHashTable *progressSubscribers = operation.userInfo[kProgressSubscribersKey];

               for (id<OCTSubmanagerFilesProgressSubscriber> subscriber in progressSubscribers) {
                   [subscriber submanagerFilesOnEtaUpdate:operation.eta
                                           bytesPerSecond:operation.bytesPerSecond
                                                  message:message];
               }
    };
}

- (OCTFileBaseOperationSuccessBlock)fileSuccessBlockWithMessage:(OCTMessageAbstract *)message
{
    __weak OCTSubmanagerFilesImpl *weakSelf = self;

    return ^(OCTFileBaseOperation *__nonnull operation) {
               __strong OCTSubmanagerFilesImpl *strongSelf = weakSelf;
               if (! message.isInvalidated && message.senderUniqueIdentifier) {
                   [strongSelf noteIncomingTransferActivityOfFriend:[strongSelf friendForMessage:message]];
               }
               // KHANDAQ (0.2.57): a download ends under another name when a file came to have its own meanwhile
               // (OCTFilePathOutput finishWriting).
               NSString *finalPath = nil;
               if ([operation isKindOfClass:[OCTFileDownloadOperation class]]) {
                   id<OCTFileOutputProtocol> output = ((OCTFileDownloadOperation *)operation).output;
                   if ([output isKindOfClass:[OCTFilePathOutput class]]) {
                       finalPath = ((OCTFilePathOutput *)output).resultFilePath;
                   }
               }
               [strongSelf updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            if (finalPath.length > 0 && ! [finalPath isEqualToString:[file storedFilePath]]) {
                [file internalSetFilePath:finalPath];
            }

            file.fileType = OCTMessageFileTypeReady;
            file.pausedBy = OCTMessageFilePausedByNone;
            file.transferredBytes = 0;
        }];
               // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3.3): a file of ours is delivered when its transfer ends.
               if ([operation isKindOfClass:[OCTFileUploadOperation class]] && ! message.isInvalidated &&
                   message.senderUniqueIdentifier == nil) {
                   KQRecordFileDelivery(message.chatUniqueIdentifier, message.uniqueIdentifier,
                                        [[NSDate date] timeIntervalSince1970]);
               }
    };
}

- (OCTFileBaseOperationFailureBlock)fileFailureBlockWithMessage:(OCTMessageAbstract *)message
                                               userFailureBlock:(void (^)(NSError *))userFailureBlock
{
    __weak OCTSubmanagerFilesImpl *weakSelf = self;

    return ^(OCTFileBaseOperation *__nonnull operation, NSError *__nonnull error) {
               __strong OCTSubmanagerFilesImpl *strongSelf = weakSelf;

               // KHANDAQ (0.2.57): an operation cancelled meanwhile, or one the message has left for a newer
               // transfer, says nothing about the message any more (the disconnect requeue cancels its
               // operation while a failure of it may be on its way here).
               if (operation.isCancelled || message.isInvalidated || ! message.messageFile ||
                   message.messageFile.internalFileNumber != (int)operation.fileNumber) {
                   return;
               }

               // KHANDAQ (0.2.57): it failed because the friend went away, or before the accept with the bytes kept
               // left as they were (OCTFileDownloadOperation failedBeforeAccept): it waits for the connection and
               // goes on from where it stopped, as one the disconnect requeue reaches first does. With the friend
               // online, the grace ends it if they never offer it again.
               OCTFriend *friend = [strongSelf friendForMessage:message];
               if (message.senderUniqueIdentifier) {
                   [strongSelf noteIncomingTransferActivityOfFriend:friend];
               }
               BOOL download = [operation isKindOfClass:[OCTFileDownloadOperation class]];
               BOOL failedBeforeAccept = download && ((OCTFileDownloadOperation *)operation).failedBeforeAccept;
               // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): one that brought no chunk for a while was paused
               // there, its part kept: it waits for the connection too, until it is offered again.
               BOOL stalled = download && ((OCTFileDownloadOperation *)operation).stalled;
               if (friend && (failedBeforeAccept || stalled || ! [strongSelf isFriendConnected:friend])) {
                   BOOL incoming = (message.senderUniqueIdentifier != nil);
                   OCTToxFileSize moved = incoming ? [strongSelf partialLengthOfMessage:message] : operation.bytesDone;
                   OCTLogInfo(@"transfer failed with the friend away, before the accept or stalled (%d), "
                              @"waiting for the connection: %@", stalled, message);
                   [strongSelf updateMessageFile:message withBlock:^(OCTMessageFile *file) {
                       file.internalFileNumber = (int)kOCTToxFileNumberFailure;
                       file.fileType = OCTMessageFileTypeWaitingConfirmation;
                       file.pausedBy = OCTMessageFilePausedByConnection;
                       file.transferredBytes = moved;
                   }];
                   if (stalled && friend.publicKey.length > 0) {
                       // The sender only paused it, and offers it again on a new connection: the grace of this one
                       // leaves it waiting with its part (endReofferGraceForFriendWithPublicKey:generation:).
                       strongSelf.stalledFileGenerations[message.uniqueIdentifier] =
                           strongSelf.friendLinkGenerations[friend.publicKey] ?: @0;
                       return;
                   }
                   [strongSelf beginReofferGraceForFriend:friend];
                   return;
               }

               if (message.senderUniqueIdentifier) {
                   [strongSelf removePartialFileOfMessage:message];
               }

               [strongSelf updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeCanceled;
            file.pausedBy = OCTMessageFilePausedByNone;
            file.transferredBytes = 0;

            if (userFailureBlock) {
                userFailureBlock(error);
            }
        }];
    };
}

- (NSDictionary *)fileOperationUserInfoWithMessage:(OCTMessageAbstract *)message
{
    return @{
               kProgressSubscribersKey : [NSHashTable weakObjectsHashTable],
               kMessageIdentifierKey : message.uniqueIdentifier,
    };
}

- (void)sendAvatarToFriend:(OCTFriend *)friend
{
    NSParameterAssert(friend);

    NSData *avatar = self.dataSource.managerGetRealmManager.settingsStorage.userAvatarData;

    if (! avatar) {
        [[self.dataSource managerGetTox] fileSendWithFriendNumber:friend.friendNumber
                                                             kind:OCTToxFileKindAvatar
                                                         fileSize:0
                                                           fileId:nil
                                                         fileName:nil
                                                            error:nil];
        return;
    }

    OCTToxFileSize fileSize = avatar.length;
    NSData *hash = [self.dataSource.managerGetTox hashData:avatar];

    NSError *error;
    OCTToxFileNumber fileNumber = [[self.dataSource managerGetTox] fileSendWithFriendNumber:friend.friendNumber
                                                                                       kind:OCTToxFileKindAvatar
                                                                                   fileSize:fileSize
                                                                                     fileId:hash
                                                                                   fileName:nil
                                                                                      error:&error];

    if (fileNumber == kOCTToxFileNumberFailure) {
        OCTLogWarn(@"cannot send file %@", error);
        return;
    }

    OCTFileDataInput *input = [[OCTFileDataInput alloc] initWithData:avatar];

    OCTFileUploadOperation *operation = [[OCTFileUploadOperation alloc] initWithTox:[self.dataSource managerGetTox]
                                                                          fileInput:input
                                                                       friendNumber:friend.friendNumber
                                                                         fileNumber:fileNumber
                                                                           fileSize:fileSize
                                                                           userInfo:nil
                                                                      progressBlock:nil
                                                                     etaUpdateBlock:nil
                                                                       successBlock:nil
                                                                       failureBlock:nil];

    [self.queue addOperation:operation];
}

- (void)dataFileReceiveForFileNumber:(OCTToxFileNumber)fileNumber
                        friendNumber:(OCTToxFriendNumber)friendNumber
                                kind:(OCTToxFileKind)kind
                            fileSize:(OCTToxFileSize)fileSize
                            fileName:(NSString *)fileName
{
    if (fileSize == 0) {
        OCTLogWarn(@"Received file with size 0, ignoring it.");
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
        return;
    }
    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the receiver refuses an offer over the cap at the offer; one of
    // exactly the cap is taken as any other.
    if (! [OCTLargeFileRules withinCap:(uint64_t)fileSize]) {
        OCTLogWarn(@"Received an offer of %llu bytes, over the cap of a file: cancelled.", (unsigned long long)fileSize);
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    [self noteIncomingTransferActivityOfFriend:friend];

    // KHANDAQ (0.2.57): the same file again, offered with the id it came with before (the sender goes on after
    // the connection went): it belongs to the message it already has here, never to a new one.
    NSString *fileIdHex = [self fileIdHexForFileNumber:fileNumber friendNumber:friendNumber];
    OCTMessageAbstract *known = [self incomingMessageInChat:chat from:friend fileIdHex:fileIdHex fileSize:fileSize];
    if (known) {
        [self takeReofferOfMessage:known fileNumber:fileNumber friendNumber:friendNumber];
        return;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.4): a file that came after its end is called off and never kept.
    OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
    if ([autoDelete refusesTheirMessageInChat:chat anchorHex:fileIdHex timeMs:[autoDelete nowMs]]) {
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
        // The notification its push preview showed goes too (the audit of MSG-34, 2j).
        [OCTAutoDeleteBook postRefusedEvent:fileIdHex.length == 64 ? [@"f:" stringByAppendingString:fileIdHex.uppercaseString] : nil
                                     center:[self.dataSource managerGetNotificationCenter]];
        return;
    }

    // KHANDAQ (0.2.57): a client without resume offers an interrupted file again with a new id: it comes as a new
    // message, as before, and the card that waited for it here ends interrupted instead of waiting on.
    [self endWaitingFilesInChat:chat from:friend matchingName:fileName fileSize:fileSize];

    OCTMessageAbstract *incoming = [realmManager addMessageWithFileNumber:fileNumber
                                  fileType:OCTMessageFileTypeWaitingConfirmation
                                  fileSize:fileSize
                                  fileName:fileName
                                  filePath:nil
                                   fileUTI:[self fileUTIFromFileName:fileName]
                                      chat:chat
                                    sender:friend];
    [self stampFileIdHexOnMessage:incoming fileNumber:fileNumber friendNumber:friendNumber];
    // KHANDAQ (task 31): its end, the one that came before its offer or the timer this device holds (6.3, 6.6).
    [autoDelete judgeNewMessage:incoming inChat:chat];
    [self takeWaitingFileReplyForMessage:incoming friend:friend];
    // KHANDAQ: do NOT auto-accept here. The "Загрузка вложений" setting (Never / Wi-Fi / Always) is an
    // app-layer policy enforced by AutomationCoordinator, which observes new incoming file messages and
    // accepts them only when the setting allows. Unconditionally accepting at the submanager level
    // bypassed that, so every incoming 1:1 file downloaded even with "Never" selected. Leaving the
    // message as WaitingConfirmation lets the user (or the policy) start the download.
}

- (void)avatarFileReceiveForFileNumber:(OCTToxFileNumber)fileNumber
                          friendNumber:(OCTToxFriendNumber)friendNumber
                                  kind:(OCTToxFileKind)kind
                              fileSize:(OCTToxFileSize)fileSize
                              fileName:(NSString *)fileName
{
    void (^cancelBlock)() = ^() {
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber friendNumber:friendNumber control:OCTToxFileControlCancel error:nil];
    };

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey];

    if (fileSize == 0) {
        if (friend.avatarData) {
            [[self.dataSource managerGetRealmManager] updateObject:friend withBlock:^(OCTFriend *theFriend) {
                theFriend.avatarData = nil;
            }];
        }

        cancelBlock();
        return;
    }

    if (fileSize > kOCTManagerMaxAvatarSize) {
        OCTLogWarn(@"received avatar is too big, ignoring it, size %lld", fileSize);
        cancelBlock();
        return;
    }

    NSData *hash = [self.dataSource.managerGetTox hashData:friend.avatarData];
    NSData *remoteHash = [self.dataSource.managerGetTox fileGetFileIdForFileNumber:fileNumber
                                                                      friendNumber:friendNumber
                                                                             error:nil];

    if (remoteHash && [hash isEqual:remoteHash]) {
        OCTLogInfo(@"received same avatar, ignoring it");
        cancelBlock();
        return;
    }

    OCTFileDataOutput *output = [OCTFileDataOutput new];
    __weak OCTSubmanagerFilesImpl *weakSelf = self;

    OCTFileDownloadOperation *operation = [[OCTFileDownloadOperation alloc] initWithTox:self.dataSource.managerGetTox
                                                                             fileOutput:output
                                                                           friendNumber:friendNumber
                                                                             fileNumber:fileNumber
                                                                               fileSize:fileSize
                                                                               userInfo:nil
                                                                          progressBlock:nil
                                                                         etaUpdateBlock:nil
                                                                           successBlock:^(OCTFileBaseOperation *__nonnull operation) {
        __strong OCTSubmanagerFilesImpl *strongSelf = weakSelf;

        NSString *publicKey = [[strongSelf.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
        OCTFriend *friend = [[strongSelf.dataSource managerGetRealmManager] friendWithPublicKey:publicKey];

        [[strongSelf.dataSource managerGetRealmManager] updateObject:friend withBlock:^(OCTFriend *theFriend) {
            theFriend.avatarData = output.resultData;
        }];
    } failureBlock:nil];

    [self.queue addOperation:operation];
}

#pragma mark -  Files sent as replies (KHANDAQ 28.11.2026)

/**
 * The friend tells which message a file of theirs answers (packet 191, OCTFileReplyPacket). It names the file by its
 * Tox file id: their row of it takes the reply, unless it has one already; a reply for our own file is not theirs to
 * give. A reply that comes before its file waits for the file's row two minutes (fileRepliesWaiting).
 */
- (void)tox:(OCTTox *)tox friendFileReplyWithFileIdHex:(NSString *)fileIdHex
                                               header:(NSString *)header
                                         friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || fileIdHex.length != kOCTToxFileIdLength * 2 || ! [OCTFileReplyPacket isReplyHeader:header]) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    NSPredicate *theirs = [NSPredicate predicateWithFormat:
                           @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageFile.fileIdHex ==[c] %@",
                           chat.uniqueIdentifier, friend.uniqueIdentifier, fileIdHex];
    RLMResults *rows = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:theirs];
    OCTMessageAbstract *row = [[rows sortedResultsUsingKeyPath:@"dateInterval" ascending:NO] firstObject];
    if (row) {
        [self takeFileReplyHeader:header forIncomingMessage:row];
        return;
    }

    NSPredicate *ours = [NSPredicate predicateWithFormat:
                         @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageFile.fileIdHex ==[c] %@",
                         chat.uniqueIdentifier, fileIdHex];
    if ([realmManager objectsWithClass:[OCTMessageAbstract class] predicate:ours].count > 0) {
        OCTLogInfo(@"file reply: friend %u names a file of ours, %@: ignored", friendNumber, fileIdHex);
        return;
    }

    [self.fileRepliesWaiting keepHeader:header forSenderKey:friend.publicKey fileIdHex:fileIdHex];
}

/// The reply header of a file of ours, kept on its row; nil, or a text that is not a reply header, keeps nothing.
- (void)keepReplyHeader:(nullable NSString *)replyHeader onMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || ! [OCTFileReplyPacket isReplyHeader:replyHeader]) {
        return;
    }
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.replyHeader = replyHeader;
    }];
}

/// Packet 191 for a file of ours sent as a reply, right after an offer of it went to the friend (`tox_file_send`
/// succeeded): lossless packets keep their order after the offer, so the friend's device has the file's row by then.
- (void)sendFileReplyOfMessage:(OCTMessageAbstract *)message friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *header = message.messageFile.replyHeader;
    if (header.length == 0) {
        return;
    }

    NSData *packet = [OCTFileReplyPacket friendPacketWithFileIdHex:message.messageFile.fileIdHex ?: @""
                                                              time:(uint32_t)[[NSDate date] timeIntervalSince1970]
                                                            header:header];
    if (! packet) {
        OCTLogWarn(@"file reply: no packet for %@ with file id %@", message.uniqueIdentifier, message.messageFile.fileIdHex);
        return;
    }
    if (! [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil]) {
        OCTLogWarn(@"file reply: packet 191 of %@ did not go to friend %u", message.uniqueIdentifier, friendNumber);
    }
}

/// A file of the friend's that has come: the reply its packet 191 brought before it, if one waits.
- (void)takeWaitingFileReplyForMessage:(OCTMessageAbstract *)message friend:(OCTFriend *)friend
{
    NSString *header = [self.fileRepliesWaiting takeHeaderForSenderKey:friend.publicKey
                                                             fileIdHex:message.messageFile.fileIdHex];
    if (header) {
        [self takeFileReplyHeader:header forIncomingMessage:message];
    }
}

- (void)takeFileReplyHeader:(NSString *)header forIncomingMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || message.messageFile.replyHeader.length > 0) {
        return;
    }
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.replyHeader = header;
    }];
}

#pragma mark -  Transfers that go on after an interruption (KHANDAQ 0.2.57)

/**
 * An offer of a file a message here already has: theirs, the same Tox file id (any case of the hex) and the same
 * size. The newest one when there are several.
 */
- (OCTMessageAbstract *)incomingMessageInChat:(OCTChat *)chat
                                         from:(OCTFriend *)friend
                                    fileIdHex:(NSString *)fileIdHex
                                     fileSize:(OCTToxFileSize)fileSize
{
    if (! chat || ! friend || fileIdHex.length == 0) {
        return nil;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageFile.fileIdHex ==[c] %@ AND messageFile.fileSize == %lld",
                              chat.uniqueIdentifier, friend.uniqueIdentifier, fileIdHex, fileSize];
    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    return [[results sortedResultsUsingKeyPath:@"dateInterval" ascending:NO] firstObject];
}

/**
 * The friend offers the file of `message` again on `fileNumber`.
 * - Complete here (the connection went before they learnt it was done): its last byte once more, so both sides
 *   finish, and the card, its notification and the file on disk stay as they are.
 * - Cancelled here by the person, while it came or waited: refused, this time and every time it comes again, also
 *   after a restart, until the person asks for it again ("Download again"). What they said no to never downloads
 *   by itself.
 * - Otherwise the new transfer is the message's: it goes on from the bytes kept here, by itself when the person
 *   had accepted it or the auto-download rule takes it now (reofferAutoAcceptPolicy), else on their tap.
 */
- (void)takeReofferOfMessage:(OCTMessageAbstract *)message
                  fileNumber:(OCTToxFileNumber)fileNumber
                friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTMessageFile *file = message.messageFile;
    // KHANDAQ (inbox #106, task 14): the offer answers an ask of ours for it again, if any: it is taken.
    BOOL askedAgain = [self takeAskOfMessage:message];
    // KHANDAQ (MED-16): one that stalled is offered again: the rules of any file are its own again.
    [self.stalledFileGenerations removeObjectForKey:message.uniqueIdentifier];

    if (file.fileType == OCTMessageFileTypeReady) {
        OCTLogInfo(@"re-offer of a file complete here, taking its last byte again: %@", message);
        [self finishCompleteFileAgainWithFileNumber:fileNumber friendNumber:friendNumber fileSize:file.fileSize];
        return;
    }

    // KHANDAQ (0.2.57): the mark stays. It went with the first refusal, so the next offer, the sender's second
    // "Send again", was taken by the auto-download rule and the whole file came again by itself.
    if (! askedAgain && file.fileType == OCTMessageFileTypeCanceled && (file.pausedBy & OCTMessageFilePausedByConnection)) {
        OCTLogInfo(@"re-offer of a file the person cancelled here, refusing it: %@", message);
        [self.dataSource.managerGetTox fileSendControlForFileNumber:fileNumber
                                                       friendNumber:friendNumber
                                                            control:OCTToxFileControlCancel
                                                              error:nil];
        return;
    }

    BOOL accepted = askedAgain ||
                    (file.pausedBy & OCTMessageFilePausedByConnection) ||
                    file.fileType == OCTMessageFileTypeLoading ||
                    file.fileType == OCTMessageFileTypePaused;
    BOOL wasCanceled = (file.fileType == OCTMessageFileTypeCanceled);

    // A transfer it still had is gone: toxcore offers it anew only on a new connection.
    if (file.internalFileNumber != (int)kOCTToxFileNumberFailure && ! wasCanceled) {
        OCTFileBaseOperation *stale = [self operationWithFileNumber:file.internalFileNumber friendNumber:friendNumber];
        [stale cancel];
    }
    if (wasCanceled) {
        [self removePartialFileOfMessage:message];
    }

    OCTLogInfo(@"re-offer of a known file on number %u, accepted before %d: %@", fileNumber, accepted, message);
    [self updateMessageFile:message withBlock:^(OCTMessageFile *theFile) {
        theFile.internalFileNumber = fileNumber;
        theFile.fileType = OCTMessageFileTypeWaitingConfirmation;
        theFile.pausedBy = accepted ? OCTMessageFilePausedByConnection : OCTMessageFilePausedByNone;
        if (! accepted) {
            theFile.transferredBytes = 0;
        }
    }];

    BOOL (^policy)(OCTMessageAbstract *) = self.reofferAutoAcceptPolicy;
    if (accepted || (policy && policy(message))) {
        [self acceptFileTransfer:message failureBlock:nil];
    }
}

/**
 * The last byte of a file that is complete here comes once more and is dropped: the sender's transfer ends as
 * done, nothing changes here.
 */
- (void)finishCompleteFileAgainWithFileNumber:(OCTToxFileNumber)fileNumber
                                 friendNumber:(OCTToxFriendNumber)friendNumber
                                     fileSize:(OCTToxFileSize)fileSize
{
    OCTFileDownloadOperation *operation = [[OCTFileDownloadOperation alloc] initWithTox:self.dataSource.managerGetTox
                                                                             fileOutput:[OCTFileDataOutput new]
                                                                           friendNumber:friendNumber
                                                                             fileNumber:fileNumber
                                                                               fileSize:fileSize
                                                                               userInfo:nil
                                                                          progressBlock:nil
                                                                         etaUpdateBlock:nil
                                                                           successBlock:nil
                                                                           failureBlock:nil];
    operation.resumePosition = fileSize - 1;
    operation.cancelsWhenSeekFails = YES;
    [self.queue addOperation:operation];
}

/**
 * A new offer from the friend with another id and the name and size of a file of theirs that waits here for the
 * connection: a client without resume sent it again. The waiting card ends interrupted, and its bytes go.
 */
- (void)endWaitingFilesInChat:(OCTChat *)chat
                         from:(OCTFriend *)friend
                 matchingName:(NSString *)fileName
                     fileSize:(OCTToxFileSize)fileSize
{
    if (! chat || ! friend) {
        return;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d AND messageFile.fileSize == %lld AND messageFile.fileName == %@",
                              chat.uniqueIdentifier, friend.uniqueIdentifier, OCTMessageFileTypeWaitingConfirmation,
                              (int)kOCTToxFileNumberFailure, fileSize, fileName];
    [self endWaitingFilesMatching:predicate reason:@"offered again with another id"];
}

/**
 * Begins the time the friend has, while online, to offer again what of theirs waits here for the connection.
 * Nothing happens while they are offline: the grace begins when they connect.
 */
- (void)beginReofferGraceForFriend:(OCTFriend *)friend
{
    NSString *publicKey = friend.publicKey;
    if (publicKey.length == 0 || ! [self isFriendConnected:friend]) {
        return;
    }

    NSUInteger generation = [self.friendLinkGenerations[publicKey] unsignedIntegerValue];
    [self endReofferGraceForFriendWithPublicKey:publicKey generation:generation after:self.reofferGraceInterval];
}

- (void)endReofferGraceForFriendWithPublicKey:(NSString *)publicKey
                                   generation:(NSUInteger)generation
                                        after:(NSTimeInterval)delay
{
    __weak OCTSubmanagerFilesImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        [weakSelf endReofferGraceForFriendWithPublicKey:publicKey generation:generation];
    });
}

- (void)endReofferGraceForFriendWithPublicKey:(NSString *)publicKey generation:(NSUInteger)generation
{
    // They went away and came back since: the grace of that connection decides.
    if ([self.friendLinkGenerations[publicKey] unsignedIntegerValue] != generation) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || ! [self isFriendConnected:friend]) {
        return;
    }

    // KHANDAQ (0.2.57): a sender may offer what waits one file at a time (Android: one per friend, the next once
    // the last has ended): the rest may still come while a file of theirs is under way here, or one ended a moment
    // ago. The grace waits on, and counts from the last time a transfer of theirs was live. It used to end the files
    // that waited behind the first one, with their bytes, while that one came.
    NSTimeInterval quiet = 0;
    if (! [self hasIncomingTransferUnderWayFromFriend:friend]) {
        NSNumber *activity = self.friendIncomingActivity[publicKey];
        quiet = activity ? [NSProcessInfo processInfo].systemUptime - activity.doubleValue : self.reofferGraceInterval;
    }
    if (quiet < self.reofferGraceInterval) {
        [self endReofferGraceForFriendWithPublicKey:publicKey generation:generation after:self.reofferGraceInterval - quiet];
        return;
    }

    // KHANDAQ (MED-16): a file that stalled on this link waits on with its part (stalledFileGenerations).
    NSMutableArray<NSString *> *stalledOnThisLink = [NSMutableArray new];
    for (NSString *messageId in self.stalledFileGenerations) {
        if ([self.stalledFileGenerations[messageId] unsignedIntegerValue] == generation) {
            [stalledOnThisLink addObject:messageId];
        }
    }

    // Only their 1:1 files name them as the sender (group files have none), and no chat is made for the look.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"senderUniqueIdentifier == %@ AND messageFile.fileType == %d AND "
                              @"messageFile.internalFileNumber == %d AND NOT (uniqueIdentifier IN %@)",
                              friend.uniqueIdentifier, OCTMessageFileTypeWaitingConfirmation,
                              (int)kOCTToxFileNumberFailure, stalledOnThisLink];
    [self endWaitingFilesMatching:predicate reason:@"not offered again while the friend was online"];
}

/// KHANDAQ (MED-16): a download paused by the person or by the friend brings no chunk, and is no stall.
- (void)holdDownload:(OCTFileBaseOperation *)operation whilePausedBy:(OCTMessageFilePausedBy)pausedBy
{
    if ([operation isKindOfClass:[OCTFileDownloadOperation class]]) {
        ((OCTFileDownloadOperation *)operation).held =
            (pausedBy & (OCTMessageFilePausedByUser | OCTMessageFilePausedByFriend)) != 0;
    }
}

/// KHANDAQ (0.2.57): an offer of theirs waits for the accept here, or a file of theirs comes or is paused.
- (BOOL)hasIncomingTransferUnderWayFromFriend:(OCTFriend *)friend
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"senderUniqueIdentifier == %@ AND messageFile.internalFileNumber != %d AND messageFile.fileType IN %@",
                              friend.uniqueIdentifier, (int)kOCTToxFileNumberFailure,
                              @[@(OCTMessageFileTypeWaitingConfirmation), @(OCTMessageFileTypeLoading), @(OCTMessageFileTypePaused)]];
    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    return results.count > 0;
}

/// KHANDAQ (0.2.57): an offer of theirs came, or a transfer of theirs to us ended, now (friendIncomingActivity).
- (void)noteIncomingTransferActivityOfFriend:(OCTFriend *)friend
{
    if (friend.publicKey.length > 0) {
        self.friendIncomingActivity[friend.publicKey] = @([NSProcessInfo processInfo].systemUptime);
    }
}

- (void)endWaitingFilesMatching:(NSPredicate *)predicate reason:(NSString *)reason
{
    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        [messages addObject:message];
    }

    for (OCTMessageAbstract *message in messages) {
        OCTLogInfo(@"ending a file that waited for the connection, %@: %@", reason, message);
        [self removePartialFileOfMessage:message];
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeCanceled;
            file.pausedBy = OCTMessageFilePausedByNone;
            file.transferredBytes = 0;
        }];
    }
}

/**
 * A 1:1 transfer of the last run waits for the connection, as one the connection dropped does: ours is offered
 * again with its own file id once the friend is online, and theirs goes on from the bytes kept here when they
 * offer it again. Group files and the Saved chat keep the rules of configure. Returns the ids of the files kept.
 */
- (NSSet<NSString *> *)keepTransfersOfLastRunWaitingForTheConnection
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"messageFile.fileType IN %@",
                              @[@(OCTMessageFileTypeWaitingConfirmation), @(OCTMessageFileTypeLoading), @(OCTMessageFileTypePaused)]];
    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        if ([self isOneToOneFileMessage:message]) {
            [messages addObject:message];
        }
    }

    NSMutableSet<NSString *> *kept = [NSMutableSet new];
    for (OCTMessageAbstract *message in messages) {
        OCTMessageFile *messageFile = message.messageFile;
        BOOL incoming = (message.senderUniqueIdentifier != nil);
        BOOL underWay = (messageFile.fileType != OCTMessageFileTypeWaitingConfirmation) ||
                        (messageFile.pausedBy & OCTMessageFilePausedByConnection);
        OCTToxFileSize moved = incoming ? [self partialLengthOfMessage:message] : messageFile.transferredBytes;

        OCTLogInfo(@"keeping %@ file of the last run waiting for the connection, under way %d, %lld bytes moved: %@",
                   incoming ? @"incoming" : @"outgoing", underWay, moved, message);
        [kept addObject:messageFile.uniqueIdentifier];
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.internalFileNumber = (int)kOCTToxFileNumberFailure;
            file.fileType = OCTMessageFileTypeWaitingConfirmation;
            file.pausedBy = underWay ? OCTMessageFilePausedByConnection : OCTMessageFilePausedByNone;
            file.transferredBytes = underWay ? moved : 0;
        }];
    }

    return kept;
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the files of ours the last run was sending to a group when it ended,
 * straight, not from the queue of files that wait for their group (groupPendingSend): they wait in it now, their entry
 * "Waiting for the connection" with its bar, and go once somebody in the group can get them, on from the place their
 * send kept. Their bytes are all on this device, as every file of ours: the salvage of the start below took such a
 * file for a member's that had come whole and marked it ready, and nothing of it went again but what a member that
 * kept a part asked for. A row of ours that history or a backup brought, a private one, or one whose file is not all
 * here, is left to the start as before.
 */
- (void)queueGroupFilesOfOursTheLastRunWasSending
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"groupPendingSend == NO AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0 "
                              @"AND groupPrivateMessage == NO AND groupHistorySync == NO AND restoredFromBackup == NO "
                              @"AND messageFile != nil AND messageFile.fileType == %d "
                              @"AND messageFile.isDelivered == NO",
                              OCTMessageFileTypeLoading];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    NSMutableArray<OCTMessageAbstract *> *sending = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        OCTMessageFile *file = message.messageFile;
        NSString *path = [file storedFilePath];
        NSDictionary *attributes =
            path.length > 0 ? [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil] : nil;
        if (file.groupMsgIdHashHex.length > 0 && file.groupSenderPubkey.length == 0 && file.fileSize > 0
            && attributes != nil && [attributes fileSize] >= (unsigned long long)file.fileSize) {
            [sending addObject:message];
        }
    }

    for (OCTMessageAbstract *message in sending) {
        OCTLogInfo(@"a group file of ours the last run was sending waits for its group %@", message.messageFile);
        [realmManager updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
            file.pausedBy |= OCTMessageFilePausedByConnection;
        }];
        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
            abstract.groupPendingSend = YES;
        }];
    }
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the places sends of ours kept (OCTNgcGroupFileTransfer
 * ownSendPlaceKeyForGroupChatIdHex:msgIdHex:) whose file waits for its group no more go at a start: its message, its
 * chat or its group went, or it went whole or was called off while its place was written. One that waits keeps it.
 */
- (void)dropOwnSendPlacesOfGroupFilesNotWaiting
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *prefix = [OCTNgcGroupFileTransfer ownSendPlaceKeyPrefix];
    NSDictionary<NSString *, NSString *> *places = [realmManager ngcValuesWithKeyPrefix:prefix];

    for (NSString *key in places) {
        NSArray<NSString *> *ids = [[key substringFromIndex:prefix.length] componentsSeparatedByString:@"|"];
        OCTChat *chat = ids.count == 2 && ids[0].length > 0 && ids[1].length > 0
                        ? [realmManager chatWithGroupChatIdHex:ids[0]]
                        : nil;
        NSPredicate *predicate = chat == nil ? nil : [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND groupPendingSend == YES "
                                  @"AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0 "
                                  @"AND messageFile != nil AND messageFile.fileType == %d "
                                  @"AND messageFile.groupMsgIdHashHex ==[c] %@",
                                  chat.uniqueIdentifier, OCTMessageFileTypeLoading, ids[1]];

        if (predicate == nil
            || [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate].count == 0) {
            OCTLogInfo(@"the place a send of ours kept goes, its file waits no more: %@", key);
            [realmManager removeNgcValueForKey:key];
        }
    }
}

/// KHANDAQ (task 30): the files of ours that wait for their group (groupPendingSend): they are sent once somebody in
/// the group can get them, after a start too, and nothing of a start changes them.
- (NSSet<NSString *> *)groupFilesOfOursWaitingForTheirGroup
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"groupPendingSend == YES AND senderUniqueIdentifier == nil "
                              @"AND groupSenderPeerId == 0 AND messageFile != nil AND messageFile.fileType == %d",
                              OCTMessageFileTypeLoading];
    RLMResults *results = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    NSMutableSet<NSString *> *kept = [NSMutableSet new];
    for (OCTMessageAbstract *message in results) {
        if (message.messageFile.groupMsgIdHashHex.length > 0 && message.messageFile.groupSenderPubkey.length == 0) {
            [kept addObject:message.messageFile.uniqueIdentifier];
        }
    }
    return kept;
}

- (BOOL)isOneToOneFileMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || message.messageFile.groupMsgIdHashHex.length > 0) {
        return NO;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                                                    class:[OCTChat class]];
    return chat && ! chat.isGroup && ! chat.isSavedMessages && chat.friends.count > 0;
}

#pragma mark - Asking a person for a file again (inbox #106, docs/LARGE-FILES.md section 10)

/// The key under which a file of ours to the person, called off here, is kept (cancelFileTransfer:).
- (NSString *)sendStoppedKeyOfFriend:(OCTFriend *)friend fileIdHex:(NSString *)fileIdHex
{
    return [NSString stringWithFormat:@"kqdmsendstop:%@:%@", friend.publicKey.uppercaseString, fileIdHex.uppercaseString];
}

- (BOOL)fileWasNotSentAgain:(OCTMessageAbstract *)message
{
    return message.uniqueIdentifier != nil && [self.notSentAgain containsObject:message.uniqueIdentifier];
}

/// Download again on a file of theirs that no transfer carries: its sender is asked to offer it again.
- (void)askFileAgainForMessage:(OCTMessageAbstract *)message friend:(OCTFriend *)friend
{
    NSString *fileIdHex = message.messageFile.fileIdHex.uppercaseString;
    if (fileIdHex.length != kOCTToxFileIdLength * 2 || friend.publicKey.length == 0) {
        return;
    }
    if (message.uniqueIdentifier) {
        [self.notSentAgain removeObject:message.uniqueIdentifier];
    }
    OCTFileReofferAsks *asks = self.reofferAsks[friend.publicKey];
    if (! asks) {
        asks = [OCTFileReofferAsks new];
        self.reofferAsks[friend.publicKey] = asks;
    }
    [asks askFileKey:fileIdHex];
    [self sendFileAsksToFriend:friend];
}

/// The asks of ours that wait for the person go while they are online; each is said once if no offer answers it.
- (void)sendFileAsksToFriend:(OCTFriend *)friend
{
    OCTFileReofferAsks *asks = friend.publicKey.length > 0 ? self.reofferAsks[friend.publicKey] : nil;
    if (! asks || ! [self isFriendConnected:friend]) {
        return;
    }
    BOOL went = NO;
    for (NSString *fileIdHex in [asks dueFileKeys]) {
        NSData *packet = [OCTFileReoffer packetWithFileId:[self fileIdFromHex:fileIdHex] ?: [NSData data]];
        if (! packet) {
            [asks takeFileKey:fileIdHex];
            continue;
        }
        if ([[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:packet error:nil]) {
            [asks markWent:fileIdHex at:[NSProcessInfo processInfo].systemUptime];
            went = YES;
        }
    }
    if (went) {
        NSString *publicKey = friend.publicKey;
        __weak OCTSubmanagerFilesImpl *weakSelf = self;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)((kOCTFileReofferWait + 0.5) * NSEC_PER_SEC)),
                       dispatch_get_main_queue(), ^{
            [weakSelf tellUnansweredAsksOfFriendWithPublicKey:publicKey];
        });
    }
}

/// The asks no offer answered in time: the entry of each says so, and offers Download again.
- (void)tellUnansweredAsksOfFriendWithPublicKey:(NSString *)publicKey
{
    OCTFileReofferAsks *asks = self.reofferAsks[publicKey];
    OCTFriend *friend = [[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey];
    if (! asks || ! friend) {
        return;
    }
    for (NSString *fileIdHex in [asks unansweredFileKeysAt:[NSProcessInfo processInfo].systemUptime]) {
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"senderUniqueIdentifier == %@ AND messageFile.fileIdHex ==[c] %@ AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d",
                                  friend.uniqueIdentifier, fileIdHex, OCTMessageFileTypeWaitingConfirmation,
                                  (int)kOCTToxFileNumberFailure];
        RLMResults *waiting = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class]
                                                                              predicate:predicate];
        for (OCTMessageAbstract *message in waiting) {
            [self.notSentAgain addObject:message.uniqueIdentifier];
        }
        [self endWaitingFilesMatching:predicate reason:@"not offered again when asked"];
    }
}

/// An offer of this file of theirs came: an ask of ours for it again ends. Whether there was one.
- (BOOL)takeAskOfMessage:(OCTMessageAbstract *)message
{
    OCTFriend *friend = message.senderUniqueIdentifier
                            ? [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.senderUniqueIdentifier
                                                                                             class:[OCTFriend class]]
                            : nil;
    NSString *fileIdHex = message.messageFile.fileIdHex.uppercaseString;
    OCTFileReofferAsks *asks = friend.publicKey.length > 0 ? self.reofferAsks[friend.publicKey] : nil;
    if (message.uniqueIdentifier) {
        [self.notSentAgain removeObject:message.uniqueIdentifier];
    }
    return asks != nil && fileIdHex.length > 0 && [asks takeFileKey:fileIdHex];
}

/// The person asks for a file of ours again (packet 164): it is offered again under its id when the rules allow it.
- (void)tox:(OCTTox *)tox friendAsksFileAgainWithFileIdHex:(NSString *)fileIdHex friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *publicKey = [tox publicKeyFromFriendNumber:friendNumber error:nil];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTFriend *friend = publicKey ? [realmManager friendWithPublicKey:publicKey] : nil;
    if (! friend) {
        return;
    }
    OCTFileReofferBudget *budget = self.reofferBudgets[publicKey];
    if (! budget) {
        budget = [OCTFileReofferBudget new];
        self.reofferBudgets[publicKey] = budget;
    }
    if (! [budget answerFileKey:fileIdHex.uppercaseString at:[NSProcessInfo processInfo].systemUptime]) {
        OCTLogInfo(@"an ask for a file again past the budget of friend %u", friendNumber);
        return;
    }
    OCTMessageAbstract *message = [self servedFileOfFriend:friend fileIdHex:fileIdHex];
    if (! message) {
        return;
    }
    OCTLogInfo(@"offering a file again as asked: %@", message);
    [self retrySendingFile:message failureBlock:nil];
}

/**
 * Our message of the file of this id to the person when OCTFileReoffer offers it again and it does not go already;
 * nil otherwise. A message deleted here has no row: it was not offered, as far as an ask can tell.
 */
- (nullable OCTMessageAbstract *)servedFileOfFriend:(OCTFriend *)friend fileIdHex:(NSString *)fileIdHex
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *chats = [NSPredicate predicateWithFormat:@"ANY friends.uniqueIdentifier == %@", friend.uniqueIdentifier];
    NSMutableArray<NSString *> *chatIds = [NSMutableArray new];
    for (OCTChat *chat in [realmManager objectsWithClass:[OCTChat class] predicate:chats]) {
        [chatIds addObject:chat.uniqueIdentifier];
    }
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"senderUniqueIdentifier == nil AND chatUniqueIdentifier IN %@ AND messageFile.fileIdHex ==[c] %@",
                              chatIds, fileIdHex];
    RLMResults *found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                         sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    OCTMessageAbstract *message = found.firstObject;
    OCTMessageFile *file = message.messageFile;

    BOOL offered = (file != nil);
    // KHANDAQ (task 18, I8): a file of the second space is offered again from the transfer's plain copy.
    NSString *path = offered ? [OCTSpaceFiles transferPathForPath:[file filePath]] : nil;
    NSDictionary *attributes = path.length > 0 ? [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil] : nil;
    BOOL here = attributes != nil && [attributes[NSFileType] isEqualToString:NSFileTypeRegular];
    // Ours goes from the copy the app keeps of it, which nothing else writes: it is the file that went while its
    // length is the one that went.
    BOOL same = here && [attributes[NSFileSize] longLongValue] == file.fileSize;
    BOOL cancelled = offered && [realmManager ngcValueForKey:[self sendStoppedKeyOfFriend:friend fileIdHex:fileIdHex]] != nil;
    BOOL (^blocked)(NSString *) = self.friendBlockedPolicy;
    BOOL friendNotBlocked = ! (blocked && blocked(friend.publicKey));
    if (! [OCTFileReoffer servesOfferedToThem:offered
                                         here:here
                                         same:same
                                cancelledHere:cancelled
                             friendNotBlocked:friendNotBlocked
                                  deletedHere:NO]) {
        OCTLogInfo(@"not offering a file again: offered %d here %d same %d cancelled %d blocked %d",
                   offered, here, same, cancelled, ! friendNotBlocked);
        return nil;
    }
    // One that goes or waits to go already is not offered twice.
    if (file.fileType != OCTMessageFileTypeCanceled && file.fileType != OCTMessageFileTypeReady) {
        return nil;
    }
    return message;
}

- (BOOL)isFriendConnected:(OCTFriend *)friend
{
    OCTToxConnectionStatus status = [self.dataSource.managerGetTox friendConnectionStatusWithFriendNumber:friend.friendNumber
                                                                                                    error:nil];
    return status != OCTToxConnectionStatusNone;
}

/// Where a download of `message` goes on from: the bytes kept of it. All of them (the last write landed, the move
/// to the result did not) takes the last byte again, so the transfer ends as one; more than the file takes it anew.
- (OCTToxFileSize)resumePositionForMessage:(OCTMessageAbstract *)message
{
    OCTToxFileSize kept = [self partialLengthOfMessage:message];
    OCTToxFileSize size = message.messageFile.fileSize;

    if (kept <= 0 || size <= 0 || kept > size) {
        return 0;
    }
    return MIN(kept, size - 1);
}

- (NSString *)partialFilePathOfMessage:(OCTMessageAbstract *)message
{
    NSString *resultFilePath = [message.messageFile storedFilePath];
    if (resultFilePath.length == 0 || message.uniqueIdentifier.length == 0) {
        return nil;
    }
    return [OCTFilePathOutput partialFilePathForResultFilePath:resultFilePath ownerIdentifier:message.uniqueIdentifier];
}

- (OCTToxFileSize)partialLengthOfMessage:(OCTMessageAbstract *)message
{
    NSString *path = [self partialFilePathOfMessage:message];
    if (! path) {
        return 0;
    }
    return [[[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil] fileSize];
}

- (void)removePartialFileOfMessage:(OCTMessageAbstract *)message
{
    NSString *path = [self partialFilePathOfMessage:message];
    if (path) {
        [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
    }

    // KHANDAQ (0.2.57): and the empty file an earlier version reserved its name with, left under the real name after
    // a cancel. A file of theirs that is not complete has nothing else there.
    NSString *resultFilePath = [message.messageFile storedFilePath];
    if (message.senderUniqueIdentifier && resultFilePath.length > 0 && message.messageFile.fileType != OCTMessageFileTypeReady &&
        [OCTFilePathOutput isPlaceholderAtPath:resultFilePath]) {
        [[NSFileManager defaultManager] removeItemAtPath:resultFilePath error:nil];
    }
}

/**
 * KHANDAQ (0.2.57): a free name for a download: free on disk, and free in the messages, as a download holds its name
 * in its message alone until its last byte is in. Main thread, as the Realm.
 */
- (NSString *)newDownloadPathForFileNamed:(NSString *)fileName
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *directory = [self downloadsDirectory];
    NSString *folderName = [directory lastPathComponent];

    return [OCTFileTools createNewFilePathInDirectory:directory
                                             fileName:fileName ?: @""
                                          nameIsTaken:^BOOL (NSString *name) {
        // Stored relative to the container, with a tilde or whole: the folder and the name are what they share. The
        // files of groups are in folders of their own below it.
        NSString *suffix = [NSString stringWithFormat:@"/%@/%@", folderName, name];
        NSPredicate *predicate = [NSPredicate predicateWithFormat:@"internalFilePath ENDSWITH[c] %@ OR internalFilePath ==[c] %@",
                                  suffix, name];
        return [realmManager objectsWithClass:[OCTMessageFile class] predicate:predicate].count > 0;
    }];
}

- (NSString *)fileIdHexForFileNumber:(OCTToxFileNumber)fileNumber friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSData *fileId = [[self.dataSource managerGetTox] fileGetFileIdForFileNumber:fileNumber
                                                                     friendNumber:friendNumber
                                                                            error:nil];
    if (fileId.length != kOCTToxFileIdLength) {
        return nil;
    }

    const uint8_t *bytes = fileId.bytes;
    NSMutableString *hex = [NSMutableString stringWithCapacity:fileId.length * 2];
    for (NSUInteger i = 0; i < fileId.length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

/// KHANDAQ (0.2.64): a random Tox file id for a file that waits for the friend, unless it has one already.
/// KHANDAQ (task 31): the chats submanager's auto-delete, nil without one (a test's mock).
- (nullable OCTAutoDeleteBook *)autoDeleteBook
{
    id<OCTSubmanagerChats> chats = [self chatsOfDataSource];
    return [chats respondsToSelector:@selector(autoDeleteBook)] ? chats.autoDeleteBook : nil;
}

/// KHANDAQ (14.12.2026): the chats submanager of the data source, nil for a source that has none (a test's stand-in),
/// as OCTSubmanagerGroupsImpl asks for it. Since auto-delete each offer of a file asks for it, and a source without it
/// threw "unrecognized selector" there (the release run of iOS 1.4.41).
- (nullable id<OCTSubmanagerChats>)chatsOfDataSource
{
    return [(id)self.dataSource respondsToSelector:@selector(managerGetChats)] ? [self.dataSource managerGetChats] : nil;
}

/// KHANDAQ (task 31): a new Tox file id (64 hex, upper case), chosen here before the first offer; nil when the system gives
/// no random bytes (toxcore then chooses one).
- (nullable NSString *)newFileIdHex
{
    uint8_t bytes[32];
    if (kOCTToxFileIdLength != sizeof(bytes) || SecRandomCopyBytes(kSecRandomDefault, sizeof(bytes), bytes) != errSecSuccess) {
        return nil;
    }
    NSMutableString *hex = [NSMutableString stringWithCapacity:sizeof(bytes) * 2];
    for (NSUInteger i = 0; i < sizeof(bytes); i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

- (void)stampNewFileIdHexOnMessage:(OCTMessageAbstract *)message
{
    if (message.messageFile == nil || message.messageFile.fileIdHex.length == kOCTToxFileIdLength * 2) {
        return;
    }
    uint8_t bytes[32];
    if (kOCTToxFileIdLength != sizeof(bytes) || SecRandomCopyBytes(kSecRandomDefault, sizeof(bytes), bytes) != errSecSuccess) {
        return; // the first offer makes one, as before
    }
    NSMutableString *hex = [NSMutableString stringWithCapacity:sizeof(bytes) * 2];
    for (NSUInteger i = 0; i < sizeof(bytes); i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileIdHex = hex;
    }];
}

/// The wake for a file that waits for the friend, with a preview of what it is when the chats submanager
/// is ours (a stand-in, as in the tests, gets the plain wake).
- (void)wakeFriendForQueuedFile:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    id<OCTSubmanagerChats> chats = [self chatsOfDataSource];
    if ([chats isKindOfClass:[OCTSubmanagerChatsImpl class]]) {
        [(OCTSubmanagerChatsImpl *)chats triggerWakePushForChat:chat fileMessage:message];
    }
    else {
        [chats triggerWakePushForChat:chat];
    }
}

/// The 32 bytes of a stored file id; nil for no id or one of another shape (the offer then makes a new one).
- (NSData *)fileIdFromHex:(NSString *)hex
{
    if (hex.length != kOCTToxFileIdLength * 2) {
        return nil;
    }

    NSMutableData *data = [NSMutableData dataWithCapacity:kOCTToxFileIdLength];
    for (NSUInteger i = 0; i < hex.length; i += 2) {
        unsigned int value = 0;
        NSScanner *scanner = [NSScanner scannerWithString:[hex substringWithRange:NSMakeRange(i, 2)]];
        if (! [scanner scanHexInt:&value] || ! scanner.isAtEnd) {
            return nil;
        }
        uint8_t byte = (uint8_t)value;
        [data appendBytes:&byte length:1];
    }
    return data;
}

- (OCTFriend *)friendForMessage:(OCTMessageAbstract *)message
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                                                   class:[OCTChat class]];
    return [chat.friends firstObject];
}

// KHANDAQ (#192): capture the symmetric tox file_id (identical for both peers) and stamp it as
// uppercase hex on the message so reactions can anchor to files/media/voice. Must run while the
// file_number is still live (right after send/receive), since the id is released with the transfer.
/// KHANDAQ (task 26, 08.12.2026): the id a file of ours went with, read right after its offer, on its row.
- (void)stampFileIdHex:(NSString *)hex onMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || hex.length == 0) {
        return;
    }
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileIdHex = hex;
    }];
}

/// KHANDAQ (task 26, 08.12.2026): from now until queueUploadOperation: the friend's asks for chunks of this file of
/// ours wait (tox:fileChunkRequestForFileNumber:...), instead of finding no operation and cancelling the file.
/// KHANDAQ (task 14, docs/LARGE-FILES.md section 8): and the offer is noted with its time and `offeredSize` until the
/// friend takes it or calls it off (offersNotTaken).
- (void)holdChunkRequestsOfFileNumber:(OCTToxFileNumber)fileNumber
                         friendNumber:(OCTToxFriendNumber)friendNumber
                          offeredSize:(OCTToxFileSize)offeredSize
{
    @synchronized(self.uploadsBeingQueued) {
        NSString *operationId = [OCTFileBaseOperation operationIdFromFileNumber:fileNumber friendNumber:friendNumber];
        self.uploadsBeingQueued[operationId] = [NSMutableArray new];
        self.offersNotTaken[operationId] = @[@(OCTFilesNowMs()), @(offeredSize)];
    }
}

/// KHANDAQ (task 14, docs/LARGE-FILES.md section 8): the friend called off `offer` (an entry of offersNotTaken, nil
/// when they had taken it) with `positionBytes` of it sent: when it is an earlier Android refusing the file for its
/// size, the app is told, on the main thread, to say so.
- (void)tellIfOfferCancelledByTheirLimit:(NSArray<NSNumber *> *)offer
                           positionBytes:(OCTToxFileSize)positionBytes
                            friendNumber:(OCTToxFriendNumber)friendNumber
{
    if (offer.count != 2) {
        return;
    }
    if (! [OCTLargeFileRules cancelledByTheirLimitOfSize:offer[1].unsignedLongLongValue
                                                accepted:NO
                                           positionBytes:positionBytes
                                             offeredAtMs:offer[0].longLongValue
                                                   nowMs:OCTFilesNowMs()]) {
        return;
    }
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    if (publicKey.length == 0) {
        return;
    }
    OCTLogInfo(@"their Khandaq refused a file of ours of %llu bytes for its size", offer[1].unsignedLongLongValue);
    NSNotificationCenter *center = [self.dataSource managerGetNotificationCenter];
    dispatch_async(dispatch_get_main_queue(), ^{
        [center postNotificationName:kOCTFileOverTheirLimitNotification
                              object:nil
                            userInfo:@{kOCTFileOverTheirLimitPublicKeyKey : publicKey}];
    });
}

/// KHANDAQ (task 26, 08.12.2026): the operation of a file of ours into the queue, the asks that came before it handed
/// to it in their order: they are first in its list, and an ask that comes after joins the end, so the chunks go in
/// the order they were asked (the operation sends its list in order under its own lock). They are sent once out of
/// this lock: Tox is never called under it, as its thread may wait here inside a callback. A file the friend called
/// off meanwhile is never queued: its row says so, as a Cancel of theirs makes it say.
- (void)queueUploadOperation:(OCTFileUploadOperation *)operation ofMessage:(OCTMessageAbstract *)message
{
    NSMutableArray<NSArray<NSNumber *> *> *ends = [NSMutableArray new];
    BOOL cancelled;
    @synchronized(self.uploadsBeingQueued) {
        NSString *operationId = operation.operationId;
        NSArray<NSArray<NSNumber *> *> *held = self.uploadsBeingQueued[operationId];
        [self.uploadsBeingQueued removeObjectForKey:operationId];
        cancelled = [self.uploadsCancelledWhileQueued containsObject:operationId];
        [self.uploadsCancelledWhileQueued removeObject:operationId];
        if (! cancelled) {
            for (NSArray<NSNumber *> *ask in held) {
                if (ask[1].unsignedLongValue == 0) {
                    [ends addObject:ask];
                }
                else {
                    [operation holdChunkRequestWithPosition:ask[0].unsignedLongLongValue length:ask[1].unsignedLongValue];
                }
            }
            [self.queue addOperation:operation];
        }
    }
    if (cancelled) {
        OCTLogInfo(@"the friend called off a file of ours before its upload began: %@", message);
        [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeCanceled;
            file.pausedBy = OCTMessageFilePausedByUserCancel;
            file.transferredBytes = 0;
        }];
        return;
    }
    [operation sendHeldChunks];
    for (NSArray<NSNumber *> *ask in ends) {
        [operation chunkRequestWithPosition:ask[0].unsignedLongLongValue length:0];
    }
}

/// KHANDAQ (task 26, 08.12.2026): an offer of ours that ends before its operation is queued (no row for it): the
/// friend's asks are no longer held, and the file is called off, as an ask that finds no operation does.
- (void)dropHeldChunksOfFileNumber:(OCTToxFileNumber)fileNumber friendNumber:(OCTToxFriendNumber)friendNumber
{
    @synchronized(self.uploadsBeingQueued) {
        NSString *operationId = [OCTFileBaseOperation operationIdFromFileNumber:fileNumber friendNumber:friendNumber];
        [self.uploadsBeingQueued removeObjectForKey:operationId];
        [self.uploadsCancelledWhileQueued removeObject:operationId];
        [self.offersNotTaken removeObjectForKey:operationId];
    }
    [[self.dataSource managerGetTox] fileSendControlForFileNumber:fileNumber
                                                     friendNumber:friendNumber
                                                          control:OCTToxFileControlCancel
                                                            error:nil];
}

- (void)stampFileIdHexOnMessage:(OCTMessageAbstract *)message
                     fileNumber:(OCTToxFileNumber)fileNumber
                   friendNumber:(OCTToxFriendNumber)friendNumber
{
    if (! message.messageFile || fileNumber == (OCTToxFileNumber)kOCTToxFileNumberFailure) {
        return;
    }
    NSString *hex = [self fileIdHexForFileNumber:fileNumber friendNumber:friendNumber];
    if (! hex) {
        return;
    }
    [self updateMessageFile:message withBlock:^(OCTMessageFile *file) {
        file.fileIdHex = hex;
    }];
}

@end
