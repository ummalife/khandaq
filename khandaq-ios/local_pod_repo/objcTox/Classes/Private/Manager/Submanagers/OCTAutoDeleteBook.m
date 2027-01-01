// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Realm/Realm.h>

#import "OCTAutoDeleteBook.h"
#import "OCTSubmanagerChats.h"
#import "OCTRealmManager.h"
#import "OCTChat.h"
#import "OCTFriend.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTMessageCall.h"
#import "OCTNgcKeyValue.h"
#import "OCTLogging.h"

NSString *const kOCTAutoDeleteLinePayloadKey = @"autoDelete";
NSString *const kOCTAutoDeleteLinePeriodKey = @"period";
NSString *const kOCTAutoDeleteDefaultKey = @"kqad_default";
NSString *const kOCTAutoDeletePersonKeyPrefix = @"kqad_p:";
NSNotificationName const kOCTAutoDeleteHeldDidChangeNotification = @"OCTAutoDeleteHeldDidChange";
NSString *const kOCTAutoDeleteFriendKeyKey = @"friendKey";
NSString *const kOCTAutoDeleteGroupKeyPrefix = @"kqad_g:";
const int64_t kOCTAutoDeleteGroupPendingMs = 10 * 60 * 1000;
const NSUInteger kOCTAutoDeleteGroupPendingMost = 256;
/// Khandaq Community: no timer, and no end taken for it (section 2, rule 3; OCTNewMemberHistory keeps its id).
static NSString *const kOCTAutoDeleteCommunityChatIdHex = @"CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F";

static const NSUInteger kPublicKeyHexLength = 64;

#pragma mark - What a device holds

@implementation OCTAutoDeleteHeld

- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed
{
    return [self initWithTimer:timer changes:changes confirmed:confirmed sentAtMs:0];
}

- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed
                     sentAtMs:(int64_t)sentAtMs
{
    self = [super init];
    if (self) {
        _timer = timer;
        _changes = [changes copy];
        _confirmed = confirmed;
        _sentAtMs = MAX(sentAtMs, 0);
    }
    return self;
}

- (OCTAutoDeleteHeld *)sending:(int64_t)atMs
{
    return [[OCTAutoDeleteHeld alloc] initWithTimer:self.timer changes:self.changes confirmed:self.confirmed sentAtMs:atMs];
}

static int64_t OCTADInt(id value)
{
    return [value isKindOfClass:[NSNumber class]] ? [value longLongValue] : 0;
}

static OCTAutoDeleteChanger OCTADChanger(id value)
{
    const int64_t raw = OCTADInt(value);
    return raw == OCTAutoDeleteChangerMe ? OCTAutoDeleteChangerMe
           : (raw == OCTAutoDeleteChangerThem ? OCTAutoDeleteChangerThem : OCTAutoDeleteChangerNobody);
}

+ (nullable OCTAutoDeleteHeld *)heldFromJSON:(nullable NSString *)json
{
    NSData *data = [json dataUsingEncoding:NSUTF8StringEncoding];
    if (data.length == 0) {
        return nil;
    }
    NSDictionary *object = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
    if (! [object isKindOfClass:[NSDictionary class]]) {
        return nil;
    }
    const int64_t period = OCTADInt(object[@"period"]);
    const int64_t version = OCTADInt(object[@"version"]);
    if (version < 0 || (period != 0 && ! [OCTAutoDelete isValidPeriod:period])) {
        return nil;
    }
    OCTAutoDeleteTimer *timer = [[OCTAutoDeleteTimer alloc] initWithPeriod:period
                                                                   version:version
                                                                   changer:OCTADChanger(object[@"changer"])
                                                                      atMs:OCTADInt(object[@"at"])
                                                                 byDefault:[object[@"default"] boolValue]];
    NSMutableArray<OCTAutoDeleteChange *> *changes = [NSMutableArray new];
    NSArray *list = [object[@"changes"] isKindOfClass:[NSArray class]] ? object[@"changes"] : @[];
    for (NSDictionary *one in list) {
        if (! [one isKindOfClass:[NSDictionary class]]) {
            continue;
        }
        const int64_t changePeriod = OCTADInt(one[@"period"]);
        if (changePeriod != 0 && ! [OCTAutoDelete isValidPeriod:changePeriod]) {
            continue;
        }
        [changes addObject:[[OCTAutoDeleteChange alloc] initWithVersion:OCTADInt(one[@"version"])
                                                                 period:changePeriod
                                                                   atMs:OCTADInt(one[@"at"])
                                                                changer:OCTADChanger(one[@"changer"])
                                                              byDefault:[one[@"default"] boolValue]]];
    }
    id confirmed = object[@"confirmed"];
    // A value written before the time of the send was kept has none (section 11, rule 3).
    return [[OCTAutoDeleteHeld alloc] initWithTimer:timer
                                            changes:changes
                                          confirmed:[confirmed isKindOfClass:[NSNumber class]] ? @([confirmed boolValue]) : nil
                                           sentAtMs:OCTADInt(object[@"sentAt"])];
}

- (NSString *)JSONString
{
    NSMutableArray *changes = [NSMutableArray new];
    for (OCTAutoDeleteChange *change in self.changes) {
        [changes addObject:@{
             @"version" : @(change.version),
             @"period" : @(change.period),
             @"at" : @(change.atMs),
             @"changer" : @(change.changer),
             @"default" : @(change.byDefault),
        }];
    }
    NSMutableDictionary *object = [@{
                                       @"period" : @(self.timer.period),
                                       @"version" : @(self.timer.version),
                                       @"changer" : @(self.timer.changer),
                                       @"at" : @(self.timer.atMs),
                                       @"default" : @(self.timer.byDefault),
                                       @"changes" : changes,
                                   } mutableCopy];
    if (self.confirmed) {
        object[@"confirmed"] = @(self.confirmed.boolValue);
    }
    if (self.sentAtMs > 0) {
        object[@"sentAt"] = @(self.sentAtMs);
    }
    NSData *data = [NSJSONSerialization dataWithJSONObject:object options:NSJSONWritingSortedKeys error:nil];
    return [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] ?: @"{}";
}

/// The change taken, kept among the changes, and what was said of it.
- (OCTAutoDeleteHeld *)taking:(OCTAutoDeleteTimer *)timer confirmed:(nullable NSNumber *)confirmed
{
    OCTAutoDeleteChange *change = [[OCTAutoDeleteChange alloc] initWithVersion:timer.version
                                                                        period:timer.period
                                                                          atMs:timer.atMs
                                                                       changer:timer.changer
                                                                     byDefault:timer.byDefault];
    // A change sent back has no time of its send left (section 11, rule 3).
    return [[OCTAutoDeleteHeld alloc] initWithTimer:timer
                                            changes:[OCTAutoDelete keepChanges:self.changes taken:change]
                                          confirmed:confirmed
                                           sentAtMs:confirmed.boolValue ? 0 : self.sentAtMs];
}

@end

#pragma mark - An end of a group that waits for its message

@interface OCTAutoDeleteWaiting : NSObject
@property (nonatomic, strong) OCTAutoDeleteEndPacket *end;
@property (nonatomic, assign) BOOL firstHand;
@property (nonatomic, assign) int64_t heldAtMs;
/// The member that sent it (upper case): for a relayed end, the only one whose serve of the row may take it.
@property (nonatomic, copy) NSString *senderKey;
@end

