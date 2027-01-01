// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

@class OCTAutoDeleteBook;
@class OCTChat;
@class OCTManagerConfiguration;
@class OCTFriend;
@class OCTMessageAbstract;

/**
 * KHANDAQ (0.2.64): someone added a reaction to one of OUR messages, in a 1:1 chat or in a group. Posted
 * on the manager's notification center, on the main thread, with the keys below.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTMessageReactionNotification;
/// The chat of the reacted message.
FOUNDATION_EXPORT NSString *const kOCTMessageReactionChatUniqueIdentifierKey;
/// The reacted message (ours).
FOUNDATION_EXPORT NSString *const kOCTMessageReactionMessageUniqueIdentifierKey;
FOUNDATION_EXPORT NSString *const kOCTMessageReactionEmojiKey;
/// The group member who reacted, as the group knows them; absent in a 1:1 chat.
FOUNDATION_EXPORT NSString *const kOCTMessageReactionReactorNameKey;
/// The event key of docs/PUSH_PREVIEWS.md (`r:<anchor>:<emoji>`), to match a push already shown for it.
FOUNDATION_EXPORT NSString *const kOCTMessageReactionEventKeyKey;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7): messages went from this device at their end. Posted on the manager's
 * notification center (the app's ToxNotificationBridge passes it on), on the main thread, with the keys below, after the
 * rows went.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTAutoDeleteDidRemoveMessagesNotification;
/// The uniqueIdentifiers of the messages that went.
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteRemovedIdentifiersKey;
/// Their events as a push preview names them in `khq_ev` (docs/PUSH_PREVIEWS.md: "t:" and a msgV3 id, "f:" and a Tox
/// file id), so that the notifications shown for them go too.
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteRemovedEventKeysKey;
/// The uniqueIdentifiers of their chats.
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteRemovedChatsKey;

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text of a person that came over Tox took the
 * row its push had put in (OCTMessageText.pushRow): the row is that text now, changed in place, not inserted. Posted on
 * the manager's notification center (the app's ToxNotificationBridge passes it on), on the main thread, with the keys
 * below.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTPushRowTakenNotification;
/// The chat of the row.
FOUNDATION_EXPORT NSString *const kOCTPushRowTakenChatKey;
/// The person, as the row names its sender (OCTMessageAbstract senderUniqueIdentifier).
FOUNDATION_EXPORT NSString *const kOCTPushRowTakenSenderKey;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (RU wave 1, C4): a call to the push relay rides a connection of its own. Every wake went through one shared
 * session, and the push host keeps HTTP/2 connections alive, so one connection carried them all and the bytes it
 * brought from the server kept adding up: some 5 KB of TLS handshake, then every answer. A filter that freezes a
 * connection once about 16 KB have come from the server (mobile networks in Russia, T1 of the network report) freezes
 * that one, and the retries, 21 s apart, could land on it each time. Each call to the relay now opens a session of its
 * own, which lets its connection go once the answer is in: one TLS handshake (about 5 KB) for every call, none carried
 * over. The wakes go through it, and so do the app's other calls to the relay.
 */
/// KHANDAQ (NET-02; docs/WAKE.md 5.6, docs/NETWORK.md rules 47 to 49): how a call to the push relay goes.
typedef NS_ENUM(NSInteger, KhandaqRelayRouteKind) {
    /// No proxy of the person's own: the usual way (the system's proxy or VPN, if any).
    KhandaqRelayRouteKindDirect = 0,
    /// Through the person's own proxy, SOCKS5 or HTTP, as the core goes; the relay's name is looked up by the proxy.
    KhandaqRelayRouteKindProxy,
    /// A proxy switched on that cannot be used: the network is held, and nothing is sent.
    KhandaqRelayRouteKindHeld,
};

/**
 * KHANDAQ (NET-02; docs/WAKE.md 5.6): the way the calls of a profile to the push relay go, which is the way its core
 * goes. A person who sends Tox through a proxy or Tor does so to hide the device's address: a wake or a registration
 * sent past that proxy gave the address, and the moment, to the relay and to the local network. Through a proxy that
 * cannot carry a call there is no call: never a direct one.
 */
@interface KhandaqRelayRoute : NSObject

