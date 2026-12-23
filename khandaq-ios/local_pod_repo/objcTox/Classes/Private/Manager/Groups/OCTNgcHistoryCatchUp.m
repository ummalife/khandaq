// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcHistoryCatchUp.h"

const uint64_t kOCTNgcHistoryCatchUpTakenSeconds = 200 * 60;
const uint64_t kOCTNgcHistoryCatchUpProvedTakenSeconds = 24 * 60 * 60 + 5 * 60;
const uint64_t kOCTNgcHistoryCatchUpAheadSeconds = 5 * 60;

@implementation OCTNgcHistoryCatchUp

+ (OCTNgcHistoryCatchUpAge)ageOfRowAt:(uint64_t)timestamp now:(uint64_t)now
{
    // Unsigned on both sides: a time of 8 bytes with its top bit set is far ahead, not before 1970.
    if (timestamp > now) {
        return timestamp - now <= kOCTNgcHistoryCatchUpAheadSeconds ? OCTNgcHistoryCatchUpAgeTaken
                                                                     : OCTNgcHistoryCatchUpAgeDropped;
    }

    const uint64_t age = now - timestamp;

    if (age <= kOCTNgcHistoryCatchUpTakenSeconds) {
        return OCTNgcHistoryCatchUpAgeTaken;
    }

    return age <= kOCTNgcHistoryCatchUpProvedTakenSeconds ? OCTNgcHistoryCatchUpAgeProved
                                                          : OCTNgcHistoryCatchUpAgeDropped;
}

@end
