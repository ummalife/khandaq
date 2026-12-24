// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

NS_ASSUME_NONNULL_BEGIN

/// A word waits for toxcore to give its group's founder this long at most (rule 51): 10 minutes.
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupFounderWordWaitSeconds;
/// A nonce that a change of role asked waits with already is drawn again, this many times at most.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFounderWordNonceDraws;

/// What a change of role asked of the founder came to (rule 52).
typedef NS_ENUM(NSInteger, OCTGroupFounderWordOutcome) {
    /// Today's toast of a change of role, without its Undo.
    OCTGroupFounderWordOutcomeDone = 0,
    /// "%1 is not in the group now".
    OCTGroupFounderWordOutcomeNotHere = 1,
    /// The failure of a change of role of today: any other refusal, no word that stands, or toxcore took nothing.
    OCTGroupFounderWordOutcomeFailed = 2,
    /// "The founder did not answer": no why 08 in 10 s.
    OCTGroupFounderWordOutcomeNoAnswer = 3,
};

/**
 * What OCTGroupFounderWord needs of the app: toxcore's friends and groups, a nonce, the clock's waits and the main
 * thread. Called on the main thread. Keys and chat ids are 64 hex digits.
 */
@protocol OCTGroupFounderWordPlatform <NSObject>

/// The key of the friend of that number; nil for a number that is no friend.
- (nullable NSString *)founderWordKeyOfFriend:(OCTToxFriendNumber)friendNumber NS_SWIFT_NAME(founderWordKey(friend:));
/// The number of the contact of that key; -1 for a key that is no contact.
- (int64_t)founderWordFriendOfKey:(NSString *)contactKey NS_SWIFT_NAME(founderWordFriend(key:));
/// A friend lossless packet: whether toxcore took it.
- (BOOL)founderWordSend:(NSData *)packet toFriend:(OCTToxFriendNumber)friendNumber NS_SWIFT_NAME(founderWordSend(_:friend:));
/// The group's number in toxcore now; -1 when toxcore does not hold it.
- (int64_t)founderWordGroupNumberOfChatId:(NSString *)chatId NS_SWIFT_NAME(founderWordGroupNumber(chatId:));
/// The key of the peer that toxcore gives as the group's founder; nil while it gives none, or more than one.
- (nullable NSString *)founderWordFounderKeyOfGroup:(uint32_t)groupNumber NS_SWIFT_NAME(founderWordFounderKey(group:));
/// A nonce of 32 bits for a change of role.
- (uint32_t)founderWordNonce NS_SWIFT_NAME(founderWordNonce());
/// Runs `block` on the main thread `seconds` later; what it returns cancels it.
- (dispatch_block_t)founderWordAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block NS_SWIFT_NAME(founderWordAfter(_:run:));
/// Runs `block` on the main thread once what runs there now is done: where an answer is told.
- (void)founderWordOnMain:(dispatch_block_t)block NS_SWIFT_NAME(founderWordOnMain(_:));

@end

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on an admin's device. A contact F says
 * "you are my admin in G" (packet 162, why 06); the word is asked about by member proof, of the key that toxcore gives
 * as the founder of G, and stands on F's yes within 10 s; a no, no answer, the word taken back and F going offline take
 * it away (rules 50 and 51). A word that comes while toxcore gives no founder of G waits for one, one for G and for 10
 * minutes at most, and is checked again from the start once toxcore gives it. While the word stands, a change of role
 * goes to F as a why 07 with a nonce, and F's why 08 says what came of it, or 10 s say that the founder did not answer
 * (rule 52). A group left or deleted takes its word away; a new session is a new groups submanager, whose word holds
 * nothing. The same as Android's GroupFounderWord.java.
 *
 * The main thread alone, as toxcore's callbacks of objcTox: the screens read whether a word stands there too. Logs say
 * what happened, never a key, a group's id or a name (rule 77).
 */
@interface OCTGroupFounderWord : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupFounderWordPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupFounderWordPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// A friend's packet 162: YES when it is the founder's (why 06, 07 or 08), whatever comes of it; what rule 58 drops
/// changes nothing.
- (BOOL)packet:(nullable NSData *)data friendNumber:(OCTToxFriendNumber)friendNumber NS_SWIFT_NAME(packet(_:friendNumber:));
/// Member proof's answer of a contact, why 04 or 05: a yes makes the word it was asked for stand, a no drops it (rule
/// 51).
- (void)answeredContact:(nullable NSString *)contactKey subject:(nullable NSData *)subject yes:(BOOL)yes
    NS_SWIFT_NAME(answered(contact:subject:yes:));
/// The contact went offline: its words go, waiting, asked about or standing (rule 51).
- (void)contactWent:(nullable NSString *)contactKey NS_SWIFT_NAME(contactWent(_:));
/// toxcore's join of a peer of the group, or our own: a word that waits for its founder is checked again from the
/// start.
- (void)peerCameGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(peerCame(groupNumber:));
/// The group is left or deleted here: its words go (rule 51).
- (void)groupGoneChatId:(nullable NSString *)chatId NS_SWIFT_NAME(groupGone(chatId:));
/// Whether the founder's word stands for the group: its items are offered (rule 52).
- (BOOL)standsForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(stands(chatId:));
/// Rule 52: asks the founder's contact to give the member (their key in the group) the role, toxcore's number
/// (OCTToxGroupRoleModerator or OCTToxGroupRoleUser). The answer is told once, by the platform's main thread: what the
/// founder's why 08 says, or that it did not answer within 10 s. Without a word that stands, or when toxcore does not
/// take the packet, it fails at once.
- (void)askChatId:(nullable NSString *)chatId
           member:(nullable NSString *)memberKey
             role:(NSInteger)role
           answer:(void (^)(OCTGroupFounderWordOutcome outcome))answer NS_SWIFT_NAME(ask(chatId:member:role:answer:));

@end

NS_ASSUME_NONNULL_END
