// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTKeepHistory.h"
#import "OCTKeepHistory+Private.h"

#import <Realm/Realm.h>
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <stdio.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>

#import "OCTChat.h"
#import "OCTForumTopicDated.h"
#import "OCTFriend.h"
#import "OCTFriendRequest.h"
#import "OCTGroupMember.h"
#import "OCTGroupPeer.h"
#import "OCTLogging.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageCall.h"
#import "OCTMessageFile.h"
#import "OCTMessageText.h"
#import "OCTNgcKeyValue.h"
#import "OCTPushRows.h"
#import "OCTRealmManager.h"
#import "OCTToxConstants.h"

NSString *const kOCTKeepHistoryKindKept = @"kept";
NSString *const kOCTKeepHistoryKindRestored = @"restored";
NSString *const kOCTKeepHistoryKindFallback = @"fallback";
NSString *const kOCTKeepHistoryFallbackKey = @"kqkeep_fallback";
NSString *const kOCTKeepHistoryNoticeKey = @"kqkeep_notice";
NSString *const kOCTKeepHistoryNoticeKept = @"kept";
NSString *const kOCTKeepHistoryNoticeRestored = @"restored";
const unsigned long long kOCTKeepHistorySpaceMargin = 200ull * 1024 * 1024;
const NSInteger kOCTKeepHistoryMaxUnfinishedAttempts = 2;

/// The copy an earlier build moved aside (the open before docs/KEEP-HISTORY.md).
static NSString *const kOCTKeepLegacySuffix = @".corrupt";
/// The clone of a copy a start takes back, beside the database while it is taken back.
static NSString *const kOCTKeepRestoringSuffix = @".restoring";
/// The tries of a build to take a copy back, beside the copy: "<count> <build>".
static NSString *const kOCTKeepAttemptsSuffix = @".attempts";
/// The file as it was before a compaction, beside the database until the compaction ends (OCTRealmManager, task 48).
static NSString *const kOCTKeepCompactionSuffix = @".precompact";
/// The mark of the compactions begun and not ended, beside the database: the number of them (OCTRealmManager).
static NSString *const kOCTKeepCompactionMarkSuffix = @".compacting";
/// The keys of the profile's table of keys and values this file writes, which no copy brings into another database.
static NSString *const kOCTKeepValuePrefix = @"kqkeep_";
/// The marks of a group left with its history (X-3) and of one that removed this profile (GRP-33), by the chat, as
/// OCTRealmManager writes them.
static NSString *const kOCTKeepGroupLeftPrefix = @"kqgroupleft:";
static NSString *const kOCTKeepGroupOutPrefix = @"kqgroupout:";
/// The rows of a copy written in one write, in a pool of their own: a copy of any size is taken back in bounded memory.
static const NSUInteger kOCTKeepRowsPerWrite = 500;

static unsigned long long (^sFreeBytesReader)(NSString *folder);
static NSString *sBuildForTesting;

#pragma mark - Files

/// Whether there is an entry at `path`, whatever it is (a pipe of Realm too).
static BOOL OCTKeepEntryExists(NSString *path)
{
    struct stat info;
    return lstat(path.fileSystemRepresentation, &info) == 0;
}

/// Whether the entries at `one` and `other` are one file (a hard link of it).
static BOOL OCTKeepSameFile(NSString *one, NSString *other)
{
    struct stat first;
    struct stat second;
    return lstat(one.fileSystemRepresentation, &first) == 0 && lstat(other.fileSystemRepresentation, &second) == 0
           && first.st_dev == second.st_dev && first.st_ino == second.st_ino;
}

static unsigned long long OCTKeepFileSize(NSString *path)
{
    struct stat info;
    return lstat(path.fileSystemRepresentation, &info) == 0 ? (unsigned long long)info.st_size : 0;
}

static NSArray<NSString *> *OCTKeepSideSuffixes(void)
{
    return @[@".lock", @".note", @".management"];
}

/// Removes the side files of the database or copy at `path`.
static void OCTKeepRemoveSideFilesOf(NSString *path)
{
    for (NSString *suffix in OCTKeepSideSuffixes()) {
        [[NSFileManager defaultManager] removeItemAtPath:[path stringByAppendingString:suffix] error:nil];
    }
}

/// Removes the clone of a copy beside the database at `live`, with its side files.
static void OCTKeepRemoveClone(NSString *live)
{
    NSString *clone = [live stringByAppendingString:kOCTKeepRestoringSuffix];
    [[NSFileManager defaultManager] removeItemAtPath:clone error:nil];
    OCTKeepRemoveSideFilesOf(clone);
}

static NSArray<NSString *> *OCTKeepEntriesOfFolder(NSString *folder)
{
    return [[NSFileManager defaultManager] contentsOfDirectoryAtPath:folder error:nil] ?: @[];
}

/// Whether `name` is a copy of `kind` of the database `base`, never a side file of it.
static BOOL OCTKeepIsCopyName(NSString *name, NSString *base, NSString *kind)
{
    NSString *pattern = [NSString stringWithFormat:@"\\A%@\\.%@-\\d{8}T\\d{6}Z(-\\d+)?\\z",
                         [NSRegularExpression escapedPatternForString:base], kind];
    NSRegularExpression *expression = [NSRegularExpression regularExpressionWithPattern:pattern options:0 error:nil];
    return [expression firstMatchInString:name options:0 range:NSMakeRange(0, name.length)] != nil;
}

/// Moves `from` to `to` unless an entry is at `to`.
static BOOL OCTKeepMoveExclusively(NSString *from, NSString *to)
{
    return renamex_np(from.fileSystemRepresentation, to.fileSystemRepresentation, RENAME_EXCL) == 0;
}

/// Moves the file at `file` aside as a copy of the database at `live` kept aside (kept-<time>), never over an entry of
/// the folder: its name, or nil and `error`.
static NSString *OCTKeepMoveAside(NSString *file, NSString *live, NSError **error)
{
    NSString *folder = live.stringByDeletingLastPathComponent;
    NSString *name = [OCTKeepHistory nameForBase:live.lastPathComponent
                                            kind:kOCTKeepHistoryKindKept
                                            date:[NSDate date]
                                        existing:OCTKeepEntriesOfFolder(folder)];

    if (! OCTKeepMoveExclusively(file, [folder stringByAppendingPathComponent:name])) {
        if (error) {
            *error = [NSError errorWithDomain:NSPOSIXErrorDomain code:errno userInfo:@{NSFilePathErrorKey : file}];
        }
        return nil;
    }
    return name;
}

/**
 * Whether the database at `path` is open, in this process or another, as Realm tells it to a writer of its own
 * (DB::call_with_lock): its lock file is held, or, in a build for a device, where a reader holds no lock of that file
 * but the pipe of its folder open, that pipe has a reader. A file that cannot be told of counts as open. A lock file
 * this makes goes again.
 */
static BOOL OCTKeepIsOpenElsewhere(NSString *path)
{
    NSString *lockPath = [path stringByAppendingString:@".lock"];
    const BOOL lockExisted = OCTKeepEntryExists(lockPath);
    const int lockFile = open(lockPath.fileSystemRepresentation, O_RDWR | O_CREAT | O_CLOEXEC, 0644);

    if (lockFile < 0) {
        return YES;
    }

    BOOL held = NO;
    int status;
    do {
        status = flock(lockFile, LOCK_EX | LOCK_NB);
    } while (status != 0 && errno == EINTR);

    if (status != 0) {
        held = YES;
    }
    else {
        NSString *fifoPath = [path stringByAppendingString:@".management/lock.fifo"];
        const int fifoWriter = open(fifoPath.fileSystemRepresentation, O_WRONLY | O_NONBLOCK | O_CLOEXEC);

        if (fifoWriter >= 0) {
            held = YES;
            close(fifoWriter);
        }
        else if (errno != ENOENT && errno != ENXIO) {
            held = YES;
        }
        flock(lockFile, LOCK_UN);
    }
    close(lockFile);

    if (! lockExisted) {
        unlink(lockPath.fileSystemRepresentation);
    }
    return held;
}

