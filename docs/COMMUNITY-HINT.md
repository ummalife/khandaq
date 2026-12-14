# Khandaq Community explains itself: one card and one section on every client (GRP-20)

Version 1, 14.12.2026, written against master `43b62919c` for the owner's task 32 of 14.12.2026. Every new profile
joins Khandaq Community by itself (SPEC-community, part B: iOS `KhandaqCommunity.swift`, Android
`KhandaqCommunity.java` and `CommunityAutoJoin.java`, the desktop `src/model/air/aircommunity.h`), and people asked in
it what the group is and how they got there. The group now says it itself: once as a card at the top of its chat, and
always as a section of its info. Section 6 adds what a restored profile does with the Community, a fault found on the
way.

| File | What |
|---|---|
| `docs/COMMUNITY-HINT.md` | this document |
| `tools/community-hint/community_hint_vectors.json` | the cases: when the card and the section stand (`shows`), what a value of the QA hook names (`qa`), the marks a restore leaves (`restore`), and `words`, the English of section 4 |
| `tools/community-hint/build_community_hint_vectors.py` | their reference (Python, standard library); `python3 -I tools/community-hint/build_community_hint_vectors.py --check` checks the file against it |
| `tools/profile-backup` | the key `communityHintSeen` of the profile section (rule 9): `communityHint.lines` of its vectors |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed.

## 1. The card

1. **Where.** The card stands at the top of the chat of Khandaq Community while this profile is a member of the group
   (it has not left it) and has not dismissed the card. It stands under the header, under the band of the network and
   the bar of a pinned message where they show, above the messages, and does not scroll with them.
2. **Never elsewhere.** Not in any other group, not in a chat with a person, not in Saved Messages, not in a Community
   the person left (its row kept with its history, rule 2 of GROUP-SETTINGS.md section 8), not in the preview of a
   long press of its row.
3. **Got it.** It carries the title, the words and one button, Got it. Got it sets the mark of rule 7: the card goes
   at once and never comes back in this profile, after a restart, a new version or a restore of its backup. Nothing
   else dismisses it: leaving the chat, scrolling, a mute, a restart, the end of the app.
4. **Once for everyone.** People who joined before this version see it once too: no profile has the mark until its
   Got it.
5. **How it looks.** Our card, in the app's language and direction, in the tokens of the system notes of a chat (iOS's
   card of encryption, `kq-req` of the design system): ground `sunken`, radius `card`, padding 12, 16 from the sides of
   the log on a phone (8 above), at most the width of the column of bubbles on a computer; the title in `label` weight
   600 `ink`, a heading for the screen reader; the words in `label` weight 400 `ink-2`; Got it an ink button
   (`kq-btn-ink`) at the end edge. Light and dark follow the theme; in a right-to-left language the card is mirrored
   and the name "Khandaq Community" stays as it is, isolated. The screen reader reads the title, the words, then the
   button. At the largest text sizes the card takes at most 40 % of the height of the chat under the header and its
   words scroll inside it, as the read-only bar of a group does (design/DESIGN.md, Groups on the phone).

## 2. The section of the group's info

6. The info of Khandaq Community (its dossier: a tap on its name at the top of the chat on a phone, a click on a
   computer) carries, while the profile is a member, a section of its own right under the name and the counts: the
   title as its heading and the words of the info (section 4), without a button. It is there whether the card was
   dismissed or not, so the explanation can be found again. A Community the person left shows no such section.

## 3. The mark

7. **`communityHintSeen`**, a boolean that only ever becomes true, is kept with the profile where each client keeps
   the Community's other marks: iOS `CommunityMarks` in the profile's `air-local.json` (`AirLocalStore`), Android the
   profile's settings (`get_g_opts`) under `KhandaqCommunity.markKey("community.hintSeen", <own ID>)`, the desktop the
   profile's `Air::LocalStore` (`"community": {"hintSeen": true}`). It is never a setting of the device or the
   computer, and it is never written for a profile that has not pressed Got it.
