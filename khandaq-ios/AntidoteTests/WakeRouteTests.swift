// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (NET-02; docs/WAKE.md 5.6, docs/NETWORK.md rules 47 to 49): every call to the push relay goes the way the core
 goes. Through the person's own proxy, SOCKS5 or HTTP, with the relay's name handed to the proxy (no lookup on the
 device); through a proxy that cannot carry it, nowhere, never directly; with a proxy switched on that cannot be used
 (a held network), nowhere at all. Until 14.12.2026 the wakes and the registrations went direct whatever the proxy.

 Proxies of the test's own on 127.0.0.1 take each request and refuse every CONNECT: nothing leaves this computer. The
 requests name hosts under .invalid, which no resolver answers, so a request that went past its proxy could reach
 nobody either; the one request to push.khandaq.org goes to the Debug relay of the test (KHANDAQ_QA_WAKE_RELAY) and
 through a proxy of the test.
 */
final class WakeRouteTests: XCTestCase {
    /// A proxy of the test on 127.0.0.1: it notes what each client asks for and refuses every CONNECT.
    final class ProxyStub {
        enum Kind {
            case socks5
            case http
        }

        let kind: Kind
        private(set) var port: UInt16 = 0
        private let fd: Int32
        private let lock = NSLock()
        private var seen: [String] = []
        private var connections = 0
        private var stopped = false

