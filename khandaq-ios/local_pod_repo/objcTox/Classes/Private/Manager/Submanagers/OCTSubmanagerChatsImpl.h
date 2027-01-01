// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerChats.h"
#import "OCTSubmanagerProtocol.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3.3): our file `messageId` of the chat with a person `chatId` went whole at
 * `at`, the person has it all: it was delivered then (the line under the menu of a message). The first moment counts.
 */
FOUNDATION_EXPORT void KQRecordFileDelivery(NSString *chatId, NSString *messageId, NSTimeInterval at);

@interface OCTSubmanagerChatsImpl : NSObject <OCTSubmanagerChats, OCTSubmanagerProtocol>

/**
 * KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): the clock our texts and files to a person are dated by, in seconds
 * since 1970: the device's; a test sets one of its own, and nil gives the device's back. Any thread.
 */
@property (class, nonatomic, copy, null_resettable) NSTimeInterval (^now)(void);

/**
 * KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): the moment `count` messages of ours to `chat`, a chat with a person,
 * are dated from, a millisecond apart: the clock (+now), or the floor of the chat, a millisecond past the last message
 * of ours dated so, when that is later. So a file sent right after a text of several messages stands after its last
 * message, though its row is written before theirs, and a text sent right after the file after the file. A floor an
 * hour or more ahead of the clock (a clock set back) is let go. Any thread.
 */
+ (NSTimeInterval)datedMessages:(NSUInteger)count inChat:(OCTChat *)chat;

/**
 * KHANDAQ (0.2.64), docs/PUSH_PREVIEWS.md: the fields every push preview starts from: the kind, our own
 * name and our clock.
 */
- (NSMutableDictionary<NSString *, id> *)pushPreviewFieldsWithKind:(NSString *)kind;
/// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the same, `ts` the second the text was
/// written in (`second`); now for 0.
- (NSMutableDictionary<NSString *, id> *)pushPreviewFieldsWithKind:(NSString *)kind second:(int64_t)second;

/**
 * KHANDAQ (NET-02; docs/WAKE.md 5.6): the way this profile's calls to the push relay go, its core's (its manager's
 * configuration, KhandaqRelayRoute); held when the data source cannot tell, so that nothing ever goes past a proxy.
 */
- (KhandaqRelayRoute *)relayRoute;

/**
 * One call of a wake to the relay, by relayRoute, with the anchors of the relay (KhandaqPushWakeTransport).
 */
- (void)sendWakeRequest:(NSURLRequest *)request
             completion:(void (^)(NSData *_Nullable data, NSURLResponse *_Nullable response, NSError *_Nullable error))completion;

/**
 * One wake, without retries, to a friend who is offline, carrying a sealed preview. Nothing when the
 * friend is online, has no usable wake URL, or has not sent a preview key (an older client, which would
 * show a reaction wake as a message that is not there).
 */
- (void)sendPreviewWakeToFriend:(OCTFriend *)friend fields:(NSDictionary<NSString *, id> *)fields;

/**
 * The wake for a file queued while the friend is offline, with a preview of what the file is.
 */
- (void)triggerWakePushForChat:(OCTChat *)chat fileMessage:(nullable OCTMessageAbstract *)message;

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): right after toxcore took the offer of `file`, a file of ours
 * that waited for the friend: its caption, which waited for this offer with the parts it goes on in, goes now, in the
 * second it goes in and a second apart; each row keeps its own time. Nothing when no caption waits. Main thread.
 */
- (void)sendCaptionOfOfferedFile:(OCTMessageAbstract *)file;

/**
 * Our group presence (packet 190/02) to every connected friend, when we may have joined a group.
 */
- (void)broadcastGroupPresenceToConnectedFriends;

/**
 * KHANDAQ (0.2.69, group message wakes): to every connected friend its own 190/03 set (docs/PUSH_PREVIEWS.md, "Group
 * message wakes"), after a group was muted, unmuted or left, or a member muted or unmuted. Main thread.
 */
- (void)broadcastGroupWakeToConnectedFriends;

/**
 * KHANDAQ (0.2.69, group message wakes): to the friend, when connected, its own 190/03 set: it came online, or the
 * 190/02 set it sent, which that set depends on, was just stored. Main thread, outside a write to the Realm.
 */
- (void)sendGroupWakeToFriendWithPublicKey:(NSString *)publicKey;

/**
 * KHANDAQ (GRP-09): takes the list of hidden members again from groupHiddenMemberKeys. Main thread.
 */
- (void)refreshGroupHiddenMemberKeys;

/**
 * Posts kOCTMessageReactionNotification for a reaction someone added to one of our own messages.
 */
- (void)postReactionOnOwnMessage:(OCTMessageAbstract *)message
                           emoji:(NSString *)emoji
                     reactorName:(nullable NSString *)reactorName
                        eventKey:(NSString *)eventKey;

@end

NS_ASSUME_NONNULL_END
