// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
    
class OCTSubmanagerFilesMock: NSObject, OCTSubmanagerFiles {
    /// How much of a demo file on its way has come. It stays put, so the screenshots of the UI walks are
    /// the same on every run.
    static let demoProgress: Float = 0.62

    private struct Subscription {
        weak var subscriber: OCTSubmanagerFilesProgressSubscriber?
        let message: OCTMessageAbstract
    }

    private var subscriptions: [Subscription] = []
    private var progressTimer: Timer?

    var reofferAutoAcceptPolicy: ((OCTMessageAbstract) -> Bool)?
    var friendBlockedPolicy: ((String) -> Bool)?
    /// The messages whose ask for them again went unanswered, as a test says.
    var notSentAgainMessages = Set<String>()

    func fileWasNotSentAgain(_ message: OCTMessageAbstract) -> Bool {
        return notSentAgainMessages.contains(message.uniqueIdentifier)
    }
    /// The files the conversation asked to send, by path, in order (nothing goes anywhere).
    private(set) var sentFilePaths: [String] = []
    /// The reply each file the conversation asked to send went with, by its name or path, in order; nil for a file
    /// that answers nothing.
    private(set) var sentFileReplies: [(file: String, replyHeader: String?)] = []
    /// KHANDAQ (media albums): the Tox file id each file went with, by its name or path, in order; nil for one toxcore
    /// chose.
    private(set) var sentFileIds: [(file: String, fileIdHex: String?)] = []

    deinit {
        progressTimer?.invalidate()
    }

    func send(_ data: Data, withFileName fileName: String, to chat: OCTChat, failureBlock: ((Error) -> Void)? = nil) {
        send(data, withFileName: fileName, replyHeader: nil, to: chat, failureBlock: failureBlock)
    }
    
    func sendFile(atPath filePath: String, moveToUploads: Bool, to chat: OCTChat, failureBlock: ((Error) -> Void)? = nil) {
        sendFile(atPath: filePath, moveToUploads: moveToUploads, replyHeader: nil, to: chat, failureBlock: failureBlock)
    }

    func send(_ data: Data, withFileName fileName: String, replyHeader: String?, to chat: OCTChat, failureBlock: ((Error) -> Void)? = nil) {
        send(data, withFileName: fileName, replyHeader: replyHeader, fileIdHex: nil, to: chat, failureBlock: failureBlock)
    }

    func sendFile(atPath filePath: String, moveToUploads: Bool, replyHeader: String?, to chat: OCTChat, failureBlock: ((Error) -> Void)? = nil) {
        sendFile(atPath: filePath, moveToUploads: moveToUploads, replyHeader: replyHeader, fileIdHex: nil, to: chat,
                 failureBlock: failureBlock)
    }

    func send(_ data: Data, withFileName fileName: String, replyHeader: String?, fileIdHex: String?, to chat: OCTChat,
              failureBlock: ((Error) -> Void)? = nil) {
        sentFileReplies.append((file: fileName, replyHeader: replyHeader))
        sentFileIds.append((file: fileName, fileIdHex: fileIdHex))
    }

    func sendFile(atPath filePath: String, moveToUploads: Bool, replyHeader: String?, fileIdHex: String?, to chat: OCTChat,
                  failureBlock: ((Error) -> Void)? = nil) {
        sentFilePaths.append(filePath)
        sentFileReplies.append((file: filePath, replyHeader: replyHeader))
        sentFileIds.append((file: filePath, fileIdHex: fileIdHex))
    }
    
    func acceptFileTransfer(_ message: OCTMessageAbstract, failureBlock: ((Error) -> Void)? = nil) {
        // nop
    }
    
    func cancelFileTransfer(_ message: OCTMessageAbstract) throws {
        // nop
    }
    
    func retrySendingFile(_ message: OCTMessageAbstract, failureBlock: ((Error) -> Void)? = nil) {
        // nop
    }

    func resendPendingOutgoingFilesToAllOnlineFriends() {
        // nop
    }

    func resendPendingOutgoingFiles(to friend: OCTFriend) {
        // nop
    }

    func pauseFileTransfer(_ pause: Bool, message: OCTMessageAbstract) throws {
        // nop
    }
    
    /// A file of the demo world that is on its way reports its share every second, as objcTox does
    /// while bytes come in; the stall watcher of the conversation hears from it too.
    func add(_ subscriber: OCTSubmanagerFilesProgressSubscriber, forFileTransfer message: OCTMessageAbstract) throws {
        subscriptions.append(Subscription(subscriber: subscriber, message: message))
        reportProgress()
        if progressTimer == nil {
            progressTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
                self?.reportProgress()
            }
        }
    }
    
    func remove(_ subscriber: OCTSubmanagerFilesProgressSubscriber, forFileTransfer message: OCTMessageAbstract) throws {
        subscriptions.removeAll { $0.subscriber == nil || $0.subscriber === subscriber }
        stopWhenIdle()
    }

    private func reportProgress() {
        subscriptions.removeAll { $0.subscriber == nil || $0.message.isInvalidated || $0.message.messageFile?.fileType != .loading }
        for subscription in subscriptions {
            subscription.subscriber?.submanagerFiles(onProgressUpdate: OCTSubmanagerFilesMock.demoProgress, message: subscription.message)
        }
        stopWhenIdle()
    }

    private func stopWhenIdle() {
        if subscriptions.isEmpty {
            progressTimer?.invalidate()
            progressTimer = nil
        }
    }
}
