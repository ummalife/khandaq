// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxDelegate.h"
#import "OCTToxConstants.h"

@class OCTToxOptions;
@class OCTFriendKeepalive;

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): posted on the main queue after watchFriendsAfterReturn,
 * the first time a packet of a friend counts and the first time toxcore drops the friend's link. The object is the
 * OCTTox; userInfo holds kOCTToxAfterReturnFriendNumberKey, the friend's number, kOCTToxAfterReturnDroppedKey, YES
 * for the drop and NO for a packet, and kOCTToxAfterReturnWatchKey, the number of the watch it is of, all NSNumber.
 */
extern NSString *const kOCTToxFriendAfterReturnNotification;
extern NSString *const kOCTToxAfterReturnFriendNumberKey;
extern NSString *const kOCTToxAfterReturnDroppedKey;
extern NSString *const kOCTToxAfterReturnWatchKey;

@interface OCTTox : NSObject

@property (weak, nonatomic) id<OCTToxDelegate> delegate;

/**
 * Indicates if we are connected to the DHT.
 */
@property (assign, nonatomic, readonly) OCTToxConnectionStatus connectionStatus;

/**
 * Our address.
 *
 * Address for Tox as a hex string. Address is kOCTToxAddressLength length and has following format:
 * [publicKey (32 bytes, 64 characters)][nospam number (4 bytes, 8 characters)][checksum (2 bytes, 4 characters)]
 */
@property (strong, nonatomic, readonly) NSString *userAddress;

/**
 * Our Tox Public Key (long term public key) of kOCTToxPublicKeyLength.
 */
@property (strong, nonatomic, readonly) NSString *publicKey;

/**
 * Our secret key of kOCTToxSecretKeyLength.
 */
@property (strong, nonatomic, readonly) NSString *secretKey;

/**
 * Client's nospam part of the address. Any 32 bit unsigned integer.
 */
@property (assign, nonatomic) OCTToxNoSpam nospam;

/**
 * Client's capabilities. A 64 bit unsigned integer.
 */
@property (nonatomic, readonly) OCTToxCapabilities capabilities;

/**
 * Client's user status.
 */
@property (assign, nonatomic) OCTToxUserStatus userStatus;

#pragma mark -  Class methods

/**
 * Return toxcore version in format X.Y.Z, where
 * X - The major version number. Incremented when the API or ABI changes in an incompatible way.
 * Y - The minor version number. Incremented when functionality is added without breaking the API or ABI.
 * Set to 0 when the major version number is incremented.
 * Z - The patch or revision number. Incremented when bugfixes are applied without changing any functionality or API or ABI.
 */
+ (NSString *)version;

/**
 * The major version number of toxcore. Incremented when the API or ABI changes in an incompatible way.
 */
+ (NSUInteger)versionMajor;

/**
 * The minor version number of toxcore. Incremented when functionality is added without breaking the API or ABI.
 * Set to 0 when the major version number is incremented.
 */
+ (NSUInteger)versionMinor;

/**
 * The patch or revision number of toxcore. Incremented when bugfixes are applied without changing any functionality or API or ABI.
 */
+ (NSUInteger)versionPatch;

#pragma mark -  Lifecycle

/**
 * Creates new Tox object with configuration options and loads saved data.
 *
 * @param options Configuration options.
 * @param data Data load Tox from previously stored by `-save` method. Pass nil if there is no saved data.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorInitCode for all error codes.
 *
 * @return New instance of Tox or nil if fatal error occured during loading.
 *
 * @warning If loading failed or succeeded only partially, the new or partially loaded instance is returned and
 * an error is set.
 */
- (instancetype)initWithOptions:(OCTToxOptions *)options savedData:(NSData *)data error:(NSError **)error;

/**
 * Saves Tox into NSData.
 *
 * @return NSData with Tox save.
 */
- (NSData *)save;

/**
 * KHANDAQ (NET-02, docs/NETWORK.md rule 48): YES holds the network, for a proxy switched on that cannot be used: -start
 * makes the queue of the core but never runs its loop, and -iterateOnce does nothing, so toxcore opens no connection
 * (with UDP off it has no socket either). A group left meanwhile stays in the save until the core runs. Set it before
 * -start; NO by default.
 */
@property (assign, atomic) BOOL networkHeld;

/**
 * Starts the main loop of the Tox on it's own unique queue.
 *
 * @warning Tox won't do anything without calling this method.
 */
