// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 15): the update check of the iPhone end to end, headless (docs/UPDATES.md sections 4 to 7): a URLProtocol
 stub in place of khandaq.org, a throwaway key in place of the release key, a clock, the work and the main queue run in
 place, a UserDefaults suite and a folder of the test's own. What it holds: only a manifest signed by the key is read
 and kept; a file changed on the disk, or older than one verified before, is dropped; offline nothing is sent; when the
 check fails nothing blocks the app, and a minimum known only from a fetch older than 7 days, or from one ahead of the
 clock, never does; a check runs only when it is due, and the window keeps to Later, to once a run and to the rollout.
 The request has three fixed headers and If-Modified-Since the serial held, follows no redirect and reads no body over
 its limit. No request leaves the device.
 */
final class UpdateCheckTests: XCTestCase {
    private static let now: Int64 = 1_796_183_600
    private static let serial: Int64 = 1_796_180_000
    private static let manifestURL = URL(string: "https://updates.test/khandaq-update.json")!
    private static let signatureURL = URL(string: "https://updates.test/khandaq-update.json.sig")!
    private static let required = ",\"minimum\":{\"build\":143035,\"reason\":\"security\"}"
    /// Host and Connection come with HTTP itself; nothing else may be sent.
    private static let allowedHeaders: Set<String> = ["host", "connection", "user-agent", "accept-language",
                                                      "accept-encoding", "if-modified-since"]

    private var suiteName = ""
    private var defaults: UserDefaults!
    private var folder: URL!
    private var signer: UpdateTestSigner!
    private var clock = UpdateCheckTests.now
    private var online = true
    private var inFront = true
    /// KHANDAQ (NET-02): the way the requests go, as the settings would give it; and the last session the check made.
    private var route: UpdateFetch.Route = .direct
    private var lastConfiguration: URLSessionConfiguration?
    /// The checks scheduled and not cancelled, in the order they were.
    private var tasks: [(id: Int, delay: TimeInterval, run: () -> Void)] = []
    private var nextTask = 0
    private var changes = 0

    override func setUpWithError() throws {
        try super.setUpWithError()
        suiteName = "update-test-" + UUID().uuidString
        defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(suiteName, isDirectory: true)
        signer = UpdateTestSigner()
        UpdateStub.reset()
    }

