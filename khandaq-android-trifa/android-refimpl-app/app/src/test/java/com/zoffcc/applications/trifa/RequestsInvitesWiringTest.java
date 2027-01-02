package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): where the app meets the requests and the invitations that may not read. A
 * request, an offer and an invitation that come wait for them, before anything judges them; Accept, Decline and Join of
 * the person say when they did not read, and add, take or join nothing then; the notifications of cards answered are
 * not taken back while either does not read. Read in the source, as UnreadWiringTest reads the wiring of level H2a.
 */
public class RequestsInvitesWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** The source without comments, each run of white space one space. */
    private static String bare(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read(JAVA + name)).replaceAll("\\s+", " ").trim();
    }

    private static int at(final String text, final String part)
    {
        final int at = text.indexOf(part);
        assertTrue(part, at >= 0);
        return at;
    }

    @Test
    public void a_request_and_an_offer_wait_for_the_requests_before_they_are_judged()
    {
        final String request = ChatPinsTest.body(bare("MainActivity.java"),
                                                 "static void android_tox_callback_friend_request_cb_method(");
        final int list = at(request, "if (AirBlockList.holdsUntilRead(");
        final int holds = at(request, "if (AirRequestStore.holdsUntilRead(() -> TrifaToxService.tox_thread_tasks.run("
                                      + "\"friend request\", () -> android_tox_callback_friend_request_cb_method("
                                      + "friend_public_key, friend_request_message, length)))) {");
        assertTrue("after the list of blocked keys", list < holds);
        assertTrue("before the repeat is asked",
                   holds < at(request, "final boolean told_before = HelperMsgNotification.is_request_waiting("
                                       + "friend_public_key__);"));

        final String offer = ChatPinsTest.body(bare("GroupContactExchange.java"), "private static void onOffer(");
        final int waits = at(offer, "if (AirRequestStore.holdsUntilRead(() -> WORK.execute(() -> onOffer(gid, member, "
                                    + "packet)))) {");
        assertTrue(at(offer, "if (AirBlockList.holdsUntilRead(") < waits);
        assertTrue("before the repeat check", waits < at(offer, "final Long last = LAST_OFFER_FROM.get(from);"));
        assertTrue(waits < at(offer, "if (AirRequestStore.isAnswered(gid, member, packet.nonceHex()))"));
    }

    @Test
    public void an_invitation_waits_for_the_invitations_before_anything_of_it_is_done()
    {
        final String main = bare("MainActivity.java");
        final String conference = ChatPinsTest.body(main,
                                                    "static void android_tox_callback_conference_invite_cb_method(");
        final int holds = at(conference, "if (AirInviteStore.holdsUntilRead(() -> TrifaToxService.tox_thread_tasks"
                                         + ".run(\"conference invite\", () -> "
                                         + "android_tox_callback_conference_invite_cb_method(friend_number, "
                                         + "a_TOX_CONFERENCE_TYPE, cookie_buffer, cookie_length)))) {");
        assertTrue(holds < at(conference, "final String inviter_key = "));
        final String group = ChatPinsTest.body(main, "static void android_tox_callback_group_invite_cb_method(");
        final int waits = at(group, "if (AirInviteStore.holdsUntilRead(() -> TrifaToxService.tox_thread_tasks.run("
                                    + "\"group invite\", () -> android_tox_callback_group_invite_cb_method("
                                    + "friend_number, invite_data, invite_data_length, group_name)))) {");
        assertTrue(waits < at(group, "String incoming_id = null;"));
    }

    @Test
    public void accept_and_decline_of_the_person_say_when_the_requests_or_the_invitations_did_not_read()
    {
        final String fragment = bare("AirFragment.java");
        final String accept = ChatPinsTest.body(fragment,
                                                "static boolean acceptContactRequest(final String publicKey)");
        final int marked = at(accept, "if (!AirRequestStore.markAcceptedByThePerson(publicKey)) { return false; }");
        assertTrue("before the contact is added",
                   marked < at(accept, "HelperFriend.add_friend_to_system(publicKey, false, null);"));
        at(ChatPinsTest.body(fragment, "public void onAccept("),
           "if (!acceptContactRequest(request.publicKey)) "
           + "{ sayOnCard(getString(R.string.add_friend_failed_not_ready)); return; } "
           + "accepted = new Accepted(request, place, true);");
        at(ChatPinsTest.body(bare("LinkCardActivity.java"), "public void acceptRequest(final String publicKey)"),
           "if (!AirFragment.acceptContactRequest(publicKey)) { toast(R.string.add_friend_failed_not_ready); }");

        final String decline = ChatPinsTest.body(fragment, "private void endDecline(");
        at(decline, "if (card.invite) { notRead = AirInviteStore.removeByThePerson(card.id) == "
                    + "AirInviteStore.Taken.NOT_READ; } else { notRead = AirRequestStore.declineByThePerson("
                    + "card.publicKey) == AirRequestStore.Declined.NOT_READ; }");
        at(decline, "if (notRead && getView() != null) "
                    + "{ sayOnCard(getString(R.string.add_friend_failed_not_ready)); render(); }");
    }

    @Test
    public void join_reads_the_invitations_again_and_says_when_they_did_not_read()
    {
        final String join = ChatPinsTest.body(bare("AirFragment.java"), "private void joinInvite(");
        final int read = at(join, "if (!AirInviteStore.readsNow()) { handler.post(() -> { final View current = "
                                  + "getView(); if (current != null) { AirToast.show(current, "
                                  + "getString(R.string.add_friend_failed_not_ready)); } }); return; }");
        assertTrue(read < at(join, "final AirInviteStore.Invite invite = AirInviteStore.find(id);"));
        final String password = ChatPinsTest.body(bare("AirGroupPasswordPrompt.java"), "static void joinWithPassword(");
        final int again = at(password, "if (!AirInviteStore.readsNow()) { MAIN.post(() -> { if "
                                       + "(anchor.isAttachedToWindow()) { AirToast.show(anchor, activity.getString("
                                       + "R.string.add_friend_failed_not_ready)); } }); return; }");
        assertTrue(again < at(password, "final AirInviteStore.Invite invite = AirInviteStore.find(id);"));
    }

    @Test
    public void notifications_of_cards_are_not_taken_back_while_the_requests_or_the_invitations_do_not_read()
    {
        final String forget = ChatPinsTest.body(bare("HelperMsgNotification.java"),
                                                "static void forget_answered_requests()");
        final int read = at(forget, "final List<AirRequestStore.Pending> requests = AirRequestStore.readOrNull(); "
                                    + "final List<AirInviteStore.Invite> invites = AirInviteStore.readOrNull(); "
                                    + "if (requests == null || invites == null) { return; }");
        assertTrue(read < at(forget, "for (final AirRequestStore.Pending request : requests)"));
        assertTrue(read < at(forget, "for (final AirInviteStore.Invite invite : invites)"));
    }
}