- (void)start;

/**
 * Stops the main loop of the Tox.
 */
- (void)stop;

/**
 * Runs a block on the same serial queue as tox_iterate.
 */
- (void)performBlockOnToxQueue:(void (^)(void))block;

/**
 * Runs a block synchronously on the tox_iterate queue (safe for tox_file_send_chunk).
 *
 * KHANDAQ (task 48, 24.12.2026): our own name, status message and status are written and read on the thread that
 * asks; the friend list is written in blocks of the tox queue; what tox_iterate writes is read in one block of it, and
 * our own writes of such a value (our name in a group, a group's topic and password) are made in blocks of it.
 */
- (void)performSyncBlockOnToxQueue:(void (^)(void))block;

/**
 * KHANDAQ (QA live, F11): runs one tox_iterate now, on the tox_iterate queue (inline when already on it), as the
 * main loop does. toxcore deletes a group it was asked to leave only on its next iterate and saves it until then:
 * a caller that saves, or joins the same group again, right after a leave runs this first.
 */
- (void)iterateOnce;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1 and 4.2): what the keepalive (185) of each friend said since their link came
 * up, and when it came up, as the loop of this tox saw them; the loop sends ours. Any thread.
 */
@property (strong, nonatomic, readonly, nonnull) OCTFriendKeepalive *keepalive;

/**
 * Reset the offline rebootstrap timer so the next iterate pass can rebootstrap sooner.
 */
- (void)resetOfflineRebootstrapTimer;

/**
 * KHANDAQ (RU wave 1): runs on the tox_iterate queue while we are offline, every 8 s with ±30 % jitter, after a
 * 3 s grace at start or the last resetOfflineRebootstrapTimer. The bootstrap submanager sets it to a pass over the
 * fast set of nodes.json; while it is nil, nothing is bootstrapped there.
 */
@property (copy, atomic, nullable) void (^offlineRebootstrapHandler)(void);

/**
 * KHANDAQ (task 10, power P5): YES while the app is in the background with no call and no file transfer; the app sets
 * it whenever it goes to the background, wakes there or comes to the front. While YES, tox_iterate runs every
 * kOCTToxIdleIterationIntervalMs (toxcore's own interval when longer), but at toxcore's pace for kOCTToxEventHoldMs
 * after each event the core reports (any callback but the log and a group's; a member's text only by the app's rule,
 * PWR-01 step 4), and setting it keeps that hold (PWR-01, 16.12.2026;
 * before, an event held toxcore's pace until the next wake, and setting it forgot the event). Set to NO, toxcore's
 * pace comes at once: the timer is set again then, not after what is left of the idle gap. NO (the default): always
 * at toxcore's pace.
 */
@property (assign, atomic) BOOL idleIterationAllowed;

/**
 * KHANDAQ (PWR-01, 16.12.2026): holds toxcore's pace kOCTToxEventHoldMs from now, as an event of the core does, and
 * sets the timer again at once. The app does so as the chat list becomes the only screen (IdleIterationPolicy).
 */
- (void)holdToxcorePace;

/**
 * KHANDAQ (task 10, power P5): the gap to the next run of tox_iterate now, in ms (OCTToxIterationIntervalMs). On the
 * tox_iterate queue, or before start.
 */
- (uint32_t)iterationIntervalMs;

/**
 * KHANDAQ (RU wave 1): toxcore's report of the TCP relays it has connected (tox_get_all_tcp_relays): "port=... ip=..."
 * lines, those of our own connections under "FRS:", those of group chats under "GRP:". Call it on the tox_iterate
 * queue (performBlockOnToxQueue:).
 */
- (nonnull NSString *)connectedTCPRelaysReport;

/**
 * KHANDAQ (RU wave 1): how tox_iterate has run, now, for the log of a push wake. Call it on the tox_iterate queue
 * (performBlockOnToxQueue:).
 */
- (OCTToxIterateTimes)iterateTimes;

/**
 * KHANDAQ (wave 2, C2; docs/NETWORK.md rules 16 to 18): toxcore drops each TCP relay of our own connections that stalled
 * 2 times within 600 s and through which no friend is online, gives each free onion slot to a connected relay that
 * never stalled, and has every connected relay pinged at the next tox_iterate (tox_khandaq_drop_stalled_tcp_relays).
 * The relays of group chats are not touched. Call it on the tox_iterate queue (performBlockOnToxQueue:).
 *
 * @return The keys of the relays it dropped, in toxcore's order, in upper-case hex as publicKey and nodes.json give
 *         keys: every one of them, as many as toxcore's report of its relays can list (connectedTCPRelaysReport).
 */
