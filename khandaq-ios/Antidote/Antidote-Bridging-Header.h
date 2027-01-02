//
//  Use this file to import your target's public headers that you would like to expose to Swift.
//

#import <objcTox/OCTCall.h>
#import <objcTox/OCTChat.h>
#import <objcTox/OCTLargeFileRules.h>
// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): the room of a caption in the fields of a BEGIN, which the
// preview of a send to a group weighs a caption by.
#import <objcTox/OCTBeginCaption.h>
// KHANDAQ (task 18, I1): Argon2id and XChaCha20-Poly1305 of libsodium 1.0.18, for the lock vault.
#import <objcTox/OCTLockCrypto.h>
// KHANDAQ (task 18, I8): the second space's files under its key, and its store for what objcTox keeps.
#import <objcTox/OCTSpaceFiles.h>
#import <objcTox/OCTProfileDefaults.h>
// KHANDAQ (task 55): Camera quality of Settings > Calls, HD or Full HD, for the screen and for a video recorded here.
#import <objcTox/OCTCameraQuality.h>
// KHANDAQ (task 55, 29.12.2026): the camera at a side, as a call, a group's live video and a video message take it.
#import <objcTox/OCTCameraChoice.h>
#import <objcTox/OCTGroupPeer.h>
#import <objcTox/OCTGroupMember.h>
#import <objcTox/OCTChatBadge.h>
#import <objcTox/OCTChatBadgeRules.h>
#import <objcTox/OCTAutoDelete.h>
#import <objcTox/OCTAutoDeleteBook.h>
#import <objcTox/OCTOnlineSeen.h>
// KHANDAQ (docs/KEEP-HISTORY.md): the copies of a profile's history beside its database, and what the chat list
// says of them once.
#import <objcTox/OCTKeepHistory.h>
#import <objcTox/OCTGroupPasswordJoin.h>
#import <objcTox/OCTDefaultFileStorage.h>
// KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): the bytes the packets 186 of version 2 carry, the limit of an edit
// to a person past its characters (ChatMessageEditor).
#import <objcTox/OCTEditSlices.h>
#import <objcTox/OCTFriend.h>
#import <objcTox/OCTFriendRequest.h>
#import <objcTox/OCTManager.h>
#import <objcTox/OCTManagerFactory.h>
#import <objcTox/OCTManagerConfiguration.h>
#import <objcTox/OCTManagerConstants.h>
#import <objcTox/OCTMessageAbstract.h>
#import <objcTox/OCTMessageCall.h>
#import <objcTox/OCTMessageFile.h>
#import <objcTox/OCTMessageText.h>
#import <objcTox/OCTSubmanagerBootstrap.h>
#import <objcTox/OCTSubmanagerCalls.h>
#import <objcTox/OCTSubmanagerCallsDelegate.h>
#import <objcTox/OCTSubmanagerChats.h>
#import <objcTox/OCTSubmanagerFiles.h>
#import <objcTox/OCTSubmanagerFilesProgressSubscriber.h>
#import <objcTox/OCTSubmanagerFriends.h>
#import <objcTox/OCTSubmanagerGroups.h>
#import <objcTox/OCTSubmanagerObjects.h>
#import <objcTox/OCTSubmanagerUser.h>
#import <objcTox/OCTTox.h>
#import <objcTox/OCTToxEncryptSave.h>
#import <objcTox/OCTToxEncryptSaveConstants.h>
#import <objcTox/OCTToxConstants.h>
#import <objcTox/OCTToxReturnWatch.h>
#import <objcTox/OCTView.h>
#import <objcTox/OCTPushPreview.h>
#import <objcTox/OCTPushRows.h>
#import <objcTox/OCTPushRoutes.h>
// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 and 12.8): the rules of the topics of a group, and where a row of a
// group stands as it is stored, by the rules of the chat that the app gives (ForumTopicPlacer).
#import <objcTox/OCTForumTopicRules.h>
#import <objcTox/OCTForumTopicPlaces.h>
// KHANDAQ (GRP-16 stage 3, rules 34 and 35): what the profile holds of a topic, and the limit of the list of topics.
#import <objcTox/OCTForumTopicListRules.h>
// KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): where a text of a person stands as it is stored, with the
// message it quotes as the app finds it (PersonTextQuoteFinder).
#import <objcTox/OCTPersonTextPlace.h>

#undef LOG_INFO
#undef LOG_DEBUG
#import "DDLog.h"
#import "DDASLLogger.h"
#import "DDTTYLogger.h"

#import <LNNotificationsUI/LNNotificationsUI.h>
#import <SDCAlertView/SDCAlertController.h>
#import <UITextView+Placeholder/UITextView+Placeholder.h>
#import <JGProgressHUD/JGProgressHUD.h>

#import "ExceptionHandling.h"