/// The schema of the database file at `path`, read leaving no side file the read made: RLMNotVersioned and `error`
/// when it cannot be read. A file that is not there is not read (Realm would make one).
static uint64_t OCTKeepSchemaOfFile(NSString *path, NSData *encryptionKey, NSError **error)
{
    if (! OCTKeepEntryExists(path)) {
        if (error) {
            *error = [NSError errorWithDomain:NSCocoaErrorDomain
                                         code:NSFileNoSuchFileError
                                     userInfo:@{NSFilePathErrorKey : path}];
        }
        return RLMNotVersioned;
    }

    NSArray<NSString *> *made = [OCTKeepHistory sideFilesMissingBesideDatabaseAtPath:path];
    NSError *readError = nil;
    uint64_t version = RLMNotVersioned;

    @autoreleasepool {
        version = [RLMRealm schemaVersionAtURL:[NSURL fileURLWithPath:path] encryptionKey:encryptionKey error:&readError];
    }
    [OCTKeepHistory removeSideFiles:made];

    if (version == RLMNotVersioned && error) {
        *error = readError;
    }
    return version;
}

/// The realm of the database or clone at `path`, opened as the realm manager opens a profile (it migrates).
static RLMRealm *OCTKeepOpen(NSString *path, NSData *encryptionKey, NSError **error)
{
    RLMRealmConfiguration *configuration = [OCTRealmManager configurationWithFileURL:[NSURL fileURLWithPath:path]
                                                                       encryptionKey:encryptionKey];
    return [RLMRealm realmWithConfiguration:configuration error:error];
}

/// The value of `key` in the profile's table of keys and values of the database at `path`; nil when it has none or
/// does not open.
static NSString *OCTKeepValueOfDatabase(NSString *path, NSData *encryptionKey, NSString *key)
{
    NSString *value = nil;

    @autoreleasepool {
        RLMRealm *realm = OCTKeepOpen(path, encryptionKey, nil);
        value = [[OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key].value copy];
        [realm invalidate];
    }
    return value;
}

static void OCTKeepSetValue(RLMRealm *realm, NSString *key, NSString *value)
{
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];

    if (row) {
        row.value = value;
        return;
    }
    row = [OCTNgcKeyValue new];
    row.uniqueIdentifier = key;
    row.value = value;
    [realm addObject:row];
}

static unsigned long long OCTKeepFreeBytes(NSString *folder)
{
    unsigned long long (^reader)(NSString *) = nil;

    @synchronized ([OCTKeepHistory class]) {
        reader = sFreeBytesReader;
    }
    if (reader) {
        return reader(folder);
    }

    // As the app counts the room of a file the person asks for (AirFileLimits.freeBytes, OCTNgcGroupFileTransfer).
    if (@available(iOS 11.0, macOS 10.13, *)) {
        NSNumber *important = nil;
        NSURL *url = [NSURL fileURLWithPath:folder isDirectory:YES];

        if ([url getResourceValue:&important forKey:NSURLVolumeAvailableCapacityForImportantUsageKey error:nil]
            && important.longLongValue > 0) {
            return important.unsignedLongLongValue;
        }
    }
    NSNumber *free = [[NSFileManager defaultManager] attributesOfFileSystemForPath:folder error:nil][NSFileSystemFreeSize];
    return free.unsignedLongLongValue;
}

static NSString *OCTKeepBuild(void)
{
    @synchronized ([OCTKeepHistory class]) {
        if (sBuildForTesting) {
            return sBuildForTesting;
        }
    }
    id build = [[NSBundle mainBundle] objectForInfoDictionaryKey:(NSString *)kCFBundleVersionKey];
    return [build isKindOfClass:[NSString class]] && [build length] > 0 ? build : @"0";
}

static NSString *OCTKeepAttemptsPath(NSString *copy)
{
    return [copy stringByAppendingString:kOCTKeepAttemptsSuffix];
}

/// The tries counted beside the copy at `copy`, and the build that made them (nil when none).
static NSInteger OCTKeepCountedAttempts(NSString *copy, NSString **build)
{
    NSString *line = [[NSString stringWithContentsOfFile:OCTKeepAttemptsPath(copy) encoding:NSUTF8StringEncoding error:nil]
                      stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    const NSRange space = line.length > 0 ? [line rangeOfString:@" "] : NSMakeRange(NSNotFound, 0);

    if (space.location == NSNotFound) {
        *build = nil;
        return 0;
    }
    *build = [line substringFromIndex:NSMaxRange(space)];
    return MAX([line substringToIndex:space.location].integerValue, 0);
}

#pragma mark - The rows of a copy

/// What the rule of duplicates reads of `message`, in the chat `chat`, by the author `sender` of the database it goes
/// into: for a group its key and name too, as no contact stands for a member.
static OCTKeepHistoryRow *OCTKeepRowOfMessage(OCTMessageAbstract *message, NSString *chat, NSString *sender)
{
    OCTMessageText *text = message.messageText;
    OCTMessageFile *file = message.messageFile;
    OCTKeepHistoryRow *row = [OCTKeepHistoryRow new];
    row.uniqueIdentifier = message.uniqueIdentifier;
    row.chat = chat;
    row.sender = [NSString stringWithFormat:@"%@|%@|%@",
                  sender ?: @"",
                  (text.groupSenderPubkey ?: file.groupSenderPubkey ?: @"").uppercaseString,
                  text.groupPeerName ?: file.groupPeerName ?: @""];

    if (file) {
        row.kind = @"file";
    }
    else if (message.messageCall) {
        row.kind = @"call";
    }
    else if (message.groupSystemMessage) {
        row.kind = @"system";
    }
    else if (message.groupPrivateMessage) {
        row.kind = @"private";
    }
    else if (text) {
        row.kind = text.type == OCTToxMessageTypeAction ? @"action" : @"text";
    }
    else {
        row.kind = @"other";
    }
    row.text = text.text;
    row.date = message.dateInterval;
    row.msgv3 = text.msgv3HashHex;
    row.groupMsgId = file.groupMsgIdHashHex;
    row.fileId = file.fileIdHex;
    return row;
}

/// The keys under which a row of the database is found as the twin of a row of a copy: its hashes, the id of its file,
/// or, with no hash, its kind, author and second (its words compared by the rule itself).
static NSArray<NSString *> *OCTKeepKeysOfRow(OCTKeepHistoryRow *row)
{
    NSMutableArray<NSString *> *keys = [NSMutableArray new];

    if (row.msgv3.length > 0) {
        [keys addObject:[@"h:" stringByAppendingString:row.msgv3.uppercaseString]];
    }
    if (row.groupMsgId.length > 0) {
        [keys addObject:[@"g:" stringByAppendingString:row.groupMsgId.uppercaseString]];
    }
    if ([row.kind isEqualToString:@"file"] && row.fileId.length > 0) {
        [keys addObject:[@"f:" stringByAppendingString:row.fileId.uppercaseString]];
    }
    if (([row.kind isEqualToString:@"text"] || [row.kind isEqualToString:@"action"]) && row.msgv3.length == 0
        && row.groupMsgId.length == 0) {
        [keys addObject:[NSString stringWithFormat:@"t:%@\x1f%@\x1f%.0f", row.kind, row.sender, floor(row.date)]];
    }
    return keys;
}

/// The values of the plain properties of `object`, no link and no list.
static NSMutableDictionary<NSString *, id> *OCTKeepValuesOf(RLMObject *object)
{
    NSMutableDictionary<NSString *, id> *values = [NSMutableDictionary new];

    for (RLMProperty *property in object.objectSchema.properties) {
        if (property.type == RLMPropertyTypeObject || property.type == RLMPropertyTypeLinkingObjects || property.collection) {
            continue;
        }
        id value = [object valueForKey:property.name];

        if (value) {
            values[property.name] = value;
        }
    }
    return values;
}

/// Whether `message` is a row a push put in that waits for its text (OCTMessageText.pushRow, task 57).
static BOOL OCTKeepIsRowFromPush(OCTMessageAbstract *message)
{
    return message.messageText != nil && message.messageText.pushRow != OCTPushRowStateNone;
}

/// `key`, a key of the profile's table of keys and values, with the key of each chat `renamed` names replaced by the key
/// it has in the target, where it stands whole (not inside a longer key).
static NSString *OCTKeepKeyWithChatsRenamed(NSString *key, NSDictionary<NSString *, NSString *> *renamed)
{
    for (NSString *from in renamed) {
        if (! [key containsString:from]) {
            continue;
        }
        NSString *pattern = [NSString stringWithFormat:@"(?<![A-Za-z0-9-])%@(?![A-Za-z0-9-])",
                             [NSRegularExpression escapedPatternForString:from]];
        NSRegularExpression *whole = [NSRegularExpression regularExpressionWithPattern:pattern options:0 error:nil];
        key = [whole stringByReplacingMatchesInString:key
                                              options:0
                                                range:NSMakeRange(0, key.length)
                                         withTemplate:[NSRegularExpression escapedTemplateForString:renamed[from]]];
    }
    return key;
}

typedef NS_ENUM(NSInteger, OCTKeepMergeMode) {
    /// A copy goes into the database: the database's rows, settings and groups stay as they are.
    OCTKeepMergeModeIntoDatabase,
    /// The database goes into the clone of the copy that takes its place: the copy's rows and settings stay, the
    /// groups both hold take the numbers of the database, and a group only the copy holds is left.
    OCTKeepMergeModeIntoCopy,
};

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, D4-D6): the rows of one database that go into another. Contacts by their key, chats
 * by their contact, a group by its id, Saved Messages as itself; a message that the target holds (the rule of
 * duplicates) goes no second time, anything else goes in with its parts, a key taken in the target made anew. A text
 * takes the place of its twin that is a row from a push (task 57), whichever side holds the text. The settings row and
 * the marks of a call going on or of the chat list stay the target's; the profile's keys and values join, the target's
 * first, but for the marks of the rows from a push, which are the live database's.
 */
