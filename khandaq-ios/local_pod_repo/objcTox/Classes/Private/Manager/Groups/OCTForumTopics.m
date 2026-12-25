// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopics.h"
#import "OCTChat.h"
#import "OCTForumTopicListRules.h"
#import "OCTForumTopicRules.h"
#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"

/// The 32 bytes of a key in the group, 64 hex digits of either case; nil for any other text.
static NSData *OCTFTKeyBytes(NSString *key)
{
    if (! [OCTGroupPhoto isChatId:key]) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithLength:kOCTForumTopicKeyBytes];
    uint8_t *bytes = out.mutableBytes;
    for (NSUInteger i = 0; i < kOCTForumTopicKeyBytes; i++) {
        unsigned value = 0;
        for (NSUInteger k = 0; k < 2; k++) {
            const unichar c = [key characterAtIndex:2 * i + k];
            value = (value << 4) | (unsigned)(c <= '9' ? c - '0' : (c | 0x20) - 'a' + 10);
        }
        bytes[i] = (uint8_t)value;
    }
    return out;
}

@implementation OCTForumTopics

- (instancetype)initWithPlatform:(id<OCTForumTopicsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
    }
    return self;
}

- (BOOL)takeEventOfRow:(nullable OCTMessageAbstract *)row inChat:(nullable OCTChat *)chat own:(BOOL)own
{
    // What a text that is no event pays: this look at its start.
    NSString *text = (row == nil || row.isInvalidated) ? nil : row.messageText.text;
    if (! [text hasPrefix:kOCTForumTopicEventPrefix] || row.forumTopicTaken) {
        return NO;
    }
    id<OCTForumTopicsPlatform> platform = self.platform;
    NSString *chatId = (chat == nil || chat.isInvalidated || ! chat.isGroup) ? nil : chat.groupChatIdHex.uppercaseString;
    if (platform == nil || ! [OCTGroupPhoto isChatId:chatId]) {
        return NO;
    }
    OCTForumTopicEventRead *read = [OCTForumTopicRules readEvent:text];
    if (read.event == nil) {
        OCTLogInfo(@"forum topics: no event (%@)", read.reason);
        return NO;
    }

    // The author and its role as toxcore gives them at this moment: ours, or the key the member's row kept.
    const int64_t groupNumber = [platform forumTopicGroupNumberOfChatId:chatId];
    NSString *key = own ? (groupNumber >= 0 ? [platform forumTopicSelfKey:(uint32_t)groupNumber] : nil)
                        : [platform forumTopicAuthorKeyOfRow:row];
    NSInteger role = -1;
    if (groupNumber >= 0 && groupNumber <= UINT32_MAX) {
        if (own) {
            role = [platform forumTopicSelfRole:(uint32_t)groupNumber];
        }
        else if (key.length > 0) {
            role = [platform forumTopicRoleOfKey:key group:(uint32_t)groupNumber];
        }
    }
    const BOOL history = ! own && row.groupHistorySync;
    const BOOL named = history ? [platform forumTopicRowNamesItsAuthor:row inChat:chat] : YES;
    const int64_t nowMs = [platform forumTopicNowMs];
    const uint64_t nowSeconds = nowMs > 0 ? (uint64_t)(nowMs / 1000) : 0;
    OCTForumTopicTaking *taking = [OCTForumTopicListRules takeEvent:read
                                                     privateMessage:row.groupPrivateMessage
                                                               edit:NO
                                                            history:history
                                                        authorNamed:named
                                                               role:role
                                                                now:nowSeconds];
    if (! taking.taken) {
        OCTLogInfo(@"forum topics: event %@ dropped (%@)", read.event.op, taking.reason);
        return NO;
    }
    NSData *author = OCTFTKeyBytes(key);
    if (author == nil) {
        OCTLogInfo(@"forum topics: event %@ of an author with no key", read.event.op);
        return NO;
    }

    OCTForumTopicHeld *topic = [OCTForumTopicListRules topicOfEvent:read.event author:author];
    OCTForumTopicOffer *offer = [platform forumTopicOffer:topic topicId:read.event.topic chatId:chatId markingRow:row];
    if (offer == nil) {
        OCTLogWarn(@"forum topics: event %@ not written", read.event.op);
        return NO;
    }
    OCTLogInfo(@"forum topics: event %@ %@%@", read.event.op, offer.outcome, offer.gone != nil ? @", one went" : @"");
    return ! [offer.outcome isEqualToString:kOCTForumTopicOutcomeLimit];
}

#pragma mark - The packet 02 71 and how the list travels

+ (BOOL)isPacket:(nullable NSData *)data
{
    return NO;
}

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
}

- (void)peerJoinedChat:(nullable OCTChat *)chat
           groupNumber:(uint32_t)groupNumber
                peerId:(uint32_t)peerId
            madeMember:(BOOL)madeMember
{
}

- (void)selfJoinedChat:(nullable OCTChat *)chat
{
}

- (nullable NSString *)titleHeldOfTopic:(nullable NSString *)topicId chatId:(nullable NSString *)chatId
{
    return nil;
}

- (void)forgetChatId:(nullable NSString *)chatId
{
}

@end
