// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1, docs/PUSH_RELAY.md "Route ids"): which address this phone gives each friend.
 *
 * Every friend that comes online is sent packet 190/04 first (P1, P2): this phone wakes a route address. A friend that
 * says the same (wakesRoute, P3) is given the space's route address, https://push.khandaq.org/wake?r=, in place of the
 * token address, so no contact on such a build holds the device token; the others keep the token address of the main
 * space (P4), and a friend gets its address only once its 10 s to say so passed (P5). The route id is asked for,
 * refreshed and revoked by P6 (OCTRouteKeeper), which the app runs (KhandaqPushRoutes).
 *
 * The rules are the reference's (tools/wake/build_wake_vectors.py), held to its vectors (WakeVectorsTests). The rest
 * runs them for the profile open now, on the main queue: the friends' wakesRoute is kept in OCTProfileDefaults, the
 * route id only in memory here; neither the route id nor the route capability is ever logged.
 */

/// P4: what packet 181 carries to a friend. Only Route and Token send one.
typedef NS_ENUM(NSInteger, OCTRouteGive) {
    /// The space's route address.
    OCTRouteGiveRoute = 0,
    /// The token address of the main space.
    OCTRouteGiveToken,
    /// No address.
    OCTRouteGiveNone,
    /// Nothing new: the friend keeps the address it has while a request for a route id is under way.
    OCTRouteGiveKeep,
};

/**
 * P3 and P5 for one space: when packet 181 goes to each friend. The sink is told who gets it and what P4 gives them;
 * the 10 s of a friend that came online end before anything else that happens at that moment (endWaits: first).
 * Times are in ms.
 */
@interface OCTRouteGiving : NSObject

- (instancetype)initWithSecond:(BOOL)second
                           off:(BOOL)off
                     routeHeld:(BOOL)routeHeld
                   routeFailed:(BOOL)routeFailed
                    wakesRoute:(NSSet<NSString *> *)wakesRoute
                          sink:(void (^)(NSString *friendKey, OCTRouteGive what))sink NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

- (OCTRouteGive)choiceFor:(NSString *)friendKey;
/// Whether the friend's address waits for its 190/04.
- (BOOL)deferred:(NSString *)friendKey;
/// The friends that wake routes.
- (NSSet<NSString *> *)wakesRoute;

/// The friend's link came up: the route address at once when it wakes routes, else its 10 s begin.
- (void)online:(NSString *)friendKey now:(int64_t)now;
- (void)offline:(NSString *)friendKey;
/// A packet 190/04 that said something (P1), from a friend online.
- (void)ability:(BOOL)says from:(NSString *)friendKey;
/// The 10 s of each friend that end by now: without a 190/04 with bit 0, wakesRoute is cleared (P3).
- (void)endWaits:(int64_t)now;
/// When the next 10 s end, or -1.
- (int64_t)nextEnd;

/// The space got a route id, or a new one: to every online friend that wakes routes.
- (void)route;
/// A new token: the route id held is gone with the old one and a new one is under way; every online friend gets what
/// P4 gives now.
- (void)token;
/// A request for a route id failed, in any way (P4): the friends that wake routes get the token address, the first time
/// since a route id was held or asked for; a failure after it changes nothing they hold.
- (void)routeFailed;
- (void)off:(BOOL)off;
- (void)forget:(NSString *)friendKey;

@end

/// One call P6 made, with the answer it took.
@interface OCTRouteCall : NSObject

@property (nonatomic, readonly) int64_t at;
/// "new" (the challenge and POST /route as one call), "refresh" or "revoke".
@property (nonatomic, readonly, copy) NSString *kind;
/// The HTTP status, -1 for no answer.
@property (nonatomic, readonly) NSInteger status;

- (instancetype)init NS_UNAVAILABLE;

@end

/// The relay's three calls of P6; each gives the HTTP status, -1 for no answer. They may wait (30 s for a challenge).
@protocol OCTRouteRelay <NSObject>

/// A challenge for the token, then POST /route; on 2xx *route is the new route id.
- (NSInteger)askRoute:(NSString *_Nullable *_Nonnull)route;
- (NSInteger)refreshRoute:(NSString *)route;
- (NSInteger)revokeRoute;

@end

/// P6 for one space: when it asks the relay for its route id, refreshes it and revokes it. Not thread-safe: one queue.
@interface OCTRouteKeeper : NSObject

@property (nonatomic, readonly) BOOL second;
/// The space has a token.
@property (nonatomic) BOOL token;
@property (nonatomic) BOOL off;
@property (nonatomic) BOOL mainOff;
/// The route id held, or nil.
@property (nonatomic, copy, nullable) NSString *route;
/// When it was made or refreshed, -1 when none.
@property (nonatomic) int64_t routeAt;
/// The space ever asked for a route id: a revoke is due when it closes.
@property (nonatomic) BOOL capability;
@property (nonatomic) BOOL revokeDue;
/// When the next call may go after one without an answer, 0 when at once.
@property (nonatomic, readonly) int64_t retryAt;

