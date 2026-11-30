// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupOwnSentLedger.h"
#import "OCTGroupOwnKeys.h"
#import "OCTLogging.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcHskStore.h"

static const NSUInteger kOCTGroupOwnSentLedgerMaxEntriesPerGroup = 2000;
static const NSUInteger kOCTGroupOwnSentLedgerMaxGroups = 300;

static NSString *const kOCTGroupOwnSentLedgerEntryPrefix = @"kqownsent_";
static NSString *const kOCTGroupOwnSentLedgerSlotPrefix = @"kqownslot_";
static NSString *const kOCTGroupOwnSentLedgerMetaPrefix = @"kqownmeta_";
static NSString *const kOCTGroupOwnSentLedgerGroupsRow = @"kqowngroups";
static NSString *const kOCTGroupOwnSentLedgerBackfilledRow = @"kqownbackfill";
static NSString *const kOCTGroupOwnSentLedgerBackfilledValue = @"1";

static const NSUInteger kOCTGroupOwnSentLedgerMessageIdHexLength = 8;
static const NSUInteger kOCTGroupOwnSentLedgerSha256HexLength = 64;

/// A decimal number of digits only, or -1.
static int64_t OCTGroupOwnSentLedgerNumber(NSString *string)
{
    if (string.length == 0 || string.length > 18) {
        return -1;
    }

    int64_t value = 0;

    for (NSUInteger i = 0; i < string.length; i++) {
        unichar c = [string characterAtIndex:i];

        if (c < '0' || c > '9') {
            return -1;
        }

        value = value * 10 + (c - '0');
    }

    return value;
}

static BOOL OCTGroupOwnSentLedgerIsLowerHex(NSString *string, NSUInteger length)
{
    if (string.length != length) {
        return NO;
    }

    for (NSUInteger i = 0; i < length; i++) {
        unichar c = [string characterAtIndex:i];

        if (! ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
            return NO;
        }
    }

    return YES;
}

/// A message id as stored: 8 hex digits in lower case, or nil.
static NSString *OCTGroupOwnSentLedgerNormalizedMessageIdHex(NSString *messageIdHex)
{
    NSString *lower = [messageIdHex stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]].lowercaseString;

    return OCTGroupOwnSentLedgerIsLowerHex(lower, kOCTGroupOwnSentLedgerMessageIdHexLength) ? lower : nil;
}

#pragma mark - Entry

@implementation OCTGroupOwnSentLedgerEntry

- (instancetype)initWithChatIdHex:(NSString *)chatIdHex
                     messageIdHex:(NSString *)messageIdHex
                              seq:(int64_t)seq
                      sentSeconds:(int64_t)sentSeconds
                        authorKey:(NSString *)authorKey
                        sha256Hex:(NSString *)sha256Hex
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _chatIdHex = [chatIdHex copy];
    _messageIdHex = [messageIdHex copy];
    _seq = seq;
    _sentSeconds = sentSeconds;
    _authorKey = [authorKey copy];
    _sha256Hex = [sha256Hex copy];

    return self;
}

@end

#pragma mark - Text

@implementation OCTGroupOwnSentLedgerText

- (instancetype)initWithTextData:(NSData *)textData
                       messageId:(uint32_t)messageId
                       authorKey:(NSString *)authorKey
                     sentSeconds:(int64_t)sentSeconds
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _textData = [textData copy];
    _messageId = messageId;
    _authorKey = [authorKey copy];
    _sentSeconds = sentSeconds;

    return self;
}

@end

#pragma mark - Meta and slot

/// The number the next entry of a group takes, and when an entry of the group was written last (seconds).
@interface OCTGroupOwnSentLedgerMeta : NSObject

@property (nonatomic, assign, readonly) int64_t nextSeq;
@property (nonatomic, assign, readonly) int64_t lastWriteSeconds;
/// Whether the row is there: a group without one has used no slot.
@property (nonatomic, assign, readonly) BOOL stored;

- (instancetype)initWithNextSeq:(int64_t)nextSeq lastWriteSeconds:(int64_t)lastWriteSeconds stored:(BOOL)stored;
+ (instancetype)metaFromStored:(nullable NSString *)stored;
- (NSString *)storedValue;

