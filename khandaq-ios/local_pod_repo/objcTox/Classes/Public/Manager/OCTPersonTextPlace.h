// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTMessageAbstract;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4 and 2.4.3, version 11): where a text of a person stands in its
 * chat (OCTRealmManager sortTimestampOfTextWrittenInSecond:arrivedAt:afterALiveRow:linkStoodMs:quotedPlace:). It came
 * live, and stands where it came, when it came no later than kOCTLiveTextWindow after the start of the whole second its
 * msgV3 trailer says, while the link to its person had stood for kOCTPersonTextLinkStoodMs, after a part of the same
 * second that came live, or quoting a message that stands after the start of that second (rule 5); else it came late and
 * stands at that second. A text that stands where it came is dated by that second, never more than kOCTLiveTextWindow
 * before it came (OCTMessageAbstract shownDateInterval), and the head of a reply to it carries the second
 * (OCTMessageAbstract replyDateInterval). The same rules as Android's DirectTextPlace.
 *
 * Where the message a text quotes stands is asked of a text that would come late otherwise, and of it alone: the time
 * the head of the text names, then, when it names one, the message among the latest kOCTPersonTextQuotedRows rows of the
 * chat that the head names, as the quote over the reply finds it, which the app knows (quoteFinder).
 */

/// What the quote over a reply finds, which the app knows. Called as a text of a person is stored: the time a head names
/// on the thread that stores the text, the message on the queue of the realm manager, where the rows given are read. It
/// reads them, and asks nothing of objcTox.
@protocol OCTPersonTextQuoteFinder <NSObject>

/// The time in ms that the head of the reply `text` names; 0 for a text that is no reply or names no time.
- (int64_t)quotedTimeMsOfText:(nullable NSString *)text NS_SWIFT_NAME(quotedTimeMs(ofText:));

/// The message among `rows` (the latest rows of the chat of `text`, the latest first) that the head of the reply `text`
/// names, as the quote over the reply finds it: a message of ours by `ownPublicKey`, one of the person by
/// `personPublicKey` (nil while a key is not known); nil when none of them is.
- (nullable OCTMessageAbstract *)messageQuotedByText:(NSString *)text
                                        ownPublicKey:(nullable NSString *)ownPublicKey
                                     personPublicKey:(nullable NSString *)personPublicKey
                                               among:(NSArray<OCTMessageAbstract *> *)rows
    NS_SWIFT_NAME(message(quotedByText:ownPublicKey:personPublicKey:among:));

@end

/// How long after the start of the whole second a text of a person says it may come and still come live: that second,
/// as its author's client cut it, and one more for the way (2 s).
FOUNDATION_EXPORT const NSTimeInterval kOCTLiveTextWindow;
/// How long the link to the person must have stood as a text of theirs comes for it to come live, whatever second it
/// says (60 s).
FOUNDATION_EXPORT const int64_t kOCTPersonTextLinkStoodMs;
/// The latest rows of the chat read for the message a text quotes (64).
FOUNDATION_EXPORT const NSUInteger kOCTPersonTextQuotedRows;

@interface OCTPersonTextPlace : NSObject

/// The app's finder of the message a text quotes. nil (a test, a start before the app set it): a text quotes none here.
@property (class, nonatomic, strong, nullable) id<OCTPersonTextQuoteFinder> quoteFinder;

@end

NS_ASSUME_NONNULL_END
