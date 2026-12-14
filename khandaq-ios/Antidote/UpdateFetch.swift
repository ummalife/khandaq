// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (task 15): the requests of an update check, as docs/UPDATES.md section 6 has them and the desktop's
 UpdateNetwork::request makes them. A GET of the manifest with no query string; the headers User-Agent: Khandaq,
 Accept-Language: * and Accept-Encoding: identity, and nothing else of ours; no cookie, no HTTP cache, no redirect
 followed (an ephemeral session whose delegate answers a redirect with nil), no second try. The only validator sent is
 If-Modified-Since, the HTTP date of the serial of the file this copy verified before: it comes from signed content,
 so every copy that holds the same file sends the same one. With 200 the signature is fetched next. A body over its
 limit is not read past it. KHANDAQ (NET-02, docs/NETWORK.md rule 49): through the own proxy of Settings > Network as
 the core goes, and not at all while that proxy is switched on but cannot be used (Route).
 */
enum UpdateFetch {
    static let timeout: TimeInterval = 30
    static let userAgent = "Khandaq"

    enum Kind {
        /// 304 to If-Modified-Since: the file verified before is still the one.
        case unchanged
        /// The manifest and its signature, neither verified yet.
        case fetched
        case failed
    }

    struct Outcome {
        let kind: Kind
        let manifest: Data?
        let signature: Data?
        /// Why it failed, for the log; nil otherwise.
        let why: String?

        static func failed(_ why: String) -> Outcome {
            return Outcome(kind: .failed, manifest: nil, signature: nil, why: why)
        }
    }

    /**
     KHANDAQ (NET-02, docs/NETWORK.md rules 47 to 49): the way the requests of a check go, the way the core goes, by the
     settings as they are when the check starts (the desktop's UpdateNetwork::route, Android's UpdateFlow.route): through
     the own proxy, SOCKS5 or HTTP as the person set it, which looks khandaq.org up itself; without one the usual way (the
     system's own proxy or VPN, if any); and while it is switched on but cannot be used, nowhere: never around it.
     */
    enum Route: Equatable {
        case direct
        case proxy(OwnProxy)
        case held

        /// The route of the proxy Settings > Network holds.
        static func of(_ defaults: UserDefaultsManager) -> Route {
            if OwnProxy.unusable(defaults) != nil {
                return .held
            }
            return OwnProxy.stored(defaults).map { .proxy($0) } ?? .direct
        }

        /// `configuration` made to go this way; nil for the held route, which sends nothing.
        func configure(_ configuration: URLSessionConfiguration) -> URLSessionConfiguration? {
            switch self {
                case .direct:
                    return configuration
                case .proxy(let proxy):
                    configuration.connectionProxyDictionary = proxy.connectionProxyDictionary
                    return configuration
                case .held:
                    return nil
            }
        }
    }

    /// A session of its own for each request: no cookie, no cache, no credential, every wait bounded.
    static func configuration(timeout: TimeInterval = UpdateFetch.timeout) -> URLSessionConfiguration {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpCookieAcceptPolicy = .never
        configuration.httpShouldSetCookies = false
        configuration.urlCache = nil
        configuration.urlCredentialStorage = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalAndRemoteCacheData
        configuration.timeoutIntervalForRequest = timeout
        configuration.timeoutIntervalForResource = timeout
        configuration.waitsForConnectivity = false
        configuration.httpAdditionalHeaders = [:]
        return configuration
    }

    /// The HTTP date (RFC 9110, IMF-fixdate) of seconds since the epoch: "Sun, 06 Nov 1994 08:49:37 GMT".
    static func httpDate(_ seconds: Int64) -> String {
        let days = seconds >= 0 ? seconds / 86_400 : (seconds - 86_399) / 86_400
        let rest = seconds - days * 86_400
        // Days to a civil date (H. Hinnant's days_from_civil, inverted).
        let shifted = days + 719_468
        let era = (shifted >= 0 ? shifted : shifted - 146_096) / 146_097
        let dayOfEra = shifted - era * 146_097
        let yearOfEra = (dayOfEra - dayOfEra / 1_460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
        let dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        let monthIndex = (5 * dayOfYear + 2) / 153
        let day = dayOfYear - (153 * monthIndex + 2) / 5 + 1
        let month = monthIndex < 10 ? monthIndex + 3 : monthIndex - 9
        let year = yearOfEra + era * 400 + (month <= 2 ? 1 : 0)
        // 1 January 1970 was a Thursday.
        let weekday = Int(((days % 7) + 7 + 4) % 7)
        let weekdays = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"]
        let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
        func padded(_ value: Int64, _ width: Int) -> String {
            let text = String(value)
            return String(repeating: "0", count: max(0, width - text.count)) + text
        }
        var text = weekdays[weekday] + ", "
        text += padded(day, 2) + " " + months[Int(month) - 1] + " " + padded(year, 4)
        text += " " + padded(rest / 3_600, 2) + ":" + padded(rest % 3_600 / 60, 2) + ":" + padded(rest % 60, 2)
        return text + " GMT"
    }

    /// The request of a file; cachedSerial above 0 asks If-Modified-Since its date.
    static func request(_ url: URL, cachedSerial: Int64, timeout: TimeInterval) -> URLRequest {
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalAndRemoteCacheData, timeoutInterval: timeout)
        request.httpMethod = "GET"
        request.httpShouldHandleCookies = false
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("*", forHTTPHeaderField: "Accept-Language")
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        if cachedSerial > 0 {
            request.setValue(httpDate(cachedSerial), forHTTPHeaderField: "If-Modified-Since")
        }
        return request
    }

