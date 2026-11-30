package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;

/**
 * KHANDAQ (K-01, inbox #72, 30.11.2026): whether the author of a text of a group gets our delivery receipt (the
 * private packet 0x04, HelperGroup.send_ngch_delivery_receipt). The receipt goes for a row shown as its author's, and
 * a live copy, whose sender toxcore names, is the author's own.
 *
 * <ul>
 * <li>A live text gets it when it is stored (HelperGroup.android_tox_callback_group_message_cb_method_wrapper), and
 * also when the row it would be is one the history brought before it came ({@link #forLiveCopy}). Coming from the
 * author's own peer with the very id and words of that row, it confirms nothing forged. The dedup of the live path
 * returned before the receipt, so any member who relayed a text before it came live took its receipt away; iOS sends
 * it for every live copy. Once in a run here: NGC hands a live text over more than once, and a row that came live had
 * its receipt when it was stored.</li>
 * <li>A text of the history gets it when it is stored now as a row shown as its author's ({@link #forHistoryCopy}). A
 * row named by nobody ("Author not confirmed", NgcHistoryDowngradePolicy.rendersAsClaimedAuthor) gets none: any member
 * can put any words under another member's key and the id of a real text of theirs, and the receipt would give that
 * text two checks on the author's side. Nor does a copy that stored nothing: one kept already, under that key or
 * another, one deleted here, a private message served as history, one past the budget.</li>
 * <li>A copy that proves such a row without coming live, the author's signed copy (NgcSignedHistory) or the author
 * relaying it (HelperGroup.attribute_synced_text_row), gives it the name and nothing else, as on iOS: a signed copy
 * records a verdict there, the dedup a sync confirmation.</li>
 * <li>The author's live copy proves it too, as on the desktop and iOS ({@link #liveCopyNamesRow}, task #53): the row
 * takes the name, and the receipt goes as above.</li>
 * </ul>
 */
final class GroupTextReceipts
{
    /** How many live copies of rows the history brought a run remembers having confirmed; the oldest go first. */
    static final int LIVE_CONFIRMED_LIMIT = 4096;

    /** Group, author and message id of each live copy confirmed in this run, the oldest first. */
    private static final LinkedHashSet<String> LIVE_CONFIRMED = new LinkedHashSet<>();

    private GroupTextReceipts()
    {
    }

    /**
     * Whether a text of the history gets its receipt.
     *
     * @param stored      whether its copy was stored now as a row (HelperGroup.group_message_add_from_sync)
     * @param namesAuthor whether that row is shown as its author's (NgcHistoryDowngradePolicy.rendersAsClaimedAuthor)
     */
    static boolean forHistoryCopy(final boolean stored, final boolean namesAuthor)
    {
        return stored && namesAuthor;
    }

    /**
     * Whether a live copy of a text this phone keeps a row of already (the dedup of the live path found it) gets the
     * receipt. A yes is counted: the next live copy of that text in this run gets none.
     *
     * @param kept            the row kept already
     * @param groupIdentifier the group's id
     * @param senderKey       the member toxcore names as the sender of the live copy
     * @param messageIdTox    the id the live copy carries, as a row keeps it
     */
    static boolean forLiveCopy(final GroupMessage kept, final String groupIdentifier, final String senderKey,
                               final String messageIdTox)
    {
        // A row that came live had its receipt when it was stored, and one of ours is no member's text.
        if ((kept == null) || (kept.direction != 0) || !kept.was_synced)
        {
            return false;
        }
        if ((groupIdentifier == null) || (senderKey == null) || (messageIdTox == null) || (messageIdTox.length() < 4))
        {
            return false;
        }
        final String key = groupIdentifier.toLowerCase(Locale.ROOT) + ":" + senderKey.toUpperCase(Locale.ROOT) + ":"
                           + messageIdTox.toLowerCase(Locale.ROOT);
        synchronized (LIVE_CONFIRMED)
        {
            if (!LIVE_CONFIRMED.add(key))
            {
                return false;
            }
            if (LIVE_CONFIRMED.size() > LIVE_CONFIRMED_LIMIT)
            {
                final Iterator<String> oldest = LIVE_CONFIRMED.iterator();
                oldest.next();
                oldest.remove();
            }
        }
        return true;
    }

    /**
     * KHANDAQ (K-01, inbox #72, 30.11.2026, task #53): whether a live copy of a group's text proves a row the history
     * brought without its author's name ("Author not confirmed", TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED), so that the
     * row takes the name (HelperGroup.attribute_synced_text_row), as the desktop names it (Core::groupSyncedTextProved)
     * and iOS (proveRelayedGroupTextInChat). toxcore names the sender of a live copy, so a live copy under the row's
     * key, with the row's id and its very words, is the author's own: the proof the author relaying the row or a
     * signature over it gives. Not its time: a row a member relayed carries the time that member received it. Only a
     * member's text kept unnamed takes it: never one of ours, a file, or a row already named. As on iOS, a key that was
     * ours names nobody, and it is asked first: the history keeps a text under one of our earlier keys as nobody's when
     * the ledger of what we sent does not cover it (inbox #74), and a peer that has that key now is no other member.
     * Nor does an id of 0, which is no message's own.
     *
     * @param row          the row the dedup of the live path found
     * @param senderKey    the member toxcore names as the sender of the live copy
     * @param messageIdTox the id the live copy carries
     * @param text         the words of the live copy
     * @param senderIsOurs whether the sender's key is one we have had in the group, now or before
     *                     (OwnGroupKeys.isOwnKey)
     */
    static boolean liveCopyNamesRow(final GroupMessage row, final String senderKey, final String messageIdTox,
                                    final String text, final boolean senderIsOurs)
    {
        if (senderIsOurs)
        {
            return false;
        }
        if ((row == null) || (senderKey == null) || !hasMessageId(messageIdTox) || (text == null))
        {
            return false;
        }
        if ((row.direction != 0) || (row.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
            || (row.TRIFA_SYNC_TYPE != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value))
        {
            return false;
        }
        return senderKey.equalsIgnoreCase(row.tox_group_peer_pubkey) && messageIdTox.equalsIgnoreCase(
                row.message_id_tox) && text.equals(row.text);
    }

    /**
     * Whether a message id, as a row keeps it (HelperGeneric.fourbytes_of_long_to_hex), is one: none, or 0
     * ("00000000"), names no message of its own.
     */
    static boolean hasMessageId(final String messageIdTox)
    {
        if (messageIdTox == null)
        {
            return false;
        }
        for (int i = 0; i < messageIdTox.length(); i++)
        {
            if (messageIdTox.charAt(i) != '0')
            {
                return true;
            }
        }
        return false;
    }

    /** A run that confirmed no live copy yet, for the tests. */
    static void resetForTest()
    {
        synchronized (LIVE_CONFIRMED)
        {
            LIVE_CONFIRMED.clear();
        }
    }
}
