/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "src/model/air/airconversation.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airnetwork.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airstart.h"
#include "src/persistence/profilefile.h"
#include "src/widget/air/airtokens.h"

#include <QDate>
#include <QDateTime>
#include <QLocale>
#include <QString>
#include <QVector>

namespace Air {
struct MessageFooter;
enum class FooterState;
} // namespace Air

/**
 * Every word the Air screen says, in one place: the redesign's vocabulary (design/redesign/02-plan.md,
 * section 7) with the same wording as the iOS and Android clients. The source texts are English; the
 * translations live in the translations/ directory under the "Air" context.
 */
namespace AirStrings {

enum class Text
{
    You,
    YouHint,
    StatusMenu,
    NetDirect,
    NetRelay,
    NetConnecting,
    NetOffline,
    NetHint,
    NoNetworkTitle,
    NoNetworkNote,
    NoNetworkConnecting,
    NoNetworkBack,
    // The band of a new version (0.2.65).
    UpdateAvailable,
    UpdateDownloaded,
    UpdateInstall,
    UpdateNotes,
    UpdateHide,
    UpdateDownloading,
    UpdatePreparing,
    UpdateRestarting,
    UpdateFailedDownload,
    UpdateFailedIntegrity,
    UpdateFailedUnpack,
    UpdateFailedDeclined,
    UpdateFailedStart,
    UpdateManualDeb,
    UpdateManualFile,
    UpdateNoteIntro,
    UpdateNoteAction,
    // KHANDAQ (task 15): the update window (docs/UPDATES.md section 8).
    UpdateTitle,
    UpdateTitleImportant,
    UpdateTitleRequired,
    UpdateCurrent,
    UpdateNew,
    UpdateMore,
    UpdateLater,
    UpdateReasonSecurity,
    UpdateReasonCompatibility,
    UpdateBusy,
    UpdateWaiting,
    UpdateContinue,
    UpdateInstalling,
    UpdateAdminPrompt,
    UpdateFailedInstall,
    // KHANDAQ (names, 30.11.2026): the band of an own name that breaks the name rules (NAMES.md
    // §3.5).
    NameBandTitle,
    NameBandFix,
    CommandPlaceholder,
    CommandKeyHint,
    NewContact,
    Groups,
    FileTransfers,
    Favorites,
    Settings,
    FilterRequests,
    FilterTransit,
    SectionLive,
    SectionAway,
    SectionSaved,
    SectionMessages,
    RequestTag,
    RequestKey,
    RequestAccept,
    RequestDecline,
    ReachLive,
    ReachRelay,
    ReachPending,
    ReachConnecting,
    ReachGroupOnline,
    ReachGroupNone,
    ReachJustNow,
    ReachMinutes,
    ReachHours,
    ReachDays,
    ReachLongAgo,
    DeliveryTransit,
    DeliverySent,
    DeliveryDelivered,
    DeliverySeen,
    DeliveryFailed,
    TransitFlag,
    UnreadCount,
    Mentioned,
    MentionsYou,
    // KHANDAQ (task 19 B, 03.12.2026): the marks of new reactions and unread mentions, spoken, and
    // the jump buttons of the conversation (docs/DESIGN-chatlist-badges.md §7).
    NewReactionsCount,
    MentionsCount,
    NextMention,
    NextReaction,
    MarkAllRead,
    TranscriptName,
    TranscriptUnread,
    HintRequestSent,
    HintNoMessages,
    // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 3): the line of a text with no words.
    PreviewNoWords,
    Typing,
    // KHANDAQ (beta ideas 2026-11-20): words typed in a conversation and not sent.
    DraftPreview,
    FileMessage,
    RowActions,
    AddFavorite,
    RemoveFavorite,
    // KHANDAQ (task 19C, G-08): the list menu of a contact, in the words of the phones.
    ContactRemove,
    // KHANDAQ (wave 1, 30.11.2026): pinned chats, Saved Messages first.
    ChatPin,
    ChatUnpin,
    ChatPinLimit,
    EmptyNothingTitle,
    EmptyNothingBody,
    EmptyNoMatchTitle,
    EmptyNoMatchBody,
    EmptyNoRequestsTitle,
    EmptyNoRequestsBody,
    EmptyNoTransitTitle,
    EmptyNoTransitBody,
    EmptyNoFavoritesTitle,
    EmptyNoFavoritesBody,
    EmptyShowAll,
    ThemeSystem,
    ThemeLight,
    ThemeDark,
    GroupNamePrompt,
    ChatList,
    // The conversation (stage 2).
    DeliverySending,
    ChatSearch,
    // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): where a search of a chat stands.
    ChatSearchCounter,
    ChatCall,
    ChatVideo,
    ChatDossierHint,
    DossierCloseHint,
    DayToday,
    DayYesterday,
    PresenceRelay,
    PresencePending,
    PresenceInGroup,
    AwayJustNow,
    AwayMinutes,
    AwayHours,
    AwayDays,
    AwayLong,
    ComposePlaceholder,
    ComposeSend,
    ComposeSave,
    ComposeAttach,
    ComposeEmoji,
    ComposeVoice,
    ComposeVoiceCancel,
    ComposeRecording,
    ComposeRecordingPaused,
    ComposeVoicePause,
    ComposeVoiceResume,
    ComposeHintSaved,
    ComposeHintSelfConnecting,
    ComposeHintSelfOffline,
    BytesLeft,
    BytesOverParts,
    TrayHead,
    TrayWait,
    TrayWaitWake,
    TrayItemHint,
    TrayCollapseHint,
    TrayExpandHint,
    TrayCancel,
    TrayEdit,
    FailedRetry,
    FailedRetryHint,
    FailedItemHint,
    Retry,
    DossierLinkTitle,
    DossierLinkDirect,
    DossierLinkRelay,
    DossierLinkNone,
    PathRelay,
    DossierNotificationsTitle,
    DossierNoWake,
    DossierMute,
    DossierMutedNote,
    DossierVerifyTitle,
    DossierNotVerified,
    DossierVerified,
    DossierVerify,
    DossierUnverify,
    VerifyMessage,
    VerifyMatch,
    DossierKeyTitle,
    DossierCopyKey,
    DossierKeyCopied,
    DossierIdLater,
    DossierQr,
    QrKeyHeading,
    QrKeySubtitle,
    DossierFilesTitle,
    AttachmentsTitle,
    AttachmentsFiles,
    AttachmentsAudio,
    AttachmentsVoice,
    AttachmentsEmpty,
    AttachmentsNotDownloaded,
    AttachmentsGone,
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 8): the gallery of a chat.
    AttachmentsMedia,
    AttachmentsVoiceMessages,
    AttachmentsReadFailed,
    ShowInChat,
    MessageNotOnDevice,
    AttachmentMeta,
    AttachmentShowInFolder,
    DossierClearHistory,
    DossierClearHistoryTitle,
    DossierClearHistoryMessage,
    DossierClearHistoryWaiting,
    DossierBlock,
    DossierBlockHint,
    BlockTitle,
    BlockMessage,
    Cancel,
    BlockedTitle,
    BlockedNone,
    BlockedSectionNote,
    BlockedEmpty,
    BlockedNote,
    Unblock,
    KeyUnblocked,
    DossierRemove,
    DossierRemoveTitle,
    DossierRemoveMessage,
    DossierRename,
    SavedTitle,
    HintSaved,
    NoteDelete,
    NoteDeleteTitle,
    NoteDeleteMessage,
    NoteEdit,
    NoteEditing,
    NoteEditCancel,
    EditTooLong,
    EditFailed,
    Delete,
    SizeBytes,
    SizeKilobytes,
    SizeMegabytes,
    SizeGigabytes,
    TransferSpeed,
    // New contact (E11) and the start of an ID in the command line (E3).
    NcIdLabel,
    NcIdPlaceholder,
    NcRulerKey,
    NcRulerAntispam,
    NcRulerCheck,
    NcRulerPart,
    NcVerdictEmpty,
    NcVerdictLeft,
    NcVerdictBad,
    NcVerdictNotValid,
    NcVerdictOwn,
    NcVerdictContact,
    NcKeyOwn,
    NcKeyContact,
    NcKeyNotId,
    NcVerdictTheyAsked,
    NcVerdictBlocked,
    NcVerdictOk,
    NcWhyWhole,
    NcWhyOwn,
    NcWhyFix,
    NcWhyContact,
    NcWhyTheyAsked,
    NcOpenChat,
    NcOpenRequests,
    NcPaste,
    NcClear,
    NcMessageLabel,
    NcMessageNote,
    NcMessageTooLong,
    NcGreeting,
    NcSend,
    NcSendFailed,
    NcOwnTitle,
    NcOwnNote,
    NcCopy,
    NcCopied,
    NcImport,
    NcSentTitle,
    NcSentText,
    NcAcceptedTitle,
    NcAcceptedText,
    NcThem,
    NcDone,
    NcPathWaiting,
    NcPathLive,
    Close,
    CmdNewContact,
    CmdIdOk,
    CmdIdLeft,
    CmdIdOwn,
    CmdIdBad,
    CmdIdNotValid,
    CmdIdContact,
    CmdKeyOwn,
    CmdKeyNotId,
    CmdJoinGroup,
    CmdJoinGroupNote,
    CmdOpenGroup,
    CmdGroupListed,
    NoChatOpen,
    // Requests and group invitations (E12).
    InviteTag,
    InviteFrom,
    InviteWait,
    InviteJoin,
    RequestDeclined,
    InviteDeclined,
    Undo,
    RequestAcceptFailed,
    InviteJoinFailed,
    // Groups, roles, the observer, New group and private messages (E13 to E15).
    GroupRoleFounder,
    GroupRoleModerator,
    GroupRoleMember,
    GroupRoleObserver,
    GroupAuthorRole,
    GroupYouFounder,
    GroupYouModerator,
    GroupYouMember,
    GroupYouObserver,
    GroupHeader,
    GroupHeaderNone,
    GroupHeaderOffline,
    GroupHeaderOpenNone,
    GroupHeaderOpenOffline,
    GroupHintOffline,
    GroupHintAlone,
    GroupHintNobody,
    GroupDossierHint,
    GroupReadOnlyObserver,
    GroupReadOnlyModerators,
    GroupReadOnlyFounder,
    GroupAskModerator,
    GroupAskFounder,
    GroupAskNobody,
    GroupAskChoose,
    GroupMemberStatus,
    GroupMemberOffline,
    GroupMemberYou,
    GroupMemberHint,
    GroupSelfName,
    GroupSelfNameNote,
    GroupYourRole,
    GroupWhoGetsNow,
    GroupWhoGetsNowNote,
    GroupWhoGetsNowOpenNote,
    GroupMembers,
    GroupMembersSeen,
    GroupMembersOld,
    GroupSearchMembers,
    GroupNobodyFound,
    GroupKey,
    GroupCopyKey,
    GroupInvite,
    GroupKeyCopied,
    GroupQrHeading,
    GroupQrSubtitle,
    GroupKeyHidden,
    // KHANDAQ (GRP-30, docs/LINKS.md section 5): the link of a group in its dossier, in the words
    // of Android (strings_links.xml).
    GroupShareLink,
    GroupInvitationText,
    GroupInvitationUnnamed,
    GroupLinkNoPassword,
    GroupMutedNote,
    GroupUnmutedNote,
    GroupLeave,
    GroupLeaveNote,
    // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 4): Khandaq Community explains itself.
    CommunityHintTitle,
    CommunityHintCard,
    CommunityHintInfo,
    CommunityHintGotIt,
    GroupLeaveTitle,
    GroupLeaveMessage,
    GroupLeavePrivateMessage,
    GroupLeaveVerb,
    GroupLeaveKeep,
    GroupLeaveDelete,
    GroupLeftBar,
    GroupWritePrivately,
    GroupMakeModerator,
    GroupMakeMember,
    GroupMakeObserver,
    GroupRemove,
    GroupMakeModeratorTitle,
    GroupMakeMemberTitle,
    GroupMakeObserverTitle,
    GroupRemoveTitle,
    GroupMakeModeratorMessage,
    GroupMakeMemberMessage,
    GroupMakeObserverMessage,
    GroupRemoveMessage,
    GroupNowModerator,
    GroupNowMember,
    GroupNowObserver,
    GroupRemoved,
    GroupChangeFailed,
    GroupOpenTitle,
    GroupOpenMessage,
    GroupOpenVerb,
    InviteOnlineNote,
    InviteChooseFirst,
    InviteWhenOnline,
    InviteNoContacts,
    InviteNobodyFound,
    InviteSearch,
    // KHANDAQ (29.11.2026, inbox #70): a contact who is in the group already.
    InviteAlreadyMember,
    InviteMenuAlreadyMember,
    InviteAlreadyMemberNotice,
    NewGroupTitle,
    NewGroupName,
    NewGroupNamePlaceholder,
    NewGroupNameNote,
    NewGroupPrivacy,
    PrivacyInviteOnly,
    PrivacyInviteOnlyNote,
    PrivacyOpen,
    PrivacyOpenNote,
    NewGroupInviteNote,
    NewGroupCreate,
    NewGroupNameFirst,
    NewGroupNameTooLong,
    NewGroupFailed,
    NewGroupJoinLink,
    NewGroupCreateLink,
    JoinTitle,
    JoinKeyNote,
    JoinKeyBad,
    // KHANDAQ (GRP-30): a person's ID in the key field, in the words of Android.
    JoinKeyPerson,
    JoinAlready,
    JoinOpen,
    // KHANDAQ (parity CNT-03): a QR code read from a picture.
    QrRead,
    QrFromPicture,
    QrFromClipboard,
    QrFromScreen,
    QrReading,
    QrNoId,
    QrNone,
    QrNoPicture,
    QrUnreadable,
    QrTooLarge,
    // KHANDAQ (parity CNT-03, wave 3): a QR code read with the camera (docs/LINKS.md section 7).
    QrFromCamera,
    QrCameraTitle,
    QrCameraPoint,
    QrNoCameraTitle,
    QrNoCamera,
    QrCameraDeniedTitle,
    QrCameraDenied,
    QrCameraFailed,
    // KHANDAQ (parity CNT-03): QR from the screen where the system lets no program record it.
    QrScreenDeniedTitle,
    QrScreenDenied,
    // KHANDAQ (parity GRP-06): the history of a group on this device.
    GroupHistory,
    GroupRemoveSystem,
    GroupRemoveSystemTitle,
    GroupRemoveSystemMessage,
    GroupRemoveSystemAction,
    GroupClearHistory,
    GroupClearHistoryTitle,
    GroupClearHistoryMessage,
    GroupHistoryNote,
    // KHANDAQ (parity GRP-05): the settings of a group, and joining one with a password.
    GroupWrite,
    GroupVoiceAll,
    GroupVoiceAllNote,
    GroupVoiceModerators,
    GroupVoiceFounder,
    GroupNameLock,
    GroupTopicLock,
    GroupPassword,
    GroupPasswordSet,
    GroupPasswordNone,
    GroupPasswordNote,
    GroupPasswordTooLong,
    GroupLimit,
    GroupLimitFull,
    GroupLimitRange,
    GroupSettingsFounder,
    GroupSettingsOffline,
    GroupSettingSaved,
    // KHANDAQ (inbox #137, 04.12.2026): History for new members (DESIGN-history-new-members.md,
    // section 6), and the words of a picture a new member got as a preview.
    GroupNewMemberHistory,
    GroupNewMemberHistoryVisible,
    GroupNewMemberHistoryHidden,
    GroupNewMemberHistoryVisibleNote,
    GroupNewMemberHistoryPublicNote,
    GroupNewMemberHistoryPrivateNote,
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rules 18, 25 and 26): a member list hidden
    // from the ordinary members: the switch and its note, the line under the rows, the lines of the log.
    GroupHiddenListSwitch,
    GroupHiddenListNote,
    GroupHiddenListOthers,
    GroupHiddenListHid,
    GroupHiddenListShowed,
    HistoryPreviewOnly,
    GroupBadPassword,
    GroupIsFull,
    GroupEnterPassword,
    JoinPasswordHint,
    JoinPasswordNote,
    JoinAsksPassword,
    PrivateTitle,
    PrivateNote,
    PrivateEmpty,
    PrivateReceived,
    PrivateFailed,
    // KHANDAQ (26.11.2026): a member to contacts, private messages in the feed, @mentions.
    PrivateNoteTo,
    PrivateNoteToYou,
    GroupContactAdd,
    GroupContactOpen,
    GroupContactWaiting,
    GroupContactSent,
    GroupContactFailed,
    GroupContactAdded,
    GroupContactFrom,
    GroupContactBand,
    GroupContactWords,
    GroupMemberKeyTitle,
    GroupMemberKeyNote,
    /** KHANDAQ (task 46, GRP-31, rule 22): the same without "Use Add to contacts.", not offered then. */
    GroupMemberKeyNoteAlone,
    GroupMemberKeptLink,
    CmdMemberTitle,
    CmdMemberNote,
    MentionListName,
    GroupMemberMute,
    GroupMemberUnmute,
    GroupMemberMuted,
    GroupMemberUnmuted,
    GroupMemberHide,
    GroupMemberShow,
    GroupMemberDetails,
    GroupMemberBotInfo,
    GroupMemberPageTitle,
    GroupMemberMutedWord,
    GroupMemberBotTitle,
    GroupMemberBotBody,
    GroupMemberNotHere,
    GroupMemberHidden,
    GroupMemberShown,
    GroupMembersCount,
    GroupBytesOver,
    InviteSendCount,
    InviteSent,
    InviteLater,
    NewGroupCreateInvite,
    GroupObserverNoPrivate,
    // Files, voice notes and calls in the transcript (E8, E9).
    FileAccept,
    FileDecline,
    FilePause,
    FileResume,
    FileCancel,
    FileSendAgain,
    FileOpen,
    FileShowInFolder,
    FileShow,
    FileLeft,
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md sections 6 and 7): the line of a file
    // under way with its speed and its time left, and the words of a time left.
    FileProgress,
    FileEtaLessThanMinute,
    FileEtaMinutes,
    FileEtaHours,
    FileEtaHoursMinutes,
    FileEtaMoreThanDay,
    FilePaused,
    FilePausedThere,
    FileWaitsAccept,
    FileWaitsMembers,
    FileDownloadStopped,
    FileStoppedByYou,
    FileStoppedSenderOffline,
    FileStoppedSilence,
    FileStoppedAppClosed,
    FileCancelledThere,
    FileNotSent,
    FileWaitsConnection,
    FileWaitsTap,
    FileNameAndSize,
    FileSaveTitle,
    GroupFileLimit,
    FileNotSentTitle,
    FileAcceptFailedTitle,
    FileOffline,
    FileTooLarge,
    FileEmpty,
    FileUnreadable,
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md): a photo or a video that could not be cleaned, and the way to send
    // photos and videos as files, as they are.
    MediaNotCleaned,
    FilesSendAsFiles,
    MediaSendAsFile,
    FileNotWritable,
    FileGroupNotConnected,
    // KHANDAQ (task 14, docs/LARGE-FILES.md section 7): no room, an earlier Khandaq of the person,
    // a file of theirs over the cap.
    FileNoSpace,
    // KHANDAQ (task 14, desktop part 2, G6): the copies into Saved Messages, as Android says them.
    SavedSaving,
    SavedFilesFailed,
    FileTheirLimit,
    FileIncomingOverLimit,
    // KHANDAQ (inbox #106, task 14): a file of a member asked for again.
    FileDownloadAgain,
    // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): a file of a person asked for
    // again, unanswered.
    FileNotSentAgain,
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the question before a long
    // send to a group.
    LongSendTitle,
    LongSendAbout,
    LongSendMoreThanDay,
    LongSendPersonal,
    LongSendPersonalLimit,
    LongSendBlocked,
    // KHANDAQ (task 14, desktop part 2, section 3): the text for the members whose Khandaq drops
    // the v2 offer of a file of ours.
    FileUpdateNotice,
    // The dialog before files are sent (beta ideas 2026-11-20).
    FilesSendTitle,
    FilesSendMore,
    FilesAddMore,
    // KHANDAQ (parity MED-02, 10.12.2026): a photo cropped and turned before it goes, in the phones' words.
    PhotoEdit,
    PhotoEditFailed,
    PhotoCropTitle,
    PhotoCropArea,
    PhotoCropOriginal,
    PhotoCropRotate,
    PhotoCropSetBack,
    PhotoCropCancel,
    PhotoCropDone,
    // KHANDAQ (parity MED-02, 11.12.2026): Draw and write on a photo before it goes, in the phones' words.
    PhotoMarkupTitle,
    PhotoMarkupArea,
    PhotoMarkupCancel,
    PhotoMarkupDone,
    PhotoMarkupUndo,
    PhotoMarkupText,
    PhotoMarkupAddText,
    PhotoMarkupTextHint,
    PhotoMarkupTextOk,
    PhotoMarkupWhite,
    PhotoMarkupBlack,
    PhotoMarkupRed,
    PhotoMarkupYellow,
    PhotoMarkupGreen,
    PhotoMarkupBlue,
    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 8): video messages, the circles.
    VideoMessage,
    VideoMessageLength,
    VideoMessageFrom,
    VideoMessageNotPlayed,
    VideoMessagePlay,
    // KHANDAQ (MED-04): the controls of a video in the viewer, the phones' words.
    VideoPlay,
    VideoPause,
    VideoMute,
    VideoUnmute,
    VideoVolume,
    VideoPosition,
    VideoMore,
    VideoOpenElsewhere,
    // KHANDAQ (task 26, desktop): recording a video message with the button of the field.
    RecordVideo,
    RecordSwitchToVideo,
    RecordSwitchToVoice,
    RecordButtonHint,
    RecordSlideToCancel,
    RecordHoldTooShort,
    CircleSwitchCamera,
    CircleStop,
    CircleCancel,
    CircleDelete,
    CircleAccess,
    CircleFailed,
    VoiceNote,
    QuotedAudio,
    FileWithoutName,
    VoiceTooShort,
    VoiceNoMicrophone,
    VoiceOffline,
    VoiceMicMessage,
    VoiceNotSaved,
    VoiceLimitSent,
    VoiceListen,
    VoicePause,
    VoicePositionOfLength,
    VoiceSpeedName,
    VoiceFailedTitle,
    TryAgain,
    Ok,
    Details,
    SupportCode,
    CopyCode,
    CallEntry,
    CallEntryCutOff,
    CallMissed,
    CallNoAnswer,
    CallOutgoing,
    CallIncoming,
    CallCalling,
    CallOfflineTitle,
    CallOfflineWait,
    CallOfflineWaitWake,
    CallWaitAction,
    CallWaiting,
    CallWaitingNote,
    CallWaitingNoteWake,
    CallCancel,
    CallMicTitle,
    CallMicMessage,
    CallCameraTitle,
    CallCameraMessage,
    CallOpenSettings,
    CallAudioOnly,
    CallAnswer,
    CallAnswerVideo,
    CallDecline,
    CallEnd,
    CallMicMute,
    CallMicUnmute,
    CallSoundMute,
    CallSoundUnmute,
    CallStartFailedTitle,
    CallAnswerFailedTitle,
    CallAlreadyOn,
    CallNotCalling,
    // KHANDAQ (calls stage, 26.11): the controls and the link chip of the video call stage.
    CallMicrophone,
    CallSound,
    CallSelfView,
    CallMessages,
    CallFullScreen,
    CallLinkDirect,
    CallLinkRelay,
    CallLinkNone,
    YouQr,
    YouCopyId,
    YouIdCopied,
    YouCopyQr,
    YouQrCopied,
    YouSaveQr,
    YouQrFilter,
    YouQrSaved,
    YouQrSaveFailedTitle,
    YouPhoto,
    YouPhotoHint,
    YouPhotoChoose,
    YouPhotoRemove,
    YouPhotoFilter,
    YouPhotoFailedTitle,
    YouPhotoUnreadable,
    YouPhotoTooLarge,
    YouName,
    YouNamePlaceholder,
    YouStatus,
    YouStatusPlaceholder,
    YouSaved,
    YouDetails,
    YouConnection,
    YouPresenceOnline,
    YouPresenceOffline,
    YouPartKey,
    YouPartAntispam,
    YouPartCheck,
    // KHANDAQ (links, task 11): the profile link, the card a link opens, the paste of first launch.
    YouCopyLink,
    YouLinkCopied,
    YouShare,
    YouCopyInvitation,
    YouInvitationCopied,
    YouInvitationText,
    YouResetLink,
    YouResetLinkTitle,
    YouResetLinkMessage,
    YouResetLinkAction,
    YouLinkReset,
    // KHANDAQ (My profile, task 20, docs/DESIGN-my-profile.md section 6).
    YouPageTitle,
    YouQrTitle,
    YouQrScan,
    YouQrOpens,
    YouMore,
    YouEditName,
    YouEditStatus,
    YouChangePhoto,
    YouShowQr,
    YouIdLoading,
    LinkCardTitle,
    LinkGroupCardTitle,
    LinkErrorTitle,
    LinkNameFromLink,
    LinkContactFallback,
    LinkGroupFallback,
    LinkShowWholeId,
    LinkSelf,
    LinkBlocked,
    LinkRequestSent,
    LinkRequestReceived,
    LinkAcceptRequest,
    LinkAddContact,
    LinkJoinGroup,
    LinkSendMessage,
    LinkDamaged,
    LinkUpdate,
    LinkNotKhandaq,
    LinkEnterId,
    LinkGetUpdate,
    StartInviteQuestion,
    StartInvitePaste,
    YouPassword,
    YouPasswordOn,
    YouPasswordOff,
    YouPasswordSet,
    YouPasswordChange,
    YouPasswordNew,
    YouPasswordChanged,
    YouPasswordRemove,
    YouPasswordRemoveTitle,
    YouPasswordRemoveMessage,
    YouPasswordRemoveAction,
    YouPasswordRemoved,
    YouPasswordFailedTitle,
    YouPasswordFailedMessage,
    YouFile,
    YouRename,
    YouRenameTitle,
    YouRenameLabel,
    YouRenamed,
    YouRenameFailedTitle,
    YouRenameExists,
    YouRenameError,
    YouExport,
    YouExportNote,
    YouExportFilter,
    YouExported,
    YouExportFailedTitle,
    YouNotWritable,
    YouLogout,
    YouLogoutTitle,
    YouLogoutMessage,
    YouLogoutMessageNoPassword,
    YouDelete,
    YouDeleteTitle,
    YouDeleteMessage,
    YouDeleteFailedTitle,
    YouDeleteLeftFiles,
    // First launch, sign-in and moving a profile in (E19, E20).
    StartStep,
    StartBack,
    StartNameTitle,
    StartNameBody,
    StartNamePlaceholder,
    StartNameFirst,
    StartNext,
    StartMoveProfile,
    // KHANDAQ (beta ideas 2026-11-20): the photo that can come with the name.
    StartPhotoHint,
    StartPhotoFailedTitle,
    StartDefaultFolder,
    StartPasswordTitle,
    StartPasswordBody,
    StartPasswordSet,
    StartPasswordSetDetail,
    StartPasswordSkip,
    StartPasswordSkipDetail,
    StartPasswordPlaceholder,
    StartRepeatPlaceholder,
    StartPasswordRule,
    StartPasswordEmpty,
    StartPasswordShort,
    StartPasswordWeak,
    StartPasswordRepeatFirst,
    StartPasswordMismatch,
    StartShowPassword,
    StartHidePassword,
    StartAutoLogin,
    StartAutoLoginNote,
    StartCreate,
    StartCreating,
    StartCreateFailed,
    StartIdTitle,
    StartIdBody,
    StartShare,
    StartAddPerson,
    SignInGo,
    SignInOpening,
    SignInWindowName,
    SignInEnterPassword,
    SignInNoPassword,
    SignInNoPasswordShort,
    SignInAutoLoginPlainNote,
    SignInProfiles,
    SignInProfilesNote,
    SignInForgot,
    SignInForgotTitle,
    SignInForgotMessage,
    SignInCreate,
    SignInDelete,
    // KHANDAQ (task 18, X4): the erase of a profile whose password is forgotten.
    SignInEraseHold,
    SignInWrongPassword,
    SignInDamaged,
    SignInNoAccess,
    SignInInUse,
    SignInBadProxy,
    SignInWithoutProxy,
    SignInWithoutProxyTitle,
    SignInWithoutProxyMessage,
    SignInFailed,
    SignInFailedTitle,
    ImportTitle,
    ImportFilter,
    ImportPasswordBody,
    ImportReading,
    ImportWrongPassword,
    ImportPreviewTitle,
    ImportPreviewBody,
    ImportName,
    ImportNoName,
    ImportConfirm,
    ImportMoving,
    ImportOtherFile,
    ImportNotProfile,
    ImportDamaged,
    ImportUnreadable,
    ImportCopyFailed,
    ImportFailedTitle,
    // Settings (E18)
    SettingsSections,
    SettingsAppearance,
    SettingsNotifications,
    // KHANDAQ (sounds v2, 30.11.2026): the section Sounds and the sets (docs/SOUNDS.md, rule 16).
    SettingsSounds,
    SettingsPrivacy,
    // KHANDAQ (task 19C, SET-06): the sections of every client, in their order.
    SettingsChats,
    SettingsStorage,
    SettingsCalls,
    SettingsTransfer,
    SettingsNetwork,
    SettingsWindow,
    SettingsHelp,
    SettingsFaq,
    SettingsAbout,
    SettingsTheme,
    /** KHANDAQ (task 16, stage 2b, part 2): Match system, Light and Dark, named Mode now. */
    SettingsMode,
    /** A theme card for a screen reader: "Theme: %1". */
    SettingsThemeCard,
    SettingsBlackBackground,
    /** The bar of a theme previewed: puts it on. */
    SettingsApply,
    SettingsLanguage,
    SettingsLanguageSystem,
    SettingsList,
    SettingsListRegular,
    SettingsListCompact,
    SettingsInterfaceSize,
    SettingsInterfaceSizeLater,
    // KHANDAQ (K5, X-2): the screen reader's name of Exact size under Interface size.
    SettingsInterfaceSizeExact,
    SettingsInterfaceSizeRestartTitle,
    SettingsInterfaceSizeRestartMessage,
    SettingsInterfaceSizeRestart,
    SettingsMessageSize,
    SettingsMessageSizeExact,
    SettingsSizeXs,
    SettingsSizeS,
    SettingsSizeM,
    SettingsSizeL,
    SettingsSizeXl,
    SettingsHeavier,
    SettingsLineSpacing,
    SettingsLineCompact,
    SettingsLineNormal,
    SettingsLineRelaxed,
    SettingsTextDefault,
    SettingsTextReset,
    SettingsTextPreview,
    SettingsFontPerScript,
    SettingsFontLatin,
    SettingsFontArabic,
    SettingsFontPlex,
    SettingsFontNaskh,
    SettingsFontSystem,
    SettingsFormatting,
    SettingsFormattingPlain,
    SettingsFormattingMarks,
    SettingsFormattingHidden,
    SettingsSmileys,
    SettingsSmileyPack,
    SettingsSmileySize,
    SettingsPixels,
    SettingsNameColors,
    SettingsDoubleClickReaction,
    SettingsDoubleClickReactionDetail,
    SettingsDoubleClickReactionOff,
    SettingsGroupEvents,
    SettingsGroupEventsDetail,
    SettingsHideLivingEmoji,
    SettingsHideLivingEmojiDetail,
    EmojiHidden,
    SettingsSpelling,
    SettingsNotify,
    SettingsNotifyLevel,
    NotifyLevelOff,
    NotifyLevelNoText,
    NotifyLevelNoSender,
    NotifyLevelNormal,
    SettingsNotifyLevelNote,
    SettingsNotifyLevelNameless,
    SettingsSystemNotices,
    SettingsSystemNoticesTray,
    SettingsSystemNoticesNoTray,
    SettingsOpenWindow,
    SettingsSound,
    SettingsBusySound,
    SettingsBusySoundDetail,
    SettingsInChatSounds,
    SettingsInChatSoundsDetail,
    SettingsSoundSet,
    SettingsSoundSetNote,
    SoundSetDrops,
    SoundSetClicks,
    SoundSetWood,
    SoundSetPaper,
    SoundSetBubbles,
    // KHANDAQ (sounds v2, 30.11.2026): a chat's Mute notifications (docs/SOUNDS.md, rules 11, 16).
    MuteNotifications,
    MuteUnmute,
    MuteForHour,
    MuteForEightHours,
    MuteForTwelveHours,
    MuteForDay,
    MuteForThreeDays,
    MuteUntilPicked,
    MuteForever,
    MutePickerTitle,
    MutePickerVerb,
    MutePickerTooEarly,
    // KHANDAQ (sounds v2, 30.11.2026): a chat's own sound (docs/SOUNDS.md, rules 10 and 16).
    MuteChooseSound,
    MuteSoundOff,
    MuteSoundOn,
    ChatSoundDefault,
    ChatSoundNone,
    SettingsGroupsTitle,
    SettingsMentionsOnly,
    SettingsMentionsOnlyDetail,
    SettingsTyping,
    SettingsReadReceipts,
    SettingsReadReceiptsDetail,
    SettingsHistory,
    SettingsHistoryDetail,
    // KHANDAQ (task 18, D11): Block screenshots.
    SettingsBlockScreenshots,
    SettingsBlockScreenshotsDetail,
    // KHANDAQ (task 18, D2): the lock screen.
    LockEnterPin,
    LockEnterPassword,
    LockWrongPin,
    LockWrongPassword,
    LockUnbound,
    LockWait,
    LockRemaining,
    LockEntered,
    LockErase,
    LockForgotPin,
    LockForgotPassword,
    LockForgotTitle,
    LockForgotMessage,
    LockUseRecovery,
    LockUseProfilePassword,
    LockRecoveryPlaceholder,
    LockNotRecovery,
    LockOpen,
    LockNow,
    LockSetting,
    // KHANDAQ (K5, X-2): the row of Privacy that opens the Lock page, and its title.
    SettingsLock,
    LockSettingDetail,
    LockAfter,
    LockAfterNow,
    LockAfterMinute,
    LockAfterMinutesFew,
    LockAfterMinutesMany,
    LockAfterHalfHour,
    LockAfterHour,
    LockFormat,
    LockFormatSix,
    LockFormatFour,
    LockFormatPassword,
    LockChangePin,
    LockChangePassword,
    LockChange,
    LockNewRecovery,
    LockNewRecoveryDetail,
    LockMake,
    LockEraseAfterTen,
    LockEraseAfterTenDetail,
    LockTurnOnTitle,
    LockTurnOnMessage,
    LockNewPin,
    LockNewPassword,
    LockAgain,
    LockAgainPassword,
    LockTurnOn,
    LockCannotUse,
    LockCannotUsePassword,
    LockNoMatch,
    LockNoMatchPassword,
    LockFailedTitle,
    LockFailedMessage,
    LockCurrentPin,
    LockCurrentPassword,
    LockTurnOffTitle,
    LockTurnOffMessage,
    LockTurnOff,
    LockFormatTitle,
    LockFormatMessage,
    LockRecoveryTitle,
    LockRecoveryMessage,
    LockRecoveryKept,
    LockRecoveryDeclinedTitle,
    LockRecoveryDeclined,
    LockSetNewTitle,
    LockSetNewMessage,
    LockSave,
    LockIsOn,
    LockIsOff,
    LockChanged,
    LockEraseEverything,
    LockEraseEverythingDetail,
    LockEraseTitle,
    LockEraseOne,
    LockEraseMany,
    LockEraseNone,
    LockEraseHold,
    LockEraseFailedTitle,
    LockEraseFailedMessage,
    // KHANDAQ (task 18, D6): level 2 of the profile, its password under the lock (DESIGN-spaces.md 5.6).
    LockLevelTwo,
    LockLevelTwoDetail,
    LockLevelTwoNoPassword,
    LockLevelTwoQuestion,
    LockLevelTwoWarning,
    LockLevelTwoNoChange,
    LockLevelTwoFirstQuestion,
    LockLevelTwoFirstNote,
    // KHANDAQ (task 18, D8): the second space (DESIGN-spaces.md 13.3).
    LockSpace,
    LockSpaceDetail,
    LockSpaceCreate,
    LockSpaceCreateTitle,
    LockSpaceImportTitle,
    LockSpaceErases,
    LockSpaceCreated,
    LockSpaceImportOwn,
    LockSpaceDelete,
    LockSpaceDeleteMessage,
    LockSpaceDeleteDetail,
    LockSpaceOpenFailedTitle,
    LockSpaceOpenFailed,
    LockSpaceSettingsNote,
    SettingsHistoryEraseTitle,
    SettingsHistoryEraseMessage,
    SettingsHistoryEraseAction,
    SettingsHistoryErased,
    HiddenTitle,
    HiddenSectionNote,
    HiddenEmpty,
    HiddenShown,
    SettingsImport,
    SettingsImportProfile,
    SettingsImportTitle,
    SettingsImportMessage,
    SettingsImportAction,
    SettingsImportMove,
    SettingsImportFailedTitle,
    SettingsPortable,
    SettingsPortableDetail,
    SettingsUdp,
    SettingsUdpProxy,
    SettingsIpv6,
    SettingsLan,
    SettingsProxy,
    SettingsProxyType,
    SettingsProxyAddress,
    SettingsProxyPort,
    SettingsProxyNeedsAddress,
    SettingsProxyBadPort,
    SettingsNetworkRestart,
    SettingsAttachments,
    SettingsAttachmentsAlways,
    SettingsAttachmentsSmall,
    SettingsAttachmentsNever,
    SettingsAttachmentsLimit,
    SettingsSaveTo,
    SettingsDownloadsFolder,
    SettingsChange,
    SettingsAttachmentsNote,
    SettingsAttachmentsGroups,
    // KHANDAQ (parity SYS-01): Khandaq in the Send to menu of Windows.
    SettingsShareIn,
    SettingsShareInSendTo,
    SettingsLog,
    SettingsLogSave,
    SettingsLogCopy,
    SettingsLogSaved,
    SettingsLogCopied,
    SettingsDiagnosticsCopy,
    SettingsDiagnosticsCopied,
    SettingsLogFailedTitle,
    SettingsLogFilter,
    SettingsLogNote,
    NetworkTitleDirect,
    NetworkTitleRelay,
    NetworkTitleConnecting,
    NetworkTitleOffline,
    NetworkMeaningDirect,
    NetworkMeaningRelay,
    NetworkMeaningConnecting,
    NetworkMeaningOffline,
    NetRestricted,
    NetworkTitleRestricted,
    NetworkMeaningRestricted,
    NetworkInternet,
    NetworkInternetYes,
    NetworkInternetNo,
    NetworkLink,
    NetworkLinkDirect,
    NetworkLinkRelay,
    NetworkLinkNone,
    NetworkNodes,
    NetworkNodesNote,
    NetworkReconnect,
    NetworkReconnectToast,
    SettingsRestore,
    SettingsRestoreTitle,
    SettingsRestoreMessage,
    SettingsRestoreAction,
    SettingsRestored,
    /** KHANDAQ (task 16, stage 2b, part 2): Restore default appearance and its question. */
    SettingsRestoreAppearance,
    SettingsRestoreAppearanceTitle,
    SettingsRestoreAppearanceMessage,
    SettingsRestoreAppearanceAction,
    /** KHANDAQ (task 16, stage 2b, part 3): Your colours (design/DESIGN.md, "Your colours"). */
    SettingsYourColours,
    SettingsYourColoursOn,
    SettingsBack,
    ColoursSideLight,
    ColoursSideDark,
    ColoursAccent,
    ColoursOwn,
    ColoursOther,
    ColoursGround,
    ColoursThemes,
    ColoursOtherColour,
    ColoursReset,
    ColoursWarning,
    ColoursWarningSide,
    ColoursFix,
    ColoursKeep,
    ColoursFixFirst,
    ColoursUnreadable,
    ColoursHardToRead,
    ColoursBlends,
    ColoursSides,
    ColoursLikePrivate,
    ColoursLikeOnItsWay,
    ColoursLikeFailed,
    ColoursLikeOnline,
    ColoursLikeTransit,
    ColoursLikeError,
    ColoursLikePrivateColour,
    ColoursLikeFocus,
    ColoursMarks,
    /** KHANDAQ (task 16, stage 3): Chat wallpaper (design/DESIGN.md, "Chat backgrounds"). */
    SettingsChatWallpaper,
    WallpaperNone,
    WallpaperGradient,
    WallpaperRadial,
    WallpaperSolid,
    WallpaperIntensity,
    WallpaperScale,
    WallpaperBrightness,
    WallpaperMoved,
    WallpaperMovedLight,
    WallpaperMovedDark,
    WallpaperBlendsLight,
    WallpaperBlendsDark,
    WallpaperSetBack,
    /** KHANDAQ (task 16, stage 3, part 2): a wallpaper for one chat. */
    WallpaperMenu,
    WallpaperResetChat,
    WallpaperSameAsAll,
    /** KHANDAQ (task 16, stage 3, part 3): Your photo. */
    WallpaperPhoto,
    WallpaperChooseAnother,
    WallpaperPhotoUnreadable,
    WallpaperDim,
    WallpaperBlur,
    WallpaperBlurAgain,
    /**
     * KHANDAQ (task 16, stage 5): Export appearance and Import appearance (design/DESIGN.md, "Export and import, in
     * detail"); Copy link, Choose a file, Import, Apply and Back are the words already said elsewhere.
     */
    SettingsExportAppearance,
    SettingsImportAppearance,
    ExchangeIncludePhoto,
    ExchangeSaveFile,
    ExchangeShowCode,
    ExchangeTooLargeForCode,
    ExchangeFilter,
    ExchangeExported,
    ExchangePasteLink,
    ExchangeReplaces,
    ExchangePhotoNotIncluded,
    ExchangeTooLarge,
    ExchangeNotAppearance,
    ExchangeDamaged,
    ExchangeNewer,
    ExchangePhoto,
    SettingsAutorun,
    SettingsTray,
    SettingsTrayIcon,
    SettingsStartInTray,
    SettingsMinimizeToTray,
    SettingsCloseToTray,
    SettingsLightIcon,
    SettingsWindows,
    SettingsSeparate,
    SettingsWindowEach,
    SettingsStatusTitle,
    SettingsAway,
    SettingsMinutes,
    SettingsAwayNever,
    SettingsVersion,
    SettingsCommit,
    SettingsToxcore,
    SettingsQt,
    SettingsCheckUpdates,
    SettingsCheckNow,
    SettingsUpdateChecking,
    SettingsUpdateLatest,
    SettingsUpdateAvailable,
    SettingsUpdateFailed,
    SettingsUpdateNotInBuild,
    SettingsOwner,
    SettingsBasedOn,
    SettingsWebsite,
    SettingsContributors,
    SettingsReport,
    // KHANDAQ (task 19C, G-20): no mail app took the mail of Report a problem.
    SettingsReportCopied,
    SettingsLicense,
    // Notifications and the band in the window (E22).
    NotifyNewMessage,
    NotifyNewGroupMessage,
    NotifyIncomingFile,
    NotifyNewMessages,
    NotifyMessagesFrom,
    NotifyInvite,
    NotifyInviteTo,
    BandOpensChat,
    BandOpensRequest,
    BandOpensInvite,
    // Errors and questions (E21).
    ErrorAddContactTitle,
    ErrorJoinGroupTitle,
    ErrorRoleTitle,
    ErrorKickTitle,
    ErrorPrivacyTitle,
    ErrorGroupSettingTitle,
    ErrorClearHistoryTitle,
    ErrorGroupSelfNameTitle,
    ErrorGroupRenameTitle,
    ErrorInviteTitle,
    ErrorInviteSomeTitle,
    InviteRetry,
    AutoLoginFailed,
    ScreenshotNotSaved,
    LinkLocalTitle,
    LinkLocalMessage,
    LinkOpen,
    ProgramTitle,
    ProgramMessage,
    ClearScreenTitle,
    ClearScreenMessage,
    ClearScreenAction,
    MessageUnknownFormat,
    MessageEdited,
    MessageReadMore,
    ReplyUnknownSender,
    AuthorUnconfirmed,
    SpokenReply,
    ReplyToSelf,
    // KHANDAQ (02.12.2026, inbox #115): an answer to a message whose author is not named.
    ReplyToMessage,
    // KHANDAQ (names, 01.12.2026): the quote of a message of ours names us so, as on the phones.
    ReplySelfName,
    MessageReport,
    MessageReply,
    ReplyCancel,
    // KHANDAQ (28.11.2026, owner item 2 and inbox #10): the tap on a quote, and the quote of a
    // message deleted here.
    ReplyTargetMissing,
    ReplyGoToQuoted,
    ReplyDeleted,
    // KHANDAQ (29.11.2026, owner): the round button that goes back from the message a quote
    // led to, as in Telegram.
    ReplyTrailBack,
    ReplyTrailLatest,
    // KHANDAQ (inbox #123): the same button with the count of new messages below.
    ReplyTrailLatestNew,
    MessageReact,
    // KHANDAQ (wave 1, 30.11.2026): the menu of a message as Telegram's (spec-wave1 B): its
    // actions, the pinned message, the forward, the choice of messages and the line under the
    // menu of a message of ours.
    MessageEdit,
    MessagePin,
    MessageUnpin,
    MessageCopyText,
    MessageCopyLink,
    MessageCopyPhoto,
    MessageForward,
    MessageDelete,
    MessageDeleteForMe,
    MessageDeleteForEveryone,
    MessageSelect,
    MessagesDeleteTitle,
    PinnedMessage,
    // KHANDAQ (inbox #110, 04.12.2026): several pinned messages in a chat.
    PinnedMessageOf,
    ForwardTitle,
    ForwardSearch,
    // KHANDAQ (parity SYS-01): files another program shared.
    ShareTitle,
    ShareNext,
    ForwardSend,
    ForwardedFrom,
    ForwardedNobody,
    ForwardedFromYou,
    // KHANDAQ (inbox #122): a forward to several chats (docs/DESIGN-forward-multi.md).
    ForwardNone,
    ForwardComment,
    ForwardSendCount,
    ForwardSendSpoken,
    ForwardFull,
    ForwardDone,
    ForwardNotSent,
    ForwardDeleted,
    ForwardReadOnly,
    ForwardFilesAway,
    SelectionCount,
    SelectionCopy,
    FooterReadToday,
    FooterReadYesterday,
    FooterReadOn,
    FooterRead,
    FooterDeliveredToday,
    FooterDeliveredYesterday,
    FooterDeliveredOn,
    FooterDelivered,
    FooterSending,
    // KHANDAQ (0.2.64): a reaction to a message of yours, and a file by its kind, in the
    // notifications and the bands (docs/PUSH_PREVIEWS.md, "Recipient").
    NotifyNewReaction,
    NotifyReactedText,
    NotifyReactedVoice,
    NotifyReactedVideo,
    NotifyReactedPhoto,
    NotifyReactedFile,
    NotifyReactedMessage,
    NotifyVideo,
    NotifyPhoto,
    // KHANDAQ (28.11.2026): a place sent from a phone (Air::Location), in the transcript and
    // wherever its words are read.
    LocationTitle,
    LocationWords,
    NotifyReactedLocation,
    // KHANDAQ (30.11.2026): several photos and videos sent as one album (DESIGN-media-albums.md).
    AlbumGroup,
    AlbumTooMany,
    AlbumCaptionTooLong,
    AlbumCaptionHint,
    AlbumWords,
    AlbumPhotos,
    AlbumVideos,
    AlbumPhotosVideos,
    AlbumAndSize,
    AlbumViewerCount,
    AlbumDownloadAll,
    AlbumShowAll,
    AlbumCancelSending,
    AlbumSaveAll,
    AlbumCopyCaption,
    AlbumRemoveItem,
    AlbumMoveItem,
    // KHANDAQ (task 14, 03.12.2026): albums of up to 20, their counter and their progress.
    AlbumChosen,
    AlbumSending,
    AlbumReceived,
    AlbumNotSent,
    AlbumSaveItem,
    // KHANDAQ (30.11.2026, owner task 9): a name of a member in a line nobody wrote.
    SystemRowNameOpens,
    // The Edit menu of macOS (task 19A).
    EditUndo,
    EditRedo,
    EditCut,
    EditCopy,
    EditPaste,
    EditSelectAll,
    // KHANDAQ (parity CNT-07, 10.12.2026): several chats chosen in the list and deleted together.
    ChatSelect,
    ChatsSelected,
    ChatsDelete,
    ChatsDeleteTitle,
    ChatsDeleteMessage,
    // KHANDAQ (10.12.2026, docs/SOUNDS.md rules 11 and 16): the line under Mute notifications in a
    // dossier (AirMuteMenu::stateText).
    NotificationsOn,
    NotificationsSoundOff,
    NotificationsMutedUntil,
    NotificationsMuted,
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 7): what a screen reader hears as the next voice
    // note or circle starts by itself.
    PlayNextVoice,
    PlayNextVideo,
    // KHANDAQ (GRP-10, 12.12.2026, docs/GROUP-SETTINGS.md section 4, rule 9): Join with a password
    // on the card of an invitation, and the line while the join by the group's ID waits.
    InviteJoinPassword,
    GroupAskInviter,
    GroupAskMember,
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 1): the founder's button in the place
    // of the password, in the contract's words.
    GroupPasswordRemove,
    // KHANDAQ (GRP-10, section 4, rule 6): Enter password in a group this device synced.
    GroupRejoinNewMember,
    // KHANDAQ (parity MSG-30, docs/MESSAGE-MENU.md 3.2): the line under the menu of a message
    // that left with one check.
    FooterSent,
    // KHANDAQ (parity MED-23, docs/MESSAGE-MENU.md 4.2): the items of the attach menu, nouns as
    // the phones say them.
    AttachFile,
    AttachScreenshot,
    AttachCamera,
    CameraShotPhoto,
    CameraShotVideo,
    CameraShotStop,
    CameraShotDenied,
    CameraShotMicDenied,
    CameraShotVideoFailed,
    // KHANDAQ (parity CNT-12, docs/MESSAGE-MENU.md 5.2): Info in the menu of a chat's row, and the
    // questions of its Delete (iOS's for a person and Saved Messages, GROUP-SETTINGS.md 8.5 for a
    // group).
    RowInfo,
    ChatDeleteTitle,
    ChatDeleteMessage,
    GroupDeleteTitle,
    GroupDeleteMessage,
    // KHANDAQ (parity MSG-07): the button at the end of the quick reactions, and the list of every
    // emoji it opens, as a screen reader names them.
    ReactionMore,
    ReactionList,
    // KHANDAQ (PRF-02, 12.12.2026, docs/PROFILE-BACKUP.md section 8): Export profile offers the
    // encrypted backup first (W1 to W16).
    BackupExportLine,
    BackupMake,
    BackupExportTox,
    BackupTitle,
    BackupWarning,
    BackupPassword,
    BackupRepeat,
    BackupIncludeFiles,
    BackupIncludeFilesNote,
    BackupIncludePhotos,
    BackupChoosePlace,
    BackupCreating,
    BackupCreated,
    BackupNoSpace,
    BackupNotWritten,
    BackupFilter,
    // Import profile restores one (W17 to W27, section 9).
    ImportFilterBoth,
    RestoreTitle,
    RestoreOpen,
    RestoreQuestion,
    RestoreSummary,
    RestoreBeside,
    RestoreChats,
    RestoreFiles,
    RestoreOnComputer,
    RestoreVerb,
    RestoreSameId,
    RestoreReplace,
    RestoreRunning,
    RestoreDone,
    RestoreLookNewer,
    RestoreNoFiles,
    RestoreNewerMessages,
    RestoreAutoDeleted,
    RestoreAndroidV1,
    RestoreNewer,
    RestoreDamaged,
    RestoreNoRoom,
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9): auto-delete of messages.
    AutoDeleteTitle,
    AutoDeleteOff,
    AutoDeleteOther,
    AutoDeleteMinutes,
    AutoDeleteHours,
    AutoDeleteDays,
    AutoDeleteWeeks,
    AutoDeleteMonths,
    AutoDeleteYear,
    AutoDeleteRemaining,
    AutoDeleteSpoken,
    AutoDeleteNotePerson,
    AutoDeleteNoteOld,
    AutoDeleteWaiting,
    AutoDeleteUnsupported,
    AutoDeleteDefaultNote,
    AutoDeleteApply,
    AutoDeleteLineOurSet,
    AutoDeleteLineOurOff,
    AutoDeleteLineOurDefault,
    AutoDeleteLineTheirSet,
    AutoDeleteLineTheirOff,
    AutoDeleteLineTheirDefault,
    AutoDeleteTitleOwn,
    AutoDeleteNoteOwn,
    AutoDeleteLineOwnSet,
    AutoDeleteLineOwnOff,
    AutoDeleteLineOwnDefault,
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 4): the camera in a video call.
    CallCamera,
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md sections 1, 3): the small window of a call.
    CallWindowTitle,
    CallCameraOff,
    CallCameraOn,
    SettingsCallOnTop,
    SettingsCallOnTopLine,
    SettingsCallOnTopWayland,
};

