// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Realm/Realm.h>

#import "OCTAutoDeleteBook.h"
#import "OCTRealmManager.h"
#import "OCTChat.h"
#import "OCTFriend.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTMessageCall.h"
#import "OCTLogging.h"

NSString *const kOCTAutoDeleteLinePayloadKey = @"autoDelete";
NSString *const kOCTAutoDeleteLinePeriodKey = @"period";
NSString *const kOCTAutoDeleteDefaultKey = @"kqad_default";
NSString *const kOCTAutoDeletePersonKeyPrefix = @"kqad_p:";

static const NSUInteger kPublicKeyHexLength = 64;

#pragma mark - What a device holds

@implementation OCTAutoDeleteHeld

- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed
{
    self = [super init];
    if (self) {
        _timer = timer;
        _changes = [changes copy];
        _confirmed = confirmed;
    }
    return self;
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
    return [[OCTAutoDeleteHeld alloc] initWithTimer:timer
                                            changes:changes
                                          confirmed:[confirmed isKindOfClass:[NSNumber class]] ? @([confirmed boolValue]) : nil];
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
    return [[OCTAutoDeleteHeld alloc] initWithTimer:timer
                                            changes:[OCTAutoDelete keepChanges:self.changes taken:change]
                                          confirmed:confirmed];
}

@end

#pragma mark - The book

@interface OCTAutoDeleteBook ()

@property (nonatomic, strong, readonly) OCTRealmManager *realmManager;
/// person key -> (anchor hex -> end), oldest first: ends of theirs that came before their message.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableDictionary<NSString *, OCTAutoDeleteEndPacket *> *> *pending;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *pendingOrder;
/// person key -> when our timer last went to them in this run.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *sentAt;

@end

@implementation OCTAutoDeleteBook

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
{
    self = [super init];
    if (self) {
        _realmManager = realmManager;
        _pending = [NSMutableDictionary new];
        _pendingOrder = [NSMutableDictionary new];
        _sentAt = [NSMutableDictionary new];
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
}

- (int64_t)sentAtOfFriendKey:(NSString *)friendKey
{
    return [self.sentAt[friendKey.uppercaseString] longLongValue];
}

- (OCTAutoDeleteNotice)noticeOfFriendKey:(NSString *)friendKey online:(BOOL)online
{
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:friendKey];
    if (held.timer.changer != OCTAutoDeleteChangerMe || ! held.confirmed || held.confirmed.boolValue) {
        return OCTAutoDeleteNoticeConfirmed;
    }
    const int64_t sentAt = [self sentAtOfFriendKey:friendKey];
    if (online && sentAt > 0 && [self nowMs] - sentAt >= kOCTAutoDeleteUnconfirmedAfterMs) {
        return OCTAutoDeleteNoticeUnsupported;
    }
    return OCTAutoDeleteNoticeWaiting;
}

- (BOOL)send:(NSData *)packet toFriendKey:(NSString *)friendKey
{
    if (! self.sendPacket || ! self.sendPacket(friendKey, packet)) {
        return NO;
    }
    if (packet.length == kOCTAutoDeleteTimerPacketLength) {
        self.sentAt[friendKey.uppercaseString] = @([self nowMs]);
    }
    return YES;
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
        [self save:[held taking:outcome.held confirmed:outcome.confirmed] friendKey:key];
    }
    if (outcome.sends) {
        OCTLogInfo(@"auto-delete: our change of a chat with a person, period %lld version %lld",
                   (long long)outcome.held.period, (long long)outcome.held.version);
        [self send:[OCTAutoDelete timerPacketOfTimer:outcome.held] toFriendKey:key];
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
        [self save:[[OCTAutoDeleteHeld alloc] initWithTimer:held.timer changes:held.changes confirmed:outcome.confirmed]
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
    if (! online) {
        return;
    }
    OCTAutoDeleteHeld *held = [self heldOfFriendKey:key];
    if (held.timer.version > 0) {
        [self send:[OCTAutoDelete timerPacketOfTimer:held.timer] toFriendKey:key];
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
    OCTAutoDeleteEndPacket *end = theirs && ! message.messageCall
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

@end
