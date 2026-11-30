// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

typedef NSString *_Nullable (^OCTGroupOwnKeysGetValueBlock)(NSString *key);
typedef BOOL (^OCTGroupOwnKeysSetValueBlock)(NSString *key, NSString *value);

/**
 * KHANDAQ (inbox #74, spec D1): the keys this profile has had in each group.
 *
 * NGC gives a member a new key pair at every join. After a leave and a rejoin the members hand the group's history over
 * again (history sync), our own old texts with it, and those name the key we had when we sent them: the chat showed them
 * as a stranger's, a member "not in the group now". The keys we had are kept here. A text relayed under one of them is
 * ours only when the ledger of what we sent proves it (OCTGroupOwnSentLedger), never on the strength of the key (K-01:
 * every member saw our old key), and no member list, mention or receipt takes such a key for another member.
 *
 * Per group by its chat id, never its number, which toxcore gives anew. A key is noted whenever the submanager reads our
 * key in a group: when it reads the group's peers (a create, a join, a rejoin, every start) and with every text we send.
 * The newest +maxKeysPerGroup of a group are kept, in one row of the profile's key-value table (OCTNgcKeyValue) per
 * group, as Android keeps them in g_opts: `kqownkeys_<chat id>`, lowercase hex, the newest first, comma separated. No
 * table of its own and no migration; a leave and a deleted chat leave the row, which goes only with the profile. The row
 * is written only when the list changes, which is once per join.
 *
 * The decisions are pure and unit-tested (OwnSentLedgerTests). Thread-safe; the submanager calls it on the main thread,
 * where every Realm write of this client happens.
 */
@interface OCTGroupOwnKeys : NSObject

/// 32, as on Android.
+ (NSUInteger)maxKeysPerGroup;

/// `kqownkeys_`.
+ (NSString *)rowPrefix;

/// A group key or a chat id as stored: 64 hex digits in lower case; nil for anything else.
+ (nullable NSString *)normalizedKey:(nullable NSString *)key;

/// The row of a group; nil for anything that is not a chat id.
+ (nullable NSString *)rowKeyForChatIdHex:(nullable NSString *)chatIdHex;

/// The keys a row holds, the newest first: each once, nothing that is not a key, at most +maxKeysPerGroup.
+ (NSArray<NSString *> *)keysFromStored:(nullable NSString *)stored;

+ (NSString *)storedFromKeys:(NSArray<NSString *> *)keys;

/// The list with `key` as the newest: first, and once; the oldest go past the cap. Anything that is not a key leaves the
/// list as it is.
+ (NSArray<NSString *> *)keys:(NSArray<NSString *> *)keys withNewest:(nullable NSString *)key;

/// Whether `candidate` is one of `ownKeys` and not `currentKey`. With no key now (the group is not in toxcore: we left
/// it, or it is not loaded yet) every key we had is a previous one.
+ (BOOL)isPreviousKey:(nullable NSString *)candidate
              ownKeys:(nullable NSArray<NSString *> *)ownKeys
           currentKey:(nullable NSString *)currentKey;

- (instancetype)initWithGetValueBlock:(OCTGroupOwnKeysGetValueBlock)getValueBlock
                        setValueBlock:(OCTGroupOwnKeysSetValueBlock)setValueBlock NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// Our keys in the group, the newest first; read from the profile once per run.
- (NSArray<NSString *> *)keysForChatIdHex:(nullable NSString *)chatIdHex;

/// `key` is our key in the group now: it becomes the newest. NO when either is not a key. A write that does not hold is
/// logged, and the key holds until the app closes.
- (BOOL)noteKey:(nullable NSString *)key forChatIdHex:(nullable NSString *)chatIdHex;

/// Whether `candidate` is one of the keys we have had in the group, the one we have now included.
- (BOOL)isOwnKey:(nullable NSString *)candidate inChatIdHex:(nullable NSString *)chatIdHex;

/// Whether `candidate` is a key we had in the group before `currentKey` (+isPreviousKey:ownKeys:currentKey:).
- (BOOL)isPreviousKey:(nullable NSString *)candidate
          inChatIdHex:(nullable NSString *)chatIdHex
           currentKey:(nullable NSString *)currentKey;

/// The keys we had in the group before `currentKey`, in lower case.
- (NSSet<NSString *> *)previousKeysInChatIdHex:(nullable NSString *)chatIdHex currentKey:(nullable NSString *)currentKey;

@end

NS_ASSUME_NONNULL_END
