// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

typedef uint32_t OCTToxNoSpam;
typedef uint16_t OCTToxPort;
typedef int OCTToxFriendNumber;
typedef int OCTToxMessageId;
typedef uint32_t OCTToxFileNumber;
typedef long long OCTToxFileSize;
typedef uint64_t OCTToxCapabilities;

extern const OCTToxFriendNumber kOCTToxFriendNumberFailure;
extern const OCTToxFileNumber kOCTToxFileNumberFailure;
extern const OCTToxFileSize kOCTToxFileSizeUnknown;

extern NSString *const kOCTToxErrorDomain;

/**
 * Length of address. Address is hex string, has following format:
 * [publicKey (32 bytes, 64 characters)][nospam number (4 bytes, 8 characters)][checksum (2 bytes, 4 characters)]
 */
extern const NSUInteger kOCTToxAddressLength;

/**
 * Length of public key. It is hex string, 32 bytes, 64 characters.
 */
extern const NSUInteger kOCTToxPublicKeyLength;
/**
 * Length of secret key. It is hex string, 32 bytes, 64 characters.
 */
extern const NSUInteger kOCTToxSecretKeyLength;

extern const NSUInteger kOCTToxMaxNameLength;
extern const NSUInteger kOCTToxMaxStatusMessageLength;
extern const NSUInteger kOCTToxMaxFriendRequestLength;
extern const NSUInteger kOCTToxMaxMessageLength;
extern const NSUInteger kOCTToxMaxCustomPacketSize;

/**
 * KHANDAQ (ideas 1): the longest new text of an edit, in UTF-8 bytes, in a chat with one person and in a
 * group alike. It is Android's budget (HelperMessageEdit.MAX_EDIT_TEXT_BYTES), below both packets that
 * carry an edit within kOCTToxMaxCustomPacketSize: the 1:1 one has a 40-byte header, the group one 16.
 * A longer edit could not go, and would change the text on this device only.
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): the limit of an edit in a group, and of version 1 of the packet 186
 * (kOCTFriendEditV1Bytes). An edit of a text to a person holds 4096 characters of words now and goes past it as
 * version 2, up to kOCTFriendEditTextBytesMax.
 */
extern const NSUInteger kOCTMaxEditTextBytes;
extern const NSUInteger kOCTToxMaxFileNameLength;

extern const NSUInteger kOCTToxHashLength;
extern const NSUInteger kOCTToxFileIdLength;

typedef NS_ENUM(NSInteger, OCTToxProxyType) {
    OCTToxProxyTypeNone,
    OCTToxProxyTypeSocks5,
    OCTToxProxyTypeHTTP,
};

typedef NS_ENUM(NSInteger, OCTToxConnectionStatus) {
    /**
     * There is no connection. This instance, or the friend the state change is about, is now offline.
     */
    OCTToxConnectionStatusNone,

    /**
     * A TCP connection has been established. For the own instance, this means it
     * is connected through a TCP relay, only. For a friend, this means that the
     * connection to that particular friend goes through a TCP relay.
     */
    OCTToxConnectionStatusTCP,

    /**
     * A UDP connection has been established. For the own instance, this means it
     * is able to send UDP packets to DHT nodes, but may still be connected to
     * a TCP relay. For a friend, this means that the connection to that
     * particular friend was built using direct UDP packets.
     */
    OCTToxConnectionStatusUDP,
};

typedef NS_ENUM(NSInteger, OCTToxUserStatus) {
    /**
     * User is online and available.
     */
    OCTToxUserStatusNone,
    /**
     * User is away. Clients can set this e.g. after a user defined
     * inactivity time.
     */
    OCTToxUserStatusAway,
    /**
     * User is busy. Signals to other clients that this client does not
     * currently wish to communicate.
     */
    OCTToxUserStatusBusy,
};