@implementation OCTAutoDeleteWaiting
@end

/// How long an end of a group waits for its message: the author's 10 minutes; a relayed one a minute, for the row its
/// sender serves then (version 2.1).
static int64_t OCTADWaitsMs(OCTAutoDeleteWaiting *waiting)
{
    return waiting.firstHand ? kOCTAutoDeleteGroupPendingMs : kOCTAutoDeleteRelayWindowMs;
}

#pragma mark - A row of a group that a member's serve stored here (section 8, rule 1; version 2.1)

@interface OCTAutoDeleteServed : NSObject
@property (nonatomic, copy) NSString *serverKey;
@property (nonatomic, assign) int64_t storedMs;
@end

@implementation OCTAutoDeleteServed
@end

#pragma mark - The book

@interface OCTAutoDeleteBook ()

@property (nonatomic, strong, readonly) OCTRealmManager *realmManager;
/// person key -> (anchor hex -> end), oldest first: ends of theirs that came before their message.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableDictionary<NSString *, OCTAutoDeleteEndPacket *> *> *pending;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *pendingOrder;
/// group chat id -> ("AUTHOR/kind/ANCHOR" -> end), oldest first: ends of a group that came before their message.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableDictionary<NSString *, OCTAutoDeleteWaiting *> *> *groupPending;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *groupPendingOrder;
/// group chat id -> ("AUTHOR/kind/ANCHOR" -> the member whose serve stored it and when), oldest first: the source of
/// the rows of serves of the last minute, the only ones a relayed end may name (version 2.1). In memory: the window
/// is short, and a serve does not outlive a start.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableDictionary<NSString *, OCTAutoDeleteServed *> *> *groupServed;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *groupServedOrder;

@end

@implementation OCTAutoDeleteBook

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
{
    self = [super init];
    if (self) {
        _realmManager = realmManager;
        _pending = [NSMutableDictionary new];
        _pendingOrder = [NSMutableDictionary new];
        _groupPending = [NSMutableDictionary new];
        _groupPendingOrder = [NSMutableDictionary new];
        _groupServed = [NSMutableDictionary new];
        _groupServedOrder = [NSMutableDictionary new];
    }
    return self;
}

- (int64_t)nowMs
{
    if (self.clock) {
        return self.clock();
    }
    return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

#pragma mark The default

- (int64_t)defaultPeriod
{
    const int64_t period = [[self.realmManager ngcValueForKey:kOCTAutoDeleteDefaultKey] longLongValue];
    return [OCTAutoDelete isValidPeriod:period] ? period : 0;
}

- (void)setDefaultPeriod:(int64_t)defaultPeriod
{
    const int64_t period = [OCTAutoDelete isValidPeriod:defaultPeriod] ? defaultPeriod : 0;
    [self.realmManager setNgcValue:[NSString stringWithFormat:@"%lld", (long long)period] forKey:kOCTAutoDeleteDefaultKey];
}

#pragma mark A chat with a person

- (nullable NSString *)ourKey
{
    NSString *key = self.ourPublicKey ? self.ourPublicKey() : nil;
    return key.length >= kPublicKeyHexLength ? [key substringToIndex:kPublicKeyHexLength].uppercaseString : nil;
}

- (nullable NSString *)friendKeyOfChat:(nullable OCTChat *)chat
{
    if (! chat || chat.isInvalidated || chat.isGroup || chat.isSavedMessages) {
        return nil;
    }
    OCTFriend *friend = [chat.friends firstObject];
    NSString *key = friend.publicKey.uppercaseString;
    if (key.length != kPublicKeyHexLength) {
        return nil;
    }
    // Notes to ourselves of older versions are kept as Saved Messages keeps notes.
    NSString *ours = [self ourKey];
    if (ours && [ours isEqualToString:key]) {
        return nil;
    }
    return key;
}

- (BOOL)isPersonChatWithTimer:(nullable OCTChat *)chat
{
    return [self friendKeyOfChat:chat] != nil;
}

- (OCTAutoDeleteHeld *)heldOfFriendKey:(NSString *)friendKey
{
    NSString *json = [self.realmManager ngcValueForKey:[kOCTAutoDeletePersonKeyPrefix stringByAppendingString:friendKey.uppercaseString]];
    return [OCTAutoDeleteHeld heldFromJSON:json]
           ?: [[OCTAutoDeleteHeld alloc] initWithTimer:OCTAutoDeleteTimer.unset changes:@[] confirmed:nil];
}

- (void)save:(OCTAutoDeleteHeld *)held friendKey:(NSString *)friendKey
{
    [self.realmManager setNgcValue:[held JSONString]
                            forKey:[kOCTAutoDeletePersonKeyPrefix stringByAppendingString:friendKey.uppercaseString]];
    // The row of an open chat says it at once (the audit of MSG-34, 2e).
    [[NSNotificationCenter defaultCenter] postNotificationName:kOCTAutoDeleteHeldDidChangeNotification
                                                        object:self
                                                      userInfo:@{kOCTAutoDeleteFriendKeyKey : friendKey.uppercaseString}];
}

- (int64_t)sentAtOfFriendKey:(NSString *)friendKey
{
    return [self heldOfFriendKey:friendKey].sentAtMs;
}

static OCTAutoDeleteNotice OCTADNoticeOf(OCTAutoDeleteHeld *held, int64_t nowMs)
{
    if (held.timer.changer != OCTAutoDeleteChangerMe || ! held.confirmed || held.confirmed.boolValue) {
        return OCTAutoDeleteNoticeConfirmed;
    }
    if (held.sentAtMs > 0 && nowMs - held.sentAtMs >= kOCTAutoDeleteUnconfirmedAfterMs) {
        return OCTAutoDeleteNoticeUnsupported;
    }
    return OCTAutoDeleteNoticeWaiting;
}

- (OCTAutoDeleteNotice)noticeOfFriendKey:(NSString *)friendKey
{
    return OCTADNoticeOf([self heldOfFriendKey:friendKey], [self nowMs]);
}

/// Sends a packet to the person; YES when toxcore took it. The minute of unsupported counts from a send toxcore took,
/// never from one it refused (the audit of MSG-34, 2e); the callers that start it say so (sentToFriendKey:).
- (BOOL)send:(NSData *)packet toFriendKey:(NSString *)friendKey
{
    return self.sendPacket && self.sendPacket(friendKey, packet);
}

/// Toxcore took our timer for the person: the minute of unsupported runs from now, unless it runs already.
- (void)sentToFriendKey:(NSString *)friendKey
{
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:friendKey];
    const int64_t now = [self nowMs];
    if (OCTADNoticeOf(held, now) != OCTAutoDeleteNoticeConfirmed && held.sentAtMs == 0) {
        [self save:[held sending:now] friendKey:friendKey];
    }
}

