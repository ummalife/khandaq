// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNewMemberHistoryServer.h"
#import "OCTAutoDelete.h"
#import "OCTGroupFileRecordServer.h"
#import "OCTLogging.h"

#import <CommonCrypto/CommonDigest.h>
#import <ImageIO/ImageIO.h>

static const uint64_t kOCTNewMemberHistoryPreviewSourceMax = 64ull * 1024ull * 1024ull;
static const double kOCTNewMemberHistoryDirectBytesPerSecond = 512.0 * 1024.0;
static const double kOCTNewMemberHistoryRelayedBytesPerSecond = 64.0 * 1024.0;
static const NSInteger kOCTNewMemberHistorySendTries = 10;

/// KHANDAQ (GRP-28): how the records before a row of a session went.
typedef NS_ENUM(NSInteger, OCTNewMemberHistoryRecords) {
    OCTNewMemberHistoryRecordsSent,
    /// The new member left: nobody to tell.
    OCTNewMemberHistoryRecordsLeft,
    /// toxcore refused one ten times over (rule 23): the serve stops.
    OCTNewMemberHistoryRecordsRefused,
};

/// KHANDAQ (05.12.2026, #713): the profile's Realm lives on the main thread (OCTRealmManager opens it there), and a read of
/// it from the queues of the server threw "Realm accessed from incorrect thread" and ended the app at the first `02 60` a
/// new member sent. Whatever reaches the Realm (the store, rowsBlock, oldestFirstHandBlock, prepareBlock, packetsBlock)
/// runs on the main thread: at once when the server is there, else waited for from its queue. The main thread never waits
/// for the queues of the server, so this cannot deadlock.
static void OCTNewMemberHistoryOnProfileThread(dispatch_block_t block)
{
    if ([NSThread isMainThread]) {
        block();
    }
    else {
        dispatch_sync(dispatch_get_main_queue(), block);
    }
}

@implementation OCTNewMemberHistoryServeItem

