// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTTox+Private.h"
#import "OCTToxOptions+Private.h"
#import "OCTToxReturnWatch.h"
#import "OCTLogging.h"
#import "OCTSeenReceipt.h"
#import "OCTFileReplyPacket.h"
#import "OCTFileReoffer.h"
#import "OCTAutoDelete.h"
#import "OCTContactIdPacket.h"
#import "OCTOnlineSeen.h"
#import "OCTGroupContactExchange.h"
#import "OCTGroupModeration.h"
#import "OCTPushPreview.h"
#import "OCTPushRoutes.h"
#import "OCTMessageChunks.h"
#import "OCTEditSlices.h"
#import "OCTFriendKeepalive.h"
#import "OCTToxDeviceClock.h"

#import <toxcore/tox_private.h>
#import <objc/runtime.h>
#import <os/lock.h>
#import <stdatomic.h>
#import <time.h>

void (*_tox_self_get_public_key)(const Tox *tox, uint8_t *public_key);
uint32_t (*_tox_file_send)(Tox *tox, uint32_t friend_number, uint32_t kind, uint64_t file_size, const uint8_t *file_id,
                           const uint8_t *filename, size_t filename_length, Tox_Err_File_Send *error);
// KHANDAQ (24.12.2026): toxcore's count of the peers of a group and its copy of their numbers, for the two lists of
// them (groupPeersForGroupNumber:error:, groupPeerIdsForGroupNumber:error:). setupCFunctions sets them; a test stands
// in for toxcore here and puts them back when it ends (OCTToxGroupPeerListTests).
uint32_t (*_tox_group_peer_count)(const Tox *tox, uint32_t group_number, Tox_Err_Group_Peer_Query *error);
void (*_tox_group_get_peerlist)(const Tox *tox, uint32_t group_number, uint32_t *peerlist,
                                Tox_Err_Group_Peer_Query *error);
// KHANDAQ (task 48, 24.12.2026): toxcore's size and copy of each value that tox_iterate writes and a caller reads (a
// friend's name and status message; a group's topic, name and password; our name in a group), and our three writers
// of such a value (our name in a group, the topic, the password). Each value is read, and each of ours written, in one
// block of the tox queue. setupCFunctions sets them; a test stands in for toxcore here and puts them back when it ends
// (OCTToxReadsOneBlockTests).
size_t (*_tox_friend_get_name_size)(const Tox *tox, uint32_t friend_number, Tox_Err_Friend_Query *error);
bool (*_tox_friend_get_name)(const Tox *tox, uint32_t friend_number, uint8_t *name, Tox_Err_Friend_Query *error);
size_t (*_tox_friend_get_status_message_size)(const Tox *tox, uint32_t friend_number, Tox_Err_Friend_Query *error);
bool (*_tox_friend_get_status_message)(const Tox *tox, uint32_t friend_number, uint8_t *status_message,
                                       Tox_Err_Friend_Query *error);
size_t (*_tox_group_get_topic_size)(const Tox *tox, uint32_t group_number, Tox_Err_Group_State_Queries *error);
bool (*_tox_group_get_topic)(const Tox *tox, uint32_t group_number, uint8_t *topic, Tox_Err_Group_State_Queries *error);
size_t (*_tox_group_get_name_size)(const Tox *tox, uint32_t group_number, Tox_Err_Group_State_Queries *error);
bool (*_tox_group_get_name)(const Tox *tox, uint32_t group_number, uint8_t *group_name,
                            Tox_Err_Group_State_Queries *error);
size_t (*_tox_group_get_password_size)(const Tox *tox, uint32_t group_number, Tox_Err_Group_State_Queries *error);
bool (*_tox_group_get_password)(const Tox *tox, uint32_t group_number, uint8_t *password,
                                Tox_Err_Group_State_Queries *error);
size_t (*_tox_group_self_get_name_size)(const Tox *tox, uint32_t group_number, Tox_Err_Group_Self_Query *error);
bool (*_tox_group_self_get_name)(const Tox *tox, uint32_t group_number, uint8_t *name, Tox_Err_Group_Self_Query *error);
bool (*_tox_group_self_set_name)(const Tox *tox, uint32_t group_number, const uint8_t *name, size_t length,
                                 Tox_Err_Group_Self_Name_Set *error);
bool (*_tox_group_set_topic)(const Tox *tox, uint32_t group_number, const uint8_t *topic, size_t length,
                             Tox_Err_Group_Topic_Set *error);
bool (*_tox_group_founder_set_password)(const Tox *tox, uint32_t group_number, const uint8_t *password, size_t length,
                                        Tox_Err_Group_Founder_Set_Password *error);

uint8_t *hex_to_bin(const char *hex_string_buffer, size_t hex_string_len);

/**
 * KHANDAQ (0.2.57, SPEC-community risk 3): the bytes toxcore takes for the name of a file offered to a friend: its
 * UTF-8, at most TOX_MAX_FILENAME_LENGTH bytes. A longer name keeps its extension and loses the end of the rest,
 * on a whole character. The name field of a group file is as long, so its packets take these bytes too.
 */
NSData *OCTToxFileNameBytes(NSString *fileName)
{
    if (fileName.length == 0) {
        return nil;
    }

    NSData *bytes = [fileName dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:YES];

    if (bytes.length <= TOX_MAX_FILENAME_LENGTH) {
        return bytes;
    }

    NSString *extension = fileName.pathExtension;
    NSString *suffix = extension.length ? [@"." stringByAppendingString:extension] : @"";
    NSUInteger suffixBytes = [suffix dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:YES].length;

    // An "extension" this long is only the end of the name.
    if (! [fileName hasSuffix:suffix] || suffixBytes > TOX_MAX_FILENAME_LENGTH / 4) {
        suffix = @"";
        suffixBytes = 0;
    }

    NSString *stem = [fileName substringToIndex:fileName.length - suffix.length];
    NSUInteger budget = TOX_MAX_FILENAME_LENGTH - suffixBytes;
    __block NSUInteger used = 0;
    __block NSUInteger end = 0;

    [stem enumerateSubstringsInRange:NSMakeRange(0, stem.length)
                             options:NSStringEnumerationByComposedCharacterSequences
                          usingBlock:^(NSString *character, NSRange range, NSRange enclosingRange, BOOL *stop) {
        NSUInteger size = [character dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:YES].length;

        if (used + size > budget) {
            *stop = YES;
            return;
        }

        used += size;
        end = NSMaxRange(range);
    }];

    return [[[stem substringToIndex:end] stringByAppendingString:suffix] dataUsingEncoding:NSUTF8StringEncoding
                                                                         allowLossyConversion:YES];
}

/**
 * KHANDAQ (names, docs/NAMES.md §5.1): bytes a peer chose (a name, a status), as text. Valid UTF-8 as it is, NUL
 * included; each invalid or cut sequence (its maximal subpart, as Unicode and every other client replace it) becomes
 * U+FFFD, which the cleaning of a name drops. NSString's own decoding refuses the whole string instead: the name came
 * as nil or "__".
 */
NSString *OCTToxStringFromUTF8BytesLossy(const uint8_t *bytes, size_t length)
{
    if (! bytes || length == 0) {
        return @"";
    }

    NSString *string = [[NSString alloc] initWithBytes:bytes length:length encoding:NSUTF8StringEncoding];

    if (string) {
        return string;
    }

    NSMutableData *units = [NSMutableData dataWithCapacity:length * sizeof(unichar)];
    const unichar replacement = 0xFFFD;
    size_t i = 0;

    while (i < length) {
        uint8_t lead = bytes[i];
        uint32_t codePoint;
        size_t needed;

        if (lead < 0x80) {
            codePoint = lead;
            needed = 0;
        }
        else if (lead >= 0xC2 && lead <= 0xDF) {
            codePoint = lead & 0x1F;
            needed = 1;
        }
        else if (lead >= 0xE0 && lead <= 0xEF) {
            codePoint = lead & 0x0F;
            needed = 2;
        }
        else if (lead >= 0xF0 && lead <= 0xF4) {
            codePoint = lead & 0x07;
            needed = 3;
        }
        else {
            [units appendBytes:&replacement length:sizeof(unichar)];
            i++;
            continue;
        }

        size_t taken = 1;
        BOOL complete = YES;

        while (taken <= needed) {
            if (i + taken >= length) {
                complete = NO;
                break;
            }
            uint8_t next = bytes[i + taken];
            uint8_t low = 0x80;
            uint8_t high = 0xBF;

            if (taken == 1) {
                // No overlong forms, no surrogates, nothing past U+10FFFF.
                if (lead == 0xE0) {
                    low = 0xA0;
                }
                else if (lead == 0xED) {
                    high = 0x9F;
                }
                else if (lead == 0xF0) {
                    low = 0x90;
                }
                else if (lead == 0xF4) {
                    high = 0x8F;
                }
            }
            if (next < low || next > high) {
                complete = NO;
                break;
            }
            codePoint = (codePoint << 6) | (next & 0x3F);
            taken++;
        }

        if (! complete) {
            [units appendBytes:&replacement length:sizeof(unichar)];
            i += taken;
            continue;
        }

        if (codePoint >= 0x10000) {
            unichar pair[2] = {
                (unichar)(0xD800 + ((codePoint - 0x10000) >> 10)),
                (unichar)(0xDC00 + ((codePoint - 0x10000) & 0x3FF)),
            };
            [units appendBytes:pair length:sizeof(pair)];
        }
        else {
            unichar unit = (unichar)codePoint;
            [units appendBytes:&unit length:sizeof(unichar)];
        }
        i += needed + 1;
    }

    return [[NSString alloc] initWithCharacters:units.bytes length:units.length / sizeof(unichar)];
}

const uint32_t kOCTToxIdleIterationIntervalMs = 200;

uint32_t OCTToxIterationIntervalMs(uint32_t coreIntervalMs, BOOL idleAllowed, BOOL eventHolds)
{
    if (! idleAllowed || eventHolds) {
        return coreIntervalMs;
    }

    return MAX(coreIntervalMs, kOCTToxIdleIterationIntervalMs);
}

uint64_t OCTToxTimerLeewayNs(uint64_t intervalNs)
{
    return intervalNs / 5;
}

const uint32_t kOCTToxEventHoldMs = 30000;

BOOL OCTToxEventHolds(uint64_t eventAtNs, uint64_t nowNs)
{
    if (eventAtNs == 0) {
        return NO;
    }
    if (nowNs < eventAtNs) {
        return YES;
    }
    return (nowNs - eventAtNs) < (uint64_t)kOCTToxEventHoldMs * NSEC_PER_MSEC;
}

/// KHANDAQ (PWR-01): the clock of the events that hold toxcore's pace (OCTToxEventHolds), in ns.
static uint64_t OCTToxEventClockNs(void)
{
    return clock_gettime_nsec_np(CLOCK_MONOTONIC);
}

/// KHANDAQ (RU wave 1): a gap this long between two runs of tox_iterate is a pause. The loop runs every 50 ms or sooner
/// (tox_iteration_interval), so only the app suspended or the device asleep holds it up this long.
static const NSTimeInterval kOCTToxIteratePause = 1.0;

/// KHANDAQ (wave 2, C2): the most relays toxcore's report of its relays lists (max_relay_to_print of
/// print_all_tcp_relays, which tox.h sizes at 60301 bytes); a drop has room for the keys of as many, 32 KB.
static const uint32_t kOCTToxReportedRelaysMax = 1000;

/**
 * KHANDAQ (RU wave 1): when tox_iterate runs, and its last pause, for OCTTox iterateTimes. On the tox queue only.
 */
@interface OCTToxIterateClock : NSObject

/// tox_iterate runs now: `clock` in seconds on a clock that counts the device's sleep, `uptime` on one that stops while
/// the device sleeps.
- (void)iterateAt:(NSTimeInterval)clock uptime:(NSTimeInterval)uptime;

/// How tox_iterate has run, at `clock`.
- (OCTToxIterateTimes)timesAt:(NSTimeInterval)clock;

@end

@implementation OCTToxIterateClock {
    BOOL _ran;
    NSTimeInterval _lastClock;
    NSTimeInterval _lastUptime;
    NSTimeInterval _pause;
    NSTimeInterval _pauseOnUptime;
    NSTimeInterval _pauseEnd;
}

- (void)iterateAt:(NSTimeInterval)clock uptime:(NSTimeInterval)uptime
{
    if (_ran && ((clock - _lastClock) >= kOCTToxIteratePause)) {
        _pause = clock - _lastClock;
        _pauseOnUptime = MAX(0.0, uptime - _lastUptime);
        _pauseEnd = clock;
    }

    _ran = YES;
    _lastClock = clock;
    _lastUptime = uptime;
}

- (OCTToxIterateTimes)timesAt:(NSTimeInterval)clock
{
    OCTToxIterateTimes times = { .sinceLast = -1.0 };

    if (_ran) {
        times.sinceLast = MAX(0.0, clock - _lastClock);
    }

    if (_pause > 0) {
        times.lastPause = _pause;
        times.lastPauseAwake = _pauseOnUptime;
        times.sinceLastPause = MAX(0.0, clock - _pauseEnd);
    }

    return times;
}

@end

/// Seconds on a clock that counts the device's sleep.
static NSTimeInterval OCTToxSleepCountingClock(void)
{
    return (NSTimeInterval)clock_gettime_nsec_np(CLOCK_MONOTONIC) / (NSTimeInterval)NSEC_PER_SEC;
}

/// Seconds on a clock that stops while the device sleeps (CLOCK_UPTIME_RAW): of a pause of the loop, the time the
/// device was awake.
static NSTimeInterval OCTToxUptimeClock(void)
{
    return (NSTimeInterval)clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / (NSTimeInterval)NSEC_PER_SEC;
}

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): toxcore's clock in milliseconds (Tox_System
/// mono_time_callback): OCTToxCoreTimeMs of the device clocks of the OCTTox whose Tox it is. On any thread toxcore
/// reads its time on.
static uint64_t OCTToxMonoTimeMs(void *userData)
{
    return OCTToxCoreTimeMs((__bridge id<OCTToxDeviceClock>)userData);
}

/// KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): the keepalives go over the friends once a second at most, or at once
/// after a link came up.
static const int64_t kOCTToxKeepalivePassMs = 1000;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2, 4.3 and 6.2): what the receive path of a tox keeps of long texts: what the
 * keepalive of each friend said, the texts being put together from their chunks (182) and the edits of version 2 being
 * put together from their slices (186). Kept with the object the callbacks are handed (OCTToxLongTextsOf), so that a
 * test's stand-in for OCTTox has its own.
 */
@interface OCTToxLongTexts : NSObject

@property (strong, nonatomic, readonly) OCTFriendKeepalive *keepalive;
@property (strong, nonatomic, readonly) OCTMessageChunkAssembler *chunks;
@property (strong, nonatomic, readonly) OCTEditSliceAssembler *edits;
/// A link came up since the keepalives last went over the friends: they go again at once. The tox queue only.
@property (assign, nonatomic) BOOL linkCameUp;
/// When the keepalives last went over the friends (OCTFriendKeepalive nowMs). The tox queue only.
@property (assign, nonatomic) int64_t lastPassMs;

@end

@implementation OCTToxLongTexts

- (instancetype)init
{
    self = [super init];
    if (self) {
        _keepalive = [OCTFriendKeepalive new];
        _chunks = [OCTMessageChunkAssembler new];
        _edits = [OCTEditSliceAssembler new];
        _lastPassMs = INT64_MIN / 2;
    }
    return self;
}

@end

static char kOCTToxLongTextsKey;

/// What `tox`, the object the callbacks are handed, keeps of long texts; made the first time it is asked for.
static OCTToxLongTexts *OCTToxLongTextsOf(id tox)
{
    if (tox == nil) {
        return nil;
    }
    static os_unfair_lock lock = OS_UNFAIR_LOCK_INIT;
    os_unfair_lock_lock(&lock);
    OCTToxLongTexts *longTexts = objc_getAssociatedObject(tox, &kOCTToxLongTextsKey);
    if (! longTexts) {
        longTexts = [OCTToxLongTexts new];
        objc_setAssociatedObject(tox, &kOCTToxLongTextsKey, longTexts, OBJC_ASSOCIATION_RETAIN_NONATOMIC);
    }
    os_unfair_lock_unlock(&lock);
    return longTexts;
}

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): where the watch of the friends after a return
/// stands.
typedef NS_ENUM(NSInteger, OCTToxAfterReturnPhase) {
    /// No watch: nothing counts.
    OCTToxAfterReturnPhaseNone,
    /// Watched, and no tox_iterate began since: one that runs began before the return. Only a drop counts.
    OCTToxAfterReturnPhaseWatched,
    /// The first tox_iterate that began after the watch runs: what it takes waited in the sockets through the time
    /// away. Only a drop counts.
    OCTToxAfterReturnPhaseFirstIterate,
    /// That tox_iterate ended: a packet counts too.
    OCTToxAfterReturnPhaseCounting,
};

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): how long after the first tox_iterate of a watch
/// toxcore's alive packets of the friends are watched, on toxcore's clock: its time for a quiet link
/// (FRIEND_CONNECTION_TIMEOUT), past which the app waits for nobody.
static const uint64_t kOCTToxAliveWatchMs = 32000;

/// KHANDAQ (rule 69): a friend whose alive packets are watched, and how many of them came before.
typedef struct {
    uint32_t friendNumber;
    uint32_t aliveReceived;
} OCTToxAliveMark;

static void OCTToxNoteFriendAfterReturn(id tox, uint32_t friendNumber, BOOL dropped);

NSString *const kOCTToxFriendAfterReturnNotification = @"OCTToxFriendAfterReturnNotification";
NSString *const kOCTToxAfterReturnFriendNumberKey = @"friendNumber";
NSString *const kOCTToxAfterReturnDroppedKey = @"dropped";
NSString *const kOCTToxAfterReturnWatchKey = @"watch";

@interface OCTTox () {
    /// KHANDAQ (13.12.2026): our own connection status as the core last reported it (connectionStatusCallback, on the
    /// tox queue inside tox_iterate). Read from any thread without the core's lock.
    atomic_int _selfConnectionStatus;
    /// KHANDAQ (task 10, power P5): idleIterationAllowed, and when the core last reported an event (OCTToxEventClockNs,
    /// 0 before the first), which holds toxcore's pace kOCTToxEventHoldMs (PWR-01).
    atomic_bool _idleIterationFlag;
    _Atomic uint64_t _coreEventAtNs;
    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 19): forgetTCPRelayStalls was called since the last
    /// tox_iterate; the forget is made once more right after the next one (forgetTCPRelayStallsAgainIfDue).
    atomic_bool _stallsForgetAgainDue;
    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): the watch of the friends after a return, under
    /// _afterReturnLock: the number of the last one (watchFriendsAfterReturn; 0 while there was none), its phase
    /// (friendsWatchIterateBegins, friendsWatchIterated), the friends a packet of whom counted since, and those whose
    /// link toxcore dropped since.
    os_unfair_lock _afterReturnLock;
    NSUInteger _afterReturnWatch;
    OCTToxAfterReturnPhase _afterReturnPhase;
    NSMutableIndexSet *_heardAfterReturn;
    NSMutableIndexSet *_droppedAfterReturn;
    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): toxcore's alive packets of the friends, on the
    /// tox queue only: as the first tox_iterate of the watch ended, each friend and how many had come
    /// (OCTToxAliveMark), each kept until its count moves, until kOCTToxAliveWatchMs on toxcore's clock went by
    /// (_aliveWatchEndMs) or until the first tox_iterate of the next watch ends.
    NSMutableData *_aliveMarks;
    uint64_t _aliveWatchEndMs;
    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 70): when the last pass of the loop began, on toxcore's
    /// clock (OCTToxCoreTimeMs); 0 before the first. The tox queue only.
    uint64_t _lastPassCoreMs;
}

@property (assign, nonatomic) Tox *tox;

@property (strong, nonatomic) dispatch_source_t timer;
@property (strong, nonatomic) dispatch_queue_t toxQueue;
@property (assign, nonatomic) uint64_t previousIterate;
/// KHANDAQ (RU wave 1): when tox_iterate ran, for iterateTimes. On the tox queue only.
@property (strong, nonatomic) OCTToxIterateClock *iterateClock;
/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): the device clocks toxcore runs on
/// (OCTToxCoreTimeMs), kept as long as the Tox, whose clock reads them.
@property (strong, nonatomic) id<OCTToxDeviceClock> deviceClock;

- (void)noteSelfConnectionStatus:(TOX_CONNECTION)status;
- (void)noteCoreEvent;
- (void)noteCoreEventAtNs:(uint64_t)atNs;
- (NSUInteger)noteFriendAfterReturn:(OCTToxFriendNumber)friendNumber dropped:(BOOL)dropped;

@end

@implementation OCTTox

static long long last_check_time = 0;
static void * const kOCTToxQueueSpecificKey = (void *)&kOCTToxQueueSpecificKey;
static dispatch_queue_t sOCTFileTransferQueue;
static dispatch_once_t sOCTFileTransferQueueOnceToken;
// KHANDAQ (#H4): shorten the offline re-seed cadence (was 5s/15s) so the reliable relays are re-added
// ~8-11s after launch instead of ~20s — cuts the dead window before first-connect after an update.
static long long OFFLINE_REBOOTSTRAP_GRACE_MS = (3 * 1000);
static long long OFFLINE_REBOOTSTRAP_INTERVAL_MS = (8 * 1000);
// KHANDAQ (RU wave 1, docs/NETWORK.md rule 4): the interval with ±30 % jitter, drawn again after each look.
static long long offline_rebootstrap_interval_ms = (8 * 1000);

static long long jittered_offline_rebootstrap_interval_ms(void)
{
    const double unit = (double)arc4random_uniform(1001) / 1000.0;

    return (long long)((double)OFFLINE_REBOOTSTRAP_INTERVAL_MS * (0.7 + 0.6 * unit));
}

#pragma mark -  Class methods

+ (NSString *)version
{
    return [NSString stringWithFormat:@"%lu.%lu.%lu",
            (unsigned long)[self versionMajor], (unsigned long)[self versionMinor], (unsigned long)[self versionPatch]];
}

+ (NSUInteger)versionMajor
{
    return tox_version_major();
}

+ (NSUInteger)versionMinor
{
    return tox_version_minor();
}

+ (NSUInteger)versionPatch
{
    return tox_version_patch();
}

#pragma mark -  Lifecycle

- (instancetype)initWithOptions:(OCTToxOptions *)options savedData:(NSData *)data error:(NSError **)error
{
    NSParameterAssert(options);

    self = [super init];

    atomic_init(&_selfConnectionStatus, (int)TOX_CONNECTION_NONE);
    atomic_init(&_stallsForgetAgainDue, false);
    _afterReturnLock = OS_UNFAIR_LOCK_INIT;
    _heardAfterReturn = [NSMutableIndexSet new];
    _droppedAfterReturn = [NSMutableIndexSet new];

    OCTLogVerbose(@"OCTTox: loading with options %@", options);

    if (data) {
        OCTLogVerbose(@"loading from data of length %lu", (unsigned long)data.length);
        tox_options_set_savedata_type(options.options, TOX_SAVEDATA_TYPE_TOX_SAVE);
        tox_options_set_savedata_data(options.options, data.bytes, data.length);
    }
    else {
        tox_options_set_savedata_type(options.options, TOX_SAVEDATA_TYPE_NONE);
    }

    tox_options_set_log_callback(options.options, logCallback);

    // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): toxcore reads its time from us, through its
    // operating system, whose random numbers and network stay its own. tox_new copies what it needs of the system and
    // keeps the callback and the clocks, not the system, so the options let go of it right after.
    _deviceClock = options.deviceClock ?: [OCTToxSystemDeviceClock shared];
    Tox_System toxSystem = tox_default_system();
    toxSystem.mono_time_callback = OCTToxMonoTimeMs;
    toxSystem.mono_time_user_data = (__bridge void *)_deviceClock;
    tox_options_set_operating_system(options.options, &toxSystem);

    TOX_ERR_NEW cError;

    _tox = tox_new(options.options, &cError);

    tox_options_set_operating_system(options.options, NULL);

    [self fillError:error withCErrorInit:cError];

    if (! _tox) {
        return nil;
    }

    _iterateClock = [OCTToxIterateClock new];

    [self setupCFunctions];
    [self setupCallbacks];

    return self;
}

- (void)dealloc
{
    [self stop];

    if (self.tox) {
        tox_kill(self.tox);
    }

    OCTLogVerbose(@"dealloc called, tox killed");
}

- (NSData *)save
{
    OCTLogVerbose(@"saving...");

    __block NSData *data = nil;

    [self performSyncBlockOnToxQueue:^{
        size_t size = tox_get_savedata_size(self.tox);
        uint8_t *cData = malloc(size);

        tox_get_savedata(self.tox, cData);

        data = [NSData dataWithBytes:cData length:size];
        free(cData);
    }];

    OCTLogInfo(@"saved to data with length %lu", (unsigned long)data.length);

    return data;
}