/** The translation context of every Air string. */
constexpr char context[] = "Air";

QString text(Text id);
/**
 * KHANDAQ (task 25, batch 0): the app's own words as they are shown, in a language written right
 * to left (its "dir" in the set): when their first strong letter is Latin ("PIN ناسم دی.", "Khandaq ..."), a right-to-left
 * mark before them. A label takes the direction of its text from its first strong letter (QLabel
 * does, and AirWrapLabel), and would lay them out left to right with the full stop at the right.
 * text() gives every word of the app so; what people wrote and names never pass here. In a
 * language written left to right, and for words whose first strong letter is right to left, the
 * words as they are.
 */
QString inAppDirection(const QString& words);
/**
 * KHANDAQ (task 16, stage 2b, part 2): the name of an authored theme in the language of locale, or
 * of the app (tokens.json `themes.<id>.names`, written into airtokens.h); in English for a
 * language without names of its own.
 */
QString themeName(AirTokens::Theme theme);
QString themeName(AirTokens::Theme theme, const QLocale& locale);
/**
 * KHANDAQ (task 16, stage 3): the name of a pattern of the chat wallpapers in the language of locale, or of the
 * app (tokens.json `backgrounds.names`, written into airtokens.h); in English for a language without names.
 */
QString patternName(AirTokens::Backgrounds::Pattern pattern);
QString patternName(AirTokens::Backgrounds::Pattern pattern, const QLocale& locale);
/**
 * A text with a number in it (%n), in the plural form the language gives that number, and the
 * number in the digits of the app's language.
 */
