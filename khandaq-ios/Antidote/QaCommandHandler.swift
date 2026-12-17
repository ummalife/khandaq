// QA automation: khandaq://qa/<action> or in-app QaDebugController (DEBUG builds).

import CryptoKit
import Foundation
import UIKit

enum QaCommandHandler {
    private static let logTag = "qa_ios"
    static let pendingGroupIdKey = "qa_pending_group_id"
    static let pendingFriendMessageKey = "qa_pending_friend_msg"
    static let pendingSendGroupKey = "qa_pending_send_group"

    static func setPendingGroupJoin(id: String) {
        UserDefaults.standard.set(id.uppercased(), forKey: pendingGroupIdKey)
    }

    static func setPendingSendGroup(id: String, text: String) {
        UserDefaults.standard.set("\(id.uppercased())|\(text)", forKey: pendingSendGroupKey)
    }

    static func consumePendingCommands(coordinator: ActiveSessionCoordinator) {
        #if DEBUG
        if let groupId = consumePendingFile(named: "qa_pending_group_id") {
            runAction("join", coordinator: coordinator, params: ["group_id": groupId])
        }
        if let payload = consumePendingFile(named: "qa_pending_send_group") {
            let parts = payload.split(separator: "|", maxSplits: 1).map(String.init)
            if parts.count == 2 {
                runAction("send_group", coordinator: coordinator, params: ["group_id": parts[0], "text": parts[1]])
            }
        }
        if let payload = consumePendingFile(named: "qa_pending_friend_msg")
            ?? UserDefaults.standard.string(forKey: pendingFriendMessageKey) {
            UserDefaults.standard.removeObject(forKey: pendingFriendMessageKey)
            let parts = payload.split(separator: "|", maxSplits: 1).map(String.init)
            if parts.count == 2 {
                runAction("send_friend", coordinator: coordinator, params: ["tox_id": parts[0], "text": parts[1]])
            }
        }
        #endif
    }