@end

@implementation OCTGroupOwnSentLedgerMeta

- (instancetype)initWithNextSeq:(int64_t)nextSeq lastWriteSeconds:(int64_t)lastWriteSeconds stored:(BOOL)stored
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _nextSeq = nextSeq;
    _lastWriteSeconds = lastWriteSeconds;
    _stored = stored;

    return self;
}

/// The meta row read back; one that is none reads as no row, and the ring starts over its slots.
+ (instancetype)metaFromStored:(nullable NSString *)stored
{
    NSRange colon = [stored rangeOfString:@":"];

    if (stored != nil && colon.location != NSNotFound && colon.location > 0) {
        int64_t next = OCTGroupOwnSentLedgerNumber([stored substringToIndex:colon.location]);
        int64_t last = OCTGroupOwnSentLedgerNumber([stored substringFromIndex:colon.location + 1]);

        if (next >= 0 && last >= 0) {
            return [[self alloc] initWithNextSeq:next lastWriteSeconds:last stored:YES];
        }
    }

    return [[self alloc] initWithNextSeq:0 lastWriteSeconds:0 stored:NO];
}

- (NSString *)storedValue
{
    return [NSString stringWithFormat:@"%lld:%lld", (long long)self.nextSeq, (long long)self.lastWriteSeconds];
}

@end

/// A slot of the ring: the entry it holds.
@interface OCTGroupOwnSentLedgerSlot : NSObject

@property (nonatomic, assign, readonly) int64_t seq;
@property (nonatomic, copy, readonly) NSString *messageIdHex;

+ (nullable instancetype)slotFromStored:(nullable NSString *)stored;

@end

@implementation OCTGroupOwnSentLedgerSlot

+ (nullable instancetype)slotFromStored:(nullable NSString *)stored
{
    NSRange colon = [stored rangeOfString:@":"];

    if (stored == nil || colon.location == NSNotFound) {
        return nil;
    }

    int64_t seq = OCTGroupOwnSentLedgerNumber([stored substringToIndex:colon.location]);
    NSString *messageIdHex = OCTGroupOwnSentLedgerNormalizedMessageIdHex([stored substringFromIndex:colon.location + 1]);

    if (seq < 0 || messageIdHex == nil) {
        return nil;
    }

    OCTGroupOwnSentLedgerSlot *slot = [self new];
    slot->_seq = seq;
    slot->_messageIdHex = [messageIdHex copy];
    return slot;
}

@end

#pragma mark - Ledger

@interface OCTGroupOwnSentLedger ()

@property (nonatomic, copy, readonly) OCTGroupOwnSentLedgerGetValueBlock getValueBlock;
@property (nonatomic, copy, readonly) OCTGroupOwnSentLedgerApplyBlock applyBlock;
/// The meta rows as read or written this run, by chat id.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupOwnSentLedgerMeta *> *metas;
/// The chat ids with entries as read or written this run; nil until read.
@property (nonatomic, copy, nullable) NSArray<NSString *> *groupsWithEntries;
@property (nonatomic, assign) BOOL backfilled;

@end

@implementation OCTGroupOwnSentLedger

+ (NSUInteger)maxEntriesPerGroup
{
    return kOCTGroupOwnSentLedgerMaxEntriesPerGroup;
}

+ (NSUInteger)maxGroups
{
    return kOCTGroupOwnSentLedgerMaxGroups;
}

#pragma mark - Pure decisions

+ (OCTGroupOwnSentLedgerVerdict)verdictForRelayed:(BOOL)relayed
                                   previousOwnKey:(BOOL)previousOwnKey
                                            entry:(nullable OCTGroupOwnSentLedgerEntry *)entry
                                        chatIdHex:(nullable NSString *)chatIdHex
                                        messageId:(uint32_t)messageId
                                        authorKey:(nullable NSString *)authorKey
                                         textData:(nullable NSData *)textData
{
    if (! relayed || ! previousOwnKey) {
        return OCTGroupOwnSentLedgerVerdictNotOurs;
    }

    NSString *chat = [OCTGroupOwnKeys normalizedKey:chatIdHex];
    NSString *key = [OCTGroupOwnKeys normalizedKey:authorKey];

    if (entry == nil
        || chat == nil || ! [chat isEqualToString:entry.chatIdHex]
        || ! [[self messageIdHexForMessageId:messageId] isEqualToString:entry.messageIdHex]
        || key == nil || ! [key isEqualToString:entry.authorKey]) {
        return OCTGroupOwnSentLedgerVerdictUnproved;
    }

    return [self entry:entry coversTextData:textData] ? OCTGroupOwnSentLedgerVerdictOurs : OCTGroupOwnSentLedgerVerdictUnproved;
}

