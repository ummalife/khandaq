// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 5 and Q17): who may give a member which role in objcTox
 (+[OCTSubmanagerGroupsImpl canSetPeerRole:peerRole:selfRole:isSelfPeer:], which the member menu and Make observer ask
 before toxcore). A moderator gives the role observer or member to a member or an observer, and nothing else, as the
 desktop's Air::canSetRole lets them; the founder's row stays as it was; a member and an observer give nothing; nobody
 changes their own role or the founder's, and nobody is made founder.
 */
final class GroupModeratorRoleTests: XCTestCase {
    private static let roles: [OCTToxGroupRole] = [.founder, .moderator, .user, .observer]

    func testAModeratorGivesTheRoleObserverOrMemberToAMemberOrAnObserverAndNothingElse() {
        XCTAssertEqual(Self.allowed(by: .moderator), ["member to observer", "observer to member"])
    }

    /// The founder's row as it was: any role but founder, to anyone but the founder, the role they have too (no screen
    /// offers that one, and toxcore refuses it).
    func testTheFoundersRowStaysAsItWas() {
        XCTAssertEqual(Self.allowed(by: .founder), [
            "moderator to moderator", "moderator to member", "moderator to observer",
            "member to moderator", "member to member", "member to observer",
            "observer to moderator", "observer to member", "observer to observer",
        ])
    }

    func testAMemberOrAnObserverGivesNothing() {
        XCTAssertEqual(Self.allowed(by: .user), [])
        XCTAssertEqual(Self.allowed(by: .observer), [])
    }

    func testNobodyChangesTheirOwnRoleOrTheFoundersAndNobodyIsMadeFounder() {
        for actor in Self.roles {
            for target in Self.roles {
                for role in Self.roles {
                    let what = "\(Self.name(actor)): \(Self.name(target)) to \(Self.name(role))"
                    XCTAssertFalse(OCTSubmanagerGroupsImpl.canSetPeerRole(role, peerRole: target, selfRole: actor, isSelfPeer: true),
                                   "their own role, " + what)
                    XCTAssertFalse(OCTSubmanagerGroupsImpl.canSetPeerRole(.founder, peerRole: target, selfRole: actor,
                                                                           isSelfPeer: false), "made founder, " + what)
                    XCTAssertFalse(OCTSubmanagerGroupsImpl.canSetPeerRole(role, peerRole: .founder, selfRole: actor,
                                                                           isSelfPeer: false), "the founder's role, " + what)
                }
            }
        }
    }

    /// What `actor` may do to another member, as "target to role", in the order of the roles.
    private static func allowed(by actor: OCTToxGroupRole) -> [String] {
        var allowed: [String] = []
        for target in roles {
            for role in roles where OCTSubmanagerGroupsImpl.canSetPeerRole(role, peerRole: target, selfRole: actor, isSelfPeer: false) {
                allowed.append(name(target) + " to " + name(role))
            }
        }
        return allowed
    }

    private static func name(_ role: OCTToxGroupRole) -> String {
        switch role {
            case .founder:
                return "founder"
            case .moderator:
                return "moderator"
            case .user:
                return "member"
            case .observer:
                return "observer"
        }
    }
}
