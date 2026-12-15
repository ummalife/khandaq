#!/usr/bin/env python3
"""The shared test vectors of the proof that a member of a group is a contact (docs/DESIGN-group-member-proof.md,
SEC-08 and GRP-21): the rules of the contract as a reference implementation, the cases, and member_proof_vectors.json,
which the tests of the clients read.

    python3 -I build_member_proof_vectors.py [--check] [FILE]     FILE: member_proof_vectors.json next to this script

"hashes": the subject of a question (section 2): SHA-256 over the prefix, the chat id of the group and the key of the
member in it, all hex.

"packets": "valid" are the packets 162 of why 03, 04 and 05, built from their why and subject and read back to them;
"invalid" are bytes a client drops as such a packet (section 2, "Receiving"); "kept" is a packet 162 of why 01 that
the reader of the older contract (DESIGN-group-invite-members.md section 2) still reads, and the proof's reader drops.

"answers": the groups toxcore holds for us (chat id, our key in it now, the keys we had in it before) and a question
about a chat id and a key; what we answer (section 5).

"claims": one event of the exchange and what the client knows at that moment, and everything it does (section 3).
"answered": the answer of the contact to the question about a claim, and what follows (section 4).
"asking": whether a question goes now (section 4). "arrival": whether a new claim is kept at all (section 4, the quiet
day). "reoffers": whether a link makes a silent offer once our own key in the group changed (section 7).
"answering": the times of questions from one contact, and which of them are answered (section 5).
"shown": what a client keeps of a member (no record, a link, a claim kept before the contract or one made since, its
time 0 for kept) and what it shows: the member as the contact, and the line of section 8 on the member's own page.

Standard library only.
"""
import hashlib
import json
import sys
from pathlib import Path

PREFIX = b"KQ member proof 1"
PACKET_ID = 0xA2
MAGIC = b"KQ"
VERSION = 0x01
WHY_QUESTION = 0x03
WHY_YES = 0x04
WHY_NO = 0x05
PACKET_SIZE = 4 + 1 + 32
SECOND = 1_000
MINUTE = 60 * SECOND
HOUR = 60 * MINUTE
DAY = 24 * HOUR
QUIET_MS = DAY
ANSWER_WINDOW_MS = MINUTE
ANSWER_LIMIT = 30

# The test of each client that reads this file; --check finds each of them in the tree.
TEST_FILES = {
    "desktop": "khandaq-desktop/test/model/airmemberproof_test.cpp",
    "android": "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
               "GroupMemberProofVectorsTest.java",
    "ios": "khandaq-ios/AntidoteTests/GroupMemberProofTests.swift",
}


def fill(byte):
    return bytes([byte]) * 32


def subject(chat_id, member_key):
    return hashlib.sha256(PREFIX + chat_id + member_key).digest()


def packet(why, h):
    return bytes([PACKET_ID]) + MAGIC + bytes([VERSION, why]) + h


def read(data):
    """(why, subject) of a packet 162 of why 03, 04 or 05; None for anything a client drops as one."""
    if len(data) != PACKET_SIZE or data[0] != PACKET_ID or data[1:3] != MAGIC or data[3] != VERSION:
        return None
    if data[4] not in (WHY_QUESTION, WHY_YES, WHY_NO):
        return None
    return data[4], data[5:]


def answer(groups, h):
    """Section 5: yes for the subject of a group toxcore holds and a key of ours in it, now or before."""
    for group in groups:
        chat_id = bytes.fromhex(group["chatId"])
        for key in [group["selfKey"], *group["formerKeys"]]:
            if subject(chat_id, bytes.fromhex(key)) == h:
                return "yes"
    return "no"


NOTHING = {
    "card": False,
    "plainRequest": False,
    "acceptNow": False,
    "request": False,
    "addContact": False,
    "takeOffer": False,
    "claim": False,
    "acceptWaits": False,
    "madeByExchange": False,
    "ask": False,
    "keepId": False,
    "fillId": False,
}