    /**
     The manifest, and with 200 its signature, by `route`; cachedSerial is the serial of the verified file this copy
     holds, 0 for none. Blocks the calling thread for at most two timeouts: never call it on the main thread of the app.
     */
    static func fetch(manifestURL: URL, signatureURL: URL, cachedSerial: Int64,
                      configuration: URLSessionConfiguration, timeout: TimeInterval,
                      route: Route = .direct) -> Outcome {
        guard let configuration = route.configure(configuration) else {
            return .failed("nothing sent: the proxy in the settings cannot be used")
        }
        let manifest = get(request(manifestURL, cachedSerial: cachedSerial, timeout: timeout),
                           limit: UpdatePolicy.manifestLimit, configuration: configuration, timeout: timeout)
        if let error = manifest.error {
            return .failed(manifestURL.absoluteString + ": " + error)
        }
        if manifest.status == 304 && cachedSerial > 0 {
            return Outcome(kind: .unchanged, manifest: nil, signature: nil, why: nil)
        }
        guard manifest.status == 200, let manifestBody = manifest.body else {
            let over = manifest.status == 200 ? " with more than \(UpdatePolicy.manifestLimit) bytes" : ""
            return .failed(manifestURL.absoluteString + " answered \(manifest.status)" + over)
        }
        let signature = get(request(signatureURL, cachedSerial: 0, timeout: timeout),
                            limit: UpdatePolicy.signatureLimit, configuration: configuration, timeout: timeout)
        if let error = signature.error {
            return .failed(signatureURL.absoluteString + ": " + error)
        }
        guard signature.status == 200, let signatureBody = signature.body else {
            return .failed(signatureURL.absoluteString + " answered \(signature.status)")
        }
        return Outcome(kind: .fetched, manifest: manifestBody, signature: signatureBody, why: nil)
    }

    /// One GET: its status, and with 200 the body, nil when the body is over limit; or why it got no answer.
    private static func get(_ request: URLRequest, limit: Int, configuration: URLSessionConfiguration,
                            timeout: TimeInterval) -> (status: Int, body: Data?, error: String?) {
        let loader = Loader(limit: limit)
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: configuration, delegate: loader, delegateQueue: queue)
        let task = session.dataTask(with: request)
        task.resume()
        // The session's own timeouts end the task; the wait here is only a bound in case they do not.
        let ended = loader.done.wait(timeout: .now() + timeout + 5) == .success
        if !ended {
            task.cancel()
        }
        session.invalidateAndCancel()
        return loader.result(ended: ended)
    }

    /// The delegate of one request: no redirect, the status, the body within its limit.
    final class Loader: NSObject, URLSessionDataDelegate {
        let done = DispatchSemaphore(value: 0)
        private let limit: Int
        private let lock = NSLock()
        private var status = 0
        private var body = Data()
        private var over = false
        private var failure: String?

        init(limit: Int) {
            self.limit = limit
            super.init()
        }

        func result(ended: Bool) -> (status: Int, body: Data?, error: String?) {
            lock.lock()
            defer {
                lock.unlock()
            }
            if !ended {
                return (0, nil, "no answer in time")
            }
            if status == 0 {
                return (0, nil, failure ?? "no answer")
            }
            return (status, status == 200 && !over ? body : nil, nil)
        }

        /// A redirect is never followed: the answer is the redirect itself, which is not 200.
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            lock.lock()
            status = code
            // A body announced over the limit is not read at all; nor is the body of any answer but 200.
            let refuse = code != 200 || response.expectedContentLength > Int64(limit)
            if code == 200 && response.expectedContentLength > Int64(limit) {
                over = true
            }
            lock.unlock()
            completionHandler(refuse ? .cancel : .allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            lock.lock()
            if !over && body.count + data.count > limit {
                over = true
                body = Data()
            }
            else if !over {
                body.append(data)
            }
            let stop = over
            lock.unlock()
            if stop {
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            lock.lock()
            if let error = error, status == 0 {
                failure = (error as NSError).domain + " " + String((error as NSError).code)
            }
            lock.unlock()
            done.signal()
        }
    }
}