@interface OCTKeepMerge : NSObject

- (instancetype)initWithSource:(RLMRealm *)source target:(RLMRealm *)target mode:(OCTKeepMergeMode)mode;
- (BOOL)run:(NSError **)error;

@end

@implementation OCTKeepMerge {
    RLMRealm *_source;
    RLMRealm *_target;
    OCTKeepMergeMode _mode;
    /// The key of each contact, chat and message of the source in the target.
    NSMutableDictionary<NSString *, NSString *> *_friends;
    NSMutableDictionary<NSString *, NSString *> *_chats;
    NSMutableDictionary<NSString *, NSString *> *_messages;
    /// The chats of the target both hold, and those the source brought.
    NSMutableSet<NSString *> *_matchedChats;
    NSMutableSet<NSString *> *_copiedChats;
    /// The messages the source brought, by their key in the target.
    NSMutableArray<NSString *> *_copiedMessages;
    NSMutableSet<NSString *> *_copiedMessageSet;
    /// The chats whose last message is read again.
    NSMutableSet<NSString *> *_touchedChats;
    /// The rows of the target of one chat by the keys of their twins (OCTKeepKeysOfRow), read as the first row of a
    /// copy of that chat comes.
    NSString *_indexedChat;
    NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *_index;
}

- (instancetype)initWithSource:(RLMRealm *)source target:(RLMRealm *)target mode:(OCTKeepMergeMode)mode
{
    self = [super init];

    if (! self) {
        return nil;
    }
    _source = source;
    _target = target;
    _mode = mode;
    _friends = [NSMutableDictionary new];
    _chats = [NSMutableDictionary new];
    _messages = [NSMutableDictionary new];
    _matchedChats = [NSMutableSet new];
    _copiedChats = [NSMutableSet new];
    _copiedMessages = [NSMutableArray new];
    _copiedMessageSet = [NSMutableSet new];
    _touchedChats = [NSMutableSet new];
    return self;
}

- (BOOL)run:(NSError **)error
{
    [_target beginWriteTransaction];
    [self mergeFriends];
    [self mergeFriendRequests];
    [self mergeChats];
    [self mergeGroupPeople];

    if (! [_target commitWriteTransaction:error]) {
        return NO;
    }
    if (! [self mergeMessages:error]) {
        return NO;
    }

    [_target beginWriteTransaction];
    [self linkCopiedMessages];
    [self mergeTopicTimes];
    [self mergeValues];
    [self placeLastMessages];

    if (_mode == OCTKeepMergeModeIntoCopy || _copiedMessages.count > 0 || _copiedChats.count > 0) {
        OCTKeepSetValue(_target, kOCTKeepHistoryNoticeKey, kOCTKeepHistoryNoticeRestored);
    }
    return [_target commitWriteTransaction:error];
}

- (NSString *)freeKey:(NSString *)key ofClass:(Class)class
{
    if (key.length > 0 && ! [class objectInRealm:_target forPrimaryKey:key]) {
        return key;
    }
    return [[NSUUID UUID] UUIDString];
}

- (RLMObject *)addRowLike:(RLMObject *)object ofClass:(Class)class
{
    NSMutableDictionary<NSString *, id> *values = OCTKeepValuesOf(object);
    values[@"uniqueIdentifier"] = [self freeKey:[object valueForKey:@"uniqueIdentifier"] ofClass:class];
    return [class createInRealm:_target withValue:values];
}

- (void)mergeFriends
{
    for (OCTFriend *friend in [OCTFriend allObjectsInRealm:_source]) {
        OCTFriend *match = [OCTFriend objectInRealm:_target forPrimaryKey:friend.uniqueIdentifier];

        if (! match && friend.publicKey.length > 0) {
            match = [[OCTFriend objectsInRealm:_target where:@"publicKey ==[c] %@", friend.publicKey] firstObject];
        }
        if (! match) {
            match = (OCTFriend *)[self addRowLike:friend ofClass:[OCTFriend class]];
        }
        _friends[friend.uniqueIdentifier] = match.uniqueIdentifier;
    }
}

- (void)mergeFriendRequests
{
    for (OCTFriendRequest *request in [OCTFriendRequest allObjectsInRealm:_source]) {
        if ([OCTFriendRequest objectInRealm:_target forPrimaryKey:request.uniqueIdentifier]
            || [[OCTFriendRequest objectsInRealm:_target where:@"publicKey ==[c] %@", request.publicKey] count] > 0) {
            continue;
        }
        [self addRowLike:request ofClass:[OCTFriendRequest class]];
    }
}

- (OCTChat *)targetChatOf:(OCTChat *)chat
{
    OCTChat *match = [OCTChat objectInRealm:_target forPrimaryKey:chat.uniqueIdentifier];

    if (match) {
        return match;
    }
    if (chat.isGroup) {
        if (chat.groupChatIdHex.length == 0) {
            return nil;
        }
        return [[OCTChat objectsInRealm:_target where:@"isGroup == YES AND groupChatIdHex ==[c] %@", chat.groupChatIdHex]
                firstObject];
    }
    if (chat.isSavedMessages) {
        return [[OCTChat objectsInRealm:_target where:@"isSavedMessages == YES"] firstObject];
    }
    if (chat.friends.count == 1) {
        OCTFriend *only = [chat.friends firstObject];
        NSString *friend = _friends[only.uniqueIdentifier];

        if (friend) {
            return [[OCTChat objectsInRealm:_target
                                      where:@"isGroup == NO AND isSavedMessages == NO AND ANY friends.uniqueIdentifier == %@", friend]
                    firstObject];
        }
    }
    return nil;
}

- (void)removeValueForKey:(NSString *)key
{
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:_target forPrimaryKey:key];

    if (row) {
        [_target deleteObject:row];
    }
}

/// A group left with its history, as OCTRealmManager leaves one (markGroupLeftKeepingHistoryForChat:).
- (void)markGroupLeft:(OCTChat *)group
{
    group.groupNumber = -1;
    NSString *key = [kOCTKeepGroupLeftPrefix stringByAppendingString:group.uniqueIdentifier];

    if (! [OCTNgcKeyValue objectInRealm:_target forPrimaryKey:key]) {
        OCTKeepSetValue(_target, key, @"1");
    }
}

