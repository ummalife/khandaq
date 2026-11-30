// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxConstants.h"
#import <toxcore/tox.h>

const OCTToxFriendNumber kOCTToxFriendNumberFailure = UINT32_MAX;
const OCTToxFileNumber kOCTToxFileNumberFailure = UINT32_MAX;
const OCTToxFileSize kOCTToxFileSizeUnknown = UINT64_MAX;

NSString *const kOCTToxErrorDomain = @"me.dvor.objcTox.OCTToxErrorDomain";

const NSUInteger kOCTToxAddressLength = 2 * TOX_ADDRESS_SIZE;
const NSUInteger kOCTToxPublicKeyLength = 2 * TOX_PUBLIC_KEY_SIZE;
const NSUInteger kOCTToxSecretKeyLength = 2 * TOX_SECRET_KEY_SIZE;
const NSUInteger kOCTToxMaxNameLength = TOX_MAX_NAME_LENGTH;
const NSUInteger kOCTToxMaxStatusMessageLength = TOX_MAX_STATUS_MESSAGE_LENGTH;
const NSUInteger kOCTToxMaxFriendRequestLength = TOX_MAX_FRIEND_REQUEST_LENGTH;
const NSUInteger kOCTToxMaxMessageLength = TOX_MAX_MESSAGE_LENGTH;
const NSUInteger kOCTToxMaxCustomPacketSize = TOX_MAX_CUSTOM_PACKET_SIZE;
const NSUInteger kOCTMaxEditTextBytes = 1300;
const NSUInteger kOCTToxMaxFileNameLength = TOX_MAX_FILENAME_LENGTH;

const NSUInteger kOCTToxHashLength = TOX_HASH_LENGTH;
const NSUInteger kOCTToxFileIdLength = TOX_FILE_ID_LENGTH;

const OCTToxGroupNumber kOCTToxGroupNumberFailure = UINT32_MAX;

const NSUInteger kOCTToxGroupChatIdLength = TOX_GROUP_CHAT_ID_SIZE;
const NSUInteger kOCTToxGroupChatIdHexLength = 2 * TOX_GROUP_CHAT_ID_SIZE;
const NSUInteger kOCTToxGroupMaxMessageLength = TOX_GROUP_MAX_MESSAGE_LENGTH;
const NSUInteger kOCTToxGroupMaxPrivateMessageLength = TOX_GROUP_MAX_MESSAGE_LENGTH - 1;
const NSUInteger kOCTToxGroupMaxGroupNameLength = TOX_GROUP_MAX_GROUP_NAME_LENGTH;
const NSUInteger kOCTToxGroupMaxPartLength = TOX_GROUP_MAX_PART_LENGTH;
// KHANDAQ (#iOS group member limit): default public-group cap raised 100 -> 1000 (tester: "лимит
// маловат"). This is only the DEFAULT; the founder can set 1..65535 in the group settings. The Tox NGC
// protocol ceiling is 65535 (uint16 maxpeers, no clamp in toxcore).
const int32_t kOCTDefaultGroupPeerLimit = 1000;