- (nonnull NSArray<NSString *> *)dropStalledTCPRelays;

/**
 * KHANDAQ (wave 2, C2; docs/NETWORK.md rule 19): toxcore forgets the stalls of every relay of our own connections,
 * counts none for the next 60 s, and has every connected relay pinged at the next tox_iterate
 * (tox_khandaq_forget_tcp_relay_stalls). The forget is made once more right after the next tox_iterate, so that after
 * the loop stood still the 60 s count from toxcore's time after the pause. Call it on the tox_iterate queue
 * (performBlockOnToxQueue:).
 */
- (void)forgetTCPRelayStalls;

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): the app came back to the screen after more than 30 s,
 * and what toxcore last said of each friend is as old as the time away. A packet of a friend counts once the first
 * tox_iterate to begin after this call has ended: a message, a read receipt or a lossless packet (the keepalive,
 * 185, among them), or, for 32 s on toxcore's clock, the alive packet that the toxcore of every client sends each
 * friend it is linked with every 8 to 9 s. What that tox_iterate takes waited in the sockets through the time away:
 * sent before the return, by a friend who may have gone since, it does not count. toxcore dropping a friend's link
 * counts from this call on. The first of each, for each friend, is told (kOCTToxFriendAfterReturnNotification).
 * What an earlier watch noted is forgotten. Returns the number of this watch, 1 for the first: a notification of an
 * earlier one may still be on its way to the main queue. Any thread.
 */
- (NSUInteger)watchFriendsAfterReturn;

/// KHANDAQ (rule 69): a packet of the friend counted since the last watchFriendsAfterReturn.
- (BOOL)heardFriendAfterReturn:(OCTToxFriendNumber)friendNumber;

/// KHANDAQ (rule 69): toxcore dropped the friend's link since the last watchFriendsAfterReturn.
- (BOOL)droppedFriendAfterReturn:(OCTToxFriendNumber)friendNumber;

#pragma mark -  Methods

/**
 * Sends a "get nodes" request to the given bootstrap node with IP, port, and
 * public key to setup connections.
 *
 * This function will attempt to connect to the node using UDP and TCP at the
 * same time.
 *
 * Tox will use the node as a TCP relay in case OCTToxOptions.UDPEnabled was
 * YES, and also to connect to friends that are in TCP-only mode. Tox will
 * also use the TCP connection when NAT hole punching is slow, and later switch
 * to UDP if hole punching succeeds.
 *
 * @param host The hostname or an IP address (IPv4 or IPv6) of the node.
 * @param port The port on the host on which the bootstrap Tox instance is listening.
 * @param publicKey Public key of the node (of kOCTToxPublicKeyLength length).
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorBootstrapCode for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)bootstrapFromHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error;

/**
 * Adds additional host:port pair as TCP relay.
 *
 * This function can be used to initiate TCP connections to different ports on
 * the same bootstrap node, or to add TCP relays without using them as
 * bootstrap nodes.
 *
 * @param host The hostname or IP address (IPv4 or IPv6) of the TCP relay.
 * @param port The port on the host on which the TCP relay is listening.
 * @param publicKey Public key of the node (of kOCTToxPublicKeyLength length).
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorBootstrapCode for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)addTCPRelayWithHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error;

/**
 * Add a friend.
 *
 * @param address Address of a friend to add. Must be exactry kOCTToxAddressLength length.
 * @param message Message that would be send with friend request. Minimum length - 1 byte.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendAdd for all error codes.
 *
 * @return On success returns friend number. On failure returns kOCTToxFriendNumberFailure and fills `error` parameter.
 *
 * @warning You can check maximum length of message with `-checkLengthOfString:withCheckType:` method with
 * OCTToxCheckLengthTypeFriendRequest type.
 */
- (OCTToxFriendNumber)addFriendWithAddress:(NSString *)address message:(NSString *)message error:(NSError **)error;

