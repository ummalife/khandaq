// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

@class OCTTox;
@class OCTGroupMemberProofPacket;

/**
 * All delegate methods will be called on main thread.
 */
@protocol OCTToxDelegate <NSObject>

@optional

/**
 * User connection status changed.
 *
 * @param connectionStatus New connection status of the user.
 */
- (void)tox:(OCTTox *)tox connectionStatus:(OCTToxConnectionStatus)connectionStatus;

/**
 * Received friend request from a new friend.
 *
 * @param message Message sent with request.
 * @param publicKey New friend public key.
 */
- (void)tox:(OCTTox *)tox friendRequestWithMessage:(NSString *)message publicKey:(NSString *)publicKey;

/**
 * Message received from a friend.
 *
 * @param message Received message.
 * @param type Type of the message.
 * @param friendNumber Friend number of appropriate friend.
 * @param msgv3HashHex messageV3 Hash as Hexstring or nil.
 * @param sendTimestamp unixtimestamp. if msgv3HashHex is nil then timestamp is ignored and current time is used.
 */
- (void)tox:(OCTTox *)tox friendMessage:(NSString *)message
                                   type:(OCTToxMessageType)type
                           friendNumber:(OCTToxFriendNumber)friendNumber
                           msgv3HashHex:(NSString *)msgv3HashHex
                           sendTimestamp:(uint32_t)sendTimestamp;

/**
 * Send msgV3 high level ACK message.
 *
 * @param message Message text.
 * @param friendNumber Friend number of appropriate friend.
 * @param msgv3HashHex messageV3 Hash as Hexstring.
 * @param sendTimestamp unixtimestamp.
 */
- (void)tox:(OCTTox *)tox sendFriendHighlevelACK:(NSString *)message
                                    friendNumber:(OCTToxFriendNumber)friendNumber
                                    msgv3HashHex:(NSString *)msgv3HashHex
                                   sendTimestamp:(uint32_t)sendTimestamp;
/**
 * Friend's name was updated.
 *
 * @param name Updated name.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendNameUpdate:(NSString *)name friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Friend's Push Token was updated.
 *
 * @param pushToken Updated Push Token.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendPushTokenUpdate:(NSString *)pushToken friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (#179): the friend retracted one of their own 1:1 messages (delete-for-both, "KQ"
 * lossless packet id 187). Addressed by the message's msgV3 hash (uppercase hex).
 */
- (void)tox:(OCTTox *)tox friendMessageDeleteWithMsgv3Hash:(NSString *)msgv3HashHex friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (#208): the friend edited one of their own 1:1 text messages ("KQ" lossless packet id
 * 186). Addressed by the message's msgV3 hash (uppercase hex); editTs is the last-write-wins clock.
 */
- (void)tox:(OCTTox *)tox friendMessageEditWithMsgv3Hash:(NSString *)msgv3HashHex newText:(NSString *)newText editTs:(uint32_t)editTs friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): a keepalive of the friend (185) said something new since their link came up:
 * it is their first, or it says otherwise than the one before it. `reassembles`: they put the chunks of a long text (182)
 * together.
 */
- (void)tox:(OCTTox *)tox friendKeepaliveSaysReassembles:(BOOL)reassembles friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the friend's link has been up for kOCTFriendKeepaliveGraceMs with no
 * keepalive (185) on it: a whole text of ours that waited for one goes in parts now. Told once a link.
 */
- (void)tox:(OCTTox *)tox friendKeepaliveGraceOverWithFriendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (#193): the friend retracted one of their own 1:1 FILE / media / voice messages
 * (delete-for-both, "KQ" packet 187, anchor_type 2). Addressed by the symmetric tox file_id (hex).
 */
- (void)tox:(OCTTox *)tox friendMessageDeleteWithFileIdHex:(NSString *)fileIdHex friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): the friend asks for a file of ours again (packet
 * 164, OCTFileReoffer), by its Tox file id (64 hex, upper case).
 */
- (void)tox:(OCTTox *)tox friendAsksFileAgainWithFileIdHex:(NSString *)fileIdHex friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (#192): the friend added/removed a reaction on a message in our 1:1 chat ("KQ"
 * lossless packet id 188). Addressed by the message's msgV3 hash (uppercase hex).
 */
