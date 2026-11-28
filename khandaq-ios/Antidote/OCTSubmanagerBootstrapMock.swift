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
    /// What collectWakeDiagnostics answers (tests).
    var wakeRelays = 0
    var wakeIterate = OCTToxIterateTimes(sinceLast: -1, lastPause: 0, lastPauseOnToxcoreClock: 0, sinceLastPause: 0)

    var passPace: ((Int) -> OCTBootstrapPace)?

    func addNode(withIpv4Host ipv4Host: String?, ipv6Host: String?, udpPort: OCTToxPort, tcpPorts: [NSNumber], publicKey: String) {
        // nop
    }
    
    func addPredefinedNodes() {
        // nop
    }
    
    func bootstrap() {
        // nop
    }

    func rebootstrapOnNetworkChange() {
        rebootstrapCount += 1
    }

    func performKhandaqBootstrapBurst() {
        // nop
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

    func collectWakeDiagnostics(_ completion: @escaping (Int, OCTToxIterateTimes) -> Void) {
        completion(wakeRelays, wakeIterate)
    }

    func collectDiagnostics(_ completion: @escaping ([OCTBootstrapRelayDiagnostics], [OCTBootstrapPassDiagnostics]) -> Void) {
        completion([], [])
    }
}
