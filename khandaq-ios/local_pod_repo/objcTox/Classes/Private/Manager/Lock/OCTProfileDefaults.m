// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTProfileDefaults.h"

static id<OCTProfileDefaultsStore> sSpaceStore = nil;

@implementation OCTProfileDefaults

+ (nullable id<OCTProfileDefaultsStore>)spaceStore
{
    @synchronized(self) {
        return sSpaceStore;
    }
}

+ (void)setSpaceStore:(nullable id<OCTProfileDefaultsStore>)spaceStore
{
    @synchronized(self) {
        sSpaceStore = spaceStore;
    }
}

+ (nullable id)objectForKey:(NSString *)key
{
    id<OCTProfileDefaultsStore> store = [self spaceStore];
    return store != nil ? [store objectForKey:key] : [[NSUserDefaults standardUserDefaults] objectForKey:key];
}

+ (nullable NSArray *)arrayForKey:(NSString *)key
{
    id value = [self objectForKey:key];
    return [value isKindOfClass:[NSArray class]] ? value : nil;
}

+ (nullable NSDictionary *)dictionaryForKey:(NSString *)key
{
    id value = [self objectForKey:key];
    return [value isKindOfClass:[NSDictionary class]] ? value : nil;
}

+ (void)setObject:(nullable id)value forKey:(NSString *)key
{
    id<OCTProfileDefaultsStore> store = [self spaceStore];
    if (store != nil) {
        [store setObject:value forKey:key];
    }
    else if (value == nil) {
        [[NSUserDefaults standardUserDefaults] removeObjectForKey:key];
    }
    else {
        [[NSUserDefaults standardUserDefaults] setObject:value forKey:key];
    }
}

+ (void)removeObjectForKey:(NSString *)key
{
    [self setObject:nil forKey:key];
}

@end