/**
 * Add a friend without sending friend request.
 *
 * This function is used to add a friend in response to a friend request. If the
 * client receives a friend request, it can be reasonably sure that the other
 * client added this client as a friend, eliminating the need for a friend
 * request.
 *
 * This function is also useful in a situation where both instances are
 * controlled by the same entity, so that this entity can perform the mutual
 * friend adding. In this case, there is no need for a friend request, either.
 *
 * @param publicKey Public key of a friend to add. Public key is hex string, must be exactry kOCTToxPublicKeyLength length.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendAdd for all error codes.
 *
 * @return On success returns friend number. On failure returns kOCTToxFriendNumberFailure.
 */
- (OCTToxFriendNumber)addFriendWithNoRequestWithPublicKey:(NSString *)publicKey error:(NSError **)error;

/**
 * Remove a friend from the friend list.
 *
 * This does not notify the friend of their deletion. After calling this
 * function, this client will appear offline to the friend and no communication
 * can occur between the two.
 *
 * @param friendNumber Friend number to remove.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendDelete for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)deleteFriendWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Return the friend number associated with that Public Key.
 *
 * @param publicKey Public key of a friend. Public key is hex string, must be exactry kOCTToxPublicKeyLength length.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendByPublicKey for all error codes.
 *
 * @return The friend number on success, kOCTToxFriendNumberFailure on failure.
 */
- (OCTToxFriendNumber)friendNumberWithPublicKey:(NSString *)publicKey error:(NSError **)error;

/**
 * Get public key from associated friend number.
 *
 * @param friendNumber Associated friend number
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendGetPublicKey for all error codes.
 *
 * @return Public key of a friend. Public key is hex string, must be exactry kOCTToxPublicKeyLength length. If there is no such friend returns nil.
 */
- (NSString *)publicKeyFromFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Checks if there exists a friend with given friendNumber.
 *
 * @param friendNumber Friend number to check.
 *
 * @return YES if friend exists, NO otherwise.
 */
- (BOOL)friendExistsWithFriendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Return a date of the last time the friend associated with a given friend number was seen online.
 *
 * @param friendNumber The friend number you want to query.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendGetLastOnline for all error codes.
 *
 * @return Date of the last time friend was seen online.
 */
- (NSDate *)friendGetLastOnlineWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Return Friend's capabilities. A 64 bit unsigned integer.
 */
- (OCTToxCapabilities)friendGetCapabilitiesWithFriendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Return the friend's user status (away/busy/...). If the friend number is
 * invalid, the return value is unspecified.
 *
 * @param friendNumber Friend number to check status.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendQuery for all error codes.
 *
 * @return Returns friend status.
 */
- (OCTToxUserStatus)friendStatusWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Check whether a friend is currently connected to this client.
 *
 * @param friendNumber Friend number to check status.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendQuery for all error codes.
 *
 * @return Returns friend connection status.
 */
- (OCTToxConnectionStatus)friendConnectionStatusWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Send a custom lossless bytes to an online friend.
 *
 * @param friendNumber Friend number to send the bytes.
 * @param pktid the Tox Packet ID.
 * @param data String that will be converted into bytes using UTF-8 encoding.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)sendLosslessPacketWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                                pktid:(uint8_t)pktid
                                                 data:(NSString *)data
                                                error:(NSError **)error;
/**
 * Send a text chat message to an online friend.
 *
 * @param friendNumber Friend number to send a message.
 * @param type Type of the message.
 * @param message Message that would be send.
 * @param msgv3HashHex the messagev3 Hash Hexstring or nil.
 * @param msgv3tssec the messagev3 sendtimestamp in unixtimestamp or "0" if not used.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendSendMessage for all error codes.
 *
 * @return The message id. Message IDs are unique per friend. The first message ID is 0. Message IDs are
 *         incremented by 1 each time a message is sent. If UINT32_MAX messages were sent, the next message ID is 0.
 *
 * @warning You can check maximum length of message with `-checkLengthOfString:withCheckType:` method with
 * OCTToxCheckLengthTypeSendMessage type.
 */
- (OCTToxMessageId)sendMessageWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                          type:(OCTToxMessageType)type
                                       message:(NSString *)message
                                  msgv3HashHex:(NSString *)msgv3HashHex
                                    msgv3tssec:(UInt32)msgv3tssec
                                         error:(NSError **)error;