def on_claim(event, contact, linked, offer_matches, claim_without_id):
    """Section 3: what one event of the exchange makes the client do."""
    out = dict(NOTHING)
    if event == "offer":
        if not contact:
            out["card"] = True
        elif linked:
            out.update(acceptNow=True, keepId=True)
        else:
            out.update(claim=True, acceptWaits=True, ask=True)
    elif event == "cardAccept":
        if linked:
            out.update(acceptNow=True, keepId=True)
        else:
            out.update(acceptNow=True, claim=True, ask=True, request=not contact, madeByExchange=not contact)
    elif event == "accept":
        if not offer_matches:
            out["fillId"] = claim_without_id
        elif not contact:
            pass
        elif linked:
            out.update(takeOffer=True, keepId=True)
        else:
            out.update(takeOffer=True, claim=True, ask=True)
    elif event == "request":
        if offer_matches:
            out.update(takeOffer=True, addContact=True, claim=True, madeByExchange=True, ask=True)
        else:
            out["plainRequest"] = True
    else:
        raise ValueError(event)
    return out


def on_answer(said, accept_waits, member_online, made_by_exchange, other_links, id_known):
    """Section 4: what the answer of the contact to a question about a claim makes the client do."""
    yes = said == "yes"
    return {
        "link": yes,
        "keepId": yes and id_known,
        "acceptNow": yes and accept_waits and member_online,
        "acceptStillWaits": yes and accept_waits and not member_online,
        "drop": not yes,
        "removeContact": not yes and made_by_exchange and not other_links,
        "quiet": not yes,
    }


def may_ask(online, asked_this_connection, linked):
    """Section 4: a question about a claim goes while the contact is online, once a connection, until it is a link."""
    return online and not asked_this_connection and not linked


def kept_on_arrival(quiet_since_ms_ago):
    """Section 4: a claim of a member, a contact and a group the contact denied less than a day ago is dropped."""
    return quiet_since_ms_ago is None or quiet_since_ms_ago >= QUIET_MS


def reoffer(linked, contact, kept_self_key, self_key_now):
    """Section 7: (whether a silent offer goes to the member of a link, our key in the group kept with it after)."""
    if not linked or not contact:
        return False, kept_self_key
    goes = kept_self_key != "" and kept_self_key != self_key_now
    return goes, self_key_now


def shown(exists, confirmed, since_ms):
    """Sections 6 and 8: a link shows the member as the contact; a claim shows nothing of the contact, and one kept
    before this contract (made at 0) has the line of section 8 on the member's own page, without the contact's name or
    photo; a claim made since has none."""
    linked = exists and confirmed
    return {"contact": linked, "keptLine": exists and not confirmed and since_ms == 0}


def answered(times):
    """Section 5: at most ANSWER_LIMIT questions of one contact in any ANSWER_WINDOW_MS are answered."""
    taken = []
    out = []
    for at in times:
        recent = [t for t in taken if at - t < ANSWER_WINDOW_MS]
        if len(recent) < ANSWER_LIMIT:
            taken.append(at)
            out.append(True)
        else:
            out.append(False)
        taken = [t for t in taken if at - t < ANSWER_WINDOW_MS]
    return out


def hash_vectors():
    pairs = [
        ("chat 11, member 22", fill(0x11), fill(0x22)),
        ("chat 11, member 33", fill(0x11), fill(0x33)),
        ("chat 44, member 22", fill(0x44), fill(0x22)),
        ("counting bytes", bytes(range(32)), bytes(range(32, 64))),
    ]
    return [
        {"name": name, "chatId": chat.hex().upper(), "memberKey": key.hex().upper(), "subject": subject(chat, key).hex().upper()}
        for name, chat, key in pairs
    ]


def packet_vectors():
    h = subject(fill(0x11), fill(0x22))
    valid = [
        {"name": name, "why": why, "subject": h.hex().upper(), "hex": packet(why, h).hex().upper()}
        for name, why in (("question", WHY_QUESTION), ("yes", WHY_YES), ("no", WHY_NO))
    ]
    question = packet(WHY_QUESTION, h)
    old = bytes([PACKET_ID]) + MAGIC + bytes([VERSION, 0x01]) + fill(0x11) + fill(0x22)
    invalid_bytes = [
        ("36 bytes", question[:-1]),
        ("38 bytes", question + b"\x00"),
        ("another id", bytes([0xA1]) + question[1:]),
        ("another magic", question[:1] + b"KR" + question[3:]),
        ("version 02", question[:3] + b"\x02" + question[4:]),
        ("why 00", question[:4] + b"\x00" + question[5:]),
        ("why 01 of 37 bytes", question[:4] + b"\x01" + question[5:]),
        ("why 02 of 37 bytes", question[:4] + b"\x02" + question[5:]),
        ("why 06", question[:4] + b"\x06" + question[5:]),
        ("why 03 of 69 bytes", question + fill(0x22)),
        ("empty", b""),
    ]
    invalid = []
    for name, data in invalid_bytes:
        assert read(data) is None, name
        invalid.append({"name": name, "hex": data.hex().upper()})
    for one in valid:
        assert read(bytes.fromhex(one["hex"])) == (one["why"], h), one["name"]
    assert read(old) is None
    return {"valid": valid, "invalid": invalid, "kept": [{"name": "why 01 of 69 bytes", "hex": old.hex().upper()}]}