- (void)mergeChats
{
    for (OCTChat *chat in [OCTChat allObjectsInRealm:_source]) {
        OCTChat *match = [self targetChatOf:chat];

        if (match) {
            _chats[chat.uniqueIdentifier] = match.uniqueIdentifier;
            [_matchedChats addObject:match.uniqueIdentifier];
            match.lastActivityDateInterval = MAX(match.lastActivityDateInterval, chat.lastActivityDateInterval);
            match.lastReadDateInterval = MAX(match.lastReadDateInterval, chat.lastReadDateInterval);

            if (match.enteredText.length == 0 && chat.enteredText.length > 0) {
                match.enteredText = chat.enteredText;
            }
            // The database made in place of the copy knows the groups of the save as toxcore numbers them now.
            if (chat.isGroup && _mode == OCTKeepMergeModeIntoCopy) {
                match.groupNumber = chat.groupNumber;
                [self removeValueForKey:[kOCTKeepGroupLeftPrefix stringByAppendingString:match.uniqueIdentifier]];
                [self removeValueForKey:[kOCTKeepGroupOutPrefix stringByAppendingString:match.uniqueIdentifier]];
            }
            continue;
        }

        OCTChat *copy = (OCTChat *)[self addRowLike:chat ofClass:[OCTChat class]];

        for (OCTFriend *friend in chat.friends) {
            OCTFriend *mapped = [OCTFriend objectInRealm:_target
                                           forPrimaryKey:_friends[friend.uniqueIdentifier] ?: friend.uniqueIdentifier];
            if (mapped) {
                [copy.friends addObject:mapped];
            }
        }
        _chats[chat.uniqueIdentifier] = copy.uniqueIdentifier;
        [_copiedChats addObject:copy.uniqueIdentifier];
        [_touchedChats addObject:copy.uniqueIdentifier];

        // A group only the copy knows has no number of toxcore now: it is left, with its history, until the save
        // brings it back (OCTRealmManager getOrCreateGroupChatWithGroupNumber:..., by its id).
        if (copy.isGroup && _mode == OCTKeepMergeModeIntoDatabase) {
            [self markGroupLeft:copy];
        }
    }

    if (_mode == OCTKeepMergeModeIntoCopy) {
        for (OCTChat *group in [OCTChat objectsInRealm:_target where:@"isGroup == YES"]) {
            if (! [_matchedChats containsObject:group.uniqueIdentifier] && ! [_copiedChats containsObject:group.uniqueIdentifier]) {
                [self markGroupLeft:group];
            }
        }
    }
}

- (void)mergeGroupPeople
{
    for (OCTGroupPeer *peer in [OCTGroupPeer allObjectsInRealm:_source]) {
        NSString *chat = _chats[peer.chatUniqueIdentifier] ?: peer.chatUniqueIdentifier;
        NSString *key = [NSString stringWithFormat:@"%@:%u", chat, (unsigned int)peer.peerId];

        if ([OCTGroupPeer objectInRealm:_target forPrimaryKey:key]) {
            continue;
        }
        NSMutableDictionary<NSString *, id> *values = OCTKeepValuesOf(peer);
        values[@"uniqueIdentifier"] = key;
        values[@"chatUniqueIdentifier"] = chat;
        [OCTGroupPeer createInRealm:_target withValue:values];
    }

    for (OCTGroupMember *member in [OCTGroupMember allObjectsInRealm:_source]) {
        NSString *chat = _chats[member.chatUniqueIdentifier] ?: member.chatUniqueIdentifier;
        NSString *key = [NSString stringWithFormat:@"%@:%@", chat, member.publicKeyHex.lowercaseString];

        if ([OCTGroupMember objectInRealm:_target forPrimaryKey:key]) {
            continue;
        }
        NSMutableDictionary<NSString *, id> *values = OCTKeepValuesOf(member);
        values[@"uniqueIdentifier"] = key;
        values[@"chatUniqueIdentifier"] = chat;
        [OCTGroupMember createInRealm:_target withValue:values];
    }
}

/// The rows of the target of `chat` by the keys of their twins; those the source brought are never twins.
- (NSDictionary<NSString *, NSMutableArray<NSString *> *> *)indexOfChat:(NSString *)chat
{
    if ([_indexedChat isEqualToString:chat]) {
        return _index;
    }
    _indexedChat = chat;
    _index = [NSMutableDictionary new];

    for (OCTMessageAbstract *message in [OCTMessageAbstract objectsInRealm:_target where:@"chatUniqueIdentifier == %@", chat]) {
        if ([_copiedMessageSet containsObject:message.uniqueIdentifier]) {
            continue;
        }
        OCTKeepHistoryRow *row = OCTKeepRowOfMessage(message, chat, message.senderUniqueIdentifier);

        for (NSString *key in OCTKeepKeysOfRow(row)) {
            if (! _index[key]) {
                _index[key] = [NSMutableArray new];
            }
            [_index[key] addObject:message.uniqueIdentifier];
        }
    }
    return _index;
}

/// The key of the row of the target that `row` of the source is, nil when none is.
- (NSString *)twinOfRow:(OCTKeepHistoryRow *)row
{
    OCTMessageAbstract *same = [OCTMessageAbstract objectInRealm:_target forPrimaryKey:row.uniqueIdentifier];

    if (same && ! [_copiedMessageSet containsObject:same.uniqueIdentifier]) {
        return same.uniqueIdentifier;
    }

    NSDictionary<NSString *, NSMutableArray<NSString *> *> *index = [self indexOfChat:row.chat];

    for (NSString *key in OCTKeepKeysOfRow(row)) {
        for (NSString *candidate in index[key]) {
            OCTMessageAbstract *message = [OCTMessageAbstract objectInRealm:_target forPrimaryKey:candidate];

            if (message
                && [OCTKeepHistory row:row duplicatesRow:OCTKeepRowOfMessage(message, row.chat, message.senderUniqueIdentifier)]) {
                return candidate;
            }
        }
    }
    return nil;
}

/// The target's row from a push whose text the source brings goes, with its text, as a text that comes over Tox takes
/// it (OCTRealmManager takePushRow:...); the chat's last message is found again.
- (void)removeRowFromPush:(OCTMessageAbstract *)row
{
    [_touchedChats addObject:row.chatUniqueIdentifier];

    if (row.messageText) {
        [_target deleteObject:row.messageText];
    }
    [_target deleteObject:row];
}

- (void)mergeMessage:(OCTMessageAbstract *)message
{
    NSString *chat = _chats[message.chatUniqueIdentifier] ?: message.chatUniqueIdentifier;
    NSString *sender = message.senderUniqueIdentifier ? (_friends[message.senderUniqueIdentifier] ?: message.senderUniqueIdentifier)
                       : nil;
    NSString *twin = [self twinOfRow:OCTKeepRowOfMessage(message, chat, sender)];

    if (twin) {
        OCTMessageAbstract *held = [OCTMessageAbstract objectInRealm:_target forPrimaryKey:twin];

        // A row from a push stands for its text until the text comes (docs/PUSH_PREVIEWS.md): the text of the source
        // takes the place of its twin from a push, with all its fields; a row from a push of the source stays out.
        if (! OCTKeepIsRowFromPush(held) || OCTKeepIsRowFromPush(message)) {
            _messages[message.uniqueIdentifier] = twin;
            return;
        }
        [self removeRowFromPush:held];
    }

    NSMutableDictionary<NSString *, id> *values = OCTKeepValuesOf(message);
    values[@"uniqueIdentifier"] = [self freeKey:message.uniqueIdentifier ofClass:[OCTMessageAbstract class]];
    values[@"chatUniqueIdentifier"] = chat;

    if (sender) {
        values[@"senderUniqueIdentifier"] = sender;
    }
    OCTMessageAbstract *copy = [OCTMessageAbstract createInRealm:_target withValue:values];

    if (message.messageText) {
        copy.messageText = (OCTMessageText *)[self addRowLike:message.messageText ofClass:[OCTMessageText class]];
    }
    if (message.messageFile) {
        copy.messageFile = (OCTMessageFile *)[self addRowLike:message.messageFile ofClass:[OCTMessageFile class]];
    }
    // A row of the journal of calls goes as any message does (docs/KEEP-HISTORY.md, D6).
    if (message.messageCall) {
        copy.messageCall = (OCTMessageCall *)[self addRowLike:message.messageCall ofClass:[OCTMessageCall class]];
    }
    _messages[message.uniqueIdentifier] = copy.uniqueIdentifier;
    [_copiedMessages addObject:copy.uniqueIdentifier];
    [_copiedMessageSet addObject:copy.uniqueIdentifier];
    [_touchedChats addObject:chat];
}

