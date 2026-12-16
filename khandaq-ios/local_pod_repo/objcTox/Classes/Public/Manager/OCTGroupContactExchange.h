// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member of a group becomes a contact only by the
 * two of them exchanging their Tox addresses. toxcore makes a key pair for every group it creates or joins, so the
 * key a group shows for a member is theirs in that group only: it is not the key of their Khandaq ID and no nospam
 * and checksum complete it.
 *
 * The exchange travels in lossless group custom private packets, the same bytes on every client: the magic
 * 66 77 88 11 34 35, the version 01, the kind (61 offer, 62 accept, 63 offer to a contact), the sender's own address
 * (key 32, nospam 4, checksum 2) and the nonce of the offer (8, repeated by the accept), 54 bytes in all.
 */
typedef NS_ENUM(uint8_t, OCTGroupContactPacketKind) {
    OCTGroupContactPacketKindOffer = 0x61,
    OCTGroupContactPacketKindAccept = 0x62,
    /// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): the silent offer of an inviter to a contact who
    /// joined the group by their invitation: an offer of a contact where the ID in it is one, dropped silently
    /// elsewhere. 63 under version 02 is the voice note of the history for new members (OCTNewMemberHistory), read by
    /// its version.
    OCTGroupContactPacketKindOfferToContact = 0x63,
};

/// What came of "Add to contacts" on a member.
typedef NS_ENUM(NSInteger, OCTGroupContactOfferResult) {
    /// The offer went: the member is a contact once they accept it.
    OCTGroupContactOfferResultSent = 0,
    /// The member is not online in the group now, or the group is not connected: nothing went, and the offer waits for
    /// them to be back there (DESIGN-contact-ids.md §3, 29.11.2026).
    OCTGroupContactOfferResultMemberOffline = 1,
    /// The member is one of your contacts already.
    OCTGroupContactOfferResultAlreadyContact = 2,
    /// toxcore refused the packet, or our own address could not be read.
    OCTGroupContactOfferResultFailed = 3,
};

/// 54: every packet of the exchange has exactly this length.
FOUNDATION_EXPORT const NSUInteger kOCTGroupContactPacketLength;

/// How the contact request of a member who accepted starts: `[KQ|c|`, the nonce of the offer in 16 lower-case hex
/// characters, `]` and a line break.
FOUNDATION_EXPORT NSString *const kOCTGroupContactRequestMarkerPrefix;

/**
 * Posted when a member we offered became a contact on this side, from their accept or from their contact request.
 * userInfo: kOCTGroupContactAddedNameKey, their name in the group, and kOCTGroupContactAddedPublicKeyKey, the key of
 * the contact (64 hex, upper case).
 */
FOUNDATION_EXPORT NSNotificationName const kOCTGroupContactAddedNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupContactAddedNameKey;
FOUNDATION_EXPORT NSString *const kOCTGroupContactAddedPublicKeyKey;

/// A packet of the exchange that held: its length, its header and the checksum of its address.
@interface OCTGroupContactPacket : NSObject

@property (nonatomic, assign, readonly) OCTGroupContactPacketKind kind;
/// The sender's own Tox address: 76 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *addressHex;
/// The key of that address, its first 64 characters: the key of the contact.
@property (nonatomic, copy, readonly) NSString *publicKeyHex;
/// The nonce of the offer: 16 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *nonceHex;

- (instancetype)initWithKind:(OCTGroupContactPacketKind)kind
                  addressHex:(NSString *)addressHex
                    nonceHex:(NSString *)nonceHex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// The group a contact request came through, when a member asked in a group rather than with an ID.
@interface OCTGroupContactOffer : NSObject

/// The member's name in the group when they asked.
@property (nonatomic, copy, readonly) NSString *memberName;
@property (nonatomic, copy, readonly) NSString *groupName;
/// The group's chat id: 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *groupChatIdHex;
/// The member's key in that group: 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;

- (instancetype)initWithMemberName:(NSString *)memberName
                         groupName:(NSString *)groupName
                    groupChatIdHex:(NSString *)groupChatIdHex
                memberPublicKeyHex:(NSString *)memberPublicKeyHex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// The bytes and the words of the exchange, without toxcore and without storage.