def answer_vectors():
    g1 = {"chatId": fill(0x11).hex().upper(), "selfKey": fill(0x22).hex().upper(), "formerKeys": [fill(0x23).hex().upper()]}
    g2 = {"chatId": fill(0x44).hex().upper(), "selfKey": fill(0x55).hex().upper(), "formerKeys": []}
    cases = [
        ("our key now", [g1, g2], fill(0x11), fill(0x22)),
        ("a key we had in the group before", [g1, g2], fill(0x11), fill(0x23)),
        ("our key in the other group", [g1, g2], fill(0x44), fill(0x55)),
        ("our key of one group with the chat id of another", [g1, g2], fill(0x44), fill(0x22)),
        ("a key of another member", [g1, g2], fill(0x11), fill(0x66)),
        ("a group we are not in", [g2], fill(0x11), fill(0x22)),
        ("no groups", [], fill(0x11), fill(0x22)),
        ("the subject with the chat id and the key swapped", [g1], fill(0x22), fill(0x11)),
    ]
    out = []
    for name, groups, chat, key in cases:
        h = subject(chat, key)
        out.append({
            "name": name,
            "groups": groups,
            "chatId": chat.hex().upper(),
            "memberKey": key.hex().upper(),
            "subject": h.hex().upper(),
            "expect": answer(groups, h),
        })
    return out


def claim_vectors():
    cases = [
        ("an offer naming a key that is no contact: the request card", "offer", False, False, False, False),
        ("an offer naming a contact already linked to that member: the accept at once", "offer", True, True, False, False),
        ("an offer naming a contact: a claim, the question, the accept waits", "offer", True, False, False, False),
        ("Accept on the card of a key that is no contact", "cardAccept", False, False, False, False),
        ("Accept on the card of a key added as a contact meanwhile", "cardAccept", True, False, False, False),
        ("Accept on a card of a member linked to that contact meanwhile", "cardAccept", True, True, False, False),
        ("an accept with no offer of ours", "accept", True, False, False, False),
        ("an accept with no offer of ours, after their request made a claim without the ID", "accept", True, False, False, True),
        ("an accept to our offer naming a key that is no contact: nothing is added", "accept", False, False, True, False),
        ("an accept to our offer naming a contact linked to that member", "accept", True, True, True, False),
        ("an accept to our offer naming a contact", "accept", True, False, True, False),
        ("a request with the nonce of our offer", "request", False, False, True, False),
        ("a request with a nonce of no offer of ours", "request", False, False, False, False),
    ]
    return [
        {
            "name": name,
            "event": event,
            "contact": contact,
            "linked": linked,
            "offerMatches": offer_matches,
            "claimWithoutId": claim_without_id,
            "expect": on_claim(event, contact, linked, offer_matches, claim_without_id),
        }
        for name, event, contact, linked, offer_matches, claim_without_id in cases
    ]


def answered_vectors():
    out = []
    for said in ("yes", "no"):
        for accept_waits in (False, True):
            for member_online in (False, True):
                for made in (False, True):
                    for other_links in (False, True):
                        for id_known in (False, True):
                            if not accept_waits and member_online:
                                continue
                            name = "%s, the accept %s%s, %s, %s, %s" % (
                                said,
                                "waits" if accept_waits else "does not wait",
                                (" and the member is online" if member_online else " and the member is away") if accept_waits else "",
                                "a contact the exchange made" if made else "a contact the person made",
                                "behind another link" if other_links else "behind no other link",
                                "their ID known" if id_known else "their ID not known",
                            )
                            out.append({
                                "name": name,
                                "answer": said,
                                "acceptWaits": accept_waits,
                                "memberOnline": member_online,
                                "madeByExchange": made,
                                "otherLinks": other_links,
                                "idKnown": id_known,
                                "expect": on_answer(said, accept_waits, member_online, made, other_links, id_known),
                            })
    return out


