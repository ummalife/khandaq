// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): the rules of a group's hidden member list, with nothing of toxcore, the
 * profile or the screens: the packet `02 6D` and what a receiver reads from it (rule 11), which state is newer (rule 6),
 * the time a setter writes (rule 7), what a state comes to and the line it adds to the log (rules 8, 9 and 26), what
 * goes to a peer that joins (rule 14), when a setter's changes go to the group (rules 13 and 15), and what a member's
 * screens show (rules 17 to 25). Every case of tools/groups/hidden_list_vectors.json runs against it
 * (GroupHiddenListVectorTests); OCTGroupHiddenLists does the rest. The same rules as Android's GroupHiddenListRules.java.
 *
 *     02 6D state  18 bytes  magic(6) 66 77 88 11 34 35 | 02 | 6D | flags u8 | setAt u64 | hidden u8
 *
 * Numbers are big-endian; setAt is unsigned (a value with the top bit set is in the future, not before 1970).
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupHiddenListPacketState;
FOUNDATION_EXPORT const NSUInteger kOCTGroupHiddenListStateLength;
FOUNDATION_EXPORT const uint8_t kOCTGroupHiddenListFlagChange;
FOUNDATION_EXPORT const uint64_t kOCTGroupHiddenListClockSlackSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupHiddenListJoinDelaySeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupHiddenListJoinJitterSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupHiddenListChangeSeconds;

/// The reasons a packet or a state is dropped, as the vectors name them.
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonNotThisPacket;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonLength;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonTime;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonHidden;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonRole;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonCommunity;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListReasonFuture;

/// The lines of rule 26, as the vectors name them: the list was hidden, or made visible.
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListLineHid;
FOUNDATION_EXPORT NSString *const kOCTGroupHiddenListLineShowed;

/// What a change of the list made on this device came to (OCTSubmanagerGroups), as Android's GroupHiddenList.Result.
typedef NS_ENUM(NSInteger, OCTGroupHiddenListResult) {
    OCTGroupHiddenListResultDone = 0,
    /// Not a founder or moderator of the group now, or Khandaq Community (rules 1 and 3).
    OCTGroupHiddenListResultNotAllowed = 1,
    /// The group is not connected on this device (rule 2).
    OCTGroupHiddenListResultNotConnected = 2,
    /// The profile did not keep it.
    OCTGroupHiddenListResultFailed = 3,
};

/// A group's state of its list (rule 5): setAt is unsigned.
@interface OCTGroupHiddenListState : NSObject <NSCopying>

@property (nonatomic, assign, readonly) uint64_t setAt;
@property (nonatomic, assign, readonly) BOOL hidden;

- (instancetype)initWithSetAt:(uint64_t)setAt hidden:(BOOL)hidden NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// A packet as a receiver reads it: the state and its bit "a change", or the reason it is dropped.
@interface OCTGroupHiddenListStateRead : NSObject

@property (nonatomic, strong, readonly, nullable) OCTGroupHiddenListState *state;
@property (nonatomic, assign, readonly) BOOL change;
@property (nonatomic, copy, readonly, nullable) NSString *reason;

@end

/// What a member holds after a state packet (rules 8 and 9), and the line of rule 26 it adds.
@interface OCTGroupHiddenListStateOutcome : NSObject

/// newer, same, older or dropped, as the vectors name it.
@property (nonatomic, copy, readonly) NSString *outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, strong, readonly, nullable) OCTGroupHiddenListState *held;
/// kOCTGroupHiddenListLineHid, kOCTGroupHiddenListLineShowed, or nil for no line.
@property (nonatomic, copy, readonly, nullable) NSString *line;
/// The state is newer than the one held: it is kept.
@property (nonatomic, assign, readonly) BOOL taken;

@end

/**
 * The pace of a setter's changes to the group (rule 15): at most one in 30 s; a change made sooner waits for the end of
 * the 30 s, the last one alone. Times are in ms; one of these per group, kept in memory.
 */
@interface OCTGroupHiddenListChangePace : NSObject

