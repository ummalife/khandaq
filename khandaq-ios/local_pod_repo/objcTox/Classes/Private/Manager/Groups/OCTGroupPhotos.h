// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTGroupPhotoState;

NS_ASSUME_NONNULL_BEGIN

/**
 * What OCTGroupPhotos needs of the app: its clock and its waits, toxcore, the decoder, the group's log and the store
 * of the profile. Called on the main thread. Groups by their chat id in upper case; members by their key in the group
 * in upper case. A role is an OCTToxGroupRole, -1 when toxcore cannot say.
 */
@protocol OCTGroupPhotosPlatform <NSObject>

- (int64_t)groupPhotoNowMs NS_SWIFT_NAME(groupPhotoNowMs());
/// A number from 0 to bound - 1.
- (uint32_t)groupPhotoRandom:(uint32_t)bound NS_SWIFT_NAME(groupPhotoRandom(_:));
/// Runs `block` on the main thread `seconds` later; what it returns cancels it.
- (dispatch_block_t)groupPhotoAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block NS_SWIFT_NAME(groupPhotoAfter(_:run:));

/// The group's number in toxcore now; -1 when toxcore does not have it.
- (int64_t)groupPhotoGroupNumberOfChatId:(NSString *)chatId NS_SWIFT_NAME(groupPhotoGroupNumber(chatId:));
- (nullable NSString *)groupPhotoChatIdOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoChatId(groupNumber:));
/// Whether the group is connected on this device, as its other settings ask (rule 2).
- (BOOL)groupPhotoConnected:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoConnected(_:));
- (NSInteger)groupPhotoSelfRole:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoSelfRole(_:));
- (nullable NSString *)groupPhotoSelfKey:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoSelfKey(_:));
- (NSInteger)groupPhotoRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoRole(peer:group:));
- (nullable NSString *)groupPhotoKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoKey(peer:group:));
/// The number of the member of that key while toxcore reaches it; -1 otherwise.
- (int64_t)groupPhotoPeerOfKey:(NSString *)key group:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoPeer(key:group:));
/// The members toxcore reaches now, ourselves left out.
- (NSArray<NSNumber *> *)groupPhotoPeersOnline:(uint32_t)groupNumber NS_SWIFT_NAME(groupPhotoPeersOnline(_:));
- (BOOL)groupPhotoSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet NS_SWIFT_NAME(groupPhotoSend(group:packet:));
- (BOOL)groupPhotoSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
    NS_SWIFT_NAME(groupPhotoSend(peer:group:packet:));

/// Whether the system decodes the JPEG (rules 9 and 24).
- (BOOL)groupPhotoDecodes:(NSData *)jpeg NS_SWIFT_NAME(groupPhotoDecodes(_:));
/// The service line of rule 37 in the group's log, naming the peer; peerId -1: ourselves.
- (void)groupPhotoLineInGroup:(uint32_t)groupNumber peerId:(int64_t)peerId removed:(BOOL)removed
    NS_SWIFT_NAME(groupPhotoLine(group:peerId:removed:));

/// The state the profile holds for the group; nil for none (rule 29).
- (nullable OCTGroupPhotoState *)groupPhotoStateOfChatId:(NSString *)chatId NS_SWIFT_NAME(groupPhotoState(chatId:));
/// The JPEG of the state held; nil while it has not come.
- (nullable NSData *)groupPhotoJpegOfChatId:(NSString *)chatId NS_SWIFT_NAME(groupPhotoJpeg(chatId:));
/// The state, and its JPEG or none, written together in place of what was held (rules 14 and 29).
- (BOOL)groupPhotoPutState:(OCTGroupPhotoState *)state jpeg:(nullable NSData *)jpeg chatId:(NSString *)chatId
    NS_SWIFT_NAME(groupPhotoPut(state:jpeg:chatId:));

@end

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md sections 5 and 6): a group's photo on this device, over the rules of OCTGroupPhoto:
 * the states and photos that come by either path, the asks for a missing JPEG one at a time with their waits, the
 * answers to the asks of others with their pace, what a founder or moderator sends to a peer that joins, and a change
 * made here with its pace of 30 s. The counts are kept in memory (rule 27): a start of the app begins them afresh.
 * Main thread only, as toxcore's callbacks of objcTox. Logs say what happened by the group's number, never a JPEG, a
 * hash or a state (rule 33). The same as Android's GroupPhotos.java.
 */
@interface OCTGroupPhotos : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupPhotosPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupPhotosPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// Whether a group's custom packet is one of this contract (02 6A, 02 6B, 02 6C), of any length.
+ (BOOL)isGroupPhotoPacket:(NSData *)data NS_SWIFT_NAME(isGroupPhotoPacket(_:));
/// A packet of this contract from a peer, by either path (rule 18).
- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(packet(_:groupNumber:peerId:));
/// toxcore's peer join (rule 20).
- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(peerJoined(groupNumber:peerId:));

/// Done when this device may set, change or remove the group's photo now; NotAllowed or NotConnected otherwise (rules 1
/// to 3), as OCTGroupPhotoResult.
- (NSInteger)allowedForChatId:(NSString *)chatId NS_SWIFT_NAME(allowed(chatId:));
/// A change made here: the JPEG of the new photo, or nil to remove it (rules 13, 19 and 26); an OCTGroupPhotoResult.
- (NSInteger)changeChatId:(NSString *)chatId jpeg:(nullable NSData *)jpeg NS_SWIFT_NAME(change(chatId:jpeg:));
/// The group went from this device (rule 30): its asks, waits and counts go.
- (void)forgetChatId:(NSString *)chatId NS_SWIFT_NAME(forget(chatId:));

@end

NS_ASSUME_NONNULL_END