- (void)tox:(OCTTox *)tox friendMessageReactionWithMsgv3Hash:(NSString *)msgv3HashHex emoji:(NSString *)emoji add:(BOOL)add friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (#192): the friend added/removed a reaction on a FILE / media / voice message in our 1:1
 * chat ("KQ" packet 188, anchor_type 2). Addressed by the symmetric tox file_id (uppercase hex).
 */
- (void)tox:(OCTTox *)tox friendFileReactionWithFileIdHex:(NSString *)fileIdHex emoji:(NSString *)emoji add:(BOOL)add friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): a packet of auto-delete from the friend, as it came: 165, the timer of
 * the chat, or 166, the end of a message. Its shape is checked by the reader (OCTAutoDelete).
 */
- (void)tox:(OCTTox *)tox friendAutoDeletePacket:(NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (0.2.57): the friend has seen every message and file we sent them in our 1:1 chat, up to and
 * including the anchored one (read receipt, "KQ" lossless packet 189). anchorType is 1 for a text, named
 * by its msgV3 id, or 2 for a file, named by its Tox file id; anchorHex is that id in uppercase hex.
 * seenTime is the friend's clock and information only.
 */
- (void)tox:(OCTTox *)tox friendSeenWithAnchorType:(uint8_t)anchorType anchorHex:(NSString *)anchorHex seenTime:(uint32_t)seenTime friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (28.11.2026): a file the friend sent us answers a message ("KQ" lossless packet 191): fileIdHex is the
 * file's Tox file id in uppercase hex, header the reply header a text reply carries, with an empty body.
 */
- (void)tox:(OCTTox *)tox friendFileReplyWithFileIdHex:(NSString *)fileIdHex header:(NSString *)header friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (29.11.2026, DESIGN-contact-ids.md §1): the friend's whole ID ("KQ" lossless packet 161): addressHex is their
 * own address, 76 uppercase hex characters, whose check holds and whose key is the friend's.
 */
- (void)tox:(OCTTox *)tox friendContactAddress:(NSString *)addressHex friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.1): the friend asks the Khandaq apps not to show that they are
 * online, or says that they may ("KQ" lossless packet 163, bit 0 of its flags). Its length, mark and version held
 * (OCTOnlineSeen); any other packet of the id is dropped before it gets here.
 */
- (void)tox:(OCTTox *)tox friendHidesOnline:(BOOL)hidesOnline friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): the friend tells which member of a group they are
 * ("KQ" lossless packet 162): reason 01, they joined it by our invitation; 02, they were in it already when our
 * invitation came. Its length, header and reason held (OCTGroupInviteMemberPacket); the receiver checks the rest: the
 * group is one we are in, and the key is not our own there. groupChatIdHex and memberPublicKeyHex are 64 uppercase hex
 * characters.
 */
- (void)tox:(OCTTox *)tox friendGroupInviteMemberWithReason:(uint8_t)reason
                                             groupChatIdHex:(NSString *)groupChatIdHex
                                         memberPublicKeyHex:(NSString *)memberPublicKeyHex
                                               friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 2): a friend asks whether a member's key in a group is ours,
 * or answers our question about a member ("KQ" lossless packet 162 of why 03, 04 or 05, 37 bytes; its bytes held).
 */
- (void)tox:(OCTTox *)tox friendMemberProofPacket:(OCTGroupMemberProofPacket *)packet friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.4): the founder's word, a change of role asked of the founder or
 * its answer ("KQ" lossless packet 162 of why 06, 07 or 08), with the length toxcore gave, whatever it is: the receiver
 * reads it, and drops what rule 58 drops.
 */
- (void)tox:(OCTTox *)tox friendFounderPacket:(NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (0.2.64): the friend's push preview key (lossless packet 190/01, docs/PUSH_PREVIEWS.md): what
 * we seal the previews of our wakes to that friend with. 32 bytes.
 */
- (void)tox:(OCTTox *)tox friendPushPreviewKey:(NSData *)key friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (0.2.64): the friend's group presence (lossless packet 190/02): one 32-hex hash per group the
 * friend is in, which tells which group member that friend is when we react to their message there.
 */
- (void)tox:(OCTTox *)tox friendGroupPresence:(NSArray<NSString *> *)hashes friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (0.2.69): the friend's group wake set (lossless packet 190/03): the presence hash of each group in which
 * our group messages may wake that friend.
 */
- (void)tox:(OCTTox *)tox friendGroupWake:(NSArray<NSString *> *)hashes friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P1): what the friend's packet 190/04 says: whether its phone wakes a route
 * address of our relay.
 */