typedef NS_ENUM(NSInteger, OCTToxMessageType) {
    /**
     * Normal text message. Similar to PRIVMSG on IRC.
     */
    OCTToxMessageTypeNormal,
    /**
     * A message describing an user action. This is similar to /me (CTCP ACTION)
     * on IRC.
     */
    OCTToxMessageTypeAction,
    /**
     * msgV3 HIGH LEVEL ACK message.
     */
    OCTToxMessageTypeHighlevelack,
};

typedef NS_ENUM(NSInteger, OCTToxFileKind) {
    /**
     * Arbitrary file data. Clients can choose to handle it based on the file name
     * or magic or any other way they choose.
     */
    OCTToxFileKindData,

    /**
     * Avatar filename. This consists of toxHash(image).
     * Avatar data. This consists of the image data.
     *
     * Avatars can be sent at any time the client wishes. Generally, a client will
     * send the avatar to a friend when that friend comes online, and to all
     * friends when the avatar changed. A client can save some traffic by
     * remembering which friend received the updated avatar already and only send
     * it if the friend has an out of date avatar.
     *
     * Clients who receive avatar send requests can reject it (by sending
     * OCTToxFileControl before any other controls), or accept it (by
     * sending OCTToxFileControlResume). The fileId of length kOCTToxHashLength bytes
     * (same length as kOCTToxFileIdLength) will contain the hash. A client can compare
     * this hash with a saved hash and send OCTToxFileControlCancel to terminate the avatar
     * transfer if it matches.
     *
     * When fileSize is set to 0 in the transfer request it means that the client has no
     * avatar.
     */
    OCTToxFileKindAvatar,
};

typedef NS_ENUM(NSInteger, OCTToxFileControl) {
    /**
     * Sent by the receiving side to accept a file send request. Also sent after a
     * OCTToxFileControlPause command to continue sending or receiving.
     */
    OCTToxFileControlResume,

    /**
     * Sent by clients to pause the file transfer. The initial state of a file
     * transfer is always paused on the receiving side and running on the sending
     * side. If both the sending and receiving side pause the transfer, then both
     * need to send OCTToxFileControlResume for the transfer to resume.
     */
    OCTToxFileControlPause,

    /**
     * Sent by the receiving side to reject a file send request before any other
     * commands are sent. Also sent by either side to terminate a file transfer.
     */
    OCTToxFileControlCancel,
};


/*******************************************************************************
 *
 * Error Codes
 *
 ******************************************************************************/

/**
 * Error codes for init method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorInitCode) {
    OCTToxErrorInitCodeUnknown,
    /**
     * Was unable to allocate enough memory to store the internal structures for the Tox object.
     */
    OCTToxErrorInitCodeMemoryError,

    /**
     * Was unable to bind to a port. This may mean that all ports have already been bound,
     * e.g. by other Tox instances, or it may mean a permission error.
     */
    OCTToxErrorInitCodePortAlloc,

    /**
     * proxyType was invalid.
     */
    OCTToxErrorInitCodeProxyBadType,

    /**
     * proxyAddress had an invalid format or was nil (while proxyType was set).
     */
    OCTToxErrorInitCodeProxyBadHost,

    /**
     * proxyPort was invalid.
     */
    OCTToxErrorInitCodeProxyBadPort,

    /**
     * The proxy host passed could not be resolved.
     */
    OCTToxErrorInitCodeProxyNotFound,

    /**
     * The saved data to be loaded contained an encrypted save.
     */
    OCTToxErrorInitCodeEncrypted,

    /**
     * The data format was invalid. This can happen when loading data that was
     * saved by an older version of Tox, or when the data has been corrupted.
     * When loading from badly formatted data, some data may have been loaded,
     * and the rest is discarded. Passing an invalid length parameter also
     * causes this error.
     */
    OCTToxErrorInitCodeLoadBadFormat,
};

