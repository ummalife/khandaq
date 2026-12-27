// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTPersonTextPlace.h"

const NSTimeInterval kOCTLiveTextWindow = 2.0;
const int64_t kOCTPersonTextLinkStoodMs = 60000;
const NSUInteger kOCTPersonTextQuotedRows = 64;

static id<OCTPersonTextQuoteFinder> sOCTPersonTextQuoteFinder;

@implementation OCTPersonTextPlace

+ (id<OCTPersonTextQuoteFinder>)quoteFinder
{
    @synchronized(self) {
        return sOCTPersonTextQuoteFinder;
    }
}

+ (void)setQuoteFinder:(id<OCTPersonTextQuoteFinder>)quoteFinder
{
    @synchronized(self) {
        sOCTPersonTextQuoteFinder = quoteFinder;
    }
}

@end