- (void)start
{
    OCTLogVerbose(@"start method called");

    @synchronized(self) {
        if (self.timer) {
            OCTLogWarn(@"already started");
            return;
        }

        if (self.toxQueue == nil) {
            self.toxQueue = dispatch_queue_create("me.dvor.objcTox.OCTToxQueue", DISPATCH_QUEUE_SERIAL);
            dispatch_queue_set_specific(self.toxQueue, kOCTToxQueueSpecificKey, kOCTToxQueueSpecificKey, NULL);
        }
        // KHANDAQ (NET-02, docs/NETWORK.md rule 48): the queue is made, so that blocks run where they always do, but no
        // loop runs: not a packet leaves.
        if (self.networkHeld) {
            OCTLogInfo(@"network held: the loop of the core does not run");
            return;
        }
        self.timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, self.toxQueue);

        [self updateTimerIntervalIfNeeded];

        last_check_time = (long long)([[NSDate date] timeIntervalSince1970] * 1000.0);
        last_check_time = last_check_time + OFFLINE_REBOOTSTRAP_GRACE_MS;

        __weak OCTTox *weakSelf = self;
        dispatch_source_set_event_handler(self.timer, ^{
            OCTTox *strongSelf = weakSelf;
            if (! strongSelf) {
                return;
            }

            [strongSelf.iterateClock iterateAt:OCTToxSleepCountingClock() uptime:OCTToxUptimeClock()];
            [strongSelf dropQuietFriendLinksAfterAPause];
            [strongSelf friendsWatchIterateBegins];
            tox_iterate(strongSelf.tox, (__bridge void *)self);
            [strongSelf forgetTCPRelayStallsAgainIfDue];
            [strongSelf friendsWatchIterated];
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): from the loop that runs toxcore, and from nothing else.
            [strongSelf passKeepalives];

            long long current_time = (long long)([[NSDate date] timeIntervalSince1970] * 1000.0);

            if (current_time > (last_check_time + offline_rebootstrap_interval_ms)) {
                last_check_time = (long long)([[NSDate date] timeIntervalSince1970] * 1000.0);
                offline_rebootstrap_interval_ms = jittered_offline_rebootstrap_interval_ms();
                int cstatus = tox_self_get_connection_status(strongSelf.tox);

                OCTLogInfo(@"Tox checking online status: %d", cstatus);

                // KHANDAQ (RU wave 1): the handler bootstraps from the fast set of nodes.json, IP literals only. The
                // four host names bootstrapped here before cost a DNS lookup each on this queue, and one of them
                // had no TCP relay at all.
                void (^handler)(void) = strongSelf.offlineRebootstrapHandler;

                if ((cstatus == 0) && handler) {
                    OCTLogInfo(@"Tox offline for a long time, bootstrapping again ...");
                    handler();
                    OCTLogInfo(@"Tox offline for a long time, bootstrapping DONE");
                }
            }

            [strongSelf updateTimerIntervalIfNeeded];
        });

        dispatch_resume(self.timer);
    }

    OCTLogInfo(@"started");
}

- (void)stop
{
    OCTLogVerbose(@"stop method called");

    @synchronized(self) {
        if (! self.timer) {
            OCTLogWarn(@"tox isn't running, nothing to stop");
            return;
        }

        dispatch_source_cancel(self.timer);
        self.timer = nil;
        self.toxQueue = nil;
    }

    OCTLogInfo(@"stopped");
}

- (void)performBlockOnToxQueue:(void (^)(void))block
{
    if (! block) {
        return;
    }

    dispatch_queue_t queue = self.toxQueue;

    if (! queue) {
        block();
        return;
    }

    dispatch_async(queue, block);
}

- (void)performSyncBlockOnToxQueue:(void (^)(void))block
{
    if (! block) {
        return;
    }

    dispatch_queue_t queue = self.toxQueue;

    if (! queue) {
        block();
        return;
    }

    if (dispatch_get_specific(kOCTToxQueueSpecificKey)) {
        block();
        return;
    }

    dispatch_sync(queue, block);
}

- (void)iterateOnce
{
    if (self.networkHeld) {
        return;
    }
    [self performSyncBlockOnToxQueue:^{
        [self.iterateClock iterateAt:OCTToxSleepCountingClock() uptime:OCTToxUptimeClock()];
        [self dropQuietFriendLinksAfterAPause];
        [self friendsWatchIterateBegins];
        tox_iterate(self.tox, (__bridge void *)self);
        [self forgetTCPRelayStallsAgainIfDue];
        [self friendsWatchIterated];
    }];
}

/// KHANDAQ (task 50): what the keepalive of each friend said since their link came up, as this loop saw it.
- (OCTFriendKeepalive *)keepalive
{
    return OCTToxLongTextsOf(self).keepalive;
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): our keepalive, [185][0x01], to every friend whose link is up: as soon as it
 * comes up, then every kOCTFriendKeepaliveIntervalMs. Called by the timer of the loop, after its tox_iterate in the
 * same block, and by nothing else, so that it goes while toxcore runs and only then: in front, in the background while
 * iOS lets the app run, during a push wake. Asleep, the phone sends neither this nor toxcore's pings, and its friends
 * see its link go. Nothing goes while our own node is offline. The tox queue only.
 */
- (void)passKeepalives
{
    OCTToxLongTexts *longTexts = OCTToxLongTextsOf(self);
    const int64_t nowMs = [OCTFriendKeepalive nowMs];
    if (! longTexts.linkCameUp && nowMs - longTexts.lastPassMs < kOCTToxKeepalivePassMs) {
        return;
    }
    longTexts.linkCameUp = NO;
    longTexts.lastPassMs = nowMs;
    if (atomic_load_explicit(&_selfConnectionStatus, memory_order_acquire) == (int)TOX_CONNECTION_NONE) {
        return;
    }

    const size_t count = tox_self_get_friend_list_size(self.tox);
    uint32_t *numbers = (count > 0) ? calloc(count, sizeof(uint32_t)) : NULL;
    if (count > 0 && ! numbers) {
        return;
    }
    if (count > 0) {
        tox_self_get_friend_list(self.tox, numbers);
    }
    NSMutableArray<NSNumber *> *friendNumbers = [NSMutableArray arrayWithCapacity:count];
    NSMutableSet<NSNumber *> *linked = [NSMutableSet set];
    for (size_t i = 0; i < count; i++) {
        [friendNumbers addObject:@(numbers[i])];
        TOX_ERR_FRIEND_QUERY queryError;
        if (tox_friend_get_connection_status(self.tox, numbers[i], &queryError) != TOX_CONNECTION_NONE) {
            [linked addObject:@(numbers[i])];
        }
    }
    free(numbers);

    OCTFriendKeepaliveTick *tick = [longTexts.keepalive tickAtMs:nowMs friendNumbers:friendNumbers linked:linked];
    NSData *packet = [OCTFriendKeepalive packet];
    for (NSNumber *friendNumber in tick.sendTo) {
        TOX_ERR_FRIEND_CUSTOM_PACKET sendError;
        if (tox_friend_send_lossless_packet(self.tox, friendNumber.unsignedIntValue, packet.bytes, packet.length, &sendError)) {
            [longTexts.keepalive sentToFriendNumber:friendNumber.unsignedIntValue atMs:nowMs];
        }
    }
    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a link up for 10 s with no keepalive of the friend lets a whole text that
    // waited for one go in parts.
    for (NSNumber *friendNumber in tick.graceOver) {
        const OCTToxFriendNumber number = friendNumber.unsignedIntValue;
        dispatch_async(dispatch_get_main_queue(), ^{
            if ([self.delegate respondsToSelector:@selector(tox:friendKeepaliveGraceOverWithFriendNumber:)]) {
                [self.delegate tox:self friendKeepaliveGraceOverWithFriendNumber:number];
            }
        });
    }
}

- (void)resetOfflineRebootstrapTimer
{
    last_check_time = (long long)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

- (NSString *)connectedTCPRelaysReport
{
    // tox.h: the report needs at least 60301 bytes, all zero.
    const size_t length = 60301;
    char *report = calloc(length + 1, 1);

    if (! report) {
        return @"";
    }

    tox_get_all_tcp_relays(self.tox, report);
    NSString *result = [NSString stringWithUTF8String:report] ?: @"";
    free(report);

    return result;
}

- (OCTToxIterateTimes)iterateTimes
{
    return [self.iterateClock timesAt:OCTToxSleepCountingClock()];
}

- (NSArray<NSString *> *)dropStalledTCPRelays
{
    // KHANDAQ (wave 2, C2): room for the key of every relay toxcore's report can list (print_all_tcp_relays lists at
    // most kOCTToxReportedRelaysMax): toxcore drops them all, and only writes the keys it has room for.
    uint8_t *keys = malloc((size_t)kOCTToxReportedRelaysMax * TOX_PUBLIC_KEY_SIZE);

    if (! keys) {
        return @[];
    }

    const uint32_t dropped = [self dropStalledTCPRelaysIntoKeys:keys room:kOCTToxReportedRelaysMax];
    const uint32_t known = MIN(dropped, kOCTToxReportedRelaysMax);
    NSMutableArray<NSString *> *result = [NSMutableArray arrayWithCapacity:known];

    for (uint32_t i = 0; i < known; i++) {
        [result addObject:[OCTTox binToHexString:keys + (size_t)i * TOX_PUBLIC_KEY_SIZE length:TOX_PUBLIC_KEY_SIZE]];
    }
    free(keys);

    if (dropped > known) {
        OCTLogWarn(@"toxcore dropped %u relays that kept stalling, the keys of %u are known", dropped, known);
    }

    return [result copy];
}

- (uint32_t)dropStalledTCPRelaysIntoKeys:(uint8_t *)keys room:(uint32_t)room
{
    return tox_khandaq_drop_stalled_tcp_relays(self.tox, keys, room);
}

- (void)forgetTCPRelayStalls
{
    tox_khandaq_forget_tcp_relay_stalls(self.tox);
    atomic_store(&_stallsForgetAgainDue, true);
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 19): right after a tox_iterate, the forget once more if
 * forgetTCPRelayStalls was called since the one before. toxcore counts its 60 s from its own time, which moves only in
 * tox_iterate: a forget made after the loop stood still (iOS suspended the app, the device awake or asleep) but before
 * its first tox_iterate counted them from before the pause, and the stalls the pause brought counted all the same. Made
 * again, the forget counts from toxcore's time after the pause and forgets what that tox_iterate counted. The tox queue
 * only.
 */
- (void)forgetTCPRelayStallsAgainIfDue
{
    if (atomic_exchange(&_stallsForgetAgainDue, false)) {
        tox_khandaq_forget_tcp_relay_stalls(self.tox);
    }
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 70): right before a tox_iterate. After a pause of the loop,
 * kOCTToxIteratePause or more on toxcore's clock, which counts the device's sleep (rule 65), toxcore drops the link of
 * each friend that no alive packet of ours went to for its time for a quiet link (tox_khandaq_drop_quiet_friend_links):
 * the friend has dropped it on its side by then. It goes before the tox_iterate that takes what waited in the sockets
 * through the pause: an alive packet of the friend among it would hold the link up on our side for 32 s more, and the
 * friend's new handshakes would be turned away until then. The callbacks get this OCTTox, as in tox_iterate; the log
 * says how many links went, nothing of whose. The tox queue only.
 */
- (void)dropQuietFriendLinksAfterAPause
{
    const uint64_t nowMs = OCTToxCoreTimeMs(self.deviceClock);
    const uint64_t lastMs = _lastPassCoreMs;
    _lastPassCoreMs = nowMs;

    if (lastMs == 0 || nowMs < lastMs || (nowMs - lastMs) < (uint64_t)(kOCTToxIteratePause * 1000.0)) {
        return;
    }

    const uint32_t dropped = tox_khandaq_drop_quiet_friend_links(self.tox, (__bridge void *)self);
    OCTLogInfo(@"after a pause of the loop, links of friends dropped: %u", dropped);
}

- (NSUInteger)watchFriendsAfterReturn
{
    os_unfair_lock_lock(&_afterReturnLock);
    const NSUInteger watch = ++_afterReturnWatch;
    _afterReturnPhase = OCTToxAfterReturnPhaseWatched;
    [_heardAfterReturn removeAllIndexes];
    [_droppedAfterReturn removeAllIndexes];
    os_unfair_lock_unlock(&_afterReturnLock);

    return watch;
}

- (BOOL)heardFriendAfterReturn:(OCTToxFriendNumber)friendNumber
{
    os_unfair_lock_lock(&_afterReturnLock);
    const BOOL heard = [_heardAfterReturn containsIndex:friendNumber];
    os_unfair_lock_unlock(&_afterReturnLock);

    return heard;
}

- (BOOL)droppedFriendAfterReturn:(OCTToxFriendNumber)friendNumber
{
    os_unfair_lock_lock(&_afterReturnLock);
    const BOOL dropped = [_droppedAfterReturn containsIndex:friendNumber];
    os_unfair_lock_unlock(&_afterReturnLock);

    return dropped;
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): from a callback, on the tox queue: a packet of the
 * friend came (`dropped` NO), or toxcore dropped their link (YES). A drop counts from the watch on, a packet once the
 * first tox_iterate that began after the watch ended (friendsWatchIterated). Returns the number of the watch when it
 * is the first of its kind that counts since the watch, the one to tell; 0 otherwise.
 */
- (NSUInteger)noteFriendAfterReturn:(OCTToxFriendNumber)friendNumber dropped:(BOOL)dropped
{
    NSUInteger tell = 0;

    os_unfair_lock_lock(&_afterReturnLock);
    const BOOL counts = dropped ? (_afterReturnPhase != OCTToxAfterReturnPhaseNone)
                                : (_afterReturnPhase == OCTToxAfterReturnPhaseCounting);
    if (counts) {
        NSMutableIndexSet *noted = dropped ? _droppedAfterReturn : _heardAfterReturn;
        if (! [noted containsIndex:friendNumber]) {
            [noted addIndex:friendNumber];
            tell = _afterReturnWatch;
        }
    }
    os_unfair_lock_unlock(&_afterReturnLock);

    return tell;
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): right before a tox_iterate. The first one to begin
 * after watchFriendsAfterReturn is the first of the return: one that ran as the watch came began before it, as iOS
 * may freeze the app in the middle of a tox_iterate, and may have read its sockets before the time away. The tox
 * queue only.
 */
- (void)friendsWatchIterateBegins
{
    os_unfair_lock_lock(&_afterReturnLock);
    if (_afterReturnPhase == OCTToxAfterReturnPhaseWatched) {
        _afterReturnPhase = OCTToxAfterReturnPhaseFirstIterate;
    }
    os_unfair_lock_unlock(&_afterReturnLock);
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): right after a tox_iterate. The first of the return
 * took what waited in the sockets through the time away: sent before the return, by a friend who may have gone
 * since, it did not count; from now on a packet does, toxcore's alive packet of the friend among them. The tox
 * queue only.
 */
- (void)friendsWatchIterated
{
    os_unfair_lock_lock(&_afterReturnLock);
    const OCTToxAfterReturnPhase phase = _afterReturnPhase;
    if (_afterReturnPhase == OCTToxAfterReturnPhaseFirstIterate) {
        _afterReturnPhase = OCTToxAfterReturnPhaseCounting;
    }
    os_unfair_lock_unlock(&_afterReturnLock);

    if (phase == OCTToxAfterReturnPhaseFirstIterate) {
        [self markFriendsAlive];
    }
    else if (phase == OCTToxAfterReturnPhaseCounting) {
        [self noteFriendsAlive];
    }
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): the first tox_iterate of the watch ended: how many of
 * toxcore's alive packets of each friend came by now, those that waited in the sockets through the time away among
 * them (tox_khandaq_friend_get_alive_received). The tox queue only.
 */
- (void)markFriendsAlive
{
    _aliveMarks = nil;

    // KHANDAQ (task 48): counted and written under one lock, with room for a few friends added since the size.
    const size_t capacity = tox_self_get_friend_list_size(self.tox) + 8;
    uint32_t *numbers = calloc(capacity, sizeof(uint32_t));
    if (! numbers) {
        return;
    }
    const size_t count = tox_khandaq_self_get_friend_list_bounded(self.tox, numbers, capacity);
    NSMutableData *marks = [NSMutableData dataWithCapacity:MIN(count, capacity) * sizeof(OCTToxAliveMark)];
    for (size_t i = 0; count <= capacity && i < count; i++) {
        TOX_ERR_FRIEND_QUERY error;
        const uint32_t received = tox_khandaq_friend_get_alive_received(self.tox, numbers[i], &error);
        if (error == TOX_ERR_FRIEND_QUERY_OK) {
            const OCTToxAliveMark mark = { .friendNumber = numbers[i], .aliveReceived = received };
            [marks appendBytes:&mark length:sizeof(mark)];
        }
    }
    free(numbers);

    _aliveMarks = marks;
    _aliveWatchEndMs = OCTToxCoreTimeMs(self.deviceClock) + kOCTToxAliveWatchMs;
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): after a later tox_iterate of the watch. A friend whose
 * count of alive packets moved since the first one ended was heard, as by a packet of theirs, and is watched no
 * longer; nor is a friend who is gone. Once kOCTToxAliveWatchMs on toxcore's clock went by, nobody is. The tox queue
 * only.
 */
- (void)noteFriendsAlive
{
    if (_aliveMarks.length == 0) {
        return;
    }
    if (OCTToxCoreTimeMs(self.deviceClock) >= _aliveWatchEndMs) {
        _aliveMarks = nil;
        return;
    }

    OCTToxAliveMark *marks = _aliveMarks.mutableBytes;
    size_t count = _aliveMarks.length / sizeof(OCTToxAliveMark);
    for (size_t i = 0; i < count;) {
        TOX_ERR_FRIEND_QUERY error;
        const uint32_t received = tox_khandaq_friend_get_alive_received(self.tox, marks[i].friendNumber, &error);
        if (error == TOX_ERR_FRIEND_QUERY_OK && received == marks[i].aliveReceived) {
            i++;
            continue;
        }
        const uint32_t friendNumber = marks[i].friendNumber;
        marks[i] = marks[--count];
        if (error == TOX_ERR_FRIEND_QUERY_OK) {
            OCTToxNoteFriendAfterReturn(self, friendNumber, NO);
        }
    }
    _aliveMarks.length = count * sizeof(OCTToxAliveMark);
}

#pragma mark -  Properties

/**
 * KHANDAQ (13.12.2026): the status the core last reported, not a reading of the core. tox_self_get_connection_status
 * takes the core's lock, which the tox thread holds for all of tox_iterate; the main thread asked it from timers (the
 * offline watchdog, the delivery watchdog, the groups) and stood still behind a tox thread that got no CPU, in the
 * background, until the system ended the app for a background task it could no longer end. The callback reports every
 * change, at the end of the tox_iterate in which the core saw it.
 */
- (OCTToxConnectionStatus)connectionStatus
{
    return [self userConnectionStatusFromCUserStatus:(TOX_CONNECTION)atomic_load_explicit(&_selfConnectionStatus,
                                                                                          memory_order_acquire)];
}

- (void)noteSelfConnectionStatus:(TOX_CONNECTION)status
{
    atomic_store_explicit(&_selfConnectionStatus, (int)status, memory_order_release);
}

- (OCTToxCapabilities)capabilities
{
    OCTLogVerbose(@"get capabilities");

    return tox_self_get_capabilities();
}

- (NSString *)userAddress
{
    OCTLogVerbose(@"get userAddress");

    const NSUInteger length = TOX_ADDRESS_SIZE;
    uint8_t *cAddress = malloc(length);

    tox_self_get_address(self.tox, cAddress);

    if (! cAddress) {
        return nil;
    }

    NSString *address = [OCTTox binToHexString:cAddress length:length];

    free(cAddress);

    return address;
}

- (NSString *)publicKey
{
    OCTLogVerbose(@"get publicKey");

    uint8_t *cPublicKey = malloc(TOX_PUBLIC_KEY_SIZE);

    _tox_self_get_public_key(self.tox, cPublicKey);

    NSString *publicKey = [OCTTox binToHexString:cPublicKey length:TOX_PUBLIC_KEY_SIZE];
    free(cPublicKey);

    return publicKey;
}

- (NSString *)secretKey
{
    OCTLogVerbose(@"get secretKey");

    uint8_t *cSecretKey = malloc(TOX_SECRET_KEY_SIZE);

    tox_self_get_secret_key(self.tox, cSecretKey);

    NSString *secretKey = [OCTTox binToHexString:cSecretKey length:TOX_SECRET_KEY_SIZE];
    free(cSecretKey);

    return secretKey;
}

- (void)setNospam:(OCTToxNoSpam)nospam
{
    OCTLogVerbose(@"set nospam");
    tox_self_set_nospam(self.tox, nospam);
}

- (OCTToxNoSpam)nospam
{
    OCTLogVerbose(@"get nospam");
    return tox_self_get_nospam(self.tox);
}

- (void)setUserStatus:(OCTToxUserStatus)status
{
    TOX_USER_STATUS cStatus = TOX_USER_STATUS_NONE;

    switch (status) {
        case OCTToxUserStatusNone:
            cStatus = TOX_USER_STATUS_NONE;
            break;
        case OCTToxUserStatusAway:
            cStatus = TOX_USER_STATUS_AWAY;
            break;
        case OCTToxUserStatusBusy:
            cStatus = TOX_USER_STATUS_BUSY;
            break;
    }

    tox_self_set_status(self.tox, cStatus);

    OCTLogInfo(@"set user status to %lu", (unsigned long)status);
}

- (OCTToxUserStatus)userStatus
{
    return [self userStatusFromCUserStatus:tox_self_get_status(self.tox)];
}

#pragma mark -  Methods

/*
 * Converts an ASCII character in hexadecimal (lower or upper case) into the corresponding decimal value.
 *
 * Returns decimal value on success.
 * Returns -1 on failure.
 */
int char_to_int(char c)
{
    if (c >= '0' && c <= '9')
    {
        return c - '0';
    }

    if (c >= 'A' && c <= 'F')
    {
        return 10 + c - 'A';
    }

    if (c >= 'a' && c <= 'f')
    {
        return 10 + c - 'a';
    }

    return -1;
}

/*
 * Converts a hexidecimal string of length hex_string_len to binary format and puts the result in output.
 * output_size must be exactly half of hex_string_len.
 *
 * Returns (uint8_t *) on success. the caller must free the buffer after use.
 * Returns NULL on failure.
 */
uint8_t *hex_to_bin(const char *hex_string_buffer, size_t hex_string_len)
{
    if ((!hex_string_buffer) || (hex_string_len < 2))
    {
        return NULL;
    }

    if ((hex_string_len % 2) != 0)
    {
        return NULL;
    }

    size_t len_bin = (hex_string_len / 2);
    uint8_t *val = calloc(1, len_bin);

    for (size_t i = 0; i < len_bin; i++)
    {
        val[i] = (16 * char_to_int(hex_string_buffer[2 * i])) + (char_to_int(hex_string_buffer[2 * i + 1]));
    }

    return val;
}

/*
 * Converts byte buffer into a hexidecimal string.
 *
 * Returns 0 on success. the caller must must provide a buffer with enough space to hold the hex string.
 * Returns -1 on failure.
 */
int bin_to_hex(const char *bin_id, size_t bin_id_size, char *output)
{
    if ((!output) || (!bin_id) || (bin_id_size < 1))
    {
        return -1;
    }

    size_t i;

    for (i = 0; i < bin_id_size; i++)
    {
        snprintf(&output[i * 2], ((bin_id_size * 2) + 1) - (i * 2), "%02X", bin_id[i] & 0xff);
    }

    return 0;
}

size_t xnet_pack_u16(uint8_t *bytes, uint16_t v)
{
    bytes[0] = (v >> 8) & 0xff;
    bytes[1] = v & 0xff;
    return sizeof(v);
}

size_t xnet_pack_u32(uint8_t *bytes, uint32_t v)
{
    uint8_t *p = bytes;
    p += xnet_pack_u16(p, (v >> 16) & 0xffff);
    p += xnet_pack_u16(p, v & 0xffff);
    return p - bytes;
}

size_t xnet_unpack_u16(const uint8_t *bytes, uint16_t *v)
{
    uint8_t hi = bytes[0];
    uint8_t lo = bytes[1];
    *v = ((uint16_t)hi << 8) | lo;
    return sizeof(*v);
}

size_t xnet_unpack_u32(const uint8_t *bytes, uint32_t *v)
{
    const uint8_t *p = bytes;
    uint16_t hi;
    uint16_t lo;
    p += xnet_unpack_u16(p, &hi);
    p += xnet_unpack_u16(p, &lo);
    *v = ((uint32_t)hi << 16) | lo;
    return p - bytes;
}

- (BOOL)bootstrapFromHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error
{
    NSParameterAssert(host);
    NSParameterAssert(publicKey);

    // KHANDAQ (task 45, docs/NETWORK.md rule 59): neither the address nor the key: the node may be one of the person's
    // own, which the logs never name (OCTSubmanagerBootstrapImpl says "custom:<port>" of it).
    OCTLogInfo(@"bootstrap with port %d", port);

    const char *cAddress = host.UTF8String;
    uint8_t *cPublicKey = [OCTTox hexStringToBin:publicKey];

    TOX_ERR_BOOTSTRAP cError;

    bool result = tox_bootstrap(self.tox, cAddress, port, cPublicKey, &cError);

    [self fillError:error withCErrorBootstrap:cError];

    free(cPublicKey);

    return (BOOL)result;
}

- (BOOL)addTCPRelayWithHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error
{
    NSParameterAssert(host);
    NSParameterAssert(publicKey);

    // KHANDAQ (task 45, rule 59): as bootstrapFromHost:port:publicKey:error: logs it.
    OCTLogInfo(@"add TCP relay with port %d", port);

    const char *cAddress = host.UTF8String;
    uint8_t *cPublicKey = [OCTTox hexStringToBin:publicKey];

    TOX_ERR_BOOTSTRAP cError;

    bool result = tox_add_tcp_relay(self.tox, cAddress, port, cPublicKey, &cError);

    [self fillError:error withCErrorBootstrap:cError];

    free(cPublicKey);

    return (BOOL)result;
}

- (OCTToxFriendNumber)addFriendWithAddress:(NSString *)address message:(NSString *)message error:(NSError **)error
{
    NSParameterAssert(address);
    NSParameterAssert(message);

    NSString *normalizedAddress = [[address stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]] uppercaseString];

    if (normalizedAddress.length != kOCTToxAddressLength) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorFriendAddBadChecksum
                                     description:@"Cannot add friend"
                                   failureReason:@"Address must be exactly 76 hex characters"];
        }
        return kOCTToxFriendNumberFailure;
    }

    NSCharacterSet *nonHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789ABCDEF"] invertedSet];
    if ([normalizedAddress rangeOfCharacterFromSet:nonHex].location != NSNotFound) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorFriendAddBadChecksum
                                     description:@"Cannot add friend"
                                   failureReason:@"Address contains non-hex characters"];
        }
        return kOCTToxFriendNumberFailure;
    }

    OCTLogVerbose(@"add friend with address.length %lu, message.length %lu", (unsigned long)normalizedAddress.length, (unsigned long)message.length);

    __block OCTToxFriendNumber result = kOCTToxFriendNumberFailure;
    __block NSError *localError = nil;

    [self performSyncBlockOnToxQueue:^{
        uint8_t *cAddress = [OCTTox hexStringToBin:normalizedAddress];
        if (cAddress == NULL) {
            localError = [OCTTox createErrorWithCode:OCTToxErrorFriendAddBadChecksum
                                         description:@"Cannot add friend"
                                       failureReason:@"Address is not valid hex"];
            return;
        }
        const char *cMessage = [message cStringUsingEncoding:NSUTF8StringEncoding];
        size_t length = [message lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

        TOX_ERR_FRIEND_ADD cError;

        result = tox_friend_add(self.tox, cAddress, (const uint8_t *)cMessage, length, &cError);

        free(cAddress);

        [self fillError:&localError withCErrorFriendAdd:cError];
    }];

    if (error) {
        *error = localError;
    }

    return result;
}

