// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit

/**
 KHANDAQ (task 18, I9; docs/DESIGN-spaces.md 3.3, 5.7): a switch of spaces on iOS tears down the session of the live
 space and builds the other's in the same process, without a restart. What the app keeps app-wide, outside the session,
 about the profile that was open (its keys and its contacts' keys, its names, its files and their pictures, what waits to
 be sent or played, the state of its node) is emptied here in one go, so nothing of one space shows in the other.

 Runs on the main thread, once the session of the space that closes is torn down and before anything of the space that
 opens is held or started (its secret at level 2, its session, which comes on a later turn of the main queue). What reads
 the store of the space that opens (SpaceDefaults: VideoCirclePlayed) reads it on the next turn of the main queue, so the
 switch of the stores (OpenSpace) may come before or after this in the same turn. Nothing stored is touched: only memory,
 timers and work under way, and the copies that neither a message nor a preview will take now (SharedMediaHandoff,
 SavedMessagesQueue).
 */
enum SpaceSingletons {
    /// Every app-wide singleton that holds something of the profile that was open, emptied: another space opens.
    static func reset() {
        resetSession()
        resetKeys()
        resetPlayers()
        resetSending()
        resetNetwork()
        resetMemos()
    }

    /// What the session fed while it ran, as Log out lets go of it (ActiveSessionCoordinator.shutdownForToxRestart).
    private static func resetSession() {
        MessageDeliveryWatchdog.shared.stop()
        KhandaqPushManager.shared.unbind()
        ChatNotifications.Clock.shared.stop()
        ChatNotifications.PushMirror.shared.stop()
        AutoDeleteSweeper.shared.stop()
        PushNameMirror.shared.stop()
        AirLocalStore.shared.detach()
        ForumTopicPlacer.shared.giveHiddenMembers()
        ChatBadgeBook.forget()
        GlobalChatSearch.cancelSearch()
        EmojiRecents.forget()
        // Set only when it is not already: each setting writes the push extension's record.
        if AirOwnStatus.current != OCTToxUserStatus.none {
            AirOwnStatus.current = OCTToxUserStatus.none
        }
    }

    /// Secrets and what was handed to or taken from contacts.
    private static func resetKeys() {
        LockLevelTwo.drop()
        OCTPushPreview.forgetHeld()
        OCTBeginTail.forgetAll()
        KhandaqPush.forgetAttempts()
        // KHANDAQ (SEC-05, R2): which friends wake routes and the route id of the space that was open.
        OCTPushRoutes.forgetHeld()
        KhandaqPushRoutes.shared.forget()
    }

    /// What plays, and the place being shared.
    private static func resetPlayers() {
        ChatVoiceMessagePlayer.shared.reset()
        VideoCirclePlayer.shared.reset()
        // The switch puts the store of the space that opens in force in this same turn of the main queue, after this
        // or before it (AppCoordinator: OpenSpace.open, OpenSpace.close); the played circles are read from it once it is.
        DispatchQueue.main.async {
            VideoCirclePlayed.reload()
        }
        AlertAudioPlayer.shared.isKhandaqCallActive = false
        LocationSharingCoordinator.shared.reset()
        AppDelegate.location_sharing_contact_pubkey = "-1"
    }

    /// What was on its way out or in: files, previews, banners, a restart asked for.
    private static func resetSending() {
        SharedMediaHandoff.shared.forgetAll()
        VideoSendPreprocessor.shared.cancelAll()
        VideoSendProgressOverlay.shared.reset()
        VideoPreparationBoard.shared.reset()
        FileTransferStallWatcher.shared.stopAll()
        SavedMessagesQueue.shared.dropWaiting()
        AirTransferLines.forgetAll()
        MediaAlbumMotion.shared.reset()
        ToxOptionsRestartScheduler.reset()
    }

    /// The node of the closed space: the one that opens starts offline and connecting. Whether the device has a network
    /// is the device's and stays.
    private static func resetNetwork() {
        SelfConnectionTracker.update(isOnline: false)
        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): no return of the closed space is checked.
        ReturnCheck.shared.forget()
        AirSelfNetwork.update(.connecting)
        AirNetworkNotice.shared.nodeChanged(online: false)
        ReconnectBackoffCoordinator.shared.restart()
    }

    /// What the screens noted for the session, and the caches kept by a file, a name or a text of the closed space.
    private static func resetMemos() {
        OwnNameLegacy.closedForSession = false
        AirFilter.current = .all
        GlobalSearchScrollTarget.pending = nil
        ThemeAppearance.forgetCustomPalette()
        NameDisplay.forget()
        AirTextDirection.forget()
        ChatPreviewController.thumbnails.removeAllObjects()
        MediaAlbumShapes.forget()
        MediaAlbumTileView.forgetPictures()
        AirTrayPictures.forget()
        ChatFileMediaLoader.forgetPreviews()
        ChatGalleryPictures.forget()
        VoiceMessageHelper.forgetDurations()
        VideoCircleImages.forgetPictures()
        ChatBaseTextCell.forgetMapSnapshots()
        ChatPrivateController.forgetAlbumScratchCell()
        ChatGroupController.forgetAlbumScratchCell()
    }
}

/**
 KHANDAQ (task 18, I9): what objcTox holds of a profile, reached through the app's own copy of objcTox: a test bundle
 links one of its own, whose statics the app's reset never touches, so a test puts its items in and reads them back here.
 */
enum SpaceObjcToxHeld {
    static func keepTail(_ tail: Data, path: String) {
        OCTBeginTail.keepOurs(tail, path: path)
    }

    static func tail(path: String) -> Data? {
        return OCTBeginTail.ours(path: path)
    }

    static func setAlbumCaption(_ caption: String, album: String) {
        OCTPushPreview.setAlbumCaption(caption, forAlbumIdHex: album)
    }

    /// The caption a wake of the album's first item would carry.
    static func albumWakeCaption(of fileIdHex: String) -> String? {
        let fields = NSMutableDictionary(dictionary: ["k": "photo"])
        OCTPushPreview.addAlbumWakeFields(fields, forFileIdHex: fileIdHex)
        return fields["ac"] as? String
    }

    /// KHANDAQ (15.12.2026): keeps whom the line of a forwarded file names, for the wake of the file `fileIdHex`.
    static func setForwardedName(_ name: String, file fileIdHex: String) {
        OCTPushPreview.setForwardedName(name, words: nil, forIdHex: fileIdHex)
    }

    /// Whom the wake of the file `fileIdHex` would say its line names (`fn`).
    static func forwardWakeName(of fileIdHex: String) -> String? {
        let fields = NSMutableDictionary(dictionary: ["k": "photo"])
        OCTPushPreview.addForwardWakeFields(fields, forFileIdHex: fileIdHex)
        return fields["fn"] as? String
    }
}
