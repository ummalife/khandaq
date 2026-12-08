// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/** Where the settings of the profile open now are kept, when it is not UserDefaults. */
@protocol OCTProfileDefaultsStore <NSObject>
- (nullable id)objectForKey:(NSString *)key;
/** nil removes the value. */
- (void)setObject:(nullable id)value forKey:(NSString *)key;
@end

/**
 * KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1): what objcTox keeps for the profile open now outside its database (the
 * moments of read and delivery receipts, the deletes still to send, the joins announced, the groups shared with each
 * contact, and the push preview's own keys and those contacts sent). In the main space that is UserDefaults and the
 * Keychain, as before; while the second space is open it is the space's own store, sealed in its folder, so that
 * nothing of it (no contact's key in a name) is left where the other space or the system can read it.
 */
@interface OCTProfileDefaults : NSObject

/** The second space's store while it is open; nil in the main space. */
@property (class, nullable, strong) id<OCTProfileDefaultsStore> spaceStore;

+ (nullable id)objectForKey:(NSString *)key;
+ (nullable NSArray *)arrayForKey:(NSString *)key;
+ (nullable NSDictionary *)dictionaryForKey:(NSString *)key;
+ (void)setObject:(nullable id)value forKey:(NSString *)key;
+ (void)removeObjectForKey:(NSString *)key;

@end

NS_ASSUME_NONNULL_END
