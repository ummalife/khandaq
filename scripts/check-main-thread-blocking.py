#!/usr/bin/env python3
"""KHANDAQ gate — the main thread must never wait on something that may never happen.

Play reported a user-perceived ANR rate of 2.17% against a crash rate of 0.00%: nothing was
failing, something was hanging. The mechanism was a wait that no longer had any way to end.

AudioRecording's thread waited on `native_audio_engine_running` and on nothing else. That flag
belongs to AudioReceiver, which sets it only after NativeAudio.createEngine() returns — inside a
try/catch, so a device where the engine fails to start leaves it false forever. close() set
`stopped`, which the loop did not read. AudioReceiver.close() set the flag to false, which is the
very value the loop was waiting to leave. And stop_audio_system() then join()ed that thread with no
timeout from the main thread — ConferenceAudioActivity.onPause() among the callers. Every part was
reachable; together they were a permanent freeze.

Four things are asserted here, and each is the general form of one of those parts rather than the
single line that was wrong. The bug in this repository has repeatedly been a protection applied to
one path and not to its neighbour, so a gate that pins one line is worth very little.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TRIFA = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa"

failures: list[str] = []


def body(text: str, start_pat: str) -> str:
    """Source from the line matching start_pat to the end of that brace-balanced block."""
    m = re.search(start_pat, text)
    if not m:
        return ""
    i = text.index("{", m.end() - 1) if "{" not in m.group(0) else m.start() + m.group(0).index("{")
    depth, j = 0, i
    while j < len(text):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            depth -= 1
            if depth == 0:
                return text[i:j + 1]
        j += 1
    return text[i:]


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return "\n".join(l for l in text.splitlines() if not l.strip().startswith("//"))


# ---------------------------------------------------------------- 1. no new unbounded Thread.join()
#
# Every argument-less .join() left in the package is listed here with the reason it is allowed to
# stay. The point is not the current tally — it is that adding a new one anywhere fails this gate
# until somebody writes down why the main thread can afford to wait on it forever.
ALLOWED_BARE_JOINS = {
    # file                            exact source line                       count  why
    ("TrifaToxService.java", "ToxServiceThread.join();"): (
        1, "runs on the background thread started at stop_tox_fg:457, and precedes tox_kill() — "
           "bounding it would let native teardown race the iterate loop"),
    ("ConferenceAudioActivity.java", "t.join();"): (
        3, "a bare join on the legacy conference path (the group screen's own, in set_peer_names_and_avatars, "
           "went with task 19A)"),
    ("ConferenceMessageListActivity.java", "t.join();"): (
        2, "same shape as above, on the legacy conference path"),
    ("HelperGeneric.java", "new_thread.join();"): (
        1, "toxav video send path — runs on the encoder thread, never the main thread"),
    ("HelperGeneric.java", "new_thread2.join();"): (
        1, "same"),
    ("KhandaqCommunity.java", "final boolean joined = join.join();"): (
        1, "not a Thread: KhandaqCommunity.Join, the app's join of Khandaq Community by chat id. autoJoin "
           "calls it only from joinIfDue, on the khandaq-community-join thread that "
           "CommunityAutoJoin.onNodeConnected starts, never on the main thread"),
    ("ProfileStore.java", "final Opened found = underWay.done.join();"): (
        1, "not a Thread: the CompletableFuture of the profile's open under way (one open at a time, SYS-03). "
           "ProfileStore.open refuses the main thread with an IllegalStateException just above it, so only its "
           "own threads (MainActivity.onCreate's open, the sign-in page's kq-open) ever wait here"),
}

seen: dict[tuple[str, str], int] = {}
for path in sorted(TRIFA.glob("*.java")):
    for line in strip_comments(path.read_text(encoding="utf-8", errors="replace")).splitlines():
        stripped = line.strip()
        # Thread.join() only — CompletableFuture/byte-buffer .join() take no timeout and are not threads.
        if not re.search(r"\b(?!complete)\w+\.join\(\s*\)\s*;", stripped):
            continue
        seen[(path.name, stripped)] = seen.get((path.name, stripped), 0) + 1

for key, count in sorted(seen.items()):
    allowed = ALLOWED_BARE_JOINS.get(key)
    if allowed is None:
        failures.append(
            f"{key[0]}: new unbounded join — {key[1]!r}. If the main thread can reach it, give it a "
            f"timeout; if it cannot, add it to ALLOWED_BARE_JOINS with the reason.")
    elif count != allowed[0]:
        failures.append(
            f"{key[0]}: {count} occurrences of {key[1]!r}, expected {allowed[0]} — a new unbounded "
            f"join joined an allowed one and inherited its exemption without being looked at.")

for key, (expected, _why) in sorted(ALLOWED_BARE_JOINS.items()):
    if key not in seen:
        failures.append(
            f"{key[0]}: allowlisted join {key[1]!r} is gone — good, but drop it from "
            f"ALLOWED_BARE_JOINS so the list keeps meaning something.")

# ------------------------------------------- 2. the audio shutdown path the main thread walks
for fname, method in [("HelperGeneric.java", r"static void stop_audio_system\(\)"),
                      ("HelperGeneric.java", r"static void stop_ngc_audio_system\(\)"),
                      ("ConferenceAudioActivity.java", r"protected void onPause\(\)"),
                      ("ConfGroupAudioService.java", r"public static void stop_me\("),
                      ("GroupGroupAudioService.java", r"public static void stop_me\("),
                      ("CallAudioService.java", r"public static void stop_me\("),
                      ("CallingWaitingActivity.java", r"public static void stop_me\(")]:
    text = strip_comments((TRIFA / fname).read_text(encoding="utf-8", errors="replace"))
    src = body(text, method)
    if not src:
        failures.append(f"{fname}: {method} not found — this gate is aimed at a method that moved")
        continue
    if re.search(r"\b\w+\.join\(\s*\)\s*;", src):
        failures.append(
            f"{fname}: {method.strip()} joins a thread with no timeout, and the main thread reaches "
            f"it — this is the shape that froze the app, not a slow path.")

# ------------------------------------------- 3. the wait that could never end must still be bounded
rec = strip_comments((TRIFA / "AudioRecording.java").read_text(encoding="utf-8", errors="replace"))
pred = body(rec, r"static boolean should_keep_waiting_for_engine\(")
if not pred:
    failures.append(
        "AudioRecording.java: should_keep_waiting_for_engine is gone. The wait condition is a pure "
        "predicate so NativeAudioEngineWaitTest can hold it — inline it again and nothing checks "
        "that this wait ends.")
else:
    if "stop_requested" not in pred:
        failures.append(
            "AudioRecording.java: the native-engine wait ignores `stopped` again. close() would then "
            "have no way to end it — the flag it waits on belongs to AudioReceiver, and "
            "AudioReceiver.close() sets that flag to the very value the wait is trying to leave.")
    if "timeout_ms" not in pred:
        failures.append("AudioRecording.java: the native-engine wait has no deadline")
    if "engine_running" not in pred:
        failures.append("AudioRecording.java: the native-engine wait no longer reads the engine flag")

loop = re.search(r"while\s*\(\s*should_keep_waiting_for_engine\((.*?)\)\s*\)", rec, re.S)
if not loop:
    failures.append("AudioRecording.java: the wait loop no longer goes through should_keep_waiting_for_engine")
else:
    args = loop.group(1)
    for needed in ("native_audio_engine_running", "stopped", "NATIVE_AUDIO_ENGINE_START_TIMEOUT_MS"):
        if needed not in args:
            failures.append(
                f"AudioRecording.java: the wait loop no longer passes {needed} — the predicate is "
                f"tested, but not with what the thread actually reads.")
if "semaphore_audioprocessing_02.release();" not in rec.split("StartREC")[0]:
    failures.append(
        "AudioRecording.java: the give-up branch no longer releases semaphore_audioprocessing_02 — "
        "the thread exits and audio stays dead until the process restarts.")

# ------------------------------------------- 4. no full peer walk for a message that mentions nobody
mention = strip_comments((TRIFA / "GroupMentionHelper.java").read_text(encoding="utf-8", errors="replace"))
outgoing = body(mention, r"static List<MentionEntry> collectMentionsForOutgoing\(")
if not outgoing:
    failures.append("GroupMentionHelper.java: collectMentionsForOutgoing not found")
else:
    guard = outgoing.find("indexOf('@')")
    walk = outgoing.find("collect_group_members_for_display")
    if guard < 0 or (walk >= 0 and guard > walk):
        failures.append(
            "GroupMentionHelper.java: collectMentionsForOutgoing enumerates every peer before it "
            "checks for an '@'. That walk carries JNI and SQLCipher and runs on the main thread for "
            "every outgoing group message, nearly all of which mention nobody.")

# ------------------------------------------- 5. registration must not poll the database on a tick
cap = strip_comments((TRIFA / "KhandaqPushCapability.java").read_text(encoding="utf-8", errors="replace"))
if re.search(r"Thread\.sleep\(\s*250\s*\)", cap):
    failures.append(
        "KhandaqPushCapability.java: a 250ms poll is back. get_g_opts is two SELECTs, so that is "
        "eight a second for thirty seconds per contact, through the one shared JDBC connection "
        "behind a FAIR lock (OrmaDatabase:31, :37) — fair means the main thread queues behind it.")
if "private static String awaitNonce(" not in cap:
    failures.append("KhandaqPushCapability.java: awaitNonce is gone")
else:
    for caller in ("challenge", "register"):
        src = body(cap, rf"private static \S+ {caller}\(")
        if src and "awaitNonce(" not in src:
            failures.append(f"KhandaqPushCapability.java: {caller}() no longer waits through awaitNonce")

pool = strip_comments((TRIFA / "HelperFriend.java").read_text(encoding="utf-8", errors="replace"))
# The declaration existing proves nothing — what matters is that the blocking call goes through it.
# Walk back from each issueFor() to whichever came last, the pool or a raw thread.
for m in re.finditer(r"KhandaqPushCapability\.issueFor\(", pool):
    before = pool[:m.start()]
    via_pool = before.rfind("PUSHCAP_REGISTRATION_POOL.execute(")
    via_raw = max(before.rfind("new Thread("), before.rfind("new Thread()"))
    if via_raw > via_pool:
        failures.append(
            "HelperFriend.java: capability registration is back on a raw thread per contact. "
            "issueFor() blocks for up to ~46s, and after an FCM token change every contact needs "
            "one at once — all of them reading the one shared database connection the UI needs too.")
        break
else:
    if "PUSHCAP_REGISTRATION_POOL.execute(" not in pool:
        failures.append("HelperFriend.java: nothing dispatches capability registration any more")

# ------------------------------------------- 6. no unbounded spin on the engine-starting flag
#
# The same shape one level out: three places wait for `audio_engine_starting` to clear, and only
# AudioRoundtripActivity ever bounded its wait. The other two sit on the toxav callback thread, and
# an engine that never came up wedged them for as long as it stayed down — which, before the
# recording thread's own wait was bounded, was forever.
spins = 0
for path in sorted(TRIFA.glob("*.java")):
    text = strip_comments(path.read_text(encoding="utf-8", errors="replace"))
    for m in re.finditer(r"while\s*\((.*?)\)\s*\n", text, re.S):
        cond = m.group(1)
        if "audio_engine_starting" not in cond:
            continue
        spins += 1
        if "<" not in cond:
            lineno = text[:m.start()].count("\n") + 1
            failures.append(
                f"{path.name}:~{lineno}: waits for audio_engine_starting with no deadline. The flag "
                f"is cleared by the recording thread, so a thread that never gets there waits for "
                f"good — bound it by AudioRecording.NATIVE_AUDIO_ENGINE_START_TIMEOUT_MS, which is "
                f"the deadline that thread gives itself.")
if spins == 0:
    failures.append("nothing waits on audio_engine_starting any more — re-aim or drop this check")

# ------------------------------------------- 7. a chat's first look is read on the worker, waited for a moment
#
# Play, 16.12.2026: "Input dispatching timed out" at a chat's open. AirChatPanel.start() read the first look (the
# person, the avatar's file, the tray's queries) on the main thread, before the first frame, and the database's one
# connection behind a fair lock made that read wait for any long write. It is read on the worker now, through
# FirstRead, and the main thread waits for it FIRST_LOOK_WAIT_MS at most: a direct call of read( in start() is back
# on the main thread.
panel = strip_comments((TRIFA / "AirChatPanel.java").read_text(encoding="utf-8", errors="replace"))
start = body(panel, r"\n    void start\(\)")
first_look = body(panel, r"static FirstRead<Snapshot> readFirstLook\(")
if not start or not first_look:
    failures.append("AirChatPanel.java: start() or readFirstLook() not found - re-aim check 7")
else:
    if re.search(r"(?<![\w.])read\(", start):
        failures.append(
            "AirChatPanel.java: start() reads the first look on the main thread again. The read asks the "
            "database, whose lock a long write may hold for seconds: read it with readFirstLook (FirstRead, on the "
            "worker) and wait for it with awaitInTime(FIRST_LOOK_WAIT_MS, ...).")
    if "readFirstLook(" not in start or "awaitInTime(FIRST_LOOK_WAIT_MS," not in start:
        failures.append("AirChatPanel.java: start() no longer reads its first look through FirstRead - "
                        "re-aim check 7")
    if "FirstRead.start(worker()::post," not in first_look:
        failures.append("AirChatPanel.java: readFirstLook() no longer reads on the worker")
    wait = re.search(r"FIRST_LOOK_WAIT_MS\s*=\s*(\d+)L?;", panel)
    if not wait or int(wait.group(1)) > 200:
        failures.append("AirChatPanel.java: FIRST_LOOK_WAIT_MS is gone or above 200 ms; the main thread waits "
                        "that long for a database that does not answer")

# ------------------------------------------- 8. a row that shows a person's photo reads nothing itself
#
# Play, 16.12.2026: "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView. fill_drawer_peer_icon
# read the member's friend row (your own photo's name in g_opts) and stat'ed the photo in the encrypted store
# (IOCipher) on the main thread, row by row at every layout of the drawer; fill_peer_avatar (the friend and group
# lists, the chat's header, a profile, a group's bubbles, through resolve_avatar_meta) and fill_own_avatar_icon (your
# own avatar of every bubble of ours) did the same at every bind. PeerPhotos looks the photos up on its reader now: a
# query, a stat or g_opts back in one of them is back on the main thread.
helper = strip_comments((TRIFA / "ChatBubbleUiHelper.java").read_text(encoding="utf-8", errors="replace"))
photos = strip_comments((TRIFA / "PeerPhotos.java").read_text(encoding="utf-8", errors="replace"))
rows = {
    "fill_drawer_peer_icon()": body(helper,
                                    r"static void fill_drawer_peer_icon\([^)]*@Nullable final String groupId\)"),
    "fill_peer_avatar()": body(helper, r"private static void fill_peer_avatar\([^)]*final boolean own\)"),
    "fill_own_avatar_icon()": body(helper, r"static void fill_own_avatar_icon\("),
}
show = body(helper, r"private static void show_photo_of\(")
send = body(photos, r"static void send\(")
if not all(rows.values()) or not show or not send:
    failures.append("ChatBubbleUiHelper's photo fills, show_photo_of() or PeerPhotos.send() not found - re-aim check 8")
else:
    for name, row in rows.items():
        # The length of your ID (global_my_toxid) is no file's.
        for pattern, what in ((r"(?<![\w.])orma\.", "the database"),
                              (r"(?<!global_my_toxid)\.length\(\)|\.lastModified\(\)", "a stat of a file"),
                              (r"get_g_opts\(|get_vfs_image_filename_own_avatar\(", "g_opts"),
                              (r"resolve_avatar_meta\(", "the database and a stat (resolve_avatar_meta)")):
            if re.search(pattern, row):
                failures.append(f"ChatBubbleUiHelper.java: {name} reads {what} on the main thread again, at every "
                                "bind of a row: look the photo up with show_photo_of (PeerPhotos)")
        if "show_photo_of(" not in row:
            failures.append(f"ChatBubbleUiHelper.java: {name} no longer looks its photo up through PeerPhotos - "
                            "re-aim check 8")
    if "PeerPhotos.send(view," not in show:
        failures.append("ChatBubbleUiHelper.java: show_photo_of() no longer looks the photo up through PeerPhotos")
    if "READER.execute(" not in send:
        failures.append("PeerPhotos.java: send() no longer looks the photo up on its reader")

# ------------------------------------------- 9. a group's open and resume read its log on the load's worker
#
# 16.12.2026, emulator: the first open of a group of 2000 lines stood 2 s in GroupMessageListFragment.onCreateView,
# which read what was unread, cleared the "new" flags and read the whole log on the main thread; onResume read the
# unread and cleared the flags there again. The database's one connection makes any of them wait for a long write.
# They are read on the load's worker now (read_log): the open through FirstRead, waited for FIRST_LOG_WAIT_MS at most,
# the resume through update_all_messages_async. A query back in either is back on the main thread.
fragment = strip_comments((TRIFA / "GroupMessageListFragment.java").read_text(encoding="utf-8", errors="replace"))
group_open = body(fragment, r"public View onCreateView\(")
group_resume = body(fragment, r"public void onResume\(\)")
open_read = body(fragment, r"FirstRead<LogRead> read_open_log\(\)")
if not group_open or not group_resume or not open_read:
    failures.append("GroupMessageListFragment.java: onCreateView(), onResume() or read_open_log() not found - "
                    "re-aim check 9")
else:
    for name, code in (("onCreateView()", group_open), ("onResume()", group_resume)):
        for pattern, what in ((r"(?<![\w.])orma\.", "the database"),
                              (r"load_group_messages_for_display\(|load_group_messages_stored\(", "the log"),
                              (r"unreadOfGroup\(", "what is unread"),
                              (r"(?<![\w.])read_log\(", "the log (read_log)")):
            if re.search(pattern, code):
                failures.append(f"GroupMessageListFragment.java: {name} reads {what} on the main thread again, "
                                "where a long write holds the database: read it on the load's worker (read_log)")
    if "read_open_log()" not in group_open or "awaitInTime(FIRST_LOG_WAIT_MS," not in group_open:
        failures.append("GroupMessageListFragment.java: onCreateView() no longer reads its log through FirstRead - "
                        "re-aim check 9")
    if "FirstRead.start(group_message_load_executor::execute," not in open_read:
        failures.append("GroupMessageListFragment.java: read_open_log() no longer reads on the load's worker")
    if "update_all_messages_async(true)" not in group_resume:
        failures.append("GroupMessageListFragment.java: onResume() no longer loads the log off the main thread - "
                        "re-aim check 9")
    wait = re.search(r"FIRST_LOG_WAIT_MS\s*=\s*(\d+)L?;", fragment)
    if not wait or int(wait.group(1)) > 200:
        failures.append("GroupMessageListFragment.java: FIRST_LOG_WAIT_MS is gone or above 200 ms; the main thread "
                        "waits that long for a database that does not answer")

# ------------------------------------------- 10. a chat's draft is read and written off the main thread
#
# 16.12.2026: a chat's open read its draft and the reply it answers from g_opts on the main thread (ChatDraftHelper
# load_*), and its leave wrote both there (save_* in onPause, an INSERT or a DELETE each); the database's one connection
# made each wait for any long write. The drafts are kept in memory now and written on ChatDraftHelper.WRITER; the open
# takes them through open_friend/open_group, which wait FIRST_DRAFT_WAIT_MS at most for a read on WRITER.
# KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a change of a draft whose stored value is not known yet waits for the read of
# the drafts, and write_held writes it then, on WRITER alone: each call of it is a task of WRITER or read_and_write's,
# which WRITER alone runs (a task of it, or read_on_writer, which FirstRead runs on WRITER).
drafts = strip_comments((TRIFA / "ChatDraftHelper.java").read_text(encoding="utf-8", errors="replace"))
draft_open = body(drafts, r"private static Draft open\(")
draft_write = body(drafts, r"private static void write\(")
draft_restore = body(drafts, r"private static void restore_draft\(")
draft_held = body(drafts, r"private static void write_held\(")
draft_read_and_write = body(drafts, r"private static boolean read_and_write\(")
draft_on_writer = body(drafts, r"private static Draft read_on_writer\(")
if not draft_open or not draft_write or not draft_restore:
    failures.append("ChatDraftHelper.java: open(), write() or restore_draft() not found - re-aim check 10")
elif not draft_held or not draft_read_and_write or not draft_on_writer:
    failures.append("ChatDraftHelper.java: write_held(), read_and_write() or read_on_writer() not found - re-aim "
                    "check 10")
else:
    if re.search(r"get_g_opts\(|set_g_opts\(|del_g_opts\(|(?<![\w.])value_of\(|(?<![\w.])read_all\(|load_draft\(|"
                 r"load_reply\(", draft_open):
        failures.append("ChatDraftHelper.java: open() reads the database on the main thread again: read on WRITER")
    if "FirstRead.start(WRITER," not in draft_open or "awaitInTime(FIRST_DRAFT_WAIT_MS," not in draft_open:
        failures.append("ChatDraftHelper.java: open() no longer reads on WRITER through FirstRead - re-aim check 10")
    if "WRITER.execute(" not in draft_write:
        failures.append("ChatDraftHelper.java: write() no longer writes on WRITER")
    rest = drafts.replace(draft_write, "").replace(draft_restore, "").replace(draft_held, "")
    if re.search(r"set_g_opts\(|del_g_opts\(", rest):
        failures.append("ChatDraftHelper.java: a draft is written outside write() (and the backup's restore_draft, "
                        "and write_held on WRITER), on the caller's thread: the main thread at a chat's leave")
    for name, allowed in (("write_held", [r"WRITER\.execute\(\(\)\s*->\s*write_held\("]),
                          ("read_and_write", [r"WRITER\.execute\(\(\)\s*->\s*read_and_write\("]),
                          ("read_on_writer", [r"FirstRead\.start\(WRITER,\s*\(\)\s*->\s*read_on_writer\("])):
        calls = len(re.findall(r"(?<![\w.])" + name + r"\(", drafts)) - 1
        on_writer = sum(len(re.findall(pattern, drafts)) for pattern in allowed)
        inside = {"write_held": draft_read_and_write, "read_and_write": draft_on_writer}.get(name, "")
        on_writer += len(re.findall(r"(?<![\w.])" + name + r"\(", inside))
        if calls != on_writer:
            failures.append(f"ChatDraftHelper.java: {name}() is called elsewhere than on WRITER ({calls} calls, "
                            f"{on_writer} on WRITER): what waited for the read of the drafts is written on the "
                            f"caller's thread")
    wait = re.search(r"FIRST_DRAFT_WAIT_MS\s*=\s*(\d+)L?;", drafts)
    if not wait or int(wait.group(1)) > 200:
        failures.append("ChatDraftHelper.java: FIRST_DRAFT_WAIT_MS is gone or above 200 ms; the main thread waits "
                        "that long for a database that does not answer")
service = strip_comments((TRIFA / "TrifaToxService.java").read_text(encoding="utf-8", errors="replace"))
if "ChatDraftHelper.read_all_later();" not in service:
    failures.append("TrifaToxService.java: a profile's start no longer reads its drafts on WRITER: each chat's first "
                    "open waits for that read, a list row reads its draft on the main thread")
for name, opener in (("MessageListActivity.java", "ChatDraftHelper.open_friend("),
                     ("GroupMessageListActivity.java", "ChatDraftHelper.open_group(")):
    chat = strip_comments((TRIFA / name).read_text(encoding="utf-8", errors="replace"))
    created = body(chat, r"protected void onCreate\(Bundle savedInstanceState\)")
    if not created:
        failures.append(f"{name}: onCreate() not found - re-aim check 10")
        continue
    if re.search(r"ChatDraftHelper\.load_|ChatDraftHelper\.has_", created):
        failures.append(f"{name}: onCreate() reads the chat's draft on the main thread again: take it through "
                        f"{opener.split('.')[1]}")
    if opener not in created:
        failures.append(f"{name}: onCreate() no longer takes its draft through {opener} - re-aim check 10")

# ------------------------------------------- 11. a chat's open and resume read nothing on the main thread
#
# 16.12.2026, emulator: a chat opened while one write of 3.6 s held the database's one connection stood 3.2 s in
# MessageListFragment.onCreateView, which read what was unread and cleared the "new" flags there (onResume did both
# again), with a COUNT of the log whose value nobody read (onPause too); MessageListActivity.onResume read four g_opts
# flags of a one-time date migration at every open. What is unread is read with the log on the load's worker now
# (read_front), and the migration runs once at the profile's start (TrifaToxService).
chat_fragment = strip_comments((TRIFA / "MessageListFragment.java").read_text(encoding="utf-8", errors="replace"))
chat_activity = strip_comments((TRIFA / "MessageListActivity.java").read_text(encoding="utf-8", errors="replace"))
chat_load = body(chat_fragment, r"void update_all_messages_async\(final boolean from_resume_fragment, "
                                r"final boolean scroll_to_end_if_at_bottom,\s*final boolean unread\)")
chat_parts = (("MessageListFragment.java", "onCreateView()", body(chat_fragment, r"public View onCreateView\(")),
              ("MessageListFragment.java", "onResume()", body(chat_fragment, r"public void onResume\(\)")),
              ("MessageListFragment.java", "onPause()", body(chat_fragment, r"public void onPause\(\)")),
              ("MessageListActivity.java", "onCreate()",
               body(chat_activity, r"protected void onCreate\(Bundle savedInstanceState\)")),
              ("MessageListActivity.java", "onResume()", body(chat_activity, r"protected void onResume\(\)")),
              ("MessageListActivity.java", "onPause()", body(chat_activity, r"protected void onPause\(\)")))
if not chat_load or not all(code for _, _, code in chat_parts):
    failures.append("MessageListFragment.java/MessageListActivity.java: the open, resume, pause or the load not "
                    "found - re-aim check 11")
else:
    for name, part, code in chat_parts:
        for pattern, what in ((r"(?<![\w.])orma\.", "the database"),
                              (r"get_g_opts\(|set_g_opts\(|del_g_opts\(|migrate_old_dates_once\(", "g_opts"),
                              (r"unreadOfFriend\(|(?<![\w.])read_front\(", "what is unread"),
                              (r"(?<![\w.])get_messages\(\)|get_messages_count_full\(", "the log")):
            if re.search(pattern, code):
                failures.append(f"{name}: {part} reads {what} on the main thread again, where a long write holds "
                                "the database: read it on the load's worker")
    if "update_all_messages_async(true, false, true)" not in chat_parts[1][2]:
        failures.append("MessageListFragment.java: onResume() no longer reads what is unread with its load - "
                        "re-aim check 11")
    if "message_load_executor.execute(" not in chat_load or "unread ? read_front() : null" not in chat_load:
        failures.append("MessageListFragment.java: the load no longer reads what is unread on its worker")
if "MessageListActivity.migrate_old_dates_once();" not in service:
    failures.append("TrifaToxService.java: the profile's start no longer runs the date migration; it would go back to "
                    "a chat's open, on the main thread")

# ------------------------------------------- 12. the push token is read and written off the main thread
#
# 16.12.2026, emulator: a step back to the chat list while one write held the database's one connection was an ANR,
# the main thread standing in MainActivity.onResume on get_g_opts of the push token (own_push_token_load), which a
# phone with no token stored read at every resume; FCM hands its token over on the main thread at each start, and
# apply_notification_token_auto read and wrote g_opts there. HelperRelay keeps a profile's stored token now, read once
# off the main thread (own_push_token_stored); a token is applied, and removed, on HelperRelay.TOKEN_THREAD.
relay = strip_comments((TRIFA / "HelperRelay.java").read_text(encoding="utf-8", errors="replace"))
main_screen = strip_comments((TRIFA / "MainActivity.java").read_text(encoding="utf-8", errors="replace"))
token_parts = {
    "load": body(relay, r"static void own_push_token_load\(\)"),
    "stored": body(relay, r"static String own_push_token_stored\(\)"),
    "apply": body(relay, r"public static void apply_notification_token_auto\(final String token\)"),
    "have": body(relay, r"static boolean have_own_pushurl\(\)"),
    "remove": body(relay, r"static void remove_own_pushurl_in_db\(\)"),
    "resume": body(main_screen, r"protected void onResume\(\)"),
}
G_OPTS = r"get_g_opts\(|set_g_opts\(|del_g_opts\("
if not all(token_parts.values()):
    failures.append("HelperRelay.java/MainActivity.java: the push token's load, apply, check or removal, or the main "
                    "screen's resume not found - re-aim check 12")
else:
    for part in ("load", "have"):
        if re.search(G_OPTS + r"|(?<![\w.])orma\.", token_parts[part]):
            failures.append(f"HelperRelay.java: the push token's {part} reads the database itself again, on the main "
                            "thread too: take own_push_token_stored()")
    stored = token_parts["stored"]
    if not (0 <= stored.find("onMainThread()") < stored.find("get_g_opts(")):
        failures.append("HelperRelay.java: own_push_token_stored() reads g_opts before it knows it is off the main "
                        "thread")
    apply = token_parts["apply"]
    asks = [i for i in (apply.find("own_push_token_load("), apply.find("get_g_opts("), apply.find("set_g_opts("))
            if i >= 0]
    if not asks or not (0 <= apply.find("onMainThread()") < min(asks)) or "TOKEN_THREAD.execute(" not in apply:
        failures.append("HelperRelay.java: apply_notification_token_auto() reads or writes g_opts on the thread that "
                        "hands the token over, the main thread for FCM: hand it to TOKEN_THREAD")
    if "keep_own_push_token(db, normalized)" not in apply:
        failures.append("HelperRelay.java: apply_notification_token_auto() no longer keeps the token it stores; the "
                        "kept one would be stale")
    if not re.search(r"TOKEN_THREAD\.execute\([\s\S]*del_g_opts\(", token_parts["remove"]):
        failures.append("HelperRelay.java: remove_own_pushurl_in_db() deletes on the main thread (a tap on the "
                        "profile screen): delete on TOKEN_THREAD")
    resume = token_parts["resume"]
    if re.search(r"NOTIFICATION_TOKEN_DB_KEY|apply_notification_token_auto\(|own_push_token_stored\(", resume):
        failures.append("MainActivity.java: onResume() reads or applies the push token on the main thread again, "
                        "where a long write holds the database: HelperRelay.apply_pending_tokens_later()")
    if "HelperRelay.apply_pending_tokens_later();" not in resume:
        failures.append("MainActivity.java: onResume() no longer applies the waiting tokens - re-aim check 12")
if "HelperRelay.read_own_push_token();" not in service:
    failures.append("TrifaToxService.java: the profile's start no longer reads its push token; the main screen's "
                    "resume would wait for it")

# ------------------------------------------- 13. the main thread reads on the reader, not on sqldb
#
# 16.12.2026: sqldb is the database's one connection and the JDBC driver runs one statement of it at a time, so every
# read of the main thread waited for any long write of another thread, one place after another. The database is in
# WAL: OrmaDatabase keeps a second connection, read only (the reader), which toList(), count() and a SELECT of
# run_query_for_single_result() take on the main thread through prepare_read. A read method back on
# sqldb.prepareStatement is back behind every long write; a reader left open over a closed database reads a file
# that may be gone.
SORM = TRIFA.parent / "sorm"
orma_db = strip_comments((SORM / "OrmaDatabase.java").read_text(encoding="utf-8", errors="replace"))
for table in sorted(SORM.glob("*.java")):
    if table.name == "OrmaDatabase.java":
        continue
    code = strip_comments(table.read_text(encoding="utf-8", errors="replace"))
    if "sqldb." not in code:
        continue
    for part, pattern in (("toList()", r"public List<\w+> toList\(\)"), ("count()", r"public int count\(\)")):
        read = body(code, pattern)
        if not read:
            failures.append(f"sorm/{table.name}: {part} not found - re-aim check 13")
        elif "prepare_read(sql)" not in read or "sqldb.prepareStatement(" in read:
            failures.append(f"sorm/{table.name}: {part} prepares on sqldb again, where the main thread waits for "
                            "any long write: prepare_read(sql)")
reader_parts = {
    "shutdown": body(orma_db, r"public static void shutdown\(\)"),
    "init": body(orma_db, r"public static void init\(final int db_schema_version\)"),
    "schema": body(orma_db, r"public static int open_schema\(\)"),
    "open": body(orma_db, r"static void open_reader\(final long generation\)"),
    "prepare": body(orma_db, r"static PreparedStatement prepare_read\(final String sql\)"),
    "single": body(orma_db, r"public static String run_query_for_single_result\(String sql_query\)"),
}
if not all(reader_parts.values()):
    failures.append("sorm/OrmaDatabase.java: shutdown, init, open_schema, the reader's open, prepare_read or "
                    "run_query_for_single_result not found - re-aim check 13")
else:
    shutdown = reader_parts["shutdown"]
    if not (0 <= shutdown.find("close_reader();") < shutdown.find("sqldb.close()")):
        failures.append("sorm/OrmaDatabase.java: shutdown() no longer closes the reader before sqldb; it would read "
                        "a database closed, or one replaced since")
    # 01.01.2027: init() opens the schema in open_schema() (the steps, the version written, the columns added), then
    # the reader.
    init = reader_parts["init"]
    if not (0 <= init.find("open_schema();") < init.find("open_reader_later();")):
        failures.append("sorm/OrmaDatabase.java: init() opens the reader before the schema is final, or not at all")
    schema = reader_parts["schema"]
    lost = [call for call in ("run_schema_steps(", "update_db(", "add_missing_columns(") if call not in schema]
    if lost:
        failures.append(f"sorm/OrmaDatabase.java: open_schema() no longer calls {', '.join(lost)}: the reader init "
                        "opens after it would read a schema that is not final")
    elif schema.find("run_schema_steps(") > schema.find("update_db("):
        failures.append("sorm/OrmaDatabase.java: open_schema() writes the version before the steps run")
    opener = reader_parts["open"]
    for needed, why in (('"wal".equalsIgnoreCase(', "only in WAL does a second connection read while a write runs"),
                        ("PRAGMA query_only = 1;", "the reader writes nothing"),
                        ("PRAGMA busy_timeout = ", "a busy answer is waited for briefly, not the driver's 3 s"),
                        ("generation == reader_generation", "an open begun before a close keeps nothing")):
        if needed not in opener:
            failures.append(f"sorm/OrmaDatabase.java: open_reader() lost {needed!r}: {why}")
    if "close_left_reads();" not in reader_parts["prepare"] or "close_left_reads();" not in reader_parts["single"]:
        failures.append("sorm/OrmaDatabase.java: a read on the reader no longer closes what a failed read left open; "
                        "its snapshot would hold the WAL")
    if 'startsWith("select")' not in reader_parts["single"]:
        failures.append("sorm/OrmaDatabase.java: run_query_for_single_result() takes the reader for more than a "
                        "SELECT; the reader is read only")
if "OrmaDatabase.close_reader();" not in strip_comments(
        (TRIFA / "DbRekeyHelper.java").read_text(encoding="utf-8", errors="replace")):
    failures.append("DbRekeyHelper.java: a rekey no longer closes the reader before it replaces the database file")

# ------------------------------------------- 14. a read on the reader takes no lock of sqldb
#
# 16.12.2026: Filetransfer's toList() and count() also take orma_global_readwritelock's read lock, which a raw
# statement of another thread (run_multi_sql) holds while it writes. On an emulator MainActivity's resume of stalled
# transfers stood 3.9 s on it in the main thread, the reader beside it free. That lock guards sqldb; a read on the
# reader takes it through lock_unless_on_reader, which leaves it alone.
for table in sorted(SORM.glob("*.java")):
    if table.name == "OrmaDatabase.java":
        continue
    code = strip_comments(table.read_text(encoding="utf-8", errors="replace"))
    for part, pattern in (("toList()", r"public List<\w+> toList\(\)"), ("count()", r"public int count\(\)")):
        read = body(code, pattern)
        if re.search(r"orma_global_(sqltolist_lock|sqlcount_lock|readLock)\.lock\(\)", read):
            failures.append(f"sorm/{table.name}: {part} takes sqldb's read lock for a read on the reader too, where "
                            "a raw statement of another thread holds the main thread: lock_unless_on_reader(...)")
transfer = strip_comments((SORM / "Filetransfer.java").read_text(encoding="utf-8", errors="replace"))
for part, pattern, lock in (("toList()", r"public List<Filetransfer> toList\(\)", "orma_global_sqltolist_lock"),
                            ("count()", r"public int count\(\)", "orma_global_sqlcount_lock")):
    read = body(transfer, pattern)
    if f"lock_unless_on_reader({lock})" not in read or "if (locked)" not in read:
        failures.append(f"sorm/Filetransfer.java: {part} no longer takes {lock} through lock_unless_on_reader, "
                        "or unlocks one it did not take - re-aim check 14")
unless = body(orma_db, r"static boolean lock_unless_on_reader\(final Lock lock\)")
if not unless:
    failures.append("sorm/OrmaDatabase.java: lock_unless_on_reader not found - re-aim check 14")
elif not (0 <= unless.find("reader_of_this_thread() != null") < unless.find("return false;")
          < unless.find("lock.lock();")):
    failures.append("sorm/OrmaDatabase.java: lock_unless_on_reader() takes the lock for a read on the reader too")

# ------------------------------------------- 15. a chat's "new" flags are cleared on its load's worker
#
# 16.12.2026: a reload of the chat in front (MessageListActivity's refresh after a message, its filters, a page of the
# log; a group's filter) called the synchronous update_all_messages, which cleared the chat's "new" flags on the main
# thread: a write, which a long write of another thread held 1.6 s on an emulator, reader or not. Every load is the
# worker's now (update_all_messages_async: read_front, read_log); the synchronous loads are gone. The old Tox
# conferences (Conference*) keep theirs. GRP-16 (docs/DESIGN-group-topics.md 12.15, rule 46): the screen of a group
# clears the flags of its own place, by one chain for each kind of place, all in read_log.


def code_lines(text: str) -> str:
    """The source without its comment lines; no block is cut out, as a "*/*" type in a string looks like one."""
    return "\n".join(l for l in text.splitlines() if not l.strip().startswith(("//", "/*", "*")))


RESET_NEW = r"\.\s*is_new\(\s*false\s*\)"
for name, worker, read_on_worker, just_one in (
        ("MessageListFragment.java", "read_front", r"private Set<Long> read_front\(\)", True),
        ("GroupMessageListFragment.java", "read_log", r"LogRead read_log\(final boolean unread\)", False)):
    code = code_lines((TRIFA / name).read_text(encoding="utf-8", errors="replace"))
    if re.search(r"void update_all_messages\(", code):
        failures.append(f"{name}: the synchronous update_all_messages is back; a reload clears the flags on the "
                        "main thread: update_all_messages_async")
    resets = len(re.findall(RESET_NEW, code))
    on_worker = len(re.findall(RESET_NEW, body(code, read_on_worker)))
    if resets != on_worker:
        failures.append(f"{name}: the chat's \"new\" flags are cleared outside {worker}, "
                        "on the load's worker - re-aim check 15")
    elif on_worker < 1:
        failures.append(f"{name}: {worker} no longer clears the chat's \"new\" flags - re-aim check 15")
    elif just_one and on_worker != 1:
        failures.append(f"{name}: {worker} clears the chat's \"new\" flags {on_worker} times, once is its rule "
                        "- re-aim check 15")
for src in sorted(TRIFA.glob("*.java")):
    if src.name.startswith("Conference"):
        continue
    code = code_lines(src.read_text(encoding="utf-8", errors="replace"))
    if re.search(r"\bupdate_all_messages\(", code):
        failures.append(f"{src.name}: loads a chat's log on its caller's thread (update_all_messages); the "
                        "worker's load is update_all_messages_async")
chat_reload = "message_list_fragment.update_all_messages_async(false, false, true);"
group_reload = "group_message_list_fragment.update_all_messages_async(false);"
# (design/v2, MED-29: the gallery of a chat took the old Files path, show_all_attachments, and its reload.)
for name, call, n in (("MessageListActivity.java", chat_reload, 4), ("HelperGeneric.java", chat_reload, 1),
                      ("MessageListHolder_paging.java", chat_reload, 2),
                      ("GroupMessageListActivity.java", group_reload, 1)):
    code = code_lines((TRIFA / name).read_text(encoding="utf-8", errors="replace"))
    if code.count(call) != n:
        failures.append(f"{name}: a reload of the chat in front no longer clears its \"new\" flags on the load's "
                        f"worker ({n} x {call}) - re-aim check 15")
    if re.search(r"\.\s*is_new\(\s*false\s*\)", code):
        failures.append(f"{name}: clears a chat's \"new\" flags itself, on the main thread")

# ------------------------------------------- 16. a Save of an edit runs off the main thread
#
# 16.12.2026: Send in edit mode saved the edit on the main thread (HelperMessageEdit.saveDirectEdit, saveGroupEdit):
# it read its row again, waited for AirChatPanel.UNSENT_LOCK, which the queue of waiting texts holds while it sends,
# or for the passes of a group's queue, wrote the row and could send the edit packet. The screens ask it of
# HelperMessageEdit.saveDirectEditLater and saveGroupEditLater, which run it on SAVE_THREAD, one after another, and
# hand its outcome to the main thread. (code_lines: MessageListActivity has a "*/*" type before the Save.)
edit_helper = code_lines((TRIFA / "HelperMessageEdit.java").read_text(encoding="utf-8", errors="replace"))
save_later = body(edit_helper, r"private static boolean saveLater\(")
if not save_later:
    failures.append("HelperMessageEdit.java: saveLater not found - re-aim check 16")
elif not (0 <= save_later.find("SAVE_THREAD.execute(") < save_later.find("save.call()")
          < save_later.find("new Handler(Looper.getMainLooper()).post(") < save_later.find("done.saved(")):
    failures.append("HelperMessageEdit.java: saveLater() no longer saves on SAVE_THREAD and hands the outcome to the "
                    "main thread")
if not re.search(r"static final ExecutorService SAVE_THREAD\s*=\s*Executors\.newSingleThreadExecutor\(", edit_helper):
    failures.append("HelperMessageEdit.java: SAVE_THREAD is no longer one thread; Saves of an edit would race")
for name, later in (("MessageListActivity.java", "HelperMessageEdit.saveDirectEditLater("),
                    ("GroupMessageListActivity.java", "HelperMessageEdit.saveGroupEditLater(")):
    screen = code_lines((TRIFA / name).read_text(encoding="utf-8", errors="replace"))
    if re.search(r"HelperMessageEdit\.save(Direct|Group)Edit\(", screen):
        failures.append(f"{name}: saves an edit on the main thread again, where the queue of waiting texts and a "
                        f"long write hold it: {later}")
    if later not in screen:
        failures.append(f"{name}: Save of an edit no longer goes through {later} - re-aim check 16")

# ------------------------------------------- 17. a group's members are read on its load's worker
#
# 16.12.2026: the binding of a group's log asked the peer table (GroupPeerDB) on the main thread: up to three queries
# for the name of an author toxcore does not list (HelperGroup.group_peer_name_from_records) and up to three LIKE
# queries for the author of every quoted reply (HelperReply.memberKeyByTail). The load of the log reads the group's
# members on its worker (GroupPeerSnapshot.keep in read_log); both take them from the snapshot, the table only without
# one. Every write of a member's name or of the members ends the snapshot.

group_log = code_lines((TRIFA / "GroupMessageListFragment.java").read_text(encoding="utf-8", errors="replace"))
if "GroupPeerSnapshot.keep(current_group_id);" not in body(group_log, r"LogRead read_log\(final boolean unread\)"):
    failures.append("GroupMessageListFragment.java: read_log no longer reads the group's members on the load's "
                    "worker (GroupPeerSnapshot.keep)")
for name, method, table in (("HelperGroup.java", "group_peer_name_from_records", "lookup_group_peer_by_pubkey("),
                            ("HelperReply.java", "memberKeyByTail", "selectFromGroupPeerDB()")):
    asks = body(code_lines((TRIFA / name).read_text(encoding="utf-8", errors="replace")), rf"static String {method}\(")
    if not (0 <= asks.find("GroupPeerSnapshot.of(") < asks.find(table)):
        failures.append(f"{name}: {method} asks the peer table before the group's snapshot of its members, on the "
                        "main thread - re-aim check 17")
snapshot = code_lines((TRIFA / "GroupPeerSnapshot.java").read_text(encoding="utf-8", errors="replace"))
if not (0 <= snapshot.find("final long writesBefore = WRITES.get();") < snapshot.find("selectFromGroupPeerDB()")):
    failures.append("GroupPeerSnapshot.java: keep() takes the count of writes after it reads the rows; a write "
                    "between them would leave an old snapshot good - re-aim check 17")

# ------------------------------------------- 18. a person's file row draws from facts read off the main thread
#
# 16.12.2026: the binding of the row of a person's file (ChatTransferProgressHelper.applyDirect, AirFileEntry's
# applyDirectState) asked on the main thread, at every bind, progress payload and second of a file under way: whether
# the file is whole (its FileDB row and its length in the store, iocipher's own database), whether it plays, its FileDB
# size and its Filetransfer row, some twice. FileRowFacts reads them on the load's worker and on its READER; a row
# takes them from there. Drawn from a guess, no action of the row goes before its facts say the same (whenKnown).
# 17.12.2026 (the emulator walk): a read that changes what the row offers draws it whole (redraw_row), so its actions
# are made anew from the facts (Accept of a file that came while the chat was open did nothing at every tap, made from
# the guess); the caption rule asks the facts too (the walk caught the main thread in the store's stat there, in a
# frame of 618 ms opening a chat of 55 files).

def java_code(name: str) -> str:
    return code_lines((TRIFA / name).read_text(encoding="utf-8", errors="replace"))


entry = java_code("AirFileEntry.java")
for method, start, fact in (("applyDirectState", r"static void applyDirectState\(", "FileRowFacts.of(m).complete"),
                           ("storedSize", r"private static long storedSize\(", "FileRowFacts.of(m).storedSize"),
                           ("transferOf", r"(?:private )?static Filetransfer transferOf\(",
                            "FileRowFacts.of(m).transfer")):
    part = body(entry, start)
    if fact not in part or re.search(r"selectFrom(FileDB|Filetransfer)\(|is_message_file_complete\(", part):
        failures.append(f"AirFileEntry.java: {method} reads the file's row on the main thread again, not "
                        f"{fact} - re-aim check 18")
progress = java_code("ChatTransferProgressHelper.java")
for read in ("selectFromFiletransfer(", "selectFromFileDB(", "is_message_file_complete(",
             "isMediaFileReadyForPlayback(", "get_filetransfer_filesize_from_id("):
    if read in progress:
        failures.append(f"ChatTransferProgressHelper.java: {read} on the main thread again; the row's facts are "
                        "FileRowFacts'")
direct_calls = body(progress, r"static Callbacks directCallbacks\(")
if direct_calls.count("FileRowFacts.whenKnown(message, drawn, () -> {") != 2:
    failures.append("ChatTransferProgressHelper.java: Cancel or Retry of a person's file acts by a guess "
                    "(FileRowFacts.whenKnown) - re-aim check 18")
if "!facts.guessed && !outgoing && (snap.phase == Phase.TRANSFERRING" not in progress:
    failures.append("ChatTransferProgressHelper.java: a retry of a file of theirs is scheduled from a guess")
size = body(java_code("ChatFileBubbleHelper.java"), r"static long resolveMessageFileSize\(")
if "get_filetransfer_filesize_from_id(" in size or "FileRowFacts.of(message).transferSize()" not in size:
    failures.append("ChatFileBubbleHelper.java: resolveMessageFileSize reads the transfer's row on the main thread "
                    "again - re-aim check 18")
load = body(java_code("MessageListFragment.java"),
            r"void update_all_messages_async\(final boolean from_resume_fragment,\s*final boolean "
            r"scroll_to_end_if_at_bottom,\s*final boolean unread\)")
if not (0 <= load.find("act.runOnUiThread(") < load.find("FileRowFacts.keep(ml);")):
    failures.append("MessageListFragment.java: the load no longer reads the facts of its newest files, after the log "
                    "is handed over (FileRowFacts.keep) - re-aim check 18")
facts_code = java_code("FileRowFacts.java")
if not re.search(r"static final ExecutorService READER\s*=\s*Executors\.newSingleThreadExecutor\(", facts_code) \
        or "READER.execute(" not in body(facts_code, r"private static void ask\("):
    failures.append("FileRowFacts.java: a row's facts are no longer read on READER - re-aim check 18")
ask = body(facts_code, r"private static void ask\(")
if "read.decidesAs(drawn) ? redraw : redrawWhole" not in ask \
        or "redrawWhole.accept(m.id);" not in body(facts_code, r"static void whenKnown\(") \
        or "rows.redraw_row(messageId);" not in body(facts_code, r"private static void redrawWholeInChat\("):
    failures.append("FileRowFacts.java: a read or a tap that changes what a row offers draws only its progress; its "
                    "actions stay made from the guess (redraw_row) - re-aim check 18")
whole_row = body(java_code("MessagelistAdapter.java"), r"public void redraw_row\(")
if "this.notifyItemChanged(pos);" not in whole_row:
    failures.append("MessagelistAdapter.java: redraw_row does not bind the row anew - re-aim check 18")
inline = body(java_code("ChatCaptionHelper.java"), r"static boolean file_shows_inline_media\(")
if "is_message_file_complete(" in inline or "FileRowFacts.complete(m)" not in inline:
    failures.append("ChatCaptionHelper.java: the caption rule asks whether a file is whole on the main thread again, "
                    "not FileRowFacts.complete - re-aim check 18")
# 17.12.2026 (the second walk): Cancel of a file of theirs removed its temp bytes in the store on the main thread
# (323 ms for the part of 419 MB); IncomingTempDeletes removes them on its own thread, and Download again and Accept
# wait for that removal, not on the main thread. A quote of a circle asked FileDB and the store at every bind, and the
# long press of our file asked them for a fact its mark never uses.
helper = java_code("HelperFiletransfer.java")
cancel = body(helper, r"static void cancel_incoming_filetransfer\(")
if "delete_filetransfer_tmpfile(" in cancel or "IncomingTempDeletes.remove(message.filetransfer_id);" not in cancel:
    failures.append("HelperFiletransfer.java: Cancel of a file of theirs removes its temp bytes on the main thread "
                    "again, not IncomingTempDeletes.remove - re-aim check 18")
for method in ("retry_incoming_filetransfer", "accept_incoming_filetransfer_by_person"):
    waits = f"IncomingTempDeletes.after(message.filetransfer_id, () -> {method}(message))"
    if waits not in body(helper, rf"static synchronized void {method}\("):
        failures.append(f"HelperFiletransfer.java: {method} no longer waits for the removal of the bytes a cancel "
                        "left (IncomingTempDeletes.after): the new file could hold the old part - re-aim check 18")
deletes = java_code("IncomingTempDeletes.java")
if "REMOVER.execute(" not in body(deletes, r"static void remove\(") \
        or "Looper.myLooper() != Looper.getMainLooper()" not in body(deletes, r"static void remove\("):
    failures.append("IncomingTempDeletes.java: a cancel on the main thread no longer leaves the removal to REMOVER "
                    "- re-aim check 18")
quote_here = body(java_code("CircleQuote.java"), r"private static boolean here\(")
if "is_message_file_complete(" in quote_here or "FileRowFacts.complete(m)" not in quote_here:
    failures.append("CircleQuote.java: here asks FileDB and the store on the main thread again, not "
                    "FileRowFacts.complete - re-aim check 18")
if "is_message_file_complete(" in body(entry, r"static AirConversationModel\.EntryStatus outgoingDirectStatus\("):
    failures.append("AirFileEntry.java: outgoingDirectStatus reads whether our file is whole on the main thread, a "
                    "fact its mark never uses - re-aim check 18")
# An album's cell asked FileDB twice, the store and the phone's folder at every bind; a circle of theirs asked FileDB
# for its size at every bind of it, of a quote of it and of its line in the chat's panel.
album = java_code("MediaAlbumUi.java")
cell_built = body(album, r"private static Cell ofDirect\(final Context context, final Message m, final boolean drawn\)")
if album.count("Cell.drawnDirect(context, (Message) row)") != 2 \
        or "c.here = c.own || (drawn ? FileRowFacts.complete(m) : hereDirect(m));" not in cell_built \
        or "(c.own || drawn) ? null : HelperFiletransfer.check_if_incoming_file_was_exported(m)" not in cell_built \
        or "bindVideoPreviewSavedLater(context, cell.path, cell.id, cell.exportPathLater()," not in album:
    failures.append("MediaAlbumUi.java: an album's cell asks FileDB, the store or the phone's folder on the main "
                    "thread at its bind again, not Cell.drawnDirect - re-aim check 18")
panel = java_code("AirChatPanel.java")
if "MediaAlbumUi.Cell.drawnDirect(activity, item.picture)" not in panel \
        or "MediaAlbumUi.Cell.ofDirect(activity, item.picture)" in panel:
    failures.append("AirChatPanel.java: the picture of the chat's panel is drawn from a cell read on the main thread "
                    "again, not Cell.drawnDirect - re-aim check 18")
circle_size = body(java_code("CircleRows.java"), r"static long directSize\(")
main_branch = circle_size[:circle_size.find("else if")]
if "Looper.myLooper() == Looper.getMainLooper()" not in main_branch or "offeredSize(m.text)" not in main_branch \
        or "selectFromFileDB(" in main_branch:
    failures.append("CircleRows.java: directSize asks FileDB for a circle's size on the main thread again, not its "
                    "words (offeredSize) - re-aim check 18")
# The list to choose a contact or a group from (sharing, inviting to a group) asked the database on the main thread at
# every bind of a row (main_get_friend, get_relay_for_friend, get_pushurl_for_friend) and inflated a new row each time;
# it draws from what the list read, uses its rows again, and reads the contacts' relays once on the list's reader.
pick_bind = body(java_code("FriendSelectSingleAdapter.java"), r"public View getView\(")
if re.search(r"main_get_friend\(|get_relay_for_friend\(|get_pushurl_for_friend\(|orma\.", pick_bind) \
        or "if (holder == null)" not in pick_bind:
    failures.append("FriendSelectSingleAdapter.java: a row of the list to choose from asks the database on the main "
                    "thread at its bind again, or is made anew each time - re-aim check 18")
pick = java_code("FriendSelectSingleActivity.java")
pick_open = body(pick, r"protected void onCreate\(")
pick_rows = body(pick, r"static List<FriendSelectSingle> read_rows\(")
if "orma." in pick_open or not re.search(r"GROUP_MEMBERS_READER\.execute\(\(\) -> \{[^}]*read_rows\(", pick_open) \
        or ".as_read(f));" not in pick_rows or "FriendSelectSingleAdapter.read_relays(keys)" not in pick_rows:
    failures.append("FriendSelectSingleActivity.java: the list is read on the main thread again, or its rows no longer "
                    "take what it read with their relays, on the list's reader (read_rows) - re-aim check 18")
# 17.12.2026 (the walk 9): the first circle shown registered the Battery Saver receiver on the main thread, in a stop
# of 514 ms opening a chat; the first file sent to a person read the chat's auto-delete timer in the database there.
power = body(java_code("CirclePlayback.java"), r"private static void watchPower\(")
if "OPEN.execute(() -> {" not in power or power.find("OPEN.execute(") > power.find("registerReceiver("):
    failures.append("CirclePlayback.java: the Battery Saver receiver is registered on the main thread again, not on "
                    "OPEN - re-aim check 18")
sweep_start = body(java_code("AutoDeleteFriend.java"), r"static void start\(\)")
if not (0 <= sweep_start.find("sweeper.execute(") < sweep_start.find(".warmPersonTimers();")
        < sweep_start.find("store.prune();")):
    failures.append("AutoDeleteFriend.java: the timers of the chats with people are no longer read at the start, on "
                    "the sweeper, before a chat asks for its own on the main thread - re-aim check 18")
# 17.12.2026 (the walk 10): the first QR code made zxing ready on the main thread (316 ms in StringUtils' class); it is
# readied on a thread of its own at the app's start.
qr_warm = body(java_code("AirQrView.java"), r"static void warmUp\(\)")
app_start = body(java_code("MainApplication.java"), r"public void onCreate\(\)")
if "AirQrView.warmUp();" not in app_start or "new Thread(() -> {" not in qr_warm or "warm.run();" not in qr_warm \
        or qr_warm.find("new Thread(") > qr_warm.find("warm.run();") or "readying.start();" not in qr_warm:
    failures.append("AirQrView.java: zxing is no longer readied on a thread of its own at the start "
                    "(MainApplication.onCreate -> AirQrView.warmUp): the first code readies it on the main thread "
                    "- re-aim check 18")

if failures:
    print("FAIL — the main thread can wait on something that may never happen:\n")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(f"ok — {len(seen)} bare joins accounted for, {spins} engine waits bounded, audio shutdown "
      f"bounded, mention walk guarded, push registration off the database tick, first look of a chat on the "
      f"worker, people's photos on a reader, a group's log on the load's worker, chats' drafts in memory, "
      f"a chat's open off the database, the push token in memory, the main thread's reads on the reader, "
      f"with no lock of sqldb, a chat's flags on its load's worker, "
      f"an edit's Save on its own thread, "
      f"a group's members on its load's worker, a person's file row from facts read off the main thread, "
      f"the rows of the list to choose from as it read them, the first circle's and the first file's reads off it, "
      f"zxing readied off it")
