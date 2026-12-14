// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (RU wave 1, C4): a wake rides a connection of its own. All wakes went through one shared session that kept one
 HTTP/2 connection to the push host, and a filter that freezes a connection past about 16 KB froze it for every retry.
 Each wake, and each other call to the relay, now goes on a session of its own, which lets go of its connection once
 the answer is in. No request leaves the device here: a stub answers them.
 */
final class PushWakeTransportTests: XCTestCase {
    /// Answers every request with 200.
    private final class WakeStub: URLProtocol {
        override class func canInit(with request: URLRequest) -> Bool {
            return true
        }

        override class func canonicalRequest(for request: URLRequest) -> URLRequest {
            return request
        }

        override func startLoading() {
            guard let url = request.url,
                  let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil) else {
                client?.urlProtocol(self, didFailWithError: URLError(.badURL))
                return
            }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("{}".utf8))
            client?.urlProtocolDidFinishLoading(self)
        }

        override func stopLoading() {
        }
    }

    /// Notes each session that lets go of its connection.
    private final class Recorder: NSObject, URLSessionDelegate {
        private let lock = NSLock()
        private var sessions: [ObjectIdentifier] = []
        var letGo: XCTestExpectation?

        var invalidated: [ObjectIdentifier] {
            lock.lock()
            defer { lock.unlock() }
            return sessions
        }

        func urlSession(_ session: URLSession, didBecomeInvalidWithError error: Error?) {
            lock.lock()
            sessions.append(ObjectIdentifier(session))
            lock.unlock()
            letGo?.fulfill()
        }
    }

    func testEveryWakeGoesOnASessionOfItsOwnThatLetsGoOnceAnswered() throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [WakeStub.self]
        let recorder = Recorder()
        let letGo = expectation(description: "every session let go of its connection")
        letGo.expectedFulfillmentCount = 3
        recorder.letGo = letGo
        let answered = expectation(description: "every wake was answered")
        answered.expectedFulfillmentCount = 3
        let lock = NSLock()
        var statuses: [Int] = []

        var request = URLRequest(url: try XCTUnwrap(URL(string: "https://push.khandaq.org/wake")))
        request.httpMethod = "POST"
        request.httpBody = Data("{\"token\":\"0123456789\"}".utf8)
        var sessions: [URLSession] = []
        for _ in 0..<3 {
            sessions.append(try XCTUnwrap(KhandaqPushWakeTransport.send(request, route: .direct(), configuration: configuration,
                                                                        delegate: recorder) { _, response, _ in
                lock.lock()
                statuses.append((response as? HTTPURLResponse)?.statusCode ?? 0)
                lock.unlock()
                answered.fulfill()
            }))
        }

        wait(for: [answered, letGo], timeout: 15)
        XCTAssertEqual(statuses, [200, 200, 200])
        let ids = sessions.map { ObjectIdentifier($0) }
        XCTAssertEqual(Set(ids).count, 3, "two wakes shared a session, and so its connection")
        XCTAssertEqual(Set(recorder.invalidated), Set(ids), "a session kept its connection after its answer")
    }

    /// The app's other calls to the relay, registering and revoking a contact's capability, go the same way. They went
    /// through URLSession.shared, whose connection to the push host stayed open for all of them.
    func testEveryOtherCallToTheRelayGoesOnASessionOfItsOwnThatLetsGoOnceAnswered() throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [WakeStub.self]
        let recorder = Recorder()
        let letGo = expectation(description: "every session let go of its connection")
        letGo.expectedFulfillmentCount = 3
        recorder.letGo = letGo
        let answered = expectation(description: "every call was answered")
        answered.expectedFulfillmentCount = 3
        let lock = NSLock()
        var answers = 0

        var sessions: [URLSession] = []
        for path in ["/register/challenge", "/register/confirm", "/register/revoke"] {
            let session = KhandaqPush.postJSON(KhandaqPush.relayBase + path, ["token": "0123456789"], route: .direct(),
                                               configuration: configuration, delegate: recorder) { response in
                lock.lock()
                answers += (response != nil) ? 1 : 0
                lock.unlock()
                answered.fulfill()
            }
            sessions.append(try XCTUnwrap(session))
        }

        wait(for: [answered, letGo], timeout: 15)
        XCTAssertEqual(answers, 3, "an answer of 200 reads as one")
        let ids = sessions.map { ObjectIdentifier($0) }
        XCTAssertEqual(Set(ids).count, 3, "two calls shared a session, and so its connection")
        XCTAssertEqual(Set(recorder.invalidated), Set(ids), "a session kept its connection after its answer")
    }
}
