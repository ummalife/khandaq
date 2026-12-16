// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTGroupContactExchange.h"
#import "OCTToxConstants.h"

@class OCTRealmManager;
@class OCTTox;

NS_ASSUME_NONNULL_BEGIN

/// How long an offer we sent waits for its answer: 30 days. An offer that waits for its member to be back in the group
/// is kept as long from when it was made (DESIGN-contact-ids.md §3).
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupContactOfferLifetime;

/// KHANDAQ (#48 packet copies): how many offers answered here are kept (-markOfferAnsweredFromMember:...), as many as the
/// desktop and Android keep: the oldest answer goes first.
FOUNDATION_EXPORT const NSUInteger kOCTGroupContactAnsweredOffersMax;

/// Sends the packet of `kind` with our own address and `nonceHex` to that member, lossless over the group's private
/// channel. NO when our address does not hold or toxcore refused the packet.
FOUNDATION_EXPORT BOOL OCTGroupContactSendPacket(OCTTox *tox,
                                                 OCTToxGroupNumber groupNumber,
                                                 uint32_t peerId,
                                                 OCTGroupContactPacketKind kind,
                                                 NSString *nonceHex);

/// The app's string for `key` with `argument` in place of its one %@, or `fallback` so filled when the app has none.
FOUNDATION_EXPORT NSString *OCTGroupContactLocalizedString(NSString *key, NSString *fallback, NSString *argument);

/// An offer we sent to a member: the member, their name in the group, the nonce and when it went. Or one that waits
/// (DESIGN-contact-ids.md §3, 29.11.2026): made while the member was not online in the group, it goes by itself the first
/// time they are, and nothing was sent until then.
@interface OCTGroupContactPendingOffer : NSObject

/// 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *groupChatIdHex;
/// The member's key in the group: 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;
@property (nonatomic, copy, readonly) NSString *memberName;
/// 16 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *nonceHex;
/// When it went; for an offer that waits, when it was made. Its 30 days count from it either way.
@property (nonatomic, assign, readonly) NSTimeInterval sentAt;
/// YES while it waits for the member to be back in the group: nothing has gone, and no answer can name its nonce.
@property (nonatomic, assign, readonly) BOOL waiting;
/// KHANDAQ (GRP-21, docs/DESIGN-group-member-proof.md section 7): an offer from our new key in the group to a member we
/// were linked with: it says nothing, and goes to that member although they are linked.
@property (nonatomic, assign, readonly) BOOL silent;
/// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): the contact whose join by our invitation made this
/// silent offer, 64 hex characters, upper case; empty for any other offer. It goes as an offer to a contact (63), and
/// goes with that contact and with its group.
@property (nonatomic, copy, readonly) NSString *invitedContactPublicKeyHex;
/// The packet the offer goes as: 63 for one made for an invited contact, 61 for any other.
@property (nonatomic, assign, readonly) OCTGroupContactPacketKind kind;

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
                                silent:(BOOL)silent
            invitedContactPublicKeyHex:(nullable NSString *)invitedContactPublicKeyHex NS_DESIGNATED_INITIALIZER;
- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
                                silent:(BOOL)silent;
- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting;
/// An offer that went.
- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt;
- (instancetype)init NS_UNAVAILABLE;

@end

/// An offer a member sent us, kept while its contact request waits in the list.
@interface OCTGroupContactIncomingOffer : NSObject

/// The member's own Tox address: 76 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *contactAddressHex;
/// The key of that address, 64 hex characters, upper case: the key of the request.
@property (nonatomic, copy, readonly) NSString *contactPublicKeyHex;
@property (nonatomic, copy, readonly) NSString *nonceHex;
@property (nonatomic, copy, readonly) NSString *groupChatIdHex;
@property (nonatomic, copy, readonly) NSString *groupName;
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;
@property (nonatomic, copy, readonly) NSString *memberName;
@property (nonatomic, assign, readonly) NSTimeInterval receivedAt;

- (instancetype)initWithContactAddressHex:(NSString *)contactAddressHex
                                 nonceHex:(NSString *)nonceHex
                           groupChatIdHex:(NSString *)groupChatIdHex
                                groupName:(NSString *)groupName
                       memberPublicKeyHex:(NSString *)memberPublicKeyHex
                               memberName:(NSString *)memberName
                               receivedAt:(NSTimeInterval)receivedAt NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// What the request list says about it.