/**
 * Set the nickname for the Tox client.
 *
 * @param name Name to be set. Minimum length of name is 1 byte.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorSetInfoCode for all error codes.
 *
 * @return YES on success, NO on failure.
 *
 * @warning You can check maximum length of message with `-checkLengthOfString:withCheckType:` method with
 * OCTToxCheckLengthTypeName type.
 */
- (BOOL)setNickname:(NSString *)name error:(NSError **)error;

/**
 * Get your nickname.
 *
 * @return Your nickname or nil in case of error.
 */
- (NSString *)userName;

/**
 * Get name of friendNumber.
 *
 * @param friendNumber Friend number to get name.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendQuery for all error codes.
 *
 * @return Name of friend or nil in case of error.
 */
- (NSString *)friendNameWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Set our status message.
 *
 * @param statusMessage Status message to be set.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorSetInfoCode for all error codes.
 *
 * @return YES on success, NO on failure.
 *
 * @warning You can check maximum length of message with `-checkLengthOfString:withCheckType:` method with
 * OCTToxCheckLengthTypeStatusMessage type.
 */
- (BOOL)setUserStatusMessage:(NSString *)statusMessage error:(NSError **)error;

/**
 * Get our status message.
 *
 * @return Our status message.
 */
- (NSString *)userStatusMessage;

/**
 * Get status message of a friend.
 *
 * @param friendNumber Friend number to get status message.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendQuery for all error codes.
 *
 * @return Status message of a friend.
 */
- (NSString *)friendStatusMessageWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Set our typing status for a friend. You are responsible for turning it on or off.
 *
 * @param isTyping Status showing whether user is typing or not.
 * @param friendNumber Friend number to set typing status.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorSetTyping for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)setUserIsTyping:(BOOL)isTyping forFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Get the typing status of a friend.
 *
 * @param friendNumber Friend number to get typing status.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFriendQuery for all error codes.
 *
 * @return YES if friend is typing, otherwise NO.
 */
- (BOOL)isFriendTypingWithFriendNumber:(OCTToxFriendNumber)friendNumber error:(NSError **)error;

/**
 * Return the number of friends.
 *
 * @return Return the number of friends.
 */
- (NSUInteger)friendsCount;

/**
 * Return an array of valid friend IDs.
 *
 * @return Return an array of valid friend IDs. Array contain NSNumbers with IDs.
 */
- (NSArray *)friendsArray;

/**
 * Generates a cryptographic hash of the given data.
 * This function may be used by clients for any purpose, but is provided primarily for
 * validating cached avatars. This use is highly recommended to avoid unnecessary avatar
 * updates.
 *
 * @param data Data to be hashed
 *
 * @return Hash generated from data.
 */
- (NSData *)hashData:(NSData *)data;

/**
 * Sends a file control command to a friend for a given file transfer.
 *
 * @param fileNumber The friend-specific identifier for the file transfer.
 * @param friendNumber The friend number of the friend the file is being transferred to or received from.
 * @param control The control command to send.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFileControl for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)fileSendControlForFileNumber:(OCTToxFileNumber)fileNumber
                        friendNumber:(OCTToxFriendNumber)friendNumber
                             control:(OCTToxFileControl)control
                               error:(NSError **)error;

/**
 * Sends a file seek control command to a friend for a given file transfer.
 *
 * This function can only be called to resume a file transfer right before
 * OCTToxFileControlResume is sent.
 *
 * @param fileNumber The friend-specific identifier for the file transfer.
 * @param friendNumber The friend number of the friend the file is being received from.
 * @param position The position that the file should be seeked to.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFileSeek for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)fileSeekForFileNumber:(OCTToxFileNumber)fileNumber
                 friendNumber:(OCTToxFriendNumber)friendNumber
                     position:(OCTToxFileSize)position
                        error:(NSError **)error;

/**
 * Get the file id associated to the file transfer.
 *
 * @param fileNumber The friend-specific identifier for the file transfer.
 * @param friendNumber The friend number of the friend the file is being transferred to or received from.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFileGet for all error codes.
 *
 * @return File id on success, nil on failure.
 */
- (NSData *)fileGetFileIdForFileNumber:(OCTToxFileNumber)fileNumber
                          friendNumber:(OCTToxFriendNumber)friendNumber
                                 error:(NSError **)error;