- (void)tox:(OCTTox *)tox friendWakesRoute:(BOOL)wakesRoute friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Friend's status message was updated.
 *
 * @param statusMessage Updated status message.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendStatusMessageUpdate:(NSString *)statusMessage friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Friend's status was updated.
 *
 * @param status Updated status.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendStatusUpdate:(OCTToxUserStatus)status friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Friend's isTyping was updated
 *
 * @param isTyping Updated typing status.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendIsTypingUpdate:(BOOL)isTyping friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Friend's Msgv3Capability needs to be updated
 *
 * @param msgv3Capability Updated msgV3 status.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendSetMsgv3Capability:(BOOL)msgv3Capability friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Message that was previously sent by us has been delivered to a friend.
 *
 * @param messageId Id of message. You could get in in sendMessage method.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox messageDelivered:(OCTToxMessageId)messageId friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * Message that was previously sent by us has been delivered to a friend.
 *
 * @param message Received message. UNUSED for now.
 * @param friendNumber Friend number of appropriate friend.
 * @param msgv3HashHex messageV3 Hash as Hexstring.
 * @param sendTimestamp unixtimestamp.
 */
- (void)tox:(OCTTox *)tox friendHighLevelACK:(NSString *)message
                                friendNumber:(OCTToxFriendNumber)friendNumber
                                msgv3HashHex:(NSString *)msgv3HashHex
                               sendTimestamp:(uint32_t)sendTimestamp;

/**
 * Friend's connection status changed.
 *
 * @param status Updated status.
 * @param friendNumber Friend number of appropriate friend.
 */
- (void)tox:(OCTTox *)tox friendConnectionStatusChanged:(OCTToxConnectionStatus)status friendNumber:(OCTToxFriendNumber)friendNumber;

/**
 * This event is triggered when a file control command is received from a friend.
 *
 * When receiving OCTToxFileControlCancel, the client should release the
 * resources associated with the file number and consider the transfer failed.
 *
 * @param control The control command to send.
 * @param friendNumber The friend number of the friend the file is being transferred to or received from.
 * @param fileNumber The friend-specific identifier for the file transfer.
 */
- (void)     tox:(OCTTox *)tox fileReceiveControl:(OCTToxFileControl)control
    friendNumber:(OCTToxFriendNumber)friendNumber
      fileNumber:(OCTToxFileNumber)fileNumber;

/**
 * If the length parameter is 0, the file transfer is finished, and the client's
 * resources associated with the file number should be released. After a call
 * with zero length, the file number can be reused for future file transfers.
 *
 * If the requested position is not equal to the client's idea of the current
 * file or stream position, it will need to seek. In case of read-once streams,
 * the client should keep the last read chunk so that a seek back can be
 * supported. A seek-back only ever needs to read from the last requested chunk.
 * This happens when a chunk was requested, but the send failed. A seek-back
 * request can occur an arbitrary number of times for any given chunk.
 *
 * In response to receiving this callback, the client should call the method
 * `fileSendChunk` with the requested chunk. If the number of bytes sent
 * through that method is zero, the file transfer is assumed complete. A
 * client must send the full length of data requested with this callback.
 *
 * @param friendNumber The friend number of the receiving friend for this file.
 * @param fileNumber The file transfer identifier returned by fileSend.
 * @param position The file or stream position from which to continue reading.
 * @param length The number of bytes requested for the current chunk.
 */
- (void)     tox:(OCTTox *)tox fileChunkRequestForFileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
        position:(OCTToxFileSize)position
          length:(size_t)length;

/**
 * The client should acquire resources to be associated with the file transfer.
 * Incoming file transfers start in the PAUSED state. After this callback
 * returns, a transfer can be rejected by sending a OCTToxFileControlCancel
 * control command before any other control commands. It can be accepted by
 * sending OCTToxFileControlResume.
 *
 * @param fileNumber The friend-specific file number the data received is associated with.
 * @param friendNumber The friend number of the friend who is sending the file transfer request.
 * @param kind The meaning of the file to be sent.
 * @param fileSize Size in bytes of the file about to be received from the client, kOCTToxFileSizeUnknown if unknown or streaming.
 * @param fileName The name of the file.
 */
