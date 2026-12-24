// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupModerations.h"

#import "OCTGroupPhoto.h"
#import "OCTNewMemberHistory.h"

static NSString *const kOCTGroupModerationsRowPrefix = @"kqmod_";

#pragma mark - An action

/// One entry of an action, before its `at`, which the writer sets from what it holds (rule 13).
@interface OCTGroupModerationWanted : NSObject
@property (nonatomic, assign) OCTGroupModerationKind kind;
/// Upper case; empty for none.
@property (nonatomic, copy) NSString *key;
@property (nonatomic, assign) OCTGroupModerationAnchorKind anchorKind;
/// 32 bytes.
@property (nonatomic, copy) NSData *anchor;
@end

@implementation OCTGroupModerationWanted
@end

@interface OCTGroupModerationAction ()
@property (nonatomic, strong) NSMutableArray<OCTGroupModerationWanted *> *wanted;
@end

@implementation OCTGroupModerationAction

- (instancetype)init
{
    self = [super init];
    if (self) {
        _wanted = [NSMutableArray array];
    }
    return self;
}

- (instancetype)addKind:(OCTGroupModerationKind)kind
                 author:(NSString *)author
             anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                 anchor:(nullable NSData *)anchor
{
    OCTGroupModerationWanted *wanted = [OCTGroupModerationWanted new];
    wanted.kind = kind;
    wanted.key = [OCTGroupPhoto keyOf:author];
    wanted.anchorKind = anchorKind;
    wanted.anchor = anchor ?: [NSMutableData dataWithLength:kOCTGroupModerationKeyLength];
    [self.wanted addObject:wanted];
    return self;
}

- (instancetype)deleteTextOfAuthor:(NSString *)author textId:(uint32_t)textId
{
    return [self addKind:OCTGroupModerationKindDeletion
                  author:author
              anchorKind:OCTGroupModerationAnchorKindText
                  anchor:[OCTGroupModeration textAnchorOfId:textId]];
}

- (instancetype)deleteFileOfAuthor:(NSString *)author fileId:(NSData *)fileId
{
    // Of any other length, 32 zero bytes, which no entry reads as.
    NSData *anchor = fileId.length == kOCTGroupModerationKeyLength ? [fileId copy]
                                                                   : [NSMutableData dataWithLength:kOCTGroupModerationKeyLength];
    return [self addKind:OCTGroupModerationKindDeletion author:author anchorKind:OCTGroupModerationAnchorKindFile anchor:anchor];
}

- (instancetype)purgeOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindPurge author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (instancetype)banOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindBan author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (instancetype)unbanOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindUnban author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (NSUInteger)count
{
    return self.wanted.count;
}

- (OCTGroupModerationKind)kindAtIndex:(NSUInteger)index
{
    return self.wanted[index].kind;
}

- (NSString *)keyAtIndex:(NSUInteger)index
{
    return self.wanted[index].key;
}

- (nullable OCTGroupModerationEntry *)entryAtIndex:(NSUInteger)index
                                             store:(OCTGroupModerationStore *)store
                                               now:(uint64_t)now
{
    OCTGroupModerationWanted *wanted = self.wanted[index];
    NSData *key = wanted.key.length == 2 * kOCTGroupModerationKeyLength ? [OCTNewMemberHistory dataOfHex:wanted.key] : nil;
    if (key.length != kOCTGroupModerationKeyLength) {
        return nil;
    }
    OCTGroupModerationEntry *before = nil;
    if (wanted.kind == OCTGroupModerationKindPurge) {
        before = [store purgeOfKey:wanted.key];
    }
    else if (wanted.kind != OCTGroupModerationKindDeletion) {
        before = [store registerOfKey:wanted.key];
    }
    const uint64_t at = [OCTGroupModeration writeAtWithKind:wanted.kind heldAt:(before ? before.at : 0) now:now];
    return [[OCTGroupModerationEntry alloc] initWithKind:wanted.kind
                                                     key:key
                                                      at:at
                                              anchorKind:wanted.anchorKind
                                                  anchor:wanted.anchor];
}

@end

#pragma mark - The runtime

@implementation OCTGroupModerations

- (instancetype)initWithPlatform:(id<OCTGroupModerationsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
    }
    return self;
}

+ (NSString *)rowPrefix
{
    return kOCTGroupModerationsRowPrefix;
}

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
}

- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
}

- (void)madeMemberGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
}

- (void)selfJoinedGroupNumber:(uint32_t)groupNumber
{
}

- (void)removedGroupNumber:(uint32_t)groupNumber
{
}

- (NSArray<OCTGroupModerationEntry *> *)heldForChatId:(nullable NSString *)chatId
{
    return @[];
}

- (BOOL)isBannedKey:(nullable NSString *)key chatId:(nullable NSString *)chatId
{
    return NO;
}

- (NSArray<OCTGroupModerationEntry *> *)bansForChatId:(nullable NSString *)chatId
{
    return @[];
}

- (nullable NSString *)lineForChatId:(nullable NSString *)chatId
{
    return nil;
}

- (BOOL)refusesJoinOfChatId:(nullable NSString *)chatId
{
    return NO;
}

- (OCTGroupModerationActionResult)moderateChatId:(nullable NSString *)chatId action:(OCTGroupModerationAction *)action
{
    return OCTGroupModerationActionResultNotAllowed;
}

- (void)removeBannedOfChatId:(nullable NSString *)chatId action:(OCTGroupModerationAction *)action
{
}

- (void)forgetChatId:(nullable NSString *)chatId
{
}

@end