@interface OCTGroupContactExchange : NSObject

/// The packet of `kind` carrying `addressHex` (76 hex) and `nonceHex` (16 hex); nil when the address is not 76 hex
/// characters whose checksum holds, or the nonce is not 16 hex characters.
+ (nullable NSData *)packetWithKind:(OCTGroupContactPacketKind)kind
                         addressHex:(NSString *)addressHex
                           nonceHex:(NSString *)nonceHex;

/// YES for any packet with the header of the exchange (magic, version 01, 61, 62 or 63), whatever its length: the
/// dispatcher hands it to the exchange alone, which drops the ones that do not hold.
+ (BOOL)isContactPacket:(NSData *)data;

/// The packet, or nil when its length is not 54, its header is not the exchange's, or the checksum of its address
/// does not hold.
+ (nullable OCTGroupContactPacket *)parsePacket:(NSData *)data;

/// YES for 76 hex characters, in either case, whose last two bytes are the checksum of the first 36.
+ (BOOL)isValidAddressHex:(NSString *)addressHex;

/// Eight random bytes in 16 lower-case hex characters.
+ (NSString *)randomNonceHex;

/// The message of the contact request that accepts an offer: the marker with the nonce of the offer, a line break,
/// then `text`.
+ (NSString *)requestMessageWithNonceHex:(NSString *)nonceHex text:(NSString *)text;

/// The nonce (16 hex, lower case) of a request message that starts with the marker, else nil.
+ (nullable NSString *)nonceHexInRequestMessage:(nullable NSString *)message;

/// A request message as a person reads it: without its first line when that line is a marker.
+ (nullable NSString *)requestMessageWithoutMarker:(nullable NSString *)message;

@end

/// KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): why a member says which member they are.
typedef NS_ENUM(uint8_t, OCTGroupInviteMemberReason) {
    /// They joined the group by the invitation of the contact they tell.
    OCTGroupInviteMemberReasonJoined = 0x01,
    /// They were in the group already when that contact's invitation came, and dropped it.
    OCTGroupInviteMemberReasonAlreadyMember = 0x02,
};

/// 162: the friend custom lossless packet id.
FOUNDATION_EXPORT const uint8_t kOCTGroupInviteMemberPacketId;
/// 69: every packet 162 has exactly this length.
FOUNDATION_EXPORT const NSUInteger kOCTGroupInviteMemberPacketLength;

/**
 * KHANDAQ (29.11.2026, inbox #70): posted when a contact told us in a packet 162 that held (its length, header and reason;
 * a group we are in; a key that is not ours there) which member of that group they are. userInfo:
 * kOCTGroupInviteMemberReasonKey (an NSNumber of OCTGroupInviteMemberReason), kOCTGroupInviteMemberGroupChatIdKey (the
 * group's chat id), kOCTGroupInviteMemberPublicKeyKey (their key in the group) and
 * kOCTGroupInviteMemberContactPublicKeyKey (the contact's key), each 64 hex characters in upper case.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTGroupInviteMemberNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupInviteMemberReasonKey;
FOUNDATION_EXPORT NSString *const kOCTGroupInviteMemberGroupChatIdKey;
FOUNDATION_EXPORT NSString *const kOCTGroupInviteMemberPublicKeyKey;
FOUNDATION_EXPORT NSString *const kOCTGroupInviteMemberContactPublicKeyKey;

/**
 * KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): a member of a group tells the contact whose
 * invitation to it they took, or dropped being in the group already, their own key there. toxcore makes a new key pair
 * for every group it creates or joins, so nothing else says which member a contact is, and an invitation tells its
 * sender nothing back. A friend custom lossless packet in the shape of 161 and of 186 to 191, the same bytes on every
 * client:
 *
 *   [0] 162   [1] 'K'   [2] 'Q'   [3] version 1   [4] why   [5..36] the group's chat id   [37..68] the sender's key in it
 *
 * A client older than this drops it: its lossless callback has no branch for it.
 */