@property (nonatomic, readonly) KhandaqRelayRouteKind kind;
/// For KhandaqRelayRouteKindProxy: OCTToxProxyTypeSocks5 or OCTToxProxyTypeHTTP; OCTToxProxyTypeNone otherwise.
@property (nonatomic, readonly) OCTToxProxyType proxyType;
/// For KhandaqRelayRouteKindProxy: the proxy's IP address and port; empty and 0 otherwise.
@property (nonatomic, readonly, copy) NSString *proxyHost;
@property (nonatomic, readonly) uint16_t proxyPort;

+ (instancetype)directRoute NS_SWIFT_NAME(direct());
+ (instancetype)heldRoute NS_SWIFT_NAME(held());
/// Through a proxy of `type` (SOCKS5 or HTTP; another type gives the held route) at `host` and `port`; an empty host
/// or port 0 gives the held route.
+ (instancetype)routeThroughProxyOfType:(OCTToxProxyType)type host:(NSString *)host port:(uint16_t)port
    NS_SWIFT_NAME(proxy(type:host:port:));
/// The route of the core `configuration` starts: held when it holds the network, through its proxy when it has one,
/// else direct.
+ (instancetype)routeOfConfiguration:(OCTManagerConfiguration *)configuration NS_SWIFT_NAME(route(of:));

- (instancetype)init NS_UNAVAILABLE;

/// The proxy settings a session takes for this route (URLSessionConfiguration.connectionProxyDictionary): empty for
/// the direct route, nil for the held one.
- (nullable NSDictionary<NSString *, id> *)connectionProxyDictionary;

@end

@interface KhandaqPushWakeTransport : NSObject

/// `request` on a new session of `configuration` and `delegate`, by `route`, returned; the session is invalidated as
/// soon as its one task is done, and with it its connection. The held route sends nothing: no session, and
/// `completion` comes with the error NSURLErrorNotConnectedToInternet on a queue of its own.
+ (nullable NSURLSession *)sendRequest:(NSURLRequest *)request
                                route:(KhandaqRelayRoute *)route
                        configuration:(NSURLSessionConfiguration *)configuration
                             delegate:(nullable id<NSURLSessionDelegate>)delegate
                           completion:(void (^)(NSData *_Nullable data, NSURLResponse *_Nullable response,
                                                NSError *_Nullable error))completion
    NS_SWIFT_NAME(send(_:route:configuration:delegate:completion:));

/// The delegate a call to our relay goes with: the anchors of the relay's certificate (docs/WAKE.md 5.5).
+ (id<NSURLSessionDelegate>)pinningDelegate;

@end

NS_ASSUME_NONNULL_END

@protocol OCTSubmanagerChats <NSObject>

/**
 * Searches for a chat with specific friend. If chat is not found creates one and returns it.
 *
 * @param friend Friend to get/create chat with.
 *
 * @return Chat with specific friend.
 */
- (OCTChat *)getOrCreateChatWithFriend:(OCTFriend *)friend;

/**
 * Removes given messages.
 *
 * @param messages Array with messages to remove.
 *
 * @warning Destructive operation! There is no way to restore messages after removal.
 */
- (void)removeMessages:(NSArray<OCTMessageAbstract *> *)messages;

/**
 * KHANDAQ (inbox #10, 27.11): the messages of the chat removed on this device, by any of the removals (yours, for
 * both, the other side's, in a group too), that a reply may still quote. Oldest first, each as
 * "<date in ms> <uniqueIdentifier>": the date as a reply carries it, the moment the message is shown, a text of a
 * person the second it says (replyDateInterval * 1000, since 27.12.2026; a mark kept before has when it came), and the
 * identifier a reply written here names its message by. The newest 500 of a chat; empty when there are none.
 */
- (NSArray<NSString *> *)deletedReplyTargetsInChat:(OCTChat *)chat NS_SWIFT_NAME(deletedReplyTargets(in:));

/**
 * KHANDAQ (#179): delete an OWN 1:1 text message locally AND retract it on the peer
 * (KQ lossless packet id 187, mirrors Android). Best effort: an offline peer or an old
 * client silently keeps its copy. Falls back to plain local removal for anything that
 * cannot be retracted (incoming messages, files, missing msgV3 hash).
 */
- (void)deleteMessageForBoth:(OCTMessageAbstract *)message;

/**
 * KHANDAQ (#192): toggle the OWN reaction on a 1:1 message (KQ lossless packet id 188,
 * mirrors Android). Same emoji removes, a different one replaces. Applied to Realm
 * immediately; delivery is queued (reactionsPending) when the peer is offline.
 */
