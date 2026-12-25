// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): back on the screen after more than 30 s, toxcore's
/// word that our node and a contact are online is as old as the time away: the app was suspended or the device slept,
/// and a link that died meanwhile counts until toxcore finds it dead. Until somebody is heard from, both read
/// connecting:
/// - our node, until a packet of any contact counts (OCTTox watchFriendsAfterReturn: none that waited in the sockets
///   through the time away), until the relays' check of the return is over (rule 67) with toxcore still saying it is
///   online, or until toxcore says it went offline;
/// - a contact toxcore listed online at the return, until a packet of theirs counts or toxcore drops their link (a link
///   it brings up after that is new), and `longestFriendWait` at most: by then toxcore has dropped a link it heard
///   nothing on.
/// A contact toxcore did not list online at the return reads as toxcore says. What OCTTox tells is taken of its watch
/// of this return only: what it told of an earlier one may still be on its way. The main thread.
final class ReturnCheck {
    /// The relays' check of a return (rule 67, OCTBootstrapPlanner's kReturnCheckTime).
    static let relaysCheckTime: TimeInterval = 15
    /// toxcore's time for a quiet link (friend_connection.c, FRIEND_CONNECTION_TIMEOUT).
    static let longestFriendWait: TimeInterval = 32

    /// The check of the app, fed by the session (ActiveSessionCoordinator).
    static let shared = ReturnCheck()

    /// Seconds on a clock that goes on while the device sleeps, as toxcore's does (rule 65).
    private let clock: () -> TimeInterval
    private var returnedAt: TimeInterval?
    /// The number of OCTTox's watch of the contacts at this return; 0 for none.
    private var watch: UInt = 0
    /// Our node reads as toxcore says: a contact was heard from, or toxcore said our node was offline.
    private var selfSettled = true
    /// The contacts toxcore listed online at the return of whom nothing counted since, by friend number.
    private var unheard = Set<Int32>()

    init(clock: @escaping () -> TimeInterval = RestrictedNetworkMode.monotonicClock) {
        self.clock = clock
    }

    /// Back on the screen after more than 30 s. `selfOnline`: toxcore says our node is online; `connected`: the
    /// contacts toxcore lists online, by friend number; `watch`: the number of OCTTox's watch of the contacts from
    /// now on (watchFriendsAfterReturn). A check that ran is over.
    func returned(selfOnline: Bool, connected: Set<Int32>, watch: UInt) {
        returnedAt = clock()
        self.watch = watch
        selfSettled = !selfOnline
        unheard = connected
    }

    /// No return is checked any more: the profile closed.
    func forget() {
        returnedAt = nil
        watch = 0
        selfSettled = true
        unheard.removeAll()
    }

    /// OCTTox's watch `watch` told that a packet of the contact counted (`dropped` false), or that toxcore dropped
    /// their link (true). Returns whether what reads connecting changed: never for another watch than this return's.
    @discardableResult
    func friend(_ friendNumber: Int32, dropped: Bool, watch: UInt) -> Bool {
        guard watch == self.watch, self.watch > 0 else {
            return false
        }
        let changed = friendChecking(friendNumber) || (!dropped && selfChecking)
        unheard.remove(friendNumber)
        if !dropped {
            selfSettled = true
        }
        return changed
    }

    /// toxcore said that our node went offline. Returns whether what reads connecting changed.
    @discardableResult
    func selfWentOffline() -> Bool {
        let changed = selfChecking
        selfSettled = true
        return changed
    }

    /// Our node reads connecting now, whatever toxcore says.
    var selfChecking: Bool {
        guard let returnedAt = returnedAt, !selfSettled else {
            return false
        }
        return clock() - returnedAt < ReturnCheck.relaysCheckTime
    }

    /// The contact reads connecting now while toxcore lists them online.
    func friendChecking(_ friendNumber: Int32) -> Bool {
        guard let returnedAt = returnedAt, unheard.contains(friendNumber) else {
            return false
        }
        return clock() - returnedAt < ReturnCheck.longestFriendWait
    }
}