- (BOOL)mergeMessages:(NSError **)error
{
    RLMResults<OCTMessageAbstract *> *rows = [[OCTMessageAbstract allObjectsInRealm:_source] sortedResultsUsingDescriptors:@[
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"chatUniqueIdentifier" ascending:YES],
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"dateInterval" ascending:YES],
    ]];
    const NSUInteger count = rows.count;
    NSError *writeError = nil;
    BOOL written = YES;

    for (NSUInteger start = 0; start < count && written; start += kOCTKeepRowsPerWrite) {
        @autoreleasepool {
            [_target beginWriteTransaction];

            for (NSUInteger index = start; index < MIN(start + kOCTKeepRowsPerWrite, count); index++) {
                [self mergeMessage:rows[index]];
            }
            written = [_target commitWriteTransaction:&writeError];
        }
    }
    if (! written && error) {
        *error = writeError;
    }
    return written;
}

/// The links of the rows brought to other rows (the first part of a whole, the file of a caption) to their keys in
/// the target.
- (void)linkCopiedMessages
{
    for (NSString *key in _copiedMessages) {
        @autoreleasepool {
            OCTMessageAbstract *copy = [OCTMessageAbstract objectInRealm:_target forPrimaryKey:key];
            NSString *first = copy.groupWholeFirst.length > 0 ? _messages[copy.groupWholeFirst] : nil;
            NSString *file = copy.beginCaptionOf.length > 0 ? _messages[copy.beginCaptionOf] : nil;

            if (first && ! [first isEqualToString:copy.groupWholeFirst]) {
                copy.groupWholeFirst = first;
            }
            if (file && ! [file isEqualToString:copy.beginCaptionOf]) {
                copy.beginCaptionOf = file;
            }
        }
    }
}

- (void)mergeTopicTimes
{
    for (OCTForumTopicDated *dated in [OCTForumTopicDated allObjectsInRealm:_source]) {
        NSString *message = _messages[dated.messageUniqueIdentifier];

        if (! message || ! [_copiedMessageSet containsObject:message]) {
            continue;
        }
        const NSRange bar = [dated.uniqueIdentifier rangeOfString:@"|" options:NSBackwardsSearch];
        NSString *key = bar.location == NSNotFound ? [[NSUUID UUID] UUIDString]
                        : [message stringByAppendingString:[dated.uniqueIdentifier substringFromIndex:bar.location]];

        if ([OCTForumTopicDated objectInRealm:_target forPrimaryKey:key]) {
            continue;
        }
        NSMutableDictionary<NSString *, id> *values = OCTKeepValuesOf(dated);
        values[@"uniqueIdentifier"] = key;
        values[@"chatUniqueIdentifier"] = _chats[dated.chatUniqueIdentifier] ?: dated.chatUniqueIdentifier;
        values[@"messageUniqueIdentifier"] = message;
        [OCTForumTopicDated createInRealm:_target withValue:values];
    }
}

- (void)mergeValues
{
    NSMutableDictionary<NSString *, NSString *> *renamed = [NSMutableDictionary new];

    [_chats enumerateKeysAndObjectsUsingBlock:^(NSString *from, NSString *to, BOOL *stop) {
        if (! [from isEqualToString:to]) {
            renamed[from] = to;
        }
    }];

    for (OCTNgcKeyValue *row in [OCTNgcKeyValue allObjectsInRealm:_source]) {
        NSString *key = row.uniqueIdentifier;

        if ([key hasPrefix:kOCTKeepValuePrefix]) {
            continue;
        }
        key = OCTKeepKeyWithChatsRenamed(key, renamed);
        OCTNgcKeyValue *held = [OCTNgcKeyValue objectInRealm:_target forPrimaryKey:key];

        if (! held) {
            OCTKeepSetValue(_target, key, row.value ?: @"");
        }
        else if (_mode == OCTKeepMergeModeIntoCopy && [key hasPrefix:kOCTPushRowMarkKeyPrefix]) {
            // When a key of a text, a delete or a preview was taken is the live database's (docs/KEEP-HISTORY.md).
            held.value = row.value;
        }
    }
}

- (void)placeLastMessages
{
    for (NSString *key in _touchedChats) {
        OCTChat *chat = [OCTChat objectInRealm:_target forPrimaryKey:key];

        if (chat) {
            chat.lastMessage = [OCTRealmManager lastMessageOfChat:chat inRealm:_target];
        }
    }
}

@end

#pragma mark - OCTKeepHistory

@implementation OCTKeepHistoryRow
@end

@implementation OCTKeepHistory

#pragma mark - The rules (tools/keep-history/build_keep_vectors.py)

