package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): where the app asks the stores that may not read. A request and an offer of
 * a member wait unseen for the block list, the request on the tox thread and the offer before its repeat check, so the
 * one judged again is not a repeat; our offer to a contact waits too. What the person does is refused with a line
 * when its store does not read even read again: Block (all or nothing: no request or contact goes), Unblock on the
 * Blocked screen and on a link's card, Verify and its undo, the timer of a chat (its chooser does not open on a timer
 * it could not read) and our own in a group, and Apply to chats, whose default did not read. The join of Khandaq
 * Community stops while the mark of a leave does not read.
 */
public class UnreadWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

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
    public void a_request_waits_for_the_block_list_and_is_judged_again_on_the_tox_thread()
    {
        final String request = ChatPinsTest.body(bare("MainActivity.java"),
                                                 "static void android_tox_callback_friend_request_cb_method(");
        final int holds = at(request, "if (AirBlockList.holdsUntilRead(() -> TrifaToxService.tox_thread_tasks.run("
                                      + "\"friend request\", () -> android_tox_callback_friend_request_cb_method("
                                      + "friend_public_key, friend_request_message, length)))) {");
        assertTrue("before it is judged", holds < at(request, "if (AirBlockList.isBlocked(friend_public_key__))"));
    }

    @Test
    public void an_offer_waits_before_its_repeat_check_and_our_offer_to_a_contact_waits_too()
    {
        final String exchange = bare("GroupContactExchange.java");
        final String offer = ChatPinsTest.body(exchange, "private static void onOffer(");
        final int holds = at(offer, "if (AirBlockList.holdsUntilRead(() -> WORK.execute(() -> onOffer(gid, member, "
                                    + "packet)))) {");
        assertTrue("before the repeat check", holds < at(offer, "final Long last = LAST_OFFER_FROM.get(from);"));
        assertTrue(holds < at(offer, "if (AirBlockList.isBlocked(publicKey))"));
        final String toContact = ChatPinsTest.body(exchange, "static boolean offerToContact(");
        final int waits = at(toContact, "if (AirBlockList.holdsUntilRead(() -> offerToContactLater(groupId, memberKey, "
                                        + "contactKey, invitedMsAgo + (System.currentTimeMillis() - now)))) {");
        assertTrue(waits < at(toContact, "final boolean blocked = AirBlockList.isBlocked(contact);"));
    }

    @Test
    public void block_is_all_or_nothing_and_unblock_of_the_person_says_when_it_did_not_read()
    {
        final String block = ChatPinsTest.body(bare("AirChatPanel.java"), "public void onDossierBlock()");
        final int refused = at(block, "if (!AirBlockList.block(key, System.currentTimeMillis())) "
                                      + "{ toast(R.string.add_friend_failed_not_ready); return; }");
        assertTrue(refused < at(block, "AirRequestStore.remove(key);"));
        assertTrue(refused < at(block, "removeContact(key);"));

        final String screen = bare("AirBlockedActivity.java");
        at(screen, "final AirBlockList.Unblocked done = AirBlockList.unblockByThePerson(publicKey);");
        at(screen, "if (done == AirBlockList.Unblocked.TAKEN_OFF) { toast(R.string.air_blocked_unblocked); } "
                   + "else if (done == AirBlockList.Unblocked.NOT_READ) "
                   + "{ toast(R.string.add_friend_failed_not_ready); }");
        final String card = ChatPinsTest.body(bare("LinkCardActivity.java"),
                                              "public void unblock(final String publicKey)");
        at(card, "if (AirBlockList.unblockByThePerson(publicKey) == AirBlockList.Unblocked.NOT_READ) "
                 + "{ toast(R.string.add_friend_failed_not_ready); return; } AirRepository.requestRefresh();");
    }

    @Test
    public void verify_and_the_timers_of_the_person_say_when_they_did_not_read()
    {
        final String panel = bare("AirChatPanel.java");
        at(panel, "if (!AirContactMarks.setVerified(marked, System.currentTimeMillis())) "
                  + "{ activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready)); }");
        at(panel, "if (!AirContactMarks.setVerified(key, 0L)) "
                  + "{ activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready)); }");
        final String chooser = ChatPinsTest.body(panel, "public void onDossierAutoDelete()");
        at(chooser, "try { held = AutoDeleteFriend.heldOrFail(key); } catch (AutoDeleteBook.NotRead e) "
                    + "{ toast(R.string.add_friend_failed_not_ready); return; }");
        at(chooser, "try { AutoDeleteFriend.change(key, period, false); } catch (AutoDeleteBook.NotRead e) "
                    + "{ activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready)); }");
        at(bare("GroupInfoActivity.java"), "try { AutoDeleteGroup.setOwn(id, period, false); } "
                                           + "catch (AutoDeleteBook.NotRead e) "
                                           + "{ main.post(() -> toast(R.string.add_friend_failed_not_ready)); }");
        final String words = bare("AutoDeleteWords.java");
        final String applyToChats = ChatPinsTest.body(words, "static void applyToChats(final Context context)");
        at(applyToChats, "try { period = AutoDeleteFriend.defaultPeriodOrFail(); } catch (AutoDeleteBook.NotRead e) "
                         + "{ notReady(context); return; }");
        at(applyToChats, "if (apply(ids, period) > 0) { notReady(context); }");
    }

    @Test
    public void the_join_of_the_community_stops_while_the_mark_of_a_leave_does_not_read()
    {
        final String join = bare("CommunityAutoJoin.java");
        at(join, "() -> sessionGoesOn(session) && !KhandaqCommunity.leftOrUnread(store)");
        at(join, "if (!here && !KhandaqCommunity.leftOrUnread(store))");
    }
}
