// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxConstants.h"

/**
 * Maximum avatar size as defined in
 * https://tox.gitbooks.io/tox-client-standard/content/user_identification/avatar.html
 */
static const OCTToxFileSize kOCTManagerMaxAvatarSize = 65536;

typedef NS_ENUM(NSInteger, OCTFetchRequestType) {
    OCTFetchRequestTypeFriend,
    OCTFetchRequestTypeFriendRequest,
    OCTFetchRequestTypeChat,
    OCTFetchRequestTypeCall,
    OCTFetchRequestTypeMessageAbstract,
    OCTFetchRequestTypeGroupPeer,
    /// KHANDAQ (task 19 B): the marks of the chat list (OCTChatBadge).
    OCTFetchRequestTypeChatBadge,
};

typedef NS_ENUM(NSInteger, OCTMessageFileType) {
    /**
     * File is incoming and is waiting confirmation of user to be downloaded.
     * Please start loading or cancel it with <<placeholder>> method.
     */
    OCTMessageFileTypeWaitingConfirmation,

    /**
     * File is downloading or uploading.
     */
    OCTMessageFileTypeLoading,

    /**
     * Downloading or uploading of file is paused.
     */
    OCTMessageFileTypePaused,

    /**
     * Downloading or uploading of file was canceled.
     */
    OCTMessageFileTypeCanceled,

    /**
     * File is fully loaded.
     * In case of incoming file now it can be shown to user.
     */
    OCTMessageFileTypeReady,
};

typedef NS_ENUM(NSInteger, OCTMessageFilePausedBy) {
    /**
     * File transfer isn't paused.
     */
    OCTMessageFilePausedByNone = 0,

    /**
     * File transfer is paused by user.
     */
    OCTMessageFilePausedByUser = 1 << 0,

    /**
     * File transfer is paused by friend.
     */
    OCTMessageFilePausedByFriend = 1 << 1,

    /**
     * KHANDAQ (0.2.57): a 1:1 transfer that was under way (ours offered, theirs accepted) when the friend
     * connection went. It waits, fileType WaitingConfirmation and no live file number, and goes on by itself
     * from where it stopped once the friend is back: we offer the same file id again, or they do and this
     * side seeks to the bytes it has before accepting. On a canceled incoming file it means the person
     * cancelled it while nothing was live, so the next offer of it is refused. KHANDAQ (MED-16): on a member's
     * group file under way (Loading), its sender is not in the group: the file waits for them with what came,
     * and goes on by itself once they are back.
     */
    OCTMessageFilePausedByConnection = 1 << 2,

    /**
     * KHANDAQ (task 14): no pause. A file of ours, cancelled, that a person called off: the user here, or the friend
     * on their side, as the desktop marks it (CANCELED, not BROKEN). A cancelled file of ours without it failed, and
     * Send again of an album offers it; one cancelled before the mark was kept has none, and counts as failed. Only
     * on a cancelled file of ours: sending it again clears it.
     */
    OCTMessageFilePausedByUserCancel = 1 << 3,

    /**
     * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): no pause. An incoming group file that was under way when the
     * app was closed, cancelled at the next start (nothing of a group file is kept across a start on iOS): its entry
     * says so. Asking for it again clears it.
     */
    OCTMessageFilePausedByAppClosed = 1 << 4,

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): no pause, and nothing of its entry shows
     * it. A member's row of the history of a file in chunks that waits (WaitingConfirmation), kept back by the downloads
     * setting, by its member hidden here, or by no source of its bytes in the group: it asks for its bytes by itself
     * once they let it, under the count of the rows of the history of its chat that come, when it is drawn or its
     * author or a source of it comes, after a start too. A row without it waits for a tap. Asking for it, a stop, the
     * count refusing it and its bytes here whole clear it.
     */
    OCTMessageFilePausedByKeptBack = 1 << 5,
};

typedef NS_ENUM(NSInteger, OCTMessageCallEvent) {
    /**
     * Call was answered.
     */
    OCTMessageCallEventAnswered,

    /**
     * Call was unanswered.
     */
    OCTMessageCallEventUnanswered,
};

