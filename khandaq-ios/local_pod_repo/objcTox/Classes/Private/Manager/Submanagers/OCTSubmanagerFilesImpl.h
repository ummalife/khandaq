// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerFiles.h"
#import "OCTSubmanagerProtocol.h"
#import "OCTManagerConstants.h"

@class OCTMessageFile;

@interface OCTSubmanagerFilesImpl : NSObject <OCTSubmanagerFiles, OCTSubmanagerProtocol>

/**
 * KHANDAQ (0.2.57): how long a friend has to be online before a file of theirs that waits for the connection
 * counts as interrupted for good: they did not offer it again (a client without resume, or the file is gone
 * there). It counts from the last time a transfer of theirs to us was under way: a sender may offer what waits
 * one file at a time. 120 seconds; the tests shorten it.
 */
@property (assign, nonatomic) NSTimeInterval reofferGraceInterval;

/**
 * KHANDAQ (task 24, docs/LARGE-FILES.md section 11): what a start does with a file of the last run that it does not keep
 * going. A file of a member of a group that waits for a tap still waits: nothing of it came, and the tap asks its sender
 * for it.
 */
+ (BOOL)keepsWaitingAfterAStart:(OCTMessageFile *)file;

/**
 * KHANDAQ (task 24, section 11.2): the marks of one cancelled at a start: a file of a member of a group says that the app
 * closed on it (OCTMessageFilePausedByAppClosed).
 */
+ (OCTMessageFilePausedBy)pausedByAfterAStart:(OCTMessageFile *)file;

@end