- (void)toggleReactionOnMessage:(OCTMessageAbstract *)message emoji:(NSString *)emoji;

/**
 * KHANDAQ (#208): edit an OWN 1:1 text message in place and push the new text to the peer
 * (KQ lossless packet id 186, byte-parity with Android). Applied to Realm immediately; delivery
 * is queued (editPending) when the peer is offline. No-op for incoming messages, files, replies
 * without a msgV3 hash, or empty text. Saved Messages is edited locally only.
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1 and 6.2): an edit of up to kOCTFriendEditV1Bytes goes as one packet of
 * version 1, a longer one as version 2 in up to 16 packets at once; one longer than kOCTFriendEditTextBytesMax is a no-op.
 */
- (void)editMessage:(OCTMessageAbstract *)message newText:(NSString *)newText;

/**
 * Removes all messages in chat and chat itself.
 *
 * @param chat Chat to remove in.
 * @param removeChat Whether remove chat or not
 *
 * @warning Destructive operation! There is no way to restore chat or messages after removal.
 */
- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat;

/**
 * Send text message to specific chat
 *
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a text longer than one Tox message goes as a part of
 * sendMessagePartsToChat: goes; successBlock is called once all of its messages are on their way, with the first, and
 * failureBlock once, at the first that failed.
 *
 * @param chat Chat send message to.
 * @param text Text to send.
 * @param type Type of message to send.
 * @param successBlock Block called when message was successfully send.
 * @param message Message that was send.
 * @param failureBlock Block called when submanager failed to send message.
 * @param error Error that occurred. See OCTToxErrorFriendSendMessage for all error codes.
 */
- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
             successBlock:(void (^)(OCTMessageAbstract *message))userSuccessBlock
             failureBlock:(void (^)(NSError *error))userFailureBlock;

/**
 * Send the parts of one long text to specific chat, in order, each as sendMessageToChat sends a text.
 *
 * The receiver sorts a message by its msgV3 timestamp, which has whole seconds, so a text to a chat is
 * stamped at least a second after the text sent to it before: the parts, sent within one second, and a
 * text sent right after them keep their order there. Only the first part wakes a friend who is offline:
 * its wake-up loop covers the text, and the push relay counts each wake.
 *
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a part longer than one Tox message goes whole, in chunks, to a friend whose
 * keepalive says they put chunks together, and waits whole for that keepalive while they are away or their link came up
 * less than 10 s ago and they are remembered so; to anyone else it goes in the parts partsOfLongText cuts, each a message
 * of its own. While a whole text to the friend waits, every part of a text written after it waits with it.
 *
 * @param chat Chat send the parts to.
 * @param parts Texts that each fit one message.
 * @param type Type of message to send.
 * @param successBlock Block called for each part that was successfully sent, in order; for a part that goes as several
 *        messages, once, with the first of them.
 * @param message Message that was sent.
 * @param index Index of the part in `parts`.
 * @param failureBlock Block called for each part submanager failed to send; once a part, at the first of its messages
 *        that failed.
 * @param error Error that occurred. See OCTToxErrorFriendSendMessage for all error codes.
 */
- (void)sendMessagePartsToChat:(OCTChat *)chat
                         parts:(NSArray<NSString *> *)parts
                          type:(OCTToxMessageType)type
                  successBlock:(void (^)(OCTMessageAbstract *message, NSInteger index))userSuccessBlock
                  failureBlock:(void (^)(NSError *error, NSInteger index))userFailureBlock;

/**
 * KHANDAQ (media albums, DESIGN-media-albums.md 2.3 and 5.6): the caption of an album to a person: one text whose msgV3
 * id is `messageIdHex`, the album's caption tag (64 hex), which its row keeps for every resend. It wakes nobody: the
 * wake of the album's item 0 says what the album holds and carries the caption. The text fits one message.
 *
 * @param chat Chat to send the caption to.
 * @param text The caption.
 * @param messageIdHex The caption tag of the album.
 * @param successBlock Block called once the caption was sent, or stored to go once the friend is back.
 * @param failureBlock Block called when the caption could not be sent.
 */
- (void)sendAlbumCaptionToChat:(OCTChat *)chat
                          text:(NSString *)text
                  messageIdHex:(NSString *)messageIdHex
                  successBlock:(void (^)(OCTMessageAbstract *message))successBlock
                  failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * Trigger PUSH Message to yourself
 */