/// A change made at `nowMs`: whether it goes at once; otherwise it waits until dueAtMs.
- (BOOL)changeAtMs:(int64_t)nowMs state:(OCTGroupHiddenListState *)state NS_SWIFT_NAME(change(atMs:state:));
/// When the waiting change goes, or -1 with none waiting.
- (int64_t)dueAtMs;
/// The waiting change, taken out, once its time came; nil otherwise. It goes at the end of the 30 s.
- (nullable OCTGroupHiddenListState *)takeDueAtMs:(int64_t)nowMs NS_SWIFT_NAME(takeDue(atMs:));
/// Nothing waits any more: the group went, or its setter is no longer one.
- (void)drop;

@end

/// A row of the list as MEMBERS.md gives it: its key, its role (an OCTToxGroupRole, -1 for none) and its part.
@interface OCTGroupHiddenListRow : NSObject

@property (nonatomic, copy, readonly) NSString *key;
@property (nonatomic, assign, readonly) NSInteger role;
@property (nonatomic, assign, readonly) BOOL old;

- (instancetype)initWithKey:(NSString *)key role:(NSInteger)role old:(BOOL)old NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// What the screens show of the members (sections 5 and 6), as the view cases of the vectors say it. Keys upper case.
@interface OCTGroupHiddenListView : NSObject

@property (nonatomic, assign, readonly) BOOL hidden;
@property (nonatomic, copy, readonly) NSArray<NSString *> *list;
@property (nonatomic, assign, readonly) BOOL oldHeading;
@property (nonatomic, assign, readonly) BOOL othersLine;
@property (nonatomic, copy, readonly) NSArray<NSString *> *mentions;
@property (nonatomic, copy, readonly) NSArray<NSString *> *contactsOffer;
@property (nonatomic, assign, readonly) BOOL peerLines;
/// The lines of another member's new role that are written: "moderator", "member", "observer".
@property (nonatomic, copy, readonly) NSArray<NSString *> *roleLines;
/// The lines about ourselves, written whatever the list.
@property (nonatomic, assign, readonly) BOOL ownLines;
/// The authors whose messages keep their name in the log: every one (rule 24).
@property (nonatomic, copy, readonly) NSArray<NSString *> *namedAuthors;
/// Whether the switch is offered; then whether it is on, and whether it can be used.
@property (nonatomic, assign, readonly) BOOL controlOffered;
@property (nonatomic, assign, readonly) BOOL controlOn;
@property (nonatomic, assign, readonly) BOOL controlEnabled;

@end

@interface OCTGroupHiddenList : NSObject

// ---- the packet (section 3) ----

+ (NSData *)statePacketWithFlags:(uint8_t)flags setAt:(uint64_t)setAt hidden:(uint8_t)hidden
    NS_SWIFT_NAME(statePacket(flags:setAt:hidden:));
+ (NSData *)statePacketWithChange:(BOOL)change state:(OCTGroupHiddenListState *)state
    NS_SWIFT_NAME(statePacket(change:state:));
/// Whether a group's custom packet is this contract's (`02 6D`), whatever its length past the head.
+ (BOOL)isHiddenListPacket:(nullable NSData *)data NS_SWIFT_NAME(isHiddenListPacket(_:));
+ (OCTGroupHiddenListStateRead *)readState:(NSData *)data NS_SWIFT_NAME(readState(_:));

// ---- the state (section 2) ----

/// Which state is newer (rule 6): the greater setAt, unsigned; at the same setAt, hidden over shown.
+ (NSComparisonResult)compareState:(OCTGroupHiddenListState *)a withState:(OCTGroupHiddenListState *)b
    NS_SWIFT_NAME(compare(_:_:));
/// `senderRole`: an OCTToxGroupRole as toxcore gives it now; -1 when toxcore cannot say. `now`: Unix seconds.
+ (OCTGroupHiddenListStateOutcome *)takeStateWithHeld:(nullable OCTGroupHiddenListState *)held
                                               packet:(NSData *)packet
                                           senderRole:(NSInteger)senderRole
                                            community:(BOOL)community
                                                  now:(uint64_t)now
    NS_SWIFT_NAME(takeState(held:packet:senderRole:community:now:));