- (OCTToxFriendNumber)addFriendWithNoRequestWithPublicKey:(NSString *)publicKey error:(NSError **)error
{
    NSParameterAssert(publicKey);
    NSAssert(publicKey.length == kOCTToxPublicKeyLength, @"Public key must be kOCTToxPublicKeyLength length");

    OCTLogVerbose(@"add friend with no request and publicKey.length %lu", (unsigned long)publicKey.length);

    __block OCTToxFriendNumber result = kOCTToxFriendNumberFailure;
    __block NSError *localError = nil;

    [self performSyncBlockOnToxQueue:^{
        uint8_t *cPublicKey = [OCTTox hexStringToBin:publicKey];

        TOX_ERR_FRIEND_ADD cError;

        result = tox_friend_add_norequest(self.tox, cPublicKey, &cError);

        free(cPublicKey);

        [self fillError:&localError withCErrorFriendAdd:cError];
    }];

    if (error) {
        *error = localError;
    }

    return result;
}

- (BOOL)deleteFriendWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    __block TOX_ERR_FRIEND_DELETE cError = TOX_ERR_FRIEND_DELETE_OK;
    __block bool result = false;
    __block NSError *localError = nil;

    [self performSyncBlockOnToxQueue:^{
        result = tox_friend_delete(self.tox, friendNumber, &cError);
        [self fillError:&localError withCErrorFriendDelete:cError];
    }];

    if (error) {
        *error = localError;
    }

    OCTLogVerbose(@"deleting friend with friendNumber %d, result %d", friendNumber, (result == false));

    return (BOOL)result;
}

- (OCTToxFriendNumber)friendNumberWithPublicKey:(NSString *)publicKey error:(NSError **)error
{
    NSParameterAssert(publicKey);
    NSAssert(publicKey.length == kOCTToxPublicKeyLength, @"Public key must be kOCTToxPublicKeyLength length");

    OCTLogVerbose(@"get friend number with publicKey.length %lu", (unsigned long)publicKey.length);

    uint8_t *cPublicKey = [OCTTox hexStringToBin:publicKey];

    TOX_ERR_FRIEND_BY_PUBLIC_KEY cError;

    OCTToxFriendNumber result = tox_friend_by_public_key(self.tox, cPublicKey, &cError);

    free(cPublicKey);

    [self fillError:error withCErrorFriendByPublicKey:cError];

    return result;
}

- (NSString *)publicKeyFromFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    OCTLogVerbose(@"get public key from friend number %d", friendNumber);

    uint8_t *cPublicKey = malloc(TOX_PUBLIC_KEY_SIZE);

    TOX_ERR_FRIEND_GET_PUBLIC_KEY cError;

    bool result = tox_friend_get_public_key(self.tox, friendNumber, cPublicKey, &cError);

    NSString *publicKey = nil;

    if (result) {
        publicKey = [OCTTox binToHexString:cPublicKey length:TOX_PUBLIC_KEY_SIZE];
    }

    if (cPublicKey) {
        free(cPublicKey);
    }

    [self fillError:error withCErrorFriendGetPublicKey:cError];

    return publicKey;
}

- (BOOL)friendExistsWithFriendNumber:(OCTToxFriendNumber)friendNumber
{
    bool result = tox_friend_exists(self.tox, friendNumber);

    OCTLogVerbose(@"friend exists with friendNumber %d, result %d", friendNumber, result);

    return (BOOL)result;
}

- (NSDate *)friendGetLastOnlineWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    TOX_ERR_FRIEND_GET_LAST_ONLINE cError;

    uint64_t timestamp = tox_friend_get_last_online(self.tox, friendNumber, &cError);

    [self fillError:error withCErrorFriendGetLastOnline:cError];

    if (timestamp == UINT64_MAX) {
        return nil;
    }

    return [NSDate dateWithTimeIntervalSince1970:timestamp];
}


- (OCTToxCapabilities)friendGetCapabilitiesWithFriendNumber:(OCTToxFriendNumber)friendNumber
{
    return tox_friend_get_capabilities(self.tox, friendNumber);
}

- (OCTToxUserStatus)friendStatusWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    TOX_ERR_FRIEND_QUERY cError;

    TOX_USER_STATUS cStatus = tox_friend_get_status(self.tox, friendNumber, &cError);

    [self fillError:error withCErrorFriendQuery:cError];

    return [self userStatusFromCUserStatus:cStatus];
}

- (OCTToxConnectionStatus)friendConnectionStatusWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    TOX_ERR_FRIEND_QUERY cError;

    TOX_CONNECTION cStatus = tox_friend_get_connection_status(self.tox, friendNumber, &cError);

    [self fillError:error withCErrorFriendQuery:cError];

    return [self userConnectionStatusFromCUserStatus:cStatus];
}

- (BOOL)sendLosslessPacketWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                                pktid:(uint8_t)pktid
                                                 data:(NSString *)data
                                                error:(NSError **)error
{
    // TODO: this now only works with UTF8 strings as data, make it work fully with byte arrays later

    NSParameterAssert(data);

    char *cData = [data cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [data lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    cData[0] = pktid;

    TOX_ERR_FRIEND_CUSTOM_PACKET cError;

    bool result = tox_friend_send_lossless_packet(self.tox, friendNumber, (const uint8_t *)cData, length, &cError);

    // TODO: fill cError with errorcode
    // [self fillError:error xxxxxxxxxx:cError];

    return (BOOL)result;
}

- (BOOL)sendLosslessPacketWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                      bytes:(NSData *)bytes
                                      error:(NSError **)error
{
    NSParameterAssert(bytes);

    // KHANDAQ (audit #26): 300 was a stale legacy bound (short control frames). It silently blocked
    // SENDING a 1:1 message-edit packet (type 186) longer than ~259B — matching Android's 1300B edit
    // budget. Bound by the real tox custom-packet ceiling instead.
    if (bytes.length == 0 || bytes.length > TOX_MAX_CUSTOM_PACKET_SIZE) {
        return NO;
    }

    TOX_ERR_FRIEND_CUSTOM_PACKET cError;

    bool result = tox_friend_send_lossless_packet(self.tox,
                                                  friendNumber,
                                                  bytes.bytes,
                                                  bytes.length,
                                                  &cError);

    return (BOOL)result;
}

- (OCTToxMessageId)sendMessageWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                          type:(OCTToxMessageType)type
                                       message:(NSString *)message
                                  msgv3HashHex:(NSString *)msgv3HashHex
                                    msgv3tssec:(UInt32)msgv3tssec
                                         error:(NSError **)error
{
    NSParameterAssert(message);

    char *cMessage = [message cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [message lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    TOX_MESSAGE_TYPE cType;
    switch (type) {
        case OCTToxMessageTypeNormal:
            cType = TOX_MESSAGE_TYPE_NORMAL;
            break;
        case OCTToxMessageTypeAction:
            cType = TOX_MESSAGE_TYPE_ACTION;
            break;
        case OCTToxMessageTypeHighlevelack:
            cType = TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK;
            break;
    }

    __block TOX_ERR_FRIEND_SEND_MESSAGE cError;

    char *cMessage2 = cMessage;
    size_t length2 = length;
    char *cMessage2_alloc = NULL;
    uint8_t *hash_buffer_c = NULL;

    if (msgv3HashHex != nil)
    {
        char *msgv3HashHex_cstr = [msgv3HashHex cStringUsingEncoding:NSUTF8StringEncoding];
        size_t msgv3HashHex_length = [msgv3HashHex lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

        if (msgv3HashHex_length >= (TOX_MSGV3_MSGID_LENGTH * 2))
        {
            size_t length_orig_corrected = length;
            if (length > TOX_MSGV3_MAX_MESSAGE_LENGTH)
            {
                // KHANDAQ (long texts): never in the middle of a character. A cut at the byte left half
                // a letter or an emoji, which is not UTF-8, and the receiver could not read the text.
                length_orig_corrected = [OCTTox utf8LengthOfMessage:message fittingLength:TOX_MSGV3_MAX_MESSAGE_LENGTH];
            }

            cMessage2_alloc = (char *)calloc(1, (size_t)(length_orig_corrected +
                    TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH));
            hash_buffer_c = hex_to_bin(msgv3HashHex_cstr, (TOX_MSGV3_MSGID_LENGTH * 2));

            if ((cMessage2_alloc) && (hash_buffer_c))
            {
                uint32_t timestamp_unix = (uint32_t)msgv3tssec;
                uint32_t timestamp_unix_buf = 0;
                // NSLog(@"mmm:timestamp_unix %d", timestamp_unix);
                xnet_pack_u32((uint8_t *)&timestamp_unix_buf, timestamp_unix);
                // NSLog(@"mmm:timestamp_unix_buf %d", timestamp_unix_buf);

                uint8_t* position = cMessage2_alloc;
                memcpy(position, cMessage, (size_t)(length_orig_corrected));
                position = position + length_orig_corrected;
                position = position + TOX_MSGV3_GUARD;
                memcpy(position, hash_buffer_c, (size_t)(TOX_MSGV3_MSGID_LENGTH));
                position = position + TOX_MSGV3_MSGID_LENGTH;
                memcpy(position, &timestamp_unix_buf, (size_t)(TOX_MSGV3_TIMESTAMP_LENGTH));

                length2 = length_orig_corrected + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH;
                cMessage2 = cMessage2_alloc;
            }
        }
    }

    // KHANDAQ (audit #4; task 50): toxcore in this build locks itself: tox_options_default sets
    // experimental_thread_safety (tox_api.m), and tox_iterate on the tox queue and a call from any other thread
    // take its one lock in turn. This 1:1 send still goes on the tox queue, which keeps it in order with every
    // other wrapper sent there (addFriend, the sends of a group).
    // performSyncBlockOnToxQueue runs inline if already on the tox queue, so this is reentrancy-safe.
    __block OCTToxMessageId result = 0;
    [self performSyncBlockOnToxQueue:^{
        result = tox_friend_send_message(self.tox, friendNumber, cType, (const uint8_t *)cMessage2, length2, &cError);
    }];

    if (cMessage2_alloc)
    {
        free(cMessage2_alloc);
    }

    if (hash_buffer_c)
    {
        free(hash_buffer_c);
    }

    [self fillError:error withCErrorFriendSendMessage:cError];

    return result;
}

- (BOOL)setNickname:(NSString *)name error:(NSError **)error
{
    NSParameterAssert(name);

    const char *cName = [name cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [name lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    TOX_ERR_SET_INFO cError;

    bool result = tox_self_set_name(self.tox, (const uint8_t *)cName, length, &cError);

    [self fillError:error withCErrorSetInfo:cError];

    OCTLogInfo(@"set userName to %@, result %d", name, result);

    return (BOOL)result;
}

- (NSString *)userName
{
    size_t length = tox_self_get_name_size(self.tox);

    if (! length) {
        return nil;
    }

    uint8_t *cName = malloc(length);
    tox_self_get_name(self.tox, cName);

    NSString *name = OCTToxStringFromUTF8BytesLossy(cName, length);

    free(cName);

    return name;
}

- (NSString *)friendNameWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    __block TOX_ERR_FRIEND_QUERY cError = TOX_ERR_FRIEND_QUERY_OK;
    __block NSString *name = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where tox_iterate writes the
    // name a friend sends: a longer name between the two was written past the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        size_t size = _tox_friend_get_name_size(self.tox, friendNumber, &cError);

        if (cError != TOX_ERR_FRIEND_QUERY_OK) {
            return;
        }

        uint8_t *cName = malloc(size);
        bool result = _tox_friend_get_name(self.tox, friendNumber, cName, &cError);

        if (result) {
            name = OCTToxStringFromUTF8BytesLossy(cName, size);
        }

        if (cName) {
            free(cName);
        }
    }];

    [self fillError:error withCErrorFriendQuery:cError];

    return name;
}

- (BOOL)setUserStatusMessage:(NSString *)statusMessage error:(NSError **)error
{
    NSParameterAssert(statusMessage);

    const char *cStatusMessage = [statusMessage cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [statusMessage lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    TOX_ERR_SET_INFO cError;

    bool result = tox_self_set_status_message(self.tox, (const uint8_t *)cStatusMessage, length, &cError);

    [self fillError:error withCErrorSetInfo:cError];

    OCTLogInfo(@"set user status message to %@, result %d", statusMessage, result);

    return (BOOL)result;
}

- (NSString *)userStatusMessage
{
    size_t length = tox_self_get_status_message_size(self.tox);

    if (! length) {
        return nil;
    }

    uint8_t *cBuffer = malloc(length);

    tox_self_get_status_message(self.tox, cBuffer);

    NSString *message = [[NSString alloc] initWithBytes:cBuffer length:length encoding:NSUTF8StringEncoding];
    free(cBuffer);

    return message;
}

- (NSString *)friendStatusMessageWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    __block TOX_ERR_FRIEND_QUERY cError = TOX_ERR_FRIEND_QUERY_OK;
    __block NSString *message = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where tox_iterate writes the
    // status message a friend sends: a longer one between the two was written past the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        size_t size = _tox_friend_get_status_message_size(self.tox, friendNumber, &cError);

        if (cError != TOX_ERR_FRIEND_QUERY_OK) {
            return;
        }

        uint8_t *cBuffer = malloc(size);

        bool result = _tox_friend_get_status_message(self.tox, friendNumber, cBuffer, &cError);

        if (result) {
            message = [[NSString alloc] initWithBytes:cBuffer length:size encoding:NSUTF8StringEncoding];
        }

        if (cBuffer) {
            free(cBuffer);
        }
    }];

    [self fillError:error withCErrorFriendQuery:cError];

    return message;
}

- (BOOL)setUserIsTyping:(BOOL)isTyping forFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    TOX_ERR_SET_TYPING cError;

    bool result = tox_self_set_typing(self.tox, friendNumber, (bool)isTyping, &cError);

    [self fillError:error withCErrorSetTyping:cError];

    OCTLogInfo(@"set user isTyping to %d for friend number %d, result %d", isTyping, friendNumber, result);

    return (BOOL)result;
}

- (BOOL)isFriendTypingWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error
{
    TOX_ERR_FRIEND_QUERY cError;

    bool isTyping = tox_friend_get_typing(self.tox, friendNumber, &cError);

    [self fillError:error withCErrorFriendQuery:cError];

    return (BOOL)isTyping;
}

- (NSUInteger)friendsCount
{
    return tox_self_get_friend_list_size(self.tox);
}

- (NSArray *)friendsArray
{
    size_t count = tox_self_get_friend_list_size(self.tox);

    if (! count) {
        return @[];
    }

    size_t listSize = count * sizeof(uint32_t);
    uint32_t *cList = malloc(listSize);

    tox_self_get_friend_list(self.tox, cList);

    NSMutableArray *list = [NSMutableArray new];

    for (NSUInteger index = 0; index < count; index++) {
        int32_t friendId = cList[index];
        [list addObject:@(friendId)];
    }

    free(cList);

    OCTLogVerbose(@"friend array %@", list);

    return [list copy];
}

- (NSData *)hashData:(NSData *)data
{
    uint8_t *cHash = malloc(TOX_HASH_LENGTH);
    const uint8_t *cData = [data bytes];

    bool result = tox_hash(cHash, cData, (uint32_t)data.length);
    NSData *hash;

    if (result) {
        hash = [NSData dataWithBytes:cHash length:TOX_HASH_LENGTH];
    }

    if (cHash) {
        free(cHash);
    }

    OCTLogInfo(@"hash data result %@", hash);

    return hash;
}

- (BOOL)fileSendControlForFileNumber:(OCTToxFileNumber)fileNumber
                        friendNumber:(OCTToxFriendNumber)friendNumber
                             control:(OCTToxFileControl)control
                               error:(NSError **)error
{
    TOX_FILE_CONTROL cControl;

    switch (control) {
        case OCTToxFileControlResume:
            cControl = TOX_FILE_CONTROL_RESUME;
            break;
        case OCTToxFileControlPause:
            cControl = TOX_FILE_CONTROL_PAUSE;
            break;
        case OCTToxFileControlCancel:
            cControl = TOX_FILE_CONTROL_CANCEL;
            break;
    }

    TOX_ERR_FILE_CONTROL cError;

    bool result = tox_file_control(self.tox, friendNumber, fileNumber, cControl, &cError);

    [self fillError:error withCErrorFileControl:cError];

    return (BOOL)result;
}

- (BOOL)fileSeekForFileNumber:(OCTToxFileNumber)fileNumber
                 friendNumber:(OCTToxFriendNumber)friendNumber
                     position:(OCTToxFileSize)position
                        error:(NSError **)error
{
    TOX_ERR_FILE_SEEK cError;

    bool result = tox_file_seek(self.tox, friendNumber, fileNumber, position, &cError);

    [self fillError:error withCErrorFileSeek:cError];

    return (BOOL)result;
}

- (NSData *)fileGetFileIdForFileNumber:(OCTToxFileNumber)fileNumber
                          friendNumber:(OCTToxFriendNumber)friendNumber
                                 error:(NSError **)error
{
    uint8_t *cFileId = malloc(kOCTToxFileIdLength);
    TOX_ERR_FILE_GET cError;

    bool result = tox_file_get_file_id(self.tox, friendNumber, fileNumber, cFileId, &cError);
    NSData *fileId;

    [self fillError:error withCErrorFileGet:cError];

    if (result) {
        fileId = [NSData dataWithBytes:cFileId length:kOCTToxFileIdLength];
    }

    if (cFileId) {
        free(cFileId);
    }

    return fileId;
}

- (OCTToxFileNumber)fileSendWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                        kind:(OCTToxFileKind)kind
                                    fileSize:(OCTToxFileSize)fileSize
                                      fileId:(NSData *)fileId
                                    fileName:(NSString *)fileName
                                       error:(NSError **)error
{
    TOX_ERR_FILE_SEND cError;
    TOX_FILE_KIND cKind;
    const uint8_t *cFileId = NULL;

    switch (kind) {
        case OCTToxFileKindData:
            cKind = TOX_FILE_KIND_DATA;
            break;
        case OCTToxFileKindAvatar:
            cKind = TOX_FILE_KIND_AVATAR;
            break;
    }

    if (fileId.length) {
        cFileId = [fileId bytes];
    }

    // KHANDAQ (0.2.57, SPEC-community risk 3): the name goes as its UTF-8 bytes with their own count. It went with
    // its UTF-16 length, so a name in Cyrillic, Arabic or Chinese reached the friend cut short: without its
    // extension, or in the middle of a letter, and then iOS read no name at all and Android and desktop its start
    // with U+FFFD. A name over TOX_MAX_FILENAME_LENGTH bytes, which toxcore refuses, is cut to fit instead.
    NSData *cFileName = OCTToxFileNameBytes(fileName);

    OCTToxFileNumber result = _tox_file_send(self.tox, friendNumber, cKind, fileSize, cFileId,
                                             cFileName.length ? cFileName.bytes : NULL, cFileName.length, &cError);

    [self fillError:error withCErrorFileSend:cError];

    return result;
}

- (BOOL)fileSendChunkForFileNumber:(OCTToxFileNumber)fileNumber
                      friendNumber:(OCTToxFriendNumber)friendNumber
                          position:(OCTToxFileSize)position
                              data:(NSData *)data
                             error:(NSError **)error
{
    __block BOOL result = NO;
    __block TOX_ERR_FILE_SEND_CHUNK cError;

    [self performSyncBlockOnToxQueue:^{
        const uint8_t *cData = [data bytes];
        result = tox_file_send_chunk(self.tox, friendNumber, fileNumber, position, cData, (uint32_t)data.length, &cError);
    }];

    [self fillError:error withCErrorFileSendChunk:cError];

    return result;
}

#pragma mark - Groups

- (OCTToxGroupNumber)groupNewWithPrivacyState:(OCTToxGroupPrivacyState)privacyState
                                    groupName:(NSString *)groupName
                                     peerName:(NSString *)peerName
                                        error:(NSError **)error
{
    NSParameterAssert(groupName);
    NSParameterAssert(peerName);

    Tox_Group_Privacy_State cPrivacyState = [self cPrivacyStateFromGroupPrivacyState:privacyState];
    const char *cGroupName = [groupName cStringUsingEncoding:NSUTF8StringEncoding];
    size_t groupNameLength = [groupName lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    const char *cPeerName = [peerName cStringUsingEncoding:NSUTF8StringEncoding];
    size_t peerNameLength = [peerName lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    Tox_Err_Group_New cError;

    OCTToxGroupNumber result = tox_group_new(self.tox, cPrivacyState, (const uint8_t *)cGroupName, groupNameLength,
                                            (const uint8_t *)cPeerName, peerNameLength, &cError);

    if (result == kOCTToxGroupNumberFailure) {
        [self fillError:error withCErrorGroupNew:cError];
    }

    OCTLogInfo(@"groupNew privacy=%ld name=%@ peer=%@ result=%u", (long)privacyState, groupName, peerName, result);

    return result;
}

- (OCTToxGroupNumber)groupJoinWithChatIdHex:(NSString *)chatIdHex
                                   peerName:(NSString *)peerName
                                   password:(NSString *)password
                                      error:(NSError **)error
{
    NSParameterAssert(chatIdHex);
    NSParameterAssert(peerName);

    if (chatIdHex.length != kOCTToxGroupChatIdHexLength) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupJoinBadChatId
                                     description:@"Cannot join group"
                                   failureReason:@"Chat ID must be exactly 64 hex characters"];
        }
        return kOCTToxGroupNumberFailure;
    }

    uint8_t *cChatId = [OCTTox hexStringToBin:chatIdHex];
    const char *cPeerName = [peerName cStringUsingEncoding:NSUTF8StringEncoding];
    size_t peerNameLength = [peerName lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    const uint8_t *cPassword = NULL;
    size_t passwordLength = 0;

    if (password.length > 0) {
        cPassword = (const uint8_t *)[password cStringUsingEncoding:NSUTF8StringEncoding];
        passwordLength = [password lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    }

    Tox_Err_Group_Join cError;

    OCTToxGroupNumber result = tox_group_join(self.tox, cChatId, (const uint8_t *)cPeerName, peerNameLength,
                                              cPassword, passwordLength, &cError);

    free(cChatId);

    if (result == kOCTToxGroupNumberFailure) {
        [self fillError:error withCErrorGroupJoin:cError];
    }

    OCTLogInfo(@"groupJoin chatId=%@ peer=%@ result=%u", chatIdHex, peerName, result);

    return result;
}

- (OCTToxGroupNumber)groupInviteAcceptWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                            inviteData:(NSData *)inviteData
                                              peerName:(NSString *)peerName
                                              password:(nullable NSString *)password
                                                 error:(NSError **)error
{
    NSParameterAssert(inviteData);
    NSParameterAssert(peerName);

    if (inviteData.length == 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupInviteAcceptBadInvite
                                     description:@"Cannot accept group invite"
                                   failureReason:@"Invite data is empty"];
        }
        return kOCTToxGroupNumberFailure;
    }

    const char *cPeerName = [peerName cStringUsingEncoding:NSUTF8StringEncoding];
    size_t peerNameLength = [peerName lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

    const uint8_t *cPassword = NULL;
    size_t passwordLength = 0;

    if (password.length > 0) {
        cPassword = (const uint8_t *)[password cStringUsingEncoding:NSUTF8StringEncoding];
        passwordLength = [password lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    }

    Tox_Err_Group_Invite_Accept cError;

    OCTToxGroupNumber result = tox_group_invite_accept(self.tox, friendNumber, inviteData.bytes, inviteData.length,
                                                       (const uint8_t *)cPeerName, peerNameLength,
                                                       cPassword, passwordLength, &cError);

    if (result == kOCTToxGroupNumberFailure) {
        [self fillError:error withCErrorGroupInviteAccept:cError];
    }

    OCTLogInfo(@"groupInviteAccept friend=%d bytes=%lu peer=%@ result=%u",
               friendNumber, (unsigned long)inviteData.length, peerName, result);

    return result;
}

- (BOOL)groupInviteFriendWithGroupNumber:(OCTToxGroupNumber)groupNumber
                           friendNumber:(OCTToxFriendNumber)friendNumber
                                  error:(NSError **)error
{
    Tox_Err_Group_Invite_Friend cError;

    bool result = tox_group_invite_friend(self.tox, groupNumber, friendNumber, &cError);

    [self fillError:error withCErrorGroupInviteFriend:cError];

    OCTLogInfo(@"groupInviteFriend group=%u friend=%d result=%d", groupNumber, friendNumber, result);

    return (BOOL)result;
}

- (BOOL)groupLeaveWithGroupNumber:(OCTToxGroupNumber)groupNumber
                     partMessage:(NSString *)partMessage
                           error:(NSError **)error
{
    const uint8_t *cPartMessage = NULL;
    size_t partMessageLength = 0;

    if (partMessage.length > 0) {
        cPartMessage = (const uint8_t *)[partMessage cStringUsingEncoding:NSUTF8StringEncoding];
        partMessageLength = [partMessage lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    }

    Tox_Err_Group_Leave cError;

    bool result = tox_group_leave(self.tox, groupNumber, cPartMessage, partMessageLength, &cError);

    [self fillError:error withCErrorGroupLeave:cError];

    OCTLogInfo(@"groupLeave group=%u result=%d", groupNumber, result);

    return (BOOL)result;
}

- (BOOL)groupSendMessage:(NSString *)message
                    type:(OCTToxMessageType)type
             groupNumber:(OCTToxGroupNumber)groupNumber
               messageId:(uint32_t *)messageId
                   error:(NSError **)error
{
    NSParameterAssert(message);

    const char *cMessage = [message cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [message lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    Tox_Message_Type cType = [self cMessageTypeFromMessageType:type];

    Tox_Err_Group_Send_Message cError;

    bool result = tox_group_send_message(self.tox, groupNumber, cType, (const uint8_t *)cMessage, length, messageId, &cError);

    [self fillError:error withCErrorGroupSendMessage:cError];

    return (BOOL)result;
}

- (BOOL)groupSendCustomPacket:(NSData *)data
                  groupNumber:(OCTToxGroupNumber)groupNumber
                     lossless:(BOOL)lossless
                        error:(NSError **)error
{
    NSParameterAssert(data);

    if (data.length == 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendCustomPacketEmpty
                                     description:@"Cannot send group custom packet"
                                   failureReason:@"Packet is empty"];
        }
        return NO;
    }

    Tox_Err_Group_Send_Custom_Packet cError;

    bool result = tox_group_send_custom_packet(self.tox,
                                               groupNumber,
                                               lossless,
                                               data.bytes,
                                               data.length,
                                               &cError);

    [self fillError:error withCErrorGroupSendCustomPacket:cError];

    return (BOOL)result;
}

- (BOOL)groupSendCustomPrivatePacket:(NSData *)data
                         groupNumber:(OCTToxGroupNumber)groupNumber
                              peerId:(uint32_t)peerId
                            lossless:(BOOL)lossless
                               error:(NSError **)error
{
    NSParameterAssert(data);

    if (data.length == 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendCustomPacketEmpty
                                     description:@"Cannot send group custom private packet"
                                   failureReason:@"Packet is empty"];
        }
        return NO;
    }

    Tox_Err_Group_Send_Custom_Private_Packet cError;

    bool result = tox_group_send_custom_private_packet(self.tox,
                                                       groupNumber,
                                                       peerId,
                                                       lossless,
                                                       data.bytes,
                                                       data.length,
                                                       &cError);

    [self fillError:error withCErrorGroupSendCustomPrivatePacket:cError];

    return (BOOL)result;
}

- (NSString *)groupChatIdHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    uint8_t chatId[kOCTToxGroupChatIdLength];
    Tox_Err_Group_State_Queries cError;

    bool result = tox_group_get_chat_id(self.tox, groupNumber, chatId, &cError);

    [self fillError:error withCErrorGroupStateQueries:cError];

    if (! result) {
        return nil;
    }

    return [OCTTox binToHexString:chatId length:kOCTToxGroupChatIdLength];
}

- (int32_t)groupConnectionStatusForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Is_Connected cError;

    int32_t status = tox_group_is_connected(self.tox, groupNumber, &cError);

    if (cError == TOX_ERR_GROUP_IS_CONNECTED_GROUP_NOT_FOUND) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group connection status"
                                   failureReason:@"Group not found"];
        }
        return -1;
    }

    return status;
}

