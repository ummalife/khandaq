package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * KHANDAQ (external audit #2, finding 1, step 3) — history-sync text, signed by its author.
 *
 * WHO CAN SIGN, and why that shapes everything here: the signature covers
 * `"KQ-HISTSYNC-1" || group_id || author_pub || msg_id || ts || sha256(text)` and must be made with
 * the AUTHOR's history-signing key. A peer relaying someone else's message cannot produce it — that
 * is precisely the property being bought, since today's relayed history carries an author field
 * nobody signed. So a client can only sign the rows it wrote itself, and only those become
 * verifiable. Rows written by others keep travelling exactly as they do today until their authors
 * are also running a signing build.
 *
 * WHY BOTH PACKETS GO OUT during the transition: version 0x02 is dropped by every shipped parser.
 * Sending only the signed form would make our history vanish for every client in the field, which
 * is a far worse failure than the one being fixed. So the unsigned 0x01 packet is sent exactly as
 * before and the signed one is sent in addition; upgraded receivers recognise both and deduplicate
 * on message id, everyone else never sees the second packet. The extra packet is the cost of not
 * breaking history for old clients, and it can be dropped once the transition ends (§8).
 *
 * The timestamp is written FULL WIDTH here. The unsigned format transmits only the low four bytes
 * of it — a latent 2038-class truncation — and the signature covers all eight, so a client that
 * signed the truncated value would produce signatures nobody could reproduce.
 */
final class NgcSignedHistory
{
    private static final String TAG = "trifa.SignedHist";

    private NgcSignedHistory()
    {
    }

    /**
     * Builds the signed history packet for one of OUR OWN messages.
     *
     * @return the packet, or null when the row is not ours to sign, when any field is the wrong
     *         size, or when signing fails. Never a partial packet — a malformed signed packet is
     *         worse than none, because a receiver would count it as a failed verification rather
     *         than as an old client.
     */
    static byte[] buildSignedText(final String groupIdentifier, final GroupMessage m,
                                  final String selfToxPubHex)
    {
        try
        {
            if (groupIdentifier == null || m == null || m.text == null)
            {
                return null;
            }
            // Only our own rows. direction==1 is what the rest of the file uses for "we wrote it",
            // and it is the only claim we can actually back with a signature.
            if (m.direction != 1)
            {
                return null;
            }

            final byte[] groupId = NgcHskStore.fromHex(groupIdentifier);
            final byte[] authorPub = NgcHskStore.fromHex(m.tox_group_peer_pubkey);
            if (groupId == null || groupId.length != NgcHistSig.GROUP_ID_SIZE
                || authorPub == null || authorPub.length != NgcHistSig.PUBKEY_SIZE)
            {
                return null;
            }

            final byte[] msgId = msgIdBytes(m.message_id_tox);
            final byte[] textUtf8 = m.text.getBytes(StandardCharsets.UTF_8);
            if (textUtf8.length > NgcHistSigParser.MAX_TEXT_BYTES)
            {
                return null;
            }

            // Seconds, matching what the unsigned packet carries, but all eight bytes of it.
            final long ts = m.sent_timestamp / 1000L;

            final byte[] preimage = NgcHistSig.histSyncPreimage(groupId, authorPub, msgId, ts, textUtf8);
            if (preimage == null)
            {
                return null;
            }

            final NgcHskStore.Hsk hsk = NgcHskStore.ensureKeypair(selfToxPubHex, groupIdentifier);
            if (hsk == null)
            {
                return null;
            }
            final byte[] sig = new byte[NgcHistSigParser.SIGNATURE_SIZE];
            if (MainActivity.khandaq_ed25519_sign(preimage, preimage.length, hsk.sec, sig) != 0)
            {
                return null;
            }

            return NgcHistSigParser.buildSignedText(msgId, authorPub, ts,
                                                    peerNameField(m),
                                                    textUtf8, sig);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "buildSignedText:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 3): the signed copy of ANOTHER member's text,
     * made of the signature its author sent with it (02 51) and this device kept, as it verified over the row's words
     * (GroupLiveSignature): the author's key, the message id, the kept time and signature, and the name and words the
     * unsigned copy of the row carries. A member cannot sign another's row; it can carry the author's signature.
     *
     * @return the packet, or null when the row keeps no signature: ours (buildSignedText signs those), a private one,
     *         or a member's text that came without one or was edited since.
     */
    static byte[] buildKeptSignedText(final GroupMessage m)
    {
        try
        {
            if (m == null || m.direction != 0 || m.private_message != 0 || m.text == null || m.author_sig == null)
            {
                return null;
            }
            final byte[] authorPub = NgcHskStore.fromHex(m.tox_group_peer_pubkey);
            final byte[] sig = NgcHskStore.fromHex(m.author_sig);
            if (authorPub == null || authorPub.length != NgcHistSig.PUBKEY_SIZE
                || sig == null || sig.length != NgcHistSigParser.SIGNATURE_SIZE)
            {
                return null;
            }
            final byte[] textUtf8 = m.text.getBytes(StandardCharsets.UTF_8);
            if (textUtf8.length > NgcHistSigParser.MAX_TEXT_BYTES)
            {
                return null;
            }
            return NgcHistSigParser.buildSignedText(msgIdBytes(m.message_id_tox), authorPub, m.author_sig_ts,
                                                    peerNameField(m), textUtf8, sig);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "buildKeptSignedText:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 36): whether the row has a signed copy for {@link #sendSignedTextTo} to send, as
     * the long catch-up sends no text without one: ours, which it signs as it sends it, or a member's whose author's
     * signature this device kept. Nothing is signed here.
     */
    static boolean hasSignedCopy(final GroupMessage m)
    {
        if (m == null || m.text == null || m.private_message != 0)
        {
            return false;
        }
        if (m.direction != 1)
        {
            return buildKeptSignedText(m) != null;
        }
        final byte[] authorPub = NgcHskStore.fromHex(m.tox_group_peer_pubkey);
        return authorPub != null && authorPub.length == NgcHistSig.PUBKEY_SIZE
               && m.text.getBytes(StandardCharsets.UTF_8).length <= NgcHistSigParser.MAX_TEXT_BYTES;
    }

    /** Four bytes, zero-filled when the id is missing or malformed — the same fallback 0x01 uses. */
    private static byte[] msgIdBytes(final String messageIdToxHex)
    {
        final byte[] out = new byte[NgcHistSig.MSG_ID_SIZE];
        try
        {
            final byte[] raw = HelperGeneric.hex_to_bytes(messageIdToxHex);
            if (raw != null)
            {
                System.arraycopy(raw, 0, out, 0, Math.min(raw.length, out.length));
            }
        }
        catch (Exception ignored)
        {
        }
        return out;
    }

    /**
     * Exactly 25 bytes: the name null-padded, as the wire format fixes it. KHANDAQ (docs/NAMES.md §5.2, §9): the
     * name the unsigned history goes out under (HelperGroup.history_sync_author_name: never a label of the key), cut
     * on a code point boundary.
     */
    private static byte[] peerNameField(final GroupMessage m)
    {
        final byte[] out = new byte[NgcHistSigParser.PEERNAME_SIZE];
        try
        {
            final byte[] raw = HelperGroup.history_sync_name_field(HelperGroup.history_sync_author_name(m));
            System.arraycopy(raw, 0, out, 0, Math.min(raw.length, out.length));
        }
        catch (Exception ignored)
        {
        }
        return out;
    }

    /** {@link #sendSignedTextTo}: the signed copy was handed to toxcore. */
    static final int SIGNED_COPY_SENT = 1;
    /** {@link #sendSignedTextTo}: the row has no signed copy: ours that cannot be signed, or theirs with none kept. */
    static final int SIGNED_COPY_NONE = 0;
    /** {@link #sendSignedTextTo}: the signed copy was built, and toxcore did not take it. */
    static final int SIGNED_COPY_NOT_SENT = -1;

    /**
     * Sends the signed copy of a text to one peer, right before the unsigned packet the caller sends: of one of our
     * messages, signed now, or of another member's whose signature this device kept (buildKeptSignedText).
     *
     * @return {@link #SIGNED_COPY_SENT}, {@link #SIGNED_COPY_NONE} when there is no signed copy to send,
     *         or {@link #SIGNED_COPY_NOT_SENT} when there is one and it did not go. KHANDAQ (0.2.56): the
     *         history serve tells the last two apart (NgcHistoryServeLedger).
     */
    static int sendSignedTextTo(final String groupIdentifier, final String peerPubkey,
                                final GroupMessage m)
    {
        try
        {
            final byte[] packet;
            if (m != null && m.direction == 1)
            {
                final String selfToxPub = NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid());
                if (selfToxPub == null)
                {
                    return SIGNED_COPY_NONE;
                }
                packet = buildSignedText(groupIdentifier, m, selfToxPub);
            }
            else
            {
                packet = buildKeptSignedText(m);
            }
            if (packet == null)
            {
                return SIGNED_COPY_NONE;
            }

            final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupIdentifier);
            final long peerNum = HelperGroup.get_group_peernum_from_peer_pubkey(groupIdentifier, peerPubkey);
            if (groupNum < 0 || peerNum < 0)
            {
                return SIGNED_COPY_NOT_SENT;
            }

            final int res = MainActivity.tox_group_send_custom_private_packet(
                    groupNum, peerNum, 1, packet, packet.length);
            HelperGeneric.logI(TAG, "sendSignedTextTo:res=" + res + " bytes=" + packet.length);
            return HelperGroup.is_ngc_custom_packet_send_ok(res) ? SIGNED_COPY_SENT : SIGNED_COPY_NOT_SENT;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sendSignedTextTo:EE:" + e.getMessage());
            return SIGNED_COPY_NOT_SENT;
        }
    }

    // ---------------------------------------------------------------- receiving

    /** g_opts row: kqhistver_<group>|<msgid>|<author> -> "1" once the signature has checked out. */
    static final String G_OPTS_VERIFIED_PREFIX = "kqhistver_";

    /**
     * What the verdict stores: the exact content the signature attested to.
     *
     * The row KEY can only be (group, msg_id, author) — that is all a rendered row can look itself
     * up by. But msg_id is four attacker-chosen bytes, so a key alone would let a verdict earned by
     * one message vouch for a different one: relay a genuine signed record, then relay an unsigned
     * row carrying the same msg_id and author but any text at all, and the second row would render
     * as verified. Storing the text hash the signature actually covered, and re-checking it against
     * the row being rendered ({@link #verdictCoversText}), is what makes the verdict a statement
     * about THIS message rather than about a pair of identifiers. The signed seconds are stored with
     * it, and not compared.
     */
    static String verdictValue(final long timestampSeconds, final byte[] textUtf8)
    {
        final byte[] hash = NgcHistSig.sha256Public(textUtf8);
        if (hash == null)
        {
            return null;
        }
        return timestampSeconds + ":" + NgcHskStore.toHex(hash);
    }

    /**
     * KHANDAQ (inbox #65, 29.11.2026; iOS #367): whether a stored verdict covers this exact text, by the hash after
     * its colon; the time before it is not compared. A row another member relays carries the time that member
     * received the text (the history sync serves the member's own row; an NGC message carries no time of its own),
     * the signature the time the author sent it. The exact match on "seconds:hash" left such a row unproved whenever
     * the two differed, which they mostly do: the K-01 gate took a copy relayed after the author's signed one for a
     * downgrade, and a row the signed copy named kept the "sender not verified" marker. The time never made a verdict
     * worth anything: the author's own copy gives it to every member. What is stored stays {@link #verdictValue}'s,
     * so a verdict of an older build reads the same; a value without a colon proves nothing.
     */
    static boolean verdictCoversText(final String stored, final byte[] textUtf8)
    {
        if (stored == null)
        {
            return false;
        }
        final int colon = stored.indexOf(':');
        if (colon < 0)
        {
            return false;
        }
        final byte[] hash = NgcHistSig.sha256Public(textUtf8);
        return (hash != null) && stored.substring(colon + 1).equals(NgcHskStore.toHex(hash));
    }

    /**
     * Whether a signature verdict already exists that covers exactly THIS unsigned row: its group,
     * message id and author, and the hash of its exact text ({@link #verdictCoversText}). Not its
     * time, {@code timestampSeconds}: a member relaying the row gives the time it received it.
     *
     * <p>Same question {@link #isAuthorVerified} answers, asked from the receive path instead of from
     * the renderer, i.e. before a GroupMessage exists. {@link NgcHistoryDowngradePolicy} needs it to
     * tell a downgrade attempt from a legitimately signed message whose signed twin has already
     * arrived.
     *
     * <p>It takes the raw UTF-8 bytes off the wire rather than a decoded String on purpose. A byte
     * sequence that does not round-trip through String would hash differently after re-encoding, and
     * the row would be refused as a forgery when it is nothing of the kind.
     */
    static boolean isVerdictPresent(final String groupIdentifier, final String authorPubHex,
                                    final String messageIdToxHex, final long timestampSeconds,
                                    final byte[] textUtf8)
    {
        try
        {
            final byte[] authorPub = NgcHskStore.fromHex(authorPubHex);
            if (authorPub == null || authorPub.length != NgcHistSig.PUBKEY_SIZE)
            {
                return false;
            }
            final String row = verifiedRowKey(groupIdentifier, msgIdBytes(messageIdToxHex), authorPub);
            if (row == null)
            {
                return false;
            }
            return verdictCoversText(HelperGeneric.get_g_opts(row), textUtf8);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    static String verifiedRowKey(final String groupIdentifier, final byte[] msgId, final byte[] authorPub)
    {
        if (groupIdentifier == null || msgId == null || authorPub == null)
        {
            return null;
        }
        return G_OPTS_VERIFIED_PREFIX + groupIdentifier.toLowerCase(java.util.Locale.ROOT)
               + "|" + NgcHskStore.toHex(msgId) + "|" + NgcHskStore.toHex(authorPub);
    }

    /**
     * Handles an incoming signed history record.
     *
     * It deliberately does NOT insert anything. During the transition the unsigned packet travels
     * beside this one and does the inserting exactly as before, so this path has one job: decide
     * whether the authorship claim on that row is backed by a signature, and record the verdict.
     * Keeping it out of the insert path means the change cannot alter which messages appear, only
     * how confidently they are attributed.
     *
     * A bad signature is dropped without a verdict. It cannot be an old client — old clients never
     * send version 0x02 — so it is either corruption or an attempt, and in both cases the honest
     * outcome is the row staying marked unverified rather than being marked bad.
     */
    static void handleIncomingSignedText(final long groupNum, final long peerId,
                                         final byte[] data, final int length)
    {
        try
        {
            final NgcHistSigParser.SignedText st = NgcHistSigParser.parseSignedText(data, length);
            if (st == null)
            {
                return;
            }

            final String groupIdentifier = HelperGroup.tox_group_by_groupnum__wrapper(groupNum);
            if (groupIdentifier == null)
            {
                return;
            }
            // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): as its unsigned copy, only in a public
            // group or from the server of our open session (rule 27). KHANDAQ (docs/NETWORK.md rule 74): or in a
            // private group from a member its long catch-up asked, while that is open.
            final String syncer = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNum, peerId);
            if (!NgcHistoryPrivacy.takesRecent(groupNum, NewMemberHistoryClient.accept(groupIdentifier, syncer,
                                                                                        st.timestamp)
                                                         == NewMemberHistory.ACCEPT_SESSION)
                && !(NgcHistoryPrivacy.isPrivate(groupNum)
                     && NgcHistoryCatchUpClient.takesPrivate(groupIdentifier, syncer, st.timestamp)))
            {
                return;
            }
            final byte[] groupId = NgcHskStore.fromHex(groupIdentifier);
            if (groupId == null || groupId.length != NgcHistSig.GROUP_ID_SIZE)
            {
                return;
            }

            // The author is a claim in the packet — that is the defect being fixed — so it is only
            // worth anything once the signature over it checks out against the key we learned for
            // that author from a LIVE announcement.
            final String authorHex = NgcHskStore.toHex(st.authorPub);
            final String dirRow = NgcHskDirectory.rowKey(groupIdentifier, authorHex);
            if (dirRow == null)
            {
                return;
            }
            final NgcHskDirectory.Record known = NgcHskDirectory.decode(HelperGeneric.get_g_opts(dirRow));
            if (known == null || known.hskPub == null)
            {
                // We have never heard this author announce a key, so there is nothing to check the
                // signature against. Not a failure — just an author we cannot vouch for yet.
                return;
            }

            final byte[] preimage = NgcHistSig.histSyncPreimage(groupId, st.authorPub, st.msgId,
                                                                st.timestamp, st.textUtf8);
            if (preimage == null)
            {
                return;
            }
            if (MainActivity.khandaq_ed25519_verify(preimage, preimage.length,
                                                    st.signature, known.hskPub) != 0)
            {
                HelperGeneric.logI(TAG, "handleIncomingSignedText:BAD SIGNATURE gn=" + groupNum
                        + " pid=" + peerId);
                return;
            }

            final String row = verifiedRowKey(groupIdentifier, st.msgId, st.authorPub);
            final String value = verdictValue(st.timestamp, st.textUtf8);
            if (row != null && value != null)
            {
                // KHANDAQ (inbox #65, 29.11.2026; iOS #342): a text another member relayed before its author
                // came is kept without the author's name (the K-01 gate in HelperGroup); this copy proves it.
                // Whatever happens to the verdict below: a row taking its name grows nothing, so neither the
                // verdict budget nor a verdict recorded before the row came stands in its way. A read, and a
                // write only when there is such a row.
                attributeRowsOf(groupIdentifier, st);

                final String existing = HelperGeneric.get_g_opts(row);
                if (value.equals(existing))
                {
                    // Already recorded, byte for byte. Every history sync re-serves the same rows, so
                    // in a busy group this is the common case: no write, no budget, no UI rebind.
                    return;
                }

                // A verified signature is not a licence to write an unbounded number of permanent
                // rows. The signature proves authorship; it says nothing about how MANY records the
                // author may assert. A member who has announced a key can sign any number of
                // synthetic records with their own key — every one of them verifies — and each
                // distinct message id (four attacker-chosen bytes) would otherwise become another
                // permanent g_opts row. The unsigned packet that inserts the message is bounded
                // (NgcHistorySyncBudget); this path was not, so it is bounded here against the same
                // per-group state. Only a genuinely NEW row is charged: overwriting a key that
                // already exists cannot grow the database, and charging it would let honest re-syncs
                // spend a budget that exists for storage growth alone.
                if (existing == null
                    && !NgcHistorySyncBudget.claimVerdict(NgcHistorySyncBudget.stateFor(groupIdentifier)))
                {
                    HelperGeneric.logI(TAG, "handleIncomingSignedText:verdict budget exhausted gn="
                            + groupNum);
                    return;
                }
                HelperGeneric.set_g_opts(row, value);
                HelperGeneric.logI(TAG, "handleIncomingSignedText:verified gn=" + groupNum);
                // The row this proves was inserted and drawn milliseconds ago by the unsigned copy,
                // still carrying the unverified marker. Rebind so the marker actually goes away.
                HelperGroup.schedule_group_verified_refresh(groupIdentifier);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handleIncomingSignedText:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #65, 29.11.2026; iOS #342): the rows of this signed text that the history brought without its
     * author's name take it (HelperGroup.attribute_synced_text_rows). Asked only once the signature checked out.
     */
    private static void attributeRowsOf(final String groupIdentifier, final NgcHistSigParser.SignedText st)
    {
        HelperGroup.attribute_synced_text_rows(groupIdentifier, NgcHskStore.toHex(st.authorPub),
                                               NgcHskStore.toHex(st.msgId),
                                               new String(st.textUtf8, StandardCharsets.UTF_8));
    }

    /**
     * @return true when a signature has proved THIS row — its author, its message id and its exact
     *         text, whatever time the row carries (verdictCoversText). A missing row simply means "not
     *         proved", which is every message today.
     *
     * The stored verdict is re-checked against the message being rendered rather than merely found:
     * looking a row up by (group, msg_id, author) and trusting whatever is there would let a verdict
     * earned by one message vouch for another that shares those four attacker-chosen id bytes.
     */
    static boolean isAuthorVerified(final GroupMessage m)
    {
        try
        {
            if (m == null || m.group_identifier == null || m.tox_group_peer_pubkey == null
                || m.text == null)
            {
                return false;
            }
            final byte[] authorPub = NgcHskStore.fromHex(m.tox_group_peer_pubkey);
            if (authorPub == null || authorPub.length != NgcHistSig.PUBKEY_SIZE)
            {
                return false;
            }
            final String row = verifiedRowKey(m.group_identifier, msgIdBytes(m.message_id_tox), authorPub);
            if (row == null)
            {
                return false;
            }
            // Not the row's time: one a member relayed carries the time the member received it.
            return verdictCoversText(HelperGeneric.get_g_opts(row), m.text.getBytes(StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** True when two byte arrays are equal — kept local so callers need no extra import. */
    static boolean sameBytes(final byte[] a, final byte[] b)
    {
        return Arrays.equals(a, b);
    }
}