- (nullable OCTAutoDeleteOutcome *)changePeriod:(int64_t)period inChat:(OCTChat *)chat byDefault:(BOOL)byDefault
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key || (period != 0 && ! [OCTAutoDelete isValidPeriod:period])) {
        return nil;
    }
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:key];
    OCTAutoDeleteOutcome *outcome = [OCTAutoDelete setHeld:held.timer period:period nowMs:[self nowMs] byDefault:byDefault];
    if (outcome.line) {
        // A new change of ours: the minute of unsupported runs from when toxcore takes it.
        [self save:[[held taking:outcome.held confirmed:outcome.confirmed] sending:0] friendKey:key];
    }
    if (outcome.sends) {
        OCTLogInfo(@"auto-delete: our change of a chat with a person, period %lld version %lld",
                   (long long)outcome.held.period, (long long)outcome.held.version);
        if ([self send:[OCTAutoDelete timerPacketOfTimer:outcome.held] toFriendKey:key]) {
            [self sentToFriendKey:key];
        }
        [self addLine:outcome.line period:outcome.held.period inChat:chat];
        [self rejudgeChat:chat];
    }
    return outcome;
}

- (void)beginWithDefaultInChat:(OCTChat *)chat
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key) {
        return;
    }
    const int64_t period = self.defaultPeriod;
    if (! [OCTAutoDelete defaultTimerBegins:kOCTAutoDeleteBeginsContact defaultPeriod:period nowMs:[self nowMs]]
        || [self heldOfFriendKey:key].timer.version > 0) {
        return;
    }
    [self changePeriod:period inChat:chat byDefault:YES];
}

- (void)takeTimerPacket:(NSData *)packet inChat:(OCTChat *)chat
{
    NSString *key = [self friendKeyOfChat:chat];
    NSString *ours = [self ourKey];
    if (! key || ! ours) {
        return;
    }
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:key];
    OCTAutoDeleteOutcome *outcome = [OCTAutoDelete takeHeld:held.timer
                                                     packet:packet
                                                 meKeyLower:[OCTAutoDelete isKey:ours lowerThan:key]];
    if (! [outcome.held isEqual:held.timer]) {
        [self save:[held taking:outcome.held confirmed:outcome.confirmed] friendKey:key];
    }
    else if (outcome.confirmed && ! [outcome.confirmed isEqual:held.confirmed]) {
        // Sent back: no time of its send left; not sent back: the time stays.
        [self save:[[OCTAutoDeleteHeld alloc] initWithTimer:held.timer
                                                    changes:held.changes
                                                  confirmed:outcome.confirmed
                                                   sentAtMs:outcome.confirmed.boolValue ? 0 : held.sentAtMs]
         friendKey:key];
    }
    if (outcome.line) {
        OCTLogInfo(@"auto-delete: a change taken, line %@, period %lld version %lld", outcome.line,
                   (long long)outcome.held.period, (long long)outcome.held.version);
        [self addLine:outcome.line period:outcome.held.period inChat:chat];
        [self rejudgeChat:chat];
    }
    if (outcome.sends) {
        [self send:[OCTAutoDelete timerPacketOfTimer:outcome.held] toFriendKey:key];
    }
}

- (void)connectionOfChat:(OCTChat *)chat changedOnline:(BOOL)online
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key) {
        return;
    }
    // The ends that wait for a message wait until the connection ends (section 6, rule 3).
    [self.pending removeObjectForKey:key];
    [self.pendingOrder removeObjectForKey:key];
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:key];
    if (! online) {
        // Our change taken less than a minute before the person went offline waits for their next connection; one
        // they had a minute online to answer stays unsupported (section 11, rule 3, as the desktop's friendOffline).
        const int64_t now = [self nowMs];
        if (OCTADNoticeOf(held, now) != OCTAutoDeleteNoticeConfirmed && held.sentAtMs > 0
            && now - held.sentAtMs < kOCTAutoDeleteUnconfirmedAfterMs) {
            [self save:[held sending:0] friendKey:key];
        }
        return;
    }
    // Sent again on each connection (section 5.1, rule 6); the minute starts at the first one toxcore takes.
    if (held.timer.version > 0 && [self send:[OCTAutoDelete timerPacketOfTimer:held.timer] toFriendKey:key]) {
        [self sentToFriendKey:key];
    }
}

#pragma mark The ends of messages

static NSString *OCTADAnchorOf(OCTMessageAbstract *message)
{
    NSString *anchor = message.messageFile ? message.messageFile.fileIdHex : message.messageText.msgv3HashHex;
    return anchor.length == kPublicKeyHexLength ? anchor.uppercaseString : nil;
}

/// A message's own time (a text its msgV3 stamp, anything else the time the client gives it) and when it came here.
static int64_t OCTADTimeOf(OCTMessageAbstract *message)
{
    if (message.messageText && message.tssent > 0) {
        return (int64_t)message.tssent * 1000;
    }
    return (int64_t)(message.dateInterval * 1000.0);
}

- (nullable OCTAutoDeleteEndPacket *)pendingEndOfFriendKey:(NSString *)key anchor:(nullable NSString *)anchor remove:(BOOL)remove
{
    if (anchor.length == 0) {
        return nil;
    }
    OCTAutoDeleteEndPacket *end = self.pending[key][anchor];
    if (end && remove) {
        [self.pending[key] removeObjectForKey:anchor];
        [self.pendingOrder[key] removeObject:anchor];
    }
    return end;
}

- (void)holdEnd:(OCTAutoDeleteEndPacket *)end friendKey:(NSString *)key
{
    NSMutableDictionary *map = self.pending[key];
    NSMutableArray *order = self.pendingOrder[key];
    if (! map) {
        map = [NSMutableDictionary new];
        order = [NSMutableArray new];
        self.pending[key] = map;
        self.pendingOrder[key] = order;
    }
    NSString *anchor = end.anchorHex;
    [order removeObject:anchor];
    map[anchor] = end;
    [order addObject:anchor];
    while (order.count > kOCTAutoDeletePendingPerContact) {
        [map removeObjectForKey:order.firstObject];
        [order removeObjectAtIndex:0];
    }
}

- (void)write:(OCTMessageAbstract *)message
      expires:(int64_t)expires
       source:(OCTAutoDeleteSource)source
         sent:(int64_t)sent
       period:(int64_t)period
{
    [self.realmManager updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.autoDeleteExpires = expires;
        theMessage.autoDeleteSource = source;
        theMessage.autoDeleteSent = sent;
        theMessage.autoDeletePeriod = period;
    }];
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that came in the fields of its file's BEGIN end
    // with the file, and so do those of a file of ours that kept the way of texts (an empty mark) whose caption did
    // not go.
    OCTMessageFile *file = message.isInvalidated ? nil : message.messageFile;
    NSString *fileRowId = file.beginCaptionTail != nil ? message.uniqueIdentifier : nil;
    if (fileRowId.length > 0) {
        NSPredicate *caption = [NSPredicate predicateWithFormat:@"beginCaptionOf == %@", fileRowId];
        [self.realmManager updateObjectsWithClass:[OCTMessageAbstract class] predicate:caption
                                      updateBlock:^(OCTMessageAbstract *row) {
            row.autoDeleteExpires = expires;
            row.autoDeleteSource = source;
            row.autoDeleteSent = sent;
            row.autoDeletePeriod = period;
        }];
    }
    if (expires > 0 && self.planned) {
        self.planned(expires);
    }
}