/**
 * Error codes for bootstrap and addTCPRelay methods.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorBootstrapCode) {
    OCTToxErrorBootstrapCodeUnknown,

    /**
     * The host could not be resolved to an IP address, or the IP address passed was invalid.
     */
    OCTToxErrorBootstrapCodeBadHost,

    /**
     * The port passed was invalid. The valid port range is (1, 65535).
     */
    OCTToxErrorBootstrapCodeBadPort,
};

/**
 * Common error codes for all methods that set a piece of user-visible client information.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorSetInfoCode) {
    OCTToxErrorSetInfoCodeUnknow,

    /**
     * Information length exceeded maximum permissible size.
     */
    OCTToxErrorSetInfoCodeTooLong,
};

/**
 * Error codes for addFriend method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendAdd) {
    OCTToxErrorFriendAddUnknown,

    /**
     * The length of the friend request message exceeded kOCTToxMaxFriendRequestLength.
     */
    OCTToxErrorFriendAddTooLong,

    /**
     * The friend request message was empty.
     */
    OCTToxErrorFriendAddNoMessage,

    /**
     * The friend address belongs to the sending client.
     */
    OCTToxErrorFriendAddOwnKey,

    /**
     * A friend request has already been sent, or the address belongs to a friend
     * that is already on the friend list.
     */
    OCTToxErrorFriendAddAlreadySent,

    /**
     * The friend address checksum failed.
     */
    OCTToxErrorFriendAddBadChecksum,

    /**
     * The friend was already there, but the nospam value was different.
     */
    OCTToxErrorFriendAddSetNewNospam,

    /**
     * A memory allocation failed when trying to increase the friend list size.
     */
    OCTToxErrorFriendAddMalloc,
};

/**
 * Error codes for deleteFriend method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendDelete) {
    /**
     * There was no friend with the given friend number. No friends were deleted.
     */
    OCTToxErrorFriendDeleteNotFound,
};

/**
 * Error codes for friendNumberWithPublicKey
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendByPublicKey) {
    OCTToxErrorFriendByPublicKeyUnknown,

    /**
     * No friend with the given Public Key exists on the friend list.
     */
    OCTToxErrorFriendByPublicKeyNotFound,
};

/**
 * Error codes for publicKeyFromFriendNumber.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendGetPublicKey) {
    /**
     * No friend with the given number exists on the friend list.
     */
    OCTToxErrorFriendGetPublicKeyFriendNotFound,
};

/**
 * Error codes for last online methods.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendGetLastOnline) {
    /**
     * No friend with the given number exists on the friend list.
     */
    OCTToxErrorFriendGetLastOnlineFriendNotFound,
};

/**
 * Error codes for friend state query methods.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendQuery) {
    OCTToxErrorFriendQueryUnknown,

    /**
     * The friendNumber did not designate a valid friend.
     */
    OCTToxErrorFriendQueryFriendNotFound,
};

/**
 * Error codes for changing isTyping.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorSetTyping) {
    /**
     * The friend number did not designate a valid friend.
     */
    OCTToxErrorSetTypingFriendNotFound,
};

/**
 * Error codes for sending message.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFriendSendMessage) {
    OCTToxErrorFriendSendMessageUnknown,

    /**
     * The friend number did not designate a valid friend.
     */
    OCTToxErrorFriendSendMessageFriendNotFound,

    /**
     * This client is currently not connected to the friend.
     */
    OCTToxErrorFriendSendMessageFriendNotConnected,

    /**
     * An allocation error occurred while increasing the send queue size.
     */
    OCTToxErrorFriendSendMessageAlloc,

    /**
     * Message length exceeded kOCTToxMaxMessageLength.
     */
    OCTToxErrorFriendSendMessageTooLong,

    /**
     * Attempted to send a zero-length message.
     */
    OCTToxErrorFriendSendMessageEmpty,
};