QString text(Text id, int count);
/** The texts that take a number and come in plural forms. */
bool isNumerus(Text id);
/** The untranslated English source, for tests that compare translations with it. */
const char* source(Text id);
QVector<Text> all();

/**
 * KHANDAQ (task 25, batch 0): the zero of the digits of our words in the language of `locale`, by
 * the table decided for the three clients (docs/APP-LANGUAGES.md, section 2.5; DESIGN.md, Digits):
 * Arabic-Indic in Arabic, Extended Arabic-Indic in Persian and Pashto, 0 to 9 in every other
 * language, whatever Qt's own locale data says (it writes Bengali in Bengali digits).
 */
QChar zeroDigit(const QLocale& locale);
/**
 * The text with each decimal digit, of any system, written in the digits of the language of
 * `locale` (zeroDigit): Arabic-Indic in Arabic, 0 to 9 again after a switch from it. Only for the
 * app's own words, times, dates and counts; never for what people wrote, a link, a key, an ID or a
 * code.
 */
QString localDigits(QString text, const QLocale& locale);
/** The same in the language of the app. */
QString appDigits(const QString& text);
/**
 * KHANDAQ (task 25, batch 0): a value put into our words with arg(), such as a number with its sign
 * or its unit, a colour or a code, between FSI and PDI while the app's language is written right to
 * left, so that the words around it do not turn it: "-30dB" would read "30dB-", "#A1B2C3"
 * "A1B2C3#". The translations hold no bidi controls; the app puts them in. In a language written
 * left to right the value stays as it is. A name or a file name is isolated in every language
 * (Names::isolate, docs/NAMES.md section 6.2).
 */