/**
 * Send a file transmission request.
 *
 * Maximum filename length is kOCTToxMaxFileNameLength bytes. The filename should generally just be
 * a file name, not a path with directory names.
 *
 * If a non-zero file size is provided, this can be used by both sides to
 * determine the sending progress. File size can be set to zero for streaming
 * data of unknown size.
 *
 * File transmission occurs in chunks, which are requested through the
 * `fileChunkRequest` callback.
 *
 * When a friend goes offline, all file transfers associated with the friend are
 * purged from core.
 *
 * If the file contents change during a transfer, the behaviour is unspecified
 * in general. What will actually happen depends on the mode in which the file
 * was modified and how the client determines the file size.
 *
 * - If the file size was increased
 *   - and sending mode was streaming (fileSize = kOCTToxFileSizeUnknown), the behaviour will be as
 *     expected.
 *   - and sending mode was file (fileSize != kOCTToxFileSizeUnknown), the fileChunkRequest
 *     callback will receive length = 0 when Core thinks the file transfer has
 *     finished. If the client remembers the file size as it was when sending
 *     the request, it will terminate the transfer normally. If the client
 *     re-reads the size, it will think the friend cancelled the transfer.
 * - If the file size was decreased
 *   - and sending mode was streaming, the behaviour is as expected.
 *   - and sending mode was file, the callback will return 0 at the new
 *     (earlier) end-of-file, signalling to the friend that the transfer was
 *     cancelled.
 * - If the file contents were modified
 *   - at a position before the current read, the two files (local and remote)
 *     will differ after the transfer terminates.
 *   - at a position after the current read, the file transfer will succeed as
 *     expected.
 *   - In either case, both sides will regard the transfer as complete and
 *     successful.
 *
 * @param friendNumber The friend number of the friend the file send request should be sent to.
 * @param kind The meaning of the file to be sent.
 * @param fileSize Size in bytes of the file the client wants to send, kOCTToxFileSizeUnknown if unknown or streaming.
 * @param fileId A file identifier of length kOCTToxFileIdLength that can be used to
 *   uniquely identify file transfers across core restarts. If nil, a random one will
 *   be generated by core. It can then be obtained by using `fileGetFileId`.
 * @param fileName Name of the file. Does not need to be the actual name. This
 *   name will be sent along with the file send request.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFileSend for all error codes.
 *
 * @return A file number used as an identifier in subsequent callbacks. This
 *   number is per friend. File numbers are reused after a transfer terminates.
 *   on failure, this function returns kOCTToxFileNumberFailure.
 */
- (OCTToxFileNumber)fileSendWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                        kind:(OCTToxFileKind)kind
                                    fileSize:(OCTToxFileSize)fileSize
                                      fileId:(NSData *)fileId
                                    fileName:(NSString *)fileName
                                       error:(NSError **)error;

/**
 * Send a chunk of file data to a friend.
 *
 * This method is called in response to the `fileChunkRequest` callback. The
 * length of data should be equal to the one received though the callback.
 * If it is zero, the transfer is assumed complete. For files with known size,
 * Core will know that the transfer is complete after the last byte has been
 * received, so it is not necessary (though not harmful) to send a zero-length
 * chunk to terminate. For streams, core will know that the transfer is finished
 * if a chunk with length less than the length requested in the callback is sent.
 *
 * @param friendNumber The friend number of the receiving friend for this file.
 * @param fileNumber The file transfer identifier returned by fileSend.
 * @param position The file or stream position from which to continue reading.
 * @param data Data of chunk to send. May be nil, then transfer is assumed complete.
 * @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 * See OCTToxErrorFileSendChunk for all error codes.
 *
 * @return YES on success, NO on failure.
 */
- (BOOL)fileSendChunkForFileNumber:(OCTToxFileNumber)fileNumber
                      friendNumber:(OCTToxFriendNumber)friendNumber
                          position:(OCTToxFileSize)position
                              data:(NSData *)data
                             error:(NSError **)error;

#pragma mark - Groups

- (OCTToxGroupNumber)groupNewWithPrivacyState:(OCTToxGroupPrivacyState)privacyState
                                    groupName:(NSString *)groupName
                                     peerName:(NSString *)peerName
                                        error:(NSError **)error;

- (OCTToxGroupNumber)groupJoinWithChatIdHex:(NSString *)chatIdHex
                                   peerName:(NSString *)peerName
                                   password:(nullable NSString *)password
                                      error:(NSError **)error;