- (void)takeEndPacket:(NSData *)packet inChat:(OCTChat *)chat
{
    NSString *key = [self friendKeyOfChat:chat];
    OCTAutoDeleteEndPacket *end = [OCTAutoDelete readEndPacket:packet];
    if (! key || ! end) {
        return;
    }
    NSString *anchor = end.anchorHex;
    NSString *format = end.kind == OCTAutoDeleteKindFile
        ? @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier != nil AND messageFile.fileIdHex ==[c] %@"
        : @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier != nil AND messageText.msgv3HashHex ==[c] %@";
    RLMResults *found = [self.realmManager objectsWithClass:[OCTMessageAbstract class]
                                                  predicate:[NSPredicate predicateWithFormat:format, chat.uniqueIdentifier, anchor]];
    OCTMessageAbstract *message = found.firstObject;
    if (! message) {
        [self holdEnd:end friendKey:key];
        return;
    }
    // The author's first end is final (section 6, rule 1).
    if (message.autoDeleteSource == OCTAutoDeleteSourceAuthor) {
        return;
    }
    const int64_t expires = [OCTAutoDelete personEndOurs:NO
                                                  timeMs:OCTADTimeOf(message)
                                               arrivedMs:(int64_t)(message.dateInterval * 1000.0)
                                                     end:end
                                                 changes:nil];
    [self write:message expires:expires source:OCTAutoDeleteSourceAuthor sent:end.sentSeconds period:end.period];
}

+ (void)postRefusedEvent:(nullable NSString *)eventKey center:(nullable NSNotificationCenter *)center
{
    if (eventKey.length == 0 || ! center) {
        return;
    }
    [center postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification
                          object:nil
                        userInfo:@{
                            kOCTAutoDeleteRemovedIdentifiersKey : @[],
                            kOCTAutoDeleteRemovedEventKeysKey : @[eventKey],
                            kOCTAutoDeleteRemovedChatsKey : @[],
                        }];
}

- (BOOL)refusesTheirMessageInChat:(OCTChat *)chat anchorHex:(nullable NSString *)anchorHex timeMs:(int64_t)timeMs
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key) {
        return NO;
    }
    NSString *anchor = anchorHex.uppercaseString;
    const int64_t now = [self nowMs];
    OCTAutoDeleteEndPacket *end = [self pendingEndOfFriendKey:key anchor:anchor remove:NO];
    const int64_t expires = [OCTAutoDelete personEndOurs:NO
                                                  timeMs:(timeMs > 0 ? timeMs : now)
                                               arrivedMs:now
                                                     end:end
                                                 changes:[self heldOfFriendKey:key].changes];
    if ([OCTAutoDelete keepsExpires:expires nowMs:now]) {
        return NO;
    }
    [self pendingEndOfFriendKey:key anchor:anchor remove:YES];
    OCTLogInfo(@"auto-delete: a message of theirs came after its end, not kept");
    return YES;
}

- (void)judgeNewMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key || ! message || message.isInvalidated || message.groupSystemMessage) {
        return;
    }
    const BOOL theirs = message.senderUniqueIdentifier != nil;
    // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the end that waits for a text is its
    // own, not the row from a push that stands for it: the text takes it when it comes.
    OCTAutoDeleteEndPacket *end = theirs && ! message.messageCall && message.messageText.pushRow == 0
        ? [self pendingEndOfFriendKey:key anchor:OCTADAnchorOf(message) remove:YES] : nil;
    const int64_t expires = [OCTAutoDelete personEndOurs:! theirs
                                                  timeMs:OCTADTimeOf(message)
                                               arrivedMs:(int64_t)(message.dateInterval * 1000.0)
                                                     end:end
                                                 changes:[self heldOfFriendKey:key].changes];
    if (expires == 0) {
        return;
    }
    [self write:message
        expires:expires
         source:(end ? OCTAutoDeleteSourceAuthor : OCTAutoDeleteSourceJudged)
           sent:(end ? end.sentSeconds : 0)
         period:(end ? end.period : 0)];
}

- (int64_t)periodOfOursInChat:(OCTChat *)chat atMs:(int64_t)atMs
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key) {
        return 0;
    }
    return [OCTAutoDelete periodAtTimeMs:atMs changes:[self heldOfFriendKey:key].changes];
}

- (void)markOurs:(OCTMessageAbstract *)message sentSeconds:(int64_t)sentSeconds period:(int64_t)period
{
    if (! message || message.isInvalidated || ! [OCTAutoDelete isValidPeriod:period] || sentSeconds <= 0) {
        return;
    }
    [self write:message
        expires:(sentSeconds + period) * 1000
         source:OCTAutoDeleteSourceAuthor
           sent:sentSeconds
         period:period];
}

- (nullable NSData *)endPacketOfOurMessage:(OCTMessageAbstract *)message
{
    if (! message || message.isInvalidated || message.autoDeleteSource != OCTAutoDeleteSourceAuthor
        || ! [OCTAutoDelete isValidPeriod:message.autoDeletePeriod] || message.autoDeleteSent <= 0) {
        return nil;
    }
    NSData *anchor = [OCTAutoDelete anchorFromHex:OCTADAnchorOf(message)];
    if (! anchor) {
        return nil;
    }
    return [OCTAutoDelete endPacketWithKind:(message.messageFile ? OCTAutoDeleteKindFile : OCTAutoDeleteKindText)
                                     anchor:anchor
                                sentSeconds:message.autoDeleteSent
                                     period:message.autoDeletePeriod];
}

- (void)rejudgeChat:(OCTChat *)chat
{
    NSString *key = [self friendKeyOfChat:chat];
    if (! key) {
        return;
    }
    NSArray<OCTAutoDeleteChange *> *changes = [self heldOfFriendKey:key].changes;
    int64_t oldest = INT64_MAX;
    for (OCTAutoDeleteChange *change in changes) {
        oldest = MIN(oldest, change.atMs);
    }
    if (oldest == INT64_MAX) {
        return;
    }
    // A message written a period or more before the oldest change kept is past any end it could take.
    const NSTimeInterval from = (NSTimeInterval)(oldest - kOCTAutoDeleteMaxPeriod * 1000) / 1000.0;
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupSystemMessage == NO AND autoDeleteSource == %ld AND dateInterval >= %@",
                              chat.uniqueIdentifier, (long)OCTAutoDeleteSourceJudged, @(from)];
    __block int64_t earliest = 0;
    [self.realmManager updateObjectsWithClass:[OCTMessageAbstract class] predicate:predicate updateBlock:^(OCTMessageAbstract *message) {
        const int64_t expires = [OCTAutoDelete personEndOurs:(message.senderUniqueIdentifier == nil)
                                                      timeMs:OCTADTimeOf(message)
                                                   arrivedMs:(int64_t)(message.dateInterval * 1000.0)
                                                         end:nil
                                                     changes:changes];
        if (message.autoDeleteExpires != expires) {
            message.autoDeleteExpires = expires;
            message.autoDeleteSent = 0;
            message.autoDeletePeriod = 0;
        }
        if (expires > 0 && (earliest == 0 || expires < earliest)) {
            earliest = expires;
        }
    }];
    if (earliest > 0 && self.planned) {
        self.planned(earliest);
    }
}

#pragma mark Service lines

static NSString *OCTADEnglishPeriod(int64_t period)
{
    OCTAutoDeleteName *name = [OCTAutoDelete nameOfPeriod:period];
    if (name.count == 1) {
        return [NSString stringWithFormat:@"1 %@", name.unit];
    }
    return [NSString stringWithFormat:@"%lld %@s", (long long)name.count, name.unit];
}