@interface OCTGroupInviteMemberPacket : NSObject

@property (nonatomic, assign, readonly) OCTGroupInviteMemberReason reason;
/// 64 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *groupChatIdHex;
/// The sender's key in that group: 64 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;

- (instancetype)init NS_UNAVAILABLE;

/// The packet of `reason` with the group's chat id and our own key in it, 64 hex characters each in either case; nil for
/// a reason the contract does not know and for anything that is not 32 bytes of hex.
+ (nullable NSData *)packetWithReason:(OCTGroupInviteMemberReason)reason
                       groupChatIdHex:(NSString *)groupChatIdHex
                   memberPublicKeyHex:(NSString *)memberPublicKeyHex
    NS_SWIFT_NAME(packet(reason:groupChatIdHex:memberPublicKeyHex:));

/**
 * The first three checks of the receipt, in the contract's order: nil for a length other than 69; for another id, magic
 * or version (a later version comes with its own rules, and one not known here is dropped); for a reason other than 01
 * and 02. The other two need the groups we are in, which the groups submanager knows: the group is one of them, and the
 * key is not our own there.
 */
+ (nullable instancetype)parseBytes:(const uint8_t *)bytes length:(size_t)length NS_SWIFT_NAME(parse(bytes:length:));

@end

/**
 * KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): a member of a group is shown as a contact only once that
 * contact confirms, over their own friend connection, that the member's key in the group is theirs. The ID in an offer
 * or an accept of the exchange is only what its sender says it is: it makes a claim, and the contact's yes makes the
 * claim a link. The question and its answers are three more kinds of packet 162, 37 bytes, the same on every client:
 *
 *   [0] 162   [1] 'K'   [2] 'Q'   [3] version 1   [4] why: 03 question, 04 yes, 05 no   [5..36] the subject
 *
 * The subject is SHA-256 over "KQ member proof 1", the chat id of the group and the member's key in it, so a contact
 * who is not that member learns nothing of the group. A client answers only about itself.
 */
typedef NS_ENUM(uint8_t, OCTGroupMemberProofWhy) {
    OCTGroupMemberProofWhyQuestion = 0x03,
    OCTGroupMemberProofWhyYes = 0x04,
    OCTGroupMemberProofWhyNo = 0x05,
};

/// 37: every question and answer has exactly this length.
FOUNDATION_EXPORT const NSUInteger kOCTGroupMemberProofPacketLength;
/// A claim waits this long for the answer of its contact, with an accept of it that waits: 30 days.
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupMemberProofClaimLifetime;
/// A claim a contact denied makes no new question about the same member for a day.
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupMemberProofQuietInterval;
/// At most kOCTGroupMemberProofAnswerLimit answers to one contact in any kOCTGroupMemberProofAnswerWindow.
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupMemberProofAnswerWindow;
FOUNDATION_EXPORT const NSUInteger kOCTGroupMemberProofAnswerLimit;
/// KHANDAQ (GRP-23, section 13): our record of an invitation of a contact to a group starts the offer to a contact
/// while it is younger than this: 30 days.
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupMemberProofInvitationLifetime;

/// One event of the exchange (section 3 of the contract).
typedef NS_ENUM(NSInteger, OCTGroupMemberProofEvent) {
    /// An offer of a member.
    OCTGroupMemberProofEventOffer = 0,
    /// Accept on the request card of a member's offer.
    OCTGroupMemberProofEventCardAccept = 1,
    /// An accept of a member.
    OCTGroupMemberProofEventAccept = 2,
    /// A contact request with the marker of an offer.
    OCTGroupMemberProofEventRequest = 3,
};