- (uint32_t)groupSelfPeerIdForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Self_Query cError;
    uint32_t peerId = tox_group_self_get_peer_id(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_SELF_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query self peer id"
                                   failureReason:@"Group not found"];
        }
        return 0;
    }

    return peerId;
}

- (BOOL)groupSelfSetName:(NSString *)name
             groupNumber:(OCTToxGroupNumber)groupNumber
                   error:(NSError **)error
{
    NSParameterAssert(name);

    const char *cName = [name cStringUsingEncoding:NSUTF8StringEncoding];
    size_t length = [name lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    __block Tox_Err_Group_Self_Name_Set cError = TOX_ERR_GROUP_SELF_NAME_SET_OK;
    __block bool result = false;

    // KHANDAQ (task 48, 24.12.2026): in a block of the tox queue, where our name in the group is read in one block
    // (groupSelfNameForGroupNumber:error:): a longer name written between a read's size and its copy was written past
    // the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        result = _tox_group_self_set_name(self.tox, groupNumber, (const uint8_t *)cName, length, &cError);
    }];

    if (! result || cError != TOX_ERR_GROUP_SELF_NAME_SET_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot set group self name"
                                   failureReason:@"Group not found or name invalid"];
        }
        return NO;
    }

    return YES;
}

- (NSString *)groupSelfNameForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block BOOL failed = NO;
    __block NSString *name = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where our name in the group
    // is written (groupSelfSetName:groupNumber:error:): a longer name between the two was written past the end of the
    // copy.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_Self_Query cError;
        size_t length = _tox_group_self_get_name_size(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_SELF_QUERY_OK) {
            failed = YES;
            return;
        }
        if (length == 0) {
            return;
        }

        uint8_t *nameBytes = calloc(length, sizeof(uint8_t));

        if (! nameBytes) {
            return;
        }

        bool ok = _tox_group_self_get_name(self.tox, groupNumber, nameBytes, &cError);

        if (ok && cError == TOX_ERR_GROUP_SELF_QUERY_OK) {
            name = OCTToxStringFromUTF8BytesLossy(nameBytes, length);
        }

        free(nameBytes);
        failed = ! ok;
    }];

    if (failed && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                 description:@"Cannot query group self name"
                               failureReason:@"Group not found"];
    }

    return name;
}

- (NSString *)groupPeerPublicKeyHexForGroupNumber:(OCTToxGroupNumber)groupNumber
                                           peerId:(uint32_t)peerId
                                            error:(NSError **)error
{
    uint8_t publicKey[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    Tox_Err_Group_Peer_Query cError;

    bool result = tox_group_peer_get_public_key(self.tox, groupNumber, peerId, publicKey, &cError);

    if (! result || cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group peer public key"
                                   failureReason:@"Peer not found"];
        }
        return nil;
    }

    return [OCTTox binToHexString:publicKey length:TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
}

- (OCTToxConnectionStatus)groupPeerConnectionStatusForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                             peerId:(uint32_t)peerId
                                                              error:(NSError **)error
{
    Tox_Err_Group_Peer_Query cError;
    Tox_Connection cStatus = tox_group_peer_get_connection_status(self.tox, groupNumber, peerId, &cError);

    if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group peer connection status"
                                   failureReason:@"Peer not found"];
        }
        return OCTToxConnectionStatusNone;
    }

    return [self userConnectionStatusFromCUserStatus:(TOX_CONNECTION)cStatus];
}

- (NSString *)groupSelfPublicKeyHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    uint8_t publicKey[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    Tox_Err_Group_Self_Query cError;

    bool result = tox_group_self_get_public_key(self.tox, groupNumber, publicKey, &cError);

    if (! result || cError != TOX_ERR_GROUP_SELF_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query self group public key"
                                   failureReason:@"Group not found"];
        }
        return nil;
    }

    return [OCTTox binToHexString:publicKey length:TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
}

- (uint32_t)groupPeerIdForPublicKeyHex:(NSString *)publicKeyHex
                           groupNumber:(OCTToxGroupNumber)groupNumber
                                 error:(NSError **)error
{
    if (publicKeyHex.length == 0) {
        return 0;
    }

    uint8_t *publicKey = [OCTTox hexStringToBin:publicKeyHex];

    if (! publicKey) {
        return 0;
    }

    Tox_Err_Group_Peer_Query cError;
    uint32_t peerId = tox_group_peer_by_public_key(self.tox, groupNumber, publicKey, &cError);
    free(publicKey);

    if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot resolve group peer id"
                                   failureReason:@"Peer not found"];
        }
        return 0;
    }

    return peerId;
}

- (OCTToxGroupPrivacyState)groupPrivacyStateForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_State_Queries cError;
    Tox_Group_Privacy_State privacyState = tox_group_get_privacy_state(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group privacy state"
                                   failureReason:@"Group not found"];
        }
        return OCTToxGroupPrivacyStatePublic;
    }

    return [self groupPrivacyStateFromCPrivacyState:privacyState];
}

- (BOOL)groupFounderSetPrivacyState:(OCTToxGroupPrivacyState)privacyState
                        groupNumber:(OCTToxGroupNumber)groupNumber
                              error:(NSError **)error
{
    Tox_Err_Group_Founder_Set_Privacy_State cError;
    bool result = tox_group_founder_set_privacy_state(self.tox,
                                                      groupNumber,
                                                      [self cPrivacyStateFromGroupPrivacyState:privacyState],
                                                      &cError);

    [self fillError:error withCErrorGroupFounderSetPrivacyState:cError];

    return (BOOL)result;
}

- (OCTToxGroupVoiceState)groupVoiceStateForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_State_Queries cError;
    Tox_Group_Voice_State voiceState = tox_group_get_voice_state(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group voice state"
                                   failureReason:@"Group not found"];
        }
        return OCTToxGroupVoiceStateAll;
    }

    return [self groupVoiceStateFromCVoiceState:voiceState];
}

- (BOOL)groupFounderSetVoiceState:(OCTToxGroupVoiceState)voiceState
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error
{
    Tox_Err_Group_Founder_Set_Voice_State cError;
    bool result = tox_group_founder_set_voice_state(self.tox,
                                                    groupNumber,
                                                    [self cVoiceStateFromGroupVoiceState:voiceState],
                                                    &cError);

    [self fillError:error withCErrorGroupFounderSetVoiceState:cError];

    return (BOOL)result;
}

- (OCTToxGroupRole)groupSelfRoleForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Self_Query cError;
    Tox_Group_Role role = tox_group_self_get_role(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_SELF_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query self group role"
                                   failureReason:@"Group not found"];
        }
        return OCTToxGroupRoleUser;
    }

    return [self groupRoleFromCRole:role];
}

- (OCTToxGroupRole)groupPeerRoleForGroupNumber:(OCTToxGroupNumber)groupNumber
                                        peerId:(uint32_t)peerId
                                         error:(NSError **)error
{
    Tox_Err_Group_Peer_Query cError;
    Tox_Group_Role role = tox_group_peer_get_role(self.tox, groupNumber, peerId, &cError);

    if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group peer role"
                                   failureReason:@"Peer not found"];
        }
        return OCTToxGroupRoleObserver;
    }

    return [self groupRoleFromCRole:role];
}

- (BOOL)groupKickPeerWithId:(uint32_t)peerId
               groupNumber:(OCTToxGroupNumber)groupNumber
                     error:(NSError **)error
{
    Tox_Err_Group_Mod_Kick_Peer cError;
    bool result = tox_group_mod_kick_peer(self.tox, groupNumber, peerId, &cError);

    [self fillError:error withCErrorGroupModKickPeer:cError];

    return (BOOL)result;
}

- (BOOL)groupModSetRole:(OCTToxGroupRole)role
                 peerId:(uint32_t)peerId
            groupNumber:(OCTToxGroupNumber)groupNumber
                  error:(NSError **)error
{
    Tox_Err_Group_Mod_Set_Role cError;
    bool result = tox_group_mod_set_role(self.tox, groupNumber, peerId, [self groupRoleToCRole:role], &cError);

    [self fillError:error withCErrorGroupModSetRole:cError];

    return (BOOL)result;
}

- (uint32_t)groupPeerCountForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Peer_Query cError;
    uint32_t count = tox_group_peer_count(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group peer count"
                                   failureReason:@"Group not found"];
        }
        return 0;
    }

    return count;
}

- (uint32_t)groupOfflinePeerCountForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Peer_Query cError;
    uint32_t count = tox_group_offline_peer_count(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group offline peer count"
                                   failureReason:@"Group not found"];
        }
        return 0;
    }

    return count;
}

/// KHANDAQ (0.2.69, group message wakes): GC_MAX_SAVED_PEERS of toxcore's group_common.h, which tox.h does not export.
static const uint32_t kOCTToxGroupSavedPeerSlots = 100;

- (NSArray<NSString *> *)groupSavedPeerPublicKeyHexesForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    NSMutableArray<NSString *> *keys = [NSMutableArray array];

    // KHANDAQ (0.2.69, group message wakes): toxcore checks a slot number against GC_MAX_SAVED_PEERS with `>`, so
    // slot 100 would be read past the end of its array: only 0..99 are asked.
    for (uint32_t slot = 0; slot < kOCTToxGroupSavedPeerSlots; slot++) {
        uint8_t publicKey[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
        Tox_Err_Group_Peer_Query cError;

        if (tox_group_savedpeer_get_public_key(self.tox, groupNumber, slot, publicKey, &cError)) {
            [keys addObject:[OCTTox binToHexString:publicKey length:TOX_GROUP_PEER_PUBLIC_KEY_SIZE]];
        }
        else if (cError == TOX_ERR_GROUP_PEER_QUERY_GROUP_NOT_FOUND) {
            if (error) {
                *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                         description:@"Cannot query group saved peers"
                                       failureReason:@"Group not found"];
            }
            return @[];
        }
    }

    return keys;
}

- (NSArray<NSDictionary *> *)groupPeersForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block BOOL found = NO;
    __block NSMutableArray *result = nil;

    // KHANDAQ (24.12.2026): the count, the copy and each peer's name and role together on the tox queue, as
    // groupPeerIdsForGroupNumber:error: reads them: a peer that tox_iterate confirms between the count and the copy
    // was written past the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_Peer_Query cError;
        const uint32_t count = _tox_group_peer_count(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
            return;
        }
        found = YES;
        if (count == 0) {
            return;
        }

        uint32_t *peerlist = calloc(count, sizeof(uint32_t));

        if (! peerlist) {
            return;
        }

        _tox_group_get_peerlist(self.tox, groupNumber, peerlist, &cError);

        if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
            found = NO;
            free(peerlist);
            return;
        }

        result = [NSMutableArray arrayWithCapacity:count];

        for (uint32_t i = 0; i < count; i++) {
            uint32_t peerId = peerlist[i];
            Tox_Err_Group_Peer_Query nameError;
            size_t nameSize = tox_group_peer_get_name_size(self.tox, groupNumber, peerId, &nameError);
            NSString *name = @"";

            if (nameError == TOX_ERR_GROUP_PEER_QUERY_OK && nameSize > 0) {
                uint8_t *nameBytes = calloc(nameSize, sizeof(uint8_t));

                if (nameBytes) {
                    if (tox_group_peer_get_name(self.tox, groupNumber, peerId, nameBytes, &nameError)) {
                        name = OCTToxStringFromUTF8BytesLossy(nameBytes, nameSize);
                    }

                    free(nameBytes);
                }
            }

            if (name.length == 0) {
                name = [NSString stringWithFormat:@"Peer %u", peerId];
            }

            Tox_Err_Group_Peer_Query roleError;
            Tox_Group_Role cRole = tox_group_peer_get_role(self.tox, groupNumber, peerId, &roleError);
            OCTToxGroupRole role = roleError == TOX_ERR_GROUP_PEER_QUERY_OK
                ? [self groupRoleFromCRole:cRole]
                : OCTToxGroupRoleUser;

            [result addObject:@{
                @"peerId" : @(peerId),
                @"name" : name,
                @"role" : @(role),
            }];
        }

        free(peerlist);
    }];

    if (! found && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                 description:@"Cannot query group peer list"
                               failureReason:@"Group not found"];
    }
    return result ?: @[];
}

- (NSArray<NSNumber *> *)groupPeerIdsForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block BOOL found = NO;
    __block NSMutableArray<NSNumber *> *result = nil;

    // A peer that tox_iterate confirms between the count and the copy would not fit the copy: both run on its queue.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_Peer_Query cError;
        const uint32_t count = _tox_group_peer_count(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_PEER_QUERY_OK) {
            return;
        }
        found = YES;
        result = [NSMutableArray arrayWithCapacity:count];
        if (count == 0) {
            return;
        }

        uint32_t *peerlist = calloc(count, sizeof(uint32_t));

        if (! peerlist) {
            return;
        }
        _tox_group_get_peerlist(self.tox, groupNumber, peerlist, &cError);
        if (cError == TOX_ERR_GROUP_PEER_QUERY_OK) {
            for (uint32_t i = 0; i < count; i++) {
                [result addObject:@(peerlist[i])];
            }
        }
        free(peerlist);
    }];

    if (! found && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                 description:@"Cannot query group peer list"
                               failureReason:@"Group not found"];
    }
    return result ?: @[];
}

- (nullable NSString *)groupTopicForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block BOOL failed = NO;
    __block NSString *topic = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where tox_iterate writes the
    // topic a member sets, and groupSetTopic:groupNumber:error: ours: a longer topic between the two was written past
    // the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_State_Queries cError;
        size_t size = _tox_group_get_topic_size(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
            failed = YES;
            return;
        }
        if (size == 0) {
            return;
        }

        uint8_t *bytes = calloc(size, sizeof(uint8_t));

        if (! bytes) {
            return;
        }

        if (! _tox_group_get_topic(self.tox, groupNumber, bytes, &cError)) {
            failed = YES;
            free(bytes);
            return;
        }

        topic = [[NSString alloc] initWithBytes:bytes length:size encoding:NSUTF8StringEncoding];
        free(bytes);
    }];

    if (failed && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                 description:@"Cannot query group topic"
                               failureReason:@"Group not found"];
    }

    return topic;
}

// KHANDAQ (#15): authoritative, immutable NGC group name (tox_group_get_name). Distinct from the
// mutable topic. Used to keep chat.groupName correct in the list instead of falling back to the
// topic / a hex placeholder.
- (nullable NSString *)groupNameForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block BOOL failed = NO;
    __block NSString *name = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where tox_iterate writes the
    // name that the group's shared state brings: a name between the two was written past the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_State_Queries cError;
        size_t size = _tox_group_get_name_size(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
            failed = YES;
            return;
        }
        if (size == 0) {
            return;
        }

        uint8_t *bytes = calloc(size, sizeof(uint8_t));

        if (! bytes) {
            return;
        }

        if (! _tox_group_get_name(self.tox, groupNumber, bytes, &cError)) {
            failed = YES;
            free(bytes);
            return;
        }

        name = OCTToxStringFromUTF8BytesLossy(bytes, size);
        free(bytes);
    }];

    if (failed && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                 description:@"Cannot query group name"
                               failureReason:@"Group not found"];
    }

    return name;
}

- (BOOL)groupSetTopic:(NSString *)topic groupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    NSData *data = [topic dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data];
    __block Tox_Err_Group_Topic_Set cError = TOX_ERR_GROUP_TOPIC_SET_OK;
    __block bool result = false;

    // KHANDAQ (task 48, 24.12.2026): in a block of the tox queue, where the topic is read in one block
    // (groupTopicForGroupNumber:error:).
    [self performSyncBlockOnToxQueue:^{
        result = _tox_group_set_topic(self.tox, groupNumber, data.bytes, data.length, &cError);
    }];

    [self fillError:error withCErrorGroupTopicSet:cError];

    return (BOOL)result;
}

- (nullable NSString *)groupPasswordForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    __block NSString *password = nil;

    // KHANDAQ (task 48, 24.12.2026): the size and the copy in one block of the tox queue, where tox_iterate writes the
    // password the founder sets, and groupFounderSetPassword:groupNumber:error: ours: a longer password between the two
    // was written past the end of the copy.
    [self performSyncBlockOnToxQueue:^{
        Tox_Err_Group_State_Queries cError;
        size_t size = _tox_group_get_password_size(self.tox, groupNumber, &cError);

        if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK || size == 0) {
            return;
        }

        uint8_t *bytes = calloc(size, sizeof(uint8_t));

        if (! bytes) {
            return;
        }

        if (_tox_group_get_password(self.tox, groupNumber, bytes, &cError)) {
            password = [[NSString alloc] initWithBytes:bytes length:size encoding:NSUTF8StringEncoding];
        }
        free(bytes);
    }];

    return password;
}

- (BOOL)groupFounderSetPassword:(NSString *)password
                   groupNumber:(OCTToxGroupNumber)groupNumber
                         error:(NSError **)error
{
    NSData *data = password.length > 0 ? [password dataUsingEncoding:NSUTF8StringEncoding] : [NSData data];
    __block Tox_Err_Group_Founder_Set_Password cError = TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_OK;
    __block bool result = false;

    // KHANDAQ (task 48, 24.12.2026): in a block of the tox queue, where the password is read in one block
    // (groupPasswordForGroupNumber:error:).
    [self performSyncBlockOnToxQueue:^{
        result = _tox_group_founder_set_password(self.tox,
                                                 groupNumber,
                                                 data.length > 0 ? data.bytes : NULL,
                                                 data.length,
                                                 &cError);
    }];

    [self fillError:error withCErrorGroupFounderSetPassword:cError];

    return (BOOL)result;
}

- (OCTToxGroupTopicLock)groupTopicLockForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_State_Queries cError;
    Tox_Group_Topic_Lock lock = tox_group_get_topic_lock(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group topic lock"
                                   failureReason:@"Group not found"];
        }
        return OCTToxGroupTopicLockDisabled;
    }

    return [self groupTopicLockFromCLock:lock];
}

- (BOOL)groupFounderSetTopicLock:(OCTToxGroupTopicLock)topicLock
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error
{
    Tox_Err_Group_Founder_Set_Topic_Lock cError;
    bool result = tox_group_founder_set_topic_lock(self.tox,
                                                   groupNumber,
                                                   [self groupTopicLockToCLock:topicLock],
                                                   &cError);

    [self fillError:error withCErrorGroupFounderSetTopicLock:cError];

    return (BOOL)result;
}

- (uint16_t)groupPeerLimitForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_State_Queries cError;
    uint16_t limit = tox_group_get_peer_limit(self.tox, groupNumber, &cError);

    if (cError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Cannot query group peer limit"
                                   failureReason:@"Group not found"];
        }
        return 0;
    }

    return limit;
}

- (BOOL)groupFounderSetPeerLimit:(uint16_t)peerLimit
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error
{
    Tox_Err_Group_Founder_Set_Peer_Limit cError;
    bool result = tox_group_founder_set_peer_limit(self.tox, groupNumber, peerLimit, &cError);

    [self fillError:error withCErrorGroupFounderSetPeerLimit:cError];

    return (BOOL)result;
}