/// The line in English, for a reader that does not know the payload (the app draws it in its language from the payload).
+ (NSString *)englishLine:(NSString *)line name:(NSString *)name period:(int64_t)period
{
    NSString *p = OCTADEnglishPeriod(period);
    if ([line isEqualToString:kOCTAutoDeleteLineOurOff]) {
        return @"You turned off auto-delete.";
    }
    if ([line isEqualToString:kOCTAutoDeleteLineOurDefault]) {
        return [NSString stringWithFormat:@"Your default timer applies here: new messages are deleted %@ after they are sent.", p];
    }
    if ([line isEqualToString:kOCTAutoDeleteLineTheirSet]) {
        return [NSString stringWithFormat:@"%@ set messages to auto-delete after %@.", name, p];
    }
    if ([line isEqualToString:kOCTAutoDeleteLineTheirOff]) {
        return [NSString stringWithFormat:@"%@ turned off auto-delete.", name];
    }
    if ([line isEqualToString:kOCTAutoDeleteLineTheirDefault]) {
        return [NSString stringWithFormat:@"%@ has auto-delete on for new chats: new messages here are deleted %@ after they are sent.", name, p];
    }
    if ([line isEqualToString:kOCTAutoDeleteLineOwnSet]) {
        return [NSString stringWithFormat:@"Your messages in this group are deleted %@ after they are sent.", p];
    }
    if ([line isEqualToString:kOCTAutoDeleteLineOwnOff]) {
        return @"You turned off auto-delete for your messages in this group.";
    }
    if ([line isEqualToString:kOCTAutoDeleteLineOwnDefault]) {
        return [NSString stringWithFormat:@"Your default timer applies here: your messages in this group are deleted %@ after they are sent.", p];
    }
    return [NSString stringWithFormat:@"You set messages to auto-delete after %@.", p];
}

- (void)addLine:(NSString *)line period:(int64_t)period inChat:(OCTChat *)chat
{
    OCTFriend *friend = chat.isGroup ? nil : [chat.friends firstObject];
    NSString *name = friend.nickname.length > 0 ? friend.nickname : (friend.name ?: @"");
    NSData *data = [NSJSONSerialization dataWithJSONObject:@{kOCTAutoDeleteLinePayloadKey : line, kOCTAutoDeleteLinePeriodKey : @(period)}
                                                   options:NSJSONWritingSortedKeys
                                                     error:nil];
    NSString *payload = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
    if (payload.length == 0) {
        return;
    }
    [self.realmManager addAutoDeleteLineWithText:[OCTAutoDeleteBook englishLine:line name:name period:period]
                                         payload:payload
                                          inChat:chat];
}

+ (nullable NSDictionary<NSString *, id> *)linePayloadOfMessage:(nullable OCTMessageAbstract *)message
{
    if (! message || message.isInvalidated || ! message.groupSystemMessage) {
        return nil;
    }
    NSData *data = [message.messageText.groupSystemPayload dataUsingEncoding:NSUTF8StringEncoding];
    if (data.length == 0) {
        return nil;
    }
    NSDictionary *object = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
    if (! [object isKindOfClass:[NSDictionary class]] || ! [object[kOCTAutoDeleteLinePayloadKey] isKindOfClass:[NSString class]]) {
        return nil;
    }
    return @{kOCTAutoDeleteLinePayloadKey : object[kOCTAutoDeleteLinePayloadKey],
             kOCTAutoDeleteLinePeriodKey : @(OCTADInt(object[kOCTAutoDeleteLinePeriodKey]))};
}

#pragma mark Our own timer in a group, and the ends of its messages

static BOOL OCTADIsKey(NSString *key)
{
    if (key.length != kPublicKeyHexLength) {
        return NO;
    }
    NSCharacterSet *hex = [NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"];
    return [[key stringByTrimmingCharactersInSet:hex] length] == 0;
}

- (nullable NSString *)groupKeyOfChat:(nullable OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup || chat.isSavedMessages) {
        return nil;
    }
    NSString *key = chat.groupChatIdHex.uppercaseString;
    if (! OCTADIsKey(key) || [key isEqualToString:kOCTAutoDeleteCommunityChatIdHex]) {
        return nil;
    }
    return key;
}

- (int64_t)ownPeriodInChat:(OCTChat *)chat
{
    NSString *key = [self groupKeyOfChat:chat];
    if (! key) {
        return 0;
    }
    const int64_t period = [[self.realmManager ngcValueForKey:[kOCTAutoDeleteGroupKeyPrefix stringByAppendingString:key]] longLongValue];
    return [OCTAutoDelete isValidPeriod:period] ? period : 0;
}

- (nullable NSString *)setOwnPeriod:(int64_t)period inChat:(OCTChat *)chat byDefault:(BOOL)byDefault
{
    NSString *key = [self groupKeyOfChat:chat];
    if (! key || (period != 0 && ! [OCTAutoDelete isValidPeriod:period])) {
        return nil;
    }
    NSString *line = [OCTAutoDelete ownLineFromPeriod:[self ownPeriodInChat:chat] toPeriod:period byDefault:byDefault];
    if (! line) {
        return nil;
    }
    [self.realmManager setNgcValue:[NSString stringWithFormat:@"%lld", (long long)period]
                            forKey:[kOCTAutoDeleteGroupKeyPrefix stringByAppendingString:key]];
    OCTLogInfo(@"auto-delete: our own timer in a group, line %@, period %lld", line, (long long)period);
    [self addLine:line period:period inChat:chat];
    return line;
}

- (void)beginGroupWithDefaultInChat:(OCTChat *)chat
{
    NSString *key = [self groupKeyOfChat:chat];
    const int64_t period = [OCTAutoDelete defaultOwnBegins:kOCTAutoDeleteBeginsGroupJoined defaultPeriod:self.defaultPeriod];
    if (! key || period == 0 || [self.realmManager ngcValueForKey:[kOCTAutoDeleteGroupKeyPrefix stringByAppendingString:key]]) {
        return;
    }
    [self setOwnPeriod:period inChat:chat byDefault:YES];
}

- (void)markOurGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    if (! message || message.isInvalidated || message.groupSystemMessage || message.groupHistorySync
        || message.restoredFromBackup || message.autoDeleteExpires > 0) {
        return;
    }
    const int64_t period = [self ownPeriodInChat:chat];
    if (period == 0) {
        return;
    }
    const int64_t sent = (int64_t)floor(message.dateInterval);
    [self write:message expires:(sent + period) * 1000 source:OCTAutoDeleteSourceAuthor sent:sent period:period];
}

+ (nullable NSString *)groupAnchorHexOfMessage:(OCTMessageAbstract *)message kind:(nullable OCTAutoDeleteKind *)kind
{
    if (! message || message.isInvalidated) {
        return nil;
    }
    if (message.messageFile) {
        NSString *hex = message.messageFile.groupMsgIdHashHex.uppercaseString;
        if (! OCTADIsKey(hex)) {
            return nil;
        }
        if (kind) {
            *kind = OCTAutoDeleteKindFile;
        }
        return hex;
    }
    // toxcore's ids are 32 random bits, which the row keeps as an int: half of them read below 0.
    if (message.messageText && message.messageText.messageId != 0) {
        // A private text by the id its author gave it (section 6, rule 2), a text of the group by toxcore's.
        if (kind) {
            *kind = message.groupPrivateMessage ? OCTAutoDeleteKindPrivate : OCTAutoDeleteKindText;
        }
        return [OCTAutoDelete hexOfData:[OCTAutoDelete textAnchorOfGroupMessageId:(uint32_t)message.messageText.messageId]];
    }
    return nil;
}