/**
 * Error codes for sending file control.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFileControl) {
    /**
     * The friendNumber passed did not designate a valid friend.
     */
    OCTToxErrorFileControlFriendNotFound,

    /**
     * This client is currently not connected to the friend.
     */
    OCTToxErrorFileControlFriendNotConnected,

    /**
     * No file transfer with the given file number was found for the given friend.
     */
    OCTToxErrorFileControlNotFound,

    /**
     * A OCTToxFileControlResume control was sent, but the file transfer is running normally.
     */
    OCTToxErrorFileControlNotPaused,

    /**
     * A OCTToxFileControlResume control was sent, but the file transfer was paused by the other
     * party. Only the party that paused the transfer can resume it.
     */
    OCTToxErrorFileControlDenied,

    /**
     * A OCTToxFileControlPause control was sent, but the file transfer was already paused.
     */
    OCTToxErrorFileControlAlreadyPaused,

    /**
     * Packet queue is full.
     */
    OCTToxErrorFileControlSendq,
};

/**
 * Error codes for file seek method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFileSeek) {
    /**
     * The friendNumber passed did not designate a valid friend.
     */
    OCTToxErrorFileSeekFriendNotFound,

    /**
     * This client is currently not connected to the friend.
     */
    OCTToxErrorFileSeekFriendNotConnected,

    /**
     * No file transfer with the given file number was found for the given friend.
     */
    OCTToxErrorFileSeekNotFound,

    /**
     * File was not in a state where it could be seeked.
     */
    OCTToxErrorFileSeekDenied,

    /**
     * Seek position was invalid
     */
    OCTToxErrorFileSeekInvalidPosition,

    /**
     * Packet queue is full.
     */
    OCTToxErrorFileSeekSendq,
};

/**
 * Error codes for fileGetFileId method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFileGet) {
    /**
     * Internal error.
     **/
    OCTToxErrorFileGetInternal,

    /**
     * The friendNumber passed did not designate a valid friend.
     */
    OCTToxErrorFileGetFriendNotFound,

    /**
     * No file transfer with the given file number was found for the given friend.
     */
    OCTToxErrorFileGetNotFound,

    /**
     * One of the arguments to the function was NULL when it was not expected.
     */
    OCTToxErrorFileGetNULL,
};

/**
 * Error codes for fileSend method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFileSend) {
    OCTToxErrorFileSendUnknown,

    /**
     * The friendNumber passed did not designate a valid friend.
     */
    OCTToxErrorFileSendFriendNotFound,

    /**
     * This client is currently not connected to the friend.
     */
    OCTToxErrorFileSendFriendNotConnected,

    /**
     * Filename length exceeded kOCTToxMaxFileNameLength bytes.
     */
    OCTToxErrorFileSendNameTooLong,

    /**
     * Too many ongoing transfers. The maximum number of concurrent file transfers
     * is 256 per friend per direction (sending and receiving).
     */
    OCTToxErrorFileSendTooMany,
};

/**
 * Error codes for fileSendChunk method.
 */
typedef NS_ENUM(NSInteger, OCTToxErrorFileSendChunk) {
    OCTToxErrorFileSendChunkUnknown,

    /**
     * The friendNumber passed did not designate a valid friend.
     */
    OCTToxErrorFileSendChunkFriendNotFound,

    /**
     * This client is currently not connected to the friend.
     */
    OCTToxErrorFileSendChunkFriendNotConnected,

    /**
     * No file transfer with the given file number was found for the given friend.
     */
    OCTToxErrorFileSendChunkNotFound,

    /**
     * File transfer was found but isn't in a transferring state: (paused, done,
     * broken, etc...) (happens only when not called from the request chunk callback).
     */
    OCTToxErrorFileSendChunkNotTransferring,

    /**
     * Attempted to send more or less data than requested. The requested data size is
     * adjusted according to maximum transmission unit and the expected end of
     * the file. Trying to send less or more than requested will return this error.
     */
    OCTToxErrorFileSendChunkInvalidLength,

    /**
     * Packet queue is full.
     */
    OCTToxErrorFileSendChunkSendq,

    /**
     * Position parameter was wrong.
     */
    OCTToxErrorFileSendChunkWrongPosition,
};

