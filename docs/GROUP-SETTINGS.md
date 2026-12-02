# Group settings: one contract for every Khandaq client (v1)

Version 1, 01.12.2026, written against master `007466de` after reading what Android, iOS and the
desktop do with the settings of a group, and what toxcore (NGC) does with them. It covers the
password, the member limit, who can write, the topic lock, and what a client does when the members of
a group do not let it in. The privacy of a group (who can join) has its own rules in design/DESIGN.md.

| File | What |
|---|---|
| `docs/GROUP-SETTINGS.md` | this document |
| `tools/groups/group_settings_vectors.json` | 73 vectors: 41 member limits as typed, 7 full groups, 17 passwords, 8 runs of refusals |
| `tools/groups/group_settings_vectors_check.py` | the reference (Python, standard library); `python3 -I tools/groups/group_settings_vectors_check.py` checks every vector |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors
win and the contract gets fixed.

## 1. Who changes what

1. The password, the member limit, who can write, the topic lock and the privacy are changed by the
   **founder alone**. A client MUST NOT offer their controls to anyone else: toxcore refuses them.
2. Everyone in the group SHOULD see in words who can write, whether there is a password, and the
   member limit. The password itself MUST be shown to the founder only, hidden until they ask for it.
3. toxcore takes no change while the group is disconnected on this device. The controls MUST be off
   then, and say why.
4. A control shows **what toxcore holds**, never the choice of the person alone: after a change the
   client asks toxcore again.
5. After a setter returned an error the client MUST ask toxcore before it says that the change failed.
   NGC changes the shared state first and sends it second: with `FAIL_SEND` the change is made, and the
   members take it by the version of the shared state. (`tox_group_set_topic_lock` also answers so
   when the topic itself could not be sent.)
6. After a change that was made the client MUST save the profile: a founder who loses the new version of
   the shared state cannot make the members take an older one.

## 2. The password

1. At most **32 bytes** of UTF-8. A longer one MUST be refused as it is typed, never cut: cut, it is
   another password on another client.
2. White space around it is taken off, when it is set and when a group is joined with it (Unicode
   `Zs`, `Zl`, `Zp`, and U+0009 to U+000D). Inside it, the spaces, the case and the composition of the
   characters stay as typed.
3. Empty means none: saving an empty field takes the password off.
4. The founder is told that new members will need the password and that those in the group stay in it.
   toxcore does ask for it again of a member who was away when it changed and joins again: that
   member is refused until somebody gives it to them (§4).
5. The password MUST NOT be written to a log, a crash report, a notification or a link.
6. A password a group was joined with MUST be kept until the group synced, beside the chat id of that
   join: toxcore saves neither before. After the sync, after leaving, or once the group is joined with
   another, it MUST be gone from there.

## 3. The member limit

1. A whole number **from 1 to 65535**, in decimal digits of any script, at most 6 of them, with white
   space around. A sign, a separator, a letter or anything else is refused. toxcore takes 0 as well,
   and nobody could join that group then.
2. A group is full when as many peers are in it as the limit says, or more (`peers >= limit`); peers are
   counted as toxcore counts them, this device included. A limit toxcore does not know yet (0) is never
   full, and no number is shown for it.
3. Lowering the limit below the number of members is allowed: nobody goes, nobody new comes.

## 4. When the members do not let us in

NGC answers a join with `PEER_LIMIT` or `INVALID_PASSWORD` (`tox_group_join_fail_cb`), and the group is
disconnected then. It never says which member refused, the packet may get lost, and the founder is
refused by nobody.

1. A refusal MUST NOT be answered with a reconnect at once. (The desktop and Android reconnected at
   every one: a wrong password was sent without end.)
2. **A wrong password of a group this device was never in** is not tried again by itself. It is tried
   again when the person gives another password, asks to join again, or starts the app again.
3. **Any other refusal** is tried again: 20 s after the first one for that reason, 1 min after the
   second, 3 min after the third, and 10 min after each later one. One member who was away refuses by what they know, and the next try may meet
   another; the founder may raise the limit or take the password back.
4. The person is told once for each reason: the first refusal, and the first one for another reason.
   Never again at each try.
5. A group joined by itself (Khandaq Community) is tried as in 3 and the person is told nothing.
6. A wrong password SHOULD be told with a way to give another. toxcore takes a password only as a join
   begins, so the client leaves the instance it has and joins the group by its ID again:
   - a group that never synced loses nothing;
   - a group this device is in is joined as a **new member**: the person is told so before. The history
     stays, the role does not;
   - a group by invitation only that synced cannot be joined by its ID: nothing is offered there.
7. The state of §4 is forgotten when the group connects, is left, is joined again by the person, or an
   invitation to it is taken.
8. An invitation the client asked for itself, to a group it is joining, is taken with the password that
   join was given, and only once: a refusal of it ends the request. (Accepting any other invitation to a
   group with a password is GRP-10 of docs/PARITY.md.)

## 5. Where it is

| | Rules | Vectors run by |
|---|---|---|
| Desktop | `src/model/air/airgroupsettings.*`, `src/core/core.cpp`, `src/widget/air/airgroupsetup.*` | `test/model/airgroupsettings_test.cpp` |