/// The key of the author a row of a member's kept (the key toxcore gave for the peer that delivered it).
static NSString *OCTADAuthorOf(OCTMessageAbstract *message)
{
    NSString *key = message.messageFile ? message.messageFile.groupSenderPubkey : message.messageText.groupSenderPubkey;
    return OCTADIsKey(key) ? key.uppercaseString : nil;
}

- (nullable NSData *)groupEndPacketOfMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    if (! [self groupKeyOfChat:chat] || ! message || message.isInvalidated || message.autoDeleteExpires == 0
        || message.autoDeleteSource == OCTAutoDeleteSourceJudged || message.autoDeleteSent <= 0
        || ! [OCTAutoDelete isValidPeriod:message.autoDeletePeriod]) {
        return nil;
    }
    OCTAutoDeleteKind kind = OCTAutoDeleteKindText;
    NSData *anchor = [OCTAutoDelete anchorFromHex:[OCTAutoDeleteBook groupAnchorHexOfMessage:message kind:&kind]];
    NSString *author = message.isOutgoing ? (self.ourGroupKey ? self.ourGroupKey(chat) : nil) : OCTADAuthorOf(message);
    NSData *authorBytes = OCTADIsKey(author) ? [OCTAutoDelete anchorFromHex:author] : nil;
    if (! anchor || ! authorBytes) {
        return nil;
    }
    return [OCTAutoDelete groupEndPacketWithKind:kind
                                          anchor:anchor
                                          author:authorBytes
                                     sentSeconds:message.autoDeleteSent
                                          period:message.autoDeletePeriod];
}

static NSString *OCTADWaitKey(NSString *author, OCTAutoDeleteKind kind, NSString *anchorHex)
{
    return [NSString stringWithFormat:@"%@/%d/%@", author.uppercaseString, (int)kind, anchorHex.uppercaseString];
}

- (nullable OCTAutoDeleteWaiting *)waitingInGroup:(NSString *)group key:(NSString *)waitKey remove:(BOOL)remove nowMs:(int64_t)nowMs
{
    OCTAutoDeleteWaiting *waiting = self.groupPending[group][waitKey];
    if (waiting && remove) {
        [self.groupPending[group] removeObjectForKey:waitKey];
        [self.groupPendingOrder[group] removeObject:waitKey];
    }
    if (! waiting) {
        return nil;
    }
    return nowMs - waiting.heldAtMs <= OCTADWaitsMs(waiting) ? waiting : nil;
}

- (void)holdGroupEnd:(OCTAutoDeleteEndPacket *)end
               group:(NSString *)group
           firstHand:(BOOL)firstHand
           senderKey:(NSString *)senderKey
               nowMs:(int64_t)nowMs
{
    NSMutableDictionary<NSString *, OCTAutoDeleteWaiting *> *map = self.groupPending[group];
    NSMutableArray<NSString *> *order = self.groupPendingOrder[group];
    if (! map) {
        map = [NSMutableDictionary new];
        order = [NSMutableArray new];
        self.groupPending[group] = map;
        self.groupPendingOrder[group] = order;
    }
    NSString *key = OCTADWaitKey(end.authorHex, end.kind, end.anchorHex);
    OCTAutoDeleteWaiting *there = map[key];
    // The author's own waits already: a relayed one does not replace it.
    if (there && there.firstHand && ! firstHand && nowMs - there.heldAtMs <= kOCTAutoDeleteGroupPendingMs) {
        return;
    }
    OCTAutoDeleteWaiting *waiting = [OCTAutoDeleteWaiting new];
    waiting.end = end;
    waiting.firstHand = firstHand;
    waiting.heldAtMs = nowMs;
    waiting.senderKey = senderKey.uppercaseString;
    [order removeObject:key];
    map[key] = waiting;
    [order addObject:key];
    // Those past their wait go (a relayed one after a minute, so a flood of them holds no place long), then the
    // oldest past the most a group holds.
    for (NSString *old in [order copy]) {
        if (nowMs - map[old].heldAtMs > OCTADWaitsMs(map[old])) {
            [map removeObjectForKey:old];
            [order removeObject:old];
        }
    }
    while (order.count > kOCTAutoDeleteGroupPendingMost) {
        [map removeObjectForKey:order.firstObject];
        [order removeObjectAtIndex:0];
    }
}

- (void)noteServedRowInChat:(OCTChat *)chat
                  authorKey:(nullable NSString *)authorKey
                       kind:(OCTAutoDeleteKind)kind
                  anchorHex:(nullable NSString *)anchorHex
                  serverKey:(nullable NSString *)serverKey
{
    NSString *group = [self groupKeyOfChat:chat];
    if (! group || ! OCTADIsKey(authorKey) || ! OCTADIsKey(anchorHex) || ! OCTADIsKey(serverKey)) {
        return;
    }
    const int64_t now = [self nowMs];
    NSMutableDictionary<NSString *, OCTAutoDeleteServed *> *map = self.groupServed[group];
    NSMutableArray<NSString *> *order = self.groupServedOrder[group];
    if (! map) {
        map = [NSMutableDictionary new];
        order = [NSMutableArray new];
        self.groupServed[group] = map;
        self.groupServedOrder[group] = order;
    }
    NSString *key = OCTADWaitKey(authorKey, kind, anchorHex);
    OCTAutoDeleteServed *served = [OCTAutoDeleteServed new];
    served.serverKey = serverKey.uppercaseString;
    served.storedMs = now;
    [order removeObject:key];
    map[key] = served;
    [order addObject:key];
    while (order.count > 0 && (order.count > kOCTAutoDeleteGroupPendingMost
                               || now - map[order.firstObject].storedMs > kOCTAutoDeleteRelayWindowMs)) {
        [map removeObjectForKey:order.firstObject];
        [order removeObjectAtIndex:0];
    }
}

/// Whether a relayed end from `senderKey` that came at `arrivedMs` may name the row `waitKey`: only when that member's
/// serve stored it here, within the window (section 8, rule 1; version 2.1). Logs, naming nothing, what it refuses.
- (BOOL)relayedEndFrom:(NSString *)senderKey
                author:(NSString *)author
             arrivedMs:(int64_t)arrivedMs
                 group:(NSString *)group
               waitKey:(NSString *)waitKey
{
    OCTAutoDeleteServed *served = self.groupServed[group][waitKey];
    if ([OCTAutoDelete takesGroupEndFrom:senderKey
                                  author:author
                               privately:YES
                               arrivedMs:arrivedMs
                                servedBy:served.serverKey
                                storedMs:served.storedMs]) {
        return YES;
    }
    OCTLogInfo(@"auto-delete: a relayed end of a group from a member whose serve did not store its row, ignored");
    return NO;
}