+ (BOOL)entry:(nullable OCTGroupOwnSentLedgerEntry *)entry coversTextData:(nullable NSData *)textData
{
    NSString *hash = [self sha256HexOfData:textData];

    return entry != nil && hash != nil && [entry.sha256Hex isEqualToString:hash];
}

+ (nullable NSString *)sha256HexOfData:(nullable NSData *)data
{
    return [OCTNgcHskStore hexFromData:OCTNgcHistSigSha256(data)];
}

+ (NSString *)messageIdHexForMessageId:(uint32_t)messageId
{
    return [NSString stringWithFormat:@"%08x", messageId];
}

+ (NSString *)entryRowForChatIdHex:(NSString *)chatIdHex messageIdHex:(NSString *)messageIdHex
{
    return [NSString stringWithFormat:@"%@%@|%@", kOCTGroupOwnSentLedgerEntryPrefix, chatIdHex, messageIdHex];
}

+ (NSString *)slotRowForChatIdHex:(NSString *)chatIdHex slot:(NSUInteger)slot
{
    return [NSString stringWithFormat:@"%@%@|%lu", kOCTGroupOwnSentLedgerSlotPrefix, chatIdHex, (unsigned long)slot];
}

+ (NSString *)metaRowForChatIdHex:(NSString *)chatIdHex
{
    return [kOCTGroupOwnSentLedgerMetaPrefix stringByAppendingString:chatIdHex];
}

+ (NSString *)groupsRow
{
    return kOCTGroupOwnSentLedgerGroupsRow;
}

+ (NSString *)backfilledRow
{
    return kOCTGroupOwnSentLedgerBackfilledRow;
}

+ (nullable NSString *)entryValueWithSeq:(int64_t)seq
                             sentSeconds:(int64_t)sentSeconds
                               authorKey:(nullable NSString *)authorKey
                               sha256Hex:(nullable NSString *)sha256Hex
{
    NSString *key = [OCTGroupOwnKeys normalizedKey:authorKey];

    if (seq < 0 || sentSeconds < 0 || key == nil || ! OCTGroupOwnSentLedgerIsLowerHex(sha256Hex, kOCTGroupOwnSentLedgerSha256HexLength)) {
        return nil;
    }

    return [NSString stringWithFormat:@"%lld:%lld:%@:%@", (long long)seq, (long long)sentSeconds, key, sha256Hex];
}

+ (nullable OCTGroupOwnSentLedgerEntry *)entryWithChatIdHex:(nullable NSString *)chatIdHex
                                               messageIdHex:(nullable NSString *)messageIdHex
                                                     stored:(nullable NSString *)stored
{
    NSString *chat = [OCTGroupOwnKeys normalizedKey:chatIdHex];
    NSString *messageId = OCTGroupOwnSentLedgerNormalizedMessageIdHex(messageIdHex);

    if (stored == nil || chat == nil || messageId == nil) {
        return nil;
    }

    NSArray<NSString *> *parts = [stored componentsSeparatedByString:@":"];

    if (parts.count != 4) {
        return nil;
    }

    int64_t seq = OCTGroupOwnSentLedgerNumber(parts[0]);
    int64_t sentSeconds = OCTGroupOwnSentLedgerNumber(parts[1]);
    NSString *key = [OCTGroupOwnKeys normalizedKey:parts[2]];

    if (seq < 0 || sentSeconds < 0 || key == nil || ! [key isEqualToString:parts[2]]
        || ! OCTGroupOwnSentLedgerIsLowerHex(parts[3], kOCTGroupOwnSentLedgerSha256HexLength)) {
        return nil;
    }

    return [[OCTGroupOwnSentLedgerEntry alloc] initWithChatIdHex:chat
                                                    messageIdHex:messageId
                                                             seq:seq
                                                     sentSeconds:sentSeconds
                                                       authorKey:key
                                                       sha256Hex:parts[3]];
}