- (BOOL)groupSendPrivateMessage:(NSString *)message
                           type:(OCTToxMessageType)type
                    groupNumber:(OCTToxGroupNumber)groupNumber
                         peerId:(uint32_t)peerId
                          error:(NSError **)error
{
    NSData *data = [message dataUsingEncoding:NSUTF8StringEncoding];

    if (! data || data.length == 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendPrivateMessageEmpty
                                     description:@"Cannot send group private message"
                                   failureReason:@"Message is empty"];
        }
        return NO;
    }

    Tox_Err_Group_Send_Private_Message cError;
    bool result = tox_group_send_private_message(self.tox,
                                                 groupNumber,
                                                 peerId,
                                                 [self cMessageTypeFromMessageType:type],
                                                 data.bytes,
                                                 data.length,
                                                 &cError);

    [self fillError:error withCErrorGroupSendPrivateMessage:cError];

    return (BOOL)result;
}

- (uint32_t)groupCount
{
    return tox_group_get_number_groups(self.tox);
}

- (NSArray<NSNumber *> *)groupNumbers
{
    uint32_t count = tox_group_get_number_groups(self.tox);

    if (count == 0) {
        return @[];
    }

    uint32_t *groupList = calloc(count, sizeof(uint32_t));
    tox_group_get_grouplist(self.tox, groupList);

    NSMutableArray<NSNumber *> *result = [NSMutableArray arrayWithCapacity:count];

    for (uint32_t i = 0; i < count; i++) {
        [result addObject:@(groupList[i])];
    }

    free(groupList);
    return result;
}

- (BOOL)groupReconnectWithGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    Tox_Err_Group_Reconnect cError;
    bool result = tox_group_reconnect(self.tox, groupNumber, &cError);

    if (! result && error) {
        *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageFailSend
                                 description:@"Cannot reconnect group"
                               failureReason:@"Group reconnect failed"];
    }

    OCTLogInfo(@"groupReconnect group=%u result=%d", groupNumber, result);

    return (BOOL)result;
}

#pragma mark -  Private methods

- (BOOL)idleIterationAllowed
{
    return atomic_load(&_idleIterationFlag);
}

- (void)setIdleIterationAllowed:(BOOL)allowed
{
    const bool was = atomic_exchange(&_idleIterationFlag, (bool)allowed);

    if (was != (bool)allowed) {
        OCTLogInfo(@"idle iteration %@", allowed ? @"allowed" : @"off");
    }
    // KHANDAQ (PWR-01): leaving the idle pace does not wait for what is left of the idle gap.
    if (was && ! allowed) {
        [self setTheTimerAgainNow];
    }
}

/// KHANDAQ (task 10, power P5; PWR-01): the core reported an event: tox_iterate goes at toxcore's pace for
/// kOCTToxEventHoldMs. On the tox queue, from the callbacks; the run they come in sets the timer at its end.
- (void)noteCoreEvent
{
    [self noteCoreEventAtNs:OCTToxEventClockNs()];
}

- (void)noteCoreEventAtNs:(uint64_t)atNs
{
    atomic_store_explicit(&_coreEventAtNs, atNs, memory_order_relaxed);
}

/// KHANDAQ (PWR-01): the pace got faster outside a run: the timer is set again on the tox queue, after what waits
/// there, so the next run comes after toxcore's gap and not after what is left of the idle one (Android's
/// IterateSleeper.wake).
- (void)setTheTimerAgainNow
{
    dispatch_queue_t queue = self.toxQueue;

    if (! queue) {
        return;
    }
    __weak OCTTox *weakSelf = self;
    dispatch_async(queue, ^{
        OCTTox *strongSelf = weakSelf;

        if (strongSelf.timer) {
            [strongSelf updateTimerIntervalIfNeeded];
        }
    });
}

- (void)holdToxcorePace
{
    [self noteCoreEventAtNs:OCTToxEventClockNs()];
    [self setTheTimerAgainNow];
}

- (uint32_t)iterationIntervalMs
{
    const uint64_t eventAtNs = atomic_load_explicit(&_coreEventAtNs, memory_order_relaxed);

    return OCTToxIterationIntervalMs(tox_iteration_interval(self.tox),
                                     atomic_load(&_idleIterationFlag),
                                     OCTToxEventHolds(eventAtNs, OCTToxEventClockNs()));
}

- (void)updateTimerIntervalIfNeeded
{
    uint64_t nextIterate = (uint64_t)[self iterationIntervalMs] * USEC_PER_SEC;

    if (self.previousIterate == nextIterate) {
        return;
    }

    self.previousIterate = nextIterate;
    dispatch_source_set_timer(self.timer,
                              dispatch_walltime(NULL, nextIterate),
                              nextIterate,
                              OCTToxTimerLeewayNs(nextIterate));
}

- (void)setupCFunctions
{
    _tox_self_get_public_key = tox_self_get_public_key;
    _tox_file_send = tox_file_send;
    _tox_group_peer_count = tox_group_peer_count;
    _tox_group_get_peerlist = tox_group_get_peerlist;
    _tox_friend_get_name_size = tox_friend_get_name_size;
    _tox_friend_get_name = tox_friend_get_name;
    _tox_friend_get_status_message_size = tox_friend_get_status_message_size;
    _tox_friend_get_status_message = tox_friend_get_status_message;
    _tox_group_get_topic_size = tox_group_get_topic_size;
    _tox_group_get_topic = tox_group_get_topic;
    _tox_group_get_name_size = tox_group_get_name_size;
    _tox_group_get_name = tox_group_get_name;
    _tox_group_get_password_size = tox_group_get_password_size;
    _tox_group_get_password = tox_group_get_password;
    _tox_group_self_get_name_size = tox_group_self_get_name_size;
    _tox_group_self_get_name = tox_group_self_get_name;
    _tox_group_self_set_name = tox_group_self_set_name;
    _tox_group_set_topic = tox_group_set_topic;
    _tox_group_founder_set_password = tox_group_founder_set_password;
}

- (void)setupCallbacks
{
    tox_callback_self_connection_status(_tox, connectionStatusCallback);
    tox_callback_friend_name(_tox, friendNameCallback);
    tox_callback_friend_status_message(_tox, friendStatusMessageCallback);
    tox_callback_friend_status(_tox, friendStatusCallback);
    tox_callback_friend_connection_status(_tox, friendConnectionStatusCallback);
    tox_callback_friend_typing(_tox, friendTypingCallback);
    tox_callback_friend_read_receipt(_tox, friendReadReceiptCallback);
    tox_callback_friend_request(_tox, friendRequestCallback);
    tox_callback_friend_message(_tox, friendMessageCallback);
    tox_callback_friend_lossless_packet(_tox, friendLosslessPacketCallback);
    tox_callback_file_recv_control(_tox, fileReceiveControlCallback);
    tox_callback_file_chunk_request(_tox, fileChunkRequestCallback);
    tox_callback_file_recv(_tox, fileReceiveCallback);
    tox_callback_file_recv_chunk(_tox, fileReceiveChunkCallback);
    tox_callback_group_message(_tox, groupMessageCallback);
    tox_callback_group_connection_status(_tox, groupConnectionStatusCallback);
    tox_callback_group_peer_join(_tox, groupPeerJoinCallback);
    tox_callback_group_peer_name(_tox, groupPeerNameCallback);
    tox_callback_group_invite(_tox, groupInviteCallback);
    tox_callback_group_peer_exit(_tox, groupPeerExitCallback);
    tox_callback_group_custom_packet(_tox, groupCustomPacketCallback);
    tox_callback_group_custom_private_packet(_tox, groupCustomPrivatePacketCallback);
    tox_callback_group_moderation(_tox, groupModerationCallback);
    tox_callback_group_topic(_tox, groupTopicCallback);
    tox_callback_group_password(_tox, groupPasswordCallback);
    tox_callback_group_topic_lock(_tox, groupTopicLockCallback);
    tox_callback_group_peer_limit(_tox, groupPeerLimitCallback);
    tox_callback_group_privacy_state(_tox, groupPrivacyStateCallback);
    tox_callback_group_voice_state(_tox, groupVoiceStateCallback);
    tox_callback_group_join_fail(_tox, groupJoinFailCallback);
    tox_callback_group_private_message(_tox, groupPrivateMessageCallback);
}

- (OCTToxUserStatus)userStatusFromCUserStatus:(TOX_USER_STATUS)cStatus
{
    switch (cStatus) {
        case TOX_USER_STATUS_NONE:
            return OCTToxUserStatusNone;
        case TOX_USER_STATUS_AWAY:
            return OCTToxUserStatusAway;
        case TOX_USER_STATUS_BUSY:
            return OCTToxUserStatusBusy;
    }
}

- (OCTToxConnectionStatus)userConnectionStatusFromCUserStatus:(TOX_CONNECTION)cStatus
{
    switch (cStatus) {
        case TOX_CONNECTION_NONE:
            return OCTToxConnectionStatusNone;
        case TOX_CONNECTION_TCP:
            return OCTToxConnectionStatusTCP;
        case TOX_CONNECTION_UDP:
            return OCTToxConnectionStatusUDP;
    }
}

- (OCTToxMessageType)messageTypeFromCMessageType:(TOX_MESSAGE_TYPE)cType
{
    switch (cType) {
        case TOX_MESSAGE_TYPE_NORMAL:
            return OCTToxMessageTypeNormal;
        case TOX_MESSAGE_TYPE_ACTION:
            return OCTToxMessageTypeAction;
        default:
            return OCTToxMessageTypeNormal;
    }
}

- (Tox_Message_Type)cMessageTypeFromMessageType:(OCTToxMessageType)type
{
    switch (type) {
        case OCTToxMessageTypeNormal:
            return TOX_MESSAGE_TYPE_NORMAL;
        case OCTToxMessageTypeAction:
            return TOX_MESSAGE_TYPE_ACTION;
        case OCTToxMessageTypeHighlevelack:
            return TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK;
    }
}

- (OCTToxGroupPrivacyState)groupPrivacyStateFromCPrivacyState:(Tox_Group_Privacy_State)cState
{
    switch (cState) {
        case TOX_GROUP_PRIVACY_STATE_PUBLIC:
            return OCTToxGroupPrivacyStatePublic;
        case TOX_GROUP_PRIVACY_STATE_PRIVATE:
            return OCTToxGroupPrivacyStatePrivate;
    }
}

- (Tox_Group_Privacy_State)cPrivacyStateFromGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState
{
    switch (privacyState) {
        case OCTToxGroupPrivacyStatePublic:
            return TOX_GROUP_PRIVACY_STATE_PUBLIC;
        case OCTToxGroupPrivacyStatePrivate:
            return TOX_GROUP_PRIVACY_STATE_PRIVATE;
    }
}

- (OCTToxGroupVoiceState)groupVoiceStateFromCVoiceState:(Tox_Group_Voice_State)cState
{
    switch (cState) {
        case TOX_GROUP_VOICE_STATE_ALL:
            return OCTToxGroupVoiceStateAll;
        case TOX_GROUP_VOICE_STATE_MODERATOR:
            return OCTToxGroupVoiceStateModerator;
        case TOX_GROUP_VOICE_STATE_FOUNDER:
            return OCTToxGroupVoiceStateFounder;
    }
}

- (Tox_Group_Voice_State)cVoiceStateFromGroupVoiceState:(OCTToxGroupVoiceState)voiceState
{
    switch (voiceState) {
        case OCTToxGroupVoiceStateAll:
            return TOX_GROUP_VOICE_STATE_ALL;
        case OCTToxGroupVoiceStateModerator:
            return TOX_GROUP_VOICE_STATE_MODERATOR;
        case OCTToxGroupVoiceStateFounder:
            return TOX_GROUP_VOICE_STATE_FOUNDER;
    }
}

- (OCTToxGroupJoinFail)groupJoinFailFromCFail:(Tox_Group_Join_Fail)cFail
{
    switch (cFail) {
        case TOX_GROUP_JOIN_FAIL_PEER_LIMIT:
            return OCTToxGroupJoinFailPeerLimit;
        case TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD:
            return OCTToxGroupJoinFailInvalidPassword;
        case TOX_GROUP_JOIN_FAIL_UNKNOWN:
            return OCTToxGroupJoinFailUnknown;
    }
}

- (OCTToxGroupExitType)groupExitTypeFromCExitType:(Tox_Group_Exit_Type)cType
{
    switch (cType) {
        case TOX_GROUP_EXIT_TYPE_QUIT:
            return OCTToxGroupExitTypeQuit;
        case TOX_GROUP_EXIT_TYPE_TIMEOUT:
            return OCTToxGroupExitTypeTimeout;
        case TOX_GROUP_EXIT_TYPE_DISCONNECTED:
            return OCTToxGroupExitTypeDisconnected;
        case TOX_GROUP_EXIT_TYPE_SELF_DISCONNECTED:
            return OCTToxGroupExitTypeSelfDisconnected;
        case TOX_GROUP_EXIT_TYPE_KICK:
            return OCTToxGroupExitTypeKick;
        case TOX_GROUP_EXIT_TYPE_SYNC_ERROR:
            return OCTToxGroupExitTypeSyncError;
    }
}

- (OCTToxGroupRole)groupRoleFromCRole:(Tox_Group_Role)cRole
{
    switch (cRole) {
        case TOX_GROUP_ROLE_FOUNDER:
            return OCTToxGroupRoleFounder;
        case TOX_GROUP_ROLE_MODERATOR:
            return OCTToxGroupRoleModerator;
        case TOX_GROUP_ROLE_USER:
            return OCTToxGroupRoleUser;
        case TOX_GROUP_ROLE_OBSERVER:
            return OCTToxGroupRoleObserver;
    }
}

- (Tox_Group_Role)groupRoleToCRole:(OCTToxGroupRole)role
{
    switch (role) {
        case OCTToxGroupRoleFounder:
            return TOX_GROUP_ROLE_FOUNDER;
        case OCTToxGroupRoleModerator:
            return TOX_GROUP_ROLE_MODERATOR;
        case OCTToxGroupRoleUser:
            return TOX_GROUP_ROLE_USER;
        case OCTToxGroupRoleObserver:
            return TOX_GROUP_ROLE_OBSERVER;
    }
}

- (OCTToxGroupModEvent)groupModEventFromCEvent:(Tox_Group_Mod_Event)cEvent
{
    switch (cEvent) {
        case TOX_GROUP_MOD_EVENT_KICK:
            return OCTToxGroupModEventKick;
        case TOX_GROUP_MOD_EVENT_OBSERVER:
            return OCTToxGroupModEventObserver;
        case TOX_GROUP_MOD_EVENT_USER:
            return OCTToxGroupModEventUser;
        case TOX_GROUP_MOD_EVENT_MODERATOR:
            return OCTToxGroupModEventModerator;
    }
}

- (OCTToxGroupTopicLock)groupTopicLockFromCLock:(Tox_Group_Topic_Lock)cLock
{
    switch (cLock) {
        case TOX_GROUP_TOPIC_LOCK_ENABLED:
            return OCTToxGroupTopicLockEnabled;
        case TOX_GROUP_TOPIC_LOCK_DISABLED:
            return OCTToxGroupTopicLockDisabled;
    }
}

- (Tox_Group_Topic_Lock)groupTopicLockToCLock:(OCTToxGroupTopicLock)topicLock
{
    switch (topicLock) {
        case OCTToxGroupTopicLockEnabled:
            return TOX_GROUP_TOPIC_LOCK_ENABLED;
        case OCTToxGroupTopicLockDisabled:
            return TOX_GROUP_TOPIC_LOCK_DISABLED;
    }
}

- (OCTToxFileControl)fileControlFromCFileControl:(TOX_FILE_CONTROL)cControl
{
    switch (cControl) {
        case TOX_FILE_CONTROL_RESUME:
            return OCTToxFileControlResume;
        case TOX_FILE_CONTROL_PAUSE:
            return OCTToxFileControlPause;
        case TOX_FILE_CONTROL_CANCEL:
            return OCTToxFileControlCancel;
    }
}