typedef NS_ENUM(NSInteger, OCTCallStatus) {
    /**
     * Call is currently ringing.
     */
    OCTCallStatusRinging,

    /**
     * Call is currently dialing a chat.
     */
    OCTCallStatusDialing,

    /**
     * Call is currently active in session.
     */
    OCTCallStatusActive,
};

typedef NS_OPTIONS(NSInteger, OCTCallPausedStatus) {
    /**
     * Call is not paused
     */
    OCTCallPausedStatusNone = 0,

    /**
     * Call is paused by the user
     */
    OCTCallPausedStatusByUser = 1 << 0,

    /**
     * Call is paused by friend
     */
    OCTCallPausedStatusByFriend = 1 << 1,
};

extern NSString *const kOCTManagerErrorDomain;

/**
 * KHANDAQ (names, docs/NAMES.md §3.3): the check an own name goes through before toxcore or the profile keeps it: the
 * profile's name (OCTSubmanagerUser), your name in a group (setGroupSelfPeerName:forChat:error:) and the alias you give a
 * contact (changeFriend:nickname:). The app installs validate_own_name: it gives back the name to keep, normalized, or
 * nil for a name that breaks a rule, which the setters then refuse with OCTOwnNameErrorRefused. With none installed
 * every name goes through as before.
 */
typedef NSString *_Nullable (^OCTOwnNameValidator)(NSString *_Nonnull name);

typedef NS_ENUM(NSInteger, OCTOwnNameError) {
    /**
     * The name breaks a rule of an own name (kOCTManagerErrorDomain).
     */
    OCTOwnNameErrorRefused = 1001,
};

extern void OCTSetOwnNameValidator(OCTOwnNameValidator _Nullable validator);

/**
 * The name to keep of `name`: what the installed validator gives back, `name` itself with none installed, nil when the
 * validator refuses it.
 */
extern NSString *_Nullable OCTValidatedOwnName(NSString *_Nullable name);

typedef NS_ENUM(NSInteger, OCTManagerInitError) {
    /**
     * Cannot create symmetric key from given passphrase.
     */
    OCTManagerInitErrorPassphraseFailed,

    /** ---------------------------------------- */

    /**
     * Cannot copy tox save at `importToxSaveFromPath` path.
     */
    OCTManagerInitErrorCannotImportToxSave,

    /** ---------------------------------------- */

    /**
     * Cannot create encryption key.
     */
    OCTManagerInitErrorDatabaseKeyCannotCreateKey,

    /**
     * Cannot read encryption key.
     */
    OCTManagerInitErrorDatabaseKeyCannotReadKey,

    /**
     * Old unencrypted database was found and migration attempt was made. However migration failed for some reason.
     *
     * You can check NSLocalizedDescriptionKey and NSLocalizedFailureReasonErrorKey for more info.
     */
    OCTManagerInitErrorDatabaseKeyMigrationToEncryptedFailed,

    /**
     * Cannot decrypt database key file.
     * Some input data was empty.
     */
    OCTManagerInitErrorDatabaseKeyDecryptNull,

    /**
     * Cannot decrypt database key file.
     * The input data is missing the magic number (i.e. wasn't created by this module, or is corrupted).
     */
    OCTManagerInitErrorDatabaseKeyDecryptBadFormat,

    /**
     * Cannot decrypt database key file.
     * The encrypted byte array could not be decrypted. Either the data was corrupt or the password/key was incorrect.
     */
    OCTManagerInitErrorDatabaseKeyDecryptFailed,

    /** ---------------------------------------- */

    /**
     * Cannot decrypt tox save file.
     * Some input data was empty.
     */
    OCTManagerInitErrorToxFileDecryptNull,

    /**
     * Cannot decrypt tox save file.
     * The input data is missing the magic number (i.e. wasn't created by this module, or is corrupted).
     */
    OCTManagerInitErrorToxFileDecryptBadFormat,

    /**
     * Cannot decrypt tox save file.
     * The encrypted byte array could not be decrypted. Either the data was corrupt or the password/key was incorrect.
     */
    OCTManagerInitErrorToxFileDecryptFailed,

    /** ---------------------------------------- */

    /**
     * Cannot create tox.
     * Unknown error occurred.
     */
    OCTManagerInitErrorCreateToxUnknown,

    /**
     * Cannot create tox.
     * Was unable to allocate enough memory to store the internal structures for the Tox object.
     */
    OCTManagerInitErrorCreateToxMemoryError,

    /**
     * Cannot create tox.
     * Was unable to bind to a port. This may mean that all ports have already been bound,
     * e.g. by other Tox instances, or it may mean a permission error.
     */
    OCTManagerInitErrorCreateToxPortAlloc,

    /**
     * Cannot create tox.
     * proxyType was invalid.
     */
    OCTManagerInitErrorCreateToxProxyBadType,

    /**
     * Cannot create tox.
     * proxyAddress had an invalid format or was nil (while proxyType was set).
     */
    OCTManagerInitErrorCreateToxProxyBadHost,

    /**
     * Cannot create tox.
     * proxyPort was invalid.
     */
    OCTManagerInitErrorCreateToxProxyBadPort,

    /**
     * Cannot create tox.
     * The proxy host passed could not be resolved.
     */
    OCTManagerInitErrorCreateToxProxyNotFound,

    /**
     * Cannot create tox.
     * The saved data to be loaded contained an encrypted save.
     */
    OCTManagerInitErrorCreateToxEncrypted,

    /**
     * Cannot create tox.
     * The data format was invalid. This can happen when loading data that was
     * saved by an older version of Tox, or when the data has been corrupted.
     * When loading from badly formatted data, some data may have been loaded,
     * and the rest is discarded. Passing an invalid length parameter also
     * causes this error.
     */
    OCTManagerInitErrorCreateToxBadFormat,

    /** ---------------------------------------- */

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md): a newer version of the app wrote the profile's database. Nothing of the profile
     * was touched; a version that knows its schema opens it.
     */
    OCTManagerInitErrorDatabaseNewerThanApp,

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md): the profile's database cannot be reached now (no access to the file, the file
     * open elsewhere, a lock of another version). Nothing of the profile was touched; NSUnderlyingErrorKey holds the
     * error of the open.
     */
    OCTManagerInitErrorDatabaseUnavailable,
};