- (void)     tox:(OCTTox *)tox fileReceiveForFileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
            kind:(OCTToxFileKind)kind
        fileSize:(OCTToxFileSize)fileSize
        fileName:(NSString *)fileName;

/**
 * This method is first called when a file transfer request is received, and
 * subsequently when a chunk of file data for an accepted request was received.
 *
 * When chunk is nil, the transfer is finished and the client should release the
 * resources it acquired for the transfer. After a call with chunk = nil, the
 * file number can be reused for new file transfers.
 *
 * If position is equal to fileSize (received in the fileReceive callback)
 * when the transfer finishes, the file was received completely. Otherwise, if
 * fileSize was kOCTToxFileSizeUnknown, streaming ended successfully when chunk is nil.
 *
 * @param chunk A data containing the received chunk.
 * @param fileNumber The friend-specific file number the data received is associated with.
 * @param friendNumber The friend number of the friend who is sending the file.
 * @param position The file position of the first byte in data.
 */
- (void)     tox:(OCTTox *)tox fileReceiveChunk:(NSData *)chunk
      fileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
        position:(OCTToxFileSize)position;

/**
 * Group message received.
 */
- (void)tox:(OCTTox *)tox groupMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
  messageId:(uint32_t)messageId;

/**
 * Group connection status changed. 1 = connected, 0 = connecting, -1 = disconnected or invalid group,
 * as -[OCTTox groupConnectionStatusForGroupNumber:error:] answers.
 */
- (void)tox:(OCTTox *)tox groupConnectionStatusChanged:(int32_t)status
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * A peer other than self joined the group.
 */
- (void)tox:(OCTTox *)tox groupPeerJoinWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId;

/**
 * A peer's nickname in the group was updated.
 */
- (void)tox:(OCTTox *)tox groupPeerNameUpdate:(NSString *)name
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId;

/**
 * Group invite received from a friend.
 */
- (void)tox:(OCTTox *)tox groupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
 inviteData:(NSData *)inviteData
  groupName:(NSString *)groupName;

/**
 * Friend requested an invite into a group via lossless packet 184.
 */
- (void)tox:(OCTTox *)tox friendGroupInviteRequestFromFriendNumber:(OCTToxFriendNumber)friendNumber
 chatIdData:(NSData *)chatIdData;

/**
 * A peer other than self left the group.
 */
- (void)tox:(OCTTox *)tox groupPeerExitWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
   exitType:(OCTToxGroupExitType)exitType
       name:(NSString *)name
partMessage:(nullable NSString *)partMessage;

/**
 * Custom lossless/lossy packet received in a group.
 */
- (void)tox:(OCTTox *)tox groupCustomPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data;

/**
 * Custom private packet received in a group.
 */
- (void)tox:(OCTTox *)tox groupCustomPrivatePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data;

/**
 * Moderation event in a group (kick, role change).
 */
- (void)tox:(OCTTox *)tox groupModerationWithGroupNumber:(OCTToxGroupNumber)groupNumber
 sourcePeerId:(uint32_t)sourcePeerId
 targetPeerId:(uint32_t)targetPeerId
          event:(OCTToxGroupModEvent)event;

/**
 * Group topic changed.
 */
- (void)tox:(OCTTox *)tox groupTopicUpdate:(NSString *)topic
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId;

/**
 * Group password changed.
 */
- (void)tox:(OCTTox *)tox groupPasswordUpdate:(nullable NSString *)password
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Group topic lock changed.
 */
- (void)tox:(OCTTox *)tox groupTopicLockUpdate:(OCTToxGroupTopicLock)topicLock
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Group peer limit changed.
 */
- (void)tox:(OCTTox *)tox groupPeerLimitUpdate:(uint16_t)peerLimit
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Group privacy state changed.
 */
- (void)tox:(OCTTox *)tox groupPrivacyStateUpdate:(OCTToxGroupPrivacyState)privacyState
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Group voice state changed.
 */
- (void)tox:(OCTTox *)tox groupVoiceStateUpdate:(OCTToxGroupVoiceState)voiceState
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Async group join failure (e.g. peer limit, invalid password).
 */
- (void)tox:(OCTTox *)tox groupJoinFail:(OCTToxGroupJoinFail)failType
groupNumber:(OCTToxGroupNumber)groupNumber;

/**
 * Private message in a group.
 */
- (void)tox:(OCTTox *)tox groupPrivateMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId;

@end