- (BOOL)fillError:(NSError **)error withCErrorInit:(TOX_ERR_NEW)cError
{
    if (! error || (cError == TOX_ERR_NEW_OK)) {
        return NO;
    }

    OCTToxErrorInitCode code = OCTToxErrorInitCodeUnknown;
    NSString *description = @"Cannot initialize Tox";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_NEW_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_NEW_NULL:
            code = OCTToxErrorInitCodeUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_NEW_MALLOC:
            code = OCTToxErrorInitCodeMemoryError;
            failureReason = @"Not enough memory";
            break;
        case TOX_ERR_NEW_PORT_ALLOC:
            code = OCTToxErrorInitCodePortAlloc;
            failureReason = @"Cannot bint to a port";
            break;
        case TOX_ERR_NEW_PROXY_BAD_TYPE:
            code = OCTToxErrorInitCodeProxyBadType;
            failureReason = @"Proxy type is invalid";
            break;
        case TOX_ERR_NEW_PROXY_BAD_HOST:
            code = OCTToxErrorInitCodeProxyBadHost;
            failureReason = @"Proxy host is invalid";
            break;
        case TOX_ERR_NEW_PROXY_BAD_PORT:
            code = OCTToxErrorInitCodeProxyBadPort;
            failureReason = @"Proxy port is invalid";
            break;
        case TOX_ERR_NEW_PROXY_NOT_FOUND:
            code = OCTToxErrorInitCodeProxyNotFound;
            failureReason = @"Proxy host could not be resolved";
            break;
        case TOX_ERR_NEW_LOAD_ENCRYPTED:
            code = OCTToxErrorInitCodeEncrypted;
            failureReason = @"Tox save is encrypted";
            break;
        case TOX_ERR_NEW_LOAD_BAD_FORMAT:
            code = OCTToxErrorInitCodeLoadBadFormat;
            failureReason = @"Tox save is corrupted";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorBootstrap:(TOX_ERR_BOOTSTRAP)cError
{
    if (! error || (cError == TOX_ERR_BOOTSTRAP_OK)) {
        return NO;
    }

    OCTToxErrorBootstrapCode code = OCTToxErrorBootstrapCodeUnknown;
    NSString *description = @"Cannot bootstrap with specified node";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_BOOTSTRAP_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_BOOTSTRAP_NULL:
            code = OCTToxErrorBootstrapCodeUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_BOOTSTRAP_BAD_HOST:
            code = OCTToxErrorBootstrapCodeBadHost;
            failureReason = @"The host could not be resolved to an IP address, or the IP address passed was invalid";
            break;
        case TOX_ERR_BOOTSTRAP_BAD_PORT:
            code = OCTToxErrorBootstrapCodeBadPort;
            failureReason = @"The port passed was invalid";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendAdd:(TOX_ERR_FRIEND_ADD)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_ADD_OK)) {
        return NO;
    }

    OCTToxErrorFriendAdd code = OCTToxErrorFriendAddUnknown;
    NSString *description = @"Cannot add friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_ADD_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_ADD_NULL:
            code = OCTToxErrorFriendAddUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FRIEND_ADD_TOO_LONG:
            code = OCTToxErrorFriendAddTooLong;
            failureReason = @"The message is too long";
            break;
        case TOX_ERR_FRIEND_ADD_NO_MESSAGE:
            code = OCTToxErrorFriendAddNoMessage;
            failureReason = @"No message specified";
            break;
        case TOX_ERR_FRIEND_ADD_OWN_KEY:
            code = OCTToxErrorFriendAddOwnKey;
            failureReason = @"Cannot add own address";
            break;
        case TOX_ERR_FRIEND_ADD_ALREADY_SENT:
            code = OCTToxErrorFriendAddAlreadySent;
            failureReason = @"The request was already sent";
            break;
        case TOX_ERR_FRIEND_ADD_BAD_CHECKSUM:
            code = OCTToxErrorFriendAddBadChecksum;
            failureReason = @"Bad checksum";
            break;
        case TOX_ERR_FRIEND_ADD_SET_NEW_NOSPAM:
            code = OCTToxErrorFriendAddSetNewNospam;
            failureReason = @"The no spam value is outdated";
            break;
        case TOX_ERR_FRIEND_ADD_MALLOC:
            code = OCTToxErrorFriendAddMalloc;
            failureReason = nil;
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendDelete:(TOX_ERR_FRIEND_DELETE)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_DELETE_OK)) {
        return NO;
    }

    OCTToxErrorFriendDelete code = OCTToxErrorFriendDeleteNotFound;
    NSString *description = @"Cannot delete friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_DELETE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_DELETE_FRIEND_NOT_FOUND:
            code = OCTToxErrorFriendDeleteNotFound;
            failureReason = @"Friend not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendByPublicKey:(TOX_ERR_FRIEND_BY_PUBLIC_KEY)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_BY_PUBLIC_KEY_OK)) {
        return NO;
    }

    OCTToxErrorFriendByPublicKey code = OCTToxErrorFriendByPublicKeyUnknown;
    NSString *description = @"Cannot get friend by public key";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_BY_PUBLIC_KEY_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_BY_PUBLIC_KEY_NULL:
            code = OCTToxErrorFriendByPublicKeyUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FRIEND_BY_PUBLIC_KEY_NOT_FOUND:
            code = OCTToxErrorFriendByPublicKeyNotFound;
            failureReason = @"No friend with the given Public Key exists on the friend list";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendGetPublicKey:(TOX_ERR_FRIEND_GET_PUBLIC_KEY)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_GET_PUBLIC_KEY_OK)) {
        return NO;
    }

    OCTToxErrorFriendGetPublicKey code = OCTToxErrorFriendGetPublicKeyFriendNotFound;
    NSString *description = @"Cannot get public key of a friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_GET_PUBLIC_KEY_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_GET_PUBLIC_KEY_FRIEND_NOT_FOUND:
            code = OCTToxErrorFriendGetPublicKeyFriendNotFound;
            failureReason = @"Friend not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorSetInfo:(TOX_ERR_SET_INFO)cError
{
    if (! error || (cError == TOX_ERR_SET_INFO_OK)) {
        return NO;
    }

    OCTToxErrorSetInfoCode code = OCTToxErrorSetInfoCodeUnknow;
    NSString *description = @"Cannot set user info";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_SET_INFO_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_SET_INFO_NULL:
            code = OCTToxErrorSetInfoCodeUnknow;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_SET_INFO_TOO_LONG:
            code = OCTToxErrorSetInfoCodeTooLong;
            failureReason = @"Specified string is too long";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendGetLastOnline:(TOX_ERR_FRIEND_GET_LAST_ONLINE)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_GET_LAST_ONLINE_OK)) {
        return NO;
    }

    OCTToxErrorFriendGetLastOnline code;
    NSString *description = @"Cannot get last online of a friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_GET_LAST_ONLINE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_GET_LAST_ONLINE_FRIEND_NOT_FOUND:
            code = OCTToxErrorFriendGetLastOnlineFriendNotFound;
            failureReason = @"Friend not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendQuery:(TOX_ERR_FRIEND_QUERY)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_QUERY_OK)) {
        return NO;
    }

    OCTToxErrorFriendQuery code = OCTToxErrorFriendQueryUnknown;
    NSString *description = @"Cannot perform friend query";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_QUERY_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_QUERY_NULL:
            code = OCTToxErrorFriendQueryUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND:
            code = OCTToxErrorFriendQueryFriendNotFound;
            failureReason = @"Friend not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorSetTyping:(TOX_ERR_SET_TYPING)cError
{
    if (! error || (cError == TOX_ERR_SET_TYPING_OK)) {
        return NO;
    }

    OCTToxErrorSetTyping code = OCTToxErrorSetTypingFriendNotFound;
    NSString *description = @"Cannot set typing status for a friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_SET_TYPING_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_SET_TYPING_FRIEND_NOT_FOUND:
            code = OCTToxErrorSetTypingFriendNotFound;
            failureReason = @"Friend not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFriendSendMessage:(TOX_ERR_FRIEND_SEND_MESSAGE)cError
{
    if (! error || (cError == TOX_ERR_FRIEND_SEND_MESSAGE_OK)) {
        return NO;
    }

    OCTToxErrorFriendSendMessage code = OCTToxErrorFriendSendMessageUnknown;
    NSString *description = @"Cannot send message to a friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FRIEND_SEND_MESSAGE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FRIEND_SEND_MESSAGE_NULL:
            code = OCTToxErrorFriendSendMessageUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND:
            code = OCTToxErrorFriendSendMessageFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED:
            code = OCTToxErrorFriendSendMessageFriendNotConnected;
            failureReason = @"Friend not connected";
            break;
        case TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ:
            code = OCTToxErrorFriendSendMessageAlloc;
            failureReason = @"Allocation error";
            break;
        case TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG:
            code = OCTToxErrorFriendSendMessageTooLong;
            failureReason = @"Message is too long";
            break;
        case TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY:
            code = OCTToxErrorFriendSendMessageEmpty;
            failureReason = @"Message is empty";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFileControl:(TOX_ERR_FILE_CONTROL)cError
{
    if (! error || (cError == TOX_ERR_FILE_CONTROL_OK)) {
        return NO;
    }

    OCTToxErrorFileControl code;
    NSString *description = @"Cannot send file control to a friend";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FILE_CONTROL_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FILE_CONTROL_FRIEND_NOT_FOUND:
            code = OCTToxErrorFileControlFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FILE_CONTROL_FRIEND_NOT_CONNECTED:
            code = OCTToxErrorFileControlFriendNotConnected;
            failureReason = @"Friend is not connected";
            break;
        case TOX_ERR_FILE_CONTROL_NOT_FOUND:
            code = OCTToxErrorFileControlNotFound;
            failureReason = @"No file transfer with given file number found";
            break;
        case TOX_ERR_FILE_CONTROL_NOT_PAUSED:
            code = OCTToxErrorFileControlNotPaused;
            failureReason = @"Resume was send, but file transfer if running normally";
            break;
        case TOX_ERR_FILE_CONTROL_DENIED:
            code = OCTToxErrorFileControlDenied;
            failureReason = @"Cannot resume, file transfer was paused by the other party.";
            break;
        case TOX_ERR_FILE_CONTROL_ALREADY_PAUSED:
            code = OCTToxErrorFileControlAlreadyPaused;
            failureReason = @"File is already paused";
            break;
        case TOX_ERR_FILE_CONTROL_SENDQ:
            code = OCTToxErrorFileControlSendq;
            failureReason = @"Packet queue is full";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFileSeek:(TOX_ERR_FILE_SEEK)cError
{
    if (! error || (cError == TOX_ERR_FILE_SEEK_OK)) {
        return NO;
    }

    OCTToxErrorFileSeek code;
    NSString *description = @"Cannot perform file seek";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FILE_SEEK_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FILE_SEEK_FRIEND_NOT_FOUND:
            code = OCTToxErrorFileSeekFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FILE_SEEK_FRIEND_NOT_CONNECTED:
            code = OCTToxErrorFileSeekFriendNotConnected;
            failureReason = @"Friend is not connected";
            break;
        case TOX_ERR_FILE_SEEK_NOT_FOUND:
            code = OCTToxErrorFileSeekNotFound;
            failureReason = @"No file transfer with given file number found";
            break;
        case TOX_ERR_FILE_SEEK_DENIED:
            code = OCTToxErrorFileSeekDenied;
            failureReason = @"File was not in a state where it could be seeked";
            break;
        case TOX_ERR_FILE_SEEK_INVALID_POSITION:
            code = OCTToxErrorFileSeekInvalidPosition;
            failureReason = @"Seek position was invalid";
            break;
        case TOX_ERR_FILE_SEEK_SENDQ:
            code = OCTToxErrorFileSeekSendq;
            failureReason = @"Packet queue is full";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFileGet:(TOX_ERR_FILE_GET)cError
{
    if (! error || (cError == TOX_ERR_FILE_GET_OK)) {
        return NO;
    }

    OCTToxErrorFileGet code;
    NSString *description = @"Cannot get file id";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FILE_GET_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FILE_GET_NULL:
            code = OCTToxErrorFileGetInternal;
            failureReason = @"Interval error";
            break;
        case TOX_ERR_FILE_GET_FRIEND_NOT_FOUND:
            code = OCTToxErrorFileGetFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FILE_GET_NOT_FOUND:
            code = OCTToxErrorFileGetNotFound;
            failureReason = @"No file transfer with given file number found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFileSend:(TOX_ERR_FILE_SEND)cError
{
    if (! error || (cError == TOX_ERR_FILE_SEND_OK)) {
        return NO;
    }

    OCTToxErrorFileSend code;
    NSString *description = @"Cannot send file";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FILE_SEND_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FILE_SEND_NULL:
            code = OCTToxErrorFileSendUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FILE_SEND_FRIEND_NOT_FOUND:
            code = OCTToxErrorFileSendFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FILE_SEND_FRIEND_NOT_CONNECTED:
            code = OCTToxErrorFileSendFriendNotConnected;
            failureReason = @"Friend not connected";
            break;
        case TOX_ERR_FILE_SEND_NAME_TOO_LONG:
            code = OCTToxErrorFileSendNameTooLong;
            failureReason = @"File name is too long";
            break;
        case TOX_ERR_FILE_SEND_TOO_MANY:
            code = OCTToxErrorFileSendTooMany;
            failureReason = @"Too many ongoing transfers with friend";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorFileSendChunk:(TOX_ERR_FILE_SEND_CHUNK)cError
{
    if (! error || (cError == TOX_ERR_FILE_SEND_CHUNK_OK)) {
        return NO;
    }

    OCTToxErrorFileSendChunk code;
    NSString *description = @"Cannot send chunk of file";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_FILE_SEND_CHUNK_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_FILE_SEND_CHUNK_NULL:
            code = OCTToxErrorFileSendChunkUnknown;
            failureReason = @"Unknown error occured";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_FOUND:
            code = OCTToxErrorFileSendChunkFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_CONNECTED:
            code = OCTToxErrorFileSendChunkFriendNotConnected;
            failureReason = @"Friend not connected";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_NOT_FOUND:
            code = OCTToxErrorFileSendChunkNotFound;
            failureReason = @"No file transfer with given file number found";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_NOT_TRANSFERRING:
            code = OCTToxErrorFileSendChunkNotTransferring;
            failureReason = @"Wrong file transferring state";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_INVALID_LENGTH:
            code = OCTToxErrorFileSendChunkInvalidLength;
            failureReason = @"Invalid chunk length";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_SENDQ:
            code = OCTToxErrorFileSendChunkSendq;
            failureReason = @"Packet queue is full";
            break;
        case TOX_ERR_FILE_SEND_CHUNK_WRONG_POSITION:
            code = OCTToxErrorFileSendChunkWrongPosition;
            failureReason = @"Wrong position in file";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupNew:(Tox_Err_Group_New)cError
{
    if (! error || (cError == TOX_ERR_GROUP_NEW_OK)) {
        return NO;
    }

    OCTToxErrorGroupNew code = OCTToxErrorGroupNewUnknown;
    NSString *description = @"Cannot create group";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_NEW_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_NEW_TOO_LONG:
            code = OCTToxErrorGroupNewTooLong;
            failureReason = @"Group or peer name is too long";
            break;
        case TOX_ERR_GROUP_NEW_EMPTY:
            code = OCTToxErrorGroupNewEmpty;
            failureReason = @"Group or peer name is empty";
            break;
        case TOX_ERR_GROUP_NEW_INIT:
            code = OCTToxErrorGroupNewInit;
            failureReason = @"Group failed to initialize";
            break;
        case TOX_ERR_GROUP_NEW_STATE:
            code = OCTToxErrorGroupNewState;
            failureReason = @"Group state failed to initialize";
            break;
        case TOX_ERR_GROUP_NEW_ANNOUNCE:
            code = OCTToxErrorGroupNewAnnounce;
            failureReason = @"Group failed to announce to the DHT";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupJoin:(Tox_Err_Group_Join)cError
{
    if (! error || (cError == TOX_ERR_GROUP_JOIN_OK)) {
        return NO;
    }

    OCTToxErrorGroupJoin code = OCTToxErrorGroupJoinUnknown;
    NSString *description = @"Cannot join group";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_JOIN_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_JOIN_INIT:
            code = OCTToxErrorGroupJoinInit;
            failureReason = @"Group failed to initialize";
            break;
        case TOX_ERR_GROUP_JOIN_BAD_CHAT_ID:
            code = OCTToxErrorGroupJoinBadChatId;
            failureReason = @"Invalid chat ID or duplicate group session";
            break;
        case TOX_ERR_GROUP_JOIN_EMPTY:
            code = OCTToxErrorGroupJoinEmpty;
            failureReason = @"Peer name is empty";
            break;
        case TOX_ERR_GROUP_JOIN_TOO_LONG:
            code = OCTToxErrorGroupJoinTooLong;
            failureReason = @"Peer name is too long";
            break;
        case TOX_ERR_GROUP_JOIN_PASSWORD:
            code = OCTToxErrorGroupJoinPassword;
            failureReason = @"Invalid group password";
            break;
        case TOX_ERR_GROUP_JOIN_CORE:
            code = OCTToxErrorGroupJoinCore;
            failureReason = @"Core error while joining group";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupInviteAccept:(Tox_Err_Group_Invite_Accept)cError
{
    if (! error || (cError == TOX_ERR_GROUP_INVITE_ACCEPT_OK)) {
        return NO;
    }

    OCTToxErrorGroupInviteAccept code = OCTToxErrorGroupInviteAcceptUnknown;
    NSString *description = @"Cannot accept group invite";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_INVITE_ACCEPT_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_INVITE_ACCEPT_BAD_INVITE:
            code = OCTToxErrorGroupInviteAcceptBadInvite;
            failureReason = @"Invite data is invalid or expired";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_INIT_FAILED:
            code = OCTToxErrorGroupInviteAcceptInitFailed;
            failureReason = @"Group failed to initialize";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_TOO_LONG:
            code = OCTToxErrorGroupInviteAcceptTooLong;
            failureReason = @"Peer name is too long";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_EMPTY:
            code = OCTToxErrorGroupInviteAcceptEmpty;
            failureReason = @"Peer name is empty";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_PASSWORD:
            code = OCTToxErrorGroupInviteAcceptPassword;
            failureReason = @"Invalid group password";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_CORE:
            code = OCTToxErrorGroupInviteAcceptCore;
            failureReason = @"Core error while accepting invite";
            break;
        case TOX_ERR_GROUP_INVITE_ACCEPT_FAIL_SEND:
            code = OCTToxErrorGroupInviteAcceptFailSend;
            failureReason = @"Invite accept packet failed to send";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupInviteFriend:(Tox_Err_Group_Invite_Friend)cError
{
    if (! error || (cError == TOX_ERR_GROUP_INVITE_FRIEND_OK)) {
        return NO;
    }

    OCTToxErrorGroupInviteFriend code = OCTToxErrorGroupInviteFriendUnknown;
    NSString *description = @"Cannot invite friend to group";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_INVITE_FRIEND_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_INVITE_FRIEND_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupInviteFriendGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_INVITE_FRIEND_FRIEND_NOT_FOUND:
            code = OCTToxErrorGroupInviteFriendFriendNotFound;
            failureReason = @"Friend not found";
            break;
        case TOX_ERR_GROUP_INVITE_FRIEND_INVITE_FAIL:
            code = OCTToxErrorGroupInviteFriendInviteFail;
            failureReason = @"Failed to create invite packet";
            break;
        case TOX_ERR_GROUP_INVITE_FRIEND_FAIL_SEND:
            code = OCTToxErrorGroupInviteFriendFailSend;
            failureReason = @"Invite packet failed to send";
            break;
        case TOX_ERR_GROUP_INVITE_FRIEND_DISCONNECTED:
            code = OCTToxErrorGroupInviteFriendDisconnected;
            failureReason = @"Group is disconnected";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupLeave:(Tox_Err_Group_Leave)cError
{
    if (! error || (cError == TOX_ERR_GROUP_LEAVE_OK)) {
        return NO;
    }

    OCTToxErrorGroupLeave code = OCTToxErrorGroupLeaveUnknown;
    NSString *description = @"Cannot leave group";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_LEAVE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_LEAVE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupLeaveGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_LEAVE_TOO_LONG:
            code = OCTToxErrorGroupLeaveTooLong;
            failureReason = @"Parting message is too long";
            break;
        case TOX_ERR_GROUP_LEAVE_FAIL_SEND:
            code = OCTToxErrorGroupLeaveFailSend;
            failureReason = @"Parting packet failed to send";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupSendMessage:(Tox_Err_Group_Send_Message)cError
{
    if (! error || (cError == TOX_ERR_GROUP_SEND_MESSAGE_OK)) {
        return NO;
    }

    OCTToxErrorGroupSendMessage code = OCTToxErrorGroupSendMessageUnknown;
    NSString *description = @"Cannot send group message";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_SEND_MESSAGE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_SEND_MESSAGE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupSendMessageGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_TOO_LONG:
            code = OCTToxErrorGroupSendMessageTooLong;
            failureReason = @"Message is too long";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_EMPTY:
            code = OCTToxErrorGroupSendMessageEmpty;
            failureReason = @"Message is empty";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_BAD_TYPE:
            code = OCTToxErrorGroupSendMessageBadType;
            failureReason = @"Invalid message type";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_PERMISSIONS:
            code = OCTToxErrorGroupSendMessagePermissions;
            failureReason = @"Insufficient permissions";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_FAIL_SEND:
            code = OCTToxErrorGroupSendMessageFailSend;
            failureReason = @"Packet failed to send";
            break;
        case TOX_ERR_GROUP_SEND_MESSAGE_DISCONNECTED:
            code = OCTToxErrorGroupSendMessageDisconnected;
            failureReason = @"Group is disconnected";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupSendCustomPacket:(Tox_Err_Group_Send_Custom_Packet)cError
{
    if (! error || (cError == TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK)) {
        return NO;
    }

    OCTToxErrorGroupSendCustomPacket code = OCTToxErrorGroupSendCustomPacketUnknown;
    NSString *description = @"Cannot send group custom packet";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupSendCustomPacketGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_TOO_LONG:
            code = OCTToxErrorGroupSendCustomPacketTooLong;
            failureReason = @"Packet is too long";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_EMPTY:
            code = OCTToxErrorGroupSendCustomPacketEmpty;
            failureReason = @"Packet is empty";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_PERMISSIONS:
            code = OCTToxErrorGroupSendCustomPacketPermissions;
            failureReason = @"Insufficient permissions";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_DISCONNECTED:
            code = OCTToxErrorGroupSendCustomPacketDisconnected;
            failureReason = @"Group is disconnected";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupSendCustomPrivatePacket:(Tox_Err_Group_Send_Custom_Private_Packet)cError
{
    if (! error || (cError == TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK)) {
        return NO;
    }

    OCTToxErrorGroupSendCustomPacket code = OCTToxErrorGroupSendCustomPacketUnknown;
    NSString *description = @"Cannot send group custom private packet";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupSendCustomPacketGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_TOO_LONG:
            code = OCTToxErrorGroupSendCustomPacketTooLong;
            failureReason = @"Packet is too long";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_EMPTY:
            code = OCTToxErrorGroupSendCustomPacketEmpty;
            failureReason = @"Packet is empty";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_PEER_NOT_FOUND:
            code = OCTToxErrorGroupSendCustomPacketGroupNotFound;
            failureReason = @"Peer not found";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_PERMISSIONS:
            code = OCTToxErrorGroupSendCustomPacketPermissions;
            failureReason = @"Insufficient permissions";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_FAIL_SEND:
            code = OCTToxErrorGroupSendCustomPacketUnknown;
            failureReason = @"Send failed";
            break;
        case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_DISCONNECTED:
            code = OCTToxErrorGroupSendCustomPacketDisconnected;
            failureReason = @"Group is disconnected";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupModKickPeer:(Tox_Err_Group_Mod_Kick_Peer)cError
{
    if (! error || (cError == TOX_ERR_GROUP_MOD_KICK_PEER_OK)) {
        return NO;
    }

    OCTToxErrorGroupKickPeer code = OCTToxErrorGroupKickPeerUnknown;
    NSString *description = @"Cannot kick group peer";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_MOD_KICK_PEER_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_MOD_KICK_PEER_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupKickPeerGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_MOD_KICK_PEER_PEER_NOT_FOUND:
            code = OCTToxErrorGroupKickPeerPeerNotFound;
            failureReason = @"Peer not found";
            break;
        case TOX_ERR_GROUP_MOD_KICK_PEER_PERMISSIONS:
            code = OCTToxErrorGroupKickPeerPermissions;
            failureReason = @"Insufficient permissions";
            break;
        case TOX_ERR_GROUP_MOD_KICK_PEER_FAIL_SEND:
            code = OCTToxErrorGroupKickPeerFailSend;
            failureReason = @"Kick failed to send";
            break;
        case TOX_ERR_GROUP_MOD_KICK_PEER_FAIL_ACTION:
            code = OCTToxErrorGroupKickPeerFailSend;
            failureReason = @"Kick action failed";
            break;
        case TOX_ERR_GROUP_MOD_KICK_PEER_SELF:
            code = OCTToxErrorGroupKickPeerPermissions;
            failureReason = @"Cannot kick yourself";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupModSetRole:(Tox_Err_Group_Mod_Set_Role)cError
{
    if (! error || (cError == TOX_ERR_GROUP_MOD_SET_ROLE_OK)) {
        return NO;
    }

    OCTToxErrorGroupSetRole code = OCTToxErrorGroupSetRoleUnknown;
    NSString *description = @"Cannot set group peer role";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_MOD_SET_ROLE_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_MOD_SET_ROLE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupSetRoleGroupNotFound;
            failureReason = @"Group not found";
            break;
        case TOX_ERR_GROUP_MOD_SET_ROLE_PEER_NOT_FOUND:
            code = OCTToxErrorGroupSetRolePeerNotFound;
            failureReason = @"Peer not found";
            break;
        case TOX_ERR_GROUP_MOD_SET_ROLE_PERMISSIONS:
            code = OCTToxErrorGroupSetRolePermissions;
            failureReason = @"Insufficient permissions";
            break;
        case TOX_ERR_GROUP_MOD_SET_ROLE_ASSIGNMENT:
            code = OCTToxErrorGroupSetRoleAssignment;
            failureReason = @"Invalid role assignment";
            break;
        case TOX_ERR_GROUP_MOD_SET_ROLE_FAIL_ACTION:
            code = OCTToxErrorGroupSetRoleFailAction;
            failureReason = @"Role change failed";
            break;
        case TOX_ERR_GROUP_MOD_SET_ROLE_SELF:
            code = OCTToxErrorGroupSetRoleSelf;
            failureReason = @"Cannot change your own role";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupTopicSet:(Tox_Err_Group_Topic_Set)cError
{
    if (! error || (cError == TOX_ERR_GROUP_TOPIC_SET_OK)) {
        return NO;
    }

    OCTToxErrorGroupTopicSet code = OCTToxErrorGroupTopicSetUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_TOPIC_SET_OK:
            return NO;
        case TOX_ERR_GROUP_TOPIC_SET_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupTopicSetGroupNotFound;
            break;
        case TOX_ERR_GROUP_TOPIC_SET_TOO_LONG:
            code = OCTToxErrorGroupTopicSetTooLong;
            break;
        case TOX_ERR_GROUP_TOPIC_SET_PERMISSIONS:
            code = OCTToxErrorGroupTopicSetPermissions;
            break;
        case TOX_ERR_GROUP_TOPIC_SET_FAIL_CREATE:
            code = OCTToxErrorGroupTopicSetFailCreate;
            break;
        case TOX_ERR_GROUP_TOPIC_SET_FAIL_SEND:
            code = OCTToxErrorGroupTopicSetFailSend;
            break;
        case TOX_ERR_GROUP_TOPIC_SET_DISCONNECTED:
            code = OCTToxErrorGroupTopicSetDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group topic"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupFounderSetPassword:(Tox_Err_Group_Founder_Set_Password)cError
{
    if (! error || (cError == TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_OK)) {
        return NO;
    }

    OCTToxErrorGroupFounderSetPassword code = OCTToxErrorGroupFounderSetPasswordUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_OK:
            return NO;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupFounderSetPasswordGroupNotFound;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_PERMISSIONS:
            code = OCTToxErrorGroupFounderSetPasswordPermissions;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_TOO_LONG:
            code = OCTToxErrorGroupFounderSetPasswordTooLong;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_FAIL_SEND:
            code = OCTToxErrorGroupFounderSetPasswordFailSend;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_MALLOC:
            code = OCTToxErrorGroupFounderSetPasswordMalloc;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_DISCONNECTED:
            code = OCTToxErrorGroupFounderSetPasswordDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group password"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupFounderSetTopicLock:(Tox_Err_Group_Founder_Set_Topic_Lock)cError
{
    if (! error || (cError == TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_OK)) {
        return NO;
    }

    OCTToxErrorGroupFounderSetTopicLock code = OCTToxErrorGroupFounderSetTopicLockUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_OK:
            return NO;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupFounderSetTopicLockGroupNotFound;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_INVALID:
            code = OCTToxErrorGroupFounderSetTopicLockInvalid;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_PERMISSIONS:
            code = OCTToxErrorGroupFounderSetTopicLockPermissions;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_FAIL_SET:
            code = OCTToxErrorGroupFounderSetTopicLockFailSet;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_FAIL_SEND:
            code = OCTToxErrorGroupFounderSetTopicLockFailSend;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_DISCONNECTED:
            code = OCTToxErrorGroupFounderSetTopicLockDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group topic lock"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupFounderSetPeerLimit:(Tox_Err_Group_Founder_Set_Peer_Limit)cError
{
    if (! error || (cError == TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_OK)) {
        return NO;
    }

    OCTToxErrorGroupFounderSetPeerLimit code = OCTToxErrorGroupFounderSetPeerLimitUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_OK:
            return NO;
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupFounderSetPeerLimitGroupNotFound;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_PERMISSIONS:
            code = OCTToxErrorGroupFounderSetPeerLimitPermissions;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_FAIL_SET:
            code = OCTToxErrorGroupFounderSetPeerLimitFailSet;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_FAIL_SEND:
            code = OCTToxErrorGroupFounderSetPeerLimitFailSend;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_DISCONNECTED:
            code = OCTToxErrorGroupFounderSetPeerLimitDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group peer limit"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupFounderSetVoiceState:(Tox_Err_Group_Founder_Set_Voice_State)cError
{
    if (! error || (cError == TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_OK)) {
        return NO;
    }

    OCTToxErrorGroupFounderSetVoiceState code = OCTToxErrorGroupFounderSetVoiceStateUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_OK:
            return NO;
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupFounderSetVoiceStateGroupNotFound;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_PERMISSIONS:
            code = OCTToxErrorGroupFounderSetVoiceStatePermissions;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_FAIL_SET:
            code = OCTToxErrorGroupFounderSetVoiceStateFailSet;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_FAIL_SEND:
            code = OCTToxErrorGroupFounderSetVoiceStateFailSend;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_DISCONNECTED:
            code = OCTToxErrorGroupFounderSetVoiceStateDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group voice state"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupFounderSetPrivacyState:(Tox_Err_Group_Founder_Set_Privacy_State)cError
{
    if (! error || (cError == TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_OK)) {
        return NO;
    }

    OCTToxErrorGroupFounderSetPrivacyState code = OCTToxErrorGroupFounderSetPrivacyStateUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_OK:
            return NO;
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupFounderSetPrivacyStateGroupNotFound;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_PERMISSIONS:
            code = OCTToxErrorGroupFounderSetPrivacyStatePermissions;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_FAIL_SET:
            code = OCTToxErrorGroupFounderSetPrivacyStateFailSet;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_FAIL_SEND:
            code = OCTToxErrorGroupFounderSetPrivacyStateFailSend;
            break;
        case TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_DISCONNECTED:
            code = OCTToxErrorGroupFounderSetPrivacyStateDisconnected;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot set group privacy state"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupSendPrivateMessage:(Tox_Err_Group_Send_Private_Message)cError
{
    if (! error || (cError == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_OK)) {
        return NO;
    }

    OCTToxErrorGroupSendPrivateMessage code = OCTToxErrorGroupSendPrivateMessageUnknown;

    switch (cError) {
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_OK:
            return NO;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupSendPrivateMessageGroupNotFound;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND:
            code = OCTToxErrorGroupSendPrivateMessagePeerNotFound;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_TOO_LONG:
            code = OCTToxErrorGroupSendPrivateMessageTooLong;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_EMPTY:
            code = OCTToxErrorGroupSendPrivateMessageEmpty;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PERMISSIONS:
            code = OCTToxErrorGroupSendPrivateMessagePeerNotFound;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_FAIL_SEND:
            code = OCTToxErrorGroupSendPrivateMessageFailSend;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_DISCONNECTED:
            code = OCTToxErrorGroupSendPrivateMessageDisconnected;
            break;
        case TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_BAD_TYPE:
            code = OCTToxErrorGroupSendPrivateMessageBadType;
            break;
    }

    *error = [OCTTox createErrorWithCode:code
                             description:@"Cannot send group private message"
                           failureReason:nil];
    return YES;
}

- (BOOL)fillError:(NSError **)error withCErrorGroupStateQueries:(Tox_Err_Group_State_Queries)cError
{
    if (! error || (cError == TOX_ERR_GROUP_STATE_QUERIES_OK)) {
        return NO;
    }

    OCTToxErrorGroupStateQueries code = OCTToxErrorGroupStateQueriesUnknown;
    NSString *description = @"Cannot query group state";
    NSString *failureReason = nil;

    switch (cError) {
        case TOX_ERR_GROUP_STATE_QUERIES_OK:
            NSAssert(NO, @"We shouldn't be here");
            return NO;
        case TOX_ERR_GROUP_STATE_QUERIES_GROUP_NOT_FOUND:
            code = OCTToxErrorGroupStateQueriesGroupNotFound;
            failureReason = @"Group not found";
            break;
    }

    *error = [OCTTox createErrorWithCode:code description:description failureReason:failureReason];

    return YES;
}

+ (NSError *)createErrorWithCode:(NSUInteger)code
                     description:(NSString *)description
                   failureReason:(NSString *)failureReason
{
    NSMutableDictionary *userInfo = [NSMutableDictionary new];

    if (description) {
        userInfo[NSLocalizedDescriptionKey] = description;
    }

    if (failureReason) {
        userInfo[NSLocalizedFailureReasonErrorKey] = failureReason;
    }

    return [NSError errorWithDomain:kOCTToxErrorDomain code:code userInfo:userInfo];
}

+ (NSString *)binToHexString:(uint8_t *)bin length:(NSUInteger)length
{
    NSMutableString *string = [NSMutableString stringWithCapacity:length];

    for (NSUInteger idx = 0; idx < length; ++idx) {
        [string appendFormat:@"%02X", bin[idx]];
    }

    return [string copy];
}

// You are responsible for freeing the return value!
+ (uint8_t *)hexStringToBin:(NSString *)string
{
    if (string.length == 0 || (string.length % 2) != 0) {
        return NULL;
    }

    NSCharacterSet *nonHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet];
    if ([string rangeOfCharacterFromSet:nonHex].location != NSNotFound) {
        return NULL;
    }

    const char *hex_string = string.UTF8String;
    if (hex_string == NULL) {
        return NULL;
    }

    size_t i, len = strlen(hex_string) / 2;
    uint8_t *ret = malloc(len);
    if (ret == NULL) {
        return NULL;
    }

    char *pos = (char *)hex_string;

    for (i = 0; i < len; ++i, pos += 2) {
        unsigned int byte = 0;
        if (sscanf(pos, "%2x", &byte) != 1) {
            free(ret);
            return NULL;
        }
        ret[i] = (uint8_t)byte;
    }

    return ret;
}

+ (NSUInteger)utf8LengthOfMessage:(NSString *)message fittingLength:(NSUInteger)maxLength
{
    NSData *utf8 = [message dataUsingEncoding:NSUTF8StringEncoding];

    if (utf8.length <= maxLength) {
        return utf8.length;
    }

    __block NSUInteger fitting = 0;
    [message enumerateSubstringsInRange:NSMakeRange(0, message.length)
                                options:NSStringEnumerationByComposedCharacterSequences
                             usingBlock:^(NSString *character, NSRange range, NSRange enclosingRange, BOOL *stop) {
        NSUInteger size = [character lengthOfBytesUsingEncoding:NSUTF8StringEncoding];

        if (fitting + size > maxLength) {
            *stop = YES;
            return;
        }

        fitting += size;
    }];

    if (fitting == 0) {
        // One character longer than the room: it is cut between two of its scalars, before a lead byte.
        const uint8_t *bytes = utf8.bytes;
        fitting = maxLength;

        while (fitting > 0 && (bytes[fitting] & 0xC0) == 0x80) {
            fitting--;
        }
    }

    return fitting;
}

// GC_Conn_State of toxcore's group_common.h, which is not a public header: what the group connection
// callback passes as its status.
enum {
    kOCTGroupConnStateConnecting = 2,
    kOCTGroupConnStateConnected = 3,
};

+ (int32_t)groupConnectionStatusFromCConnectionState:(int32_t)state
{
    switch (state) {
        case kOCTGroupConnStateConnected:
            return 1;
        case kOCTGroupConnStateConnecting:
            return 0;
        default:
            return -1;
    }
}

@end

#pragma mark -  Callbacks

/**
 * KHANDAQ (task 10, power P5): every callback but the log reports a core event first. Only an OCTTox keeps the pace of
 * tox_iterate; the tests hand the callbacks stand-ins of their own, which need not know of it. KHANDAQ (PWR-01 step
 * 4, inbox #87): no callback of a group does. A member's text holds the pace only when it is for us, by the app's
 * rule (OCTSubmanagerGroups groupMessageHoldsPace); joins, names, topics and packets of a group hold nothing.
 */
static inline void OCTToxNoteCoreEvent(id tox)
{
    if ([tox isKindOfClass:[OCTTox class]]) {
        [(OCTTox *)tox noteCoreEvent];
    }
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): a packet of a friend came (`dropped` NO), toxcore's
 * alive packet among them, or toxcore dropped their link (YES). The first of each that counts since the watch is
 * told on the main queue (kOCTToxFriendAfterReturnNotification). The stand-ins of the tests are watched by nobody.
 */
static void OCTToxNoteFriendAfterReturn(id tox, uint32_t friendNumber, BOOL dropped)
{
    if (! [tox isKindOfClass:[OCTTox class]]) {
        return;
    }
    const NSUInteger watch = [(OCTTox *)tox noteFriendAfterReturn:friendNumber dropped:dropped];
    if (watch == 0) {
        return;
    }

    dispatch_async(dispatch_get_main_queue(), ^{
        [[NSNotificationCenter defaultCenter] postNotificationName:kOCTToxFriendAfterReturnNotification
                                                            object:tox
                                                          userInfo:@{
                                                              kOCTToxAfterReturnFriendNumberKey: @(friendNumber),
                                                              kOCTToxAfterReturnDroppedKey: @(dropped),
                                                              kOCTToxAfterReturnWatchKey: @(watch),
                                                          }];
    });
}

void logCallback(Tox *tox,
                 TOX_LOG_LEVEL level,
                 const char *file,
                 uint32_t line,
                 const char *func,
                 const char *message,
                 void *user_data)
{
    // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): toxcore failed to read its UDP socket.
    int readError = 0;
    if ((level == TOX_LOG_LEVEL_ERROR) &&
        [OCTToxReturnWatch isUdpReadErrorOfFunction:func message:message error:&readError]) {
        [OCTToxReturnWatch.shared udpReadFailedWithError:readError];
    }

    switch (level) {
        case TOX_LOG_LEVEL_TRACE:
            OCTLogCCVerbose(@"TRACE: <toxcore: %s:%u, %s> %s", file, line, func, message);
            break;
        case TOX_LOG_LEVEL_DEBUG:
            OCTLogCCDebug(@"DEBUG: <toxcore: %s:%u, %s> %s", file, line, func, message);
            break;
        case TOX_LOG_LEVEL_INFO:
            OCTLogCCInfo(@"INFO: <toxcore: %s:%u, %s> %s", file, line, func, message);
            break;
        case TOX_LOG_LEVEL_WARNING:
            OCTLogCCWarn(@"WARNING: <toxcore: %s:%u, %s> %s", file, line, func, message);
            break;
        case TOX_LOG_LEVEL_ERROR:
            OCTLogCCError(@"ERROR: <toxcore: %s:%u, %s> %s", file, line, func, message);
            break;
    }
}

void connectionStatusCallback(Tox *cTox, TOX_CONNECTION cStatus, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    // KHANDAQ (13.12.2026): kept at once, so that a read after the delegate hears of it says the same.
    [tox noteSelfConnectionStatus:cStatus];

    OCTToxConnectionStatus status = [tox userConnectionStatusFromCUserStatus:cStatus];
    [OCTToxReturnWatch.shared selfStatusChanged:status];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"connectionStatusCallback with status %lu", tox, (unsigned long)status);

        if ([tox.delegate respondsToSelector:@selector(tox:connectionStatus:)]) {
            [tox.delegate tox:tox connectionStatus:status];
        }
    });
}

static NSString *OCTToxUTF8StringFromBytes(const uint8_t *bytes, size_t length);

void friendNameCallback(Tox *cTox, uint32_t friendNumber, const uint8_t *cName, size_t length, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    // KHANDAQ (audit #31): tox passes a NON-NUL-terminated `length`-byte buffer; stringWithCString reads
    // until a NUL, over-reading adjacent heap (garbage name persisted to Realm, or a crash). Bound to `length`.
    NSString *name = OCTToxUTF8StringFromBytes(cName, length);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"nameChangeCallback with name %@, friend number %d", tox, name, friendNumber);

        if ([tox.delegate respondsToSelector:@selector(tox:friendNameUpdate:friendNumber:)]) {
            [tox.delegate tox:tox friendNameUpdate:name friendNumber:friendNumber];
        }
    });
}

void friendStatusMessageCallback(Tox *cTox, uint32_t friendNumber, const uint8_t *cMessage, size_t length, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    // KHANDAQ (audit #31): length-bounded decode of the non-NUL-terminated tox buffer (see friendNameCallback).
    NSString *message = OCTToxUTF8StringFromBytes(cMessage, length);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"statusMessageCallback with status message %@, friend number %d", tox, message, friendNumber);

        if ([tox.delegate respondsToSelector:@selector(tox:friendStatusMessageUpdate:friendNumber:)]) {
            [tox.delegate tox:tox friendStatusMessageUpdate:message friendNumber:friendNumber];
        }
    });
}

void friendStatusCallback(Tox *cTox, uint32_t friendNumber, TOX_USER_STATUS cStatus, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    OCTToxUserStatus status = [tox userStatusFromCUserStatus:cStatus];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"userStatusCallback with status %lu, friend number %d", tox, (unsigned long)status, friendNumber);

        if ([tox.delegate respondsToSelector:@selector(tox:friendStatusUpdate:friendNumber:)]) {
            [tox.delegate tox:tox friendStatusUpdate:status friendNumber:friendNumber];
        }
    });
}

void friendConnectionStatusCallback(Tox *cTox, uint32_t friendNumber, TOX_CONNECTION cStatus, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);
    [OCTToxReturnWatch.shared friendLinkChanged:(cStatus != TOX_CONNECTION_NONE)];
    if (cStatus == TOX_CONNECTION_NONE) {
        OCTToxNoteFriendAfterReturn(tox, friendNumber, YES);
    }

    OCTToxConnectionStatus status = [tox userConnectionStatusFromCUserStatus:cStatus];

    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): a link that comes up has our keepalive right after this tox_iterate; one
    // that goes takes with it what their keepalive said on it.
    OCTToxLongTexts *longTexts = OCTToxLongTextsOf(tox);
    [longTexts.keepalive friendNumber:friendNumber linkUp:(cStatus != TOX_CONNECTION_NONE) atMs:[OCTFriendKeepalive nowMs]];
    if (cStatus != TOX_CONNECTION_NONE) {
        longTexts.linkCameUp = YES;
    }

    OCTLogCInfo(@"connectionStatusCallback with status %lu, friendNumber %d", tox, (unsigned long)status, friendNumber);

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:friendConnectionStatusChanged:friendNumber:)]) {
            [tox.delegate tox:tox friendConnectionStatusChanged:status friendNumber:friendNumber];
        }
    });
}

void friendTypingCallback(Tox *cTox, uint32_t friendNumber, bool isTyping, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    OCTLogCInfo(@"typingChangeCallback with isTyping %d, friend number %d", tox, isTyping, friendNumber);

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:friendIsTypingUpdate:friendNumber:)]) {
            [tox.delegate tox:tox friendIsTypingUpdate:(BOOL)isTyping friendNumber:friendNumber];
        }
    });
}