typedef uint32_t OCTToxGroupNumber;
typedef uint32_t OCTToxGroupMessageId;

extern const OCTToxGroupNumber kOCTToxGroupNumberFailure;

extern const NSUInteger kOCTToxGroupChatIdLength;
extern const NSUInteger kOCTToxGroupChatIdHexLength;
extern const NSUInteger kOCTToxGroupMaxMessageLength;
/**
 * KHANDAQ (30.11.2026): the longest text of a private message to one member of a group, in UTF-8 bytes: a byte less
 * than kOCTToxGroupMaxMessageLength. handle_gc_private_message of every toxcore released so far counts the type byte in
 * front of the text against TOX_GROUP_MAX_MESSAGE_LENGTH, so a receiver refuses a private text of exactly that length:
 * no ack comes back, the sender repeats the packet, the receiver's lossless queue takes nothing after it, and about
 * 58 s later the sender drops the member with everything sent to them meanwhile. Our own toxcore takes that length
 * since 30.11.2026, but the receivers released before it stay in use, so a private text keeps to this one. A message
 * to the whole group is not affected.
 */
extern const NSUInteger kOCTToxGroupMaxPrivateMessageLength;
extern const NSUInteger kOCTToxGroupMaxGroupNameLength;
extern const NSUInteger kOCTToxGroupMaxPartLength;

typedef NS_ENUM(NSInteger, OCTToxGroupPrivacyState) {
    OCTToxGroupPrivacyStatePublic,
    OCTToxGroupPrivacyStatePrivate,
};

typedef NS_ENUM(NSInteger, OCTToxGroupExitType) {
    OCTToxGroupExitTypeQuit,
    OCTToxGroupExitTypeTimeout,
    OCTToxGroupExitTypeDisconnected,
    OCTToxGroupExitTypeSelfDisconnected,
    OCTToxGroupExitTypeKick,
    OCTToxGroupExitTypeSyncError,
};

typedef NS_ENUM(NSInteger, OCTToxGroupRole) {
    OCTToxGroupRoleFounder,
    OCTToxGroupRoleModerator,
    OCTToxGroupRoleUser,
    OCTToxGroupRoleObserver,
};

typedef NS_ENUM(NSInteger, OCTToxGroupTopicLock) {
    OCTToxGroupTopicLockEnabled,
    OCTToxGroupTopicLockDisabled,
};

typedef NS_ENUM(NSInteger, OCTToxGroupVoiceState) {
    OCTToxGroupVoiceStateAll,
    OCTToxGroupVoiceStateModerator,
    OCTToxGroupVoiceStateFounder,
};

typedef NS_ENUM(NSInteger, OCTToxGroupJoinFail) {
    OCTToxGroupJoinFailPeerLimit,
    OCTToxGroupJoinFailInvalidPassword,
    OCTToxGroupJoinFailUnknown,
};

FOUNDATION_EXPORT const int32_t kOCTDefaultGroupPeerLimit;