    override func tearDownWithError() throws {
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: folder)
        UpdateStub.reset()
        try super.tearDownWithError()
    }

    // MARK: - The engine of the test

    private var cacheDirectory: URL {
        return folder.appendingPathComponent(UpdateState.cacheDirectoryName, isDirectory: true)
    }

    private func state() -> UpdateState {
        return UpdateState(defaults: defaults, cacheDirectory: cacheDirectory)
    }

    private static func stubConfiguration(timeout: TimeInterval) -> URLSessionConfiguration {
        let configuration = UpdateFetch.configuration(timeout: timeout)
        configuration.protocolClasses = [UpdateStub.self]
        return configuration
    }

    private func setup(_ channel: String?) -> UpdateCheck.Setup {
        var setup = UpdateCheck.Setup()
        setup.manifestURL = UpdateCheckTests.manifestURL
        setup.signatureURL = UpdateCheckTests.signatureURL
        setup.keys = [signer.publicKey]
        setup.channel = channel
        setup.running = "143030"
        setup.os = "18.0.0"
        setup.timeout = 2
        setup.configuration = { [unowned self] in
            let configuration = UpdateCheckTests.stubConfiguration(timeout: 2)
            self.lastConfiguration = configuration
            return configuration
        }
        setup.route = { [unowned self] in
            return self.route
        }
        setup.clock = { [unowned self] in
            return self.clock
        }
        setup.work = { block in
            block()
        }
        setup.main = { block in
            block()
        }
        setup.schedule = { [unowned self] delay, block in
            self.nextTask += 1
            let id = self.nextTask
            self.tasks.append((id: id, delay: delay, run: block))
            return { [unowned self] in
                self.tasks.removeAll { $0.id == id }
            }
        }
        setup.online = { [unowned self] in
            return self.online
        }
        setup.inFront = { [unowned self] in
            return self.inFront
        }
        setup.random = {
            return 0.37
        }
        return setup
    }

    private func check(_ channel: String? = UpdatePolicy.testFlight) -> UpdateCheck {
        let made = UpdateCheck(state: state(), setup: setup(channel))
        made.addListener { [unowned self] _ in
            self.changes += 1
        }
        return made
    }

    /// The checks scheduled and not cancelled.
    private var pending: [(id: Int, delay: TimeInterval, run: () -> Void)] {
        return tasks
    }

    /// Runs the first check scheduled, as the main queue would once its delay is over.
    private func runScheduled() {
        let task = tasks.removeFirst()
        task.run()
    }

    /// A manifest of the shape the release writes, with one iOS entry.
    private static func manifest(_ serial: Int64, _ channel: String = UpdatePolicy.testFlight, build: Int64 = 143040,
                                 extra: String = "", rollout: Int = 100) -> Data {
        var text = "{\"enabled\":true,\"platforms\":{\"ios\":{\"channels\":{\"" + channel + "\":{\"build\":\(build),"
        text += "\"kind\":\"regular\",\"notes\":{\"en\":\"Fixes.\",\"ru\":\"Исправления.\"},"
        text += "\"released\":\"2026-12-02\",\"remindHours\":72,\"rollout\":\(rollout),\"version\":\"1.4.35\"" + extra
        text += "}},\"enabled\":true}},\"schema\":\"khandaq-update/2\",\"serial\":\(serial)}\n"
        return Data(text.utf8)
    }

    private func serveSigned(_ manifest: Data) {
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 200, body: manifest))
        UpdateStub.answer("/khandaq-update.json.sig",
                          UpdateStub.Reply(status: 200, body: signer.sign(manifest, namespace: UpdatePolicy.namespace)))
    }

    private func serve(_ manifest: Data, signature: Data) {
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 200, body: manifest))
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 200, body: signature))
    }

    // MARK: - What is read and kept

    func testKeepsAManifestSignedByTheKeyAndReadsItAgainAtTheNextStart() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let first = check()
        first.checkNow()
        XCTAssertEqual(first.status, .available)
        XCTAssertEqual(first.decide(busy: false, manual: false).action, .prompt)
        XCTAssertEqual(state().serial(), UpdateCheckTests.serial)
        XCTAssertEqual(state().lastCheck(), UpdateCheckTests.now)
        XCTAssertEqual(state().seen(UpdatePolicy.testFlight), "143040")
        XCTAssertTrue(state().hasCache())
        XCTAssertGreaterThan(changes, 0)

        let next = check()
        XCTAssertNil(next.entry())
        next.restore()
        let entry = try XCTUnwrap(next.entry())
        XCTAssertEqual(entry.version, "1.4.35")
        XCTAssertEqual(entry.axis, [143040])
        XCTAssertEqual(next.decide(busy: false, manual: false).action, .prompt)
        XCTAssertEqual(next.status, .available)
    }

    func testReadsNothingSignedByAnotherKeyOrInAnotherNamespaceOrChanged() {
        let body = UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required)
        serve(body, signature: UpdateTestSigner().sign(body, namespace: UpdatePolicy.namespace))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.status, .failed)
        XCTAssertNil(check.entry())
        XCTAssertEqual(check.decide(busy: false, manual: false).action, UpdateAction.none)

        serve(body, signature: signer.sign(body, namespace: "khandaq-desktop-update"))
        clock += UpdateCheck.daySeconds
        check.checkNow()
        XCTAssertNil(check.entry())

        var changed = [UInt8](body)
        // The last digit of the serial.
        changed[changed.count - 3] = UInt8(ascii: "1")
        serve(Data(changed), signature: signer.sign(body, namespace: UpdatePolicy.namespace))
        clock += UpdateCheck.daySeconds
        check.checkNow()
        XCTAssertNil(check.entry())

        XCTAssertFalse(state().hasCache(), "nothing of it is kept")
        XCTAssertEqual(state().serial(), 0)
        XCTAssertNil(state().lastCheck())
    }

    func testDropsAKeptFileChangedOnTheDisk() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        check().checkNow()
        let kept = cacheDirectory.appendingPathComponent(UpdateState.cacheName)
        let text = try XCTUnwrap(String(data: try Data(contentsOf: kept), encoding: .utf8))
        try Data(text.replacingOccurrences(of: "143040", with: "143041").utf8).write(to: kept)

        let next = check()
        next.restore()
        XCTAssertNil(next.entry())
        XCTAssertEqual(next.decide(busy: false, manual: false).action, UpdateAction.none)
        XCTAssertFalse(state().hasCache())
    }

    func testDropsAKeptFileWithoutItsSignature() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        check().checkNow()
        try FileManager.default.removeItem(at: cacheDirectory.appendingPathComponent(UpdateState.cacheSignatureName))
        let next = check()
        next.restore()
        XCTAssertNil(next.entry())
        XCTAssertFalse(state().hasCache())
    }

    func testRefusesASignedManifestOlderThanOneVerifiedBefore() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.checkNow()
        // Served again later by a stale cache, or by whoever would keep the phone from hearing of a newer release.
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial - 1, build: 143090))
        clock += UpdateCheck.daySeconds
        check.checkNow()
        XCTAssertEqual(check.status, .failed)
        XCTAssertEqual(try XCTUnwrap(check.entry()).axis, [143040])
        XCTAssertEqual(state().serial(), UpdateCheckTests.serial)

        // A kept file below the serial verified before is dropped at the next start.
        let older = UpdateCheckTests.manifest(UpdateCheckTests.serial - 1)
        XCTAssertTrue(state().writeCache(manifest: older, signature: signer.sign(older, namespace: UpdatePolicy.namespace)))
        let next = self.check()
        next.restore()
        XCTAssertNil(next.entry())
        XCTAssertFalse(state().hasCache())
    }

    func testNeverOffersLessThanTheHighestBuildSeen() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, build: 143050))
        let check = self.check()
        check.checkNow()
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial + 10, build: 143040))
        check.checkNow()
        XCTAssertEqual(state().seen(UpdatePolicy.testFlight), "143050")
        XCTAssertEqual(check.decide(busy: false, manual: true).why, "older-than-seen")
    }

    func testAsksIfModifiedSinceTheSerialHeldAndKeepsTheFileOn304() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.checkNow()
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 304, body: nil))
        clock += UpdateCheck.daySeconds
        check.checkNow()
        let seen = UpdateStub.seen()
        XCTAssertEqual(seen.count, 3)
        XCTAssertNil(UpdateCheckTests.header(seen[0], "If-Modified-Since"), "nothing held, nothing asked")
        XCTAssertNil(UpdateCheckTests.header(seen[1], "If-Modified-Since"), "the signature is never conditional")
        XCTAssertEqual(UpdateCheckTests.header(seen[2], "If-Modified-Since"), UpdateFetch.httpDate(UpdateCheckTests.serial))
        XCTAssertEqual(check.status, .available)
        XCTAssertEqual(state().lastCheck(), UpdateCheckTests.now + UpdateCheck.daySeconds)
    }

    func testSendsThreeFixedHeadersAndNothingOfThePhone() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        check().checkNow()
        let seen = UpdateStub.seen()
        XCTAssertEqual(seen.map { $0.url?.path ?? "" }, ["/khandaq-update.json", "/khandaq-update.json.sig"])
        for request in seen {
            XCTAssertEqual(request.httpMethod, "GET")
            XCTAssertNil(request.url?.query, "no query")
            XCTAssertNil(request.httpBody)
            XCTAssertEqual(UpdateCheckTests.header(request, "User-Agent"), "Khandaq")
            XCTAssertEqual(UpdateCheckTests.header(request, "Accept-Language"), "*")
            XCTAssertEqual(UpdateCheckTests.header(request, "Accept-Encoding"), "identity")
            let names = Set((request.allHTTPHeaderFields ?? [:]).keys.map { $0.lowercased() })
            XCTAssertEqual(names.subtracting(UpdateCheckTests.allowedHeaders), [], "\(names)")
        }
    }

    func testTheSessionKeepsNoCookieNoCacheAndNoCredential() {
        let configuration = UpdateFetch.configuration(timeout: 30)
        XCTAssertNil(configuration.httpCookieStorage)
        XCTAssertFalse(configuration.httpShouldSetCookies)
        XCTAssertEqual(configuration.httpCookieAcceptPolicy, .never)
        XCTAssertNil(configuration.urlCache)
        XCTAssertNil(configuration.urlCredentialStorage)
        XCTAssertEqual(configuration.requestCachePolicy, .reloadIgnoringLocalAndRemoteCacheData)
        XCTAssertEqual(configuration.timeoutIntervalForRequest, 30)
        XCTAssertTrue((configuration.httpAdditionalHeaders ?? [:]).isEmpty)
        XCTAssertEqual(UpdateFetch.timeout, 30)
    }

    func testWritesTheHttpDateInEnglish() {
        XCTAssertEqual(UpdateFetch.httpDate(0), "Thu, 01 Jan 1970 00:00:00 GMT")
        XCTAssertEqual(UpdateFetch.httpDate(784_111_777), "Sun, 06 Nov 1994 08:49:37 GMT")
        XCTAssertEqual(UpdateFetch.httpDate(951_782_400), "Tue, 29 Feb 2000 00:00:00 GMT")
    }

    // MARK: - The request alone

    private func fetch(_ cachedSerial: Int64, timeout: TimeInterval = 2) -> UpdateFetch.Outcome {
        return UpdateFetch.fetch(manifestURL: UpdateCheckTests.manifestURL, signatureURL: UpdateCheckTests.signatureURL,
                                 cachedSerial: cachedSerial,
                                 configuration: UpdateCheckTests.stubConfiguration(timeout: timeout), timeout: timeout)
    }

    private static let smallManifest = Data("{\"schema\": \"khandaq-update/2\"}\n".utf8)
    private static let smallSignature = Data("-----BEGIN SSH SIGNATURE-----\n".utf8)

    func testTakesA304ForNothingHeldAsAFailure() {
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 304, body: nil))
        XCTAssertEqual(fetch(0).kind, .failed)
        let unchanged = fetch(784_111_777)
        XCTAssertEqual(unchanged.kind, .unchanged)
        XCTAssertEqual(UpdateStub.seen().map { $0.url?.path ?? "" }, ["/khandaq-update.json", "/khandaq-update.json"],
                       "no signature with 304")
    }

    func testFailsOnAnythingButTwoHundred() {
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallSignature))
        for status in [204, 404, 500, 503] {
            UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: status, body: UpdateCheckTests.smallManifest))
            XCTAssertEqual(fetch(0).kind, .failed, "status \(status)")
        }
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallManifest))
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 404, body: nil))
        XCTAssertEqual(fetch(0).kind, .failed, "without the signature")
    }

    func testFollowsNoRedirect() throws {
        var redirect = UpdateStub.Reply(status: 302, body: nil)
        redirect.location = URL(string: "https://updates.test/elsewhere")
        UpdateStub.answer("/khandaq-update.json", redirect)
        UpdateStub.answer("/elsewhere", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallManifest))
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallSignature))
        XCTAssertEqual(fetch(0).kind, .failed)
        XCTAssertFalse(UpdateStub.seen().contains { $0.url?.path == "/elsewhere" }, "the redirect is not followed")

        // The delegate itself answers every redirect with nil.
        let loader = UpdateFetch.Loader(limit: UpdatePolicy.manifestLimit)
        let session = URLSession(configuration: UpdateFetch.configuration())
        defer {
            session.invalidateAndCancel()
        }
        let task = session.dataTask(with: UpdateCheckTests.manifestURL)
        let response = try XCTUnwrap(HTTPURLResponse(url: UpdateCheckTests.manifestURL, statusCode: 301,
                                                     httpVersion: "HTTP/1.1",
                                                     headerFields: ["Location": "https://elsewhere.test/"]))
        var answered = false
        var followed: URLRequest?
        loader.urlSession(session, task: task, willPerformHTTPRedirection: response,
                          newRequest: URLRequest(url: try XCTUnwrap(URL(string: "https://elsewhere.test/")))) { next in
            answered = true
            followed = next
        }
        XCTAssertTrue(answered)
        XCTAssertNil(followed)
    }

    func testReadsNoMoreThanTheLimits() {
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallSignature))
        UpdateStub.answer("/khandaq-update.json",
                          UpdateStub.Reply(status: 200, body: Data(count: UpdatePolicy.manifestLimit)))
        XCTAssertEqual(fetch(0).kind, .fetched, "the limit itself")

        UpdateStub.answer("/khandaq-update.json",
                          UpdateStub.Reply(status: 200, body: Data(count: UpdatePolicy.manifestLimit + 1)))
        XCTAssertEqual(fetch(0).kind, .failed, "announced over")

        var unannounced = UpdateStub.Reply(status: 200, body: Data(count: UpdatePolicy.manifestLimit + 1))
        unannounced.announcesLength = false
        UpdateStub.answer("/khandaq-update.json", unannounced)
        XCTAssertEqual(fetch(0).kind, .failed, "grown over")

        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 200, body: UpdateCheckTests.smallManifest))
        UpdateStub.answer("/khandaq-update.json.sig",
                          UpdateStub.Reply(status: 200, body: Data(count: UpdatePolicy.signatureLimit + 1)))
        XCTAssertEqual(fetch(0).kind, .failed, "a signature over its limit")
    }

    func testFailsWhenNothingAnswers() {
        // No answer is set: the stub fails the request as a host that cannot be reached.
        XCTAssertEqual(fetch(0).kind, .failed)
    }

    // MARK: - Nothing sent

    func testSendsNothingOfflineAndCountsNeitherSuccessNorFailure() {
        online = false
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.foreground()
        XCTAssertEqual(pending.count, 1)
        runScheduled()
        XCTAssertEqual(check.status, .idle, "an automatic check says nothing")
        check.checkNow()
        XCTAssertTrue(UpdateStub.seen().isEmpty)
        XCTAssertEqual(check.status, .offline, "the button says there is no network")
        XCTAssertTrue(check.due(), "still due once the network is back")
        XCTAssertNil(state().lastCheck())
        XCTAssertNil(state().failedAt(), "no wait of a failure")
        XCTAssertEqual(state().retryAfter(), 0)
    }

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 49): a proxy switched on that cannot be used holds the network. A check,
    /// automatic or by hand, sends nothing at all, never around the proxy, and keeps no wait of a failure, as nothing was
    /// sent; About says it failed, as on the desktop and Android. The fetch itself sends nothing by that route either.
    func testAProxyThatCannotBeUsedSendsNothingAndKeepsNoWait() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        route = .held
        let check = self.check()
        check.foreground()
        XCTAssertEqual(pending.count, 1)
        runScheduled()
        XCTAssertTrue(UpdateStub.seen().isEmpty, "an automatic check went around the proxy")
        check.checkNow()
        XCTAssertTrue(UpdateStub.seen().isEmpty, "Check for updates went around the proxy")
        XCTAssertEqual(check.status, .failed)
        XCTAssertFalse(check.isChecking)
        XCTAssertNil(lastConfiguration, "a session was made")
        XCTAssertNil(state().lastCheck())
        XCTAssertNil(state().failedAt(), "no wait of a failure: nothing was sent")
        XCTAssertTrue(check.due(), "still due once the proxy can be used")

        let fetched = UpdateFetch.fetch(manifestURL: UpdateCheckTests.manifestURL, signatureURL: UpdateCheckTests.signatureURL,
                                        cachedSerial: 0, configuration: UpdateCheckTests.stubConfiguration(timeout: 2),
                                        timeout: 2, route: .held)
        XCTAssertEqual(fetched.kind, .failed)
        XCTAssertTrue(UpdateStub.seen().isEmpty, "the fetch went around the proxy")

        // The proxy fixed, the next check goes.
        route = .direct
        check.checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 2)
        XCTAssertEqual(check.status, .available)
    }

    /// KHANDAQ (NET-02): the requests of a check go through the own proxy, of the type set: the session the check makes
    /// carries it (UpdateProxyRouteTests shows the proxy then gets the name of the host).
    func testTheRequestsOfACheckGoThroughTheProxy() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        route = .proxy(OwnProxy(host: "127.0.0.1", port: 9050, kind: .socks5))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 2)
        let socks = try XCTUnwrap(lastConfiguration?.connectionProxyDictionary, "the session goes around the proxy")
        XCTAssertEqual(socks[kCFStreamPropertySOCKSProxyHost as String] as? String, "127.0.0.1")
        XCTAssertEqual(socks[kCFStreamPropertySOCKSProxyPort as String] as? Int, 9050)

        route = .proxy(OwnProxy(host: "::1", port: 8080, kind: .http))
        check.checkNow()
        let http = try XCTUnwrap(lastConfiguration?.connectionProxyDictionary, "the session goes around the proxy")
        XCTAssertEqual(http["HTTPSProxy"] as? String, "::1")
        XCTAssertEqual(http["HTTPSPort"] as? Int, 8080)
        XCTAssertNil(http[kCFStreamPropertySOCKSProxyHost as String])
    }

    func testACopyWithoutAChannelNeverChecks() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check(nil)
        XCTAssertFalse(check.supported)
        check.foreground()
        check.checkNow()
        XCTAssertTrue(tasks.isEmpty)
        XCTAssertTrue(UpdateStub.seen().isEmpty)
        XCTAssertFalse(state().hasCache())
    }

    // MARK: - Nothing blocks when anything fails

    func testAFailedCheckBlocksNothing() {
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 500, body: nil))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.status, .failed)
        XCTAssertEqual(check.decide(busy: false, manual: false).action, UpdateAction.none)
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 200, body: Data("{not json".utf8)))
        UpdateStub.answer("/khandaq-update.json.sig", UpdateStub.Reply(status: 200, body: Data("x".utf8)))
        check.checkNow()
        XCTAssertEqual(check.decide(busy: false, manual: false).action, UpdateAction.none)
    }

    func testAMinimumBlocksOnlyFromAFetchOfTheLastSevenDays() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .required)
        let busy = check.decide(busy: true, manual: false)
        XCTAssertEqual(busy.action, .badge, "never over a call or a recording")
        XCTAssertEqual(busy.why, "required-busy")

        // The server goes away: every check after fails, and in 7 days the minimum asks without blocking.
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 503, body: nil))
        clock += 7 * UpdateCheck.daySeconds + 1
        check.checkNow()
        XCTAssertEqual(check.status, .failed)
        let stale = check.decide(busy: false, manual: false)
        XCTAssertNotEqual(stale.action, .required)
        XCTAssertEqual(stale.kind, UpdatePolicy.important)

        // A restart reads the kept file and its fetch time, and does not block either.
        let next = self.check()
        next.restore()
        XCTAssertNotNil(next.entry())
        XCTAssertNotEqual(next.decide(busy: false, manual: false).action, .required)
    }

    func testAMinimumFetchedAheadOfTheClockDoesNotBlock() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .required)
        // The clock set back by a day: the fetch is in the future.
        clock -= UpdateCheck.daySeconds
        XCTAssertNotEqual(check.decide(busy: false, manual: false).action, .required)
        // Within the skew of 5 minutes it still blocks.
        clock = UpdateCheckTests.now - 200
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .required)
    }

    // MARK: - When

    func testChecksAfterTheStartAndAfterAReturnOnlyWhenDue() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.foreground()
        XCTAssertEqual(pending.count, 1)
        XCTAssertTrue(pending[0].delay >= 60 && pending[0].delay <= 180, "\(pending[0].delay)")
        XCTAssertTrue(UpdateStub.seen().isEmpty, "nothing at once")
        runScheduled()
        XCTAssertEqual(UpdateStub.seen().count, 2)

        check.foreground()
        XCTAssertTrue(pending.isEmpty, "a day has not passed")
        clock += UpdateCheck.daySeconds
        check.foreground()
        XCTAssertEqual(pending.count, 1)
        XCTAssertTrue(pending[0].delay >= 3 && pending[0].delay <= 10, "\(pending[0].delay)")

        // Away again before it ran: it waits for the return.
        inFront = false
        runScheduled()
        XCTAssertEqual(UpdateStub.seen().count, 2)
    }

    func testTheStartChecksOnlyWhenDueAsAReturnDoes() {
        // The phones' start obeys the rule of a return (docs/UPDATES.md section 6): a check went through an hour ago.
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        check().checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 2)
        clock += 3600
        let restarted = check()
        restarted.foreground()
        XCTAssertTrue(pending.isEmpty, "not due at this start")

        // A day later the next start schedules its check 60 to 180 s on.
        clock += UpdateCheck.daySeconds
        let later = check()
        later.foreground()
        XCTAssertEqual(pending.count, 1)
        XCTAssertTrue(pending[0].delay >= 60 && pending[0].delay <= 180, "\(pending[0].delay)")
        // A check that went through meanwhile (by hand) makes the scheduled one not due: it sends nothing.
        later.checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 4)
        runScheduled()
        XCTAssertEqual(UpdateStub.seen().count, 4)
    }

    func testAFailureIsKeptAcrossStarts() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        check().checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 2)

        clock += UpdateCheck.daySeconds
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 500, body: nil))
        check().checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 3)
        XCTAssertEqual(state().failedAt(), clock)
        // The process starts again: the wait after the failure holds across the start.
        clock += UpdateCheck.retrySeconds * 7 / 10 - 60
        check().foreground()
        XCTAssertTrue(pending.isEmpty, "a start before 70 % of 6 h after a failure")
        clock += UpdateCheck.retrySeconds * 6 / 10 + 120
        check().foreground()
        XCTAssertEqual(pending.count, 1, "by 130 % of 6 h")
        XCTAssertTrue(pending[0].delay >= 60 && pending[0].delay <= 180, "\(pending[0].delay)")

        // A check that goes through forgets the failure.
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial + 1))
        check().checkNow()
        XCTAssertNil(state().failedAt())
        XCTAssertEqual(state().retryAfter(), 0)
    }

    func testTheSwitchStopsTheAutomaticChecksButNotTheButton() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        XCTAssertTrue(check.auto, "on by default")
        check.auto = false
        check.foreground()
        XCTAssertTrue(pending.isEmpty)
        check.checkNow()
        XCTAssertEqual(UpdateStub.seen().count, 2)
        XCTAssertTrue(state().hasCache())
        XCTAssertFalse(state().auto)
    }

    func testTurningTheSwitchOffCancelsTheCheckScheduled() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.foreground()
        XCTAssertEqual(pending.count, 1)
        check.auto = false
        XCTAssertTrue(pending.isEmpty)
    }

    func testTriesAgainSixHoursOrSoAfterAFailure() {
        UpdateStub.answer("/khandaq-update.json", UpdateStub.Reply(status: 500, body: nil))
        let check = self.check()
        check.checkNow()
        XCTAssertFalse(check.due())
        clock += UpdateCheck.retrySeconds * 7 / 10 - 60
        XCTAssertFalse(check.due(), "not before 70 % of 6 h")
        clock += UpdateCheck.retrySeconds * 6 / 10 + 120
        XCTAssertTrue(check.due(), "by 130 % of 6 h")
        XCTAssertNil(state().lastCheck(), "a failure is not a check that went through")
    }

    // MARK: - The window

    func testBusyTurnsRequiredIntoABadge() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.decide(busy: true, manual: false), UpdateDecision(.badge, "required-busy", kind: nil,
                                                                                reason: "security"))
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .required)
    }

    func testLaterAndOnceARunHoldTheWindow() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .prompt)
        check.later(kind: UpdatePolicy.regular)
        XCTAssertEqual(check.decide(busy: false, manual: false).why, "later")
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .badge)
        XCTAssertEqual(check.decide(busy: false, manual: true).action, .prompt, "the button shows it all the same")
        XCTAssertEqual(state().later(UpdatePolicy.testFlight),
                       "143040 \(UpdateCheckTests.now + 72 * 3600)")
        clock += 72 * 3600
        XCTAssertEqual(check.decide(busy: false, manual: false).action, .prompt)
        check.markShown()
        XCTAssertEqual(check.decide(busy: false, manual: false).why, "session")
        XCTAssertEqual(check.decide(busy: true, manual: false).why, "busy")
    }

    func testAPausedRolloutOffersOnlyToTheButton() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, rollout: 0))
        let check = self.check()
        check.checkNow()
        XCTAssertEqual(check.decide(busy: false, manual: false).why, "rollout")
        XCTAssertEqual(check.decide(busy: false, manual: true).action, .prompt)
        XCTAssertTrue(check.hasOffer)
    }

    func testOffersNothingOnTheOtherChannel() {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, UpdatePolicy.appStore))
        let check = self.check(UpdatePolicy.testFlight)
        check.checkNow()
        XCTAssertEqual(check.status, .latest)
        XCTAssertEqual(check.decide(busy: false, manual: true).why, "no-entry")
        XCTAssertFalse(check.hasOffer)
    }

    // MARK: - The channel of this copy, and busy

    func testTheChannelComesFromTheReceipt() {
        let folder = URL(fileURLWithPath: "/private/var/containers/Bundle/Application/X/Khandaq.app/StoreKit",
                         isDirectory: true)
        let sandbox = folder.appendingPathComponent("sandboxReceipt")
        let production = folder.appendingPathComponent("receipt")
        let present: (URL) -> Bool = { _ in true }
        let absent: (URL) -> Bool = { _ in false }
        XCTAssertEqual(UpdateFlow.channel(debug: false, receiptURL: sandbox, receiptExists: present, build: "143031"),
                       UpdatePolicy.testFlight)
        XCTAssertEqual(UpdateFlow.channel(debug: false, receiptURL: production, receiptExists: present, build: "143006"),
                       UpdatePolicy.appStore)
        XCTAssertNil(UpdateFlow.channel(debug: true, receiptURL: production, receiptExists: present, build: "143006"),
                     "a debug or Simulator build never checks")
        XCTAssertNil(UpdateFlow.channel(debug: false, receiptURL: sandbox, receiptExists: absent, build: "143031"),
                     "an Xcode or ad hoc copy has no receipt")
        XCTAssertNil(UpdateFlow.channel(debug: false, receiptURL: nil, receiptExists: present, build: "143031"))
        XCTAssertNil(UpdateFlow.channel(debug: false, receiptURL: production, receiptExists: present, build: "1.4.35"))
        XCTAssertNil(UpdateFlow.channel(debug: false, receiptURL: folder.appendingPathComponent("other"),
                                        receiptExists: present, build: "143031"))
    }

    func testUpdateOpensOnlyTheAddressesCompiledIn() {
        XCTAssertEqual(UpdateCheck.appStoreURL.absoluteString, "https://apps.apple.com/app/id6778094710",
                       "the App Store page without a country: the store picks the person's own")
        XCTAssertEqual(UpdateCheck.testFlightURL.absoluteString, "itms-beta://beta.itunes.apple.com/v1/app/6778094710")
    }

    func testAFileMovesWhileItsProgressIsRecent() {
        XCTAssertFalse(UpdateBusy.recent(nil, 1000))
        XCTAssertTrue(UpdateBusy.recent(1000, 1000))
        XCTAssertTrue(UpdateBusy.recent(1000, 1007.9))
        XCTAssertFalse(UpdateBusy.recent(1000, 1008))
        XCTAssertFalse(UpdateBusy.recent(1000, 990), "a clock set back by more than 8 s")
    }

    func testTheSeedIsKeptAndIs32Bytes() {
        let first = state().seed()
        XCTAssertEqual(first.count, UpdateState.seedSize)
        XCTAssertEqual(state().seed(), first)
        XCTAssertNotEqual(first, [UInt8](repeating: 0, count: UpdateState.seedSize))
    }

    // MARK: - Busy, the window and Update

    func testACallARecordingOrAMovingFileHoldsTheUpdate() {
        XCTAssertFalse(UpdateBusy.held(UpdateBusy.Facts()))
        let each: [WritableKeyPath<UpdateBusy.Facts, Bool>] = [\.inCall, \.recording, \.filesMoving, \.locked,
                                                                \.noProfile]
        for fact in each {
            var facts = UpdateBusy.Facts()
            facts[keyPath: fact] = true
            XCTAssertTrue(UpdateBusy.held(facts), "\(fact) alone holds the update")
        }

        let player = AlertAudioPlayer.shared
        let wasInCall = player.isKhandaqCallActive
        player.isKhandaqCallActive = true
        XCTAssertTrue(UpdateBusy.facts().inCall, "a call of ours")
        player.isKhandaqCallActive = wasInCall

        let wasRecording = UpdateBusy.facts().recording
        GroupVoiceMessageRecorder.noteRecording(true)
        XCTAssertTrue(UpdateBusy.facts().recording, "a voice note being recorded")
        GroupVoiceMessageRecorder.noteRecording(false)
        XCTAssertEqual(UpdateBusy.facts().recording, wasRecording)

        UpdateBusy.noteFileProgress()
        XCTAssertTrue(UpdateBusy.facts().filesMoving, "a file that moves")
    }

    func testTheWindowAndUpdateWaitWhileTheCopyIsBusy() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial))
        let check = self.check()
        check.checkNow()
        let flow = UpdateFlow(check: check)
        var busy = true
        flow.busy = {
            return busy
        }
        var opened: [URL] = []
        flow.opener = { url, done in
            opened.append(url)
            done(true)
        }

        let held = try XCTUnwrap(flow.decisionForTheScreen())
        XCTAssertEqual(held, UpdateDecision(.badge, "busy", kind: UpdatePolicy.regular))
        XCTAssertEqual(UpdateFlow.step(held, mainVisible: true, continued: false, presented: .nothing, windowOpen: false),
                       .wait, "the window comes when the call ends")
        flow.update(channel: UpdatePolicy.appStore, failed: nil)
        XCTAssertEqual(opened, [], "Update does nothing during a call")

        busy = false
        let free = try XCTUnwrap(flow.decisionForTheScreen())
        XCTAssertEqual(free.action, .prompt)
        XCTAssertEqual(UpdateFlow.step(free, mainVisible: true, continued: false, presented: .nothing, windowOpen: false),
                       .window)
        flow.update(channel: UpdatePolicy.appStore, failed: nil)
        XCTAssertEqual(opened, [UpdateCheck.appStoreURL])
    }

    func testTheRequiredScreenWaitsForTheCallAndContinueForNowHoldsIt() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        let flow = UpdateFlow(check: check)
        flow.busy = {
            return true
        }
        let held = try XCTUnwrap(flow.decisionForTheScreen())
        XCTAssertEqual(held.why, "required-busy")
        XCTAssertEqual(UpdateFlow.step(held, mainVisible: false, continued: false, presented: .nothing,
                                       windowOpen: false), .wait, "over any screen, once the call ends")

        flow.busy = {
            return false
        }
        let required = try XCTUnwrap(flow.decisionForTheScreen())
        XCTAssertEqual(required.action, .required)
        XCTAssertEqual(UpdateFlow.step(required, mainVisible: false, continued: false, presented: .nothing,
                                       windowOpen: false), .required)
        XCTAssertEqual(UpdateFlow.step(required, mainVisible: true, continued: false, presented: .window,
                                       windowOpen: true), .requiredOverWindow)
        XCTAssertEqual(UpdateFlow.step(required, mainVisible: true, continued: false, presented: .other,
                                       windowOpen: false), .wait)
        XCTAssertEqual(UpdateFlow.step(required, mainVisible: true, continued: true, presented: .nothing,
                                       windowOpen: false), .nothing, "Continue for now holds until the next start")
        XCTAssertEqual(UpdateFlow.step(held, mainVisible: false, continued: true, presented: .nothing,
                                       windowOpen: false), .nothing)
    }

    /**
     KHANDAQ (accessibility, task 38, 22.12.2026): the session made again (a theme, a language: RunningCoordinator
     .reloadTheme puts a new root in the window in a cross dissolve) takes the required screen with the old root, and
     UIKit lets it go, so the weak hold of UpdateFlow on it comes to nil; the main screen of the new session then puts
     it up again over the new root. A person below the minimum is never left without it.
     */
    func testTheRequiredScreenComesBackOverTheNewRootOnceTheSessionIsMadeAgain() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        let flow = UpdateFlow(check: check)
        flow.busy = {
            return false
        }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = AirWindow(windowScene: scene)
        window.frame = UIScreen.main.bounds
        window.isHidden = false
        let appWindow = AppDelegate.shared.window
        AppDelegate.shared.window = window
        defer {
            autoreleasepool {
                window.rootViewController?.dismiss(animated: false, completion: nil)
                window.rootViewController = nil
                window.isHidden = true
                AppDelegate.shared.window = appWindow
            }
        }
        weak var first: AirUpdateRequiredController?
        autoreleasepool {
            window.rootViewController = UIViewController()
            window.layoutIfNeeded()
            flow.mainAppeared()
            first = window.rootViewController?.presentedViewController as? AirUpdateRequiredController
        }
        XCTAssertTrue(spin(until: { first?.viewIfLoaded?.window === window }), "the required screen covers the app")

        autoreleasepool {
            flow.mainDisappeared()
            UIView.transition(with: window, duration: ThemeChrome.transitionDuration,
                              options: [.transitionCrossDissolve, .allowAnimatedContent], animations: {
                window.rootViewController = UIViewController()
                window.layoutIfNeeded()
            }, completion: nil)
        }
        XCTAssertTrue(spin(until: { first == nil }), "the screen went with the old root and was let go")

        autoreleasepool {
            flow.mainAppeared()
        }
        XCTAssertTrue(spin(until: {
            (window.rootViewController?.presentedViewController as? AirUpdateRequiredController)?.viewIfLoaded?.window
                === window
        }), "the main screen of the new session puts it up again")
    }

    /// Runs the main queue until `condition` holds, at most 10 s; nothing it reads stays in the test's own pool.
    private func spin(until condition: () -> Bool) -> Bool {
        let bound = Date().addingTimeInterval(10)
        while Date() < bound {
            if autoreleasepool(invoking: condition) {
                return true
            }
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        return autoreleasepool(invoking: condition)
    }

    func testTheWindowShowsOverTheMainScreenAloneAndOnce() {
        let prompt = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.regular)
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: true, continued: false, presented: .nothing,
                                       windowOpen: false), .window)
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: false, continued: false, presented: .nothing,
                                       windowOpen: false), .nothing, "another screen is in front")
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: true, continued: false, presented: .window,
                                       windowOpen: true), .nothing, "it is up already")
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: true, continued: false, presented: .other,
                                       windowOpen: false), .wait, "a card or an alert is over the main screen")
        XCTAssertEqual(UpdateFlow.step(UpdateDecision(.badge, "later", kind: UpdatePolicy.regular), mainVisible: true,
                                       continued: false, presented: .nothing, windowOpen: false), .nothing)
        XCTAssertEqual(UpdateFlow.step(UpdateDecision(.badge, "busy", kind: UpdatePolicy.regular), mainVisible: false,
                                       continued: false, presented: .nothing, windowOpen: false), .nothing,
                       "a busy offer waits only while the main screen is in front")
    }

    // MARK: - One question a visit (KHANDAQ 10.12.2026, docs/PARITY.md SYS-06)

    func testTheWindowDoesNotFollowTheSystemsQuestionOfNotificationsInItsVisit() {
        let prompt = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.regular)
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: true, continued: false, presented: .nothing,
                                       windowOpen: false, systemQuestion: true), .nothing,
                       "the system's alert is not presented by the app: the window would come right after it")
        XCTAssertEqual(UpdateFlow.step(prompt, mainVisible: true, continued: false, presented: .nothing,
                                       windowOpen: false, systemQuestion: false), .window)
        let required = UpdateDecision(.required, "required", kind: UpdatePolicy.regular)
        XCTAssertEqual(UpdateFlow.step(required, mainVisible: true, continued: false, presented: .nothing,
                                       windowOpen: false, systemQuestion: true), .required,
                       "the required screen still covers any screen")
    }

    func testTheSystemsQuestionHoldsTheWindowUntilTheNextReturnFromTheBackground() {
        let flow = UpdateFlow(check: check())
        XCTAssertFalse(flow.systemQuestionThisVisit)
        flow.systemQuestionCame()
        XCTAssertTrue(flow.systemQuestionThisVisit, "answered or not, the rest of this visit")
        flow.mainDisappeared()
        XCTAssertTrue(flow.systemQuestionThisVisit, "a chat and back is the same visit")
        flow.background()
        XCTAssertFalse(flow.systemQuestionThisVisit, "the next return is a new visit")
    }

    func testTheSystemAsksOnlyWhileItHasNoAnswerAndTheMarkComesBeforeTheRequest() {
        let flow = UpdateFlow(check: check())
        let statuses: [(UNAuthorizationStatus, Bool)] = [(.notDetermined, true), (.authorized, false), (.denied, false),
                                                         (.provisional, false), (.ephemeral, false)]
        for (status, shows) in statuses {
            flow.background()
            let asked = expectation(description: "asked, status \(status.rawValue)")
            var markedBeforeTheRequest: Bool?
            NotificationCoordinator.whenTheSystemAsks(status: { done in
                done(status)
            }, flow: {
                flow
            }, ask: {
                markedBeforeTheRequest = flow.systemQuestionThisVisit
                asked.fulfill()
            })
            wait(for: [asked], timeout: 10)
            XCTAssertEqual(markedBeforeTheRequest, shows, "status \(status.rawValue)")
            XCTAssertEqual(flow.systemQuestionThisVisit, shows, "status \(status.rawValue)")
        }
    }

    /// KHANDAQ (21.12.2026, main): the host of the unit tests puts no question of the system up while it has no answer
    /// (iOS's alert, which nobody answers in a run, kept the app out of front on a simulator it was never asked on, and
    /// the lock never showed); a person's start does, and an answer given lets every start go on as before. The
    /// system's status reaches whenTheSystemAsks through the rule, and only in Debug builds.
    func testTheHostOfTheUnitTestsPutsNoQuestionNobodyAnswers() throws {
        XCTAssertFalse(NotificationCoordinator.putsTheQuestion(.notDetermined, testHost: true))
        XCTAssertTrue(NotificationCoordinator.putsTheQuestion(.notDetermined, testHost: false), "a person's start")
        for status: UNAuthorizationStatus in [.authorized, .denied, .provisional, .ephemeral] {
            XCTAssertTrue(NotificationCoordinator.putsTheQuestion(status, testHost: true), "status \(status.rawValue)")
            XCTAssertTrue(NotificationCoordinator.putsTheQuestion(status, testHost: false), "status \(status.rawValue)")
        }

        let file = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent("Antidote/NotificationCoordinator.swift")
        let source = try String(contentsOf: file, encoding: .utf8)
        let provider = try XCTUnwrap(source.range(of: "static func authorizationStatus("))
        let rest = source[provider.upperBound...]
        let debug = try XCTUnwrap(rest.range(of: "#if DEBUG"))
        let rule = try XCTUnwrap(rest.range(of: "guard putsTheQuestion(settings.authorizationStatus"))
        let end = try XCTUnwrap(rest.range(of: "#endif"))
        let done = try XCTUnwrap(rest.range(of: "done(settings.authorizationStatus)"))
        XCTAssertLessThan(debug.lowerBound, rule.lowerBound, "the rule stands outside #if DEBUG")
        XCTAssertLessThan(rule.lowerBound, end.lowerBound, "the rule stands outside #if DEBUG")
        XCTAssertLessThan(end.lowerBound, done.lowerBound, "the status goes on before the rule")
    }

    func testBothRequestsOfTheAppGoThroughTheMarkAndTheBackgroundEndsTheVisit() throws {
        let app = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent("Antidote")
        func source(_ name: String) throws -> String {
            return try String(contentsOf: app.appendingPathComponent(name), encoding: .utf8)
        }
        func part(_ text: String, from start: String, to end: String) -> String {
            guard let from = text.range(of: start), let to = text.range(of: end, range: from.upperBound..<text.endIndex)
            else {
                return ""
            }
            return String(text[from.lowerBound..<to.upperBound])
        }
        let delegate = try source("AppDelegate.swift")
        let firebase = part(delegate, from: "func configureFirebaseAndNotifications(",
                            to: "application.registerForRemoteNotifications()")
        let mark = try XCTUnwrap(firebase.range(of: "NotificationCoordinator.whenTheSystemAsks {"))
        let request = try XCTUnwrap(firebase.range(of: "requestAuthorization("))
        XCTAssertLessThan(mark.lowerBound, request.lowerBound)
        XCTAssertTrue(part(delegate, from: "func sceneDidEnterBackground(", to: "}").contains(
            "UpdateFlow.shared.background()"))

        let coordinator = try source("NotificationCoordinator.swift")
        let ask = part(coordinator, from: "static func askForNotifications(", to: "{ _, _ in }")
        let wrapped = try XCTUnwrap(ask.range(of: "whenTheSystemAsks {"))
        let legacy = try XCTUnwrap(ask.range(of: "registerUserNotificationSettings("))
        let modern = try XCTUnwrap(ask.range(of: "requestAuthorization("))
        XCTAssertLessThan(wrapped.lowerBound, legacy.lowerBound)
        XCTAssertLessThan(wrapped.lowerBound, modern.lowerBound)

        // No other request of the app: each goes through the mark.
        var requests = 0
        let files = try XCTUnwrap(FileManager.default.subpaths(atPath: app.path)).filter { $0.hasSuffix(".swift") }
        for name in files {
            requests += try source(name).components(separatedBy: "requestAuthorization(").count - 1
        }
        XCTAssertEqual(requests, 2)

        XCTAssertTrue(try source("UpdateFlow.swift").contains("systemQuestion: systemQuestionThisVisit)"))
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md, D10): on the TestFlight channel Update opens the TestFlight app only: the App
    /// Store may have an older version, which does not open a profile a build of TestFlight wrote. When TestFlight
    /// does not open, the words say to open it.
    func testUpdateOnTestFlightNeverOpensTheAppStoreAndSaysWhenTestFlightDoesNotOpen() {
        let flow = UpdateFlow(check: check())
        flow.busy = {
            return false
        }
        var opened: [URL] = []
        flow.opener = { url, done in
            opened.append(url)
            done(false)
        }
        var failedStore: String?
        flow.update(channel: UpdatePolicy.testFlight) { store in
            failedStore = store
        }
        XCTAssertEqual(opened, [UpdateCheck.testFlightURL],
                       "the TestFlight app only: never the App Store page, never the public TestFlight invitation")
        XCTAssertEqual(failedStore, UpdateFlow.testFlightName)
        XCTAssertEqual(UpdateFlow.testFlightName, "TestFlight")

        // The App Store channel opens the App Store page, and says when it does not open.
        opened = []
        failedStore = nil
        flow.update(channel: UpdatePolicy.appStore) { store in
            failedStore = store
        }
        XCTAssertEqual(opened, [UpdateCheck.appStoreURL])
        XCTAssertEqual(failedStore, UpdateFlow.appStoreName)
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md, D1): Update on the screen of a database a newer version wrote opens the
    /// TestFlight app although no profile is open, which holds Update everywhere else (UpdateBusy: the sign-in pages),
    /// and says so when TestFlight does not open.
    func testUpdateOnTheScreenOfANewerDatabaseOpensTestFlightWithNoProfileOpen() {
        let flow = UpdateFlow(check: check())
        flow.busy = {
            return true
        }
        var opened: [URL] = []
        flow.opener = { url, done in
            opened.append(url)
            done(false)
        }
        var closes = 0
        let screen = AirKeepNewerController.make(flow: flow) {
            closes += 1
        }
        screen.loadViewIfNeeded()
        screen.updateButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, [UpdateCheck.testFlightURL], "the TestFlight app only, at once")
        XCTAssertEqual(screen.note.text, String(localized: "update_store_failed", UpdateFlow.testFlightName))
        XCTAssertFalse(screen.note.isHidden)
        flow.update(channel: UpdatePolicy.testFlight, failed: nil)
        XCTAssertEqual(opened.count, 1, "Update of the window still waits while something holds it")
        screen.closeButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(closes, 1)
    }

    func testTheWindowsTurnUpdateOffWhileBusyAndTheRequiredScreenOffersContinueAfterAFailure() throws {
        serveSigned(UpdateCheckTests.manifest(UpdateCheckTests.serial, extra: UpdateCheckTests.required))
        let check = self.check()
        check.checkNow()
        let entry = try XCTUnwrap(check.entry())
        let decision = check.decide(busy: false, manual: false)
        let words = AirUpdateWords(entry: entry, decision: decision, shortVersion: "1.4.34", running: check.running,
                                   language: "en")
        var busy = true

        let window = AirUpdateWindowController(words: words)
        window.isBusy = {
            return busy
        }
        var updates = 0
        window.onUpdate = {
            updates += 1
        }
        window.loadViewIfNeeded()
        XCTAssertFalse(window.updateButton.isEnabled)
        XCTAssertFalse(window.busyNote.isHidden)
        window.updateButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(updates, 0)

        let screen = AirUpdateRequiredController(words: words)
        screen.isBusy = {
            return busy
        }
        var tell: ((String) -> Void)?
        screen.onUpdate = { failed in
            tell = failed
        }
        screen.loadViewIfNeeded()
        XCTAssertFalse(screen.updateButton.isEnabled)
        screen.updateButton.sendActions(for: .touchUpInside)
        XCTAssertNil(tell, "Update does nothing during a call")

        busy = false
        screen.refresh()
        XCTAssertTrue(screen.updateButton.isEnabled)
        XCTAssertTrue(screen.continueButton.isHidden, "no Continue for now before Update failed")
        screen.updateButton.sendActions(for: .touchUpInside)
        try XCTUnwrap(tell)(UpdateFlow.appStoreName)
        XCTAssertTrue(screen.failed)
        XCTAssertFalse(screen.continueButton.isHidden, "a failed Update never blocks the app")
    }

    // MARK: - Helpers

    private static func header(_ request: URLRequest, _ name: String) -> String? {
        for (key, value) in request.allHTTPHeaderFields ?? [:] where key.lowercased() == name.lowercased() {
            return value
        }
        return nil
    }
}