/// What an event makes the client do (section 3).
typedef NS_OPTIONS(NSUInteger, OCTGroupMemberProofClaimActions) {
    OCTGroupMemberProofClaimActionCard = 1 << 0,
    OCTGroupMemberProofClaimActionPlainRequest = 1 << 1,
    OCTGroupMemberProofClaimActionAcceptNow = 1 << 2,
    OCTGroupMemberProofClaimActionRequest = 1 << 3,
    OCTGroupMemberProofClaimActionAddContact = 1 << 4,
    OCTGroupMemberProofClaimActionTakeOffer = 1 << 5,
    OCTGroupMemberProofClaimActionClaim = 1 << 6,
    OCTGroupMemberProofClaimActionAcceptWaits = 1 << 7,
    OCTGroupMemberProofClaimActionMadeByExchange = 1 << 8,
    OCTGroupMemberProofClaimActionAsk = 1 << 9,
    OCTGroupMemberProofClaimActionKeepId = 1 << 10,
    OCTGroupMemberProofClaimActionFillId = 1 << 11,
};

/// What the answer of a contact to the question about a claim makes the client do (section 4).
typedef NS_OPTIONS(NSUInteger, OCTGroupMemberProofAnswerActions) {
    OCTGroupMemberProofAnswerActionLink = 1 << 0,
    OCTGroupMemberProofAnswerActionKeepId = 1 << 1,
    OCTGroupMemberProofAnswerActionAcceptNow = 1 << 2,
    OCTGroupMemberProofAnswerActionAcceptStillWaits = 1 << 3,
    OCTGroupMemberProofAnswerActionDrop = 1 << 4,
    OCTGroupMemberProofAnswerActionRemoveContact = 1 << 5,
    OCTGroupMemberProofAnswerActionQuiet = 1 << 6,
};

/// A question or an answer that held.
@interface OCTGroupMemberProofPacket : NSObject

@property (nonatomic, assign, readonly) OCTGroupMemberProofWhy why;
/// 32 bytes.
@property (nonatomic, copy, readonly) NSData *subject;

- (instancetype)initWithWhy:(OCTGroupMemberProofWhy)why subject:(NSData *)subject NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// The rules of the proof, without toxcore and without storage (the vectors of tools/group-contacts).
@interface OCTGroupMemberProof : NSObject

/// The subject of a question about the member with that key in that group, 64 hex characters each in either case; nil
/// for anything that is not 32 bytes of hex.
+ (nullable NSData *)subjectWithChatIdHex:(NSString *)chatIdHex memberPublicKeyHex:(NSString *)memberPublicKeyHex
    NS_SWIFT_NAME(subject(chatIdHex:memberPublicKeyHex:));

/// The packet of `why` with the subject; nil for a subject not of 32 bytes.
+ (nullable NSData *)packetWithWhy:(OCTGroupMemberProofWhy)why subject:(NSData *)subject
    NS_SWIFT_NAME(packet(why:subject:));

/// The question or answer, or nil for a length other than 37, another id, magic or version, or why other than 03, 04
/// and 05: a packet 162 of why 01 or 02 is OCTGroupInviteMemberPacket's.
+ (nullable OCTGroupMemberProofPacket *)parseBytes:(const uint8_t *)bytes length:(size_t)length
    NS_SWIFT_NAME(parse(bytes:length:));

/// Section 5: yes when the subject is of a group held (chat id hex to our keys in it, hex) and a key of ours there.
+ (BOOL)answersYesToSubject:(NSData *)subject heldGroups:(NSDictionary<NSString *, NSArray<NSString *> *> *)heldGroups
    NS_SWIFT_NAME(answersYes(subject:heldGroups:));

/// Section 3. contact: the key named is a contact now; linked: the member is linked to that key already; offerMatches:
/// our pending offer to that member with that nonce; claimWithoutId: a claim or a link of that member and key has no ID.
+ (OCTGroupMemberProofClaimActions)actionsForEvent:(OCTGroupMemberProofEvent)event
                                           contact:(BOOL)contact
                                            linked:(BOOL)linked
                                      offerMatches:(BOOL)offerMatches
                                    claimWithoutId:(BOOL)claimWithoutId
    NS_SWIFT_NAME(actions(event:contact:linked:offerMatches:claimWithoutId:));