- (OCTToxGroupNumber)groupInviteAcceptWithFriendNumber:(OCTToxFriendNumber)friendNumber
                                            inviteData:(NSData *)inviteData
                                              peerName:(NSString *)peerName
                                              password:(nullable NSString *)password
                                                 error:(NSError **)error;

- (BOOL)groupInviteFriendWithGroupNumber:(OCTToxGroupNumber)groupNumber
                           friendNumber:(OCTToxFriendNumber)friendNumber
                                  error:(NSError **)error;

- (BOOL)groupLeaveWithGroupNumber:(OCTToxGroupNumber)groupNumber
                     partMessage:(nullable NSString *)partMessage
                           error:(NSError **)error;

- (BOOL)groupSendMessage:(NSString *)message
                    type:(OCTToxMessageType)type
             groupNumber:(OCTToxGroupNumber)groupNumber
               messageId:(nullable uint32_t *)messageId
                   error:(NSError **)error;

- (BOOL)groupSendCustomPacket:(NSData *)data
                  groupNumber:(OCTToxGroupNumber)groupNumber
                     lossless:(BOOL)lossless
                        error:(NSError **)error;

- (BOOL)groupSendCustomPrivatePacket:(NSData *)data
                         groupNumber:(OCTToxGroupNumber)groupNumber
                              peerId:(uint32_t)peerId
                            lossless:(BOOL)lossless
                               error:(NSError **)error;

- (nullable NSString *)groupChatIdHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (int32_t)groupConnectionStatusForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (uint32_t)groupSelfPeerIdForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupSelfSetName:(NSString *)name
             groupNumber:(OCTToxGroupNumber)groupNumber
                   error:(NSError **)error;

- (nullable NSString *)groupSelfNameForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (nullable NSString *)groupPeerPublicKeyHexForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                    peerId:(uint32_t)peerId
                                                     error:(NSError **)error;

- (OCTToxConnectionStatus)groupPeerConnectionStatusForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                             peerId:(uint32_t)peerId
                                                              error:(NSError **)error;

- (nullable NSString *)groupSelfPublicKeyHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (uint32_t)groupPeerIdForPublicKeyHex:(NSString *)publicKeyHex
                           groupNumber:(OCTToxGroupNumber)groupNumber
                                 error:(NSError **)error;

- (OCTToxGroupPrivacyState)groupPrivacyStateForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupFounderSetPrivacyState:(OCTToxGroupPrivacyState)privacyState
                        groupNumber:(OCTToxGroupNumber)groupNumber
                              error:(NSError **)error;

- (OCTToxGroupVoiceState)groupVoiceStateForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupFounderSetVoiceState:(OCTToxGroupVoiceState)voiceState
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error;

- (OCTToxGroupRole)groupSelfRoleForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (OCTToxGroupRole)groupPeerRoleForGroupNumber:(OCTToxGroupNumber)groupNumber
                                        peerId:(uint32_t)peerId
                                         error:(NSError **)error;

- (BOOL)groupKickPeerWithId:(uint32_t)peerId
               groupNumber:(OCTToxGroupNumber)groupNumber
                     error:(NSError **)error;

- (BOOL)groupModSetRole:(OCTToxGroupRole)role
                 peerId:(uint32_t)peerId
            groupNumber:(OCTToxGroupNumber)groupNumber
                  error:(NSError **)error;

- (uint32_t)groupPeerCountForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

// KHANDAQ (#9): saved members currently offline. Total real members = peer count + this. Both come
// from NGC-synced group state, so every client agrees on the count.
- (uint32_t)groupOfflinePeerCountForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

/**
 * KHANDAQ (0.2.69, group message wakes): the keys (64 uppercase hex) of the members toxcore saved for the group and
 * does not list as peers now. A member stays saved after it leaves.
 */
- (nonnull NSArray<NSString *> *)groupSavedPeerPublicKeyHexesForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                                       error:(NSError *_Nullable *_Nullable)error;

/**
 * Returns array of dictionaries with keys @"peerId" (NSNumber), @"name" (NSString), @"role" (NSNumber/OCTToxGroupRole).
 * KHANDAQ (24.12.2026): the peers toxcore has confirmed, you among them, as groupPeerIdsForGroupNumber:error:; the
 * count, the list and the names and roles are read together on the tox queue, where tox_iterate changes them.
 */
- (NSArray<NSDictionary *> *)groupPeersForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

