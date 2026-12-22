# What a screen reader hears on the call screen

Version 1, 22.12.2026 (accessibility, A-16 of the audit of 21.12.2026; WCAG 4.1.3). The screen of a call between two
people: Android `CallingActivity`, iOS `CallBaseController` and its controllers, the desktop's call window. Not a
group's call (CALL-03).

## 1. The state line

Under the name, one line says where the call stands: "Incoming call" while theirs rings, "Calling" while ours waits for
an answer, then the time of the call ("4:12") once it is up, and "Call ended" as the screen goes (PARITY CALL-01).

## 2. The rules

1. **Connected.** The moment the call is up on the screen (answered and started, the state that puts the time on the
   line), a screen reader says "Connected" once (`air_call_connected`). Only on a screen that showed the words first:
   a screen opened while the call is already up, as on a return to it, says nothing new.
2. **The time never speaks by itself.** It is not a live region and is not announced as it runs; a screen reader reads
   it on the line when it comes to the line, as any text.
3. **Call ended.** As the screen goes, the line says "Call ended", once. If the call ends while "Connected" is still
   being said, "Connected" ends first, and "Call ended" is said once all the same.
4. **What it is said through.** The words come from the line itself as a status message (a live region on Android),
   not from an announcement with no view behind it, where the client can: announcements are deprecated on Android
   since API 36, and services may ignore them. Taking it back says nothing: the line stops being a live region before
   its description goes.
5. **The look does not change.** The line shows its words and its time as before.
6. **Nothing outlives the screen.** What waits to end "Connected" goes as the line leaves its window, and as the screen
   ends.

## 3. The clients

| Client | What it does |
|---|---|
| Android | `CallStateSpeech` on the state line (`right_left_text_1`), which says it through `SpokenOnce`, as every line of the app says a change once ([SPOKEN.md](SPOKEN.md) section 4). `CallingActivity.show_call_state` tells it the state of the call before the line shows it: up or not yet, by `Callstate.accepted_call` and `Callstate.call_start_timestamp`, as the line takes the timer, never by the line's text. As up follows not yet, the line is a polite live region described as "Connected" for 2 seconds (`CallStateSpeech.SAYING_MS`): the first change of it that tells its description goes out, whenever the framework sends it, and its accessibility delegate holds back every other change of its content in that time (the timer's ticks), since TalkBack lets frequent changes of a live region through by default and drops a phrase said again only within a second. Then the line is no live region, then has no description, and the timer reads on it. The end that waits is a message of its own handler, taken back as the line leaves its window and in `CallingActivity.onDestroy`. "Call ended": `show_call_ended`, after the end of "Connected", still through `announceForAccessibility` (until the task that moves the app off announcements). Tests: `CallStateSpeechTest` on the framework's views (API 30, 32, 33 and 34), its changes sent at once and late; on a device `CallStateSpeechDeviceTest`, the events an accessibility service is given by such a line in a window, with no call. |
| iOS | "Call ended" as the screen goes (`CallBaseController.prepareForRemoval`). "Connected": not yet (the audit's I-21). |
| Desktop | Not checked against this document yet. |
