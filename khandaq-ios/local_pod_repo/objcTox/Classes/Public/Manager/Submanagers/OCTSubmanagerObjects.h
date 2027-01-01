// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTManagerConstants.h"
#import "OCTToxConstants.h"

@class OCTObject;
@class OCTFriend;
@class OCTChat;
@class OCTMessageAbstract;
@class RLMResults;

@protocol OCTSubmanagerObjects <NSObject>

/**
 * This property can be used to save any generic data you like.
 *
 * The default value is nil.
 */
@property (strong, nonatomic) NSData *genericSettingsData;

/**
 * Returns fetch request for specified type.
 *
 * @param type Type of fetch request.
 * @param predicate Predicate that represents search query.
 *
 * @return RLMResults with objects of specified type.
 */
- (RLMResults *)objectsForType:(OCTFetchRequestType)type predicate:(NSPredicate *)predicate;

/**
 * Returns object for specified type with uniqueIdentifier.
 *
 * @param uniqueIdentifier Unique identifier of object.
 * @param type Type of object.
 *
 * @return Object of specified type or nil, if object does not exist.
 */
- (OCTObject *)objectWithUniqueIdentifier:(NSString *)uniqueIdentifier forType:(OCTFetchRequestType)type;

#pragma mark -  Friends

/**
 * Sets nickname property for friend.
 *
 * @param friend Friend to change.
 * @param nickname New nickname. If nickname is empty or nil, it will be set to friends name.
 * If friend don't have name, it will be set to friends publicKey.
 */
- (void)changeFriend:(OCTFriend *)friend nickname:(NSString *)nickname;

#pragma mark -  Chats

/**
 * Sets enteredText property for chat.
 *
 * @param chat Chat to change.
 * @param enteredText New text.
 */
- (void)changeChat:(OCTChat *)chat enteredText:(NSString *)enteredText;

/**
 * Sets lastReadDateInterval property for chat.
 *
 * @param chat Chat to change.
 * @param lastReadDateInterval New interval.
 */
- (void)changeChat:(OCTChat *)chat lastReadDateInterval:(NSTimeInterval)lastReadDateInterval;

/**
 * KHANDAQ (task 19 B): takes marks of the chat list (OCTChatBadge) away: those of the messages named in the chat (nil:
 * of every message), of kind (OCTChatBadgeKind; 0: both). A message seen, Mark all as read, a message gone.
 */
- (void)removeChatBadgesInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
                          messageUniqueIdentifiers:(nullable NSArray<NSString *> *)messageUniqueIdentifiers
                                              kind:(NSInteger)kind;

/// KHANDAQ (task 19 B): a key blocked takes its marks of the chat list in every chat.
- (void)removeChatBadgesOfActor:(NSString *)actor;

- (void)setGroupShowSystemMessages:(BOOL)enabled;

#pragma mark -  Saved Messages (KHANDAQ)

/**
 * Find or create the built-in local-only "Saved Messages" chat (friend-less, non-group).
 */
- (OCTChat *)getOrCreateSavedMessagesChat;

/**
 * Store a text message locally in a chat (no Tox transfer). Used for Saved Messages.
 */
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text toChat:(OCTChat *)chat;

/**
 * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): as addSavedTextMessage:toChat:, kept under the msgV3 id
 * `msgv3HashHex` (64 hex digits): the caption of an album kept in Saved Messages, under the tag of its caption. Any
 * other text keeps no id.
 */
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text
                               msgv3HashHex:(nullable NSString *)msgv3HashHex
                                     toChat:(OCTChat *)chat;

/**
 * Store a (ready) file message locally in a chat (no Tox transfer). Used for Saved Messages.
 */
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                               toChat:(OCTChat *)chat;

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 4): as addSavedFileMessageWithPath:fileName:fileSize:fileUTI:toChat:,
 * kept under the 32-byte id `fileIdHex` (64 hex digits): a circle kept in Saved Messages with its tag. Any other text
 * keeps no id.
 */
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                          fileIdHex:(nullable NSString *)fileIdHex
                                               toChat:(OCTChat *)chat;

/**
 * Flag a text message as the caption of the immediately-preceding file message (merged display).
 */
- (void)markMessageAsCaption:(OCTMessageAbstract *)message;

/**
 * KHANDAQ (28.11.2026): the reply a file of Saved Messages was kept as, a voice note or a photo kept with the reply
 * bar open: the header a text reply carries, with an empty body, as a file sent as a reply keeps it. A text that is
 * not a reply header is not kept.
 */
- (void)setReplyHeader:(NSString *)replyHeader onSavedFileMessage:(OCTMessageAbstract *)message;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): what the chat list says once about the history of the profile, then forgets: the
 * history did not open and was kept aside (kOCTKeepHistoryNoticeKept), or a copy kept aside is back in the chats
 * (kOCTKeepHistoryNoticeRestored); nil when there is nothing to say.
 */
- (nullable NSString *)takeKeepNotice;

@end