- (OCTGroupContactOffer *)offer;

@end

/// The contact behind a member, once the two of them exchanged their IDs.
@interface OCTGroupContactLink : NSObject

/// 64 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *contactPublicKeyHex;
/// The whole ID, 76 hex characters, upper case; nil when only the key came (their contact request came before
/// their accept, and the accept never did).
@property (nonatomic, copy, readonly, nullable) NSString *contactAddressHex;

- (instancetype)initWithContactPublicKeyHex:(NSString *)contactPublicKeyHex
                          contactAddressHex:(nullable NSString *)contactAddressHex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): a member of a group tied to a contact by the exchange: a
 * claim until that contact confirmed over their own friend connection that the member's key is theirs, a link after.
 */
@interface OCTGroupContactClaim : NSObject

/// 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *groupChatIdHex;
/// The member's key in the group: 64 hex characters, lower case.
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;
/// 64 hex characters, upper case.
@property (nonatomic, copy, readonly) NSString *contactPublicKeyHex;
/// The whole ID the packet named, 76 hex characters, upper case; nil when only the key is known.
@property (nonatomic, copy, readonly, nullable) NSString *contactAddressHex;
@property (nonatomic, copy, readonly) NSString *memberName;
/// The nonce of the offer the claim came with, 16 hex characters, lower case; empty for none.
@property (nonatomic, copy, readonly) NSString *nonceHex;
/// The accept of the member's offer waits for the proof, then for the member to be online in the group.
@property (nonatomic, assign, readonly) BOOL acceptWaits;
/// The exchange made the contact: a request with our nonce, or Accept on a request card from a group.
@property (nonatomic, assign, readonly) BOOL madeByExchange;
/// When it was made; 0 for a member kept before the proof, which waits for its answer for good.
@property (nonatomic, assign, readonly) NSTimeInterval since;
/// The contact confirmed it: a link.
@property (nonatomic, assign, readonly) BOOL confirmed;
/// Our own key in the group when the proof came, 64 hex characters, upper case; empty for none.
@property (nonatomic, copy, readonly) NSString *selfKeyHex;

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                   contactPublicKeyHex:(NSString *)contactPublicKeyHex
                     contactAddressHex:(nullable NSString *)contactAddressHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                           acceptWaits:(BOOL)acceptWaits
                        madeByExchange:(BOOL)madeByExchange
                                 since:(NSTimeInterval)since
                             confirmed:(BOOL)confirmed
                            selfKeyHex:(NSString *)selfKeyHex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): what the member-to-contact exchange keeps on disk,
 * in the profile's key/value table (OCTNgcKeyValue): the offers we sent (one per member of a group, a new one
 * replacing the old, for 30 days), the offers we received (one per contact key, while the request waits), the
 * contact behind each member once known, and the name a contact had in the group, which names them until their own
 * name comes and when it is the default one.
 */
@interface OCTGroupContactStore : NSObject

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

#pragma mark - Offers we sent

// An offer is answered twice, by the accept over the group and by the contact request with its nonce, and the two can
// come together. Reading an offer and dropping it is one step under one lock (every store of the process shares it):
// the answer that takes the offer adds the contact, the other finds it gone and adds nothing.

- (void)savePendingOffer:(OCTGroupContactPendingOffer *)offer;
/// Takes the offer to that member of that group when its nonce is `nonceHex`: their answer, there, to that very offer.
/// Nil, and the offer left waiting, for another nonce or an offer that has not gone yet; nil when there is none, or it is
/// 30 days old (it is dropped).
- (nullable OCTGroupContactPendingOffer *)takePendingOfferToMember:(NSString *)memberPublicKeyHex
                                                           inGroup:(NSString *)groupChatIdHex
                                                          nonceHex:(NSString *)nonceHex
                                                                at:(NSTimeInterval)now;
/// Takes the offer with that nonce in any group: nil when there is none still alive, the offer has not gone yet, or
/// another answer took it. Never an offer to a contact (GRP-23): it asked nobody to become one, so a request with its
/// nonce is an ordinary request.
- (nullable OCTGroupContactPendingOffer *)takePendingOfferWithNonceHex:(NSString *)nonceHex at:(NSTimeInterval)now;
- (void)removePendingOfferToMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;