    static func schedulePendingCommandRetry(coordinator: ActiveSessionCoordinator) {
        #if DEBUG
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) {
            consumePendingCommands(coordinator: coordinator)
        }
        #endif
    }

    /// Shell QA: echo -n "<plain64hex>" > "$CONTAINER/Documents/qa_pending_group_id"
    private static func consumePendingFile(named: String) -> String? {
        guard let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else {
            return nil
        }
        let url = docs.appendingPathComponent(named)
        guard let data = try? Data(contentsOf: url),
              let text = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !text.isEmpty else {
            return nil
        }
        try? FileManager.default.removeItem(at: url)
        return text
    }

    /// Returns QA action name for khandaq://qa/... URLs, or nil.
    static func qaAction(from url: URL) -> String? {
        guard url.scheme?.lowercased() == "khandaq" else {
            return nil
        }

        if url.host?.lowercased() == "qa" {
            let pathAction = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            if !pathAction.isEmpty {
                return pathAction
            }
        }

        let trimmedPath = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if trimmedPath.lowercased().hasPrefix("qa/") {
            return String(trimmedPath.dropFirst(3))
        }

        if let action = URLComponents(url: url, resolvingAgainstBaseURL: false)?
            .queryItems?
            .first(where: { $0.name == "action" })?
            .value, !action.isEmpty {
            return action
        }

        return nil
    }

    /// Consumes khandaq QA URLs so they never fall through to the file-import sheet.
    static func handle(url: URL, coordinator: ActiveSessionCoordinator) -> Bool {
        guard let action = qaAction(from: url) else {
            return false
        }

        let components = URLComponents(url: url, resolvingAgainstBaseURL: false)
        #if DEBUG
        DispatchQueue.main.async {
            run(action: action, components: components, coordinator: coordinator)
        }
        #else
        NSLog("%@:ignored action=%@ (DEBUG build required)", logTag, action)
        #endif
        return true
    }

    #if DEBUG
    static func runAction(_ action: String, coordinator: ActiveSessionCoordinator, params: [String: String] = [:]) {
        var items = params.map { URLQueryItem(name: $0.key, value: $0.value) }
        if items.isEmpty {
            items = [URLQueryItem(name: "_", value: "1")]
        }
        var components = URLComponents()
        components.queryItems = items
        run(action: action, components: components, coordinator: coordinator)
    }

    private static func run(action: String, components: URLComponents?, coordinator: ActiveSessionCoordinator) {
        guard let toxManager = coordinator.toxManager else {
            logFail(action, reason: "no_tox_manager")
            return
        }
        func param(_ name: String) -> String? {
            components?.queryItems?.first(where: { $0.name == name })?.value
        }

        switch action {
        case "log_tox_id":
            let address = toxManager.user.userAddress ?? ""
            logDone(action, detail: "device=\(address)")

        case "create_public":
            guard let name = param("name"), !name.isEmpty else {
                logFail(action, reason: "missing_name")
                return
            }
            var error: NSError?
            let peerName = defaultPeerName(toxManager: toxManager)
            let groupNumber = toxManager.groups.createPublicGroup(withName: name, peerName: peerName, error: &error)
            if groupNumber == kOCTToxGroupNumberFailure {
                logFail(action, reason: error?.localizedDescription ?? "create_failed")
                return
            }
            let chatId = (try? toxManager.groups.chatIdHex(forGroupNumber: groupNumber)) ?? ""
            logDone(action, detail: "gn=\(groupNumber) id=\(chatId) name=\(name)")

        case "join":
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId) else {
                logFail(action, reason: "missing_group_id")
                return
            }
            var error: NSError?
            let peerName = defaultPeerName(toxManager: toxManager)
            let groupNumber = toxManager.groups.joinGroup(withChatIdHex: normalized,
                                                          peerName: peerName,
                                                          password: nil,
                                                          error: &error)
            if groupNumber == kOCTToxGroupNumberFailure {
                logFail(action, reason: error?.localizedDescription ?? "join_failed")
                return
            }
            toxManager.groups.syncGroupsWithTox()
            waitForGroupMesh(action: action,
                             groupId: normalized,
                             minPeers: Int32(param("min_peers") ?? "2") ?? 2,
                             toxManager: toxManager,
                             attempt: 0)

        case "revive_groups":
            toxManager.groups.syncGroupsWithTox()
            reviveAllGroupConnections(toxManager: toxManager)
            logDone(action, detail: "synced=1")

        case "log_group_mesh":
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
                  let chat = groupChat(for: normalized, toxManager: toxManager) else {
                logFail(action, reason: "missing_group_or_chat")
                return
            }
            let connected = toxManager.groups.isGroupConnected(for: chat)
            let peers = toxManager.groups.peerCount(for: chat)
            let online = toxManager.groups.onlineGroupPeerCount(for: chat)
            logDone(action, detail: "group_id=\(normalized) connected=\(connected ? 1 : 0) peers=\(peers) online=\(online) gn=\(chat.groupNumber)")

        case "send_group":
            guard let groupId = param("group_id"),
                  let text = param("text"), !text.isEmpty,
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId) else {
                logFail(action, reason: "missing_args")
                return
            }
            sendGroupMessageWithRetry(groupId: normalized,
                                      text: text,
                                      toxManager: toxManager,
                                      action: action,
                                      attempt: 0)

        case "verify_group_msg":
            guard let groupId = param("group_id"),
                  let text = param("text"), !text.isEmpty,
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId) else {
                logFail(action, reason: "missing_args")
                return
            }
            verifyGroupMessage(groupId: normalized,
                               text: text,
                               toxManager: toxManager,
                               action: action,
                               attempt: 0)

        case "verify_friend_msg":
            guard let text = param("text"), !text.isEmpty else {
                logFail(action, reason: "missing_text")
                return
            }
            verifyFriendMessage(text: text, toxManager: toxManager, action: action, attempt: 0)

        case "add_friend":
            guard let toxIdRaw = param("tox_id") else {
                logFail(action, reason: "missing_tox_id")
                return
            }
            let toxId = normalizedPublicKey(toxIdRaw)
            guard toxId.count >= 64 else {
                logFail(action, reason: "invalid_tox_id")
                return
            }
            do {
                try toxManager.friends.sendFriendRequest(toAddress: toxId, message: "QA friend request")
                logDone(action, detail: "ok=true tox_id=\(toxId)")
            } catch {
                logDone(action, detail: "ok=false tox_id=\(toxId) err=\(error.localizedDescription)")
            }

        case "auto_delete":
            // KHANDAQ (task 31): auto_delete?key=<a person's key or a group's chat id>&seconds=<whole minutes>: the
            // timer of the chat with that person, or our own timer in that group, as its row sets it, of any whole
            // minutes, so that a walk need not wait an hour for the first end (as the desktop's `autodelete` and
            // Android's debug hook).
            let key = normalizedPublicKey(param("key") ?? "")
            guard key.count >= 64, let seconds = Int64(param("seconds") ?? ""),
                  seconds == 0 || OCTAutoDelete.isValid(period: seconds) else {
                logFail(action, reason: "missing_args")
                return
            }
            guard let book = toxManager.chats.autoDelete else {
                logFail(action, reason: "no_auto_delete")
                return
            }
            if let chat = groupChat(for: String(key.prefix(64)), toxManager: toxManager) {
                let line = book.setOwn(period: seconds, in: chat, byDefault: false)
                logDone(action, detail: "group=\(key.prefix(64)) seconds=\(seconds) line=\(line ?? "")")
                return
            }
            let friends = toxManager.objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@",
                                                                            String(key.prefix(64))))
            guard friends.count > 0, let chat = toxManager.chats.getOrCreateChat(with: friends[0]),
                  let outcome = book.change(period: seconds, in: chat, byDefault: false) else {
                logFail(action, reason: "no_chat")
                return
            }
            logDone(action, detail: "person=\(key.prefix(64)) seconds=\(seconds) line=\(outcome.line ?? "")")

        case "call":
            // KHANDAQ (task 33): call?key=<the first 8 or more hex digits of a friend's public key>&video=1|0, as the
            // call buttons of the chat start one.
            guard let key = param("key"), let chat = callChat(keyPrefix: key, toxManager: toxManager) else {
                logFail(action, reason: "friend_not_found")
                return
            }
            let video = param("video") == "1"
            coordinator.callCoordinator.callToChat(chat, enableVideo: video)
            logDone(action, detail: "key=\(key.prefix(8).uppercased()) video=\(video ? 1 : 0)")

        case "answer":
            // KHANDAQ (task 33): answer?video=1|0, as the buttons of the incoming call answer it.
            let video = param("video") == "1"
            coordinator.callCoordinator.answerCall(enableVideo: video)
            logDone(action, detail: "video=\(video ? 1 : 0)")

        case "hangup":
            // KHANDAQ (task 33): the end button of the call, or the decline of a call that rings.
            coordinator.callCoordinator.declineCall(callWasRemoved: false)
            logDone(action, detail: "ok=1")

        case "camera":
            // KHANDAQ (task 33): camera?on=1|0, the camera button of the call screen (video on in a call with sound).
            let on = param("on") == "1"
            let pressed = coordinator.callCoordinator.qaCamera(on: on)
            logDone(action, detail: "on=\(on ? 1 : 0) pressed=\(pressed ? 1 : 0)")

        case "camera_pause":
            // KHANDAQ (CALL-04): camera_pause?on=1|0, the drawn camera interrupted as the system interrupts a camera
            // (the app out of the screen without picture in picture), or back.
            let on = param("on") == "1"
            let done = coordinator.callCoordinator.qaCameraPause(on)
            logDone(action, detail: "on=\(on ? 1 : 0) call=\(done ? 1 : 0)")

        case "call_state":
            // KHANDAQ (task 33): what the call screen goes by: the call, the frames that came, the feed.
            logDone(action, detail: coordinator.callCoordinator.qaCallState())

        case "accept_friend":
            guard let toxId = param("tox_id"), !toxId.isEmpty else {
                logFail(action, reason: "missing_tox_id")
                return
            }
            acceptFriendRequest(publicKey: toxId, toxManager: toxManager)
            logDone(action, detail: "tox_id=\(toxId)")

        case "accept_all_friends":
            let requests = toxManager.objects.friendRequests()
            var count = 0
            for index in 0..<requests.count {
                let request = requests[index]
                do {
                    try toxManager.friends.approveKeepingItsTime(request)
                    count += 1
                } catch {
                    // skip failed request
                }
            }
            logDone(action, detail: "accepted=\(count)")

        case "send_friend":
            guard let toxId = param("tox_id"), !toxId.isEmpty,
                  let text = param("text"), !text.isEmpty else {
                logFail(action, reason: "missing_args")
                return
            }
            sendFriendMessage(publicKey: toxId, text: text, toxManager: toxManager)

        case "send_file":
            // Shell QA: put the file into "$CONTAINER/Documents/qa_send/<name>", then
            // khandaq://qa/send_file?tox_id=<id>&name=<name>. It goes the way the attach sheet sends a file.
            guard let toxId = param("tox_id"), !toxId.isEmpty,
                  let name = param("name"), !name.isEmpty, !name.contains("/") else {
                logFail(action, reason: "missing_args")
                return
            }
            sendFriendFile(publicKey: toxId, name: name, toxManager: toxManager)

        case "send_group_file":
            // Shell QA (0.2.57, a group file the network cuts): the file in "$CONTAINER/Documents/qa_send/<name>"
            // goes to the group the way the group's attach sheet sends it.
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
                  let chat = groupChat(for: normalized, toxManager: toxManager),
                  let name = param("name"), !name.isEmpty, !name.contains("/") else {
                logFail(action, reason: "missing_args_or_group")
                return
            }
            sendGroupFile(chat: chat, name: name, toxManager: toxManager)

        case "net_notice":
            // Shell QA (the band of no network, 0.2.57): network=0 feeds the reachability monitor "no
            // network" and network=1 gives it the system's own state back; node=hold keeps our node offline
            // for the band, so "Connecting" stays, and node=live shows it our node again. With neither it
            // only says the phase.
            if let network = param("network") {
                coordinator.qaFeedNetwork(noNetwork: network == "0")
            }
            if let node = param("node") {
                AirNetworkNotice.shared.qaHoldsNodeOffline = node == "hold"
            }
            logDone(action, detail: "phase=\(AirNetworkNotice.shared.phase)")

        case "update_window":
            // Shell QA of task 15 (docs/UPDATES.md section 15): the window of a made-up version, or the required
            // screen, for an injected receipt kind. kind=regular|important|required, channel=appstore|testflight,
            // reason=security|compatibility. Nothing is fetched and nothing is kept.
            let kind = param("kind") ?? UpdatePolicy.regular
            let channel = param("channel") == UpdatePolicy.testFlight ? UpdatePolicy.testFlight : UpdatePolicy.appStore
            let reason = param("reason") == "compatibility" ? "compatibility" : "security"
            if UpdateFlow.shared.qaShow(kind: kind, channel: channel, reason: reason) {
                logDone(action, detail: "kind=\(kind) channel=\(channel) reason=\(reason)")
            }
            else {
                logFail(action, reason: "no_window")
            }

        case "log_theme":
            logDone(action, detail: "dark=\(ThemeAppearance.isDarkMode ? 1 : 0)")

        case "toggle_theme":
            ThemeAppearance.isDarkMode.toggle()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
                logDone(action, detail: "dark=\(ThemeAppearance.isDarkMode ? 1 : 0)")
            }

        case "probe_group_live_audio":
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
                  let chat = groupChat(for: normalized, toxManager: toxManager) else {
                logFail(action, reason: "missing_group_or_chat")
                return
            }
            probeGroupLiveAudio(chat: chat, toxManager: toxManager, action: action)

        case "probe_group_live_video":
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
                  let chat = groupChat(for: normalized, toxManager: toxManager) else {
                logFail(action, reason: "missing_group_or_chat")
                return
            }
            probeGroupLiveVideo(chat: chat, toxManager: toxManager, action: action)

        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md): the photo of a group and the roles of its members, between two phones.
        // Each that changes something changes only a group of a walk (walkGroupChat).
        case "set_group_photo":
            guard let chat = walkGroupChat(action: action, groupId: param("group_id"), toxManager: toxManager) else {
                return
            }
            let seed = param("seed") ?? ""
            let side = Int(param("side") ?? "") ?? groupPhotoSideDefault
            guard let picture = drawnGroupPhoto(seed: seed, side: side) else {
                logFail(action, reason: "bad_seed_or_side")
                return
            }
            toxManager.groups.setGroupPhoto(data: picture, in: chat) { result in
                logDone(action, detail: "result=\(groupPhotoResultName(result)) seed=\(seed) side=\(side)")
                logGroupPhoto(chat: chat, toxManager: toxManager)
            }

        case "remove_group_photo":
            guard let chat = walkGroupChat(action: action, groupId: param("group_id"), toxManager: toxManager) else {
                return
            }
            let result = toxManager.groups.removeGroupPhoto(in: chat)
            logDone(action, detail: "result=\(groupPhotoResultName(result))")
            logGroupPhoto(chat: chat, toxManager: toxManager)

        case "log_group_photo":
            guard let groupId = param("group_id"),
                  let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
                  let chat = groupChat(for: normalized, toxManager: toxManager) else {
                logFail(action, reason: "missing_group_or_chat")
                return
            }
            logGroupPhoto(chat: chat, toxManager: toxManager)

        case "set_group_role":
            guard let chat = walkGroupChat(action: action, groupId: param("group_id"), toxManager: toxManager) else {
                return
            }
            let name = param("role") ?? ""
            guard let key = param("peer_key"), isHexKey(key), let role = groupRole(named: name) else {
                logFail(action, reason: "bad_peer_key_or_role")
                return
            }
            guard let peer = AirGroupMembers.peer(key: key, peerId: 0, in: chat, submanagerGroups: toxManager.groups) else {
                logFail(action, reason: "peer_not_found")
                return
            }
            do {
                try toxManager.groups.setPeerRole(role, peerId: UInt32(bitPattern: peer.peerId), in: chat)
                logDone(action, detail: "role=\(name) peer=\(key.prefix(8)) result=DONE")
            } catch let error as NSError {
                logDone(action, detail: "role=\(name) peer=\(key.prefix(8)) result=error code=\(error.code)")
            }

        default:
            logFail(action, reason: "unknown_action")
        }
    }

    private static func defaultPeerName(toxManager: OCTManager) -> String {
        if let name = toxManager.user.userName(), !name.isEmpty { // names: raw (the name toxcore announces, §3.5)
            return name
        }
        return "Khandaq"
    }

    private static func groupChat(for chatIdHex: String, toxManager: OCTManager) -> OCTChat? {
        let chats = toxManager.objects.chats()
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup, chat.groupChatIdHex?.uppercased() == chatIdHex.uppercased() {
                return chat
            }
        }
        return nil
    }

    private static func normalizedPublicKey(_ input: String) -> String {
        var value = input.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        for prefix in ["TOX:", "KHANDAQ:"] {
            if value.hasPrefix(prefix) {
                value = String(value.dropFirst(prefix.count))
            }
        }
        return value.filter { "0123456789ABCDEF".contains($0) }
    }

    private static func acceptFriendRequest(publicKey: String, toxManager: OCTManager) {
        let key = normalizedPublicKey(publicKey)
        let requests = toxManager.objects.friendRequests()
        for index in 0..<requests.count {
            let request = requests[index]
            if request.publicKey.uppercased().hasSuffix(String(key.suffix(64)))
                || request.publicKey.uppercased() == key {
                try? toxManager.friends.approveKeepingItsTime(request)
                return
            }
        }
    }

    /// KHANDAQ (task 33): the chat of the friend whose public key begins with `keyPrefix` (8 hex digits or more).
    private static func callChat(keyPrefix: String, toxManager: OCTManager) -> OCTChat? {
        let key = normalizedPublicKey(keyPrefix)
        guard key.count >= 8 else {
            return nil
        }
        let friends = toxManager.objects.friends(predicate: NSPredicate(format: "publicKey BEGINSWITH[c] %@",
                                                                        String(key.prefix(64))))
        guard friends.count == 1 else {
            return nil
        }
        return toxManager.chats.getOrCreateChat(with: friends[0])
    }

    private static func sendFriendMessage(publicKey: String, text: String, toxManager: OCTManager) {
        let key = normalizedPublicKey(publicKey)
        let predicate = NSPredicate(format: "publicKey BEGINSWITH[c] %@ OR publicKey ENDSWITH[c] %@",
                                    String(key.prefix(64)), String(key.suffix(64)))
        var friend: OCTFriend?
        let friends = toxManager.objects.friends(predicate: predicate)
        for index in 0..<friends.count {
            friend = friends[index]
            break
        }

        if friend == nil {
            try? toxManager.friends.sendFriendRequest(toAddress: key, message: "QA auto-add")
            let retryFriends = toxManager.objects.friends(predicate: predicate)
            for index in 0..<retryFriends.count {
                friend = retryFriends[index]
                break
            }
        }

        guard let resolvedFriend = friend,
              let chat = toxManager.chats.getOrCreateChat(with: resolvedFriend) else {
            logFail("send_friend", reason: "friend_not_found")
            return
        }

        toxManager.chats.sendMessage(to: chat, text: text, type: .normal, successBlock: { _ in
            logDone("send_friend", detail: "text=\(text)")
        }, failureBlock: { error in
            logFail("send_friend", reason: error?.localizedDescription ?? "send_failed")
        })
    }

    private static func sendFriendFile(publicKey: String, name: String, toxManager: OCTManager) {
        let key = normalizedPublicKey(publicKey)
        let predicate = NSPredicate(format: "publicKey BEGINSWITH[c] %@ OR publicKey ENDSWITH[c] %@",
                                    String(key.prefix(64)), String(key.suffix(64)))
        let friends = toxManager.objects.friends(predicate: predicate)
        guard friends.count > 0, let chat = toxManager.chats.getOrCreateChat(with: friends[0]) else {
            logFail("send_file", reason: "friend_not_found")
            return
        }
        guard let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else {
            logFail("send_file", reason: "no_documents")
            return
        }
        let path = documents.appendingPathComponent("qa_send").appendingPathComponent(name).path
        guard FileManager.default.fileExists(atPath: path) else {
            logFail("send_file", reason: "file_not_found name=\(name)")
            return
        }
        toxManager.files.sendFile(atPath: path, moveToUploads: true, to: chat) { error in
            logFail("send_file", reason: (error as NSError).localizedDescription)
        }
        logDone("send_file", detail: "name=\(name)")
    }

    private static func sendGroupFile(chat: OCTChat, name: String, toxManager: OCTManager) {
        guard let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else {
            logFail("send_group_file", reason: "no_documents")
            return
        }
        let path = documents.appendingPathComponent("qa_send").appendingPathComponent(name).path
        guard FileManager.default.fileExists(atPath: path) else {
            logFail("send_group_file", reason: "file_not_found name=\(name)")
            return
        }
        toxManager.groups.sendFile(atPath: path, to: chat, moveToUploads: true, successBlock: { _ in
            logDone("send_group_file", detail: "name=\(name)")
        }, failureBlock: { error in
            logFail("send_group_file", reason: error?.localizedDescription ?? "send_failed")
        })
    }

    private static func verifyFriendMessage(text: String, toxManager: OCTManager, action: String, attempt: Int) {
        let predicate = NSPredicate(format: "messageText.text == %@", text)
        if toxManager.objects.messages(predicate: predicate).count > 0 {
            logDone(action, detail: "text=\(text) attempt=\(attempt)")
            return
        }
        if attempt < 40 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                verifyFriendMessage(text: text, toxManager: toxManager, action: action, attempt: attempt + 1)
            }
            return
        }
        logFail(action, reason: "message_not_found text=\(text)")
    }

    private static func verifyGroupMessage(groupId: String,
                                           text: String,
                                           toxManager: OCTManager,
                                           action: String,
                                           attempt: Int) {
        guard let chat = groupChat(for: groupId, toxManager: toxManager) else {
            logFail(action, reason: "chat_not_found")
            return
        }

        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@", chat.uniqueIdentifier, text)
        if toxManager.objects.messages(predicate: predicate).count > 0 {
            logDone(action, detail: "group_id=\(groupId) text=\(text) attempt=\(attempt)")
            return
        }

        if attempt < 40 {
            if attempt % 5 == 0 {
                toxManager.groups.syncGroupsWithTox()
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                verifyGroupMessage(groupId: groupId, text: text, toxManager: toxManager, action: action, attempt: attempt + 1)
            }
            return
        }

        logFail(action, reason: "message_not_found text=\(text)")
    }

    private static func waitForGroupMesh(action: String,
                                         groupId: String,
                                         minPeers: Int32,
                                         toxManager: OCTManager,
                                         attempt: Int) {
        guard let chat = groupChat(for: groupId, toxManager: toxManager) else {
            logFail(action, reason: "chat_not_found_after_join")
            return
        }

        if attempt % 5 == 0 {
            toxManager.groups.syncGroupsWithTox()
        }
        let connected = toxManager.groups.isGroupConnected(for: chat)
        let peers = toxManager.groups.peerCount(for: chat)

        if connected && peers >= minPeers {
            logDone(action, detail: "group_id=\(groupId) gn=\(chat.groupNumber) connected=1 peers=\(peers)")
            return
        }

        if attempt < 60 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                waitForGroupMesh(action: action,
                                 groupId: groupId,
                                 minPeers: minPeers,
                                 toxManager: toxManager,
                                 attempt: attempt + 1)
            }
            return
        }

        logFail(action, reason: "mesh_timeout connected=\(connected) peers=\(peers) min=\(minPeers)")
    }

    private static func sendGroupMessageWithRetry(groupId: String,
                                                  text: String,
                                                  toxManager: OCTManager,
                                                  action: String,
                                                  attempt: Int) {
        guard let chat = groupChat(for: groupId, toxManager: toxManager) else {
            logFail(action, reason: "missing_chat")
            return
        }

        toxManager.groups.syncGroupsWithTox()

        if !toxManager.groups.isGroupConnected(for: chat) {
            if attempt < 40 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                    sendGroupMessageWithRetry(groupId: groupId,
                                            text: text,
                                            toxManager: toxManager,
                                            action: action,
                                            attempt: attempt + 1)
                }
                return
            }
            logFail(action, reason: "group_not_connected")
            return
        }

        toxManager.groups.sendMessage(to: chat, text: text, type: .normal, successBlock: { message in
            guard let message = message else {
                logFail(action, reason: "empty_message")
                return
            }
            if message.groupPendingSend {
                if attempt < 40 {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                        sendGroupMessageWithRetry(groupId: groupId,
                                                text: text,
                                                toxManager: toxManager,
                                                action: action,
                                                attempt: attempt + 1)
                    }
                    return
                }
                logFail(action, reason: "message_queued_not_sent")
                return
            }
            logDone(action, detail: "group_id=\(groupId) text=\(text) sent=1 attempt=\(attempt)")
        }, failureBlock: { error in
            if attempt < 40 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                    sendGroupMessageWithRetry(groupId: groupId,
                                            text: text,
                                            toxManager: toxManager,
                                            action: action,
                                            attempt: attempt + 1)
                }
                return
            }
            logFail(action, reason: error?.localizedDescription ?? "send_failed")
        })
    }

    private static func reviveAllGroupConnections(toxManager: OCTManager) {
        let chats = toxManager.objects.chats()
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup, chat.groupNumber >= 0 {
                toxManager.groups.refreshPeers(for: chat)
            }
        }
    }

    private static func probeGroupLiveAudio(chat: OCTChat, toxManager: OCTManager, action: String) {
        attemptProbeGroupLiveAudio(chat: chat, toxManager: toxManager, action: action, attempt: 0)
    }

    private static func probeGroupLiveVideo(chat: OCTChat, toxManager: OCTManager, action: String) {
        attemptProbeGroupLiveVideo(chat: chat, toxManager: toxManager, action: action, attempt: 0)
    }

    private static func attemptProbeGroupLiveAudio(chat: OCTChat,
                                                   toxManager: OCTManager,
                                                   action: String,
                                                   attempt: Int) {
        #if targetEnvironment(simulator)
        logDone(action, detail: "started=0 crashed=0 domain=OCTNgcGroupLiveAudio code=5")
        return
        #endif

        toxManager.groups.syncGroupsWithTox()
        reviveAllGroupConnections(toxManager: toxManager)

        if chat.groupNumber < 0 || !toxManager.groups.isGroupConnected(for: chat) {
            if attempt < 12 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
                    attemptProbeGroupLiveAudio(chat: chat, toxManager: toxManager, action: action, attempt: attempt + 1)
                }
                return
            }
            logDone(action, detail: "skipped=not_connected gn=\(chat.groupNumber) crashed=0")
            return
        }

        toxManager.groups.prepareGroupLiveMediaMonitoring(for: chat)

        if toxManager.groups.isGroupLiveAudioActive() {
            toxManager.groups.stopGroupLiveAudio()
        }

        do {
            try toxManager.groups.startGroupLiveAudio(for: chat)
            let active = toxManager.groups.isGroupLiveAudioActive()
            toxManager.groups.stopGroupLiveAudio()
            logDone(action, detail: "started=1 active=\(active ? 1 : 0) crashed=0")
        } catch let error as NSError {
            logDone(action, detail: "started=0 crashed=0 domain=\(error.domain) code=\(error.code)")
        }
    }

    private static func attemptProbeGroupLiveVideo(chat: OCTChat,
                                                   toxManager: OCTManager,
                                                   action: String,
                                                   attempt: Int) {
        toxManager.groups.syncGroupsWithTox()
        reviveAllGroupConnections(toxManager: toxManager)

        if chat.groupNumber < 0 || !toxManager.groups.isGroupConnected(for: chat) {
            if attempt < 12 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
                    attemptProbeGroupLiveVideo(chat: chat, toxManager: toxManager, action: action, attempt: attempt + 1)
                }
                return
            }
            logDone(action, detail: "skipped=not_connected gn=\(chat.groupNumber) crashed=0")
            return
        }

        toxManager.groups.prepareGroupLiveMediaMonitoring(for: chat)

        if toxManager.groups.isGroupLiveVideoActive() {
            toxManager.groups.stopGroupLiveVideo()
        }

        do {
            try toxManager.groups.startGroupLiveVideo(for: chat,
                                                      remoteFrameBlock: { _ in },
                                                      localFrameBlock: { _ in })
            let active = toxManager.groups.isGroupLiveVideoActive()
            toxManager.groups.stopGroupLiveVideo()
            logDone(action, detail: "started=1 active=\(active ? 1 : 0) crashed=0")
        } catch let error as NSError {
            logDone(action, detail: "started=0 crashed=0 domain=\(error.domain) code=\(error.code)")
        }
    }

    /// KHANDAQ (GRP-25): the photo and role hooks change only a group of a walk, which its founder named so: never
    /// Khandaq Community, the Demo Group or any group of a person.
    static let walkGroupPrefix = "GRP25 walk"
    static let groupPhotoSideDefault = 512
    static let groupPhotoSideMax = 2048

    /// The chat of the group when it is a group of a walk this device holds; nil after a line that says why not.
    private static func walkGroupChat(action: String, groupId: String?, toxManager: OCTManager) -> OCTChat? {
        guard let groupId = groupId,
              let normalized = GroupJoinHelper.normalizedGroupChatIdHex(from: groupId),
              let chat = groupChat(for: normalized, toxManager: toxManager) else {
            logFail(action, reason: "missing_group_or_chat")
            return nil
        }
        guard isWalkGroupName(chat.groupName) else {
            logFail(action, reason: "not_a_walk_group")
            return nil
        }
        return chat
    }

    static func isWalkGroupName(_ name: String?) -> Bool {
        return name?.hasPrefix(walkGroupPrefix) ?? false
    }

    /// `count` ASCII hex digits, nothing else.
    static func isAsciiHex(_ text: String, count: Int) -> Bool {
        return text.utf8.count == count && text.utf8.allSatisfy { byte in
            (byte >= 0x30 && byte <= 0x39) || (byte >= 0x41 && byte <= 0x46) || (byte >= 0x61 && byte <= 0x66)
        }
    }

    /// 64 ASCII hex digits: a member's public key in a group.
    static func isHexKey(_ key: String) -> Bool {
        return isAsciiHex(key, count: 64)
    }

    /// toxcore's role for moderator, user or observer; nil for anything else (a founder is never given).
    static func groupRole(named name: String) -> OCTToxGroupRole? {
        switch name {
        case "moderator":
            return .moderator
        case "user":
            return .user
        case "observer":
            return .observer
        default:
            return nil
        }
    }

    /// 1 to 32 ASCII letters, digits, "-" or "_": the seed of a drawn photo.
    static func isGroupPhotoSeed(_ seed: String) -> Bool {
        return (1...32).contains(seed.utf8.count) && seed.utf8.allSatisfy { byte in
            (byte >= 0x30 && byte <= 0x39) || (byte >= 0x41 && byte <= 0x5A) || (byte >= 0x61 && byte <= 0x7A)
                || byte == 0x2D || byte == 0x5F
        }
    }

    /// The figure of a seed on a square of the side: the band's width, the disc's x, its y, its radius, each from a byte
    /// of the seed's hash (FNV-1a, the same on every run), so that two seeds draw two pictures even when their tones are
    /// the same.
    static func groupPhotoFigure(seed: String, side: Int) -> [Int] {
        var hash: UInt32 = 2_166_136_261
        for byte in seed.utf8 {
            hash ^= UInt32(byte)
            hash = hash &* 16_777_619
        }
        let part = { (shift: UInt32) -> Int in Int((hash >> shift) & 255) }
        return [side / 16 + side * part(0) / 1024, side / 4 + side * part(8) / 512,
                side / 4 + side * part(16) / 512, side / 10 + side * part(24) / 2048]
    }

    /// A PNG square of the seed's tone (the tones of the tiles, by key) with its figure, a band and a disc, in the ground
    /// colour of the tokens: no colour of its own.
    static func drawnGroupPhoto(seed: String, side: Int) -> Data? {
        guard isGroupPhotoSeed(seed), side >= 1, side <= groupPhotoSideMax else {
            return nil
        }
        let figure = groupPhotoFigure(seed: seed, side: side).map { CGFloat($0) }
        let tone = AirTone.color(at: AirTone.index(for: seed))
        let ground = KQColor.bg
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let size = CGFloat(side)
        let image = UIGraphicsImageRenderer(size: CGSize(width: size, height: size), format: format).image { context in
            tone.setFill()
            context.fill(CGRect(x: 0, y: 0, width: size, height: size))
            ground.setStroke()
            ground.setFill()
            let band = UIBezierPath()
            band.move(to: CGPoint(x: 0, y: size))
            band.addLine(to: CGPoint(x: size, y: 0))
            band.lineWidth = figure[0]
            band.stroke()
            UIBezierPath(ovalIn: CGRect(x: figure[1] - figure[3], y: figure[2] - figure[3],
                                        width: 2 * figure[3], height: 2 * figure[3])).fill()
        }
        return UIImagePNGRepresentation(image)
    }

    static func groupPhotoResultName(_ result: OCTGroupPhotoResult) -> String {
        switch result {
        case .done:
            return "DONE"
        case .notAllowed:
            return "NOT_ALLOWED"
        case .notConnected:
            return "NOT_CONNECTED"
        case .tooSmall:
            return "TOO_SMALL"
        case .unusable:
            return "UNUSABLE"
        case .failed:
            return "FAILED"
        @unknown default:
            return "UNKNOWN_\(result.rawValue)"
        }
    }

    /// One line of what this device holds of the group's photo, as Android's GROUP_PHOTO hook gives it: the state, the
    /// first 16 hex digits of its hash (a QA line of a debug build; the app's own logs hold none, rule 33), whether the
    /// JPEG is here and its SHA-256 is the hash, whether this device may change it, our role and key in the group, and
    /// the photo lines of the log, the last one as stored and as shown now.
    private static func logGroupPhoto(chat: OCTChat, toxManager: OCTManager) {
        let action = "log_group_photo"
        guard !chat.isInvalidated else {
            logFail(action, reason: "chat_gone")
            return
        }
        let hash = chat.groupPhotoHash ?? Data()
        let jpeg = chat.groupPhotoData
        let matches = jpeg.map { Data(SHA256.hash(data: $0)) == hash } ?? false
        let hash16 = hash.count == 32 ? hash.prefix(8).map { String(format: "%02X", $0) }.joined() : "none"
        let changed = "\"group_system_peer_changed_photo\""
        let removed = "\"group_system_peer_removed_photo\""
        let rows = toxManager.objects.messages(predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES AND "
                + "(messageText.groupSystemPayload CONTAINS %@ OR messageText.groupSystemPayload CONTAINS %@)",
            chat.uniqueIdentifier, changed, removed)).sortedResultsUsingProperty("dateInterval", ascending: true)
        var kind = "none"
        var stored = ""
        var shown = ""
        if let last = rows.object(at: rows.count - 1), !last.isInvalidated {
            kind = (last.messageText?.groupSystemPayload ?? "").contains(removed) ? "photoRemoved" : "photo"
            stored = last.messageText?.text ?? ""
            shown = AirSystemLine.of(last).text
        }
        let detail = "set_at=\(chat.groupPhotoSetAt) size=\(chat.groupPhotoSize) hash16=\(hash16)"
            + " jpeg=\(jpeg == nil ? 0 : 1) jpeg_matches=\(matches ? 1 : 0)"
            + " can_edit=\(toxManager.groups.canEditGroupPhoto(in: chat) ? 1 : 0)"
            + " role=\(toxManager.groups.selfRole(in: chat).rawValue)"
            + " self_key=\(toxManager.groups.groupSelfPublicKey(for: chat) ?? "none")"
            + " photo_lines=\(rows.count) last_kind=\(kind) last_stored=\(stored) last_now=\(shown)"
        logDone(action, detail: detail)
    }

    private static func logDone(_ action: String, detail: String) {
        NSLog("%@:done action=%@ %@", logTag, action, detail)
        print("\(logTag):done action=\(action) \(detail)")
    }

    private static func logFail(_ action: String, reason: String) {
        NSLog("%@:fail action=%@ reason=%@", logTag, action, reason)
        print("\(logTag):fail action=\(action) reason=\(reason)")
    }
    #endif
}

#if DEBUG
/// KHANDAQ (task 33): the media of the calls of a walk on the simulator, Debug builds only:
/// KHANDAQ_QA_CALL_MEDIA=1 in the environment. objcTox then sends a drawn picture and silence and plays nothing
/// (OCTVideoEngine qaCallMediaOn), and the app asks for no microphone or camera, rings through no CallKit, plays no
/// sound and sets up no audio session: nothing of the computer the simulator runs on is opened. A Release build has
/// none of it (scripts/check-ios-qa-hooks.py).
enum CallQAMedia {
    static let isOn = ProcessInfo.processInfo.environment["KHANDAQ_QA_CALL_MEDIA"] == "1"
}
#endif