void friendReadReceiptCallback(Tox *cTox, uint32_t friendNumber, uint32_t messageId, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);
    [OCTToxReturnWatch.shared friendPacketCame];
    OCTToxNoteFriendAfterReturn(tox, friendNumber, NO);

    OCTLogCInfo(@"readReceiptCallback with message id %d, friendNumber %d", tox, messageId, friendNumber);

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:messageDelivered:friendNumber:)]) {
            [tox.delegate tox:tox messageDelivered:messageId friendNumber:friendNumber];
        }
    });
}

void friendRequestCallback(Tox *cTox, const uint8_t *cPublicKey, const uint8_t *cMessage, size_t length, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    NSString *publicKey = [OCTTox binToHexString:(uint8_t *)cPublicKey length:TOX_PUBLIC_KEY_SIZE];
    NSString *message = [[NSString alloc] initWithBytes:cMessage length:length encoding:NSUTF8StringEncoding];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"friendRequestCallback with publicKey %@, message %@", tox, publicKey, message);

        if ([tox.delegate respondsToSelector:@selector(tox:friendRequestWithMessage:publicKey:)]) {
            [tox.delegate tox:tox friendRequestWithMessage:message publicKey:publicKey];
        }
    });
}

void friendMessageCallback(
    Tox *cTox,
    uint32_t friendNumber,
    TOX_MESSAGE_TYPE cType,
    const uint8_t *cMessage,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);
    [OCTToxReturnWatch.shared friendPacketCame];
    OCTToxNoteFriendAfterReturn(tox, friendNumber, NO);

    // HINT: invalid UTF-8 will make realm manager crash later, or if length is shorter than bytes in cMessage
    // so check at least for NULL bytes and shorten length accordingly

    size_t textLength = length;

    if ((cMessage) && (length > (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD)))
    {
        int pos = length - (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD);
        uint8_t g1 = *(cMessage + pos);
        uint8_t g2 = *(cMessage + pos + 1);

        if ((g1 == 0) && (g2 == 0))
        {
            textLength = (size_t)pos;
        }
    }

    uint8_t *newcMessage = calloc(1, textLength + 1);
    if (!newcMessage)
    {
        // HINT: we cant allocate the new buffer, so we must ignore this incoming message
        return;
    }

    size_t newLength = 0;
    for (size_t i = 0; i < textLength; i++)
    {
        if (*(cMessage + i) != 0)
        {
            newLength++;
        }
        else
        {
            break;
        }
    }

    memcpy(newcMessage, cMessage, (size_t)newLength);

    if (newLength < 1)
    {
        // HINT: message seems to contain nothing before the first NULL byte, so discard it
        free(newcMessage);
        return;
    }

    // KHANDAQ (#161): use the TEXT length here. The old code did newLength++ ("for the NULL
    // byte") before initWithBytes:, so every received message got a trailing U+0000 appended.
    // Replying to such a message embedded that NUL into the reply markup preview, and the
    // peer's receive path (the first-NUL scan above) then truncated the reply right after the
    // preview — the reply body arrived empty ("пустые ответы").
    NSString *message = [[NSString alloc] initWithBytes:newcMessage length:newLength encoding:NSUTF8StringEncoding];
    free(newcMessage);

    if (!message)
    {
        // HINT: message seems to contain invalid UTF-8
        //       instead use a dummy message "__"
        message = @"__";
    }


    // HINT: msgV3 ------------------------------------------------
    // HINT: msgV3 ------------------------------------------------
    // HINT: msgV3 ------------------------------------------------
    int need_free = 0;
    uint32_t msgv3_timstamp_int = 0;
    char *message_v3_hash_hexstr = NULL;

    if ((cMessage) && (length > (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD)))
    {
        int pos = length - (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD);

        // bytes at guard position
        uint8_t g1 = *(cMessage + pos);
        uint8_t g2 = *(cMessage + pos + 1);

        // check for the msgv3 guard
        if ((g1 == 0) && (g2 == 0))
        {
            uint8_t *message_v3_hash_bin = calloc(1, TOX_MSGV3_MSGID_LENGTH);
            if (!message_v3_hash_bin)
            {
                OCTLogCInfo(@"friendMessageCallback:friend_message_cb:could not allocate buffer for hash: incoming message discarded", tox);
                return;
            }

            uint8_t *message_v3_timestamp_bin = calloc(1, TOX_MSGV3_TIMESTAMP_LENGTH);
            if (!message_v3_timestamp_bin)
            {
                OCTLogCInfo(@"friendMessageCallback:friend_message_cb:could not allocate buffer for timestamp: incoming message discarded", tox);
                free(message_v3_hash_bin);
                return;
            }

            need_free = 1;
            memcpy(message_v3_hash_bin, (cMessage + pos + TOX_MSGV3_GUARD), TOX_MSGV3_MSGID_LENGTH);
            memcpy(message_v3_timestamp_bin, (cMessage + pos + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH), TOX_MSGV3_TIMESTAMP_LENGTH);

            message_v3_hash_hexstr = calloc(1, (TOX_MSGV3_MSGID_LENGTH * 2) + 1);
            if (message_v3_hash_hexstr)
            {
                bin_to_hex((const char *)message_v3_hash_bin, (size_t)TOX_MSGV3_MSGID_LENGTH, message_v3_hash_hexstr);
                const uint8_t *p = (uint8_t *)(message_v3_timestamp_bin);
                p += xnet_unpack_u32(p, &msgv3_timstamp_int);
                // OCTLogCInfo(@"mmm:friendMessageCallback:friend_message_cb:hash=%s ts=%d", tox, message_v3_hash_hexstr, msgv3_timstamp_int);
            }

            if (need_free == 1)
            {
                free(message_v3_hash_bin);
                free(message_v3_timestamp_bin);
            }
        }
    }
    // HINT: msgV3 ------------------------------------------------
    // HINT: msgV3 ------------------------------------------------
    // HINT: msgV3 ------------------------------------------------

    NSString *msgv3HashHexStr = nil;
    if (message_v3_hash_hexstr)
    {
        msgv3HashHexStr = [[NSString alloc] initWithBytes:message_v3_hash_hexstr length:(TOX_MSGV3_MSGID_LENGTH * 2) encoding:NSUTF8StringEncoding];
        free(message_v3_hash_hexstr);
        OCTLogCInfo(@"friendMessageCallback with friend message %@", tox, msgv3HashHexStr);
    }

    if (cType == TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK)
    {
        // HINT: this message is not a normal message, but a msgV3 high level ACK.
        //       we do not save it in the database, nor show it in the chat window.
        if (msgv3HashHexStr != nil)
        {
            // HINT: set isDelivered status to true for the message with this hex hash.

            dispatch_async(dispatch_get_main_queue(), ^{
                OCTLogCInfo(@"friendMessageCallback received level ACK %@", tox, msgv3HashHexStr);

                if ([tox.delegate respondsToSelector:@selector(tox:friendHighLevelACK:friendNumber:msgv3HashHex:sendTimestamp:)]) {
                    [tox.delegate tox:tox friendHighLevelACK:message friendNumber:friendNumber
                                msgv3HashHex:msgv3HashHexStr sendTimestamp:msgv3_timstamp_int];
                }
            });

        }

        return;
    }
    else
    {
        if (msgv3HashHexStr != nil)
        {
            // HINT: msgV3 message reveived
            // friend must have msgV3 capability, set it in the database
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendSetMsgv3Capability:friendNumber:)]) {
                    [tox.delegate tox:tox friendSetMsgv3Capability:YES friendNumber:friendNumber];
                }
                OCTLogCInfo(@"friendMessageCallback msgV3 YES", tox);
            });
        }
        else
        {
            // HINT: old msg version recevied
            // friend does not msgV3 capability, clear it in the database
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendSetMsgv3Capability:friendNumber:)]) {
                    [tox.delegate tox:tox friendSetMsgv3Capability:NO friendNumber:friendNumber];
                }
                OCTLogCInfo(@"friendMessageCallback msgV3 --NO--", tox);
            });
        }

        OCTToxMessageType type = [tox messageTypeFromCMessageType:cType];

        dispatch_async(dispatch_get_main_queue(), ^{
            // OCTLogCInfo(@"friendMessageCallback with message %@, friend number %d", tox, message, friendNumber);
            // OCTLogCInfo(@"friendMessageCallback with friend number %d len %d newlen %d", tox, friendNumber, length, newLength);
            // OCTLogCInfo(@"friendMessageCallback with friend message %@", tox, msgv3HashHexStr);

            // HINT: save message to database
            if ([tox.delegate respondsToSelector:@selector(tox:friendMessage:type:friendNumber:msgv3HashHex:sendTimestamp:)]) {
                [tox.delegate tox:tox friendMessage:message type:type friendNumber:friendNumber
                            msgv3HashHex:msgv3HashHexStr sendTimestamp:msgv3_timstamp_int];
            }

            // HINT: now send msgV3 high level ACK
            // KHANDAQ (msgV3 receipt shown as "_"): only for a msgV3 message. The receipt names the
            // message by its hash, so one for a message without a hash (every message from the
            // desktop, which sends no msgV3) names nothing: it went out as a bare "_", and the
            // desktop showed it as a message from this phone after each one it sent. Android acks
            // only a message with a hash (HelperGeneric.receive_incoming_message).
            if (msgv3HashHexStr != nil &&
                [tox.delegate respondsToSelector:@selector(tox:sendFriendHighlevelACK:friendNumber:msgv3HashHex:sendTimestamp:)]) {
                NSString *message = @"_";
                [tox.delegate tox:tox sendFriendHighlevelACK:message friendNumber:friendNumber
                            msgv3HashHex:msgv3HashHexStr sendTimestamp:msgv3_timstamp_int];
            }

        });
    }
}