/// The offer to that member of that group, sent or waiting, left where it is; nil when there is none or it is 30 days
/// old (it is dropped).
- (nullable OCTGroupContactPendingOffer *)pendingOfferToMember:(NSString *)memberPublicKeyHex
                                                       inGroup:(NSString *)groupChatIdHex
                                                            at:(NSTimeInterval)now;
/// Every offer of that group still alive, sent or waiting; the ones 30 days old are dropped.
- (NSArray<OCTGroupContactPendingOffer *> *)pendingOffersInGroup:(NSString *)groupChatIdHex at:(NSTimeInterval)now;
/// The waiting offer to that member, with that nonce, is now one that went at `sentAt`. NO when it is not there any more
/// (a new offer replaced it, or it went already).
- (BOOL)markWaitingOfferSentToMember:(NSString *)memberPublicKeyHex
                             inGroup:(NSString *)groupChatIdHex
                            nonceHex:(NSString *)nonceHex
                              sentAt:(NSTimeInterval)sentAt;
/// Leaving a group drops the offers that wait there: they have not gone and never will.
- (void)removeWaitingOffersInGroup:(NSString *)groupChatIdHex;

#pragma mark - Our invitations of contacts (GRP-23)

// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): when toxcore took our invitation of a contact to a
// group, kept for this device alone (kqgcinv|<group>|<contact>), one per pair, a newer one in place of the one before.
// The first packet 162 of why 01 of that contact for that group takes it, and may make an offer to a contact (63) to
// their key there.

/// Keeps `now` as when toxcore took our invitation of that contact to that group; the records 30 days old or more go.
- (void)noteInvitationOfContact:(NSString *)contactPublicKeyHex
                        toGroup:(NSString *)groupChatIdHex
                             at:(NSTimeInterval)now;
/// Whether we keep a record of our invitation of that contact to that group, and when toxcore took it.
- (BOOL)invitationOfContact:(NSString *)contactPublicKeyHex
                    toGroup:(NSString *)groupChatIdHex
                  invitedAt:(nullable NSTimeInterval *)invitedAt;
- (void)removeInvitationOfContact:(NSString *)contactPublicKeyHex toGroup:(NSString *)groupChatIdHex;
/// We left the group or deleted it: our records of invitations to it go, and our offers to a contact there, waiting or
/// gone.
- (void)forgetInvitationsInGroup:(NSString *)groupChatIdHex;
/// The contact was removed or blocked: our records of their invitations go, and our offers to a contact made for them,
/// waiting or gone.
- (void)forgetInvitationsOfContact:(NSString *)contactPublicKeyHex;

#pragma mark - Offers we received

- (void)saveIncomingOffer:(OCTGroupContactIncomingOffer *)offer;
- (nullable OCTGroupContactIncomingOffer *)incomingOfferFromContact:(NSString *)contactPublicKeyHex;
- (void)removeIncomingOfferFromContact:(NSString *)contactPublicKeyHex;

#pragma mark - Offers we answered

// KHANDAQ (#48 packet copies): toxcore may hand an offer over again later, also after a restart. An offer a member sent
// us that was declined or accepted here, or answered at once because they were a contact already, is kept by group,
// member and nonce, so that its copy asks nothing again, also once the contact is removed. Only the
// kOCTGroupContactAnsweredOffersMax answered last are kept.

/// The offer of that member of that group with that nonce is answered (`now` orders the answers).
- (void)markOfferAnsweredFromMember:(NSString *)memberPublicKeyHex
                            inGroup:(NSString *)groupChatIdHex
                           nonceHex:(NSString *)nonceHex
                                 at:(NSTimeInterval)now;
- (BOOL)isOfferAnsweredFromMember:(NSString *)memberPublicKeyHex
                          inGroup:(NSString *)groupChatIdHex
                         nonceHex:(NSString *)nonceHex;
/// The offer that contact sent us, which waits as a request, is answered: kept as answered and dropped.
- (void)answerIncomingOfferFromContact:(NSString *)contactPublicKeyHex at:(NSTimeInterval)now;

#pragma mark - Members known as contacts

// KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): only a link is a member known as a contact, one its contact
// confirmed. A member a client of before kept, with no mark of the proof, is a claim; a new claim has a row of its own
// (kqgcclaim), which a client of before never reads, so it never shows one as a link.

