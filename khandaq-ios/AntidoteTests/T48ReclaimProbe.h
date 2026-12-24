// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// A pass of Realm's page reclaimer as the probe saw it: its number since the probe went in (the first is 1) and the
/// bytes Realm kept decrypted in its open files as the pass counted them, the count the pass gives
/// realm::util::get_num_decrypted_pages.
typedef struct {
    uint64_t number;
    uint64_t load;
} T48ReclaimPass;

/**
 The governor of the page reclaimer of the app's copy of Realm while a test of ProfileMemoryTests runs (task 48).

 Realm counts the pages it keeps decrypted only in a pass of its reclaimer (reclaim_pages, file_mapper.cpp of Realm Core
 13.4.1), which a timer of a second, with a second of leeway, runs on a queue of background priority; a busy machine
 puts such work off for seconds or minutes, and the count stays as an older pass left it. A pass counts with Realm's
 mapping_mutex held and gives the count, in bytes, to its governor's current_target_getter: the probe, put in as the
 governor (set_page_reclaim_governor of the app's image), sees each pass and its count. Its getter gives Realm no target
 (PageReclaimGovernor::no_match), so a pass ends there and gives nothing back, as Realm's own governor gives nothing back
 on iOS. Realm calls the probe on the reclaimer's queue with its mutex held: the probe takes only a lock of its own there
 and calls nothing of Realm.
 */
@interface T48ReclaimProbe : NSObject

/// Puts the probe in as the governor of the Realm whose set_page_reclaim_governor is `setter`, its count of passes begun
/// anew. NO, and nothing done, while it is in or without a setter.
+ (BOOL)putInWithSetter:(void *)setter;

/// Puts Realm's own governor back. NO while the probe is not in.
+ (BOOL)takeOut;

/// Whether the probe is the governor of Realm's reclaimer.
@property (class, nonatomic, readonly) BOOL isIn;

/// The last pass the probe saw, {0, 0} before the first.
+ (T48ReclaimPass)lastPass;

/// The target the probe gives Realm in each pass: PageReclaimGovernor::no_match, -1.
+ (int64_t)target;

/// The next `count` passes are kept back, and every pass after them left out, until releasePasses shows them as the next
/// passes: a test of ProfileMemoryTests sees passes that counted before its step as the first after it.
+ (void)keepBackPasses:(NSInteger)count;

/// The passes kept back so far.
@property (class, nonatomic, readonly) NSInteger passesKeptBack;

/// The passes kept back are seen, in their order, and every pass after them as it comes.
+ (void)releasePasses;

@end

NS_ASSUME_NONNULL_END