QString isolatedValue(const QString& value);
/**
 * A level in decibels as our words say it: "-30dB", "+12dB", in the digits of the app's language,
 * an isolated value (isolatedValue).
 */
QString decibelText(double decibels);
/** A count in the digits of the app's language, with no separator of thousands: "6", "٦". */
QString appNumber(qint64 value);
/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 1, rule 3): a period of auto-delete by its name,
 * a count of the largest unit that measures it exactly: "Off", "1 hour", "6 days", "1 year".
 */
QString autoDeletePeriod(qint64 seconds);
/**
 * The line under the menu of a message with an end (section 9, rule 4): "Deletes in 6 days", in
 * whole days while a day or more is left, else hours, else minutes, at least "1 minute".
 */
QString autoDeleteRemaining(qint64 expiresMs, qint64 nowMs);
/**
 * The words of the service line of a change (section 5.1, rule 8) by its key (ourSet, theirOff),
 * with %1 and %2 where the person's name and the period go; empty for a key it does not know.
 */
QString autoDeleteLinePattern(const QString& lineKey);
/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 26): the words of the service line of a
 * member list hidden or shown, by its key (Air::GroupHiddenList::lineKey), with %1 where the name
 * goes; empty for a key it does not know.
 */
QString memberListLinePattern(const QString& lineKey);
/** The length of a voice note, a video or a call ("1:05") in the digits of the app's language. */
QString durationText(qint64 seconds);

