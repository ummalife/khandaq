// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "T48ReclaimProbe.h"

#include <mutex>
#include <vector>

#include <realm/util/file_mapper.hpp>

namespace {

using realm::util::PageReclaimGovernor;
using SetGovernor = void (*)(PageReclaimGovernor *);

/// What the probe gives Realm as the target of a pass: none, so that the pass reclaims nothing.
realm::util::UniqueFunction<int64_t()> noTarget()
{
    return [] {
        return PageReclaimGovernor::no_match;
    };
}

/// The probe as Realm sees it. Realm calls its methods on the reclaimer's queue with its mapping_mutex held.
class ProbeGovernor final : public PageReclaimGovernor {
public:
    realm::util::UniqueFunction<int64_t()> current_target_getter(size_t load) override
    {
        std::lock_guard<std::mutex> guard(lock);
        if (keeping) {
            if (keptBack.size() < keepCount) {
                keptBack.push_back(load);
            }
        }
        else {
            seen.number += 1;
            seen.load = load;
        }
        return noTarget();
    }

    void report_target_result(int64_t) override
    {
    }

    std::mutex lock;
    T48ReclaimPass seen = {0, 0};
    bool keeping = false;
    size_t keepCount = 0;
    std::vector<uint64_t> keptBack;
};

/// Never destroyed: Realm's timer may run a pass as the process ends, and PageReclaimGovernor has no virtual destructor.
ProbeGovernor &probe()
{
    static ProbeGovernor *governor = new ProbeGovernor();
    return *governor;
}

/// The setter the probe went in with, nullptr while it is out. The tests put it in and take it out on the main thread.
SetGovernor setGovernor = nullptr;

} // namespace

@implementation T48ReclaimProbe

+ (BOOL)putInWithSetter:(void *)setter
{
    if (setGovernor != nullptr || setter == nullptr) {
        return NO;
    }
    ProbeGovernor &governor = probe();
    {
        std::lock_guard<std::mutex> guard(governor.lock);
        governor.seen = {0, 0};
        governor.keeping = false;
        governor.keepCount = 0;
        governor.keptBack.clear();
    }
    setGovernor = reinterpret_cast<SetGovernor>(setter);
    // Realm takes its mapping_mutex here; the probe's lock is not held, as a pass takes Realm's before the probe's.
    setGovernor(&governor);
    return YES;
}

+ (BOOL)takeOut
{
    if (setGovernor == nullptr) {
        return NO;
    }
    // Once Realm's own governor is back, no pass calls the probe: a pass reads the governor with Realm's mutex held.
    setGovernor(nullptr);
    setGovernor = nullptr;
    [self releasePasses];
    return YES;
}

+ (BOOL)isIn
{
    return setGovernor != nullptr;
}

+ (T48ReclaimPass)lastPass
{
    ProbeGovernor &governor = probe();
    std::lock_guard<std::mutex> guard(governor.lock);
    return governor.seen;
}

+ (int64_t)target
{
    return noTarget()();
}

+ (void)keepBackPasses:(NSInteger)count
{
    ProbeGovernor &governor = probe();
    std::lock_guard<std::mutex> guard(governor.lock);
    governor.keeping = true;
    governor.keepCount = count > 0 ? static_cast<size_t>(count) : 0;
    governor.keptBack.clear();
}

+ (NSInteger)passesKeptBack
{
    ProbeGovernor &governor = probe();
    std::lock_guard<std::mutex> guard(governor.lock);
    return static_cast<NSInteger>(governor.keptBack.size());
}

+ (void)releasePasses
{
    ProbeGovernor &governor = probe();
    std::lock_guard<std::mutex> guard(governor.lock);
    for (uint64_t load : governor.keptBack) {
        governor.seen.number += 1;
        governor.seen.load = load;
    }
    governor.keptBack.clear();
    governor.keeping = false;
    governor.keepCount = 0;
}

@end