- (void)sendOwnPush;

/**
 * Send own FCM push URL to all currently connected friends (lossless pkt 181).
 */
- (void)broadcastOwnPushURLToConnectedFriends;

/**
 * Trigger PUSH Message to Friend if the Text Message was sent in a period where the friend
 * was online to us, but the friend was in fact already offline.
 * so no message was sent AND not PUSH was triggered.
 */
- (void)sendMessagePushToChat:(OCTChat *)chat;

/**
 * Wake a friend's device with a push notification when they are offline.
 */
- (void)triggerWakePushForChat:(OCTChat *)chat;

/**
 * KHANDAQ (NOT-03, CALL-02; docs/WAKE.md W1, W4, W6): Wait and call for the friend of `chat` begins now: their phone is
 * woken by the slots of the contract while they stay offline and the wait goes on, until
 * -stopWakingForCallInChat:.
 */
- (void)startWakingForCallInChat:(OCTChat *)chat;
- (void)stopWakingForCallInChat:(OCTChat *)chat;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md W10): our call to the friend of `chat` started while they are online: their phone is
 * woken once, at once, with the call preview under an event id of its own, held by W3, W7 and W8 and not by their
 * being online (their app may sleep while its link lasts).
 */
- (void)wakeForCallInChat:(OCTChat *)chat;

/**
 * KHANDAQ (NOT-03; docs/WAKE.md W3, 5.6): whether a wake can go to the friend's phone now: an address of the contract
 * that is alive and came within 180 days, and a network that is not held. The words of a wait say a signal goes to
 * their phone only then.
 */
- (BOOL)canWakeFriend:(OCTFriend *)friend;

/**
 * KHANDAQ (NOT-03): whether the friend's phone published an address a wake can take (of the contract, alive, within
 * 180 days), whatever this profile's network: what their notifications are, as the dossier says.
 */
- (BOOL)friendHasWakeAddress:(OCTFriend *)friend;

/**
 * Set our typing status for a chat. You are responsible for turning it on or off.
 *
 * @param isTyping Status showing whether user is typing or not.
 * @param chat Chat to set typing status.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorSetTyping for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)setIsTyping:(BOOL)isTyping inChat:(OCTChat *)chat error:(NSError **)error;

/**
 * KHANDAQ (0.2.57): tells the friend of a 1:1 chat that the newest message or file they sent has been seen
 * (read receipt, "KQ" lossless packet 189). Call it only while the conversation is on screen with the app
 * in the foreground and unlocked, never from a list preview, a notification or the background.
 *
 * Does nothing for a group, the Saved chat, or when the newest of their messages and files that has an id
 * has been reported already. At most one receipt a second leaves for a friend, the later one replacing the
 * one that waits; while the friend is offline, or the send fails, it waits in the profile and leaves when
 * they connect.
 */
- (void)reportSeenInChat:(OCTChat *)chat;

/**
 * KHANDAQ (ideas 1): whether read receipts leave this device at all (the app's Settings > Privacy > Send
 * read receipts; YES until set). With NO, reportSeenInChat: does nothing and a receipt that waits for a
 * friend who was offline is dropped instead of leaving when they connect. Set it again for every new
 * manager: it is not stored in the profile.
 *
 * @param sends YES to send read receipts, NO never to send one.
 */
- (void)setSendsSeenReceipts:(BOOL)sends;

/**
 * KHANDAQ (wave 1, 30.11.2026): when this device learned that the friend had seen our own `message` of a 1:1 chat:
 * the moment the first read receipt that reached past it came (the footer of the menu of a message).
 *
 * nil for a message of the friend, of a group or of the Saved chat, one not seen yet, and one seen before this
 * device kept those moments: the chat shows it read without a time. Kept in the app's defaults per chat, the
 * newest 300 receipts of each; removing the chat forgets them.
 */
- (NSDate *)seenDateOfMessage:(OCTMessageAbstract *)message;

/**
 * KHANDAQ (wave 1, 30.11.2026): when the friend's device confirmed our own text `message` of a 1:1 chat. nil for a
 * text not delivered yet, a file, and a text delivered before this device kept those moments. Kept as the moments of
 * seenDateOfMessage:, the newest 300 of each chat.
 */
- (NSDate *)deliveredDateOfMessage:(OCTMessageAbstract *)message;

/**
 * Retry stale undelivered direct messages (watchdog tick, ~5s cadence).
 */