- (instancetype)initWithSecond:(BOOL)second NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// Its level is Off, or it is the second space and the main space's level is Off.
- (BOOL)closed;
/// A route id is held and the space is not closed.
- (BOOL)held;
/// Every call due now, one after another.
- (NSArray<OCTRouteCall *> *)check:(int64_t)now relay:(id<OCTRouteRelay>)relay;
/// A start: the waits begin anew, a relay without routes is asked again, an old route id is refreshed.
- (void)start:(int64_t)now;
/// The token changed, came or went: the route id held named the old one.
- (void)tokenChanged:(BOOL)has;
- (void)setOffNow:(BOOL)off;
- (void)setMainOffNow:(BOOL)mainOff;

@end

@interface OCTPushRoutes : NSObject

/// P1: BE 04 01, then bit 0 set: this phone wakes a route address of our relay.
@property (class, nonatomic, readonly) NSData *abilityPacket;
/// P3: how long a friend that came online has to send its 190/04.
@property (class, nonatomic, readonly) int64_t abilityWaitMs;
/// P6: a route id older than this is refreshed at a start.
@property (class, nonatomic, readonly) int64_t routeRefreshMs;

/// P1: what a packet 190/04 says, its id first: @YES, @NO, or nil for any other length or version.
+ (nullable NSNumber *)readAbility:(NSData *)packet;
/// P4: what packet 181 carries to a friend of this space. routeFailed: the last request for a route id failed, in any
/// way, and none is held since.
+ (OCTRouteGive)addressChoiceInSecond:(BOOL)second
                                  off:(BOOL)off
                           wakesRoute:(BOOL)wakesRoute
                            routeHeld:(BOOL)routeHeld
                          routeFailed:(BOOL)routeFailed;
/// P6 (as W7 holds an address): 1 min after a call without an answer, doubling, at most 2 h.
+ (int64_t)missMs:(NSInteger)misses;
/// P5: what a call of P6 tells Giving: "route" for a new route id, "routeFailed" for a request for one that failed in
/// any way, nil for a refresh or a revoke (a refresh answered 404 is followed at once by a request whose answer tells).
+ (nullable NSString *)told:(OCTRouteCall *)call;

// The profile open now, on the main queue. Friend keys are public keys; their case does not matter.

/// Who gets packet 181 when Giving says so: the friend's public key (OCTSubmanagerFriendsImpl).
@property (class, nonatomic, copy, nullable) void (^sink)(NSString *friendPublicKey);
/// The clock of the 10 s, in ms; a test's own in its place.
@property (class, nonatomic, copy, null_resettable) int64_t (^clock)(void);

/// A friend's link came up, its 190/04 sent: its address by P5.
+ (void)friendOnline:(NSString *)publicKey;
+ (void)friendOffline:(NSString *)publicKey;
/// A packet 190/04 that said something, from a friend.
+ (void)ability:(BOOL)says fromFriend:(NSString *)publicKey;
/// A friend deleted: what it said goes with it.
+ (void)forgetFriend:(NSString *)publicKey;
/// The 10 s that ended by now.
+ (void)endWaits;

/// Which profile is open: it changes when another space opens (forgetHeld). The keeper of a profile tells only that
/// profile what it got.
@property (class, nonatomic, readonly) NSUInteger generation;
/// The keeper holds a route id, or a new one (from any queue): it goes to every online friend that wakes routes.
+ (void)routeHeld:(NSString *)routeId inGeneration:(NSUInteger)generation;
/// A request for a route id brought none (from any queue): the token address to the friends that wake routes.
+ (void)routeFailedInGeneration:(NSUInteger)generation;
/// A new token was kept: every online friend gets what P4 gives now.
+ (void)tokenChanged;
/// The main space's level turned Off or left it: no address goes at Off.
+ (void)levelOff:(BOOL)off;

/// What packet 181 carries to this friend now.
+ (OCTRouteGive)choiceFor:(nullable NSString *)publicKey;
/// Whether the friend's address waits for its 190/04 (a broadcast skips it).
+ (BOOL)deferred:(nullable NSString *)publicKey;
/// The route address of this space, or nil when it holds none.
+ (nullable NSString *)routeAddress;
/// The address packet 181 carries to this friend with its capability (`token` is the token our URLs may carry), or nil
/// when it carries none; *give is what P4 gives.
+ (nullable NSString *)ownAddressForFriend:(NSString *)publicKey token:(NSString *)token give:(OCTRouteGive *)give;

/// Another space opens: what was held for the profile that was open goes, and the next use reads the one now open.
+ (void)forgetHeld;

@end

NS_ASSUME_NONNULL_END