- (nullable OCTMessageAbstract *)groupRowInChat:(OCTChat *)chat author:(NSString *)author end:(OCTAutoDeleteEndPacket *)end
{
    NSPredicate *predicate;
    if (end.kind == OCTAutoDeleteKindFile) {
        predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                     chat.uniqueIdentifier, end.anchorHex];
    }
    else {
        const uint8_t *b = end.anchor.bytes;
        const uint32_t messageId = ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | (uint32_t)b[3];
        // An end of a text of the group never names a private text (section 6, rule 3a).
        predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.messageId == %@ AND groupSystemMessage == NO"
                                                     @" AND groupPrivateMessage == NO",
                     chat.uniqueIdentifier, @((OCTToxMessageId)messageId)];
    }
    RLMResults *found = [self.realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    for (OCTMessageAbstract *message in found) {
        if (message.isInvalidated || message.isOutgoing) {
            continue;
        }
        NSString *kept = OCTADAuthorOf(message);
        if (! kept || [kept isEqualToString:author.uppercaseString]) {
            return message;
        }
    }
    return nil;
}

- (void)takeGroupEndPacket:(NSData *)packet
                    inChat:(OCTChat *)chat
                 senderKey:(nullable NSString *)senderKey
                 privately:(BOOL)privately
{
    NSString *group = [self groupKeyOfChat:chat];
    OCTAutoDeleteEndPacket *end = [OCTAutoDelete readGroupEndPacket:packet];
    if (! group || ! end || ! OCTADIsKey(senderKey)) {
        return;
    }
    NSString *author = end.authorHex;
    NSString *ours = self.ourGroupKey ? self.ourGroupKey(chat).uppercaseString : nil;
    // An end that names a message of ours is dropped (section 6, rule 3).
    if (ours && [author isEqualToString:ours]) {
        return;
    }
    const BOOL firstHand = [author isEqualToString:senderKey.uppercaseString];
    if (end.kind == OCTAutoDeleteKindPrivate) {
        [self takePrivateEnd:end inChat:chat author:author privately:privately firstHand:firstHand];
        return;
    }
    // A relayed end comes only from the server of a serve, to us alone (section 8, rule 1).
    if (! firstHand && ! privately) {
        OCTLogInfo(@"auto-delete: a relayed end of a group sent to the group, ignored");
        return;
    }
    const int64_t now = [self nowMs];
    OCTMessageAbstract *row = [self groupRowInChat:chat author:author end:end];
    if (! row) {
        // It waits for its row: a relayed one 60 s, and only the row its sender serves takes it (version 2.1).
        [self holdGroupEnd:end group:group firstHand:firstHand senderKey:senderKey nowMs:now];
        return;
    }
    // A row already here takes a relayed end only from the member whose serve stored it, within the window.
    if (! firstHand && ! [self relayedEndFrom:senderKey
                                       author:author
                                    arrivedMs:now
                                        group:group
                                      waitKey:OCTADWaitKey(author, end.kind, end.anchorHex)]) {
        return;
    }
    [self takeGroupEnd:end firstHand:firstHand forRow:row];
}