- (void)tickDeliveryWatchdog;

/**
 * KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1, MSG-03): the words of a text of ours to a person that never
 * left (its message id still -1, no receipt) changed where it waits, in one step with the queue that sends it: no send
 * of its old words may leave after it. completion (main queue): YES when it still waited there and changed, NO when it
 * had left meanwhile or is gone.
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): one whose old words were longer than one Tox message takes a new msgV3
 * hash with the new ones, unless it is the caption of an album.
 */
- (void)changeQueuedText:(OCTMessageAbstract *)message
                  toText:(NSString *)text
              completion:(void (^)(BOOL changed))completion;

/**
 * KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md section 3): the keys (64 hex) of the members of groups whose
 * messages this device hides, as the app keeps its list; asked on the main thread. The rows of such a member are kept
 * as they come; here their files wait for a tap, their offers to become a contact are not taken, their reactions to ours
 * tell of nothing, and the 190/03 set for their contact leaves their group out. nil hides nobody.
 */
@property (nonatomic, copy, nullable) NSArray<NSString *> *_Nonnull (^groupHiddenMemberKeys)(void);

/**
 * KHANDAQ (GRP-09): whether `memberPublicKeyHex` (any case) is on that list.
 */
- (BOOL)isGroupMemberHidden:(nullable NSString *)memberPublicKeyHex;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1, rule 4): `text`, longer than one Tox message, in the parts it goes as to a
 * friend who does not put chunks together: in order, each of at most one Tox message (kOCTFriendKeepaliveMessageBytes),
 * as the app cuts a text (AirComposeLimit). Asked on the main thread. nil cuts after the last whole character that fits.
 */
@property (nonatomic, copy, nullable) NSArray<NSString *> *_Nonnull (^partsOfLongText)(NSString *_Nonnull text);

/**
 * KHANDAQ (task 10, power P3): the retry of the app's delivery watchdog, which comes on a backoff and when our node
 * comes online, a push wakes the app or it comes to the front. It retries what tickDeliveryWatchdog retries, files
 * first, for the connected friends known to take msgV3 (OCTFriend.msgv3Capability) alone: their client keeps a text it
 * already has once, by its hash, where a client without msgV3 would show a text sent again twice. The others keep the
 * retries they had before: when they come online, and tickDeliveryWatchdog once a bootstrap has found the network.
 */
- (void)tickDeliveryWatchdogForMsgV3Friends;

@optional

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete on this device: the timers, the ends of messages, the default.
 * Nil before the manager is configured.
 */
@property (nonatomic, strong, readonly, nullable) OCTAutoDeleteBook *autoDeleteBook;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8): every message whose end came goes from this device now, as a delete for
 * this device goes (its transfer cancelled, its files, its row; kOCTAutoDeleteDidRemoveMessagesNotification tells the
 * app), and the sweep is planned for the next end. The app calls it at a start before any list shows, and when it comes
 * to the front. Main thread.
 */
- (void)sweepAutoDelete;

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): puts in a preview of a text of the person of
 * `friendPublicKey` that a push showed and the push extension kept (the app's PushRowStore): `pid` the push's id,
 * `eventKey` its h ("t:" and the msgV3 hash; nil for none), `body` what it said, `ts` when the text was written (Unix
 * seconds), `plaintextBytes` the length of its plaintext, `cameMs` when it came to the device. A row goes in as a text of
 * theirs goes in, unread, where the rule says so (OCTPushRows); the text that comes over Tox takes it. Returns what it
 * did, one of kOCTPushRowPut.... Main thread.
 */
- (NSString *)putPushRowFromFriendWithPublicKey:(NSString *)friendPublicKey
                                            pid:(NSString *)pid
                                       eventKey:(nullable NSString *)eventKey
                                           body:(NSString *)body
                                             ts:(int64_t)ts
                                 plaintextBytes:(NSUInteger)plaintextBytes
                                         cameMs:(int64_t)cameMs
    NS_SWIFT_NAME(putPushRow(friendPublicKey:pid:eventKey:body:ts:plaintextBytes:cameMs:));

/**
 * KHANDAQ (task 57): the rows from a push whose text will not come go (a later text of their person came over Tox
 * kOCTPushRowOrphanMs ago or longer), and the keys taken kOCTPushRowMarkMs ago are forgotten. Main thread.
 */
- (void)sweepPushRows;

@end