void friendLosslessPacketCallback(
    Tox *cTox,
    uint32_t friendNumber,
    const uint8_t *data,
    size_t length,
    void *userData)
{
    [OCTToxReturnWatch.shared friendPacketCame];
    OCTToxNoteFriendAfterReturn((__bridge id)(userData), friendNumber, NO);

    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): a keepalive, 185, read before the drop of a packet of one byte below: a
    // keepalive of one byte says no. It is no event of the core: a friend's keepalive every 30 s held toxcore's pace in the
    // background for as long as they were online.
    if ((length >= 1) && (length <= TOX_MAX_CUSTOM_PACKET_SIZE) && data && (data[0] == kOCTFriendKeepalivePacketId)) {
        OCTTox *tox = (__bridge OCTTox *)(userData);
        const BOOL reassembles = [OCTFriendKeepalive packetSaysReassembles:[NSData dataWithBytes:data length:length]];
        if ([OCTToxLongTextsOf(tox).keepalive friendNumber:friendNumber saidReassembles:reassembles]) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendKeepaliveSaysReassembles:friendNumber:)]) {
                    [tox.delegate tox:tox friendKeepaliveSaysReassembles:reassembles friendNumber:friendNumber];
                }
            });
        }
        return;
    }

    // KHANDAQ (audit #26): raise the stale 300B cap to the tox custom-packet ceiling so long 1:1
    // message-edit packets (type 186) from Android/iOS are RECEIVED instead of silently dropped.
    if ((length <= 1) || (length > TOX_MAX_CUSTOM_PACKET_SIZE)) {
        return;
    }

    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);
    uint8_t pktType = data[0];

    if (pktType == kOCTMessageChunkPacketId) {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): a chunk of a long text. Once its last chunk came, the text is taken as
        // friendMessageCallback takes a msgV3 text, with its hash and time: one row, its notification and its unread,
        // then its receipt. A copy that comes again, as the sender sends until the receipt comes, is dropped by its hash
        // (tox:friendMessage:...), and its receipt goes again.
        OCTChunkedText *whole = [OCTToxLongTextsOf(tox).chunks takePacket:[NSData dataWithBytes:data length:length]
                                                             friendNumber:friendNumber
                                                                     atMs:[OCTFriendKeepalive nowMs]];
        if (whole.text.length == 0) {
            return;
        }
        NSString *message = whole.text;
        NSString *hashHex = whole.msgv3HashHex;
        const uint32_t sent = whole.sent;
        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendSetMsgv3Capability:friendNumber:)]) {
                [tox.delegate tox:tox friendSetMsgv3Capability:YES friendNumber:friendNumber];
            }
            if ([tox.delegate respondsToSelector:@selector(tox:friendMessage:type:friendNumber:msgv3HashHex:sendTimestamp:)]) {
                [tox.delegate tox:tox friendMessage:message type:OCTToxMessageTypeNormal friendNumber:friendNumber
                     msgv3HashHex:hashHex sendTimestamp:sent];
            }
            if ([tox.delegate respondsToSelector:@selector(tox:sendFriendHighlevelACK:friendNumber:msgv3HashHex:sendTimestamp:)]) {
                [tox.delegate tox:tox sendFriendHighlevelACK:@"_" friendNumber:friendNumber msgv3HashHex:hashHex
                    sendTimestamp:sent];
            }
        });
        return;
    }

    if (pktType == kOCTMessageChunkAckPacketId) {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): Android acknowledges each chunk it takes; no sender reads it.
        return;
    }

    if (pktType == 184) {
        if (length != (2 + TOX_GROUP_CHAT_ID_SIZE) || data[1] != 1) {
            return;
        }

        NSData *chatIdData = [NSData dataWithBytes:(data + 2) length:TOX_GROUP_CHAT_ID_SIZE];

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendGroupInviteRequestFromFriendNumber:chatIdData:)]) {
                [tox.delegate tox:tox friendGroupInviteRequestFromFriendNumber:friendNumber chatIdData:chatIdData];
            }
        });

        return;
    }

    if (pktType == kOCTFriendEditPacketId) {
        // KHANDAQ (#208): 1:1 message EDIT ("KQ" family, byte-parity with Android HelperMessageEdit). KHANDAQ (task 50,
        // docs/LONG-TEXTS.md 6.2): version 1, [186]['K']['Q'][1][msgV3 hash 32][edit time u32 BE][1 to 1300 bytes of the
        // new text], is taken at once; version 2, [186]['K']['Q'][2][hash][time][index][count][a slice], once its last
        // slice came (OCTEditSliceAssembler). A new text that is empty, not UTF-8, or of version 1 over 1300 bytes is none.
        OCTFriendEdit *edit = [OCTToxLongTextsOf(tox).edits takePacket:[NSData dataWithBytes:data length:length]
                                                          friendNumber:friendNumber
                                                                  atMs:[OCTFriendKeepalive nowMs]];
        if (! edit) {
            return;
        }
        NSString *hashHex = edit.msgv3HashHex;
        NSString *newText = edit.text;
        const uint32_t editTs = edit.editTime;
        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendMessageEditWithMsgv3Hash:newText:editTs:friendNumber:)]) {
                [tox.delegate tox:tox friendMessageEditWithMsgv3Hash:hashHex newText:newText editTs:editTs friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTAutoDeleteTimerPacketId || pktType == kOCTAutoDeleteEndPacketId) {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): the timer of the chat (165, 21 bytes) and the end of a message
        // (166, 49 bytes); the chats submanager reads them (OCTAutoDelete), and drops any other shape without a word.
        NSData *packet = [NSData dataWithBytes:data length:length];
        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendAutoDeletePacket:friendNumber:)]) {
                [tox.delegate tox:tox friendAutoDeletePacket:packet friendNumber:friendNumber];
            }
        });
        return;
    }

    if (pktType == kOCTFileReofferPacketId) {
        // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): A4 4B 51 01 and a Tox file id, 36 bytes.
        NSData *fileId = [OCTFileReoffer fileIdOfPacket:[NSData dataWithBytes:data length:length]];
        if (! fileId) {
            return;
        }
        NSMutableString *fileIdHex = [NSMutableString stringWithCapacity:64];
        const uint8_t *idBytes = fileId.bytes;
        for (NSUInteger i = 0; i < fileId.length; i++) {
            [fileIdHex appendFormat:@"%02X", idBytes[i]];
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendAsksFileAgainWithFileIdHex:friendNumber:)]) {
                [tox.delegate tox:tox friendAsksFileAgainWithFileIdHex:fileIdHex friendNumber:friendNumber];
            }
        });
        return;
    }

    if (pktType == 187) {
        // KHANDAQ (#179/#193): delete-for-both of an own 1:1 message ("KQ" family, mirrors Android
        // HelperMessageDelete). TEXT (40B): [0]=187 [1..2]='K','Q' [3]=ver(1) [4..35]=msgv3 hash
        // [36..39]=ts. FILE (41B): [4]=anchor_type(2) [5..36]=tox file_id 32B [37..40]=ts.
        if ((length != 40 && length != 41) || data[1] != 'K' || data[2] != 'Q' || data[3] != 1) {
            return;
        }
        const BOOL isFile = (length == 41 && data[4] == 2);
        const int anchorStart = isFile ? 5 : 4;

        NSMutableString *anchorHex = [NSMutableString stringWithCapacity:64];
        for (int i = anchorStart; i < anchorStart + 32; i++) {
            [anchorHex appendFormat:@"%02X", data[i]];
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if (isFile) {
                if ([tox.delegate respondsToSelector:@selector(tox:friendMessageDeleteWithFileIdHex:friendNumber:)]) {
                    [tox.delegate tox:tox friendMessageDeleteWithFileIdHex:anchorHex friendNumber:friendNumber];
                }
            }
            else if ([tox.delegate respondsToSelector:@selector(tox:friendMessageDeleteWithMsgv3Hash:friendNumber:)]) {
                [tox.delegate tox:tox friendMessageDeleteWithMsgv3Hash:anchorHex friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == 188) {
        // KHANDAQ (#192): message reaction ("KQ" family, mirrors Android HelperMessageReaction):
        // [0]=188 [1..2]='K','Q' [3]=ver(1) [4]=anchor_type(1=msgv3 hash text, 2=tox file_id) [5..36]=anchor 32B
        // [37..40]=ts u32 BE [41]=action(1=add,0=remove) [42]=emoji len (1..16) [43..]=emoji UTF-8
        uint8_t anchorType = (length >= 5) ? data[4] : 0;
        if (length < 44 || data[1] != 'K' || data[2] != 'Q' || data[3] != 1
            || (anchorType != 1 && anchorType != 2)) {
            return;
        }
        BOOL add = (data[41] == 1);
        NSUInteger emLen = data[42];
        if (emLen < 1 || emLen > 16 || length < 43 + emLen) {
            return;
        }
        NSString *emoji = [[NSString alloc] initWithBytes:(data + 43) length:emLen encoding:NSUTF8StringEncoding];
        if (emoji == nil) {
            return;
        }

        NSMutableString *hashHex = [NSMutableString stringWithCapacity:64];
        for (int i = 5; i < 37; i++) {
            [hashHex appendFormat:@"%02X", data[i]];
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if (anchorType == 2) {
                if ([tox.delegate respondsToSelector:@selector(tox:friendFileReactionWithFileIdHex:emoji:add:friendNumber:)]) {
                    [tox.delegate tox:tox friendFileReactionWithFileIdHex:hashHex emoji:emoji add:add friendNumber:friendNumber];
                }
            }
            else if ([tox.delegate respondsToSelector:@selector(tox:friendMessageReactionWithMsgv3Hash:emoji:add:friendNumber:)]) {
                [tox.delegate tox:tox friendMessageReactionWithMsgv3Hash:hashHex emoji:emoji add:add friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTSeenReceiptPacketId) {
        // KHANDAQ (0.2.57): a read receipt ("KQ" packet 189, exactly 41 bytes, see OCTSeenReceipt). Anything
        // else under this id is dropped with a debug line only, as the Android and desktop clients drop it.
        OCTSeenReceipt *receipt = [OCTSeenReceipt receiptWithBytes:data length:length];
        if (receipt == nil) {
            OCTLogCDebug(@"dropping a malformed seen packet of %zu bytes from friend %u", tox, length, friendNumber);
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendSeenWithAnchorType:anchorHex:seenTime:friendNumber:)]) {
                [tox.delegate tox:tox friendSeenWithAnchorType:receipt.anchorType
                                                     anchorHex:receipt.anchorHex
                                                      seenTime:receipt.seenTime
                                                  friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTFileReplyPacketId) {
        // KHANDAQ (28.11.2026): the reply a file of the friend's was sent as ("KQ" packet 191, see OCTFileReplyPacket).
        // It comes after the file's offer, so the file's row is there by the time it is read. Anything else under
        // this id is dropped with a debug line only, as the Android and desktop clients drop it.
        OCTFileReplyPacket *reply = [OCTFileReplyPacket replyWithFriendBytes:data length:length];
        if (reply == nil) {
            OCTLogCDebug(@"dropping a malformed file reply packet of %zu bytes from friend %u", tox, length, friendNumber);
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendFileReplyWithFileIdHex:header:friendNumber:)]) {
                [tox.delegate tox:tox friendFileReplyWithFileIdHex:reply.fileIdHex header:reply.header friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == 190) {
        // KHANDAQ (0.2.64): push previews (docs/PUSH_PREVIEWS.md). 190/01 is the friend's preview key,
        // 190/02 the friend's group presence, 190/03 (0.2.69) the groups that may wake the friend for our group
        // messages; any other shape is dropped, as the other clients drop it.
        NSData *packet = [NSData dataWithBytes:data length:length];
        // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P1): 190/04 says whether the friend wakes a route address.
        NSNumber *wakesRoute = [OCTPushRoutes readAbility:packet];
        if (wakesRoute != nil) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendWakesRoute:friendNumber:)]) {
                    [tox.delegate tox:tox friendWakesRoute:wakesRoute.boolValue friendNumber:friendNumber];
                }
            });
            return;
        }
        NSData *previewKey = [OCTPushPreview peerKeyFromPacket:packet];
        NSArray<NSString *> *presence = previewKey ? nil : [OCTPushPreview groupPresenceHashesFromPacket:packet];
        NSArray<NSString *> *wake = (previewKey || presence) ? nil : [OCTPushPreview groupWakeHashesFromPacket:packet];
        if (previewKey == nil && presence == nil && wake == nil) {
            OCTLogCDebug(@"dropping a malformed packet 190 of %zu bytes from friend %u", tox, length, friendNumber);
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if (previewKey != nil) {
                if ([tox.delegate respondsToSelector:@selector(tox:friendPushPreviewKey:friendNumber:)]) {
                    [tox.delegate tox:tox friendPushPreviewKey:previewKey friendNumber:friendNumber];
                }
            }
            else if (presence != nil) {
                if ([tox.delegate respondsToSelector:@selector(tox:friendGroupPresence:friendNumber:)]) {
                    [tox.delegate tox:tox friendGroupPresence:presence friendNumber:friendNumber];
                }
            }
            else if ([tox.delegate respondsToSelector:@selector(tox:friendGroupWake:friendNumber:)]) {
                [tox.delegate tox:tox friendGroupWake:wake friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTContactIdPacketId) {
        // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §1): the contact's whole ID ("KQ" packet 161, exactly 42 bytes).
        // Checked in the contract's order, the key of the address last, against the key of the friend it came from;
        // anything that fails is dropped silently, as the Android and desktop clients drop it.
        NSString *senderKey = [tox publicKeyFromFriendNumber:friendNumber error:nil] ?: @"";
        NSString *addressHex = [OCTContactIdPacket addressHexFromBytes:data length:length senderPublicKeyHex:senderKey];
        if (addressHex == nil) {
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendContactAddress:friendNumber:)]) {
                [tox.delegate tox:tox friendContactAddress:addressHex friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTOnlineSeenContactPacketId) {
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.1 and 12.3): whether the contact asks not to be shown online
        // ("KQ" packet 163, exactly 5 bytes). Another length, mark or version is dropped silently; bits 1 to 7 of the
        // flags are ignored.
        NSNumber *hides = [OCTOnlineSeen contactAsksFromBytes:data length:length];
        if (hides == nil) {
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendHidesOnline:friendNumber:)]) {
                [tox.delegate tox:tox friendHidesOnline:hides.boolValue friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType == kOCTGroupInviteMemberPacketId) {
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 2): why 03, 04 and 05, of 37 bytes, are a question
        // about a member and its answers; the groups submanager answers about ourselves and takes the answers.
        OCTGroupMemberProofPacket *proof = [OCTGroupMemberProof parseBytes:data length:length];
        if (proof != nil) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendMemberProofPacket:friendNumber:)]) {
                    [tox.delegate tox:tox friendMemberProofPacket:proof friendNumber:friendNumber];
                }
            });
            return;
        }

        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.4): why 06, 07 and 08 are the founder's word, a change of
        // role asked of the founder and its answer. The bytes go as toxcore gave them, as many as its length; the groups
        // submanager's word reads them, and drops what rule 58 drops.
        NSData *founderPacket = [NSData dataWithBytes:data length:length];
        if ([OCTGroupModeration isFounderPacket:founderPacket]) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if ([tox.delegate respondsToSelector:@selector(tox:friendFounderPacket:friendNumber:)]) {
                    [tox.delegate tox:tox friendFounderPacket:founderPacket friendNumber:friendNumber];
                }
            });
            return;
        }

        // KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): a friend tells which member of a group they
        // are ("KQ" packet 162, exactly 69 bytes). The checks of the bytes come here, in the contract's order; the groups
        // submanager makes the other two (a group we are in, a key that is not ours there). Anything that fails is
        // dropped silently, as the Android and desktop clients drop it.
        OCTGroupInviteMemberPacket *packet = [OCTGroupInviteMemberPacket parseBytes:data length:length];
        if (packet == nil) {
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if ([tox.delegate respondsToSelector:@selector(tox:friendGroupInviteMemberWithReason:groupChatIdHex:memberPublicKeyHex:friendNumber:)]) {
                [tox.delegate tox:tox friendGroupInviteMemberWithReason:packet.reason
                                                        groupChatIdHex:packet.groupChatIdHex
                                                    memberPublicKeyHex:packet.memberPublicKeyHex
                                                          friendNumber:friendNumber];
            }
        });

        return;
    }

    if (pktType != 181) {
        return;
    }

    NSData *lossless_bytes = [NSData dataWithBytes:data length:length];

    if (lossless_bytes == nil) {
        return;
    }

    NSString *pushTokenString = [[NSString alloc] initWithBytes:(data + 1)
                                                         length:(length - 1)
                                                       encoding:NSUTF8StringEncoding];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:friendPushTokenUpdate:friendNumber:)]) {
            [tox.delegate tox:tox friendPushTokenUpdate:pushTokenString friendNumber:friendNumber];
        }
    });
}

void fileReceiveControlCallback(Tox *cTox, uint32_t friendNumber, OCTToxFileNumber fileNumber, TOX_FILE_CONTROL cControl, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    OCTToxFileControl control = [tox fileControlFromCFileControl:cControl];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"fileReceiveControlCallback with friendNumber %d fileNumber %d controlType %lu",
                    tox, friendNumber, fileNumber, (unsigned long)control);

        if ([tox.delegate respondsToSelector:@selector(tox:fileReceiveControl:friendNumber:fileNumber:)]) {
            [tox.delegate tox:tox fileReceiveControl:control friendNumber:friendNumber fileNumber:fileNumber];
        }
    });
}

void fileChunkRequestCallback(Tox *cTox, uint32_t friendNumber, OCTToxFileNumber fileNumber, uint64_t position, size_t length, void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    dispatch_once(&sOCTFileTransferQueueOnceToken, ^{
        sOCTFileTransferQueue = dispatch_queue_create("me.dvor.objcTox.fileTransferQueue", DISPATCH_QUEUE_SERIAL);
    });

    dispatch_async(sOCTFileTransferQueue, ^{
        if ([tox.delegate respondsToSelector:@selector(tox:fileChunkRequestForFileNumber:friendNumber:position:length:)]) {
            [tox.delegate tox:tox fileChunkRequestForFileNumber:fileNumber
                 friendNumber:friendNumber
                     position:position
                       length:length];
        }
    });
}

void fileReceiveCallback(
    Tox *cTox,
    uint32_t friendNumber,
    OCTToxFileNumber fileNumber,
    TOX_FILE_KIND cKind,
    uint64_t fileSize,
    const uint8_t *cFileName,
    size_t fileNameLength,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    OCTToxFileKind kind;

    switch (cKind) {
        case TOX_FILE_KIND_DATA:
            kind = OCTToxFileKindData;
            break;
        case TOX_FILE_KIND_AVATAR:
            kind = OCTToxFileKindAvatar;
            break;
    }

    // KHANDAQ (names, docs/NAMES.md §5.1): a name with invalid UTF-8 came as nil, and the file was lost; U+FFFD now
    // (OCTFileTools takes it out of the name the file is stored and shown by).
    NSString *fileName = OCTToxStringFromUTF8BytesLossy(cFileName, fileNameLength);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"fileReceiveCallback with friendNumber %d fileNumber %d kind %ld fileSize %llu fileName %@",
                    tox, friendNumber, fileNumber, (long)kind, fileSize, fileName);

        if ([tox.delegate respondsToSelector:@selector(tox:fileReceiveForFileNumber:friendNumber:kind:fileSize:fileName:)]) {
            [tox.delegate tox:tox fileReceiveForFileNumber:fileNumber
                 friendNumber:friendNumber
                         kind:kind
                     fileSize:fileSize
                     fileName:fileName];
        }
    });
}

void fileReceiveChunkCallback(
    Tox *cTox,
    uint32_t friendNumber,
    OCTToxFileNumber fileNumber,
    uint64_t position,
    const uint8_t *cData,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxNoteCoreEvent(tox);

    NSData *chunk = nil;

    if (length) {
        chunk = [NSData dataWithBytes:cData length:length];
    }

    dispatch_once(&sOCTFileTransferQueueOnceToken, ^{
        sOCTFileTransferQueue = dispatch_queue_create("me.dvor.objcTox.fileTransferQueue", DISPATCH_QUEUE_SERIAL);
    });

    dispatch_async(sOCTFileTransferQueue, ^{
        if ([tox.delegate respondsToSelector:@selector(tox:fileReceiveChunk:fileNumber:friendNumber:position:)]) {
            [tox.delegate tox:tox fileReceiveChunk:chunk fileNumber:fileNumber friendNumber:friendNumber position:position];
        }
    });
}

static NSString *OCTToxUTF8StringFromBytes(const uint8_t *bytes, size_t length)
{
    // KHANDAQ (names, docs/NAMES.md §5.1): invalid UTF-8 is decoded with U+FFFD, never "__".
    return OCTToxStringFromUTF8BytesLossy(bytes, length);
}

void groupMessageCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    Tox_Message_Type cType,
    const uint8_t *cMessage,
    size_t length,
    uint32_t messageId,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *message = OCTToxUTF8StringFromBytes(cMessage, length);
    OCTToxMessageType type = [tox messageTypeFromCMessageType:(TOX_MESSAGE_TYPE)cType];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupMessageCallback group=%u peer=%u msgId=%u", tox, groupNumber, peerId, messageId);

        if ([tox.delegate respondsToSelector:@selector(tox:groupMessage:type:groupNumber:peerId:messageId:)]) {
            [tox.delegate tox:tox groupMessage:message type:type groupNumber:groupNumber peerId:peerId messageId:messageId];
        }
    });
}

void groupConnectionStatusCallback(
    Tox *cTox,
    uint32_t groupNumber,
    int32_t status,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    // KHANDAQ (group connection): toxcore passes its own connection state here (1 disconnected,
    // 2 connecting, 3 connected), not the 1 / 0 / -1 of tox_group_is_connected that the delegate and
    // every poll speak. Every state read as connected, so a group still connecting, or disconnected,
    // had its waiting messages sent into it as if it were connected.
    int32_t connectionStatus = [OCTTox groupConnectionStatusFromCConnectionState:status];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupConnectionStatusCallback group=%u state=%d status=%d", tox, groupNumber, status, connectionStatus);

        if ([tox.delegate respondsToSelector:@selector(tox:groupConnectionStatusChanged:groupNumber:)]) {
            [tox.delegate tox:tox groupConnectionStatusChanged:connectionStatus groupNumber:groupNumber];
        }
    });
}

void groupPeerJoinCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupPeerJoinCallback group=%u peer=%u", tox, groupNumber, peerId);

        if ([tox.delegate respondsToSelector:@selector(tox:groupPeerJoinWithGroupNumber:peerId:)]) {
            [tox.delegate tox:tox groupPeerJoinWithGroupNumber:groupNumber peerId:peerId];
        }
    });
}

void groupPeerNameCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    const uint8_t *cName,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *name = OCTToxUTF8StringFromBytes(cName, length);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupPeerNameCallback group=%u peer=%u name=%@", tox, groupNumber, peerId, name);

        if ([tox.delegate respondsToSelector:@selector(tox:groupPeerNameUpdate:groupNumber:peerId:)]) {
            [tox.delegate tox:tox groupPeerNameUpdate:name groupNumber:groupNumber peerId:peerId];
        }
    });
}

void groupInviteCallback(
    Tox *cTox,
    uint32_t friendNumber,
    const uint8_t *inviteData,
    size_t inviteDataLength,
    const uint8_t *groupName,
    size_t groupNameLength,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSData *data = [NSData dataWithBytes:inviteData length:inviteDataLength];
    NSString *name = OCTToxUTF8StringFromBytes(groupName, groupNameLength);

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupInviteCallback friend=%u groupName=%@", tox, friendNumber, name);

        if ([tox.delegate respondsToSelector:@selector(tox:groupInviteFromFriendNumber:inviteData:groupName:)]) {
            [tox.delegate tox:tox groupInviteFromFriendNumber:friendNumber inviteData:data groupName:name];
        }
    });
}

void groupPeerExitCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    Tox_Group_Exit_Type exitType,
    const uint8_t *cName,
    size_t nameLength,
    const uint8_t *cPartMessage,
    size_t partMessageLength,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *name = OCTToxUTF8StringFromBytes(cName, nameLength);
    NSString *partMessage = partMessageLength > 0 ? OCTToxUTF8StringFromBytes(cPartMessage, partMessageLength) : nil;
    OCTToxGroupExitType type = [tox groupExitTypeFromCExitType:exitType];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupPeerExitCallback group=%u peer=%u exitType=%ld", tox, groupNumber, peerId, (long)type);

        if ([tox.delegate respondsToSelector:@selector(tox:groupPeerExitWithGroupNumber:peerId:exitType:name:partMessage:)]) {
            [tox.delegate tox:tox groupPeerExitWithGroupNumber:groupNumber peerId:peerId exitType:type name:name partMessage:partMessage];
        }
    });
}

void groupCustomPacketCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    const uint8_t *data,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSData *packet = [NSData dataWithBytes:data length:length];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupCustomPacketCallback group=%u peer=%u bytes=%zu", tox, groupNumber, peerId, length);

        if ([tox.delegate respondsToSelector:@selector(tox:groupCustomPacketWithGroupNumber:peerId:data:)]) {
            [tox.delegate tox:tox groupCustomPacketWithGroupNumber:groupNumber peerId:peerId data:packet];
        }
    });
}

void groupCustomPrivatePacketCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    const uint8_t *data,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSData *packet = [NSData dataWithBytes:data length:length];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupCustomPrivatePacketCallback group=%u peer=%u bytes=%zu", tox, groupNumber, peerId, length);

        if ([tox.delegate respondsToSelector:@selector(tox:groupCustomPrivatePacketWithGroupNumber:peerId:data:)]) {
            [tox.delegate tox:tox groupCustomPrivatePacketWithGroupNumber:groupNumber peerId:peerId data:packet];
        }
    });
}

void groupModerationCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t sourcePeerId,
    uint32_t targetPeerId,
    Tox_Group_Mod_Event modEvent,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxGroupModEvent event = [tox groupModEventFromCEvent:modEvent];

    dispatch_async(dispatch_get_main_queue(), ^{
        OCTLogCInfo(@"groupModerationCallback group=%u source=%u target=%u event=%ld",
                    tox, groupNumber, sourcePeerId, targetPeerId, (long)event);

        if ([tox.delegate respondsToSelector:@selector(tox:groupModerationWithGroupNumber:sourcePeerId:targetPeerId:event:)]) {
            [tox.delegate tox:tox groupModerationWithGroupNumber:groupNumber
                   sourcePeerId:sourcePeerId
                   targetPeerId:targetPeerId
                          event:event];
        }
    });
}

void groupTopicCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    const uint8_t *topic,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *topicString = OCTToxUTF8StringFromBytes(topic, length);

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupTopicUpdate:groupNumber:peerId:)]) {
            [tox.delegate tox:tox groupTopicUpdate:topicString groupNumber:groupNumber peerId:peerId];
        }
    });
}

void groupPasswordCallback(
    Tox *cTox,
    uint32_t groupNumber,
    const uint8_t *password,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *passwordString = length > 0 ? OCTToxUTF8StringFromBytes(password, length) : nil;

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupPasswordUpdate:groupNumber:)]) {
            [tox.delegate tox:tox groupPasswordUpdate:passwordString groupNumber:groupNumber];
        }
    });
}

void groupTopicLockCallback(
    Tox *cTox,
    uint32_t groupNumber,
    Tox_Group_Topic_Lock topicLock,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxGroupTopicLock lock = [tox groupTopicLockFromCLock:topicLock];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupTopicLockUpdate:groupNumber:)]) {
            [tox.delegate tox:tox groupTopicLockUpdate:lock groupNumber:groupNumber];
        }
    });
}

void groupPeerLimitCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerLimit,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupPeerLimitUpdate:groupNumber:)]) {
            [tox.delegate tox:tox groupPeerLimitUpdate:(uint16_t)peerLimit groupNumber:groupNumber];
        }
    });
}

void groupPrivacyStateCallback(
    Tox *cTox,
    uint32_t groupNumber,
    Tox_Group_Privacy_State privacyState,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxGroupPrivacyState state = [tox groupPrivacyStateFromCPrivacyState:privacyState];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupPrivacyStateUpdate:groupNumber:)]) {
            [tox.delegate tox:tox groupPrivacyStateUpdate:state groupNumber:groupNumber];
        }
    });
}

void groupVoiceStateCallback(
    Tox *cTox,
    uint32_t groupNumber,
    Tox_Group_Voice_State voiceState,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxGroupVoiceState state = [tox groupVoiceStateFromCVoiceState:voiceState];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupVoiceStateUpdate:groupNumber:)]) {
            [tox.delegate tox:tox groupVoiceStateUpdate:state groupNumber:groupNumber];
        }
    });
}

void groupJoinFailCallback(
    Tox *cTox,
    uint32_t groupNumber,
    Tox_Group_Join_Fail failType,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    OCTToxGroupJoinFail fail = [tox groupJoinFailFromCFail:failType];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupJoinFail:groupNumber:)]) {
            [tox.delegate tox:tox groupJoinFail:fail groupNumber:groupNumber];
        }
    });
}

void groupPrivateMessageCallback(
    Tox *cTox,
    uint32_t groupNumber,
    uint32_t peerId,
    Tox_Message_Type type,
    const uint8_t *message,
    size_t length,
    void *userData)
{
    OCTTox *tox = (__bridge OCTTox *)(userData);
    NSString *text = OCTToxUTF8StringFromBytes(message, length);
    OCTToxMessageType messageType = [tox messageTypeFromCMessageType:(TOX_MESSAGE_TYPE)type];

    dispatch_async(dispatch_get_main_queue(), ^{
        if ([tox.delegate respondsToSelector:@selector(tox:groupPrivateMessage:type:groupNumber:peerId:)]) {
            [tox.delegate tox:tox groupPrivateMessage:text type:messageType groupNumber:groupNumber peerId:peerId];
        }
    });
}
