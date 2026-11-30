// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupOwnKeys.h"
#import "OCTLogging.h"
#import "OCTNgcHskStore.h"

static const NSUInteger kOCTGroupOwnKeysMaxPerGroup = 32;
static NSString *const kOCTGroupOwnKeysRowPrefix = @"kqownkeys_";

@interface OCTGroupOwnKeys ()

@property (nonatomic, copy, readonly) OCTGroupOwnKeysGetValueBlock getValueBlock;
@property (nonatomic, copy, readonly) OCTGroupOwnKeysSetValueBlock setValueBlock;
/// The rows read or written this run, by lowercase chat id: lists nobody changes.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, NSArray<NSString *> *> *keysByChatIdHex;

@end

@implementation OCTGroupOwnKeys

+ (NSUInteger)maxKeysPerGroup
{
    return kOCTGroupOwnKeysMaxPerGroup;
}

+ (NSString *)rowPrefix
{
    return kOCTGroupOwnKeysRowPrefix;
}

+ (nullable NSString *)normalizedKey:(nullable NSString *)key
{
    NSString *trimmed = [key stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    return [OCTNgcHskStore isToxPubHex:trimmed] ? trimmed.lowercaseString : nil;
}

+ (nullable NSString *)rowKeyForChatIdHex:(nullable NSString *)chatIdHex
{
    NSString *chat = [self normalizedKey:chatIdHex];
    return chat ? [kOCTGroupOwnKeysRowPrefix stringByAppendingString:chat] : nil;
}

+ (NSArray<NSString *> *)keysFromStored:(nullable NSString *)stored
{
    NSMutableArray<NSString *> *keys = [NSMutableArray array];

    if (stored.length == 0) {
        return keys;
    }

    for (NSString *part in [stored componentsSeparatedByString:@","]) {
        NSString *key = [self normalizedKey:part];

        if (key && ! [keys containsObject:key]) {
            [keys addObject:key];

            if (keys.count >= kOCTGroupOwnKeysMaxPerGroup) {
                break;
            }
        }
    }

    return keys;
}

+ (NSString *)storedFromKeys:(NSArray<NSString *> *)keys
{
    return [keys componentsJoinedByString:@","];
}

+ (NSArray<NSString *> *)keys:(NSArray<NSString *> *)keys withNewest:(nullable NSString *)key
{
    NSString *newest = [self normalizedKey:key];

    if (! newest) {
        return [keys copy] ?: @[];
    }

    NSMutableArray<NSString *> *out = [NSMutableArray arrayWithObject:newest];

    for (NSString *old in keys) {
        if (out.count >= kOCTGroupOwnKeysMaxPerGroup) {
            break;
        }

        if (! [old isEqualToString:newest]) {
            [out addObject:old];
        }
    }

    return out;
}

+ (BOOL)isPreviousKey:(nullable NSString *)candidate
              ownKeys:(nullable NSArray<NSString *> *)ownKeys
           currentKey:(nullable NSString *)currentKey
{
    NSString *key = [self normalizedKey:candidate];

    if (! key || ! [ownKeys containsObject:key]) {
        return NO;
    }

    NSString *current = [self normalizedKey:currentKey];

    return current == nil || ! [current isEqualToString:key];
}

- (instancetype)initWithGetValueBlock:(OCTGroupOwnKeysGetValueBlock)getValueBlock
                        setValueBlock:(OCTGroupOwnKeysSetValueBlock)setValueBlock
{
    NSParameterAssert(getValueBlock);
    NSParameterAssert(setValueBlock);

    self = [super init];

    if (! self) {
        return nil;
    }

    _getValueBlock = [getValueBlock copy];
    _setValueBlock = [setValueBlock copy];
    _keysByChatIdHex = [NSMutableDictionary dictionary];

    return self;
}

#pragma mark - Public

- (NSArray<NSString *> *)keysForChatIdHex:(nullable NSString *)chatIdHex
{
    NSString *chat = [[self class] normalizedKey:chatIdHex];

    if (! chat) {
        return @[];
    }

    @synchronized(self) {
        return [self keysForNormalizedChatIdHex:chat];
    }
}

- (BOOL)noteKey:(nullable NSString *)key forChatIdHex:(nullable NSString *)chatIdHex
{
    NSString *chat = [[self class] normalizedKey:chatIdHex];
    NSString *newest = [[self class] normalizedKey:key];

    if (! chat || ! newest) {
        return NO;
    }

    @synchronized(self) {
        NSArray<NSString *> *before = [self keysForNormalizedChatIdHex:chat];

        // Nothing to write when it is the newest already: every time but the first after a join.
        if ([before.firstObject isEqualToString:newest]) {
            return YES;
        }

        NSArray<NSString *> *after = [[self class] keys:before withNewest:newest];
        self.keysByChatIdHex[chat] = after;

        if (! self.setValueBlock([kOCTGroupOwnKeysRowPrefix stringByAppendingString:chat], [[self class] storedFromKeys:after])) {
            OCTLogWarn(@"our key in a group was not stored; it holds until the app closes");
        }

        return YES;
    }
}

- (BOOL)isOwnKey:(nullable NSString *)candidate inChatIdHex:(nullable NSString *)chatIdHex
{
    NSString *key = [[self class] normalizedKey:candidate];

    return key != nil && [[self keysForChatIdHex:chatIdHex] containsObject:key];
}

- (BOOL)isPreviousKey:(nullable NSString *)candidate
          inChatIdHex:(nullable NSString *)chatIdHex
           currentKey:(nullable NSString *)currentKey
{
    return [[self class] isPreviousKey:candidate ownKeys:[self keysForChatIdHex:chatIdHex] currentKey:currentKey];
}

- (NSSet<NSString *> *)previousKeysInChatIdHex:(nullable NSString *)chatIdHex currentKey:(nullable NSString *)currentKey
{
    NSArray<NSString *> *keys = [self keysForChatIdHex:chatIdHex];
    NSMutableSet<NSString *> *previous = [NSMutableSet setWithCapacity:keys.count];

    for (NSString *key in keys) {
        if ([[self class] isPreviousKey:key ownKeys:keys currentKey:currentKey]) {
            [previous addObject:key];
        }
    }

    return previous;
}

#pragma mark - Private

/// Under the lock.
- (NSArray<NSString *> *)keysForNormalizedChatIdHex:(NSString *)chat
{
    NSArray<NSString *> *keys = self.keysByChatIdHex[chat];

    if (! keys) {
        keys = [[self class] keysFromStored:self.getValueBlock([kOCTGroupOwnKeysRowPrefix stringByAppendingString:chat])];
        self.keysByChatIdHex[chat] = keys;
    }

    return keys;
}

@end