- (instancetype)init
{
    self = [super init];
    if (self) {
        _messageId = @"";
        _authorKey = @"";
        _authorName = @"";
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryBattery

- (instancetype)init
{
    self = [super init];
    if (self) {
        _percent = 100;
    }
    return self;
}

@end

@interface OCTNewMemberHistoryServer ()
@property (nonatomic, strong, readonly) OCTNewMemberHistoryStore *store;
/// Answers go at once, also while a serve goes on: a new member waits 8 s for one (rule 17).
@property (nonatomic, strong, readonly) dispatch_queue_t answerQueue;
@property (nonatomic, strong, readonly) dispatch_queue_t serveQueue;
@property (atomic, assign, readwrite, getter=isServing) BOOL serving;
@end

@implementation OCTNewMemberHistoryServer

- (instancetype)initWithStore:(OCTNewMemberHistoryStore *)store
{
    self = [super init];
    if (self) {
        _store = store;
        _answerQueue = dispatch_queue_create("new-member-history-answer", DISPATCH_QUEUE_SERIAL);
        _serveQueue = dispatch_queue_create("new-member-history-serve", DISPATCH_QUEUE_SERIAL);
        _retryDelay = 1.0;
    }
    return self;
}

+ (BOOL)servesInThisBuild
{
    // KHANDAQ (#713, 5 December 2026): every build, in every configuration, since the checks with two clients. The one
    // place to stop serving again (handleRequest then answers nothing, as an older client does).
    return YES;
}

- (void)handleRequest:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    // A build that does not serve answers nothing, before anything else (servesInThisBuild).
    if (! [OCTNewMemberHistoryServer servesInThisBuild]) {
        return;
    }
    OCTNewMemberHistoryRequest *request = [OCTNewMemberHistory readRequest:data];
    if (! request) {
        return;
    }
    NSString *chatIdHex = self.chatIdForGroupNumberBlock ? self.chatIdForGroupNumberBlock(groupNumber).uppercaseString : nil;
    NSString *asker = self.peerKeyBlock ? self.peerKeyBlock(groupNumber, peerId).uppercaseString : nil;
    if (chatIdHex.length != 64 || asker.length != 64) {
        return;
    }
    // toxcore lets an observer send no custom packet: nothing to answer with (rule 15).
    if (self.selfIsObserverBlock && self.selfIsObserverBlock(groupNumber)) {
        return;
    }
    OCTNewMemberHistoryBattery *battery = (self.batteryBlock ? self.batteryBlock() : nil) ?: [OCTNewMemberHistoryBattery new];
    dispatch_async(self.answerQueue, ^{
        [self answer:request groupNumber:groupNumber chatIdHex:chatIdHex asker:asker battery:battery];
    });
}

- (void)answer:(OCTNewMemberHistoryRequest *)request
   groupNumber:(uint32_t)groupNumber
     chatIdHex:(NSString *)chatIdHex
         asker:(NSString *)asker
       battery:(OCTNewMemberHistoryBattery *)battery
{
    const NSTimeInterval nowTime = [self now];
    const uint64_t now = (uint64_t)MAX(0.0, nowTime);
    OCTNewMemberHistorySelection *selection = [OCTNewMemberHistory selectRows:@[] since:0 until:0 most:0 now:now];

    // What the profile says, read where its Realm lives (OCTNewMemberHistoryOnProfileThread).
    __block OCTNewMemberHistorySetting setting = OCTNewMemberHistorySettingUnknown;
    __block NSArray<OCTNewMemberHistoryRow *> *rows = nil;
    __block NSInteger lastHour = 0;
    __block NSInteger lastDay = 0;
    __block BOOL servedAskerToday = NO;
    const uint64_t low = MAX(request.since, now > kOCTNewMemberHistoryWindowSeconds ? now - kOCTNewMemberHistoryWindowSeconds : 0);
    OCTNewMemberHistoryOnProfileThread(^{
        setting = [self.store heldForChatId:chatIdHex];
        if (setting == OCTNewMemberHistorySettingVisible && self.rowsBlock) {
            rows = self.rowsBlock(groupNumber, low);
        }
        lastHour = [self.store servesInLastHourAt:nowTime];
        lastDay = [self.store servesInLastDayAt:nowTime];
        servedAskerToday = [self.store servedMember:asker inChatId:chatIdHex at:nowTime];
    });

    if (rows) {
        selection = [OCTNewMemberHistory selectRows:rows
                                              since:request.since
                                              until:request.until
                                               most:request.most
                                                now:now];
    }
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the files of its window, whatever their form.
    NSArray<OCTGroupFileRecordFile *> *recordFiles = [self recordFilesOfRows:rows request:request now:now];

    OCTNewMemberHistoryServerState *state = [OCTNewMemberHistoryServerState new];
    state.setting = setting;
    state.servingNow = self.serving;
    state.lastHour = lastHour;
    state.lastDay = lastDay;
    state.servedAskerToday = servedAskerToday;
    state.phone = YES;
    state.charging = battery.charging;
    state.battery = battery.percent;
    state.saver = battery.saver;
    state.rowsInWindow = (NSInteger)selection.send.count;
    OCTNewMemberHistoryVerdict verdict = [OCTNewMemberHistory verdictOfState:state];

    // One serve at a time on the device: taken here, before the answer says so.
    BOOL taken = NO;
    if (verdict == OCTNewMemberHistoryVerdictServing) {
        @synchronized(self) {
            taken = ! self.serving;
            if (taken) {
                self.serving = YES;
            }
        }
        if (! taken) {
            verdict = OCTNewMemberHistoryVerdictBusy;
        }
    }

    const BOOL serving = verdict == OCTNewMemberHistoryVerdictServing;
    NSData *answer = [OCTNewMemberHistory answerPacketWithSession:request.session
                                                          verdict:verdict
                                                        coverFrom:serving ? [self coverFromForChatId:chatIdHex groupNumber:groupNumber now:now] : 0
                                                             rows:serving ? (NSInteger)selection.send.count : 0
                                                            bytes:serving ? selection.bytes : 0];
    BOOL answered = [self send:answer chatIdHex:chatIdHex peerKey:asker];
    OCTLogInfo(@"new member history: asked by %@ in %@, verdict %ld, rows %lu, answered %d", [asker substringToIndex:8],
               [chatIdHex substringToIndex:8], (long)verdict, (unsigned long)(serving ? selection.send.count : 0), answered);

    if (! serving || ! answered) {
        if (taken) {
            self.serving = NO;
        }
        return;
    }

    OCTNewMemberHistoryOnProfileThread(^{
        [self.store recordServeOfMember:asker inChatId:chatIdHex at:nowTime];
    });
    dispatch_async(self.serveQueue, ^{
        @try {
            [self serve:selection
                records:recordFiles
                session:request.session
            groupNumber:groupNumber
              chatIdHex:chatIdHex
                  asker:asker];
        }
        @finally {
            self.serving = NO;
        }
    });
}

/// Rule 21: when this device joined the group, else its oldest first-hand row there, else now.
- (uint64_t)coverFromForChatId:(NSString *)chatIdHex groupNumber:(uint32_t)groupNumber now:(uint64_t)now
{
    __block uint64_t joined = 0;
    __block uint64_t oldest = 0;
    OCTNewMemberHistoryOnProfileThread(^{
        joined = [self.store joinedAtForChatId:chatIdHex];
        if (joined == 0 && self.oldestFirstHandBlock) {
            oldest = self.oldestFirstHandBlock(groupNumber);
        }
    });
    if (joined > 0) {
        return joined;
    }
    return oldest > 0 ? oldest : now;
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4; rule 9): the files of the rows of the window of a
 * session that a record may name, whatever their form, as Android's NewMemberHistory.mayGo takes them: first hand, not
 * private, not pending, within its time. Each in its row's place: its time, then where it stands among the rows given.
 */
- (NSArray<OCTGroupFileRecordFile *> *)recordFilesOfRows:(nullable NSArray<OCTNewMemberHistoryRow *> *)rows
                                                 request:(OCTNewMemberHistoryRequest *)request
                                                     now:(uint64_t)now
{
    const uint64_t low = MAX(request.since, now > kOCTNewMemberHistoryWindowSeconds ? now - kOCTNewMemberHistoryWindowSeconds : 0);
    const uint64_t high = request.until != 0 ? request.until : now + kOCTNewMemberHistoryClockSlackSeconds;
    NSMutableArray<OCTGroupFileRecordFile *> *files = [NSMutableArray array];

    for (NSUInteger i = 0; i < rows.count; i++) {
        OCTNewMemberHistoryRow *row = rows[i];
        OCTNewMemberHistoryServeItem *item = row.tag;
        item.order = i;
        OCTGroupFileRecordFile *file = item.recordFile;
        if (! file || ! row.firstHand || row.privateRow || row.deleted || row.pending || row.ts < low || row.ts >= high) {
            continue;
        }
        file.place = (double)row.ts;
        file.placeAfter = (double)i;
        [files addObject:file];
    }
    return files;
}

- (void)serve:(OCTNewMemberHistorySelection *)selection
      records:(NSArray<OCTGroupFileRecordFile *> *)recordFiles
      session:(uint32_t)session
  groupNumber:(uint32_t)groupNumber
    chatIdHex:(NSString *)chatIdHex
        asker:(NSString *)asker
{
    if (self.prepareBlock) {
        OCTNewMemberHistoryOnProfileThread(^{
            self.prepareBlock(groupNumber);
        });
    }
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4; rule 9): the records of the files of its window
    // it does not send whole, every tail withheld; no rows of the session, counted nowhere.
    __block OCTGroupFileRecordPlan *records = nil;
    if (self.recordsBlock && recordFiles.count > 0) {
        OCTNewMemberHistoryOnProfileThread(^{
            records = self.recordsBlock(groupNumber, asker, recordFiles);
        });
    }
    NSInteger sent = 0;
    NSInteger recordsSent = 0;
    uint64_t newest = 0;
    OCTNewMemberHistoryStatus status = OCTNewMemberHistoryStatusComplete;
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the wholes whose map this session sent, by their first parts.
    NSMutableSet<NSString *> *wholes = [NSMutableSet set];

    for (OCTNewMemberHistoryPick *pick in selection.send) {
        if (! [self present:chatIdHex peerKey:asker]) {
            OCTLogInfo(@"new member history: %@ left %@ during its serve", [asker substringToIndex:8], [chatIdHex substringToIndex:8]);
            // Nobody to tell.
            return;
        }
        OCTNewMemberHistoryServeItem *item = pick.row.tag;
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of the whole of a text before all that goes with
        // the first of its parts the session sends, the records due before it too, 50 to 100 ms after what went before
        // it; no row of the session, counted nowhere. Refused ten times over (rule 23), the serve stops, as for a row.
        if (item.wholeMap.length > 0 && item.wholeFirst.length > 0 && ! [wholes containsObject:item.wholeFirst]) {
            [wholes addObject:item.wholeFirst];
            [NSThread sleepForTimeInterval:(50 + arc4random_uniform(51)) / 1000.0];
            if (! [self send:item.wholeMap chatIdHex:chatIdHex peerKey:asker]) {
                status = OCTNewMemberHistoryStatusStopped;
                break;
            }
        }
        // KHANDAQ (GRP-28): first the records of the files before this row that go no other way, and a picture's own
        // right before its preview.
        NSMutableArray<OCTGroupFileRecordFile *> *due =
            [[records takeFilesBeforePlace:(double)pick.row.ts after:(double)item.order] mutableCopy];
        OCTGroupFileRecordFile *own = pick.form == OCTNewMemberHistoryFormPreview ? [records takeFileOfRow:item.messageId] : nil;
        if (own) {
            [due addObject:own];
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): of them, those that still go by the entries held now; and
        // whether a voice note or a preview still goes, which reaches the profile in no hop of its own, asked with them.
        const BOOL alone = pick.form == OCTNewMemberHistoryFormVoice || pick.form == OCTNewMemberHistoryFormPreview;
        BOOL goes = YES;
        NSArray<OCTGroupFileRecordFile *> *served = [self servedRecords:due item:alone ? item : nil goes:&goes groupNumber:groupNumber];
        const OCTNewMemberHistoryRecords before = [self sendRecords:served chatIdHex:chatIdHex asker:asker sent:&recordsSent];
        if (before == OCTNewMemberHistoryRecordsLeft) {
            OCTLogInfo(@"new member history: %@ left %@ during its serve", [asker substringToIndex:8], [chatIdHex substringToIndex:8]);
            return;
        }
        if (before == OCTNewMemberHistoryRecordsRefused) {
            status = OCTNewMemberHistoryStatusStopped;
            break;
        }
        // Kept out since the answer: nothing sent, nothing counted.
        if (! goes) {
            continue;
        }
        BOOL ok = NO;
        switch (pick.form) {
            case OCTNewMemberHistoryFormText:
            case OCTNewMemberHistoryFormWhole: {
                [self pace];
                __block NSArray<NSData *> *packets = @[];
                if (self.packetsBlock) {
                    // KHANDAQ (GRP-33, rule 37): the row is asked of again in the hop of its packets, before them.
                    OCTNewMemberHistoryOnProfileThread(^{
                        if (self.servesItemBlock && ! self.servesItemBlock(groupNumber, item)) {
                            return;
                        }
                        packets = self.packetsBlock(groupNumber, item);
                    });
                }
                if (packets.count == 0) {
                    // Gone since the answer, or it cannot go: nothing sent, nothing counted.
                    continue;
                }
                for (NSUInteger i = 0; i + 1 < packets.count; i++) {
                    [self send:packets[i] chatIdHex:chatIdHex peerKey:asker];
                }
                ok = [self send:packets.lastObject chatIdHex:chatIdHex peerKey:asker];
                break;
            }
            case OCTNewMemberHistoryFormVoice:
                ok = [self sendVoice:item session:session chatIdHex:chatIdHex asker:asker];
                break;
            case OCTNewMemberHistoryFormPreview:
                [self pace];
                ok = [self sendPreview:item session:session chatIdHex:chatIdHex asker:asker];
                break;
            default:
                continue;
        }
        if (ok) {
            sent++;
            newest = MAX(newest, pick.row.ts);
        }
        else if (pick.form == OCTNewMemberHistoryFormText || pick.form == OCTNewMemberHistoryFormWhole) {
            // toxcore refused it ten times over (rule 23): the serve stops.
            status = OCTNewMemberHistoryStatusStopped;
            break;
        }
    }
    // KHANDAQ (GRP-28): the records of the files newer than the last row that went; GRP-33: those that still go.
    if (status == OCTNewMemberHistoryStatusComplete) {
        const OCTNewMemberHistoryRecords after = [self sendRecords:[self servedRecords:[records takeFilesLeft]
                                                                                  item:nil
                                                                                  goes:NULL
                                                                           groupNumber:groupNumber]
                                                         chatIdHex:chatIdHex
                                                             asker:asker
                                                              sent:&recordsSent];
        if (after == OCTNewMemberHistoryRecordsLeft) {
            return;
        }
        if (after == OCTNewMemberHistoryRecordsRefused) {
            status = OCTNewMemberHistoryStatusStopped;
        }
    }
    [self send:[OCTNewMemberHistory endPacketWithSession:session status:status rows:sent newest:newest]
     chatIdHex:chatIdHex
       peerKey:asker];
    OCTLogInfo(@"new member history: served %@ in %@, rows %ld, records %ld, status %ld", [asker substringToIndex:8],
               [chatIdHex substringToIndex:8], (long)sent, (long)recordsSent, (long)status);
}

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): of the records of `files`, those that still go by the entries held
 * now (servedRecordsBlock); and into `goes`, whether the row of `item` still goes (servesItemBlock). Asked on the main
 * thread in one hop, only when there is something to ask; without the blocks everything goes.
 */