/**
 * KHANDAQ (24.12.2026): the numbers of the peers toxcore lists in the group now (tox_group_get_peerlist), you among
 * them: the ones it has confirmed, as tox_group_peer_count counts them. Neither a name nor a role is read. The count
 * and the list are read together on the tox queue, where tox_iterate changes them. Empty when the group is not found.
 */
- (nonnull NSArray<NSNumber *> *)groupPeerIdsForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                      error:(NSError *_Nullable *_Nullable)error;

- (nullable NSString *)groupTopicForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (nullable NSString *)groupNameForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupSetTopic:(NSString *)topic
          groupNumber:(OCTToxGroupNumber)groupNumber
                error:(NSError **)error;

- (nullable NSString *)groupPasswordForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupFounderSetPassword:(nullable NSString *)password
                   groupNumber:(OCTToxGroupNumber)groupNumber
                         error:(NSError **)error;

- (OCTToxGroupTopicLock)groupTopicLockForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupFounderSetTopicLock:(OCTToxGroupTopicLock)topicLock
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error;

- (uint16_t)groupPeerLimitForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (BOOL)groupFounderSetPeerLimit:(uint16_t)peerLimit
                     groupNumber:(OCTToxGroupNumber)groupNumber
                           error:(NSError **)error;

- (BOOL)groupSendPrivateMessage:(NSString *)message
                           type:(OCTToxMessageType)type
                    groupNumber:(OCTToxGroupNumber)groupNumber
                         peerId:(uint32_t)peerId
                          error:(NSError **)error;

- (uint32_t)groupCount;

- (NSArray<NSNumber *> *)groupNumbers;

- (BOOL)groupReconnectWithGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

@end

/// KHANDAQ (task 10, power P5): the gap between two runs of tox_iterate while idle iteration is allowed, in ms. With
/// the timer's leeway (OCTToxTimerLeewayNs) it is 240 ms at most, below 250 ms for two reasons:
/// - while UDP is on, a client is a node of the DHT and of others' onion paths, every node of a path adds its gap to
///   the trip, and toxcore gives a new path 4 s (ONION_PATH_FIRST_TIMEOUT);
/// - toxcore acknowledges a packet that came at once only when it counts more than CRYPTO_PACKET_MIN_RATE (4) packets
///   a second, counted over the time between two runs (net_crypto.m, send_crypto_packets). One packet in 250 ms is
///   4.0, which is not more than 4, and the sender's receipt then waits for the request that goes once a second
///   (CRYPTO_SEND_PACKET_INTERVAL) (PWR-01, 16.12.2026).
FOUNDATION_EXPORT const uint32_t kOCTToxIdleIterationIntervalMs;

/**
 * KHANDAQ (PWR-01, 16.12.2026): the leeway the timer of tox_iterate gives the system for a gap of `intervalNs`, in ns:
 * a fifth of it. A run may come that much late, so with the tox queue free the gap between two runs is the interval
 * and the leeway at most.
 */
FOUNDATION_EXPORT uint64_t OCTToxTimerLeewayNs(uint64_t intervalNs);

/**
 * KHANDAQ (task 10, power P5): the gap to the next run of tox_iterate, in ms. `coreIntervalMs` is toxcore's own
 * (tox_iteration_interval); it stands unless idle iteration is allowed and no event of the core holds it
 * (OCTToxEventHolds), and then the gap is kOCTToxIdleIterationIntervalMs, or toxcore's own when that is longer.
 */
FOUNDATION_EXPORT uint32_t OCTToxIterationIntervalMs(uint32_t coreIntervalMs, BOOL idleAllowed, BOOL eventHolds);

/// KHANDAQ (PWR-01, 16.12.2026): how long an event of the core holds toxcore's pace, in ms: 30 s, as on Android
/// (IteratePacer.HOLD_MS). A wake in the background lasts 25 s at most, so there it changes little.
FOUNDATION_EXPORT const uint32_t kOCTToxEventHoldMs;

/**
 * KHANDAQ (PWR-01, 16.12.2026): whether an event of the core at `eventAtNs` still holds toxcore's pace at `nowNs`,
 * both on CLOCK_MONOTONIC, which counts the device's sleep: for kOCTToxEventHoldMs. 0 is no event yet.
 */
FOUNDATION_EXPORT BOOL OCTToxEventHolds(uint64_t eventAtNs, uint64_t nowNs);
