// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the rule of a row from a push. A text of a
 * person that a push showed stands in its chat at once, as the preview said it, until the text comes over Tox and takes
 * that row in place: by its hash, else by its words, the oldest row first. The keys a profile took (a text that came, a
 * delete for everyone, a preview put in) count for kOCTPushRowMarkMs, so that a preview of something that came or went
 * puts nothing. Pure: the chats submanager asks it every decision and keeps the keys in the profile's Realm;
 * AntidoteTests holds it to tools/push-rows/push_rows_vectors.json, which Android's tests read too.
 */
/// A preview's text of this many characters or more is the start of its text (the sender cuts it there).
FOUNDATION_EXPORT const NSUInteger kOCTPushRowCharacters;
/// A preview whose plaintext is longer than this many bytes is the start of its text.
FOUNDATION_EXPORT const NSUInteger kOCTPushRowCutBytes;
/// A preview written longer than this before it came puts nothing.
FOUNDATION_EXPORT const int64_t kOCTPushRowStaleMs;
/// A key taken this long ago no longer counts, and is forgotten.
FOUNDATION_EXPORT const int64_t kOCTPushRowMarkMs;
/// A row goes this long after a later text of its person came over Tox: its own text will not come.
FOUNDATION_EXPORT const int64_t kOCTPushRowOrphanMs;
/// The most previews the push extension keeps for the app.
FOUNDATION_EXPORT const NSUInteger kOCTPushRowMaxKept;
/// The prefix of the keys a profile took in its key-value rows (OCTNgcKeyValue); the value is when, in ms.
FOUNDATION_EXPORT NSString *const kOCTPushRowMarkKeyPrefix;

/// What a preview put in does, as the vectors name it.
/// A row went in.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutRow;
/// Written longer than kOCTPushRowStaleMs before it came.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutStale;
/// It says nothing on its line.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutEmpty;
/// A row of its chat holds its hash: its text, a row from its push, or a text of ours.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutHeld;
/// Its key was taken less than kOCTPushRowMarkMs ago.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutMarked;
/// Without h, it says what a text that came said: that text's mark is used up.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutCame;
/// Of a profile only: no contact has that key.
FOUNDATION_EXPORT NSString *const kOCTPushRowPutNobody;
/// Of a profile only: its time is past the end the chat's timer gives it (docs/AUTO-DELETE.md).
FOUNDATION_EXPORT NSString *const kOCTPushRowPutEnded;

/// How a text that came over Tox takes a row.
FOUNDATION_EXPORT NSString *const kOCTPushRowTakenByHash;
FOUNDATION_EXPORT NSString *const kOCTPushRowTakenByWords;

/// OCTMessageText.pushRow.
typedef NS_ENUM(NSInteger, OCTPushRowState) {
    /// A text that came over Tox, or anything else.
    OCTPushRowStateNone = 0,
    /// A row from a push of a whole text.
    OCTPushRowStateWhole = 1,
    /// A row from a push of the start of a text.
    OCTPushRowStateCut = 2,
};

/// The keys a profile took and when, in ms since 1970.
@protocol OCTPushRowMarks <NSObject>

/// When `key` was taken; nil when it was not, or was forgotten.
- (nullable NSNumber *)takenAtOfKey:(NSString *)key NS_SWIFT_NAME(takenAt(key:));
/// `key` taken at `atMs`.
- (void)setTakenAt:(int64_t)atMs forKey:(NSString *)key NS_SWIFT_NAME(setTakenAt(_:key:));
/// `key` no longer taken.
- (void)forgetKey:(NSString *)key NS_SWIFT_NAME(forget(key:));

@end

/// A row from a push that waits for its text, as the rule sees it.
@interface OCTPushRowCandidate : NSObject

/// Whatever the caller knows the row by.
@property (copy, nonatomic, readonly) NSString *identifier;
/// What the preview said.
@property (copy, nonatomic, readonly) NSString *text;
/// The msgV3 hash of its text, 64 hex digits; nil for a preview without h.
@property (copy, nonatomic, readonly, nullable) NSString *hashHex;
/// It is the start of its text.
@property (assign, nonatomic, readonly) BOOL cut;
/// Its time (rowTimeMs), and when it came, in ms.
@property (assign, nonatomic, readonly) int64_t timeMs;
@property (assign, nonatomic, readonly) int64_t arrivalMs;

- (instancetype)initWithIdentifier:(NSString *)identifier
                              text:(NSString *)text
                           hashHex:(nullable NSString *)hashHex
                               cut:(BOOL)cut
                            timeMs:(int64_t)timeMs
                         arrivalMs:(int64_t)arrivalMs NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// The row a text takes, and how.
@interface OCTPushRowTake : NSObject

@property (strong, nonatomic, readonly) OCTPushRowCandidate *row;
/// kOCTPushRowTakenByHash or kOCTPushRowTakenByWords.
@property (copy, nonatomic, readonly) NSString *how;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

@interface OCTPushRows : NSObject

/// The characters of `text` as OCTPushPreview prefixOfString:characters: counts them: composed character sequences.
+ (NSUInteger)characterCountOfString:(NSString *)text NS_SWIFT_NAME(characterCount(_:));

/// Whether a preview's text `body`, of a plaintext of `plaintextBytes`, is the start of its text.
+ (BOOL)isCutBody:(NSString *)body plaintextBytes:(NSUInteger)plaintextBytes NS_SWIFT_NAME(isCut(body:plaintextBytes:));

