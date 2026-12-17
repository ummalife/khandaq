// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@interface OCTFileTools : NSObject

/**
 * Creates filePath in directory for given fileName. In case if file already exists appends " N" suffix,
 * e.g. "file 2.txt", "file 3.txt".
 *
 * @param directory Directory part of filePath.
 * @param fileName Name of the file to use in path.
 *
 * @return File path to file that does not exist.
 */
+ (nonnull NSString *)createNewFilePathInDirectory:(nonnull NSString *)directory fileName:(nonnull NSString *)fileName;

/**
 * KHANDAQ (0.2.57): as createNewFilePathInDirectory:fileName:, and the name is none `nameIsTaken` says another holds:
 * a download holds its name in its message alone until its last byte is in, with nothing on disk under it.
 *
 * @param directory Directory part of filePath.
 * @param fileName Name of the file to use in path.
 * @param nameIsTaken Whether a name, as it would be in the folder, is held by something not on disk; nil for none.
 *
 * @return File path to file that does not exist and whose name nothing holds.
 */
+ (nonnull NSString *)createNewFilePathInDirectory:(nonnull NSString *)directory
                                          fileName:(nonnull NSString *)fileName
                                       nameIsTaken:(nullable BOOL (^)(NSString *_Nonnull name))nameIsTaken;

/**
 * KHANDAQ (0.2.57): the path for a file that comes in a group, as createNewFilePathInDirectory:fileName: with two more
 * rules. Its name never starts with a dot: each leading dot becomes "_", so the file is never hidden from the person
 * nor from the cleanup of the group's files. And its name is none of `namesInUse`, names in lower case: a message of
 * the group still names that file, even when its bytes are gone, and a new file there would show under that message.
 *
 * @param directory Directory part of filePath.
 * @param fileName Name of the file to use in path.
 * @param namesInUse The names, in lower case, the messages of the group give their files in `directory`.
 *
 * @return File path to file that does not exist and that no message names.
 */
/**
 * KHANDAQ (names, docs/NAMES.md §8): `fileName` without controls, U+FFFD, bidi controls and invisible characters, the
 * edges trimmed: the name a file is stored, typed and shown by.
 */
+ (nonnull NSString *)displaySafeFileName:(nullable NSString *)fileName;

+ (nonnull NSString *)createNewGroupFilePathInDirectory:(nonnull NSString *)directory
                                               fileName:(nonnull NSString *)fileName
                                             namesInUse:(nullable NSSet<NSString *> *)namesInUse;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): keeps the file at `path` out of the iCloud backup, or puts it back
 * in. The mark goes with the file when it is moved: a part that becomes a file is put back in.
 *
 * @return NO when the mark could not be set (no file there).
 */
+ (BOOL)setExcludedFromBackup:(BOOL)excluded atPath:(nonnull NSString *)path;

@end