/// Keeps a link: a member its contact confirmed (confirmClaim:selfKeyHex: makes one of a claim).
- (void)saveLink:(OCTGroupContactLink *)link forMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// The link of that member, which its contact confirmed; nil for none, and for a claim.
- (nullable OCTGroupContactLink *)linkForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// KHANDAQ (inbox #81): the contact behind each member of that group known as one, in one read of its links: the
/// member's key (64 hex, lower case) to the contact's (64 hex, upper case), whether that contact is still yours or not.
- (NSDictionary<NSString *, NSString *> *)contactKeysByMemberInGroup:(NSString *)groupChatIdHex;
/// KHANDAQ (inbox #81): the members known as that contact, in one read of the links of every group: the group's chat
/// id to the keys of those members there, all 64 hex, lower case.
- (NSDictionary<NSString *, NSArray<NSString *> *> *)membersByGroupForContact:(NSString *)contactPublicKeyHex;

#pragma mark - Claims and their proof

/// The claim or the link of that member; nil for none.
- (nullable OCTGroupContactClaim *)recordForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// Keeps a claim, in place of one of that member: NO, and nothing kept, when its contact denied it less than a day before
/// `now`, or the member is linked to that contact already.
- (BOOL)saveClaim:(OCTGroupContactClaim *)claim at:(NSTimeInterval)now;
/// The claims of a contact that are no links yet: new ones and members kept before the proof.
- (NSArray<OCTGroupContactClaim *> *)claimsOfContact:(NSString *)contactPublicKeyHex;
/// The links of a group (GRP-21, and the accepts that wait).
- (NSArray<OCTGroupContactClaim *> *)linksInGroup:(NSString *)groupChatIdHex;
/// The contact said yes: the claim is a link, with our own key in the group now.
- (void)confirmClaim:(OCTGroupContactClaim *)claim selfKeyHex:(nullable NSString *)selfKeyHex;
/// Drops the claim of that member, and a member kept before the proof; never a link.
- (void)dropClaimForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// Whether the accept of a link still waits to go.
- (void)setAcceptWaits:(BOOL)acceptWaits forMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// GRP-21: our own key in the group kept with a link.
- (void)setSelfKeyHex:(NSString *)selfKeyHex forLinkOfMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// The whole ID of a link, from a packet of its member, who proved to be its contact: it replaces the one kept.
- (void)setAddressHex:(NSString *)addressHex forLinkOfMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex;
/// Their request came first: the ID of their accept fills the claim or the link of that member and contact without
/// one. YES when it filled a link, whose ID is then the contact's own.
- (BOOL)fillAddressHex:(NSString *)addressHex
             ofContact:(NSString *)contactPublicKeyHex
             forMember:(NSString *)memberPublicKeyHex
               inGroup:(NSString *)groupChatIdHex
                filled:(nullable BOOL *)filled;
/// The claims made 30 days or more before `now` go (those kept before the proof wait for their answer); the accepts of
/// links that waited as long stop waiting.
- (void)pruneClaimsAt:(NSTimeInterval)now;
/// A contact removed takes their claims along; a link stays, shown only while the key is a contact.
- (void)removeClaimsOfContact:(NSString *)contactPublicKeyHex;
/// A group left takes its claims along.
- (void)removeClaimsInGroup:(NSString *)groupChatIdHex;
/// The contact said no about the member: the quiet day starts at `now`.
- (void)noteDenialOfMember:(NSString *)memberPublicKeyHex
                   inGroup:(NSString *)groupChatIdHex
                 byContact:(NSString *)contactPublicKeyHex
                        at:(NSTimeInterval)now;
/// How long before `now` the contact said no about the member; negative for never.
- (NSTimeInterval)deniedAgoOfMember:(NSString *)memberPublicKeyHex
                            inGroup:(NSString *)groupChatIdHex
                          byContact:(NSString *)contactPublicKeyHex
                                 at:(NSTimeInterval)now;

/// The name a contact had in the group they were added from.
- (void)saveMemberName:(NSString *)memberName forContact:(NSString *)contactPublicKeyHex;
- (nullable NSString *)memberNameForContact:(NSString *)contactPublicKeyHex;

@end

NS_ASSUME_NONNULL_END