/// The time of a row from a push written in `ts` (seconds) that came at `cameMs`: never later than it came.
+ (int64_t)rowTimeMsOfTs:(int64_t)ts cameMs:(int64_t)cameMs NS_SWIFT_NAME(rowTimeMs(ts:cameMs:));

/// Whether such a preview was written longer than kOCTPushRowStaleMs before it came.
+ (BOOL)isStaleTs:(int64_t)ts cameMs:(int64_t)cameMs NS_SWIFT_NAME(isStale(ts:cameMs:));

/// `text` on one line: CR LF, LF and CR each a space, then trimmed of white space and new lines.
+ (NSString *)oneLine:(NSString *)text NS_SWIFT_NAME(oneLine(_:));

/// What a text that came over Tox says, as a sender cuts its preview: its first kOCTPushRowCharacters characters, of
/// the text trimmed first, on one line.
+ (NSString *)wordsOfText:(NSString *)text NS_SWIFT_NAME(words(of:));

/// Whether a text that came over Tox, as it came (`text`) or as the chat shows it (`shown`), takes a row from a push
/// that said `body` by its words: they are what the row says on its line, or begin with it for a row that is `cut`.
+ (BOOL)isRowWithBody:(NSString *)body cut:(BOOL)cut takenByText:(NSString *)text shown:(nullable NSString *)shown
    NS_SWIFT_NAME(isRow(body:cut:takenBy:shown:));

/// The hash a preview's event key names: 64 hex digits in upper case of "t:" and a msgV3 hash; nil for anything else.
+ (nullable NSString *)hashOfEventKey:(nullable NSString *)eventKey NS_SWIFT_NAME(hash(eventKey:));

/// The key of a text by its msgV3 hash: "t:" and the hash in upper case.
+ (NSString *)keyOfHash:(NSString *)hashHex NS_SWIFT_NAME(key(hash:));
/// The key of a preview without h by its id: "p:" and the id in lower case.
+ (NSString *)keyOfPid:(NSString *)pid NS_SWIFT_NAME(key(pid:));
/// The key of what a text of `senderKey` said on its line: "w:" and 32 hex digits of a digest of the two, so that the
/// words themselves are never kept.
+ (NSString *)keyOfSender:(NSString *)senderKey said:(NSString *)said NS_SWIFT_NAME(key(sender:said:));

/**
 * What a preview of `senderKey` put in at `cameMs` does: kOCTPushRowPutStale, kOCTPushRowPutEmpty, kOCTPushRowPutHeld
 * (`chatHoldsHash`: a row of the chat holds `hashHex`), kOCTPushRowPutMarked, kOCTPushRowPutCame or kOCTPushRowPutRow.
 * Its key (of its hash, else of `pid`) is taken at `cameMs` for every outcome but the first two; for
 * kOCTPushRowPutCame the mark of the words is forgotten.
 */
+ (NSString *)putOutcomeWithPid:(NSString *)pid
                        hashHex:(nullable NSString *)hashHex
                           body:(nullable NSString *)body
                             ts:(int64_t)ts
                         cameMs:(int64_t)cameMs
                      senderKey:(NSString *)senderKey
                  chatHoldsHash:(BOOL)chatHoldsHash
                          marks:(id<OCTPushRowMarks>)marks
    NS_SWIFT_NAME(put(pid:hashHex:body:ts:cameMs:senderKey:chatHoldsHash:marks:));

/// The row of `rows` a text that came over Tox takes: the oldest (by time, then by when it came) that holds its hash,
/// else the oldest it takes by its words; nil for none.
+ (nullable OCTPushRowTake *)takeByTextWithHash:(nullable NSString *)hashHex
                                           text:(NSString *)text
                                          shown:(nullable NSString *)shown
                                          among:(NSArray<OCTPushRowCandidate *> *)rows
    NS_SWIFT_NAME(take(hashHex:text:shown:among:));

/// The keys a text of `senderKey` that came over Tox takes: of its hash, and of what it says on its line as it came and
/// as the chat shows it.
+ (NSArray<NSString *> *)keysOfTextWithHash:(nullable NSString *)hashHex
                                       text:(NSString *)text
                                      shown:(nullable NSString *)shown
                                  senderKey:(NSString *)senderKey
    NS_SWIFT_NAME(keys(hashHex:text:shown:senderKey:));

/// Whether a key taken at `takenAtMs` still counts at `atMs`.
+ (BOOL)isMarkTakenAt:(nullable NSNumber *)takenAtMs countingAtMs:(int64_t)atMs NS_SWIFT_NAME(isMark(takenAt:countingAt:));

/// Whether a key taken at `takenAtMs` is kept at `nowMs`: it is forgotten kOCTPushRowMarkMs after.
+ (BOOL)keepsMarkTakenAtMs:(int64_t)takenAtMs nowMs:(int64_t)nowMs NS_SWIFT_NAME(keepsMark(takenAtMs:nowMs:));

/// Whether a row from a push of time `rowTimeMs` goes at `nowMs` for a text of its person written later, at
/// `textTimeMs`, that came over Tox at `textArrivalMs`.
+ (BOOL)isOrphanRowTimeMs:(int64_t)rowTimeMs
               textTimeMs:(int64_t)textTimeMs
            textArrivalMs:(int64_t)textArrivalMs
                    nowMs:(int64_t)nowMs NS_SWIFT_NAME(isOrphan(rowTimeMs:textTimeMs:textArrivalMs:nowMs:));

@end

NS_ASSUME_NONNULL_END