typedef NS_ENUM(NSInteger, OCTSetUserAvatarError) {
    /**
     * User avatar size is too big. It should be <= kOCTManagerMaxAvatarSize.
     */
    OCTSetUserAvatarErrorTooBig,
};

typedef NS_ENUM(NSInteger, OCTSendFileError) {
    /**
     * Internal error occured while sending file.
     * Check logs for more info.
     */
    OCTSendFileErrorInternalError,

    /**
     * Cannot read file.
     */
    OCTSendFileErrorCannotReadFile,

    /**
     * Cannot save send file to uploads folder.
     */
    OCTSendFileErrorCannotSaveFileToUploads,

    /**
     * Friend to send file to was not found.
     */
    OCTSendFileErrorFriendNotFound,

    /**
     * Friend is not connected at the moment.
     */
    OCTSendFileErrorFriendNotConnected,

    /**
     * Filename length exceeded kOCTToxMaxFileNameLength bytes.
     */
    OCTSendFileErrorNameTooLong,

    /**
     * Too many ongoing transfers. The maximum number of concurrent file transfers
     * is 256 per friend per direction (sending and receiving).
     */
    OCTSendFileErrorTooMany,

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the file is over the one cap of a file, 2 GiB
     * (kOCTLargeFileCapBytes). Nothing of it was copied or offered.
     */
    OCTSendFileErrorTooLarge,
};

typedef NS_ENUM(NSInteger, OCTAcceptFileError) {
    /**
     * Internal error occured while sending file.
     * Check logs for more info.
     */
    OCTAcceptFileErrorInternalError,

    /**
     * File is not available for writing.
     */
    OCTAcceptFileErrorCannotWriteToFile,

    /**
     * Friend to send file to was not found.
     */
    OCTAcceptFileErrorFriendNotFound,

    /**
     * Friend is not connected at the moment.
     */
    OCTAcceptFileErrorFriendNotConnected,

    /**
     * Wrong message specified (with no friend, no file or not waiting for confirmation).
     */
    OCTAcceptFileErrorWrongMessage,
};

typedef NS_ENUM(NSInteger, OCTFileTransferError) {
    /**
     * Wrong message specified (with no file).
     */
    OCTFileTransferErrorWrongMessage,
};