typedef NS_ENUM(NSInteger, OCTToxGroupModEvent) {
    OCTToxGroupModEventKick,
    OCTToxGroupModEventObserver,
    OCTToxGroupModEventUser,
    OCTToxGroupModEventModerator,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupNew) {
    OCTToxErrorGroupNewUnknown,
    OCTToxErrorGroupNewTooLong,
    OCTToxErrorGroupNewEmpty,
    OCTToxErrorGroupNewInit,
    OCTToxErrorGroupNewState,
    OCTToxErrorGroupNewAnnounce,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupJoin) {
    OCTToxErrorGroupJoinUnknown,
    OCTToxErrorGroupJoinInit,
    OCTToxErrorGroupJoinBadChatId,
    OCTToxErrorGroupJoinEmpty,
    OCTToxErrorGroupJoinTooLong,
    OCTToxErrorGroupJoinPassword,
    OCTToxErrorGroupJoinCore,
    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): the group banned us here; refused until it is deleted.
    OCTToxErrorGroupJoinBanned,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupLeave) {
    OCTToxErrorGroupLeaveUnknown,
    OCTToxErrorGroupLeaveGroupNotFound,
    OCTToxErrorGroupLeaveTooLong,
    OCTToxErrorGroupLeaveFailSend,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupSendMessage) {
    OCTToxErrorGroupSendMessageUnknown,
    OCTToxErrorGroupSendMessageGroupNotFound,
    OCTToxErrorGroupSendMessageTooLong,
    OCTToxErrorGroupSendMessageEmpty,
    OCTToxErrorGroupSendMessageBadType,
    OCTToxErrorGroupSendMessagePermissions,
    OCTToxErrorGroupSendMessageFailSend,
    OCTToxErrorGroupSendMessageDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupStateQueries) {
    OCTToxErrorGroupStateQueriesUnknown,
    OCTToxErrorGroupStateQueriesGroupNotFound,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupKickPeer) {
    OCTToxErrorGroupKickPeerUnknown,
    OCTToxErrorGroupKickPeerGroupNotFound,
    OCTToxErrorGroupKickPeerPeerNotFound,
    OCTToxErrorGroupKickPeerPermissions,
    OCTToxErrorGroupKickPeerFailSend,
    OCTToxErrorGroupKickPeerDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupSetRole) {
    OCTToxErrorGroupSetRoleUnknown,
    OCTToxErrorGroupSetRoleGroupNotFound,
    OCTToxErrorGroupSetRolePeerNotFound,
    OCTToxErrorGroupSetRolePermissions,
    OCTToxErrorGroupSetRoleAssignment,
    OCTToxErrorGroupSetRoleFailAction,
    OCTToxErrorGroupSetRoleSelf,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupTopicSet) {
    OCTToxErrorGroupTopicSetUnknown,
    OCTToxErrorGroupTopicSetGroupNotFound,
    OCTToxErrorGroupTopicSetTooLong,
    OCTToxErrorGroupTopicSetPermissions,
    OCTToxErrorGroupTopicSetFailCreate,
    OCTToxErrorGroupTopicSetFailSend,
    OCTToxErrorGroupTopicSetDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupFounderSetPassword) {
    OCTToxErrorGroupFounderSetPasswordUnknown,
    OCTToxErrorGroupFounderSetPasswordGroupNotFound,
    OCTToxErrorGroupFounderSetPasswordPermissions,
    OCTToxErrorGroupFounderSetPasswordTooLong,
    OCTToxErrorGroupFounderSetPasswordFailSend,
    OCTToxErrorGroupFounderSetPasswordMalloc,
    OCTToxErrorGroupFounderSetPasswordDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupFounderSetTopicLock) {
    OCTToxErrorGroupFounderSetTopicLockUnknown,
    OCTToxErrorGroupFounderSetTopicLockGroupNotFound,
    OCTToxErrorGroupFounderSetTopicLockInvalid,
    OCTToxErrorGroupFounderSetTopicLockPermissions,
    OCTToxErrorGroupFounderSetTopicLockFailSet,
    OCTToxErrorGroupFounderSetTopicLockFailSend,
    OCTToxErrorGroupFounderSetTopicLockDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupFounderSetPeerLimit) {
    OCTToxErrorGroupFounderSetPeerLimitUnknown,
    OCTToxErrorGroupFounderSetPeerLimitGroupNotFound,
    OCTToxErrorGroupFounderSetPeerLimitPermissions,
    OCTToxErrorGroupFounderSetPeerLimitFailSet,
    OCTToxErrorGroupFounderSetPeerLimitFailSend,
    OCTToxErrorGroupFounderSetPeerLimitDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupFounderSetVoiceState) {
    OCTToxErrorGroupFounderSetVoiceStateUnknown,
    OCTToxErrorGroupFounderSetVoiceStateGroupNotFound,
    OCTToxErrorGroupFounderSetVoiceStatePermissions,
    OCTToxErrorGroupFounderSetVoiceStateFailSet,
    OCTToxErrorGroupFounderSetVoiceStateFailSend,
    OCTToxErrorGroupFounderSetVoiceStateDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupFounderSetPrivacyState) {
    OCTToxErrorGroupFounderSetPrivacyStateUnknown,
    OCTToxErrorGroupFounderSetPrivacyStateGroupNotFound,
    OCTToxErrorGroupFounderSetPrivacyStatePermissions,
    OCTToxErrorGroupFounderSetPrivacyStateFailSet,
    OCTToxErrorGroupFounderSetPrivacyStateFailSend,
    OCTToxErrorGroupFounderSetPrivacyStateDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupSendPrivateMessage) {
    OCTToxErrorGroupSendPrivateMessageUnknown,
    OCTToxErrorGroupSendPrivateMessageGroupNotFound,
    OCTToxErrorGroupSendPrivateMessageTooLong,
    OCTToxErrorGroupSendPrivateMessageEmpty,
    OCTToxErrorGroupSendPrivateMessageBadType,
    OCTToxErrorGroupSendPrivateMessagePeerNotFound,
    OCTToxErrorGroupSendPrivateMessageFailSend,
    OCTToxErrorGroupSendPrivateMessageDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupInviteAccept) {
    OCTToxErrorGroupInviteAcceptUnknown,
    OCTToxErrorGroupInviteAcceptBadInvite,
    OCTToxErrorGroupInviteAcceptInitFailed,
    OCTToxErrorGroupInviteAcceptTooLong,
    OCTToxErrorGroupInviteAcceptEmpty,
    OCTToxErrorGroupInviteAcceptPassword,
    OCTToxErrorGroupInviteAcceptCore,
    OCTToxErrorGroupInviteAcceptFailSend,
    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): the group banned us here; refused until it is deleted.
    OCTToxErrorGroupInviteAcceptBanned,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupInviteFriend) {
    OCTToxErrorGroupInviteFriendUnknown,
    OCTToxErrorGroupInviteFriendGroupNotFound,
    OCTToxErrorGroupInviteFriendFriendNotFound,
    OCTToxErrorGroupInviteFriendInviteFail,
    OCTToxErrorGroupInviteFriendFailSend,
    OCTToxErrorGroupInviteFriendDisconnected,
};