/** "online", "3 h ago", "waiting for reply": the reach mark of a row. */
QString reachText(const Air::Reach& reach);
/**
 * KHANDAQ (task 28): the mark at the end of a row's first line. A compact row has no second line
 * for the preview, so while the person types its mark says "typing", as the presence line in the
 * title does; otherwise, and in a regular row, the reach mark (reachText).
 */
QString rowMarkText(const Air::Entry& entry, bool compact);
/**
 * The line under your name: "online, direct", "online, via a relay", "connecting", "no network:
 * messages wait". It names no count of nodes: that stands in the Network section of Settings.
 */
QString networkText(Air::NetworkState state);
/** Why a profile did not open, under the field of sign-in: what happened and what to do (E20). */
QString openFailureText(Air::OpenFailure::Kind kind);
/** What is wrong with a profile file chosen to be moved in; empty when nothing is. */
QString importProblemText(ProfileFile::Contents::Problem problem);
/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 9): why a backup is not restored, by its refusal's
 * code (ProfileBackup::Code): not_backup, android_v1, newer, damaged; anything else is damaged.
 */
QString restoreRefusalText(const QString& code);
/** The Network section of Settings: its title, what the state means, and its rows. */
QString networkTitle(Air::NetworkState state);
QString networkMeaning(Air::NetworkState state);
QString networkLinkText(Air::NetworkReport::Link link);
/**
 * KHANDAQ (task 20): the state pill of My profile in short words: online, connecting (a restricted
 * network too, as the line under your name has it) or offline. How the node is linked stands in
 * Details, in the words of the Link row (networkLinkText).
 */
