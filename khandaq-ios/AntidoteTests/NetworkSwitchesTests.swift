// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (NET-03, NET-04, docs/PARITY-settings.md "Network"): Use UDP, Use IPv6 and Find contacts on the local network of
 Settings > Network, as the desktop (toxoptions.cpp) and Android (create_tox, NetworkSwitchesTest) have them: on for a new
 profile, read by objcTox as the core starts, UDP never through a proxy, the local network and hole punching only with
 UDP; the rows in the desktop's order, Use UDP held off while the own proxy is on with its line, the local network
 following Use UDP, a change kept after the question of a restart, and Restore default network settings naming them.
 Every test puts back the settings it stored.
 */
class NetworkSwitchesTests: XCTestCase {
    private static let keys = ["user-info/udp-enabled", "user-info/ipv6-enabled", "user-info/local-discovery-enabled",
                               "user-info/own-proxy-enabled", "user-info/own-proxy-host", "user-info/own-proxy-port",
                               "user-info/own-proxy-type"]
    private var saved: [Any?] = []

    override func setUp() {
        super.setUp()
        saved = NetworkSwitchesTests.keys.map { UserDefaults.standard.object(forKey: $0) }
        for key in NetworkSwitchesTests.keys {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }

    override func tearDown() {
        for (key, value) in zip(NetworkSwitchesTests.keys, saved) {
            UserDefaults.standard.set(value, forKey: key)
        }
        NetworkSwitches.testRunAllowsLocalNetwork = false
        super.tearDown()
    }

    // MARK: - The rules

    /// The desktop's rules: UDP as set and never through a proxy; the local network only with UDP in effect.
    func testTheRulesOfTheDesktopAndAndroid() {
        XCTAssertTrue(NetworkSwitches.udp(true, throughProxy: false))
        XCTAssertFalse(NetworkSwitches.udp(true, throughProxy: true), "a proxy carries TCP only")
        XCTAssertFalse(NetworkSwitches.udp(false, throughProxy: false))
        XCTAssertFalse(NetworkSwitches.udp(false, throughProxy: true))
        XCTAssertTrue(NetworkSwitches.localNetwork(true, udp: true))
        XCTAssertFalse(NetworkSwitches.localNetwork(true, udp: false), "the local network needs UDP")
        XCTAssertFalse(NetworkSwitches.localNetwork(false, udp: true))
        XCTAssertEqual(NetworkSwitches.newProfile(testRun: false), NetworkSwitches(udp: true, ipv6: true, localNetwork: true))
    }

    /// KHANDAQ (main, 14.12.2026): a run of the tests (this host, or the real app of a UI test) finds nobody on the local
    /// network unless it allows it in memory, whatever the settings hold: a person's Khandaq may run on the same
    /// computer. People keep it on.
    func testATestRunFindsNobodyOnTheLocalNetwork() throws {
        XCTAssertTrue(NetworkSwitches.isTestRun(arguments: ["Khandaq", SessionAutoLogin.testHostArgument], environment: [:]))
        XCTAssertTrue(NetworkSwitches.isTestRun(arguments: ["Khandaq"],
                                                environment: ["XCTestConfigurationFilePath": "/tmp/x.xctestconfiguration"]))
        XCTAssertTrue(NetworkSwitches.isTestRun(arguments: ["Khandaq", "UI_TESTING_REAL"], environment: [:]))
        XCTAssertFalse(NetworkSwitches.isTestRun(arguments: ["Khandaq"], environment: [:]), "a person's start")
        XCTAssertFalse(NetworkSwitches.isTestRun(arguments: ["Khandaq", "UI_TESTING"], environment: [:]),
                       "the demo world starts no core")
        XCTAssertEqual(NetworkSwitches.newProfile(testRun: true), NetworkSwitches(udp: true, ipv6: true, localNetwork: false))

        // This host is a run of the tests: nothing stored, the core starts without the local network.
        XCTAssertEqual(NetworkSwitches.newProfile, NetworkSwitches.newProfile(testRun: true))
        XCTAssertFalse(UserDefaultsManager().localDiscoveryEnabled)
        XCTAssertEqual(flags(try startOptions()), [true, true, false, true])
        // A test that wants it allows it in memory.
        UserDefaultsManager().localDiscoveryEnabled = true
        NetworkSwitches.testRunAllowsLocalNetwork = true
        XCTAssertEqual(flags(try startOptions()), [true, true, true, true])
    }

    /// KHANDAQ (main, 14.12.2026): stored on in the preferences, as a full run stopped half way once left it in the
    /// simulator's (SettingsScreensSnapshotTest stores it on for its picture and puts it back in tearDown), a run of the
    /// tests still starts the core without the local network: only a test's own word in memory lets it. A person's
    /// start takes the settings as they are.
    func testStoredOnARunOfTheTestsStillStartsWithoutTheLocalNetwork() throws {
        UserDefaults.standard.set(true, forKey: "user-info/local-discovery-enabled")
        XCTAssertTrue(UserDefaultsManager().localDiscoveryEnabled, "the setting reads on")
        XCTAssertFalse(NetworkSwitches.testRunAllowsLocalNetwork)
        let options = try startOptions()
        XCTAssertFalse(options.localDiscoveryEnabled, "a run of the tests: no local network")
        XCTAssertTrue(NetworkSwitches.summary(of: options).contains("local_discovery=0"))

        let on = NetworkSwitches(udp: true, ipv6: true, localNetwork: true)
        XCTAssertEqual(NetworkSwitches.forTheCore(on, testRun: false, allowed: false), on, "a person's start")
        XCTAssertEqual(NetworkSwitches.forTheCore(on, testRun: true, allowed: false),
                       NetworkSwitches(udp: true, ipv6: true, localNetwork: false))
        XCTAssertEqual(NetworkSwitches.forTheCore(on, testRun: true, allowed: true), on)
    }

    /// Nothing stored: the three are as for a new profile (on, as on the desktop and Android, the local network off in
    /// this run of the tests); each choice is kept.
    func testANewProfileHasTheThreeOnAndAChoiceIsKept() {
        let defaults = UserDefaultsManager()
        XCTAssertEqual(NetworkSwitches.stored(defaults), NetworkSwitches.newProfile)
        defaults.IPv6Enabled = false
        defaults.localDiscoveryEnabled = false
        XCTAssertEqual(UserDefaults.standard.object(forKey: "user-info/ipv6-enabled") as? Bool, false)
        XCTAssertEqual(UserDefaults.standard.object(forKey: "user-info/local-discovery-enabled") as? Bool, false)
        XCTAssertEqual(NetworkSwitches.stored(defaults), NetworkSwitches(udp: true, ipv6: false, localNetwork: false))
        defaults.resetNetworkSwitches()
        XCTAssertEqual(NetworkSwitches.stored(defaults), NetworkSwitches.newProfile)
    }

    // MARK: - What the core gets

    /// The options objcTox starts toxcore with, made from the stored settings as every start makes them
    /// (OCTManagerConfiguration.configurationWithBaseDirectory).
    func testTheCoreTakesTheStoredSwitches() throws {
        let defaults = UserDefaultsManager()
        // As for a person: the local network on (a run of the tests has it off, testATestRunFindsNobodyOnTheLocalNetwork).
        defaults.localDiscoveryEnabled = true
        NetworkSwitches.testRunAllowsLocalNetwork = true

        var options = try startOptions()
        XCTAssertEqual(flags(options), [true, true, true, true], "a new profile: udp, ipv6, the local network, holes")
        XCTAssertEqual(options.proxyType, .none)

        defaults.UDPEnabled = false
        options = try startOptions()
        XCTAssertEqual(flags(options), [false, true, false, false], "UDP off: TCP only, no local network")

        defaults.UDPEnabled = true
        defaults.IPv6Enabled = false
        options = try startOptions()
        XCTAssertEqual(flags(options), [true, false, true, true], "IPv6 off: an IPv4 socket")

        defaults.IPv6Enabled = true
        defaults.localDiscoveryEnabled = false
        options = try startOptions()
        XCTAssertEqual(flags(options), [true, true, false, true], "the local network off, UDP stays")

        defaults.localDiscoveryEnabled = true
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "127.0.0.1"
        defaults.ownProxyPort = "9050"
        options = try startOptions()
        XCTAssertEqual(flags(options), [false, true, false, false], "through the own proxy: TCP only")
        XCTAssertEqual(options.proxyType, .socks5)
        XCTAssertEqual(options.proxyPort, 9050)

        // KHANDAQ (NET-02, docs/NETWORK.md rule 48): a proxy that cannot work holds the network: no UDP, no local
        // network, no proxy of its own, and the manager runs no loop and no pass. It used to start direct.
        defaults.ownProxyHost = "proxy.example.org"
        let held = try startConfiguration()
        XCTAssertEqual(flags(held.options), [false, true, false, false])
        XCTAssertEqual(held.options.proxyType, .none)
        XCTAssertTrue(held.networkHeld)
    }

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 47): what makes a proxy switched on unusable, and with it a held network;
    /// off, nothing the fields hold holds it; the log line names the type and the field, never the address or the port.
    func testAProxyOnThatCannotBeUsedHoldsTheNetwork() throws {
        let defaults = UserDefaultsManager()
        let cases: [(host: String, port: String, refusal: OwnProxy.Refusal?)] = [
            ("10.0.0.7", "9050", nil), ("::1", "1080", nil), ("fe80::1", "1080", nil),
            ("", "1080", .badHost), ("proxy.example.org", "1080", .badHost), ("0.0.0.0", "1080", .badHost),
            ("::", "1080", .badHost), ("224.0.0.251", "1080", .badHost), ("239.1.2.3", "1080", .badHost),
            ("ff02::fb", "1080", .badHost), ("10.0.0.7", "", .badPort), ("10.0.0.7", "0", .badPort),
            ("10.0.0.7", "65536", .badPort), ("10.0.0.7", "x", .badPort),
        ]
        for item in cases {
            defaults.ownProxyHost = item.host
            defaults.ownProxyPort = item.port
            defaults.ownProxyEnabled = false
            XCTAssertNil(OwnProxy.unusable(defaults), "off: \(item)")
            XCTAssertFalse(try startConfiguration().networkHeld, "off: \(item)")
            defaults.ownProxyEnabled = true
            XCTAssertEqual(OwnProxy.unusable(defaults), item.refusal, "\(item)")
            let configuration = try startConfiguration()
            XCTAssertEqual(configuration.networkHeld, item.refusal != nil, "\(item)")
            if item.refusal != nil {
                XCTAssertEqual(configuration.options.proxyType, .none, "\(item)")
                XCTAssertEqual(flags(configuration.options), [false, true, false, false], "\(item)")
            }
            else {
                XCTAssertEqual(configuration.options.proxyType, .socks5, "\(item)")
            }
        }
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "10.0.0.256"
        defaults.ownProxyPort = "9050"
        defaults.ownProxyKind = .http
        XCTAssertEqual(OwnProxy.heldLine(defaults), "network held: the HTTP proxy cannot be used (address)")
        defaults.ownProxyHost = "10.0.0.7"
        defaults.ownProxyPort = "90500"
        defaults.ownProxyKind = .socks5
        let line = OwnProxy.heldLine(defaults)
        XCTAssertEqual(line, "network held: the SOCKS5 proxy cannot be used (port)")
        XCTAssertFalse(line.contains("10.0.0.7") || line.contains("90500"))
    }

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 48): a manager made with a held network never runs the loop of its core and
    /// makes no bootstrap pass, whatever asks for one (the start of a session, a network change, the fast set, a group
    /// that iterates once); a manager without it runs its loop. Real cores in folders of the test's own, without UDP
    /// and the local network; neither is ever asked to bootstrap, so no relay is reached.
    func testAManagerThatHoldsTheNetworkRunsNoLoopAndNoPass() throws {
        for held in [true, false] {
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("net-held-manager-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            defer {
                try? FileManager.default.removeItem(at: folder)
            }
            let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
            configuration.options.udpEnabled = false
            configuration.options.localDiscoveryEnabled = false
            configuration.options.holePunchingEnabled = false
            configuration.networkHeld = held
            let made = expectation(description: "the manager")
            var manager: OCTManager?
            ToxFactory.createToxWithConfiguration(configuration, encryptPassword: "wake-held-test", successBlock: { created in
                manager = created
                made.fulfill()
            }, failureBlock: { error in
                XCTFail("no manager: \(error)")
                made.fulfill()
            })
            wait(for: [made], timeout: 60)
            // The manager's core, as its submanagers reach it (OCTSubmanagerDataSource). The bundle of the tests links a
            // copy of objcTox of its own, so the app's objects are reached by their selectors and keys, not their class.
            let object = try XCTUnwrap(manager as? NSObject)
            let tox = try XCTUnwrap(object.perform(NSSelectorFromString("managerGetTox"))?.takeUnretainedValue() as? NSObject)
            let bootstrap = try XCTUnwrap(manager?.bootstrap)
            XCTAssertEqual(tox.value(forKey: "networkHeld") as? Bool, held)
            XCTAssertEqual((bootstrap as? NSObject)?.value(forKey: "networkHeld") as? Bool, held)
            if held {
                bootstrap.bootstrap()
                bootstrap.rebootstrapOnNetworkChange()
                bootstrap.performKhandaqBootstrapBurst()
                _ = tox.perform(NSSelectorFromString("iterateOnce"))
            }
            // The loop, when it runs, runs every 50 ms or sooner.
            let settled = expectation(description: "a second of the core")
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
                settled.fulfill()
            }
            wait(for: [settled], timeout: 5)
            // Whether tox_iterate ever ran (OCTToxIterateClock), and the timer of the loop.
            let clock = try XCTUnwrap(tox.value(forKey: "iterateClock") as? NSObject)
            let ran = clock.value(forKey: "ran") as? Bool
            if held {
                XCTAssertEqual(ran, false, "the loop of a held core ran")
                XCTAssertNil(tox.value(forKey: "timer"), "a held core has the timer of a loop")
                let passes = expectation(description: "the passes")
                var count = -1
                bootstrap.collectDiagnostics { _, made in
                    count = made.count
                    passes.fulfill()
                }
                wait(for: [passes], timeout: 10)
                XCTAssertEqual(count, 0, "a held network made a bootstrap pass")
            }
            else {
                XCTAssertEqual(ran, true, "the loop of a core that is not held never ran")
            }
            manager = nil
        }
    }

    /// A manager's bootstrap knows, before its first pass, whether toxcore has an IPv6 socket and whether it goes through
    /// a proxy (objcTox, OCTManagerImpl): with Use IPv6 off its passes hand toxcore IPv4 alone, through a proxy IPv4
    /// first (BootstrapStalledRelaysTests, rule 7). A real core in a folder of the test's own, without UDP and the local
    /// network; the proxy at a port where nothing answers.
    func testTheBootstrapOfAManagerKnowsWhetherToxcoreHasIPv6() throws {
        for (ipv6, proxied) in [(false, false), (true, false), (true, true)] {
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("net-switches-manager-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            defer {
                try? FileManager.default.removeItem(at: folder)
            }
            let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
            configuration.options.udpEnabled = false
            configuration.options.localDiscoveryEnabled = false
            configuration.options.ipv6Enabled = ipv6
            if proxied {
                configuration.options.proxyType = .socks5
                configuration.options.proxyHost = "127.0.0.1"
                configuration.options.proxyPort = 9
            }
            let made = expectation(description: "the manager")
            var manager: OCTManager?
            ToxFactory.createToxWithConfiguration(configuration, encryptPassword: "netios-test", successBlock: { created in
                manager = created
                made.fulfill()
            }, failureBlock: { error in
                XCTFail("no manager: \(error)")
                made.fulfill()
            })
            wait(for: [made], timeout: 60)
            let bootstrap = try XCTUnwrap(manager?.bootstrap as? NSObject)
            XCTAssertEqual(bootstrap.value(forKey: "ipv6Enabled") as? Bool, ipv6)
            XCTAssertEqual(bootstrap.value(forKey: "proxied") as? Bool, proxied)
            manager = nil
        }
    }

    /// KHANDAQ (14.12.2026): the description of the options, which objcTox logs as toxcore loads (OCTTox), names the type
    /// of a proxy and never its address or port.
    func testTheOptionsTellNoProxyAddress() throws {
        let defaults = UserDefaultsManager()
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "10.9.8.7"
        defaults.ownProxyPort = "9050"
        let options = try startOptions()
        XCTAssertEqual(options.proxyHost, "10.9.8.7")
        XCTAssertEqual(options.proxyPort, 9050)
        let text = options.description
        XCTAssertTrue(text.contains("proxyType 1"), text)
        XCTAssertFalse(text.contains("10.9.8.7") || text.contains("9050"), text)
    }

    /// KHANDAQ (NET-02, 14.12.2026): the options keep the proxy's host they were given, a copy of them too. Tox_Options
    /// holds only a pointer to it, and the buffer behind the pointer (the UTF8String of a short string) went with the
    /// autorelease pool that made it: the manager's copy of its configuration read back a host that named whatever had
    /// reused that memory ("RBSTarget" on the simulator), and the wakes through the proxy looked that name up.
    func testTheOptionsKeepTheProxyHostTheyWereGiven() throws {
        let options = OCTToxOptions()
        options.proxyType = .socks5
        options.proxyHost = "127.0.0.1"
        options.proxyPort = 9050
        // The copy is given the host as the options read it back (a short string, which is a tagged one), as the
        // manager's copy of its configuration is.
        var copy: OCTToxOptions?
        autoreleasepool {
            copy = options.copy() as? OCTToxOptions
        }
        // Once that pool is gone, the buffers lent for the UTF-8 of short strings go to the next ones asked for, as the
        // app went on to ask: what still points into one reads that string from then on. Many asks in one pool take
        // every buffer free now, the copy's among them.
        autoreleasepool {
            let next = NSString(cString: "RBSTarget", encoding: String.Encoding.utf8.rawValue)
            for _ in 0..<256 {
                _ = next?.utf8String
            }
        }
        XCTAssertEqual(copy?.proxyHost, "127.0.0.1")
        XCTAssertEqual(copy?.proxyPort, 9050)
        XCTAssertEqual(options.proxyHost, "127.0.0.1")
        // toxcore reads the host through that pointer as it starts (a core of its own, no network, nothing connected);
        // with a host it would look up, not started here.
        guard copy?.proxyHost == "127.0.0.1" else {
            return
        }
        let start = try XCTUnwrap(copy)
        start.udpEnabled = false
        start.ipv6Enabled = false
        start.localDiscoveryEnabled = false
        XCTAssertNoThrow(try OCTTox(options: start, savedData: nil))
    }

    /// What the logs say of the options as the core starts: the switches and the proxy's type, never its address.
    func testTheLogLineNamesTheSwitchesAndNeverTheProxyAddress() throws {
        let defaults = UserDefaultsManager()
        defaults.localDiscoveryEnabled = true
        NetworkSwitches.testRunAllowsLocalNetwork = true
        XCTAssertEqual(NetworkSwitches.summary(of: try startOptions()),
                       "udp=1 ipv6=1 local_discovery=1 hole_punching=1 proxy=none")
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "10.0.0.7"
        defaults.ownProxyPort = "8080"
        defaults.ownProxyKind = .http
        defaults.IPv6Enabled = false
        let line = NetworkSwitches.summary(of: try startOptions())
        XCTAssertEqual(line, "udp=0 ipv6=0 local_discovery=0 hole_punching=0 proxy=http")
        XCTAssertFalse(line.contains("10.0.0.7") || line.contains("8080"))
    }

    // MARK: - The screen

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 50): kept on with an address or a port that cannot work, the Network screen
    /// opens with the switch on, that field marked and the refusal under the fields, the words a typed value gets.
    func testTheScreenSaysWhyAHeldProxyCannotWork() throws {
        let defaults = UserDefaultsManager()
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "proxy.example.org"
        defaults.ownProxyPort = "9050"
        try withNetworkScreen { screen in
            XCTAssertEqual(screen.proxyRow.accessorySwitch?.isOn, true)
            XCTAssertTrue(screen.hostField.hasError)
            XCTAssertFalse(screen.portField.hasError)
            XCTAssertEqual(try self.note(screen), String(localizedKeepingDigits: "air_settings_proxy_bad_host"))
        }
        defaults.ownProxyHost = "10.0.0.7"
        defaults.ownProxyPort = "0"
        try withNetworkScreen { screen in
            XCTAssertFalse(screen.hostField.hasError)
            XCTAssertTrue(screen.portField.hasError)
            XCTAssertEqual(try self.note(screen), String(localized: "air_settings_proxy_bad_port"))
        }
        defaults.ownProxyPort = "9050"
        try withNetworkScreen { screen in
            XCTAssertFalse(screen.hostField.hasError || screen.portField.hasError)
            XCTAssertEqual(try self.note(screen), String(localized: "air_settings_proxy_note"))
        }
    }


    /// In the desktop's order: Connection, Use UDP, Use IPv6, Find contacts on the local network, then the own proxy,
    /// Log for support and Restore default network settings.
    func testTheRowsInTheDesktopsOrder() throws {
        UserDefaultsManager().localDiscoveryEnabled = true
        try withNetworkScreen { screen in
            let wanted = ["settings.connection", "settings.udp", "settings.ipv6", "settings.local-network", "settings.proxy",
                          "settings.connections", "settings.restore"]
            var seen: [String] = []
            for identifier in screen.view.allSubviews.compactMap({ $0.accessibilityIdentifier })
                where wanted.contains(identifier) && !seen.contains(identifier) {
                seen.append(identifier)
            }
            XCTAssertEqual(seen, wanted)
            XCTAssertEqual(screen.udpRow.titleLabel.text, String(localized: "settings_udp_enabled"))
            XCTAssertEqual(screen.ipv6Row.titleLabel.text, String(localizedKeepingDigits: "air_settings_ipv6"))
            XCTAssertEqual(screen.localNetworkRow.titleLabel.text, String(localized: "air_settings_local_network"))
            for toggle in try switches(screen) {
                XCTAssertTrue(toggle.isOn, "on for a new profile")
                XCTAssertTrue(toggle.isEnabled)
            }
            XCTAssertTrue(screen.udpRow.detailLabel.isHidden, "no line while no proxy is set")
        }
    }

    /// The local network needs UDP: with Use UDP off it shows off and takes no taps, and the choice stays for when UDP
    /// is back. IPv6 needs nothing.
    func testTheLocalNetworkFollowsUseUDP() throws {
        UserDefaultsManager().UDPEnabled = false
        UserDefaultsManager().localDiscoveryEnabled = true
        try withNetworkScreen { screen in
            let (udp, ipv6, localNetwork) = try switches3(screen)
            XCTAssertFalse(udp.isOn)
            XCTAssertTrue(udp.isEnabled, "Use UDP takes taps without a proxy")
            XCTAssertTrue(ipv6.isOn)
            XCTAssertTrue(ipv6.isEnabled)
            XCTAssertFalse(localNetwork.isOn, "shown off without UDP")
            XCTAssertFalse(localNetwork.isEnabled, "no taps without UDP")
            XCTAssertTrue(UserDefaultsManager().localDiscoveryEnabled, "the choice stays")
        }
    }

    /// While the own proxy is on, Use UDP shows off, takes no taps and says why, as on the desktop and Android; the local
    /// network follows it. Off again, both are as kept.
    func testUseUDPIsHeldOffWhileTheOwnProxyIsOn() throws {
        let defaults = UserDefaultsManager()
        defaults.localDiscoveryEnabled = true
        defaults.ownProxyEnabled = true
        defaults.ownProxyHost = "127.0.0.1"
        defaults.ownProxyPort = "1080"
        try withNetworkScreen { screen in
            let (udp, ipv6, localNetwork) = try switches3(screen)
            XCTAssertFalse(udp.isOn)
            XCTAssertFalse(udp.isEnabled)
            XCTAssertFalse(screen.udpRow.detailLabel.isHidden)
            XCTAssertEqual(screen.udpRow.detailLabel.text, String(localized: "air_settings_udp_proxy"))
            XCTAssertFalse(localNetwork.isOn)
            XCTAssertFalse(localNetwork.isEnabled)
            XCTAssertTrue(ipv6.isOn && ipv6.isEnabled)
            XCTAssertTrue(defaults.UDPEnabled, "the choice stays")

            // The proxy turned off from its row: asked, kept, and Use UDP is back as kept.
            screen.confirm = { _, _, perform in
                perform()
            }
            screen.onProxySaved = {}
            let proxySwitch = try XCTUnwrap(screen.proxyRow.accessorySwitch)
            proxySwitch.isOn = false
            proxySwitch.sendActions(for: .valueChanged)
            XCTAssertFalse(defaults.ownProxyEnabled)
            XCTAssertTrue(udp.isOn && udp.isEnabled)
            XCTAssertTrue(screen.udpRow.detailLabel.isHidden)
            XCTAssertTrue(localNetwork.isOn && localNetwork.isEnabled)
        }
    }

    /// Use IPv6 and the local network, as Use UDP: the switch shows what is kept until the question of the restart is
    /// answered; then the choice is kept and the network restarts with it.
    func testIPv6AndTheLocalNetworkAskThenKeepAndRestart() throws {
        let defaults = UserDefaultsManager()
        defaults.localDiscoveryEnabled = true
        try withNetworkScreen { screen in
            var answer: (() -> Void)?
            var asked = 0
            var restarts = 0
            screen.confirm = { _, _, perform in
                asked += 1
                answer = perform
            }
            screen.onProxySaved = { restarts += 1 }
            let (_, ipv6, localNetwork) = try switches3(screen)

            ipv6.isOn = false
            ipv6.sendActions(for: .valueChanged)
            XCTAssertEqual(asked, 1)
            XCTAssertTrue(ipv6.isOn, "shown as kept until the answer")
            XCTAssertTrue(defaults.IPv6Enabled, "nothing kept before the answer")
            XCTAssertEqual(restarts, 0)
            try XCTUnwrap(answer)()
            XCTAssertFalse(defaults.IPv6Enabled)
            XCTAssertFalse(ipv6.isOn)
            XCTAssertEqual(restarts, 1)

            answer = nil
            localNetwork.isOn = false
            localNetwork.sendActions(for: .valueChanged)
            XCTAssertEqual(asked, 2)
            XCTAssertTrue(defaults.localDiscoveryEnabled)
            XCTAssertTrue(localNetwork.isOn)
            try XCTUnwrap(answer)()
            XCTAssertFalse(defaults.localDiscoveryEnabled)
            XCTAssertFalse(localNetwork.isOn)
            XCTAssertEqual(restarts, 2)
        }
    }

    /// Restore default network settings: with any of the three off it asks, naming them, and puts them on with the
    /// restart; nothing changes before the answer. With all of them on and no proxy it says so, with no restart.
    func testRestoreNamesTheThreeAndPutsThemOn() throws {
        let defaults = UserDefaultsManager()
        defaults.IPv6Enabled = false
        defaults.localDiscoveryEnabled = false
        try withNetworkScreen { screen in
            var answer: (() -> Void)?
            var restarts = 0
            screen.confirmRestore = { _, _, perform in
                answer = perform
            }
            screen.onProxySaved = { restarts += 1 }
            screen.restoreRow.sendActions(for: .touchUpInside)
            XCTAssertFalse(defaults.IPv6Enabled, "nothing changes before the answer")
            XCTAssertFalse(defaults.localDiscoveryEnabled)
            try XCTUnwrap(answer)()
            XCTAssertEqual(NetworkSwitches.stored(defaults), NetworkSwitches.newProfile)
            XCTAssertNil(UserDefaults.standard.object(forKey: "user-info/ipv6-enabled"), "back to a new profile's")
            XCTAssertNil(UserDefaults.standard.object(forKey: "user-info/local-discovery-enabled"))
            XCTAssertEqual(restarts, 1)
            let (udp, ipv6, localNetwork) = try switches3(screen)
            XCTAssertTrue(udp.isOn && ipv6.isOn)
            XCTAssertEqual(localNetwork.isOn, NetworkSwitches.newProfile.localNetwork, "off in this run of the tests")

            // All on and no proxy: nothing to ask, nothing to restart.
            answer = nil
            screen.restoreRow.sendActions(for: .touchUpInside)
            XCTAssertNil(answer)
            XCTAssertEqual(restarts, 1)
        }
    }

    /// The question of Restore names what goes back, in its own words.
    func testTheQuestionOfRestore() throws {
        try withNetworkScreen { screen in
            SettingsAdvancedController.askRestore(from: screen, source: screen.restoreRow) {}
            let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController)
            XCTAssertEqual(sheet.title, String(localized: "air_settings_restore_network_question"))
            XCTAssertEqual(sheet.message, String(localizedKeepingDigits: "air_settings_restore_network_note"))
            XCTAssertEqual(sheet.actions.first?.title, String(localized: "air_settings_restore_network_verb"))
        }
    }

    /// IPv6 is a name: its 6 stays 6 in Arabic, where the digits of our words are Arabic-Indic (AppDigits), in its row
    /// and in the question of Restore, as on Android and the desktop.
    func testIPv6KeepsItsDigitInArabic() throws {
        let arabic = try XCTUnwrap(Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)))
        let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:))
        let languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        defer {
            Bundle.setLanguageBundle(english)
            UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        }
        let table = try XCTUnwrap(arabic.path(forResource: "Localizable", ofType: "strings")
                                      .flatMap { NSDictionary(contentsOfFile: $0) as? [String: String] })
        let title = try XCTUnwrap(table["air_settings_ipv6"])
        XCTAssertTrue(title.contains("IPv6"))
        XCTAssertTrue(String(localized: "air_settings_ipv6").contains("IPv\u{666}"), "our words take Arabic digits")
        try withNetworkScreen { screen in
            XCTAssertEqual(screen.ipv6Row.titleLabel.text, title)
            XCTAssertEqual(screen.ipv6Row.accessorySwitch?.accessibilityLabel, title)
            SettingsAdvancedController.askRestore(from: screen, source: screen.restoreRow) {}
            let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController)
            let message = try XCTUnwrap(sheet.message)
            XCTAssertTrue(message.contains("IPv6") && !message.contains("IPv\u{666}"), message)
        }
    }

    /// The refusal of an address that is not one gives its examples to type, 127.0.0.1 and ::1: their digits stay 0 to 9
    /// in Arabic, where the digits of our words are Arabic-Indic.
    func testTheExamplesOfAnAddressKeepTheirDigitsInArabic() throws {
        let arabic = try XCTUnwrap(Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)))
        let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:))
        let languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        defer {
            Bundle.setLanguageBundle(english)
            UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        }
        XCTAssertFalse(String(localized: "air_settings_proxy_bad_host").contains("127.0.0.1"), "our words take Arabic digits")
        try withNetworkScreen { screen in
            screen.confirm = { _, _, _ in
                XCTFail("nothing to ask for an address that is not one")
            }
            let toggle = try XCTUnwrap(screen.proxyRow.accessorySwitch)
            toggle.isOn = true
            toggle.sendActions(for: .valueChanged)
            screen.hostField.text = "proxy.example.org"
            screen.hostField.field.sendActions(for: .editingDidEnd)
            XCTAssertTrue(screen.hostField.hasError)
            let words = screen.proxyNote.allSubviews.compactMap { ($0 as? UILabel)?.text }.joined(separator: " ")
            XCTAssertTrue(words.contains("127.0.0.1") && words.contains("::1"), words)
        }
        XCTAssertFalse(UserDefaultsManager().ownProxyEnabled, "nothing kept")
    }

    /// The words: the desktop's and Android's English, and their own words in every language the app ships.
    func testTheWords() throws {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                  forLocalization: "en"))
        let english = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
        XCTAssertEqual(english["settings_udp_enabled"], "Use UDP")
        XCTAssertEqual(english["air_settings_ipv6"], "Use IPv6")
        XCTAssertEqual(english["air_settings_local_network"], "Find contacts on the local network")
        XCTAssertEqual(english["air_settings_udp_proxy"], "Off while a proxy is set: a proxy carries TCP only.")
        XCTAssertEqual(english["air_settings_restore_network_question"], "Restore default network settings?")
        XCTAssertEqual(english["air_settings_restore_network_note"],
                       "UDP, IPv6, the local network and the proxy go back to the values of a new profile. "
                           + "The app will restart to apply network settings. Stay in Khandaq until restart completes.")
        XCTAssertEqual(english["air_settings_restore_network_verb"], "Restore")
        assertTranslated(["settings_udp_enabled", "air_settings_ipv6", "air_settings_local_network", "air_settings_udp_proxy",
                          "air_settings_restore_network_question", "air_settings_restore_network_note",
                          "air_settings_restore_network_verb"])
    }

    // MARK: - Helpers

    /// The options of a start with the stored settings, for a folder of the test's own.
    private func startOptions() throws -> OCTToxOptions {
        return try startConfiguration().options
    }

    /// The configuration a start of the core takes from the stored settings.
    private func startConfiguration() throws -> OCTManagerConfiguration {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("net-switches-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        return try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
    }

    /// The line under the proxy's fields.
    private func note(_ screen: SettingsAdvancedController) throws -> String? {
        let label = try XCTUnwrap(screen.proxyNote.allSubviews.compactMap { $0 as? UILabel }
                                      .first { $0.accessibilityIdentifier == "air.field.note" })
        return label.text
    }

    /// udp, ipv6, the local network, hole punching.
    private func flags(_ options: OCTToxOptions) -> [Bool] {
        return [options.udpEnabled, options.ipv6Enabled, options.localDiscoveryEnabled, options.holePunchingEnabled]
    }

    private func switches(_ screen: SettingsAdvancedController) throws -> [UISwitch] {
        let (udp, ipv6, localNetwork) = try switches3(screen)
        return [udp, ipv6, localNetwork]
    }

    private func switches3(_ screen: SettingsAdvancedController) throws -> (UISwitch, UISwitch, UISwitch) {
        let all = screen.view.allSubviews.compactMap { $0 as? UISwitch }
        let udp = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "settings.udp" })
        let ipv6 = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "settings.ipv6" })
        let localNetwork = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "settings.local-network" })
        return (udp, ipv6, localNetwork)
    }

    /// Settings, Network in a window, as it appears.
    private func withNetworkScreen(_ body: (SettingsAdvancedController) throws -> Void) throws {
        let screen = SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme())
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = screen
        window.isHidden = false
        defer {
            screen.presentedViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        screen.loadViewIfNeeded()
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        try body(screen)
    }
}

private extension UIView {
    var allSubviews: [UIView] {
        return subviews + subviews.flatMap { $0.allSubviews }
    }
}
