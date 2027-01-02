// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/** The first bytes of a file sealed under a space's key. */
extern NSString *const kOCTSpaceFilesMagic;
/** The plain bytes of each sealed chunk but the last. */
extern const NSUInteger kOCTSpaceFilesChunkSize;

/**
 * KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1, F12): the files of the second space, sealed under its key.
 *
 * A sealed file is `KHQFILE1`, a version byte, three zero bytes, the chunk size (4 bytes, big-endian) and a random file
 * id of 16 bytes (32 bytes in all); then the plain bytes in chunks of the chunk size, each sealed with
 * XChaCha20-Poly1305 under the key, its nonce the file id and the chunk's index (8 bytes, big-endian), its associated
 * data the 32 bytes before it, the index and a byte that says whether it is the last chunk. A file cut short, a chunk
 * moved or one of another file does not open. Any range of it can be read by itself.
 *
 * While a space is open (openSpaceWithKey:root:plainDirectory:) a file of it is read in memory (dataOfFileAtPath:,
 * readRangeOfFileAtPath:offset:length:, which the previews, the players and the video's resource loader use), and
 * written to disk plain only when it has to be a file: a viewer's copy (copyPathForPath:, Complete, made when the
 * person opens or shares that file and removed when the viewer closes) or a transfer's (transferPathForPath:,
 * CompleteUnlessOpen, so that a transfer goes on while the phone locks). Both go when the space closes. The writers
 * seal what they keep: a download or an upload as it lands in the space's folder (sealFileAtPath:toPath:keepPlainCopy:),
 * anything else by sweepFolder when the space opens and closes. Without an open space every method reads and moves
 * files as they are, so the main space is not touched.
 */
@interface OCTSpaceFiles : NSObject

/**
 * The space open now: its file key (32 bytes), its folder, and the folder where plain copies are kept while it is open.
 * The key is copied; closeSpace overwrites the copy.
 */
+ (void)openSpaceWithKey:(NSData *)key root:(NSString *)root plainDirectory:(NSString *)plainDirectory;

/** The space closed: its key overwritten and forgotten, its plain copies removed. */
+ (void)closeSpace;

/** Whether a space is open. */
+ (BOOL)isActive;

/** Whether `path` lies in the open space's folder. NO without an open space. */
+ (BOOL)isInSpace:(NSString *)path NS_SWIFT_NAME(isInSpace(_:));

/**
 * A viewer's plain copy of a sealed file of the open space (QuickLook, the share sheet, another app): made now with the
 * file protection Complete, in the space's temporary folder; removeCopyOfPath: takes it when the viewer closes. `path`
 * itself for any other file; nil when a sealed file does not open.
 */
+ (nullable NSString *)copyPathForPath:(nullable NSString *)path NS_SWIFT_NAME(copyPath(forPath:));

/** The viewer's copy of `path` removed. */
+ (void)removeCopyOfPath:(nullable NSString *)path NS_SWIFT_NAME(removeCopy(ofPath:));

/**
 * A transfer's plain copy of a sealed file of the open space (CompleteUnlessOpen: the transfer goes on while the phone
 * locks); `path` itself for any other file; nil when a sealed file does not open. It goes when the space closes.
 */
+ (nullable NSString *)transferPathForPath:(nullable NSString *)path NS_SWIFT_NAME(transferPath(forPath:));

/** The plain size of the file at `path`, opened or not: a sealed file's from its length; -1 when there is none. */
+ (int64_t)plainSizeOfFileAtPath:(NSString *)path NS_SWIFT_NAME(plainSizeOfFile(atPath:));

/** Plain bytes of the file at `path`, from `offset`, at most `length`; nil when a sealed one does not open. */
+ (nullable NSData *)readRangeOfFileAtPath:(NSString *)path offset:(uint64_t)offset length:(NSUInteger)length
    NS_SWIFT_NAME(readRangeOfFile(atPath:offset:length:));

/** All the plain bytes of the file at `path`, in memory; nil when it is not there or a sealed one does not open. */
+ (nullable NSData *)dataOfFileAtPath:(NSString *)path NS_SWIFT_NAME(data(ofFileAtPath:));

/**
 * A plain file kept in the open space's folder at `destination`, sealed: written beside it and moved over, the plain
 * file removed, or, with keepPlainCopy, moved to be the transfer's copy (an upload reads it). Without an open space, or
 * for a destination outside its folder, the file is only moved. NO when nothing was written; the plain file stays then.
 */
+ (BOOL)sealFileAtPath:(NSString *)source toPath:(NSString *)destination keepPlainCopy:(BOOL)keepPlainCopy;

/** A plain file in the open space's folder sealed where it is. YES when it is sealed now (or was already). */
+ (BOOL)sealInPlace:(NSString *)path NS_SWIFT_NAME(sealInPlace(_:));

/**
 * Every plain file in the open space's folder sealed, but those `skipNames` names (whose own encryption keeps them:
 * the Tox save, the database, key.bin, the settings) and anything under a folder of those names, and at the top of the
 * folder what is kept with the history of a database of those names (OCTKeepHistory, docs/KEEP-HISTORY.md): a start
 * reads it as it was written. The number sealed.
 */
+ (NSUInteger)sweepFolderSkipping:(NSSet<NSString *> *)skipNames;

/**
 * Where the bytes of a file still coming are kept when it goes to `path` in the open space's folder: its temporary
 * folder, so that nothing plain is left in its folder when the space closes or the app ends; nil for any other path.
 */
+ (nullable NSString *)partialFolderForPath:(NSString *)path;

/** Whether the file at `path` starts as a sealed file does. */
+ (BOOL)isSealedFileAtPath:(NSString *)path NS_SWIFT_NAME(isSealedFile(atPath:));

/** The removal of a file the space keeps: its plain copy goes with it. */
+ (void)removeFileAtPath:(NSString *)path;

// MARK: - The format, for the tests

/** `source` sealed into `destination` under `key` (written beside it and moved over). NO on any failure. */
+ (BOOL)sealFile:(NSString *)source into:(NSString *)destination key:(NSData *)key;

/** `source` opened into `destination` under `key`. NO when it is not a sealed file or any chunk does not open. */
+ (BOOL)openFile:(NSString *)source into:(NSString *)destination key:(NSData *)key;

@end

NS_ASSUME_NONNULL_END