+ (NSUInteger)slotOfSeq:(int64_t)seq
{
    int64_t slot = seq % (int64_t)kOCTGroupOwnSentLedgerMaxEntriesPerGroup;

    return (NSUInteger)(slot < 0 ? slot + (int64_t)kOCTGroupOwnSentLedgerMaxEntriesPerGroup : slot);
}

+ (nullable NSString *)leastRecentlyWrittenOf:(NSDictionary<NSString *, NSNumber *> *)lastWriteSecondsByChatIdHex
{
    NSString *oldest = nil;
    int64_t oldestAt = INT64_MAX;

    for (NSString *chat in lastWriteSecondsByChatIdHex) {
        int64_t at = lastWriteSecondsByChatIdHex[chat].longLongValue;

        if (oldest == nil || at < oldestAt || (at == oldestAt && [chat compare:oldest] == NSOrderedAscending)) {
            oldest = chat;
            oldestAt = at;
        }
    }

    return oldest;
}

#pragma mark - Lifecycle

- (instancetype)initWithGetValueBlock:(OCTGroupOwnSentLedgerGetValueBlock)getValueBlock
                           applyBlock:(OCTGroupOwnSentLedgerApplyBlock)applyBlock
{
    NSParameterAssert(getValueBlock);
    NSParameterAssert(applyBlock);

    self = [super init];

    if (! self) {
        return nil;
    }

    _getValueBlock = [getValueBlock copy];
    _applyBlock = [applyBlock copy];
    _metas = [NSMutableDictionary dictionary];

    return self;
}

#pragma mark - Public

- (BOOL)recordTextData:(NSData *)textData
             messageId:(uint32_t)messageId
             authorKey:(NSString *)authorKey
             chatIdHex:(NSString *)chatIdHex
           sentSeconds:(int64_t)sentSeconds
{
    if (textData == nil || authorKey == nil) {
        return NO;
    }

    OCTGroupOwnSentLedgerText *text = [[OCTGroupOwnSentLedgerText alloc] initWithTextData:textData
                                                                               messageId:messageId
                                                                               authorKey:authorKey
                                                                             sentSeconds:sentSeconds];

    return [self recordTexts:@[ text ] chatIdHex:chatIdHex] == 1;
}