typedef NS_ENUM(NSInteger, OCTToxErrorGroupSendCustomPacket) {
    OCTToxErrorGroupSendCustomPacketUnknown,
    OCTToxErrorGroupSendCustomPacketGroupNotFound,
    OCTToxErrorGroupSendCustomPacketTooLong,
    OCTToxErrorGroupSendCustomPacketEmpty,
    OCTToxErrorGroupSendCustomPacketPermissions,
    OCTToxErrorGroupSendCustomPacketDisconnected,
};

/**
 * KHANDAQ (RU wave 1): how tox_iterate has run (OCTTox iterateTimes), for the log of a push wake: after a long sleep
 * toxcore can still say online, until the relays that died meanwhile miss their next ping. In seconds on a clock that
 * counts the sleep.
 */
typedef struct {
    /// Since tox_iterate last ran; -1 before it ever ran.
    NSTimeInterval sinceLast;
    /// The last time it did not run for a second or more (the app suspended, the device asleep): how long; 0 when it
    /// never did. The loop runs again as soon as the app thaws, before a push wake gets to look, so sinceLast alone
    /// reads near 0 then.
    NSTimeInterval lastPause;
    /// How much of that pause the device was awake, on a clock that stops while it sleeps; toxcore's clock counts all of
    /// the pause (docs/NETWORK.md rule 65).
    NSTimeInterval lastPauseAwake;
    /// How long ago tox_iterate ran again after that pause.
    NSTimeInterval sinceLastPause;
} OCTToxIterateTimes;
