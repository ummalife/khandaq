// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerGroups.h"
#import "OCTSubmanagerProtocol.h"

@interface OCTSubmanagerGroupsImpl : NSObject <OCTSubmanagerGroups, OCTSubmanagerProtocol>

/// KHANDAQ (16.12.2026): whether the file of a row at its end may be removed: a path inside `home`, its links resolved,
/// with no step up left in it; never the home itself.
+ (BOOL)removableFileAtPath:(nullable NSString *)path home:(nonnull NSString *)home
    NS_SWIFT_NAME(removableFile(atPath:home:));

@end
