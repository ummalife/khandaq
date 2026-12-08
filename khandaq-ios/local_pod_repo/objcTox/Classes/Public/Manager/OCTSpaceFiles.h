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
 * moved or one of another file does not open.
 *
 * While a space is open (openSpaceWithKey:root:plainDirectory:) every reader gets a file it can read through
 * readablePathForPath: a sealed file under the space's folder is opened once into a plain copy in the space's
 * temporary folder, which goes when the space closes (3.1 caches and temporary files; 9.9). The writers seal what they
 * keep: a download or an upload as it lands in the space's folder (sealFileAtPath:toPath:keepPlainCopy:), anything
 * else by sweepFolder when the space opens and closes. Without an open space every method leaves paths as they are, so
 * the main space is not touched.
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
 * The path a reader opens for `path`: a plain copy, made now when there is none, for a sealed file in the open space's
 * folder; `path` itself for anything else, or when the file does not open.
 */
+ (nullable NSString *)readablePathForPath:(nullable NSString *)path;

/**
 * A plain file kept in the open space's folder at `destination`, sealed: written beside it and moved over, the plain
 * file removed, or, with keepPlainCopy, moved to be the plain copy readers get. Without an open space, or for a
 * destination outside its folder, the file is only moved. NO when nothing was written; the plain file stays then.
 */
+ (BOOL)sealFileAtPath:(NSString *)source toPath:(NSString *)destination keepPlainCopy:(BOOL)keepPlainCopy;

/** A plain file in the open space's folder sealed where it is. YES when it is sealed now (or was already). */
+ (BOOL)sealInPlace:(NSString *)path NS_SWIFT_NAME(sealInPlace(_:));

/**
 * Every plain file in the open space's folder sealed, but those `skipNames` names (whose own encryption keeps them:
 * the Tox save, the database, key.bin, the settings) and anything under a folder of those names. The number sealed.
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