/// The line of rule 26 for a state taken: only with bit 0, and only when it changes what is shown (no state held shows
/// the list); nil for none.
+ (nullable NSString *)lineOfChange:(BOOL)change
                             before:(nullable OCTGroupHiddenListState *)before
                              after:(OCTGroupHiddenListState *)after NS_SWIFT_NAME(line(change:before:after:));
/// The time a setter writes into a change (rule 7).
+ (uint64_t)setAtForHeld:(nullable OCTGroupHiddenListState *)held now:(uint64_t)now NS_SWIFT_NAME(setAt(held:now:));

// ---- what travels (section 4) ----

/// Whether a device sends its state to a peer that joins, at once and again later (rule 14).
+ (BOOL)sendsAtJoinWithCommunity:(BOOL)community
                         ourRole:(NSInteger)ourRole
                            held:(nullable OCTGroupHiddenListState *)held NS_SWIFT_NAME(sendsAtJoin(community:ourRole:held:));
/// The delay of the second send to a peer that joins (rule 14), in ms, for a random draw of 0 to 6,000 ms.
+ (int64_t)secondSendMsForDrawMs:(int64_t)drawMs NS_SWIFT_NAME(secondSendMs(drawMs:));

// ---- what is shown (sections 5 and 6) ----

/// Whether this member sees the list hidden (rule 17): a member who is neither founder nor moderator (a group left with
/// its history included: its role is not known), while the state held says hidden, never in Khandaq Community.
+ (BOOL)hiddenFromCommunity:(BOOL)community
                    ourRole:(NSInteger)ourRole
                       held:(nullable OCTGroupHiddenListState *)held NS_SWIFT_NAME(hiddenFrom(community:ourRole:held:));
/// Whether a row is in the list and its search (rule 18): all of them unless hidden; then the founder's and the
/// moderators' (`manager`) and yours.
+ (BOOL)showsInHiddenView:(BOOL)hiddenView manager:(BOOL)manager you:(BOOL)you NS_SWIFT_NAME(shows(hiddenView:manager:you:));
/// Whether a member the list of @mentions offers today stays in it (rule 21).
+ (BOOL)mentionableInHiddenView:(BOOL)hiddenView
                        manager:(BOOL)manager
                         author:(BOOL)author NS_SWIFT_NAME(mentionable(hiddenView:manager:author:));
/// Whether a member's page or menu may offer Add to contacts as today, and a key typed or pasted in New contact find
/// them for a request through the group (rule 22).
+ (BOOL)offersContactInHiddenView:(BOOL)hiddenView manager:(BOOL)manager NS_SWIFT_NAME(offersContact(hiddenView:manager:));
/// Whether the service lines of another member's join, exit and change of name are written (rule 23).
+ (BOOL)writesPeerLinesInHiddenView:(BOOL)hiddenView NS_SWIFT_NAME(writesPeerLines(hiddenView:));
/// Whether the line of another member's new role is written (rule 23): every one while the list is shown; while it is
/// hidden, only a new role of moderator. The lines about ourselves are written whatever the list.
+ (BOOL)writesRoleLineInHiddenView:(BOOL)hiddenView newRole:(NSInteger)newRole NS_SWIFT_NAME(writesRoleLine(hiddenView:newRole:));
/// Whether the switch of rule 25 is offered: to the founder and the moderators, never in Khandaq Community.
+ (BOOL)switchOfferedWithCommunity:(BOOL)community ourRole:(NSInteger)ourRole NS_SWIFT_NAME(switchOffered(community:ourRole:));
/// What the screens show (sections 5 and 6); keys in any case, compared in upper case.
+ (OCTGroupHiddenListView *)viewWithCommunity:(BOOL)community
                                      ourRole:(NSInteger)ourRole
                                         held:(nullable OCTGroupHiddenListState *)held
                                    connected:(BOOL)connected
                                          you:(NSString *)you
                                         rows:(NSArray<OCTGroupHiddenListRow *> *)rows
                                      authors:(NSArray<NSString *> *)authors
    NS_SWIFT_NAME(view(community:ourRole:held:connected:you:rows:authors:));

@end

NS_ASSUME_NONNULL_END
