// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerObjectsImpl.h"
#import "OCTRealmManager.h"
#import "OCTKeepHistory.h"
#import "OCTFriend.h"
#import "OCTFriendRequest.h"
#import "OCTChat.h"
#import "OCTCall.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTFileReplyPacket.h"
#import "OCTChatBadge.h"
#import "OCTGroupPeer.h"
#import "OCTSettingsStorageObject.h"

@implementation OCTSubmanagerObjectsImpl
@synthesize dataSource = _dataSource;

#pragma mark -  Public

- (void)setGenericSettingsData:(NSData *)data
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];

    [manager updateObject:manager.settingsStorage withBlock:^(OCTSettingsStorageObject *object) {
        object.genericSettingsData = data;
    }];
}

- (NSData *)genericSettingsData
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
    return manager.settingsStorage.genericSettingsData;
}

- (void)setGroupShowSystemMessages:(BOOL)enabled
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];

    [manager updateObject:manager.settingsStorage withBlock:^(OCTSettingsStorageObject *object) {
        object.groupShowSystemMessages = enabled;
    }];
}

- (RLMResults *)objectsForType:(OCTFetchRequestType)type predicate:(NSPredicate *)predicate
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
    return [manager objectsWithClass:[self classForFetchRequestType:type] predicate:predicate];
}

- (OCTObject *)objectWithUniqueIdentifier:(NSString *)uniqueIdentifier forType:(OCTFetchRequestType)type
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
    return [manager objectWithUniqueIdentifier:uniqueIdentifier class:[self classForFetchRequestType:type]];
}

#pragma mark -  Friends

- (void)changeFriend:(OCTFriend *)friend nickname:(NSString *)nickname
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];

    // KHANDAQ (names, docs/NAMES.md §3.3): an alias is an own name too: one that breaks a rule is refused, the edges of
    // a valid one trimmed. An empty one gives the contact's own name back, as before.
    NSString *alias = nickname.length ? OCTValidatedOwnName(nickname) : nickname;

    if (nickname.length && ! alias.length) {
        return;
    }

    [manager updateObject:friend withBlock:^(OCTFriend *theFriend) {
        if (alias.length) {
            theFriend.nickname = alias;
        }
        else if (theFriend.name.length) {
            theFriend.nickname = theFriend.name;
        }
        else {
            theFriend.nickname = theFriend.publicKey;
        }
    }];
}

#pragma mark -  Chats

- (void)changeChat:(OCTChat *)chat enteredText:(NSString *)enteredText
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];

    [manager updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.enteredText = enteredText;
    }];
}

- (void)changeChat:(OCTChat *)chat lastReadDateInterval:(NSTimeInterval)lastReadDateInterval
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];

    [manager updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastReadDateInterval = lastReadDateInterval;
    }];
}

#pragma mark -  Private

- (void)removeChatBadgesInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
                          messageUniqueIdentifiers:(NSArray<NSString *> *)messageUniqueIdentifiers
                                              kind:(NSInteger)kind
{
    [[self.dataSource managerGetRealmManager] removeChatBadgesInChatWithUniqueIdentifier:chatUniqueIdentifier
                                                                messageUniqueIdentifiers:messageUniqueIdentifiers
                                                                                    kind:kind];
}

- (void)removeChatBadgesOfActor:(NSString *)actor
{
    [[self.dataSource managerGetRealmManager] removeChatBadgesOfActor:actor];
}

- (Class)classForFetchRequestType:(OCTFetchRequestType)type
{
    switch (type) {
        case OCTFetchRequestTypeFriend:
            return [OCTFriend class];
        case OCTFetchRequestTypeFriendRequest:
            return [OCTFriendRequest class];
        case OCTFetchRequestTypeChat:
            return [OCTChat class];
        case OCTFetchRequestTypeCall:
            return [OCTCall class];
        case OCTFetchRequestTypeMessageAbstract:
            return [OCTMessageAbstract class];
        case OCTFetchRequestTypeGroupPeer:
            return [OCTGroupPeer class];
        case OCTFetchRequestTypeChatBadge:
            return [OCTChatBadge class];
    }
}

#pragma mark -  Saved Messages (KHANDAQ)

- (OCTChat *)getOrCreateSavedMessagesChat
{
    return [[self.dataSource managerGetRealmManager] getOrCreateSavedMessagesChat];
}

- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text toChat:(OCTChat *)chat
{
    return [[self.dataSource managerGetRealmManager] addSavedTextMessage:text toChat:chat];
}

- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text
                               msgv3HashHex:(nullable NSString *)msgv3HashHex
                                     toChat:(OCTChat *)chat
{
    return [[self.dataSource managerGetRealmManager] addSavedTextMessage:text msgv3HashHex:msgv3HashHex toChat:chat];
}

- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                               toChat:(OCTChat *)chat
{
    return [[self.dataSource managerGetRealmManager] addSavedFileMessageWithPath:filePath
                                                                        fileName:fileName
                                                                        fileSize:fileSize
                                                                         fileUTI:fileUTI
                                                                          toChat:chat];
}

- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                          fileIdHex:(nullable NSString *)fileIdHex
                                               toChat:(OCTChat *)chat
{
    return [[self.dataSource managerGetRealmManager] addSavedFileMessageWithPath:filePath
                                                                        fileName:fileName
                                                                        fileSize:fileSize
                                                                         fileUTI:fileUTI
                                                                       fileIdHex:fileIdHex
                                                                          toChat:chat];
}

- (void)markMessageAsCaption:(OCTMessageAbstract *)message
{
    [[self.dataSource managerGetRealmManager] markMessageAsCaption:message];
}

- (void)setReplyHeader:(NSString *)replyHeader onSavedFileMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || ! [OCTFileReplyPacket isReplyHeader:replyHeader]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    [realmManager updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.replyHeader = replyHeader;
    }];
    // As for any change of a file: the row is touched too, so the conversation draws it again.
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.dateInterval = abstract.dateInterval;
    }];
}

#pragma mark -  Keeping the history (docs/KEEP-HISTORY.md)

- (NSString *)takeKeepNotice
{
    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
    NSString *notice = [manager ngcValueForKey:kOCTKeepHistoryNoticeKey];

    if (notice.length == 0) {
        return nil;
    }
    [manager removeNgcValueForKey:kOCTKeepHistoryNoticeKey];
    return notice;
}

@end