        init(_ kind: Kind) throws {
            self.kind = kind
            fd = socket(AF_INET, SOCK_STREAM, 0)
            guard fd >= 0 else {
                throw XCTSkip("no socket")
            }
            var yes: Int32 = 1
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
            var address = sockaddr_in()
            address.sin_family = sa_family_t(AF_INET)
            address.sin_addr.s_addr = inet_addr("127.0.0.1")
            address.sin_port = 0
            let bound = withUnsafePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                    bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                }
            }
            guard bound == 0, listen(fd, 8) == 0 else {
                close(fd)
                throw XCTSkip("no listening socket")
            }
            var length = socklen_t(MemoryLayout<sockaddr_in>.size)
            _ = withUnsafeMutablePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(fd, $0, &length) }
            }
            port = UInt16(bigEndian: address.sin_port)
            let thread = Thread { [weak self] in
                self?.serve()
            }
            thread.start()
        }

        deinit {
            stop()
        }

        /// Once: the number of a descriptor closed twice could be another one's by then.
        func stop() {
            lock.lock()
            let first = !stopped
            stopped = true
            lock.unlock()
            if first {
                shutdown(fd, SHUT_RDWR)
                close(fd)
            }
        }

        /// What the clients asked for: "socks5 name host:port", "socks5 ipv4 a.b.c.d:port", or the request line of
        /// an HTTP proxy.
        var asked: [String] {
            lock.lock()
            defer { lock.unlock() }
            return seen
        }

        var accepted: Int {
            lock.lock()
            defer { lock.unlock() }
            return connections
        }

        private func note(_ text: String) {
            lock.lock()
            seen.append(text)
            lock.unlock()
        }

        private func serve() {
            while true {
                let client = accept(fd, nil, nil)
                if client < 0 {
                    return
                }
                lock.lock()
                connections += 1
                lock.unlock()
                var timeout = timeval(tv_sec: 5, tv_usec: 0)
                setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))
                switch kind {
                    case .socks5:
                        socks5(client)
                    case .http:
                        http(client)
                }
                close(client)
            }
        }

        private func read(_ client: Int32, _ count: Int) -> [UInt8]? {
            var out = [UInt8](repeating: 0, count: count)
            var have = 0
            while have < count {
                let got = out.withUnsafeMutableBytes { Darwin.read(client, $0.baseAddress! + have, count - have) }
                if got <= 0 {
                    return nil
                }
                have += got
            }
            return out
        }

        private func write(_ client: Int32, _ bytes: [UInt8]) {
            _ = bytes.withUnsafeBytes { Darwin.write(client, $0.baseAddress!, bytes.count) }
        }

        private func socks5(_ client: Int32) {
            guard let greeting = read(client, 2), greeting[0] == 5, read(client, Int(greeting[1])) != nil else {
                note("socks5 bad greeting")
                return
            }
            write(client, [5, 0])
            guard let head = read(client, 4), head[0] == 5, head[1] == 1 else {
                note("socks5 bad request")
                return
            }
            switch head[3] {
                case 3:
                    guard let length = read(client, 1), let name = read(client, Int(length[0])),
                          let port = read(client, 2) else {
                        return
                    }
                    note("socks5 name \(String(decoding: name, as: UTF8.self)):\(Int(port[0]) << 8 | Int(port[1]))")
                case 1:
                    guard let ip = read(client, 4), let port = read(client, 2) else {
                        return
                    }
                    note("socks5 ipv4 \(ip.map(String.init).joined(separator: ".")):\(Int(port[0]) << 8 | Int(port[1]))")
                default:
                    guard let ip = read(client, 16), let port = read(client, 2) else {
                        return
                    }
                    note("socks5 ipv6 \(ip.count):\(Int(port[0]) << 8 | Int(port[1]))")
            }
            // Connection refused: nothing is reached through this proxy.
            write(client, [5, 5, 0, 1, 0, 0, 0, 0, 0, 0])
        }

        private func http(_ client: Int32) {
            var text = ""
            while !text.contains("\r\n\r\n") {
                guard let byte = read(client, 1) else {
                    break
                }
                text.append(Character(UnicodeScalar(byte[0])))
            }
            note(text.components(separatedBy: "\r\n").first ?? "")
            write(client, Array("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8))
        }
    }

    /// A port of 127.0.0.1 nobody listens on: a proxy that cannot carry anything.
    private func deadPort() throws -> UInt16 {
        let stub = try ProxyStub(.socks5)
        let port = stub.port
        stub.stop()
        return port
    }

    private func request(_ url: String) throws -> URLRequest {
        var request = URLRequest(url: try XCTUnwrap(URL(string: url)))
        request.httpMethod = "POST"
        request.httpBody = Data("{\"r\":\"0123456789abcdef0123456789abcdef\"}".utf8)
        request.timeoutInterval = 10
        return request
    }

    /// One call by `route`; its error, nil for an answer.
    private func call(_ request: URLRequest, route: KhandaqRelayRoute,
                      file: StaticString = #filePath, line: UInt = #line) -> (session: URLSession?, error: NSError?) {
        let done = expectation(description: "the call ends")
        var failure: NSError?
        let session = KhandaqPushWakeTransport.send(request, route: route, configuration: .ephemeral,
                                                    delegate: nil) { _, response, error in
            failure = error as NSError?
            if error == nil, response == nil {
                failure = NSError(domain: "WakeRouteTests", code: 0)
            }
            done.fulfill()
        }
        wait(for: [done], timeout: 30)
        return (session, failure)
    }

    // MARK: - The route of a core

    func testTheRouteIsTheCoresWay() throws {
        let configuration = OCTManagerConfiguration.default()
        XCTAssertEqual(KhandaqRelayRoute.route(of: configuration).kind, .direct)
        XCTAssertEqual(KhandaqRelayRoute.route(of: configuration).connectionProxyDictionary()?.count, 0)

        configuration.options.proxyType = .socks5
        configuration.options.proxyHost = "10.0.0.7"
        configuration.options.proxyPort = 9050
        let socks = KhandaqRelayRoute.route(of: configuration)
        XCTAssertEqual(socks.kind, .proxy)
        XCTAssertEqual(socks.proxyType, .socks5)
        XCTAssertEqual(socks.proxyHost, "10.0.0.7")
        XCTAssertEqual(socks.proxyPort, 9050)
        let socksSettings = try XCTUnwrap(socks.connectionProxyDictionary())
        XCTAssertEqual(socksSettings[kCFStreamPropertySOCKSProxyHost as String] as? String, "10.0.0.7")
        XCTAssertEqual(socksSettings[kCFStreamPropertySOCKSProxyPort as String] as? Int, 9050)
        XCTAssertEqual(socksSettings[kCFStreamPropertySOCKSVersion as String] as? String,
                       kCFStreamSocketSOCKSVersion5 as String)
        XCTAssertFalse(socks.description.contains("10.0.0.7") || socks.description.contains("9050"), socks.description)

        configuration.options.proxyType = .HTTP
        let http = KhandaqRelayRoute.route(of: configuration)
        XCTAssertEqual(http.proxyType, .HTTP)
        let httpSettings = try XCTUnwrap(http.connectionProxyDictionary())
        XCTAssertEqual(httpSettings["HTTPSProxy"] as? String, "10.0.0.7")
        XCTAssertEqual(httpSettings["HTTPSPort"] as? Int, 9050)
        XCTAssertEqual(httpSettings["HTTPSEnable"] as? Int, 1)

        configuration.networkHeld = true
        XCTAssertEqual(KhandaqRelayRoute.route(of: configuration).kind, .held)
        XCTAssertNil(KhandaqRelayRoute.route(of: configuration).connectionProxyDictionary())

        configuration.networkHeld = false
        configuration.options.proxyHost = ""
        XCTAssertEqual(KhandaqRelayRoute.route(of: configuration).kind, .held, "a proxy without an address carries nothing")
    }

    // MARK: - Through the proxy

    func testThroughASocks5ProxyTheProxyLooksTheRelayUp() throws {
        let stub = try ProxyStub(.socks5)
        defer { stub.stop() }
        let route = KhandaqRelayRoute.proxy(type: .socks5, host: "127.0.0.1", port: stub.port)
        let outcome = call(try request("https://push.khandaq.invalid/wake"), route: route)
        XCTAssertNotNil(outcome.error, "the proxy refused the CONNECT: no answer can come")
        XCTAssertFalse(stub.asked.isEmpty, "the call never came to the proxy")
        XCTAssertEqual(Set(stub.asked), ["socks5 name push.khandaq.invalid:443"],
                       "the name went to the proxy, unresolved, as SOCKS5 asks")
        XCTAssertNotEqual(outcome.error?.code, NSURLErrorCannotFindHost, "the device looked the name up itself")
    }

    func testThroughAnHTTPProxyTheRelayGoesInItsConnect() throws {
        let stub = try ProxyStub(.http)
        defer { stub.stop() }
        let route = KhandaqRelayRoute.proxy(type: .HTTP, host: "127.0.0.1", port: stub.port)
        let outcome = call(try request("https://push.khandaq.invalid/wake"), route: route)
        XCTAssertNotNil(outcome.error)
        XCTAssertFalse(stub.asked.isEmpty, "the call never came to the proxy")
        XCTAssertEqual(Set(stub.asked), ["CONNECT push.khandaq.invalid:443 HTTP/1.1"])
    }

    /// A proxy that cannot carry the call: no answer, and no direct call in its place (a direct call to a name under
    /// .invalid would end "cannot find host" after a lookup on the device).
    func testAProxyThatCannotCarryItIsNoDirectCall() throws {
        for type in [OCTToxProxyType.socks5, .HTTP] {
            let route = KhandaqRelayRoute.proxy(type: type, host: "127.0.0.1", port: try deadPort())
            let outcome = call(try request("https://push.khandaq.invalid/wake"), route: route)
            let error = try XCTUnwrap(outcome.error, "\(type.rawValue)")
            XCTAssertNotEqual(error.code, NSURLErrorCannotFindHost, "\(type.rawValue): it went direct")
            XCTAssertNotEqual(error.code, NSURLErrorDNSLookupFailed, "\(type.rawValue): it went direct")
        }
    }

    /// A held network sends nothing: no session, not a connection to the proxy, and the caller hears "no answer".
    func testAHeldNetworkSendsNothing() throws {
        let stub = try ProxyStub(.socks5)
        defer { stub.stop() }
        let outcome = call(try request("https://push.khandaq.invalid/wake"), route: .held())
        XCTAssertNil(outcome.session)
        XCTAssertEqual(outcome.error?.code, NSURLErrorNotConnectedToInternet)
        Thread.sleep(forTimeInterval: 0.3)
        XCTAssertEqual(stub.accepted, 0)
    }

    // MARK: - The callers

    /// The registrations of the app (KhandaqPush.postJSON) go by the route they are given.
    func testARegistrationGoesByItsRoute() throws {
        let stub = try ProxyStub(.socks5)
        defer { stub.stop() }
        let answered = expectation(description: "answered")
        var answer: [String: Any]? = ["unset": true]
        let session = KhandaqPush.postJSON("https://push.khandaq.invalid/register/challenge", ["token": "0123456789"],
                                           route: .proxy(type: .socks5, host: "127.0.0.1", port: stub.port)) {
            answer = $0
            answered.fulfill()
        }
        wait(for: [answered], timeout: 30)
        XCTAssertNotNil(session)
        XCTAssertNil(answer)
        XCTAssertEqual(Set(stub.asked), ["socks5 name push.khandaq.invalid:443"])
        let asked = stub.asked.count

        let held = expectation(description: "held")
        let none = KhandaqPush.postJSON("https://push.khandaq.invalid/register/challenge", ["token": "0123456789"],
                                        route: .held()) { response in
            XCTAssertNil(response)
            held.fulfill()
        }
        wait(for: [held], timeout: 10)
        XCTAssertNil(none, "a held network made a session")
        XCTAssertEqual(stub.asked.count, asked)
    }

    /// The wakes of a profile go the way of its manager's core (OCTSubmanagerChatsImpl relayRoute); a submanager whose
    /// data source cannot tell holds them.
    func testTheWakesOfAProfileGoTheWayOfItsCore() throws {
        final class Source: NSObject {
            let configuration: OCTManagerConfiguration?

            init(_ configuration: OCTManagerConfiguration?) {
                self.configuration = configuration
            }

            @objc func managerGetConfiguration() -> OCTManagerConfiguration? {
                return configuration
            }
        }
        let configuration = OCTManagerConfiguration.default()
        configuration.options.proxyType = .socks5
        configuration.options.proxyHost = "127.0.0.1"
        configuration.options.proxyPort = 9050
        let chats = OCTSubmanagerChatsImpl()
        let told = Source(configuration)
        chats.setValue(told, forKey: "dataSource")
        XCTAssertEqual(chats.relayRoute().kind, .proxy)
        XCTAssertEqual(chats.relayRoute().proxyPort, 9050)
        configuration.networkHeld = true
        XCTAssertEqual(chats.relayRoute().kind, .held)
        let silent = NSObject()
        chats.setValue(silent, forKey: "dataSource")
        XCTAssertEqual(chats.relayRoute().kind, .held, "a data source that cannot tell its route")
        withExtendedLifetime([told, silent]) {}
    }

    /// A real manager tells its chats submanager the configuration it started with (OCTManagerImpl
    /// managerGetConfiguration): its proxy, or held. Real cores in folders of the test's own, without UDP and the local
    /// network, never asked to bootstrap; the proxy is a port of 127.0.0.1 nobody listens on. The app's objects are
    /// reached by their selectors and keys (the bundle of the tests links a copy of objcTox of its own).
    func testTheChatsOfAManagerGoTheWayOfItsCore() throws {
        for held in [false, true] {
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("wake-route-manager-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            defer {
                try? FileManager.default.removeItem(at: folder)
            }
            let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
            configuration.options.udpEnabled = false
            configuration.options.localDiscoveryEnabled = false
            configuration.options.holePunchingEnabled = false
            configuration.options.proxyType = .socks5
            configuration.options.proxyHost = "127.0.0.1"
            configuration.options.proxyPort = try deadPort()
            configuration.networkHeld = held
            let made = expectation(description: "the manager")
            var manager: OCTManager?
            ToxFactory.createToxWithConfiguration(configuration, encryptPassword: "wake-route-test", successBlock: { created in
                manager = created
                made.fulfill()
            }, failureBlock: { error in
                XCTFail("no manager: \(error)")
                made.fulfill()
            })
            wait(for: [made], timeout: 60)
            let chats = try XCTUnwrap(manager?.chats as? NSObject)
            let route = try XCTUnwrap(chats.perform(NSSelectorFromString("relayRoute"))?.takeUnretainedValue() as? NSObject)
            XCTAssertEqual(route.value(forKey: "kind") as? Int, held ? KhandaqRelayRouteKind.held.rawValue
                                                                      : KhandaqRelayRouteKind.proxy.rawValue)
            if !held {
                XCTAssertEqual(route.value(forKey: "proxyHost") as? String, "127.0.0.1")
            }
            manager = nil
        }
    }

    /// The wake of the submanager (what triggerPushWithPreview sends) goes by its route.
    func testAWakeOfTheSubmanagerGoesByTheRoute() throws {
        final class Source: NSObject {
            let configuration: OCTManagerConfiguration

            init(_ configuration: OCTManagerConfiguration) {
                self.configuration = configuration
            }

            @objc func managerGetConfiguration() -> OCTManagerConfiguration? {
                return configuration
            }
        }
        let stub = try ProxyStub(.socks5)
        defer { stub.stop() }
        let configuration = OCTManagerConfiguration.default()
        configuration.options.proxyType = .socks5
        configuration.options.proxyHost = "127.0.0.1"
        configuration.options.proxyPort = stub.port
        let chats = OCTSubmanagerChatsImpl()
        let source = Source(configuration)
        chats.setValue(source, forKey: "dataSource")
        let done = expectation(description: "the wake ends")
        chats.sendWake(try request("https://push.khandaq.invalid/wake")) { _, _, _ in
            done.fulfill()
        }
        wait(for: [done], timeout: 30)
        XCTAssertFalse(stub.asked.isEmpty, "the wake never came to the proxy")
        XCTAssertEqual(Set(stub.asked), ["socks5 name push.khandaq.invalid:443"])
        withExtendedLifetime(source) {}
    }

    // MARK: - The relay of a Debug build (D1)

    /// The hooks of a walk are in Debug builds of objcTox only (the tests of this target are compiled without DEBUG).
    private func requireWalkHooks() throws {
        try XCTSkipUnless(KhandaqPushWakeTransport.responds(to: NSSelectorFromString("walkRequestFor:")),
                          "a Release build has no relay of a walk")
    }

    /// KHANDAQ_QA_WAKE_RELAY sends a call to the relay to the URL given, path kept; a call to any other host is left
    /// alone. Read in Debug builds only (scripts/check-ios-qa-hooks.py).
    func testADebugBuildTakesTheRelayOfTheWalk() throws {
        try requireWalkHooks()
        setenv("KHANDAQ_QA_WAKE_RELAY", "https://walk-relay.khandaq.invalid:8443/wake", 1)
        defer { unsetenv("KHANDAQ_QA_WAKE_RELAY") }
        let stub = try ProxyStub(.socks5)
        defer { stub.stop() }
        let route = KhandaqRelayRoute.proxy(type: .socks5, host: "127.0.0.1", port: stub.port)
        _ = call(try request("https://push.khandaq.org/register/challenge"), route: route)
        _ = call(try request("https://other.khandaq.invalid/wake"), route: route)
        XCTAssertEqual(Set(stub.asked), ["socks5 name walk-relay.khandaq.invalid:8443", "socks5 name other.khandaq.invalid:443"])
        XCTAssertFalse(stub.asked.contains { $0.contains("push.khandaq.org") })
    }

    /// The relay of a walk keeps the path of each call below its own /wake, takes only https, and leaves the calls to
    /// any other host as they are; without it nothing moves.
    func testTheRelayOfAWalkKeepsThePathOfEachCall() throws {
        try requireWalkHooks()
        func moved(_ url: String) throws -> String? {
            return KhandaqPushWakeTransport.walkRequest(for: try request(url)).url?.absoluteString
        }
        setenv("KHANDAQ_QA_WAKE_RELAY", "https://127.0.0.1:8443/wake", 1)
        defer { unsetenv("KHANDAQ_QA_WAKE_RELAY") }
        XCTAssertEqual(try moved("https://push.khandaq.org/wake"), "https://127.0.0.1:8443/wake")
        XCTAssertEqual(try moved("https://push.khandaq.org/register/confirm"), "https://127.0.0.1:8443/register/confirm")
        XCTAssertEqual(try moved("https://other.khandaq.invalid/wake"), "https://other.khandaq.invalid/wake")
        setenv("KHANDAQ_QA_WAKE_RELAY", "http://127.0.0.1:8443/wake", 1)
        XCTAssertEqual(try moved("https://push.khandaq.org/wake"), "https://push.khandaq.org/wake", "a walk over plain HTTP")
        unsetenv("KHANDAQ_QA_WAKE_RELAY")
        XCTAssertEqual(try moved("https://push.khandaq.org/wake"), "https://push.khandaq.org/wake")
    }

    /// KHANDAQ_QA_WAKE_ANCHORS: the certificates of a PEM file (here the relay's own ISRG Root X2, twice), none without
    /// one.
    func testTheAnchorsOfAWalkComeFromItsPEMFile() throws {
        try requireWalkHooks()
        let body = [
            "MIICGzCCAaGgAwIBAgIQQdKd0XLq7qeAwSxs6S+HUjAKBggqhkjOPQQDAzBPMQsw",
            "CQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2gg",
            "R3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMjAeFw0yMDA5MDQwMDAwMDBaFw00",
            "MDA5MTcxNjAwMDBaME8xCzAJBgNVBAYTAlVTMSkwJwYDVQQKEyBJbnRlcm5ldCBT",
            "ZWN1cml0eSBSZXNlYXJjaCBHcm91cDEVMBMGA1UEAxMMSVNSRyBSb290IFgyMHYw",
            "EAYHKoZIzj0CAQYFK4EEACIDYgAEzZvVn4CDCuwJSvMWSj5cz3es3mcFDR0HttwW",
            "+1qLFNvicWDEukWVEYmO6gbf9yoWHKS5xcUy4APgHoIYOIvXRdgKam7mAHf7AlF9",
            "ItgKbppbd9/w+kHsOdx1ymgHDB/qo0IwQDAOBgNVHQ8BAf8EBAMCAQYwDwYDVR0T",
            "AQH/BAUwAwEB/zAdBgNVHQ4EFgQUfEKWrt5LSDv6kviejM9ti6lyN5UwCgYIKoZI",
            "zj0EAwMDaAAwZQIwe3lORlCEwkSHRhtFcP9Ymd70/aTSVaYgLXTWNLxBo1BfASdW",
            "tL4ndQavEi51mI38AjEAi/V3bNTIZargCyzuFJ0nN6T5U6VR5CmD1/iQMVtCnwr1",
            "/q4AaOeMSQ+2b1tbFfLn",
        ].joined(separator: "\n")
        let pem = "-----BEGIN CERTIFICATE-----\n\(body)\n-----END CERTIFICATE-----\n"
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("walk-ca-\(UUID().uuidString).pem")
        try (pem + "junk between\n" + pem).write(to: file, atomically: true, encoding: .utf8)
        defer {
            try? FileManager.default.removeItem(at: file)
            unsetenv("KHANDAQ_QA_WAKE_ANCHORS")
        }
        XCTAssertNil(KhandaqPushWakeTransport.walkAnchors())
        setenv("KHANDAQ_QA_WAKE_ANCHORS", file.path, 1)
        XCTAssertEqual(KhandaqPushWakeTransport.walkAnchors()?.count, 2)
        setenv("KHANDAQ_QA_WAKE_ANCHORS", file.path + ".missing", 1)
        XCTAssertNil(KhandaqPushWakeTransport.walkAnchors())
    }
}