QString presenceText(Air::NetworkState state);
QString sectionTitle(Air::SectionKind kind);
QString deliveryText(Air::Delivery delivery);
QString emptyTitle(Air::EmptyState state);
QString emptyBody(Air::EmptyState state);

/** The word a screen reader says for the mark of one of our messages; empty for none. */
QString statusText(Air::EntryStatus status);
/**
 * A size as the phones write it: counted in thousands ("154 KB", "12.6 MB", "1.25 GB"), the
 * number in the way of the language ("12,6 МБ") with Latin digits, and "1 MB" rather than
 * "1,000 KB" when the amount rounds up to the next unit. Below zero counts as zero.
 */
QString byteSizeText(qint64 bytes, const QLocale& locale);
/** "1.2 MB/s": how fast a file travels. */
QString speedText(qint64 bytesPerSecond, const QLocale& locale);
/**
 * KHANDAQ (task 14, desktop part 2, section 6): a time left in words: "less than a minute",
 * "5 min", "1 h 30 min", "more than a day" (Air::LargeFiles::etaWords).
 */
QString etaText(qint64 seconds);
/**
 * KHANDAQ (task 14, desktop part 2, section 3): the time a send to a group takes, said as an
 * estimate of the time it takes to reach everyone (task 24, D2): "About 15 h 17 min to reach
 * everyone.", past a day "More than a day to reach everyone.".
 */
QString longSendTimeText(qint64 seconds);
/**
 * KHANDAQ (task 14, desktop part 2, section 3): the notice for old members of a file of ours over
 * 200 MiB, exactly as it goes: "name (1.2 GB): update Khandaq to get this file.", the name
 * isolated, the size as the phones write it (Android LargeFileOffer.noticeText).
 */
