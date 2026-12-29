// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"
#import "OCTToxConstants.h"
#import "OCTManagerConstants.h"

/**
 * Message that contains file, that has been send/received. Represents pending, canceled and loaded files.
 *
 * Please note that all properties of this object are readonly.
 * You can change some of them only with appropriate method in OCTSubmanagerObjects.
 */
@interface OCTMessageFile : OCTObject

/**
 * The current state of file.
 */
@property OCTMessageFileType fileType;

/**
 * In case if fileType is equal to OCTMessageFileTypePaused this property will contain information
 * by whom file transfer was paused.
 */
@property OCTMessageFilePausedBy pausedBy;

/**
 * Size of file in bytes.
 */
@property OCTToxFileSize fileSize;

/**
 * Name of the file as specified by sender. Note that actual fileName in path
 * may differ from this fileName.
 */
@property (nullable) NSString *fileName;

/**
 * Uniform Type Identifier of file.
 */
@property (nullable) NSString *fileUTI;

/**
 * NGC group file message id (32-byte hash as hex). Used for dedup and progress tracking.
 */
@property (nullable) NSString *groupMsgIdHashHex;

/**
 * KHANDAQ (#192): symmetric tox file_id (32-byte, as uppercase hex) for a 1:1 transfer. Both peers
 * read the identical value via tox_file_get_file_id, so it anchors reactions on files/media/voice.
 */
@property (nullable) NSString *fileIdHex;

/**
 * Transfer progress for NGC group files (0.0 – 1.0). Meaningful while fileType is Loading.
 */
@property float groupTransferProgress;

/**
 * KHANDAQ (#82): frozen sender display name for incoming NGC group FILE messages, resolved by
 * STABLE pubkey at receipt (mirrors OCTMessageText.groupPeerName). Without it the sender label was
 * resolved from the volatile groupSenderPeerId at render time and changed after peers reshuffled on
 * reconnect/restart. nil for outgoing/legacy rows.
 */
@property (nullable) NSString *groupPeerName;

/**
 * KHANDAQ (#82): stable LOWERCASE pubkey hex of the file sender, frozen at receipt. Allows
 * re-resolving the name later if the roster is known, and keys identity across volatile peer-id reuse.
 */
@property (nullable) NSString *groupSenderPubkey;

/**
 * Indicate if message is delivered. Actual only for outgoing group files (after send completes).
 */
@property BOOL isDelivered;

/**
 * Count of hist-sync confirmations for outgoing group files.
 */
@property int32_t groupSyncConfirmations;

@property (nullable) NSString *groupSyncPeerKey1;
@property (nullable) NSString *groupSyncPeerKey2;
@property (nullable) NSString *groupSyncPeerKey3;

/**
 * KHANDAQ (0.2.57): bytes of a 1:1 transfer that had moved when the friend connection went, for the bar
 * of a file waiting for the connection (pausedBy OCTMessageFilePausedByConnection): what we had sent, or
 * what this side has kept of theirs. 0 otherwise.
 */
@property OCTToxFileSize transferredBytes;

/**
 * KHANDAQ (28.11.2026): the reply this file was sent as, a voice note or a photo that answers a message: the
 * header a text reply carries, with an empty body ("[KQ|...]\n<preview>\n[KQ/end]\n"). Our own file keeps the
 * one it went with; a file that came takes the one its sender's packet 191 (one to one) or 0x45 (group) named it
 * with. nil for a file that answers nothing.
 */
@property (nullable) NSString *replyHeader;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rules 5 and 11; schema 56): on a member's file whose
 * record (02 53) its author's signature proved (OCTGroupFileRecord), what that signature covers and is: the time it
 * signed (the 8 bytes of the record, as Android keeps them in a long), the hash of the whole file, the 64 bytes of the
 * signature, the hash of the tail of the file's BEGIN, and that tail as it came (nil when the record withheld it or the
 * file has none). Bytes of the file that come later go into the row only with that hash and the size it signed.
 * KHANDAQ (GRP-28, rules 2 and 3): the same on a file of ours, as its 02 52 signed it, and on a member's file whose BEGIN
 * or 01 11 came live with a 02 52 that verified, with the tail of that BEGIN; bytes of such a file with another hash
 * drop it. KHANDAQ (GRP-28, rule 5): on a member's row of the history whose record proved nothing, fileTailSha256 and
 * fileTail are what that record, or later its author's own BEGIN, said of the tail: no proof, the row's drawing alone
 * reads them, and fileSha256, fileSig and fileSigTs are nil and 0. All five are nil and 0 on every other row.
 */
@property int64_t fileSigTs;
@property (nullable) NSData *fileSha256;
@property (nullable) NSData *fileSig;
@property (nullable) NSData *fileTailSha256;
@property (nullable) NSData *fileTail;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4; schema 60): on a member's file whose caption came in the fields of
 * a BEGIN or of the tail of a record, the hash of the bytes it came in (OCTBeginCaption tailSha256): its rows are
 * written once, and a later BEGIN or record of the file writes nothing. nil on every other row.
 */
@property (nullable) NSData *beginCaptionTail;

/**
 * KHANDAQ (review of PR #283): whether `header` goes beside a file as its reply (packets 191 and 0x45): a reply header
 * with an empty body that ends exactly with "[KQ/end]\n", of 1..1300 bytes of UTF-8. A file sent with any other goes
 * without a reply.
 */
+ (BOOL)isReplyHeader:(nullable NSString *)header;

/**
 * Path of file on disk. If you need fileName to show to user please use
 * `fileName` property. filePath has it's own random fileName.
 *
 * In case of incoming file filePath will have value only if fileType is OCTMessageFileTypeReady
 */
- (nullable NSString *)filePath;

/**
 * KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): the path of the file as it is kept, as `filePath` gives it. In the
 * second space the file is sealed under the space's key there, and a reader reads it through OCTSpaceFiles.
 */
- (nullable NSString *)storedFilePath;

// Properties and methods below are for internal use.
// Do not use them or rely on them. They may change in any moment.

@property int internalFileNumber;
@property (nullable) NSString *internalFilePath;
- (void)internalSetFilePath:(nullable NSString *)path;

@end

RLM_ARRAY_TYPE(OCTMessageFile)
