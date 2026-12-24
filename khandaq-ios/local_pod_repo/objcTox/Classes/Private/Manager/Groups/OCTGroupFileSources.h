// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// The most members a file keeps as its holders besides its author (rule 6).
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSourcesHoldersKept;
/// How long a file keeps its holders, from the first that said so: a day, in ms.
FOUNDATION_EXPORT const uint64_t kOCTGroupFileSourcesHoldersKeptMs;

/// Now, in ms since 1970: the clock the holders of a file are kept by.
FOUNDATION_EXPORT uint64_t OCTGroupFileSourcesNowMs(void);

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): where the bytes of a row of the history that
 * keeps its author's signature come from, in this run. Its sources, in their order: the member whose record made the row
 * or named it, when that record said that it holds the file (bit 1); the author; each other member whose record of the
 * file said that it holds it, in the order the records came. A member is a source once, at its first place, and the
 * author only as the author; a file keeps at most 8 holders besides its author, the first that said so, for 24 hours
 * from the first.
 *
 * One source at a time, asked alone (OCTNgcGroupFileTransfer): the author with 01 14, any other member with 02 54, never
 * the whole group nor each member (#126). The member asked stays the source while it is in the group, sent no bytes of
 * the file with another hash and was not silent for a minute; then the first of the order that is. All the bytes of a
 * file come from one source, so that bytes with another hash name the member that sent them, the author too. With no
 * source left the file stops; a tap, or a source that comes into the group, asks again from the first.
 *
 * Android's GroupFileSources, as an object of the transfer: its files are those of a group number, its keys upper-case
 * hex, any case taken; at most 1024 files, the least used going first. Thread-safe; whether a member is in the group is
 * asked outside its lock.
 */
@interface OCTGroupFileSources : NSObject

/**
 * A file's sources in their order, whoever is in the group (ngc_histsync_vectors.sources_of): for a row that keeps its
 * author's signature, the relayer first when its record said it holds the file, then the author, then the other holders,
 * at most 8 of them besides the author; for any other row, its author alone.
 */
+ (NSArray<NSString *> *)orderOfSigned:(BOOL)isSigned
                                author:(NSString *)author
                               relayer:(nullable NSString *)relayer
                          relayerHolds:(BOOL)relayerHolds
                               holders:(NSArray<NSString *> *)holders
    NS_SWIFT_NAME(order(signed:author:relayer:relayerHolds:holders:));

/**
 * The members a file's bytes may be asked of now, in their order: each in the group, that sent no bytes of it with
 * another hash and was not silent; `current`, the one asked before, first while it is one. The first is asked; none: the
 * file stops.
 */
+ (NSArray<NSString *> *)sourcesOfOrder:(NSArray<NSString *> *)order
                                inGroup:(BOOL (^)(NSString *member))inGroup
                                  wrong:(NSArray<NSString *> *)wrong
                                 silent:(NSArray<NSString *> *)silent
                                current:(nullable NSString *)current
    NS_SWIFT_NAME(sources(order:inGroup:wrong:silent:current:));

/**
 * A signed record of the file proved its author and came from `senderKeyHex` (rule 5): when it said that it holds the
 * file, the member is a source, at the first place when its record made the row or named it. A member named again keeps
 * its place, and the author is a source as the author only.
 */
- (void)recordCameInGroupNumber:(uint32_t)groupNumber
                      fileIdHex:(NSString *)fileIdHex
                   authorKeyHex:(NSString *)authorKeyHex
                   senderKeyHex:(NSString *)senderKeyHex
                          holds:(BOOL)holds
                    madeOrNamed:(BOOL)madeOrNamed
                          nowMs:(uint64_t)nowMs
    NS_SWIFT_NAME(recordCame(inGroupNumber:fileIdHex:authorKeyHex:senderKeyHex:holds:madeOrNamed:nowMs:));

/**
 * The source to ask now for the file of `authorKeyHex`, which becomes the one asked: the one asked before while it is a
 * source, else the first of the order that is. nil when none is left: the file stops.
 */
- (nullable NSString *)pickInGroupNumber:(uint32_t)groupNumber
                               fileIdHex:(NSString *)fileIdHex
                            authorKeyHex:(NSString *)authorKeyHex
                                 inGroup:(BOOL (^)(NSString *member))inGroup
                                   nowMs:(uint64_t)nowMs
    NS_SWIFT_NAME(pick(inGroupNumber:fileIdHex:authorKeyHex:inGroup:nowMs:));

/// Whether the file has a source now, the one a pick would ask.
- (BOOL)hasSourceInGroupNumber:(uint32_t)groupNumber
                     fileIdHex:(NSString *)fileIdHex
                  authorKeyHex:(NSString *)authorKeyHex
                       inGroup:(BOOL (^)(NSString *member))inGroup
                         nowMs:(uint64_t)nowMs
    NS_SWIFT_NAME(hasSource(inGroupNumber:fileIdHex:authorKeyHex:inGroup:nowMs:));

/// The member the file was asked of last, or nil.
- (nullable NSString *)askedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(asked(inGroupNumber:fileIdHex:));

/// Whether no source was left the last time the file looked for one.
- (BOOL)stoppedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(stopped(inGroupNumber:fileIdHex:));

/// The source asked sent nothing for a minute: it gives way to the next.
- (void)silentInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(silent(inGroupNumber:fileIdHex:));

/// A tap, or a source that came: the file is asked again from its first source.
- (void)askedAgainInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(askedAgain(inGroupNumber:fileIdHex:));

/// The files of the group whose source the member is, the author or a holder, that sent no bytes of them with another
/// hash: their ids, upper case.
- (NSArray<NSString *> *)filesOfGroupNumber:(uint32_t)groupNumber memberKeyHex:(NSString *)memberKeyHex
    NS_SWIFT_NAME(files(ofGroupNumber:memberKeyHex:));

/// Whether a BEGIN of the file from `fromKeyHex` is not from the source asked now: it is dropped, so that all the bytes
/// come from one source. A BEGIN of a file nobody was asked for is not.
- (BOOL)notAskedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex fromKeyHex:(NSString *)fromKeyHex
    NS_SWIFT_NAME(notAsked(inGroupNumber:fileIdHex:fromKeyHex:));

/**
 * An assembly of the file was opened for the bytes of `fromKeyHex`: with none here yet they are its alone; with bytes
 * from before, they are its only when they were its already.
 */
- (void)bytesComeInGroupNumber:(uint32_t)groupNumber
                     fileIdHex:(NSString *)fileIdHex
                  authorKeyHex:(NSString *)authorKeyHex
                    fromKeyHex:(NSString *)fromKeyHex
                     bytesHere:(BOOL)bytesHere
    NS_SWIFT_NAME(bytesCome(inGroupNumber:fileIdHex:authorKeyHex:fromKeyHex:bytesHere:));

/// Whether bytes of the file here came from a member other than `memberKeyHex`: they go first.
- (BOOL)otherBytesInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex thanKeyHex:(NSString *)memberKeyHex
    NS_SWIFT_NAME(otherBytes(inGroupNumber:fileIdHex:thanKeyHex:));

/// The bytes of the file here were dropped.
- (void)bytesDroppedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(bytesDropped(inGroupNumber:fileIdHex:));

/// The member all the bytes of the file here came from; nil for none, or bytes of more than one member.
- (nullable NSString *)bytesFromInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(bytesFrom(inGroupNumber:fileIdHex:));

/**
 * All the bytes of the file came and do not have the signed hash: they go, and the member that sent them, when known, is
 * not asked for the file again. Returns that member, or nil.
 */
- (nullable NSString *)wrongBytesInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(wrongBytes(inGroupNumber:fileIdHex:));

/**
 * Whether a BEGIN of the file from `memberKeyHex`, not its author, may be taken as far as this memory says (rule 7):
 * the member is the one asked for the file, and its record said that it holds it. Its BEGIN must say the name, the size
 * and the tail the author's signature covers as well.
 */
- (BOOL)holderAskedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex memberKeyHex:(NSString *)memberKeyHex
    NS_SWIFT_NAME(holderAsked(inGroupNumber:fileIdHex:memberKeyHex:));

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): whether the group's moderation keeps the file of `authorKeyHex`
 * out, as the app reads it before the file is asked for and as a BEGIN of it comes. A file kept out has no source:
 * nothing of it is asked of anyone, and no member that holds it is the one asked (holderAskedInGroupNumber:...). One no
 * longer kept out has its sources of before.
 */
- (void)keptOut:(BOOL)keptOut
  inGroupNumber:(uint32_t)groupNumber
      fileIdHex:(NSString *)fileIdHex
   authorKeyHex:(NSString *)authorKeyHex
    NS_SWIFT_NAME(keptOut(_:inGroupNumber:fileIdHex:authorKeyHex:));

@end

NS_ASSUME_NONNULL_END