QString largeFileNoticeText(const QString& fileName, qint64 sizeBytes, const QLocale& locale);
/** "Today", "Yesterday", or the date, with the year only when it is not this year. */
QString dayMarkText(const QDate& date, const QDate& today, const QLocale& locale);
/**
 * KHANDAQ (parity MSG-31, docs/MESSAGE-TIME-AND-EDITS.md 2.1): whether the system writes the time
 * in 12 hours: its short format (QLocale::system) holds the half of the day (AP or ap).
 */
bool systemClockTwelveHours();
/** KHANDAQ (parity MSG-31): whether the time format holds the half of the day, outside quotes. */
bool clockFormatTwelveHours(const QString& timeFormat);
/**
 * KHANDAQ (parity MSG-31, docs/MESSAGE-TIME-AND-EDITS.md 2.2): the pattern of a time of day in the
 * language of locale on a clock of 12 or 24 hours: the language's short time format, its hour
 * turned to that clock ("h" with the half of the day, "H" without it), the minutes "mm", and the
 * seconds with whatever stands between them and the minutes taken away.
 */
QString clockPattern(const QLocale& locale, bool twelveHours);
/**
 * KHANDAQ (parity MSG-30, MSG-31): the time of day of a message, the same in its bubble, under its
 * menu, in the chat list, the tray and Attachments: the hours and the minutes, never the seconds,
 * on the clock of twelveHours (the system's by default), in the words and digits of locale.
 */
QString messageTimeText(const QTime& time, const QLocale& locale,
                        bool twelveHours = systemClockTwelveHours());
/**
 * KHANDAQ (wave 1, 30.11.2026): the line under the menu of a message of ours (spec-wave1 B, item
 * 9): "today at 15:32", "yesterday at 15:32" or "Nov 12 at 15:32" when it was read (the year only
 * when it is not this one), "read" when the time is not known; "delivered at 15:32" (or on another
 * day) or "delivered", "sent", "sending"; empty for none. KHANDAQ (parity MSG-30): the day by the
 * clock and zone of now, the time as the bubble writes it (messageTimeText).
 */
QString messageFooterText(const Air::MessageFooter& footer, const QDateTime& now,
                          const QLocale& locale, bool twelveHours = systemClockTwelveHours());
/**
 * KHANDAQ (inbox #110, 04.12.2026): the title of the bar over a chat with pinned messages:
 * "Pinned Message" when the chat has one, "Pinned Message 2 of 3" for the second pin of three, the
 * numbers in the digits of the app's language (CNT-10).
 */
QString pinnedTitle(int number, int count);
/**
 * KHANDAQ (parity MSG-14, 02.12.2026): the line under a file in Attachments, as iOS writes it under
 * one: "1.2 MB, Nov 12 at 15:32", the year only when it is not this one, in the digits of the
 * language (CNT-10). KHANDAQ (parity MSG-31): the time as a bubble writes it (messageTimeText).
 */
QString attachmentMetaText(qint64 size, qint64 timeMs, const QDateTime& now, const QLocale& locale,
                           bool twelveHours = systemClockTwelveHours());
/**
 * The quiet line under the name, the one place of the person's presence (task 19A): "online",
 * "typing", "offline for 25 minutes", "waiting for a reply to the request". Online is one word:
 * how the link goes is the dossier's. KHANDAQ (inbox #81): groupName, the group the person is
 * online in while not linked to us (Air::groupSeenIn): "online in «Family»"; empty when there is
 * none.
 */
QString presenceText(const Air::Reach& reach, bool isTyping, const QString& groupName = QString());
/** "offline for 25 minutes", in the plural form the number takes. */
QString awayText(qint64 seconds);
/**
 * KHANDAQ (calls stage, 26.11): the words of the link chip on the call screen, as the phones say
 * them.
 */
QString callLinkText(Air::LinkState link);
/**
 * The line under the field: what our own node does to a message, or that a note stays here. It
 * says nothing of the person's presence, which the line under the name says (task 19A).
 */
QString composeHintText(const Air::ComposeHint& hint);
/** "120 bytes left", or once over: "6 bytes over one message: it goes in parts". */
QString composeCounterText(int left);
/**
 * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): "3 of 12", the counter of the search of a
 * conversation: place counted from the newest message found, count of them all, in the digits of
 * the app's language.
 */
QString chatSearchCounterText(int place, int count);
/** "In transit: 3 messages". */
QString trayHeadText(int count);
/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, without the emoji the rules hide with
 * this profile's setting (EmojiShown), or "Emoji hidden" when nothing visible is left of them.
 */
QString emojiLine(const QString& words);
/**
 * The words of a message where a person reads them (stage 3, item 10, DESIGN.md "Unknown
 * markup"): what its entry shows (Air::entryWords), or for a form this version cannot read the
 * sentence that says so. The list, the notifications and the bands read a message through it.
 * KHANDAQ (28.11.2026): a place is "Location" there, as the phones name one in their lists and
 * notifications. KHANDAQ (task 27): as drawn (emojiLine).
 */
QString messageWords(const QString& raw);
/**
 * KHANDAQ (28.11.2026): the words of a message as its entry in the transcript reads: messageWords,
 * but a place with its coordinates (locationWords), as its card shows it. The export, the queue
 * of messages that wait and a member's lines in a group read a message through it.
 */
QString transcriptWords(const QString& raw);
/**
 * KHANDAQ (02.12.2026, inbox #113): the line over the words of a forward (Air::showForward) in our
 * language: "Forwarded from Amina", with the group after the dot where the header names one,
 * "Forwarded" where it names nobody, "Forwarded from you" over a forward of ours that an older
 * version wrote; each value isolated (docs/NAMES.md §6.2). Empty for no line.
 */
QString forwardLine(const Air::ForwardLine& line);
/** KHANDAQ (inbox #122): Send of the picker of a forward with the chats chosen, "Send (3)". */
QString forwardSendText(int chats);
/** KHANDAQ (inbox #122): what a screen reader says of it, "Send to chats: 3". */
QString forwardSendSpoken(int chats);
/**
 * KHANDAQ (inbox #123): what a screen reader says of the button down with the messages of others
 * below not seen yet, "To the latest messages, new: 3"; without the count for none.
 */
QString latestSpoken(int count);
/**
 * KHANDAQ (inbox #122): the toast after a forward (Air::forwardResult), a line each: how many chats
 * it went to, each chat that did not take all of it with why (its title isolated), and a message
 * deleted meanwhile.
 */
QString forwardToastText(const QVector<Air::ForwardToastLine>& lines);
/**
 * KHANDAQ (28.11.2026): the words a reply to a message quotes: messageWords, but a place keeps the
 * words it came as ("khandaq-location:LAT,LON"), which every client reads, so that the quote goes
 * out as the phones send theirs and reads in the language of whoever opens it.
 */
QString quotedWords(const QString& raw);
/**
 * KHANDAQ (inbox #84): the words a reply to a file quotes, as Android quotes them
 * (ChatMediaHelper.messageMediaDisplayLabel): a voice note, a video or a photo by its kind
 * (fileKindWords), "Voice message" rather than "voice_E4954286.file.m4a", any other file by its
 * name. They go out as they are, as Android's do. KHANDAQ (MSG-02): an audio file as "Audio"
 * (Air::isAudioFileName) and a file without a name as "File" (Text::FileWithoutName).
 */
QString quotedFileWords(const QString& fileName);
/**
 * KHANDAQ (28.11.2026): a place in one line, its name and coordinates: "Location: 55.75580,
 * 37.61730" (the phones put a middle dot between them, which the desktop's texts do not have).
 */
QString locationWords(const Air::Location& place);
/**
 * KHANDAQ (28.11.2026): words a quote or a search hit shows: a place (Air::readLocation) as
 * locationWords puts it, any other words as they are.
 */
QString shownWords(const QString& words);
/**
 * KHANDAQ (inbox #84): the words the quote of a reply shows, over the entry and in the bar over the
 * field: shownWords, but the name of a voice note's file (Air::isVoiceNote), which iOS and the
 * desktop up to 0.2.93 quote a voice note by, is "Voice message" (fileKindWords).
 */
QString shownQuote(const QString& words);
/**
 * KHANDAQ (0.2.60): a file where a person reads of it, in the list, the bands and the
 * notifications: "File: plan.pdf"; a voice note is "Voice message", not the name of its file
 * (voice_F5CD3544.file.m4a), as the phones show it. KHANDAQ (parity 28.11.2026): a video or a
 * photo by its kind too (fileKindWords), "Video" or "Photo" rather than "File: IMG_0412.jpg", as
 * the lists of the phones read them.
 */
QString fileWords(const QString& fileName);
/**
 * KHANDAQ (parity 28.11.2026): the last entry of a group where its row in the list reads it,
 * someone else's: the name the transcript shows over the entry, then its words ("Bilal: Photo"),
 * as the lists of the phones show it (Android ChatListUiHelper.air_group_preview). The name an
 * entry keeps for an author the group did not know is the start of their key, as over the entry
 * (Air::authorUnnamed); the words stand alone when there is not even a key.
 * @param words What the row reads of the entry: messageWords or fileWords
 * @param authorName The name the entry keeps for its author
 * @param authorKey The key of the author, as ToxPk::toString writes it
 */
QString groupRowWords(const QString& words, const QString& authorName, const QString& authorKey);
/**
 * KHANDAQ (0.2.64): a file where a notification or a band tells of it by its kind
 * (Air::fileKindOf): "Voice message", "Video" or "Photo"; empty for any other file, which they
 * name as before.
 */
QString fileKindWords(const QString& fileName);
/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a video message where the chat list tells of
 * it, with its length from its tag: "Video message, 0:12", in the digits of the app.
 */
QString videoMessageText(qint64 durationMs);
/**
 * KHANDAQ (task 26): a file where the chat list reads it: a circle by its id, its name and its size
 * (Air::VideoMessage::kindOf) as videoMessageText, any other file as fileWords.
 */
QString fileRowWords(const QString& fileName, qint64 size, const QByteArray& fileId);
/**
 * KHANDAQ (task 26, section 6): what a screen reader says for a video message, one element: "Video
 * message, 0:12, from Amina" for one of theirs (from, their name), "Video message, 0:12" for ours
 * (from empty), then "Not played yet" while one of theirs is not played with sound to its end.
 */
QString spokenVideoMessage(qint64 durationMs, const QString& from, bool notPlayed);
/**
 * KHANDAQ (30.11.2026): what an album of count items, videos of them videos, holds: "5 photos",
 * "3 photos, 2 videos", "4 videos" (DESIGN-media-albums.md, section 1.5).
 */