- (NSUInteger)recordTexts:(NSArray<OCTGroupOwnSentLedgerText *> *)texts chatIdHex:(NSString *)chatIdHex
{
    NSString *chat = [OCTGroupOwnKeys normalizedKey:chatIdHex];

    if (chat == nil || texts.count == 0) {
        return 0;
    }

    // The rows of the entries, before the lock: a hash for each, and nothing of a text that is no entry.
    NSMutableArray<NSString *> *messageIdHexes = [NSMutableArray arrayWithCapacity:texts.count];
    NSMutableArray<NSArray *> *entryParts = [NSMutableArray arrayWithCapacity:texts.count];

    for (OCTGroupOwnSentLedgerText *text in texts) {
        NSString *key = [OCTGroupOwnKeys normalizedKey:text.authorKey];
        NSString *hash = [[self class] sha256HexOfData:text.textData];

        if (text.messageId == 0 || [[self class] entryValueWithSeq:0 sentSeconds:text.sentSeconds authorKey:key sha256Hex:hash] == nil) {
            continue;
        }

        [messageIdHexes addObject:[[self class] messageIdHexForMessageId:text.messageId]];
        [entryParts addObject:@[ @(text.sentSeconds), key, hash ]];
    }

    if (messageIdHexes.count == 0) {
        return 0;
    }

    @synchronized(self) {
        NSMutableDictionary<NSString *, NSString *> *values = [NSMutableDictionary dictionary];
        NSMutableOrderedSet<NSString *> *removedKeys = [NSMutableOrderedSet orderedSet];

        // The group among those with entries; a new one past the bound drops the one written to least recently.
        NSArray<NSString *> *groups = [self loadedGroupsWithEntries];
        NSMutableArray<NSString *> *nextGroups = nil;
        NSMutableArray<NSString *> *droppedGroups = [NSMutableArray array];

        if (! [groups containsObject:chat]) {
            nextGroups = [groups mutableCopy];

            while (nextGroups.count >= kOCTGroupOwnSentLedgerMaxGroups) {
                NSMutableDictionary<NSString *, NSNumber *> *lastWrites = [NSMutableDictionary dictionaryWithCapacity:nextGroups.count];

                for (NSString *group in nextGroups) {
                    lastWrites[group] = @([self metaForChatIdHex:group].lastWriteSeconds);
                }

                NSString *dropped = [[self class] leastRecentlyWrittenOf:lastWrites];

                if (dropped == nil) {
                    break;
                }

                [self addRowsOfGroup:dropped toRemovedKeys:removedKeys];
                [nextGroups removeObject:dropped];
                [droppedGroups addObject:dropped];
            }

            [nextGroups addObject:chat];
            values[kOCTGroupOwnSentLedgerGroupsRow] = [nextGroups componentsJoinedByString:@","];
        }

        OCTGroupOwnSentLedgerMeta *meta = [self metaForChatIdHex:chat];
        int64_t seq = meta.nextSeq;
        int64_t lastWriteSeconds = meta.lastWriteSeconds;

        for (NSUInteger i = 0; i < messageIdHexes.count; i++, seq++) {
            NSString *messageIdHex = messageIdHexes[i];
            const int64_t sentSeconds = [entryParts[i][0] longLongValue];

            // The entry the new one pushes out of the ring goes, unless its message id was written again since: the
            // entry is then the later one's, which a later slot holds. A row that is no entry goes too. What this very
            // write puts in a row counts as the row.
            NSString *slotRow = [[self class] slotRowForChatIdHex:chat slot:[[self class] slotOfSeq:seq]];
            OCTGroupOwnSentLedgerSlot *pushedOut = [OCTGroupOwnSentLedgerSlot slotFromStored:values[slotRow] ?: self.getValueBlock(slotRow)];

            if (pushedOut != nil) {
                NSString *pushedRow = [[self class] entryRowForChatIdHex:chat messageIdHex:pushedOut.messageIdHex];
                NSString *pushedStored = values[pushedRow];

                if (pushedStored == nil && ! [removedKeys containsObject:pushedRow]) {
                    pushedStored = self.getValueBlock(pushedRow);
                }

                if (pushedStored != nil) {
                    OCTGroupOwnSentLedgerEntry *pushedEntry = [[self class] entryWithChatIdHex:chat
                                                                                  messageIdHex:pushedOut.messageIdHex
                                                                                        stored:pushedStored];

                    if (pushedEntry == nil || pushedEntry.seq == pushedOut.seq) {
                        [values removeObjectForKey:pushedRow];
                        [removedKeys addObject:pushedRow];
                    }
                }
            }

            values[slotRow] = [NSString stringWithFormat:@"%lld:%@", (long long)seq, messageIdHex];
            values[[[self class] entryRowForChatIdHex:chat messageIdHex:messageIdHex]] =
                [[self class] entryValueWithSeq:seq sentSeconds:sentSeconds authorKey:entryParts[i][1] sha256Hex:entryParts[i][2]];
            lastWriteSeconds = MAX(lastWriteSeconds, sentSeconds);
        }

        OCTGroupOwnSentLedgerMeta *nextMeta = [[OCTGroupOwnSentLedgerMeta alloc] initWithNextSeq:seq
                                                                                lastWriteSeconds:lastWriteSeconds
                                                                                          stored:YES];
        values[[[self class] metaRowForChatIdHex:chat]] = [nextMeta storedValue];

        if (! self.applyBlock(values, removedKeys.array)) {
            // Nothing of it holds: the next text takes the same number again.
            OCTLogWarn(@"texts of ours to a group were not put in the ledger");
            return 0;
        }

        for (NSString *dropped in droppedGroups) {
            [self.metas removeObjectForKey:dropped];
            OCTLogInfo(@"the group written to least recently made room in the ledger of our texts");
        }

        if (nextGroups != nil) {
            self.groupsWithEntries = nextGroups;
        }

        self.metas[chat] = nextMeta;
        return messageIdHexes.count;
    }
}