/// Section 4.
+ (OCTGroupMemberProofAnswerActions)actionsForAnswerYes:(BOOL)yes
                                            acceptWaits:(BOOL)acceptWaits
                                           memberOnline:(BOOL)memberOnline
                                         madeByExchange:(BOOL)madeByExchange
                                             otherLinks:(BOOL)otherLinks
                                                idKnown:(BOOL)idKnown
    NS_SWIFT_NAME(actions(answerYes:acceptWaits:memberOnline:madeByExchange:otherLinks:idKnown:));

/// Whether the question about a claim goes now: online, once a connection, while it is no link.
+ (BOOL)mayAskOnline:(BOOL)online askedThisConnection:(BOOL)askedThisConnection linked:(BOOL)linked
    NS_SWIFT_NAME(mayAsk(online:askedThisConnection:linked:));

/// Whether a new claim is kept: not within the quiet day of a no. `deniedAgo` in seconds, negative for never.
+ (BOOL)keptOnArrivalDeniedAgo:(NSTimeInterval)deniedAgo NS_SWIFT_NAME(keptOnArrival(deniedAgo:));

/// Sections 6 and 8: whether the member's own page says that the member was linked to one of our contacts and that the
/// link comes back once that contact confirms it, naming no contact: a record that is a claim kept before this
/// contract (made at 0), no link. A claim made since says nothing, an impostor's included (inbox #161).
+ (BOOL)keptLineExists:(BOOL)exists confirmed:(BOOL)confirmed since:(NSTimeInterval)since
    NS_SWIFT_NAME(keptLine(exists:confirmed:since:));

/// Section 7: whether a link makes a silent offer once our key in its group changed; `keptSelfKeyAfter` gets our key in
/// the group the link keeps afterwards (upper case, empty for none).
+ (BOOL)reofferLinked:(BOOL)linked
              contact:(BOOL)contact
          keptSelfKey:(NSString *)keptSelfKey
           selfKeyNow:(NSString *)selfKeyNow
     keptSelfKeyAfter:(NSString *_Nullable *_Nullable)keptSelfKeyAfter
    NS_SWIFT_NAME(reoffer(linked:contact:keptSelfKey:selfKeyNow:keptSelfKeyAfter:));

/// KHANDAQ (GRP-23, section 13): what an offer to a contact (63) makes its member do: the rows of section 3 for an
/// offer when the ID in it is a contact (linked: the member is linked to that contact already); nothing at all
/// otherwise, no card, no claim and nothing sent, so that a key a contact names falsely never shows a stranger our ID.
+ (OCTGroupMemberProofClaimActions)actionsForOfferToContact:(BOOL)contact linked:(BOOL)linked
    NS_SWIFT_NAME(actionsForOfferToContact(contact:linked:));

/// KHANDAQ (GRP-23, section 13): whether a contact's packet 162 of `why` makes our silent offer to a contact (63) to
/// their key in the group, and (`takesRecord`) whether it takes our record of their invitation to it: the first why 01
/// does, whatever follows. recorded: we keep one, made `invitedAgo` seconds before; linked: the member is linked
/// already, to anyone; offerWaits: an offer of ours to the member waits or went; blocked: the contact is blocked here;
/// hidden: the member is hidden in the group.
+ (BOOL)startsOfferToContactWithWhy:(uint8_t)why
                           recorded:(BOOL)recorded
                         invitedAgo:(NSTimeInterval)invitedAgo
                             linked:(BOOL)linked
                         offerWaits:(BOOL)offerWaits
                            blocked:(BOOL)blocked
                             hidden:(BOOL)hidden
                        takesRecord:(nullable BOOL *)takesRecord
    NS_SWIFT_NAME(startsOfferToContact(why:recorded:invitedAgo:linked:offerWaits:blocked:hidden:takesRecord:));

@end

/// At most kOCTGroupMemberProofAnswerLimit answers to one contact in any kOCTGroupMemberProofAnswerWindow (section 5).
@interface OCTGroupMemberProofAnswerGate : NSObject

/// Whether a question of the contact at `now` (seconds, a steady clock) is answered; one answered counts.
- (BOOL)admitContact:(NSString *)contactPublicKeyHex at:(NSTimeInterval)now NS_SWIFT_NAME(admit(contact:at:));

@end

NS_ASSUME_NONNULL_END