QString albumHoldsText(int count, int videos);
/** KHANDAQ (30.11.2026): "Album: 5 photos": an album in the list, a reply's quote, the band. */
QString albumText(int count, int videos);
/**
 * KHANDAQ (task 25, batch 0, decision 5 of docs/APP-LANGUAGES.md): the words of a label as they go
 * on the wire, where the clients out there read them in English, Russian, Arabic and Chinese
 * alone: text() of the app's language when it is one of those (Air::wireLanguage), the English
 * text otherwise, with the English plural forms of translations/en.ts. The screen keeps text().
 */
QString wireText(Text id);
QString wireText(Text id, int count);
/** quotedFileWords as it goes on the wire (wireText): what a reply to a file carries. */
QString wireQuotedFileWords(const QString& fileName);
/** albumText as it goes on the wire (wireText): what a reply to an album carries. */
QString wireAlbumText(int count, int videos);
/**
 * KHANDAQ (30.11.2026): an album where a notification tells of it (section 5.5): "📷 Album: 5
 * photos", "🎬 Album: 4 videos" when every item is a video.
 */
QString albumAlertText(int count, int videos);
/**
 * KHANDAQ (0.2.64): what a notification or a band of a reaction to a message of yours says under
 * who reacted (docs/PUSH_PREVIEWS.md, "Recipient"): "Reacted ❤️ to “See you at five”", with the
 * first 80 characters of a text as its entry shows them, whole characters only and nothing added;
 * "Reacted ❤️ to your voice message", your video, photo or file, by the kind of a file; "Reacted
 * ❤️ to your message" for a text with no words to show. KHANDAQ (28.11.2026): "Reacted ❤️ to your
 * location" for a place, as Android says it.
 * @param subject The text of the message as it came, or the name of the file.
 */
QString reactionWords(const QString& emoji, Air::MessageEffect::Anchor anchor,
                      const QString& subject);
/** Who wrote the message a reply quotes, as the quote names them: Unknown when it names nobody. */
QString replyName(const QString& name);
/** KHANDAQ (02.12.2026, inbox #115): the words of the line over a quote that names author. */
QString quotedName(const Air::QuotedAuthor& author);
/**
 * KHANDAQ (02.12.2026, inbox #115): whom a message answers, as the bar over the field and a screen
 * reader say it: "In reply to Yusuf", "In reply to yourself", or "Reply to a message" when it names
 * nobody.
 */
QString replyTitle(const QString& name, bool ours);

// ---- what a screen reader says (stage 3, item 9) ----

/**
 * A row of the list, as the phones say it (iOS AirRowCell): the name, how they are reached, the
 * state of our last message, the preview, a mention of you, what waits in transit, the unread
 * messages and the time, joined with commas. Nothing the row does not show is said.
 */
QString spokenRow(const Air::Entry& entry);
/**
 * A card above the sections: a request says its label, the time, the person's words and the start
 * of the key; an invitation its label, the time, the group, who invites and, while they are away,
 * that joining waits for them.
 */
QString spokenRequest(const Air::Request& request);
/** A message the command line found: the conversation, its words and the time. */
QString spokenMessageHit(const Air::MessageHit& hit);
/** A heading of the list: the section and how many it holds. */
QString spokenSection(Air::SectionKind kind, int count);
/**
 * An entry of the transcript, as iOS says it: who wrote it and when, the message it answers, its
 * words, that it mentions you, its notes (that its author changed it, the reactions on it) and the
 * state of a message of ours. An empty part is left out.
 */
QString spokenEntry(const QString& author, const QString& time, const QString& words,
                    Air::EntryStatus status, bool mentionsYou, const QString& quote = QString(),
                    const QString& notes = QString());
/**
 * "In reply to Maryam Hasanova, the quoted words": the quote of a reply, "Reply to a message,
 * Unknown, the quoted words" when it names nobody.
 */
QString spokenQuote(const Air::QuotedAuthor& author, const QString& preview);
/** "edited, ❤️ 2": what the notes under an entry say. */
QString spokenNotes(bool edited, const QString& reactions);

// ---- groups (E13 to E15) ----

/** "founder", "moderator", "member", "observer". */
QString groupRoleText(Air::GroupRole role);
/**
 * KHANDAQ (01.12.2026, #102): the author over a run of a group and their role ("Amina, moderator"),
 * the name isolated in it.
 */
QString groupAuthorText(const QString& name, const QString& role);
/**
 * Your role in the dossier: what it may do, in one or two sentences. KHANDAQ (parity GRP-05): a
 * member of a group where they may not write reads the words of the bar in place of the field
 * (groupReadOnlyText), as design/DESIGN.md says under "Your role"; the other roles keep theirs.
 */
QString groupRoleExplanation(Air::GroupRole role, Air::GroupVoice voice);
/**
 * "128 members, 37 online", "only you online" or "not connected to the group" (task 19A: no "now").
 * KHANDAQ (inbox #105): of an open group without the members, "52 online".
 */
QString groupHeaderText(const Air::GroupReach& reach);
/**
 * The line under the field, only while a message cannot go now (task 19A, docs/MEMBERS.md): no
 * connection to the group, alone, nobody online, or our own node away. Empty while someone gets it.
 */
QString groupHintText(const Air::GroupHint& hint);
/**
 * KHANDAQ (MED-19, 14.12.2026): the line under the field while what shows goes into the group's
 * queue now, a recording or files (forQueue): where groupHintText says Send waits for the group or
 * for someone online, it says what that one does instead, as its entry will ("Waits for someone in
 * the group to come online", FileNote::WaitsMembers); else as groupHintText.
 */
QString groupHintText(const Air::GroupHint& hint, bool forQueue);
/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.4): while the join by the group's ID
 * after Enter password waits for an invitation, "If the group does not open, ask Amina to invite
 * you again.", the contact whose invitation was taken isolated; with no contact to name (empty),
 * "... ask a member ...".
 */
QString groupJoinWaitsText(const QString& inviterName);
/**
 * KHANDAQ (inbox #105): the heading of the members in the dossier. Of an open group how many rows
 * the list has, all this device has seen; else who gets a message, or the members for one who may
 * not write.
 */
QString groupMembersTitle(const Air::GroupReach& reach, int rows, bool writes);
/** The note under it for whoever may write; what the hint says while there is nobody to count. */
QString groupMembersNote(const Air::GroupReach& reach);
/** The bar in place of the field; empty while you may write. */
QString groupReadOnlyText(Air::ComposeRight right);
/** Its button: whom to write to; empty while you may write. */
QString groupAskText(Air::ComposeRight right);
/**
 * Why that button waits, or empty while it can ask: toxcore lets an observer send nothing in the
 * group, private messages included; otherwise nobody may be known to ask yet.
 */
QString groupAskUnavailableText(Air::ComposeRight right, bool nobodyToAsk);
/**
 * The length counter of a private message to a member, which is one message: the bytes left, or
 * over the limit. The field of the group itself counts with composeCounterText.
 */
QString groupCounterText(int left);
/**
 * The second line of a member row: the role, then online or offline. KHANDAQ (UX-1, 03.12.2026):
 * the role alone with presenceKnown false, while our own node is not online.
 */
QString groupMemberStatusText(const Air::GroupMember& member, bool presenceKnown = true);
/** The verb of an action on a member, as the menu and the confirmation button say it. */
QString memberActionText(Air::MemberAction action);
/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 2): the words of an item of a member's
 * menu and of their own page, those of the `words` of the vectors.
 */
QString memberItemText(Air::MemberItem item);
/**
 * KHANDAQ (GRP-02, rule 5): the one line of the member's own page: their role, their presence and
 * "Muted", as their row says the first two (groupMemberStatusText).
 */
QString groupMemberPageStatusText(const Air::GroupMember& member, bool presenceKnown, bool muted);
/** The question before it, starting with the name so no language has to decline it. */
QString memberActionTitle(Air::MemberAction action, const QString& name);
/** Its consequence in one sentence. */
QString memberActionMessage(Air::MemberAction action);
/** What the toast says once it is done. */
QString memberActionDone(Air::MemberAction action, const QString& name);
QString groupPrivacyText(Air::GroupPrivacy privacy);
QString groupPrivacyNote(Air::GroupPrivacy privacy);

// ---- files, voice notes and calls (E8, E9) ----

/** The words of an action on a file entry, as its quiet button says them. */
QString fileActionText(Air::FileAction action);
/**
 * The line under a file: what it waits for, how much is left or how it ended; empty when there
 * is nothing to say. person is the short name of the other person of a conversation.
 */
QString fileNoteText(const Air::FileEntryState& state, const QString& person, const QLocale& locale);
/** "Call, 4:12", "Call, 4:12, cut off", "Missed call", "No answer". */
QString callEntryText(const Air::CallEntry& entry);
/**
 * "A group takes files up to 200 MB": the limit of a group file this build sends
 * (Air::groupFileLimitShownBytes), said before one is chosen.
 */
QString groupFileLimitText(const QLocale& locale);
/**
 * KHANDAQ (task 14): why a file over the limit was not sent, as the phones say it: "video.mp4
 * (412.3 MB) is too large: a file can be up to 200 MB.", the name isolated. limitBytes is the limit
 * as it is said: Air::fileLimitShownBytes to a person, Air::groupFileLimitShownBytes in a group.
 */
QString fileTooLargeText(const QString& fileName, qint64 bytes, qint64 limitBytes,
                         const QLocale& locale);
/**
 * KHANDAQ (task 14): "Not enough space: video.mp4 needs 2.25 GB, 1.1 GB free.", the name isolated;
 * neededBytes is what the file needs (Air::LargeFiles::freeSpaceNeeded).
 */
QString fileNoSpaceText(const QString& fileName, qint64 neededBytes, qint64 freeBytes,
                        const QLocale& locale);
/** KHANDAQ (task 14, section 8): "Their Khandaq takes files up to 200 MB." */
QString fileTheirLimitText(const QLocale& locale);
/** KHANDAQ (task 14): "A file of 2.5 GB did not come in: the limit is 2 GB", as Android says it. */
QString fileIncomingOverLimitText(qint64 bytes, const QLocale& locale);

// ---- sounds (docs/SOUNDS.md, version 2) ----

/** The name of a set of chat sounds: "Drops" for drops and for an id this version does not know. */
QString soundSetName(const QString& id);

} // namespace AirStrings
