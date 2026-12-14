// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
    Bridge between objcTox subscriber and chat progress protocol.
 */
class ChatProgressBridge: NSObject, ChatProgressProtocol {
    var updateProgress: ((_ progress: Float) -> Void)?
    var updateEta: ((_ eta: CFTimeInterval, _ bytesPerSecond: OCTToxFileSize) -> Void)?
}

extension ChatProgressBridge: OCTSubmanagerFilesProgressSubscriber {
    func submanagerFiles(onProgressUpdate progress: Float, message: OCTMessageAbstract) {
        // KHANDAQ (task 15): a file that moves holds the update window and its action (UpdateBusy).
        UpdateBusy.noteFileProgress()
        if let messageId = message.uniqueIdentifier {
            FileTransferStallWatcher.shared.progressReceived(for: messageId)
            // KHANDAQ (media albums, DESIGN-media-albums.md 2.6): an item of an album that moves keeps its album's
            // empty cells.
            if message.messageFile?.fileIdHex?.uppercased().hasPrefix(MediaAlbum.tagPrefixHex) == true {
                MediaAlbumMotion.shared.touch(messageId)
            }
        }
        DispatchQueue.main.async { [weak self] in
            self?.updateProgress?(progress)
        }
    }

    func submanagerFiles(onEtaUpdate eta: CFTimeInterval, bytesPerSecond: OCTToxFileSize, message: OCTMessageAbstract) {
        DispatchQueue.main.async { [weak self] in
            self?.updateEta?(eta, bytesPerSecond)
        }
    }
}

/** Live group file transfer progress for visible cells. */
final class ChatGroupProgressBridge: NSObject, ChatProgressProtocol {
    var updateProgress: ((_ progress: Float) -> Void)?
    var updateEta: ((_ eta: CFTimeInterval, _ bytesPerSecond: OCTToxFileSize) -> Void)?

    /// KHANDAQ (task 10, power P3): stops while the app is in the background.
    private var timer: ForegroundTimer?
    private weak var message: OCTMessageAbstract?
    private var lastBytes: OCTToxFileSize = 0
    private var lastTs: CFTimeInterval = 0

    func observe(_ message: OCTMessageAbstract) {
        self.message = message
        timer?.invalidate()
        timer = ForegroundTimer(interval: 0.25) { [weak self] in
            self?.poll()
        }
        poll()
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        message = nil
    }

    deinit {
        stop()
    }

    private func poll() {
        guard let message = message, let file = message.messageFile else {
            stop()
            return
        }

        guard file.fileType == .loading else {
            stop()
            return
        }

        let progress = file.groupTransferProgress
        updateProgress?(progress)

        if progress > 0, file.fileSize > 0 {
            let done = OCTToxFileSize(Double(file.fileSize) * Double(progress))
            let speed = estimateSpeed(bytesDone: done)
            if speed > 0 {
                updateEta?(0, speed)
            }
        }
    }

    private func estimateSpeed(bytesDone: OCTToxFileSize) -> OCTToxFileSize {
        let now = CFAbsoluteTimeGetCurrent()
        defer {
            lastBytes = bytesDone
            lastTs = now
        }

        guard lastTs > 0, bytesDone > lastBytes else {
            return 0
        }
        // KHANDAQ (task 15): a group file that moves holds the update window and its action (UpdateBusy).
        UpdateBusy.noteFileProgress()

        let delta = max(now - lastTs, 0.001)
        return OCTToxFileSize(Double(bytesDone - lastBytes) / delta)
    }
}