- (nullable OCTGroupOwnSentLedgerEntry *)entryForChatIdHex:(nullable NSString *)chatIdHex messageId:(uint32_t)messageId
{
    NSString *chat = [OCTGroupOwnKeys normalizedKey:chatIdHex];

    if (chat == nil || messageId == 0) {
        return nil;
    }

    NSString *messageIdHex = [[self class] messageIdHexForMessageId:messageId];

    return [[self class] entryWithChatIdHex:chat
                               messageIdHex:messageIdHex
                                     stored:self.getValueBlock([[self class] entryRowForChatIdHex:chat messageIdHex:messageIdHex])];
}

- (BOOL)isBackfilled
{
    @synchronized(self) {
        if (! self.backfilled) {
            self.backfilled = [self.getValueBlock(kOCTGroupOwnSentLedgerBackfilledRow) isEqualToString:kOCTGroupOwnSentLedgerBackfilledValue];
        }

        return self.backfilled;
    }
}

- (BOOL)markBackfilled
{
    @synchronized(self) {
        if (! self.applyBlock(@{ kOCTGroupOwnSentLedgerBackfilledRow: kOCTGroupOwnSentLedgerBackfilledValue }, @[])) {
            OCTLogWarn(@"the mark that the ledger of our texts was filled from the history was not stored");
            return NO;
        }

        self.backfilled = YES;
        return YES;
    }
}

#pragma mark - Private

/// Under the lock.
- (NSArray<NSString *> *)loadedGroupsWithEntries
{
    if (self.groupsWithEntries == nil) {
        NSMutableArray<NSString *> *groups = [NSMutableArray array];
        NSString *stored = self.getValueBlock(kOCTGroupOwnSentLedgerGroupsRow);

        for (NSString *part in (stored.length > 0 ? [stored componentsSeparatedByString:@","] : @[])) {
            NSString *group = [OCTGroupOwnKeys normalizedKey:part];

            if (group != nil && ! [groups containsObject:group]) {
                [groups addObject:group];
            }
        }

        self.groupsWithEntries = groups;
    }

    return self.groupsWithEntries;
}

/// Under the lock.
- (OCTGroupOwnSentLedgerMeta *)metaForChatIdHex:(NSString *)chat
{
    OCTGroupOwnSentLedgerMeta *meta = self.metas[chat];

    if (meta == nil) {
        meta = [OCTGroupOwnSentLedgerMeta metaFromStored:self.getValueBlock([[self class] metaRowForChatIdHex:chat])];
        self.metas[chat] = meta;
    }

    return meta;
}

/// Every entry and slot of the group, and its meta row. Under the lock.
- (void)addRowsOfGroup:(NSString *)chat toRemovedKeys:(NSMutableOrderedSet<NSString *> *)removedKeys
{
    OCTGroupOwnSentLedgerMeta *meta = [self metaForChatIdHex:chat];
    const int64_t used = meta.stored
        ? MIN(meta.nextSeq, (int64_t)kOCTGroupOwnSentLedgerMaxEntriesPerGroup)
        : (int64_t)kOCTGroupOwnSentLedgerMaxEntriesPerGroup;

    for (int64_t slot = 0; slot < used; slot++) {
        NSString *slotRow = [[self class] slotRowForChatIdHex:chat slot:(NSUInteger)slot];
        NSString *stored = self.getValueBlock(slotRow);

        if (stored == nil) {
            continue;
        }

        OCTGroupOwnSentLedgerSlot *ref = [OCTGroupOwnSentLedgerSlot slotFromStored:stored];

        if (ref != nil) {
            [removedKeys addObject:[[self class] entryRowForChatIdHex:chat messageIdHex:ref.messageIdHex]];
        }

        [removedKeys addObject:slotRow];
    }

    [removedKeys addObject:[[self class] metaRowForChatIdHex:chat]];
}

@end