+ (NSString *)nameForBase:(NSString *)base
                     kind:(NSString *)kind
                     date:(NSDate *)date
                 existing:(NSArray<NSString *> *)existing
{
    NSDateFormatter *formatter = [NSDateFormatter new];
    formatter.locale = [NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"];
    formatter.calendar = [[NSCalendar alloc] initWithCalendarIdentifier:NSCalendarIdentifierGregorian];
    formatter.timeZone = [NSTimeZone timeZoneForSecondsFromGMT:0];
    formatter.dateFormat = @"yyyyMMdd'T'HHmmss'Z'";
    NSString *first = [NSString stringWithFormat:@"%@.%@-%@", base, kind, [formatter stringFromDate:date]];

    NSMutableSet<NSString *> *taken = [NSMutableSet setWithCapacity:existing.count];
    for (NSString *name in existing) {
        [taken addObject:name.lowercaseString];
    }

    NSString *name = first;
    for (NSUInteger number = 2; [taken containsObject:name.lowercaseString]; number++) {
        name = [NSString stringWithFormat:@"%@-%lu", first, (unsigned long)number];
    }
    return name;
}

+ (BOOL)isCandidateName:(NSString *)name base:(NSString *)base
{
    return [name isEqualToString:[base stringByAppendingString:kOCTKeepLegacySuffix]]
           || OCTKeepIsCopyName(name, base, kOCTKeepHistoryKindKept);
}

+ (OCTKeepHistoryFailure)failureOfError:(NSError *)error
{
    if (! error) {
        return OCTKeepHistoryFailureUnopenable;
    }
    if ([error.domain isEqualToString:RLMErrorDomain]) {
        NSString *message = error.userInfo[NSLocalizedDescriptionKey] ?: @"";

        if (error.code == RLMErrorSchemaMismatch || [message rangeOfString:@"is less than last set version"].location != NSNotFound) {
            return OCTKeepHistoryFailureNewer;
        }
        switch (error.code) {
            case RLMErrorFilePermissionDenied:
            case RLMErrorFileExists:
            case RLMErrorFileNotFound:
            case RLMErrorIncompatibleLockFile:
            case RLMErrorAlreadyOpen:
                return OCTKeepHistoryFailureUnavailable;
            default:
                return OCTKeepHistoryFailureUnopenable;
        }
    }
    if ([error.domain isEqualToString:NSPOSIXErrorDomain] || [error.domain isEqualToString:RLMUnknownSystemErrorDomain]) {
        return OCTKeepHistoryFailureUnavailable;
    }
    return OCTKeepHistoryFailureUnopenable;
}

+ (OCTKeepHistoryDecision)decisionForCandidate:(NSString *)candidate
                                    liveExists:(BOOL)liveExists
                                liveFallbackOf:(NSString *)liveFallbackOf
                                     copyBytes:(unsigned long long)copyBytes
                                     freeBytes:(unsigned long long)freeBytes
                                    unfinished:(NSInteger)unfinished
                                  attemptBuild:(NSString *)attemptBuild
                                         build:(NSString *)build
                                    copySchema:(NSNumber *)copySchema
                                     appSchema:(uint64_t)appSchema
{
    if (freeBytes < kOCTKeepHistorySpaceMargin || freeBytes - kOCTKeepHistorySpaceMargin < copyBytes) {
        return OCTKeepHistoryDecisionSkipSpace;
    }
    const NSInteger counted = [attemptBuild isEqualToString:build] ? unfinished : 0;

    if (counted >= kOCTKeepHistoryMaxUnfinishedAttempts) {
        return OCTKeepHistoryDecisionSkipAttempts;
    }
    if (copySchema && copySchema.unsignedLongLongValue > appSchema) {
        return OCTKeepHistoryDecisionSkipNewer;
    }
    if (! liveExists || [liveFallbackOf isEqualToString:candidate]) {
        return OCTKeepHistoryDecisionSwap;
    }
    return OCTKeepHistoryDecisionMerge;
}

+ (BOOL)row:(OCTKeepHistoryRow *)row duplicatesRow:(OCTKeepHistoryRow *)other
{
    if ([row.uniqueIdentifier isEqualToString:other.uniqueIdentifier]) {
        return YES;
    }
    if (! [row.chat isEqualToString:other.chat]) {
        return NO;
    }
    if (row.msgv3.length > 0 && [row.msgv3.uppercaseString isEqualToString:other.msgv3.uppercaseString]) {
        return YES;
    }
    if (row.groupMsgId.length > 0 && [row.groupMsgId.uppercaseString isEqualToString:other.groupMsgId.uppercaseString]) {
        return YES;
    }
    if ([row.kind isEqualToString:@"file"] && [other.kind isEqualToString:@"file"] && row.fileId.length > 0
        && [row.fileId.uppercaseString isEqualToString:other.fileId.uppercaseString]) {
        return YES;
    }

    const BOOL hashless = row.msgv3.length == 0 && row.groupMsgId.length == 0 && other.msgv3.length == 0
                          && other.groupMsgId.length == 0;
    const BOOL sameSender = (row.sender == nil && other.sender == nil) || [row.sender isEqualToString:other.sender];
    const BOOL sameText = (row.text == nil && other.text == nil) || [row.text isEqualToString:other.text];

    return ([row.kind isEqualToString:@"text"] || [row.kind isEqualToString:@"action"]) && hashless
           && [row.kind isEqualToString:other.kind] && sameSender && sameText && floor(row.date) == floor(other.date);
}

+ (BOOL)beginAttemptForCopyAtPath:(NSString *)path build:(NSString *)build
{
    NSString *countedBuild = nil;
    NSInteger unfinished = OCTKeepCountedAttempts(path, &countedBuild);

    if (! [countedBuild isEqualToString:build]) {
        unfinished = 0;
    }
    if (unfinished >= kOCTKeepHistoryMaxUnfinishedAttempts) {
        return NO;
    }
    // A try that cannot be counted is not made: a start that ended in it would make it again at every start.
    NSString *line = [NSString stringWithFormat:@"%ld %@", (long)(unfinished + 1), build];
    return [line writeToFile:OCTKeepAttemptsPath(path) atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

+ (void)endAttemptForCopyAtPath:(NSString *)path
{
    [[NSFileManager defaultManager] removeItemAtPath:OCTKeepAttemptsPath(path) error:nil];
}

+ (BOOL)folderHoldsHistoryOfDatabaseAtPath:(NSString *)path
{
    NSString *base = path.lastPathComponent;
    NSArray<NSString *> *single = @[
        [base stringByAppendingString:kOCTKeepLegacySuffix],
        [base stringByAppendingString:kOCTKeepRestoringSuffix],
        [base stringByAppendingString:kOCTKeepCompactionSuffix],
    ];

    for (NSString *name in OCTKeepEntriesOfFolder(path.stringByDeletingLastPathComponent)) {
        if ([single containsObject:name]) {
            return YES;
        }
        for (NSString *kind in @[kOCTKeepHistoryKindKept, kOCTKeepHistoryKindRestored, kOCTKeepHistoryKindFallback]) {
            if (OCTKeepIsCopyName(name, base, kind)) {
                return YES;
            }
        }
    }
    return NO;
}

+ (BOOL)isKeptFileName:(NSString *)name base:(NSString *)base
{
    NSMutableArray<NSString *> *starts = [NSMutableArray new];

    for (NSString *suffix in @[kOCTKeepLegacySuffix, kOCTKeepRestoringSuffix, kOCTKeepCompactionSuffix,
                               kOCTKeepCompactionMarkSuffix]) {
        [starts addObject:[base stringByAppendingString:suffix]];
    }
    for (NSString *kind in @[kOCTKeepHistoryKindKept, kOCTKeepHistoryKindRestored, kOCTKeepHistoryKindFallback]) {
        [starts addObject:[NSString stringWithFormat:@"%@.%@-", base, kind]];
    }
    for (NSString *start in starts) {
        if ([name hasPrefix:start]) {
            return YES;
        }
    }
    return NO;
}

+ (void)setFreeBytesReaderForTesting:(unsigned long long (^)(NSString *folder))reader
{
    @synchronized (self) {
        sFreeBytesReader = [reader copy];
    }
}

+ (void)setBuildForTesting:(NSString *)build
{
    @synchronized (self) {
        sBuildForTesting = [build copy];
    }
}

#pragma mark - What the realm manager and the factory share

+ (NSError *)stopErrorWithCode:(OCTManagerInitError)code underlyingError:(NSError *)underlying
{
    NSString *reason = code == OCTManagerInitErrorDatabaseNewerThanApp
                       ? @"The database was written by a newer version of the app. Nothing was changed."
                       : @"The database cannot be reached now. Nothing was changed.";
    NSMutableDictionary<NSString *, id> *userInfo = [@{
        NSLocalizedDescriptionKey : @"Cannot create OCTManager",
        NSLocalizedFailureReasonErrorKey : reason,
    } mutableCopy];

    if (underlying) {
        userInfo[NSUnderlyingErrorKey] = underlying;
    }
    return [NSError errorWithDomain:kOCTManagerErrorDomain code:code userInfo:userInfo];
}

+ (NSArray<NSString *> *)sideFilesMissingBesideDatabaseAtPath:(NSString *)path
{
    NSMutableArray<NSString *> *missing = [NSMutableArray new];

    for (NSString *suffix in OCTKeepSideSuffixes()) {
        NSString *side = [path stringByAppendingString:suffix];

        if (! OCTKeepEntryExists(side)) {
            [missing addObject:side];
        }
    }
    return missing;
}

+ (void)removeSideFiles:(NSArray<NSString *> *)paths
{
    for (NSString *side in paths) {
        if (OCTKeepEntryExists(side)) {
            [[NSFileManager defaultManager] removeItemAtPath:side error:nil];
        }
    }
}

+ (OCTKeepHistoryFailure)failureOfOpenOfDatabaseAtPath:(NSString *)path
                                         encryptionKey:(NSData *)encryptionKey
                                                 error:(NSError *)error
{
    const OCTKeepHistoryFailure failure = [self failureOfError:error];

    if (failure != OCTKeepHistoryFailureUnopenable) {
        return failure;
    }
    if (! OCTKeepEntryExists(path)) {
        return OCTKeepHistoryFailureUnavailable;
    }

    NSError *readError = nil;
    const uint64_t version = OCTKeepSchemaOfFile(path, encryptionKey, &readError);

    if (version != RLMNotVersioned && version > [OCTRealmManager currentSchemaVersion]) {
        return OCTKeepHistoryFailureNewer;
    }
    if (version == RLMNotVersioned && [self failureOfError:readError] != OCTKeepHistoryFailureUnopenable) {
        return [self failureOfError:readError];
    }
    return OCTKeepIsOpenElsewhere(path) ? OCTKeepHistoryFailureUnavailable : OCTKeepHistoryFailureUnopenable;
}

+ (NSString *)keepAsideDatabaseAtPath:(NSString *)path error:(NSError **)error
{
    return OCTKeepMoveAside(path, path, error);
}

+ (BOOL)writeValues:(NSDictionary<NSString *, NSString *> *)values
    intoDatabaseAtPath:(NSString *)path
         encryptionKey:(NSData *)encryptionKey
                 error:(NSError **)error
{
    NSError *writeError = nil;
    BOOL written = NO;

    @autoreleasepool {
        RLMRealm *realm = OCTKeepOpen(path, encryptionKey, &writeError);

        if (realm) {
            [realm beginWriteTransaction];
            [values enumerateKeysAndObjectsUsingBlock:^(NSString *key, NSString *value, BOOL *stop) {
                OCTKeepSetValue(realm, key, value);
            }];
            written = [realm commitWriteTransaction:&writeError];

            if (realm.inWriteTransaction) {
                [realm cancelWriteTransaction];
            }
            [realm invalidate];
        }
    }
    if (! written && error) {
        *error = writeError;
    }
    return written;
}

#pragma mark - A start

/// Reads the schema of the file at `path`, which the open reads: NO and the error of the stop when a newer version
/// wrote it or it cannot be reached now; else whether it opens, of a schema this build migrates.
+ (BOOL)readsDatabaseAtPath:(NSString *)path encryptionKey:(NSData *)encryptionKey opens:(BOOL *)opens error:(NSError **)error
{
    NSError *readError = nil;
    const uint64_t version = OCTKeepSchemaOfFile(path, encryptionKey, &readError);
    const OCTKeepHistoryFailure failure = version == RLMNotVersioned ? [self failureOfError:readError]
                                          : (version > [OCTRealmManager currentSchemaVersion] ? OCTKeepHistoryFailureNewer
                                             : OCTKeepHistoryFailureUnopenable);
    *opens = version != RLMNotVersioned && failure != OCTKeepHistoryFailureNewer;

    if (failure == OCTKeepHistoryFailureNewer) {
        OCTLogWarn(@"keep: %@ was written by a newer version (schema %llu); the start stops, nothing changes",
                   path.lastPathComponent, version);
        if (error) {
            *error = [self stopErrorWithCode:OCTManagerInitErrorDatabaseNewerThanApp
                             underlyingError:version == RLMNotVersioned ? readError : nil];
        }
        return NO;
    }
    if (failure == OCTKeepHistoryFailureUnavailable) {
        OCTLogWarn(@"keep: %@ cannot be reached now (%@); the start stops, nothing changes", path.lastPathComponent, readError);
        if (error) {
            *error = [self stopErrorWithCode:OCTManagerInitErrorDatabaseUnavailable underlyingError:readError];
        }
        return NO;
    }
    return YES;
}

+ (BOOL)prepareDatabaseAtURL:(NSURL *)url encryptionKey:(NSData *)encryptionKey error:(NSError **)error
{
    NSString *live = url.path;
    NSString *folder = live.stringByDeletingLastPathComponent;
    BOOL isFolder = NO;

    if (! [[NSFileManager defaultManager] fileExistsAtPath:folder isDirectory:&isFolder] || ! isFolder) {
        return YES;
    }
    // A database open now, here or elsewhere, is left to the open as it is; a later start takes its copies back.
    if (OCTKeepIsOpenElsewhere(live)) {
        OCTLogInfo(@"keep: the database is open; nothing of its folder changes now");
        return YES;
    }

    // What the open reads: the database, and the file of a compaction that did not end, which goes back first. A file
    // of a newer version, or one that cannot be reached now, stops the start before anything of the folder changes.
    NSString *precompact = [live stringByAppendingString:kOCTKeepCompactionSuffix];
    const BOOL putsBack = OCTKeepEntryExists(precompact) && ! OCTKeepSameFile(precompact, live);
    BOOL liveOpens = NO;
    BOOL precompactOpens = NO;

    if (OCTKeepEntryExists(live) && ! [self readsDatabaseAtPath:live encryptionKey:encryptionKey opens:&liveOpens error:error]) {
        return NO;
    }
    if (putsBack && ! [self readsDatabaseAtPath:precompact encryptionKey:encryptionKey opens:&precompactOpens error:error]) {
        return NO;
    }

    // A clone a start did not finish goes; its copy stays, with the try counted.
    OCTKeepRemoveClone(live);

    if (putsBack && ! precompactOpens) {
        // The file of a compaction that no open reads is not put back: it stays aside as a copy, tried at each start.
        NSError *asideError = nil;
        NSString *kept = OCTKeepMoveAside(precompact, live, &asideError);
        OCTLogWarn(@"keep: the file of a compaction does not open; %@", kept ? [@"kept aside as " stringByAppendingString:kept]
                   : [NSString stringWithFormat:@"it stays as it is (%@)", asideError]);
    }
    else if (OCTKeepEntryExists(precompact)) {
        NSString *kept = [OCTRealmManager putBackUnfinishedCompactionAtURL:url encryptionKey:encryptionKey];

        if (putsBack && ! OCTKeepEntryExists(precompact)) {
            liveOpens = YES;
            OCTLogWarn(@"keep: the file as it was before a compaction is back%@",
                       kept ? [@"; the file it replaced is kept aside as " stringByAppendingString:kept] : @"");
        }
    }

    // A database that never opens is left to the open, which keeps it aside and makes one in its place (D3).
    if (OCTKeepEntryExists(live) && ! liveOpens) {
        return YES;
    }

    [self nameLegacyCopyOfDatabaseAtPath:live encryptionKey:encryptionKey];

    NSMutableArray<NSString *> *remaining = [NSMutableArray new];
    for (NSString *name in OCTKeepEntriesOfFolder(folder)) {
        if ([self isCandidateName:name base:live.lastPathComponent]) {
            [remaining addObject:name];
        }
    }
    if (remaining.count == 0) {
        return YES;
    }
    // The newest first, as their files were last written.
    [remaining sortUsingComparator:^NSComparisonResult (NSString *one, NSString *other) {
        NSDate *first = [[NSFileManager defaultManager] attributesOfItemAtPath:[folder stringByAppendingPathComponent:one]
                                                                         error:nil].fileModificationDate;
        NSDate *second = [[NSFileManager defaultManager] attributesOfItemAtPath:[folder stringByAppendingPathComponent:other]
                                                                          error:nil].fileModificationDate;
        const NSComparisonResult byDate = [second ?: [NSDate distantPast] compare:first ?: [NSDate distantPast]];
        return byDate != NSOrderedSame ? byDate : [other compare:one];
    }];

    BOOL liveExists = OCTKeepEntryExists(live);
    NSString *fallbackOf = liveExists ? OCTKeepValueOfDatabase(live, encryptionKey, kOCTKeepHistoryFallbackKey) : nil;

    // Each copy once: the one the database was made in place of first, in its place; then the others, into it.
    while (remaining.count > 0) {
        NSString *candidate = (fallbackOf && [remaining containsObject:fallbackOf]) ? fallbackOf : remaining.firstObject;
        [remaining removeObject:candidate];

        if ([self takeBackCopy:candidate
              ofDatabaseAtPath:live
                 encryptionKey:encryptionKey
                    liveExists:liveExists
                liveFallbackOf:fallbackOf]) {
            liveExists = YES;
            fallbackOf = OCTKeepValueOfDatabase(live, encryptionKey, kOCTKeepHistoryFallbackKey);
        }
    }
    return YES;
}

/// The copy an earlier build moved aside (.corrupt) takes a name of its own; the database, made in its place by that
/// build, names it first, so that the copy takes its place again with what it holds.
+ (void)nameLegacyCopyOfDatabaseAtPath:(NSString *)live encryptionKey:(NSData *)encryptionKey
{
    NSString *legacy = [live stringByAppendingString:kOCTKeepLegacySuffix];

    if (! OCTKeepEntryExists(legacy)) {
        return;
    }
    NSString *folder = live.stringByDeletingLastPathComponent;
    NSString *name = [self nameForBase:live.lastPathComponent
                                  kind:kOCTKeepHistoryKindKept
                                  date:[NSDate date]
                              existing:OCTKeepEntriesOfFolder(folder)];

    if (OCTKeepEntryExists(live)) {
        NSError *markError = nil;

        if (! [self writeValues:@{kOCTKeepHistoryFallbackKey : name} intoDatabaseAtPath:live encryptionKey:encryptionKey error:&markError]) {
            OCTLogWarn(@"keep: the database does not name the copy an earlier build moved aside: %@", markError);
        }
    }
    if (OCTKeepMoveExclusively(legacy, [folder stringByAppendingPathComponent:name])) {
        OCTKeepRemoveSideFilesOf(legacy);
        OCTLogWarn(@"keep: the copy an earlier build moved aside is %@", name);
    }
    else {
        OCTLogWarn(@"keep: the copy an earlier build moved aside keeps its name (errno %d)", errno);
    }
}

/**
 * Takes the copy `candidate` back, as the rules decide, on a clone of it; the copy itself never opens and stays
 * beside the database under a name of its own (restored-<time>). YES when the copy took the place of the database.
 * A try that stopped on an exception stays counted, as one the app did not live through; any other that did not take
 * the copy back ends, and a later start tries again.
 */
+ (BOOL)takeBackCopy:(NSString *)candidate
    ofDatabaseAtPath:(NSString *)live
       encryptionKey:(NSData *)encryptionKey
          liveExists:(BOOL)liveExists
      liveFallbackOf:(NSString *)fallbackOf
{
    NSString *folder = live.stringByDeletingLastPathComponent;
    NSString *copy = [folder stringByAppendingPathComponent:candidate];
    NSString *build = OCTKeepBuild();
    NSString *attemptBuild = nil;
    const NSInteger unfinished = OCTKeepCountedAttempts(copy, &attemptBuild);
    const uint64_t appSchema = [OCTRealmManager currentSchemaVersion];

    OCTKeepHistoryDecision decision = [self decisionForCandidate:candidate
                                                      liveExists:liveExists
                                                  liveFallbackOf:fallbackOf
                                                       copyBytes:OCTKeepFileSize(copy)
                                                       freeBytes:OCTKeepFreeBytes(folder)
                                                      unfinished:unfinished
                                                    attemptBuild:attemptBuild
                                                           build:build
                                                      copySchema:nil
                                                       appSchema:appSchema];
    if (decision == OCTKeepHistoryDecisionSkipSpace || decision == OCTKeepHistoryDecisionSkipAttempts) {
        OCTLogWarn(@"keep: %@ waits (%@)", candidate,
                   decision == OCTKeepHistoryDecisionSkipSpace ? @"no room for it" : @"two tries of this build did not end");
        return NO;
    }
    // A try that cannot be counted is not made: a start that ended in it would make it again at every start.
    if (! [self beginAttemptForCopyAtPath:copy build:build]) {
        OCTLogWarn(@"keep: %@ waits (the try cannot be counted)", candidate);
        return NO;
    }

    NSString *clone = [live stringByAppendingString:kOCTKeepRestoringSuffix];
    NSError *cloneError = nil;
    BOOL taken = NO;
    BOOL thrown = NO;

    if ([[NSFileManager defaultManager] copyItemAtPath:copy toPath:clone error:&cloneError]) {
        NSError *readError = nil;
        const uint64_t version = OCTKeepSchemaOfFile(clone, encryptionKey, &readError);

        if (version == RLMNotVersioned) {
            OCTLogWarn(@"keep: %@ does not open (%@); a later start tries again", candidate, readError);
        }
        else {
            decision = [self decisionForCandidate:candidate
                                       liveExists:liveExists
                                   liveFallbackOf:fallbackOf
                                        copyBytes:0
                                        freeBytes:ULLONG_MAX
                                       unfinished:0
                                     attemptBuild:nil
                                            build:build
                                       copySchema:@(version)
                                        appSchema:appSchema];
            if (decision == OCTKeepHistoryDecisionSwap) {
                taken = [self swapClone:clone intoDatabaseAtPath:live encryptionKey:encryptionKey liveExists:liveExists
                                 thrown:&thrown];
            }
            else if (decision == OCTKeepHistoryDecisionMerge) {
                taken = [self mergeFrom:clone into:live encryptionKey:encryptionKey mode:OCTKeepMergeModeIntoDatabase
                                 thrown:&thrown];
            }
            else {
                OCTLogWarn(@"keep: %@ was written by a newer version (schema %llu); a later build takes it back", candidate,
                           version);
            }
        }
    }
    else {
        OCTLogWarn(@"keep: %@ cannot be cloned (%@); a later start tries again", candidate, cloneError);
    }
    OCTKeepRemoveClone(live);

    if (! taken) {
        if (! thrown) {
            [self endAttemptForCopyAtPath:copy];
        }
        return NO;
    }

    NSString *restored = [self nameForBase:live.lastPathComponent
                                      kind:kOCTKeepHistoryKindRestored
                                      date:[NSDate date]
                                  existing:OCTKeepEntriesOfFolder(folder)];
    if (OCTKeepMoveExclusively(copy, [folder stringByAppendingPathComponent:restored])) {
        OCTKeepRemoveSideFilesOf(copy);
        OCTLogWarn(@"keep: %@ is back (%@) and kept as %@", candidate,
                   decision == OCTKeepHistoryDecisionSwap ? @"in place of the database" : @"in the database", restored);
    }
    else {
        OCTLogWarn(@"keep: %@ is back and keeps its name (errno %d)", candidate, errno);
    }
    [self endAttemptForCopyAtPath:copy];
    return decision == OCTKeepHistoryDecisionSwap;
}

/// The database at `live` goes into the clone, which takes its place; the database stays beside it
/// (fallback-<time>), a second name of it, until the owner of the device decides (docs/KEEP-HISTORY.md, Not handled).
+ (BOOL)swapClone:(NSString *)clone
    intoDatabaseAtPath:(NSString *)live
         encryptionKey:(NSData *)encryptionKey
            liveExists:(BOOL)liveExists
                thrown:(BOOL *)thrown
{
    if (! [self mergeFrom:liveExists ? live : nil into:clone encryptionKey:encryptionKey mode:OCTKeepMergeModeIntoCopy
                   thrown:thrown]) {
        return NO;
    }
    if (OCTKeepIsOpenElsewhere(live)) {
        OCTLogWarn(@"keep: the database opened meanwhile; the copy takes its place at a later start");
        return NO;
    }

    NSString *folder = live.stringByDeletingLastPathComponent;
    NSString *fallback = nil;

    if (liveExists) {
        fallback = [folder stringByAppendingPathComponent:[self nameForBase:live.lastPathComponent
                                                                       kind:kOCTKeepHistoryKindFallback
                                                                       date:[NSDate date]
                                                                   existing:OCTKeepEntriesOfFolder(folder)]];
        if (link(live.fileSystemRepresentation, fallback.fileSystemRepresentation) != 0) {
            OCTLogWarn(@"keep: the database cannot be kept beside the copy (errno %d); it stays in place", errno);
            return NO;
        }
    }
    if (rename(clone.fileSystemRepresentation, live.fileSystemRepresentation) != 0) {
        OCTLogWarn(@"keep: the copy cannot take the place of the database (errno %d); the database stays", errno);
        if (fallback) {
            unlink(fallback.fileSystemRepresentation);
        }
        return NO;
    }
    OCTKeepRemoveSideFilesOf(clone);
    return YES;
}

/**
 * The rows of the database at `sourcePath` go into the one at `targetPath` (OCTKeepMerge), both opened as the realm
 * manager opens a profile and let go of after it, in this pool; with no source only the notice of the chat list is
 * written. An exception stops it with nothing of the target's write left open, and says so in `thrown`.
 */
+ (BOOL)mergeFrom:(NSString *)sourcePath
             into:(NSString *)targetPath
    encryptionKey:(NSData *)encryptionKey
             mode:(OCTKeepMergeMode)mode
           thrown:(BOOL *)thrown
{
    NSError *mergeError = nil;
    BOOL merged = NO;

    @autoreleasepool {
        RLMRealm *target = nil;
        RLMRealm *source = nil;

        @try {
            target = OCTKeepOpen(targetPath, encryptionKey, &mergeError);
            source = (target && sourcePath) ? OCTKeepOpen(sourcePath, encryptionKey, &mergeError) : nil;

            if (target && source) {
                merged = [[[OCTKeepMerge alloc] initWithSource:source target:target mode:mode] run:&mergeError];
            }
            else if (target && ! sourcePath) {
                [target beginWriteTransaction];
                OCTKeepSetValue(target, kOCTKeepHistoryNoticeKey, kOCTKeepHistoryNoticeRestored);
                merged = [target commitWriteTransaction:&mergeError];
            }
        }
        @catch (NSException *exception) {
            OCTLogError(@"keep: the rows of %@ did not go into %@: %@ %@", sourcePath.lastPathComponent,
                        targetPath.lastPathComponent, exception.name, exception.reason);
            *thrown = YES;
            merged = NO;
        }
        if (target.inWriteTransaction) {
            [target cancelWriteTransaction];
        }
        [source invalidate];
        [target invalidate];
    }
    if (! merged && ! *thrown) {
        OCTLogWarn(@"keep: the rows of %@ did not go into %@: %@", sourcePath.lastPathComponent, targetPath.lastPathComponent,
                   mergeError);
    }
    return merged;
}

@end