/// khandaq.org in the tests: answers by path what the test set, and keeps every request it saw.
final class UpdateStub: URLProtocol {
    struct Reply {
        var status: Int
        var body: Data?
        /// A redirect's target.
        var location: URL?
        /// Content-Length is sent; without it the body comes in pieces of unknown length.
        var announcesLength = true

        init(status: Int, body: Data?) {
            self.status = status
            self.body = body
        }
    }

    private static let lock = NSLock()
    private static var answers: [String: Reply] = [:]
    private static var requests: [URLRequest] = []

    static func reset() {
        lock.lock()
        answers = [:]
        requests = []
        lock.unlock()
    }

    static func answer(_ path: String, _ reply: Reply) {
        lock.lock()
        answers[path] = reply
        lock.unlock()
    }

    static func seen() -> [URLRequest] {
        lock.lock()
        defer {
            lock.unlock()
        }
        return requests
    }

    private static func take(_ request: URLRequest) -> Reply? {
        lock.lock()
        defer {
            lock.unlock()
        }
        requests.append(request)
        return request.url.flatMap { answers[$0.path] }
    }

    override class func canInit(with request: URLRequest) -> Bool {
        return true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        return request
    }

    override func startLoading() {
        guard let url = request.url, let reply = UpdateStub.take(request) else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost))
            return
        }
        var headers: [String: String] = [:]
        if let body = reply.body, reply.announcesLength {
            headers["Content-Length"] = String(body.count)
        }
        if let location = reply.location {
            headers["Location"] = location.absoluteString
        }
        guard let response = HTTPURLResponse(url: url, statusCode: reply.status, httpVersion: "HTTP/1.1",
                                             headerFields: headers) else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        if let location = reply.location {
            // What a server's redirect looks like to the session, whose delegate must answer it with nil.
            client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: location), redirectResponse: response)
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        if let body = reply.body {
            let piece = reply.announcesLength ? max(body.count, 1) : 16 * 1024
            var at = 0
            while at < body.count {
                let stop = min(body.count, at + piece)
                client?.urlProtocol(self, didLoad: body.subdata(in: at..<stop))
                at = stop
            }
        }
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {
    }
}

