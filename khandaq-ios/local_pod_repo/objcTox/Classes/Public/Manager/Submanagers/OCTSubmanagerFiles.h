// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTMessageAbstract;
@class OCTChat;
@class OCTFriend;
@protocol OCTSubmanagerFilesProgressSubscriber;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 8): a friend called off a file of ours the way an earlier Android
 * refuses a file over its cap (OCTLargeFileRules cancelledByTheirLimit...), so its sender says "Their Khandaq takes
 * files up to 200 MB.". Posted on the main thread, once for the file; its userInfo names the friend's public key
 * (kOCTFileOverTheirLimitPublicKeyKey).
 */
FOUNDATION_EXPORT NSNotificationName const kOCTFileOverTheirLimitNotification;
FOUNDATION_EXPORT NSString *const kOCTFileOverTheirLimitPublicKeyKey;

@protocol OCTSubmanagerFiles <NSObject>

/**
 * KHANDAQ (0.2.57): whether a file the friend offers again downloads by itself now, when its message waits for
 * the person's tap. Asked on the main thread with that message once their offer comes back after the connection
 * went; a transfer the person had accepted goes on without asking. nil, or NO: the file waits for the tap.
 */
@property (copy, nonatomic, nullable) BOOL (^reofferAutoAcceptPolicy)(OCTMessageAbstract *__nonnull message);

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): whether a person is blocked on this device, by their
 * public key. A blocked person's ask for a file of ours again is not answered. nil: nobody is.
 */
@property (copy, nonatomic, nullable) BOOL (^friendBlockedPolicy)(NSString *__nonnull publicKey);

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): Download again (acceptFileTransfer:) on a file of a
 * person that no transfer carries asks them to offer it again (packet 164). Whether that ask went and no offer of the
 * file answered it within 30 s: its entry says so, and offers Download again. Until the next tap on it.
 */
- (BOOL)fileWasNotSentAgain:(nonnull OCTMessageAbstract *)message;

/**
 * Send given data to particular chat. After sending OCTMessageAbstract with messageFile will be added to this chat.
 * You can monitor progress using this message.
 *
 * File will be saved in uploaded files directory (see OCTFileStorageProtocol).
 *
 * @param data Data to send.
 * @param fileName Name of the file.
 * @param chat Chat to send data to.
 * @param failureBlock Block that will be called in case of upload failure.
 *     @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *     See OCTSendFileError for all error codes.
 */
- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * Send given file to particular chat. After sending OCTMessageAbstract with messageFile will be added to this chat.
 * You can monitor progress using this message.
 *
 * @param filePath Path of file to upload.
 * @param moveToUploads If YES file will be moved to uploads directory.
 * @param chat Chat to send file to.
 * @param failureBlock Block that will be called in case of upload failure.
 *     @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *     See OCTSendFileError for all error codes.
 */
- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * KHANDAQ (28.11.2026): as sendData:withFileName:toChat:failureBlock:, for a file sent as a reply. `replyHeader` is
 * the header a text reply carries, with an empty body; the file's message keeps it, and the friend gets it in
 * packet 191 each time the file is offered. nil, or one that is not a reply header, sends the file as before.
 */
- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
     replyHeader:(nullable NSString *)replyHeader
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * KHANDAQ (28.11.2026): as sendFileAtPath:moveToUploads:toChat:failureBlock:, for a file sent as a reply (see
 * sendData:withFileName:replyHeader:toChat:failureBlock:).
 */
- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * KHANDAQ (media albums, DESIGN-media-albums.md 2.5): as sendData:withFileName:replyHeader:toChat:failureBlock:, with the
 * Tox file id the file goes with: `fileIdHex`, 64 hex, the item's album tag. Every offer, retry and resume of the file
 * keeps it. nil, or one of another length, lets toxcore choose the id, as before.
 */
- (void)sendData:(nonnull NSData *)data
    withFileName:(nonnull NSString *)fileName
     replyHeader:(nullable NSString *)replyHeader
       fileIdHex:(nullable NSString *)fileIdHex
          toChat:(nonnull OCTChat *)chat
    failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * KHANDAQ (media albums): as sendFileAtPath:moveToUploads:replyHeader:toChat:failureBlock:, with the Tox file id the
 * file goes with (see sendData:withFileName:replyHeader:fileIdHex:toChat:failureBlock:).
 */
- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
             fileIdHex:(nullable NSString *)fileIdHex
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * Accept file transfer.
 *
 * @param message Message with file transfer. Message should be incoming and have OCTMessageFile with
 * fileType OCTMessageFileTypeWaitingConfirmation. Otherwise nothing will happen.
 * @param failureBlock Block that will be called in case of download failure.
 *     @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *     See OCTAcceptFileError for all error codes.
 */
- (void)acceptFileTransfer:(nonnull OCTMessageAbstract *)message
              failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * Cancel file transfer. File transfer can be waiting confirmation or active.
 *
 * @param message Message with file transfer. Message should have OCTMessageFile. Otherwise nothing will happen.
 */
- (BOOL)cancelFileTransfer:(nonnull OCTMessageAbstract *)message error:(NSError *__nullable *__nullable)error;

/**
 * Retry to send file using same OCTMessageAbstract. This message should have Canceled type, otherwise retry will failure.
 *
 * @param message File transfer message to send.
 * @param failureBlock Block that will be called in case of upload failure.
 *     @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *     See OCTSendFileError for all error codes.
 */
- (void)retrySendingFile:(nonnull OCTMessageAbstract *)message
            failureBlock:(nullable void (^)(NSError *__nonnull error))failureBlock;

/**
 * Pause or resume file transfer.
 * - For pausing transfer should be in Loading state or paused by friend, otherwise nothing will happen.
 * - For resuming transfer should be in Paused state and paused by user, otherwise nothing will happen.
 *
 * @param pause Flag notifying of pausing/resuming file transfer.
 * @param message Message with file transfer. Message should have OCTMessageFile.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTFileTransferError for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)pauseFileTransfer:(BOOL)pause
                  message:(nonnull OCTMessageAbstract *)message
                    error:(NSError *__nullable *__nullable)error;

/**
 * Add progress subscriber for given file transfer. Subscriber will receive progress immediately after subscribing.
 * File transfer should be in Loading or Paused state, otherwise subscriber won't be added.
 *
 * @param subscriber Object listening to progress protocol.
 * @param message Message with file transfer. Message should have OCTMessageFile. Otherwise nothing will happen.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTFileTransferError for all error codes.
 *
 * @return YES on success, NO on failure.
 *
 * @warning Subscriber will be stored as weak reference, so it is safe to dealloc it without unsubscribing.
 */
- (BOOL)addProgressSubscriber:(nonnull id<OCTSubmanagerFilesProgressSubscriber>)subscriber
              forFileTransfer:(nonnull OCTMessageAbstract *)message
                        error:(NSError *__nullable *__nullable)error;

/**
 * Remove progress subscriber for given file transfer.
 *
 * @param subscriber Object listening to progress protocol.
 * @param message Message with file transfer. Message should have OCTMessageFile. Otherwise nothing will happen.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTFileTransferError for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)removeProgressSubscriber:(nonnull id<OCTSubmanagerFilesProgressSubscriber>)subscriber
                 forFileTransfer:(nonnull OCTMessageAbstract *)message
                           error:(NSError *__nullable *__nullable)error;

/**
 * KHANDAQ: periodically retry every pending outgoing file (left WaitingConfirmation because the
 * recipient was offline at send time) for all currently-connected friends. Mirrors the text
 * delivery watchdog so voice notes / photos queued offline actually deliver once the peer returns,
 * instead of relying solely on the one-shot friend-connection-status notification (which races).
 */
- (void)resendPendingOutgoingFilesToAllOnlineFriends;

/**
 * KHANDAQ (task 10, power P3): resendPendingOutgoingFilesToAllOnlineFriends for one connected friend: the files of ours
 * that wait for them go again (OCTSubmanagerChats tickDeliveryWatchdogForMsgV3Friends).
 */
- (void)resendPendingOutgoingFilesToFriend:(nonnull OCTFriend *)friend NS_SWIFT_NAME(resendPendingOutgoingFiles(to:));

@end