def asking_vectors():
    out = []
    for online in (False, True):
        for asked in (False, True):
            for linked in (False, True):
                out.append({
                    "name": "%s, %s, %s" % (
                        "online" if online else "offline",
                        "asked in this connection" if asked else "not asked in this connection",
                        "a link" if linked else "a claim",
                    ),
                    "online": online,
                    "askedThisConnection": asked,
                    "linked": linked,
                    "expect": may_ask(online, asked, linked),
                })
    return out


def arrival_vectors():
    cases = [
        ("never denied", None),
        ("denied a second ago", SECOND),
        ("denied an hour ago", HOUR),
        ("denied a day less a millisecond ago", QUIET_MS - 1),
        ("denied a day ago", QUIET_MS),
        ("denied two days ago", 2 * DAY),
    ]
    return [{"name": name, "deniedMsAgo": ago, "expect": kept_on_arrival(ago)} for name, ago in cases]


def reoffer_vectors():
    k1 = fill(0x22).hex().upper()
    k2 = fill(0x23).hex().upper()
    cases = [
        ("a link, our key the same", True, True, k1, k1),
        ("a link, our key changed", True, True, k1, k2),
        ("a link kept without our key", True, True, "", k2),
        ("a claim, our key changed", False, True, k1, k2),
        ("a link whose contact was removed", True, False, k1, k2),
    ]
    out = []
    for name, linked, contact, kept, now in cases:
        goes, after = reoffer(linked, contact, kept, now)
        out.append({
            "name": name,
            "linked": linked,
            "contact": contact,
            "keptSelfKey": kept,
            "selfKeyNow": now,
            "expect": {"reoffer": goes, "keptSelfKeyAfter": after},
        })
    return out


def shown_vectors():
    made = 1_797_260_400_000
    cases = [
        ("no record of the member", False, False, 0),
        ("a link", True, True, made),
        ("a link kept before the contract that its contact confirmed since", True, True, 0),
        ("a claim kept before the contract: the line, nothing of the contact", True, False, 0),
        ("a claim made since: nothing at all", True, False, made),
    ]
    return [{"name": name, "exists": exists, "confirmed": confirmed, "sinceMs": since,
             "expect": shown(exists, confirmed, since)} for name, exists, confirmed, since in cases]


def answering_vectors():
    burst = list(range(0, 31))
    cases = [
        ("thirty in a second, then one more", burst),
        ("thirty in a second, then one a minute after the first", burst[:30] + [ANSWER_WINDOW_MS]),
        ("one a second for a minute and a half", [i * SECOND for i in range(90)]),
    ]
    return [{"name": name, "times": times, "expect": answered(times)} for name, times in cases]


def build():
    return {
        "rule": "docs/DESIGN-group-member-proof.md",
        "prefixHex": PREFIX.hex().upper(),
        "packetSize": PACKET_SIZE,
        "quietMs": QUIET_MS,
        "answerWindowMs": ANSWER_WINDOW_MS,
        "answerLimit": ANSWER_LIMIT,
        "hashes": hash_vectors(),
        "packets": packet_vectors(),
        "answers": answer_vectors(),
        "claims": claim_vectors(),
        "answered": answered_vectors(),
        "asking": asking_vectors(),
        "arrival": arrival_vectors(),
        "reoffers": reoffer_vectors(),
        "answering": answering_vectors(),
        "shown": shown_vectors(),
    }


def main(argv):
    check = "--check" in argv
    paths = [a for a in argv if not a.startswith("--")]
    path = Path(paths[0]) if paths else Path(__file__).with_name("member_proof_vectors.json")
    made = build()
    text = json.dumps(made, ensure_ascii=False, indent=1) + "\n"
    if check:
        if path.read_text(encoding="utf-8") != text:
            print(f"{path} is not what {Path(__file__).name} makes: run it again")
            return 1
        root = Path(__file__).resolve().parents[2]
        for client, test in TEST_FILES.items():
            if not (root / test).is_file():
                print(f"{client}: {test} is missing")
                return 1
        print(f"{path}: as made, {len(made['claims'])} claims, {len(made['answered'])} answers")
        return 0
    path.write_text(text, encoding="utf-8")
    print(f"wrote {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