/**
 KHANDAQ (NET-02, docs/NETWORK.md rule 49): the update check goes the way the core goes. Through the own proxy of Settings
 > Network, SOCKS5 or HTTP as the person set it, with the name of the host handed to the proxy, never looked up on the
 device; without one, the usual way; with one switched on that cannot be used, nowhere (UpdateCheckTests). Until
 14.12.2026 it went direct whatever the proxy.

 The proxies are the test's own, on 127.0.0.1: each notes what a client asks for and refuses it, so nothing leaves this
 computer. The requests name a host under .invalid, which no resolver answers: a request that went around its proxy could
 reach nobody either. A loopback host would not do: a session goes to 127.0.0.1 past any proxy.
 */
final class UpdateProxyRouteTests: XCTestCase {
    private static let manifestURL = URL(string: "https://updates.khandaq.invalid/khandaq-update.json")!
    private static let signatureURL = URL(string: "https://updates.khandaq.invalid/khandaq-update.json.sig")!
    private static let keys = ["user-info/own-proxy-enabled", "user-info/own-proxy-host", "user-info/own-proxy-port",
                               "user-info/own-proxy-type"]
    private var saved: [Any?] = []
    private var stubs: [ProxyStub] = []

    override func setUp() {
        super.setUp()
        saved = UpdateProxyRouteTests.keys.map { UserDefaults.standard.object(forKey: $0) }
        for key in UpdateProxyRouteTests.keys {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }

    override func tearDown() {
        stubs.forEach { $0.stop() }
        stubs = []
        for (key, value) in zip(UpdateProxyRouteTests.keys, saved) {
            UserDefaults.standard.set(value, forKey: key)
        }
        super.tearDown()
    }

    /// The route is the proxy the settings hold when a check starts, in the app's check as well: off, the usual way; on
    /// and usable, through it, of its type; on with an address or a port that cannot work, held.
    func testTheRouteIsTheProxyOfTheSettingsAsTheyAreNow() {
        let defaults = UserDefaultsManager()
        func route() -> UpdateFetch.Route {
            let app = UpdateFlow.appSetup().route()
            XCTAssertEqual(app, UpdateFetch.Route.of(defaults), "the app's check takes another route")
            return app
        }
        XCTAssertEqual(route(), .direct)

        defaults.ownProxyHost = "127.0.0.1"
        defaults.ownProxyPort = "9050"
        XCTAssertEqual(route(), .direct, "a proxy switched off")
        defaults.ownProxyEnabled = true
        XCTAssertEqual(route(), .proxy(OwnProxy(host: "127.0.0.1", port: 9050, kind: .socks5)))
        defaults.ownProxyKind = .http
        XCTAssertEqual(route(), .proxy(OwnProxy(host: "127.0.0.1", port: 9050, kind: .http)))

        for (host, port) in [("", "9050"), ("0.0.0.0", "9050"), ("proxy.example", "9050"), ("127.0.0.1", "0"),
                             ("127.0.0.1", "")] {
            defaults.ownProxyHost = host
            defaults.ownProxyPort = port
            XCTAssertEqual(route(), .held, "\(host.isEmpty ? "no address" : host) \(port.isEmpty ? "no port" : port)")
        }
        defaults.ownProxyEnabled = false
        XCTAssertEqual(route(), .direct)
    }

    /// Through a SOCKS5 proxy the proxy gets the name of the host (SOCKS5 with the domain name, ATYP 3), so it looks
    /// khandaq.org up, never this device; refused there, the check fails and nothing else goes.
    func testThroughASocks5ProxyTheProxyLooksTheNameUp() throws {
        let stub = try proxyStub(.socks5)
        let outcome = fetch(through: OwnProxy(host: "127.0.0.1", port: stub.port, kind: .socks5))
        XCTAssertEqual(outcome.kind, .failed)
        XCTAssertFalse(stub.seen().isEmpty, "the check never came to the proxy: \(outcome.why ?? "")")
        XCTAssertEqual(Set(stub.seen()), ["socks5 name updates.khandaq.invalid 443"],
                       "the name went to the proxy, unresolved, as SOCKS5 asks")
        XCTAssertFalse(wentDirect(outcome), "the device looked the name up itself: \(outcome.why ?? "")")
    }

    /// Through an HTTP proxy the request is a CONNECT to the name of the host, which the proxy looks up.
    func testThroughAnHTTPProxyTheNameGoesInItsConnect() throws {
        let stub = try proxyStub(.http)
        let outcome = fetch(through: OwnProxy(host: "127.0.0.1", port: stub.port, kind: .http))
        XCTAssertEqual(outcome.kind, .failed)
        XCTAssertFalse(stub.seen().isEmpty, "the check never came to the proxy: \(outcome.why ?? "")")
        XCTAssertEqual(Set(stub.seen()), ["CONNECT updates.khandaq.invalid:443 HTTP/1.1"])
        XCTAssertFalse(wentDirect(outcome), "the device looked the name up itself: \(outcome.why ?? "")")
    }

    /// A proxy that cannot carry the check (nobody listens on its port): the check fails, and no direct request goes in
    /// its place (one to a name under .invalid would end "cannot find host" after a lookup on the device).
    func testAProxyThatCannotCarryTheCheckIsNoDirectRequest() throws {
        for kind in OwnProxy.Kind.allCases {
            let dead = try proxyStub(.socks5)
            let port = dead.port
            dead.stop()
            let outcome = fetch(through: OwnProxy(host: "127.0.0.1", port: port, kind: kind))
            XCTAssertEqual(outcome.kind, .failed, kind.name)
            XCTAssertFalse(wentDirect(outcome), "\(kind.name): it went direct, \(outcome.why ?? "")")
        }
    }

    // MARK: - Helpers

    private func proxyStub(_ kind: ProxyStub.Kind) throws -> ProxyStub {
        let stub = try ProxyStub(kind)
        stubs.append(stub)
        return stub
    }

    /// The failure of a request that looked its host up on the device: NSURLErrorCannotFindHost (-1003) or
    /// NSURLErrorDNSLookupFailed (-1006), as UpdateFetch writes them ("NSURLErrorDomain -1003").
    private func wentDirect(_ outcome: UpdateFetch.Outcome) -> Bool {
        let why = outcome.why ?? ""
        return why.hasSuffix(" \(NSURLErrorCannotFindHost)") || why.hasSuffix(" \(NSURLErrorDNSLookupFailed)")
    }

    private func fetch(through proxy: OwnProxy) -> UpdateFetch.Outcome {
        return UpdateFetch.fetch(manifestURL: UpdateProxyRouteTests.manifestURL,
                                 signatureURL: UpdateProxyRouteTests.signatureURL, cachedSerial: 0,
                                 configuration: UpdateFetch.configuration(timeout: 10), timeout: 10, route: .proxy(proxy))
    }

    /// A proxy of the test on 127.0.0.1: it notes the target each client asks for and refuses it.
    final class ProxyStub {
        enum Kind {
            case socks5
            case http
        }

        let kind: Kind
        private(set) var port: UInt16 = 0
        private let listener: Int32
        private let lock = NSLock()
        private var noted: [String] = []
        private var stopped = false
        private let done = DispatchSemaphore(value: 0)

        init(_ kind: Kind) throws {
            self.kind = kind
            listener = socket(AF_INET, SOCK_STREAM, 0)
            guard listener >= 0 else {
                throw XCTSkip("no socket")
            }
            var address = sockaddr_in()
            address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            address.sin_family = sa_family_t(AF_INET)
            address.sin_addr.s_addr = inet_addr("127.0.0.1")
            address.sin_port = 0
            let bound = withUnsafePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                    bind(listener, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                }
            }
            guard bound == 0, listen(listener, 8) == 0 else {
                close(listener)
                throw XCTSkip("no listening socket on 127.0.0.1")
            }
            var length = socklen_t(MemoryLayout<sockaddr_in>.size)
            _ = withUnsafeMutablePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(listener, $0, &length) }
            }
            port = UInt16(bigEndian: address.sin_port)
            Thread.detachNewThread { [self] in
                serve()
            }
        }

        /// What the clients asked for, in their order.
        func seen() -> [String] {
            lock.lock()
            defer {
                lock.unlock()
            }
            return noted
        }

        func stop() {
            lock.lock()
            let wasStopped = stopped
            stopped = true
            lock.unlock()
            if !wasStopped {
                done.wait()
                close(listener)
            }
        }

        private var isStopped: Bool {
            lock.lock()
            defer {
                lock.unlock()
            }
            return stopped
        }

        private func note(_ text: String) {
            lock.lock()
            noted.append(text)
            lock.unlock()
        }

        /// Takes the clients one at a time until stopped, looking every 100 ms.
        private func serve() {
            defer {
                done.signal()
            }
            while !isStopped {
                var poller = pollfd(fd: listener, events: Int16(POLLIN), revents: 0)
                guard poll(&poller, 1, 100) > 0 else {
                    continue
                }
                let client = accept(listener, nil, nil)
                guard client >= 0 else {
                    continue
                }
                var wait = timeval(tv_sec: 5, tv_usec: 0)
                setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &wait, socklen_t(MemoryLayout<timeval>.size))
                var noSignal: Int32 = 1
                setsockopt(client, SOL_SOCKET, SO_NOSIGPIPE, &noSignal, socklen_t(MemoryLayout<Int32>.size))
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
            var bytes = [UInt8](repeating: 0, count: count)
            var at = 0
            while at < count {
                let got = bytes.withUnsafeMutableBytes { recv(client, $0.baseAddress! + at, count - at, 0) }
                guard got > 0 else {
                    return nil
                }
                at += got
            }
            return bytes
        }

        private func write(_ client: Int32, _ bytes: [UInt8]) {
            _ = bytes.withUnsafeBytes { send(client, $0.baseAddress!, bytes.count, 0) }
        }

        /// RFC 1928: no authentication, then the CONNECT, refused (5, connection refused).
        private func socks5(_ client: Int32) {
            guard let greeting = read(client, 2), greeting[0] == 5, read(client, Int(greeting[1])) != nil else {
                note("not SOCKS5")
                return
            }
            write(client, [5, 0])
            guard let head = read(client, 4), head[0] == 5, head[1] == 1 else {
                note("no CONNECT")
                return
            }
            var target = ""
            switch head[3] {
                case 1:
                    guard let address = read(client, 4) else {
                        return
                    }
                    target = "socks5 address " + address.map(String.init).joined(separator: ".")
                case 3:
                    guard let length = read(client, 1), let name = read(client, Int(length[0])) else {
                        return
                    }
                    target = "socks5 name " + (String(bytes: name, encoding: .utf8) ?? "?")
                case 4:
                    guard read(client, 16) != nil else {
                        return
                    }
                    target = "socks5 address IPv6"
                default:
                    note("socks5 address type \(head[3])")
                    return
            }
            guard let port = read(client, 2) else {
                return
            }
            note(target + " " + String(Int(port[0]) << 8 | Int(port[1])))
            write(client, [5, 5, 0, 1, 0, 0, 0, 0, 0, 0])
        }

        /// The first line of what the client sends, then 403.
        private func http(_ client: Int32) {
            var received: [UInt8] = []
            while !received.ends(with: Array("\r\n\r\n".utf8)), received.count < 8_192, let byte = read(client, 1) {
                received += byte
            }
            let text = String(decoding: received, as: UTF8.self)
            note(text.components(separatedBy: "\r\n").first ?? "")
            write(client, Array("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8))
        }
    }
}

private extension Array where Element == UInt8 {
    func ends(with tail: [UInt8]) -> Bool {
        return count >= tail.count && Array(suffix(tail.count)) == tail
    }
}