8. An older version that rewrites its store may drop the key it does not know; the card then shows once more after a
   downgrade. That is accepted.
9. **The backup** (docs/PROFILE-BACKUP.md section 4.3): the profile section carries `"communityHintSeen": true` when the
   mark is set, and nothing otherwise. A reader keeps the key only when it is the JSON value `true`; any other value is
   left out and the line is read without it, never refused; an older reader skips the key. A restore sets the mark
   when the backup carries it and never clears it.

## 4. The words

`%1` is the name of the group as every client shows it, "Khandaq Community", isolated (docs/NAMES.md); it is not
translated. A tap on a phone, a click on a computer: the card's words differ only in that verb.

| Key | English | Where |
|---|---|---|
| `title` | What is this group? | the card's title and the heading of the info's section |
| `cardTap` | %1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by itself. You can mute it or leave it in the group's info: tap its name at the top. An invitation or its link brings you back. | the card, iOS and Android |
| `cardClick` | %1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by itself. You can mute it or leave it in the group's info: click its name at the top. An invitation or its link brings you back. | the card, the desktop |
| `info` | %1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by itself. You can mute it or leave it here. An invitation or its link brings you back. | the info's section |
| `gotIt` | Got it | the card's button |

Translated into the 37 languages of docs/APP-LANGUAGES.md; Russian, Arabic and Chinese by hand, the others through the
translation memory. A rejoin needs an invitation or the group's link or key, as GROUP-SETTINGS.md section 8 says when
a group is left; the site publishes no link of the Community (the coordinator, 14.12.2026).

## 5. Testing it by hand

10. The real Khandaq Community is never joined by a test profile. A Debug build may name one group of the test, the
    QA Community, that the card and the info's section take for the Community, and nothing else does: its name, its
    pin, its files, the auto-join and the Community's marks stay those of any group. iOS reads the environment
    variable `KHANDAQ_QA_COMMUNITY` under `#if DEBUG`; the desktop reads `KHANDAQ_QA_COMMUNITY` only in a build
    without `NDEBUG`; Android reads the file `files/qa-community` of the app's own files, from code that only its debug
    build has (`src/debug`). The value is the group's chat id, 64 hexadecimal digits in either case, with white space
    around it allowed; anything else names nothing. A Release build never reads it.
11. A test profile founds a group of its own ("QA Community"), takes its chat id, and starts again with the hook
    naming it: the card is there at the first open, Got it takes it away for good, a restart does not bring it back,
    the info's section stays; another group shows neither; the group left shows neither. The auto-join stays shut
    by the hooks each client has (`KHANDAQ_QA_NO_COMMUNITY`, Android's debug build without `files/qa-join-community`,
    iOS's demo world, the unit-test host and a UI test of the real messenger, `UI_TESTING_REAL`).

## 6. A restored profile and the Community

12. A profile restored from a backup (docs/PROFILE-BACKUP.md) is not a new profile: Khandaq Community is among its
    groups when it was there before (the Tox save holds them), and it never joins the Community by itself. A person who
    left the group, or deleted it, is not put back in it by a restore.
13. Its mute stays as the backup has it. The lift of a mute for good that the auto-join of 0.2.57 to 0.2.59 left
    (0.2.60, `restoreSound`) never runs on a restored profile: a mute for good in a backup is the person's.
14. So a restore sets, in the profile it writes, the marks `autoJoinDone` and `soundRestored` (iOS `CommunityMarks`,
    Android `community.autoJoinDone` and `community.soundRestored` under the restored ID, the desktop's
    `Air::LocalStore`), and `hintSeen` when the backup carries `communityHintSeen` (rule 9). `left` is not needed for
    either rule and is not set.

Before 14.12.2026 iOS set `autoJoinDone` only, so a Community muted for good came back with its sound on at the first
start; Android and the desktop set none, so a person who had left the Community was put back in it at the first
connection after a restore.