- (NSArray<OCTGroupFileRecordFile *> *)servedRecords:(nullable NSArray<OCTGroupFileRecordFile *> *)files
                                                item:(nullable OCTNewMemberHistoryServeItem *)item
                                                goes:(nullable BOOL *)goes
                                         groupNumber:(uint32_t)groupNumber
{
    NSArray<OCTGroupFileRecordFile *> *(^servedBlock)(uint32_t, NSArray<OCTGroupFileRecordFile *> *) = self.servedRecordsBlock;
    BOOL (^servesBlock)(uint32_t, OCTNewMemberHistoryServeItem *) = self.servesItemBlock;
    const BOOL asksRecords = servedBlock != nil && files.count > 0;
    const BOOL asksItem = servesBlock != nil && item != nil;
    __block NSArray<OCTGroupFileRecordFile *> *served = files ?: @[];
    __block BOOL itemGoes = YES;

    if (asksRecords || asksItem) {
        OCTNewMemberHistoryOnProfileThread(^{
            if (asksRecords) {
                served = servedBlock(groupNumber, served);
            }
            if (asksItem) {
                itemGoes = servesBlock(groupNumber, item);
            }
        });
    }
    if (goes) {
        *goes = itemGoes;
    }
    return served;
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records of `files`, each after its end (task
 * 31) as a row and 50 to 100 ms after it; a file that ended since the answer, or has 60 s or less left, gets none.
 */
- (OCTNewMemberHistoryRecords)sendRecords:(NSArray<OCTGroupFileRecordFile *> *)files
                                chatIdHex:(NSString *)chatIdHex
                                    asker:(NSString *)asker
                                     sent:(NSInteger *)sent
{
    for (OCTGroupFileRecordFile *file in files) {
        if (! [self present:chatIdHex peerKey:asker]) {
            return OCTNewMemberHistoryRecordsLeft;
        }
        if (! file.record || ! [OCTAutoDelete servesExpires:file.expiresMs nowMs:(int64_t)([self now] * 1000.0)]) {
            continue;
        }
        if (file.end) {
            [self send:file.end chatIdHex:chatIdHex peerKey:asker];
        }
        [NSThread sleepForTimeInterval:(50 + arc4random_uniform(51)) / 1000.0];
        if (! [self send:file.record chatIdHex:chatIdHex peerKey:asker]) {
            return OCTNewMemberHistoryRecordsRefused;
        }
        *sent += 1;
    }
    return OCTNewMemberHistoryRecordsSent;
}

/// A voice note whole, as `02 63` and its parts, at the pace of group files (rule 23).
- (BOOL)sendVoice:(OCTNewMemberHistoryServeItem *)item session:(uint32_t)session chatIdHex:(NSString *)chatIdHex asker:(NSString *)asker
{
    NSData *bytes = [self readFile:item.filePath most:kOCTNewMemberHistoryVoiceMax];
    NSData *msgId = [OCTNewMemberHistory dataOfHex:item.msgIdHex];
    if (bytes.length < 1 || msgId.length != 32 || item.authorKey.length != 64) {
        return NO;
    }
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(bytes.bytes, (CC_LONG)bytes.length, digest);
    OCTNewMemberHistoryVoice *voice = [[OCTNewMemberHistoryVoice alloc] initWithSession:session
                                                                                  msgId:msgId
                                                                                 author:item.authorKey
                                                                                     ts:item.ts
                                                                                   name:item.authorName
                                                                               filename:item.fileName ?: @""
                                                                                   size:(uint32_t)bytes.length
                                                                                 chunks:[OCTNewMemberHistory chunksOfSize:bytes.length]
                                                                                 sha256:[NSData dataWithBytes:digest length:sizeof(digest)]];
    if (! [self send:[OCTNewMemberHistory voicePacket:voice] chatIdHex:chatIdHex peerKey:asker]) {
        return NO;
    }
    NSInteger index = 0;
    for (NSUInteger at = 0; at < bytes.length; at += kOCTNewMemberHistoryChunkPayload, index++) {
        NSUInteger length = MIN(kOCTNewMemberHistoryChunkPayload, bytes.length - at);
        BOOL relayed = self.relayedBlock && self.relayedBlock(chatIdHex, asker);
        double rate = relayed ? kOCTNewMemberHistoryRelayedBytesPerSecond : kOCTNewMemberHistoryDirectBytesPerSecond;
        [NSThread sleepForTimeInterval:length / rate];
        NSData *part = [OCTNewMemberHistory partPacketWithSession:session msgId:msgId index:index bytes:bytes offset:at length:length];
        if (! [self send:part chatIdHex:chatIdHex peerKey:asker]) {
            return NO;
        }
    }
    return YES;
}

/// A picture as a JPEG of at most 320 px on its longest side and 36,701 bytes (rule 9).
- (BOOL)sendPreview:(OCTNewMemberHistoryServeItem *)item session:(uint32_t)session chatIdHex:(NSString *)chatIdHex asker:(NSString *)asker
{
    NSInteger width = 0;
    NSInteger height = 0;
    NSData *jpeg = item.fileSize <= kOCTNewMemberHistoryPreviewSourceMax
        ? [OCTNewMemberHistoryServer previewJPEGOfFileAtPath:item.filePath width:&width height:&height]
        : nil;
    NSData *msgId = [OCTNewMemberHistory dataOfHex:item.msgIdHex];
    if (! jpeg || msgId.length != 32 || item.authorKey.length != 64) {
        return NO;
    }
    OCTNewMemberHistoryPreview *preview = [[OCTNewMemberHistoryPreview alloc] initWithSession:session
                                                                                        msgId:msgId
                                                                                       author:item.authorKey
                                                                                           ts:item.ts
                                                                                         name:item.authorName
                                                                                     filename:item.fileName ?: @""
                                                                                         size:item.fileSize
                                                                                        width:width
                                                                                       height:height
                                                                                         jpeg:jpeg];
    return [self send:[OCTNewMemberHistory previewPacket:preview] chatIdHex:chatIdHex peerKey:asker];
}

+ (NSData *)previewJPEGOfFileAtPath:(NSString *)path width:(NSInteger *)width height:(NSInteger *)height
{
    if (path.length == 0) {
        return nil;
    }
    NSDictionary<NSFileAttributeKey, id> *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
    if (! attributes || attributes.fileSize > kOCTNewMemberHistoryPreviewSourceMax) {
        return nil;
    }
    CGImageSourceRef source = CGImageSourceCreateWithURL((__bridge CFURLRef)[NSURL fileURLWithPath:path], NULL);
    if (! source) {
        return nil;
    }
    NSDictionary *options = @{
        (__bridge NSString *)kCGImageSourceCreateThumbnailFromImageAlways: @YES,
        (__bridge NSString *)kCGImageSourceCreateThumbnailWithTransform: @YES,
        (__bridge NSString *)kCGImageSourceShouldCacheImmediately: @YES,
        (__bridge NSString *)kCGImageSourceThumbnailMaxPixelSize: @(kOCTNewMemberHistoryPreviewSideMax),
    };
    CGImageRef image = CGImageSourceGetCount(source) > 0
        ? CGImageSourceCreateThumbnailAtIndex(source, 0, (__bridge CFDictionaryRef)options)
        : NULL;
    CFRelease(source);
    if (! image) {
        return nil;
    }
    const size_t imageWidth = CGImageGetWidth(image);
    const size_t imageHeight = CGImageGetHeight(image);
    NSData *result = nil;
    if (imageWidth >= 1 && imageHeight >= 1
        && imageWidth <= (size_t)kOCTNewMemberHistoryPreviewSideMax && imageHeight <= (size_t)kOCTNewMemberHistoryPreviewSideMax) {
        for (NSNumber *quality in @[@0.75, @0.6, @0.45, @0.3]) {
            NSMutableData *jpeg = [NSMutableData data];
            CGImageDestinationRef destination = CGImageDestinationCreateWithData((__bridge CFMutableDataRef)jpeg, CFSTR("public.jpeg"), 1, NULL);
            if (! destination) {
                break;
            }
            NSDictionary *properties = @{(__bridge NSString *)kCGImageDestinationLossyCompressionQuality: quality};
            CGImageDestinationAddImage(destination, image, (__bridge CFDictionaryRef)properties);
            BOOL finished = CGImageDestinationFinalize(destination);
            CFRelease(destination);
            const uint8_t *bytes = jpeg.bytes;
            if (finished && jpeg.length >= 3 && jpeg.length <= kOCTNewMemberHistoryPreviewMax
                && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF) {
                result = jpeg;
                break;
            }
        }
    }
    CGImageRelease(image);
    if (result) {
        if (width) {
            *width = (NSInteger)imageWidth;
        }
        if (height) {
            *height = (NSInteger)imageHeight;
        }
    }
    return result;
}

#pragma mark - Helpers

/// The bytes of a file, at most `most`; nil for none, an empty one or a larger one.
- (nullable NSData *)readFile:(nullable NSString *)path most:(uint64_t)most
{
    if (path.length == 0) {
        return nil;
    }
    NSDictionary<NSFileAttributeKey, id> *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
    if (! attributes || attributes.fileSize < 1 || attributes.fileSize > most) {
        return nil;
    }
    NSData *data = [NSData dataWithContentsOfFile:path options:NSDataReadingMappedIfSafe error:nil];
    return data.length >= 1 && data.length <= most ? data : nil;
}

/// A private lossless packet to the member, tried again while toxcore refuses it, ten times at most (rule 23).
- (BOOL)send:(NSData *)packet chatIdHex:(NSString *)chatIdHex peerKey:(NSString *)peerKey
{
    for (NSInteger attempt = 0; attempt < kOCTNewMemberHistorySendTries; attempt++) {
        if (! [self present:chatIdHex peerKey:peerKey]) {
            return NO;
        }
        if (self.sendBlock && self.sendBlock(chatIdHex, peerKey, packet)) {
            return YES;
        }
        [NSThread sleepForTimeInterval:self.retryDelay];
    }
    return NO;
}

- (BOOL)present:(NSString *)chatIdHex peerKey:(NSString *)peerKey
{
    return ! self.presentBlock || self.presentBlock(chatIdHex, peerKey);
}

/// A text or a preview every 100 + random(0..100) ms (rule 23).
- (void)pace
{
    [NSThread sleepForTimeInterval:(100 + arc4random_uniform(101)) / 1000.0];
}

- (NSTimeInterval)now
{
    return self.clockBlock ? self.clockBlock() : [[NSDate date] timeIntervalSince1970];
}

@end