/// An end of kind 3 (section 6, rule 3a): only privately and first hand, the private text of the author its anchor
/// names, else the newest one without an id that came at most 60 s before it, which takes the anchor as its id; else
/// it is dropped and never waits (its text came before it).
- (void)takePrivateEnd:(OCTAutoDeleteEndPacket *)end
                inChat:(OCTChat *)chat
                author:(NSString *)author
             privately:(BOOL)privately
             firstHand:(BOOL)firstHand
{
    const int64_t now = [self nowMs];
    const uint8_t *b = end.anchor.bytes;
    const uint32_t anchorId = ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | (uint32_t)b[3];
    // The author's private texts here that may be named: the one of this id, and those without an id of the last
    // minute, in the order they came.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND groupSystemMessage == NO"
                              @" AND messageText != nil AND groupPrivatePeerPubkey ==[c] %@"
                              @" AND (messageText.messageId == %@ OR (messageText.messageId == 0 AND dateInterval >= %@))",
                              chat.uniqueIdentifier, author, @((OCTToxMessageId)anchorId),
                              @((double)(now - kOCTAutoDeletePrivateBindMs - 1000) / 1000.0)];
    RLMResults *found = [[self.realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                         sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    NSMutableArray<OCTAutoDeletePrivateText *> *texts = [NSMutableArray new];
    for (OCTMessageAbstract *message in found) {
        if (message.isInvalidated || message.isOutgoing) {
            continue;
        }
        NSString *anchor = message.messageText.messageId != 0
            ? [OCTAutoDelete hexOfData:[OCTAutoDelete textAnchorOfGroupMessageId:(uint32_t)message.messageText.messageId]]
            : nil;
        [rows addObject:message];
        [texts addObject:[[OCTAutoDeletePrivateText alloc] initWithArrivedMs:(int64_t)floor(message.dateInterval * 1000.0)
                                                                   anchorHex:anchor]];
    }
    BOOL takesAnchor = NO;
    const NSInteger index = [OCTAutoDelete bindPrivateEndAnchor:end.anchorHex
                                                      arrivedMs:now
                                                      privately:privately
                                                      firstHand:firstHand
                                                          texts:texts
                                                    takesAnchor:&takesAnchor];
    if (index < 0) {
        OCTLogInfo(@"auto-delete: an end of a private text named none here, dropped");
        return;
    }
    OCTMessageAbstract *row = rows[(NSUInteger)index];
    if (takesAnchor) {
        [self.realmManager updateObject:row withBlock:^(OCTMessageAbstract *theRow) {
            theRow.messageText.messageId = (OCTToxMessageId)anchorId;
        }];
    }
    [self takeGroupEnd:end firstHand:YES forRow:row];
}

- (void)takeGroupEnd:(OCTAutoDeleteEndPacket *)end firstHand:(BOOL)firstHand forRow:(OCTMessageAbstract *)row
{
    OCTAutoDeleteHeldEnd *held = nil;
    if (row.autoDeleteExpires > 0 && row.autoDeleteSource != OCTAutoDeleteSourceJudged) {
        held = [[OCTAutoDeleteHeldEnd alloc] initWithFirstHand:(row.autoDeleteSource == OCTAutoDeleteSourceAuthor)
                                                     expiresMs:row.autoDeleteExpires];
    }
    const int64_t expires = [OCTAutoDelete groupEndOurs:NO arrivedMs:(int64_t)(row.dateInterval * 1000.0) end:end];
    OCTAutoDeleteHeldEnd *incoming = [[OCTAutoDeleteHeldEnd alloc] initWithFirstHand:firstHand expiresMs:expires];
    OCTAutoDeleteHeldEnd *after = [OCTAutoDelete takeEndHeld:held incoming:incoming];
    if (after != incoming) {
        return;
    }
    [self write:row
        expires:after.expiresMs
         source:(after.firstHand ? OCTAutoDeleteSourceAuthor : OCTAutoDeleteSourceRelayed)
           sent:end.sentSeconds
         period:end.period];
}

- (BOOL)refusesGroupMessageInChat:(OCTChat *)chat
                        authorKey:(nullable NSString *)authorKey
                             kind:(OCTAutoDeleteKind)kind
                        anchorHex:(nullable NSString *)anchorHex
{
    NSString *group = [self groupKeyOfChat:chat];
    if (! group || ! OCTADIsKey(authorKey) || ! OCTADIsKey(anchorHex)) {
        return NO;
    }
    const int64_t now = [self nowMs];
    NSString *key = OCTADWaitKey(authorKey, kind, anchorHex);
    OCTAutoDeleteWaiting *waiting = [self waitingInGroup:group key:key remove:NO nowMs:now];
    if (! waiting || [OCTAutoDelete keepsExpires:[OCTAutoDelete groupEndOurs:NO arrivedMs:now end:waiting.end] nowMs:now]) {
        return NO;
    }
    // A relayed end refuses only the row its sender's serve brings now (version 2.1); any other row is kept.
    if (! waiting.firstHand && ! [self relayedEndFrom:waiting.senderKey
                                               author:authorKey
                                            arrivedMs:waiting.heldAtMs
                                                group:group
                                              waitKey:key]) {
        return NO;
    }
    [self waitingInGroup:group key:key remove:YES nowMs:now];
    OCTLogInfo(@"auto-delete: a message of a group came after its end, not kept");
    return YES;
}

- (void)judgeGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat authorKey:(nullable NSString *)authorKey
{
    NSString *group = [self groupKeyOfChat:chat];
    if (! group || ! message || message.isInvalidated || message.groupSystemMessage || message.isOutgoing) {
        return;
    }
    OCTAutoDeleteKind kind = OCTAutoDeleteKindText;
    NSString *anchor = [OCTAutoDeleteBook groupAnchorHexOfMessage:message kind:&kind];
    NSString *author = OCTADIsKey(authorKey) ? authorKey : OCTADAuthorOf(message);
    if (! anchor || ! OCTADIsKey(author)) {
        return;
    }
    NSString *waitKey = OCTADWaitKey(author, kind, anchor);
    OCTAutoDeleteWaiting *waiting = [self waitingInGroup:group key:waitKey remove:YES nowMs:[self nowMs]];
    if (! waiting) {
        return;
    }
    // A relayed end that waited goes to this row only when its sender's serve stored it (version 2.1).
    if (! waiting.firstHand && ! [self relayedEndFrom:waiting.senderKey
                                               author:author
                                            arrivedMs:waiting.heldAtMs
                                                group:group
                                              waitKey:waitKey]) {
        return;
    }
    [self takeGroupEnd:waiting.end firstHand:waiting.firstHand forRow:message];
}

- (NSArray<NSData *> *)groupEndPacketsToResendInChat:(OCTChat *)chat
{
    if (! [self groupKeyOfChat:chat]) {
        return @[];
    }
    const int64_t now = [self nowMs];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND autoDeleteSource == %ld AND autoDeleteExpires > %@ AND "
                              @"groupPrivateMessage == NO AND groupSystemMessage == NO AND dateInterval >= %@",
                              chat.uniqueIdentifier, (long)OCTAutoDeleteSourceAuthor, @(now + kOCTAutoDeleteServeMarginMs),
                              @((double)(now - kOCTAutoDeleteResendWindowMs) / 1000.0)];
    RLMResults *rows = [self.realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    NSMutableArray<OCTAutoDeleteOwn *> *own = [NSMutableArray new];
    NSMutableDictionary<NSString *, OCTMessageAbstract *> *byId = [NSMutableDictionary new];
    for (OCTMessageAbstract *message in rows) {
        if (! message.isOutgoing || message.uniqueIdentifier.length == 0
            || ! [OCTAutoDeleteBook groupAnchorHexOfMessage:message kind:nil]) {
            continue;
        }
        [own addObject:[[OCTAutoDeleteOwn alloc] initWithIdentifier:message.uniqueIdentifier
                                                        sentSeconds:message.autoDeleteSent
                                                          expiresMs:message.autoDeleteExpires]];
        byId[message.uniqueIdentifier] = message;
    }
    NSMutableArray<NSData *> *packets = [NSMutableArray new];
    for (OCTAutoDeleteOwn *one in [OCTAutoDelete resendOwn:own nowMs:now]) {
        NSData *packet = [self groupEndPacketOfMessage:byId[one.identifier] inChat:chat];
        if (packet) {
            [packets addObject:packet];
        }
    }
    return packets;
}

+ (NSPredicate *)servedPredicateAtMs:(int64_t)nowMs
{
    return [NSPredicate predicateWithFormat:@"autoDeleteExpires == 0 OR autoDeleteExpires > %@",
            @(nowMs + kOCTAutoDeleteServeMarginMs)];
}

#pragma mark What is due

- (NSArray<OCTMessageAbstract *> *)dueMessagesAtMs:(int64_t)nowMs limit:(NSUInteger)limit
{
    RLMResults *results = [self.realmManager objectsWithClass:[OCTMessageAbstract class]
                                                    predicate:[NSPredicate predicateWithFormat:@"autoDeleteExpires > 0 AND autoDeleteExpires <= %@", @(nowMs)]];
    results = [results sortedResultsUsingKeyPath:@"autoDeleteExpires" ascending:YES];
    NSMutableArray<OCTMessageAbstract *> *due = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        if (due.count >= limit) {
            break;
        }
        [due addObject:message];
    }
    return due;
}

- (int64_t)nextEndAfterMs:(int64_t)nowMs
{
    RLMResults *results = [self.realmManager objectsWithClass:[OCTMessageAbstract class]
                                                    predicate:[NSPredicate predicateWithFormat:@"autoDeleteExpires > %@", @(nowMs)]];
    OCTMessageAbstract *next = [[results sortedResultsUsingKeyPath:@"autoDeleteExpires" ascending:YES] firstObject];
    return next ? next.autoDeleteExpires : 0;
}

+ (NSPredicate *)shownPredicateAtMs:(int64_t)nowMs
{
    return [NSPredicate predicateWithFormat:@"autoDeleteExpires == 0 OR autoDeleteExpires > %@", @(nowMs)];
}

+ (BOOL)isMessage:(nullable OCTMessageAbstract *)message hiddenAtMs:(int64_t)nowMs
{
    if (! message || message.isInvalidated) {
        return NO;
    }
    return ! [OCTAutoDelete keepsExpires:message.autoDeleteExpires nowMs:nowMs];
}

#pragma mark - A restored backup

+ (void)restoreTimers:(NSDictionary<NSString *, NSString *> *)timers inRealm:(RLMRealm *)realm
{
    for (NSString *key in timers) {
        NSString *value = timers[key];
        const BOOL ours = [key isEqualToString:kOCTAutoDeleteDefaultKey]
                          || ([key hasPrefix:kOCTAutoDeletePersonKeyPrefix] && key.length > kOCTAutoDeletePersonKeyPrefix.length)
                          || ([key hasPrefix:kOCTAutoDeleteGroupKeyPrefix] && key.length > kOCTAutoDeleteGroupKeyPrefix.length
                              && ! [key isEqualToString:[kOCTAutoDeleteGroupKeyPrefix stringByAppendingString:kOCTAutoDeleteCommunityChatIdHex]]);
        if (! ours || value.length == 0) {
            continue;
        }
        OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];
        if (row) {
            row.value = value;
        }
        else {
            row = [OCTNgcKeyValue new];
            row.uniqueIdentifier = key;
            row.value = value;
            [realm addObject:row];
        }
    }
}

@end
