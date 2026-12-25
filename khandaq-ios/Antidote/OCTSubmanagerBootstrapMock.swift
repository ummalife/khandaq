// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

class OCTSubmanagerBootstrapMock: NSObject, OCTSubmanagerBootstrap {
    /// How many urgent re-bootstraps were asked for (tests).
    private(set) var rebootstrapCount = 0
    /// How many times the relays' failures were forgotten (tests).
    private(set) var forgetCount = 0
    /// How many times the relays started over, and of those how many on another network (tests).
    private(set) var startOverCount = 0
    private(set) var newNetworkStartOverCount = 0
    /// How many times the relays were checked at a return to the screen (tests).
    private(set) var checkRelaysCount = 0
    /// What collectWakeDiagnostics answers (tests).
    var wakeRelays = 0
    var wakeIterate = OCTToxIterateTimes(sinceLast: -1, lastPause: 0, lastPauseAwake: 0, sinceLastPause: 0)

    var passPace: ((Int) -> OCTBootstrapPace)?

    /// What addNode was given since the last removeAddedNodes, in order (tests): ipv4Host, ipv6Host, udpPort,
    /// tcpPorts and publicKey of each.
    private(set) var addedNodes: [(ipv4Host: String?, ipv6Host: String?, udpPort: OCTToxPort, tcpPorts: [NSNumber],
                                   publicKey: String)] = []
    /// How many times the predefined nodes, the burst and a bootstrap were asked for (tests).
    private(set) var predefinedCount = 0
    private(set) var burstCount = 0
    private(set) var bootstrapCount = 0

    func addNode(withIpv4Host ipv4Host: String?, ipv6Host: String?, udpPort: OCTToxPort, tcpPorts: [NSNumber], publicKey: String) {
        addedNodes.append((ipv4Host: ipv4Host, ipv6Host: ipv6Host, udpPort: udpPort, tcpPorts: tcpPorts,
                           publicKey: publicKey))
    }
    
    func addPredefinedNodes() {
        predefinedCount += 1
    }

    func removeAddedNodes() {
        addedNodes = []
    }
    
    func bootstrap() {
        bootstrapCount += 1
    }

    func rebootstrapOnNetworkChange() {
        rebootstrapCount += 1
    }

    func performKhandaqBootstrapBurst() {
        burstCount += 1
    }

    func forgetRelayFailures() {
        forgetCount += 1
    }

    func startRelaysOver(onNewNetwork newNetwork: Bool) {
        startOverCount += 1
        if newNetwork {
            newNetworkStartOverCount += 1
        }
    }

    func checkRelaysAfterReturn() {
        checkRelaysCount += 1
    }

    func collectWakeDiagnostics(_ completion: @escaping (Int, OCTToxIterateTimes) -> Void) {
        completion(wakeRelays, wakeIterate)
    }

    func collectDiagnostics(_ completion: @escaping ([OCTBootstrapRelayDiagnostics], [OCTBootstrapPassDiagnostics]) -> Void) {
        completion([], [])
    }

    func collectOwnNodeReports(_ completion: @escaping ([OCTOwnNodeReport]) -> Void) {
        completion([])
    }
}
