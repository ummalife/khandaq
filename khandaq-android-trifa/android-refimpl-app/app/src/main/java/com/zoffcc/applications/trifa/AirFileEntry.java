package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.widget.ImageViewCompat;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import me.jagar.chatvoiceplayerlibrary.PlayerVisualizerSeekbar;

import org.khandaq.messenger.R;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;

/**
 * KHANDAQ (redesign, stage 3b; #102, 01.12.2026): a file, a photo, a video or a voice note as a bubble of the
 * conversation (design/DESIGN.md, "Bubbles: the conversation on every client"), the same row as a text: in a group the
 * author over the first bubble of a run, the glyph on its plate, the name and the size, the 6dp bar while it moves, one
 * line of state in words and the actions in words under it. A photo or a video fills the bubble from edge to edge, in a
 * box of its own shape before its picture is there, the caption under it; a voice note is its player. The time and the
 * mark of ours are the bubble's meta: over a picture with nothing under it, on the last line of a caption, else at the
 * end edge, level with the bottom of the file or the player (AirEntryMetaLayout).
 *
 * The row holders and the transfer helpers keep their work: the state is read from the message and its
 * transfer as they are, and every action calls what the old buttons called. This class only draws, after
 * them: {@link #bindDirect} and {@link #bindGroup} once the adapter has bound a row, and the state again on
 * every progress tick ({@link #applyDirectState}, {@link #applyGroupState}).
 */
final class AirFileEntry
{
    enum State
    {
        /** KHANDAQ (0.2.56): ours, its copy for sending still being written (OutgoingFilePreparation). */
        PREPARING,
        WAITING,
        MOVING,
        PAUSED,
        FAILED,
        DONE
    }

    /** Accept and Decline of a file of theirs that waits for us: the waiting holder's own work. */
    interface AcceptActions
    {
        void accept();

        void decline(View anchor);
    }

    /**
     * "Save to the phone" and Share of a finished file of theirs: the holder's own work. Share needs no Save first
     * (KHANDAQ, MED-06, 16.12.2026): it hands over the file itself ({@link #shareSource}), as iOS does from its
     * preview.
     */
    interface CopyActions
    {
        void save(View anchor);

        boolean canShare();

        void share(View anchor);
    }

    private static final int BAR_MAX = 1000;
    /** How far a pressed disc of a voice note goes from the accent towards on-accent. */
    private static final float VOICE_PRESSED_BLEND = 0.18f;
    /** The alpha of the part of a voice note's wave not heard yet: the accent at about a third (0.34). */
    private static final int VOICE_REST_ALPHA = 87;
    /** The longest extension a file's entry shows as its kind ("XLSX", "TGZ"). */
    private static final int KIND_LABEL_MAX = 5;
    /** From this text size on, the actions stand one under the other so that each keeps its words. */
    private static final float STACKED_ACTIONS_FONT_SCALE = 1.3f;

    private static final int[] LEGACY = {R.id.ft_buttons_container, R.id.ft_progressbar,
                                         R.id.ft_export_button_container, R.id.m_status, R.id.img_avatar,
                                         R.id.img_corner, R.id.m_text, R.id.layout_peer_name_container,
                                         R.id.ft_transfer_overlay, R.id.ft_media_info_bar, R.id.ft_file_error,
                                         R.id.ft_file_cancel, R.id.ft_file_retry};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The shape of a picture by its path, read once from its header: its width and its height as shown. */
    private static final LruCache<String, int[]> ASPECTS = new LruCache<>(256);
    private static final Set<String> READING = ConcurrentHashMap.newKeySet();
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(work -> {
        final Thread thread = new Thread(work, "air-file-aspect");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private AirFileEntry()
    {
    }

    static boolean isEntry(@Nullable final View itemRoot)
    {
        return itemRoot != null && itemRoot.findViewById(R.id.air_file_body) != null;
    }

    static void setAcceptActions(@Nullable final View itemRoot, @Nullable final AcceptActions actions)
    {
        if (itemRoot != null)
        {
            itemRoot.setTag(R.id.air_file_accept_actions, actions);
        }
    }

    static void setCopyActions(@Nullable final View itemRoot, @Nullable final CopyActions actions)
    {
        if (itemRoot != null)
        {
            itemRoot.setTag(R.id.air_file_copy_actions, actions);
        }
    }

    /**
     * Whether Share stands under a finished file of theirs: whenever the row knows the file, the copy Save made
     * ({@code exported}) or the one in the app's store ({@code stored}).
     */
    static boolean canShare(@Nullable final String exported, @Nullable final String stored)
    {
        return !TextUtils.isEmpty(exported) || !TextUtils.isEmpty(stored);
    }

    /**
     * KHANDAQ (MED-06, 16.12.2026, seen by hand): what Share of a finished file of theirs hands over, as iOS shares a
     * file from its preview and the viewers here from their More button: the copy Save made in the app's export
     * folder when the row knows one ({@code exported}), otherwise the file in the app's store ({@code stored}), which
     * ChatFileShare decrypts into a copy of its own under tmpdir/share, named as the file came ({@code name}). Share
     * was offered only after a Save into the export folder, and Save keeps its copy in Downloads now, whose place no
     * row keeps: no file of a person showed Share, and a group's file never did.
     */
    static ChatFileShare.Source shareSource(@Nullable final String exported, @Nullable final String stored,
                                            @Nullable final String name)
    {
        return new ChatFileShare.Source(TextUtils.isEmpty(exported) ? stored : exported, false, name, null);
    }

    /** Share of the entry: {@code source} to the system's share sheet, from the activity the entry is in. */
    static void share(final View anchor, final ChatFileShare.Source source)
    {
        final Activity activity = AirSheet.activityOf(anchor.getContext());
        if (activity != null)
        {
            ChatFileShare.start(activity, source, ChatFileShare.Action.SHARE, null, null);
        }
    }

    /** A copy outside the app is not encrypted: it is said before the copy is made. */
    static void askExport(final View anchor, final Runnable export)
    {
        final Context context = anchor.getContext();
        // KHANDAQ (19.12.2026): the phone's storage is asked for here, once the person said Save (Android 8 and 9).
        AirQuestion.ask(context, context.getString(R.string.air_file_export_title),
                        context.getString(R.string.air_file_export_message),
                        context.getString(R.string.air_file_export_action), false,
                        () -> StoragePermission.whenSaving(context, export));
    }

    // ---- a conversation with one person ----

    /**
     * After the row holder and the caption: the frame of the entry, then its state. KHANDAQ (15.12.2026, inbox #171):
     * {@code lines}, those of the chat's files (null for none): the line over a forwarded file and its words.
     */
    static void bindDirect(@Nullable final View itemRoot, @Nullable final Message m,
                           @Nullable final ForwardLineUi.Index lines)
    {
        if (!isEntry(itemRoot) || m == null)
        {
            return;
        }
        final Context context = itemRoot.getContext();
        final boolean outgoing = m.direction == 1;
        // The side and the tint say whose it is, so no name is drawn with one person; TalkBack says it first.
        String full = "";
        if (!FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            full = outgoing ? context.getString(R.string.air_you) : personName(m);
        }
        final Views views = new Views(itemRoot);
        ForwardLineUi.bindFile(itemRoot, m, (lines == null) ? null : lines.lineOf(m.id), AirTranscript.fillOf(m));
        look(views, m.id, AirTranscript.ours(m), AirTranscript.fillOf(m));
        frame(views, AirTranscript.timeText(context, m, outgoing), full, null, 0, AirTranscript.fillOf(m));
        final MessageReplyHelper.ReplyMeta reply = HelperFileReply.replyOf(m.reply_header);
        HelperReply.markDeletedTarget(reply, m);
        bindQuote(itemRoot, reply, AirTranscript.fillOf(m), false, HelperReply::scrollToReplyTargetInDirectChat);
        applyDirectState(context, itemRoot, m, outgoing);
    }

    /** The state in words, read from the message and its transfer; also on every progress tick. */
    static void applyDirectState(@Nullable final Context context, @Nullable final View itemRoot,
                                 @Nullable final Message m, final boolean outgoing)
    {
        if (context == null || !isEntry(itemRoot) || m == null)
        {
            return;
        }
        final Entry e = new Entry();
        e.outgoing = outgoing;
        e.fill = AirTranscript.fillOf(m);
        e.voice = HelperFiletransfer.isAudioMessage(context, m);
        e.voiceNote = HelperFiletransfer.isVoiceMessage(m);
        // KHANDAQ (MED-29): a name that gives no type is drawn by its first bytes once whole (PictureHead).
        final String mime = PictureHead.drawnType(context, m);
        e.video = mime != null && mime.startsWith("video/");
        e.picture = e.video || (mime != null && mime.startsWith("image/"));
        e.name = directName(context, m, e.voice && !e.voiceNote);
        e.searchName = HelperFiletransfer.outgoingFileName(m);
        e.fileName = directFileName(m);
        e.path = m.filename_fullpath;
        // KHANDAQ (ANR, 16.12.2026): whole or not, its stored size and its transfer: the facts read off the main
        // thread (FileRowFacts), as below in storedSize and transferOf.
        e.state = directState(m, outgoing, FileRowFacts.of(m).complete);
        // KHANDAQ (0.2.56): from Send on, while the copy is made; the row's flag also outlives the copy's process.
        final OutgoingFilePreparation.Job copy = outgoing ? OutgoingFilePreparation.ACTIVE.get(m.id) : null;
        if (outgoing && ((copy != null) || m.ft_outgoing_preparing))
        {
            e.state = State.PREPARING;
        }
        e.total = ChatFileBubbleHelper.resolveMessageFileSize(m);
        if (e.total <= 0)
        {
            // A finished file lives in the encrypted store, where java.io.File cannot see it; its row
            // in the file table still holds the size.
            e.total = storedSize(m);
        }
        final Filetransfer ft = transferOf(m);
        final boolean online = HelperFiletransfer.is_dm_sender_online(m.tox_friendpubkey);
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): what a file of theirs says before a tap does not
        // tell that somebody approximate is away; asked for again, it waits for the connection and says so.
        final boolean shownOnline = AirPresence.offeredAsOnline(online,
                                                                AirRepository.contactApproximate(m.tox_friendpubkey));
        // KHANDAQ (0.2.57, SPEC-network 1.6, 1.7): a file under way while its connection is gone keeps its
        // progress and says it waits for the connection, never that it failed, and goes on by itself; a file of
        // theirs that its sender did not offer again once back reads as stopped, with its Retry.
        final FileResume.Wait wait = (e.state == State.PREPARING) ? FileResume.Wait.NONE
                                     : HelperFiletransfer.direct_file_wait(m, ft, outgoing, online);
        if (wait == FileResume.Wait.STOPPED)
        {
            e.state = State.FAILED;
        }
        if ((e.state == State.MOVING) || (e.state == State.PAUSED) || (wait == FileResume.Wait.CONNECTION))
        {
            if (ft != null)
            {
                if (ft.filesize > 0)
                {
                    e.total = ft.filesize;
                }
                e.done = Math.max(0L, Math.min(ft.current_position, e.total));
            }
        }

        // KHANDAQ (task 26): a circle by its tag, its name and its size (docs/VIDEO-MESSAGES.md section 3).
        e.rowId = m.id;
        e.storageFramework = m.storage_frame_work;
        if (VideoMessages.readTag(m.ft_id_anchor_hex) != null)
        {
            final VideoMessages.Shown shown = VideoMessages.kindOf(
                    CircleRows.directName(m), (e.total > 0) ? e.total : CircleRows.directSize(m), m.ft_id_anchor_hex);
            e.circle = shown.isCircle() ? shown : null;
        }
        final ChatTransferProgressHelper.Callbacks calls = ChatTransferProgressHelper.directCallbacks(context, itemRoot,
                                                                                                     m, outgoing);
        if (wait == FileResume.Wait.CONNECTION)
        {
            e.note = context.getString(R.string.air_file_waits_connection);
            e.bar = e.total > 0;
            e.cancel = view -> calls.onCancel();
        }
        else switch (e.state)
        {
            case PREPARING:
                // The bar is the copy's: the bytes copied of the file's size.
                e.note = context.getString(R.string.air_file_preparing);
                if (copy != null)
                {
                    e.done = Math.max(0L, Math.min(copy.copiedBytes(), e.total));
                }
                e.bar = e.total > 0;
                e.cancel = view -> calls.onCancel();
                break;
            case WAITING:
                if (outgoing)
                {
                    final String name = personInSentence(m);
                    e.note = context.getString(online ? R.string.air_file_waits_accept_format
                                                      : R.string.air_file_waits_online_format, name);
                    e.cancel = view -> calls.onCancel();
                }
                else
                {
                    final Object tag = itemRoot.getTag(R.id.air_file_accept_actions);
                    final AcceptActions actions = tag instanceof AcceptActions ? (AcceptActions) tag : null;
                    e.accept = view -> {
                        if (actions != null)
                        {
                            actions.accept();
                        }
                        else
                        {
                            calls.onRetry();
                        }
                    };
                    e.decline = view -> {
                        if (actions != null)
                        {
                            actions.decline(view);
                        }
                        else
                        {
                            // A file declined can be asked for again (docs/LARGE-FILES.md 10): Decline asks
                            // nothing, as on iOS, on the desktop and for a file of a group.
                            calls.onCancel();
                        }
                    };
                }
                break;
            case MOVING:
                if (!outgoing && !shownOnline)
                {
                    e.note = context.getString(R.string.file_transfer_sender_offline);
                }
                else
                {
                    sayLeft(context, e, directRateKey(m));
                }
                e.cancel = view -> calls.onCancel();
                break;
            case PAUSED:
                e.note = context.getString(R.string.air_file_paused);
                e.bar = e.total > 0;
                e.cancel = view -> calls.onCancel();
                break;
            case FAILED:
                if (!outgoing && m.ft_cancelled_there)
                {
                    // KHANDAQ (inbox #36): its sender cancelled it. Nothing went wrong here and nothing here
                    // brings it back, so no alarm and no Retry; it comes again only if they send it again.
                    e.note = context.getString(R.string.air_file_cancelled_there);
                }
                else if (!outgoing && !shownOnline)
                {
                    e.note = context.getString(R.string.file_transfer_sender_offline);
                }
                else
                {
                    sayFailed(context, e);
                    // KHANDAQ (inbox #106, task 14): asked for it again, its sender did not offer it.
                    if (!outgoing && HelperFileReoffer.saysNotSentAgain(m.id))
                    {
                        e.note = context.getString(R.string.air_file_not_sent_again_format, personInSentence(m));
                    }
                    e.retry = view -> calls.onRetry();
                }
                break;
            case DONE:
            default:
                offerCopy(itemRoot, e, m);
                break;
        }
        // KHANDAQ (0.2.57): a file that arrived turns seen once their watermark covers it (HelperMessageSeen).
        e.status = (!outgoing || FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
                   ? AirConversationModel.EntryStatus.NONE
                   : directStatus(e.state, online).seenIf(HelperMessageSeen.coveredBySeen(m));
        if (!e.measured)
        {
            // Paused, waiting for its connection or an answer, failed or done: its next bytes start a new pass.
            TransferRates.SHARED.stopped(directRateKey(m));
            EntryRefresh.stoppedOn(itemRoot);
        }
        else
        {
            // Drawn again each second on screen while no tick comes: with no bytes its speed falls.
            EntryRefresh.of(itemRoot).moving(() -> applyDirectState(context, itemRoot, m, outgoing));
        }
        render(context, new Views(itemRoot), e);
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): the mark of our own file to one person, as its entry draws it: for the footer of
     * the file's menu (AirMessagePopup). NONE for a file of theirs and in Saved Messages.
     */
    static AirConversationModel.EntryStatus outgoingDirectStatus(@Nullable final Message m, final boolean online)
    {
        if (m == null || m.direction != 1 || FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            return AirConversationModel.EntryStatus.NONE;
        }
        // KHANDAQ (ANR, 17.12.2026): whether the file is whole here decides nothing for ours (directState), and was
        // read of FileDB and the store on the main thread at every long press of the file.
        return directStatus(directState(m, true, false), online).seenIf(HelperMessageSeen.coveredBySeen(m));
    }

    /**
     * A finished transfer is a cancelled one with the whole file: ours once their side holds it all
     * (filedb_id), theirs once it is complete here. A paused one not accepted yet waits for an answer.
     */
    static State directState(final Message m, final boolean outgoing, final boolean complete)
    {
        if (m.state == TOX_FILE_CONTROL_CANCEL.value)
        {
            if (outgoing)
            {
                return m.filedb_id != -1 ? State.DONE : State.FAILED;
            }
            return complete ? State.DONE : State.FAILED;
        }
        if (m.state == TOX_FILE_CONTROL_PAUSE.value)
        {
            return m.ft_accepted ? State.PAUSED : State.WAITING;
        }
        if (!outgoing && complete && m.filedb_id != -1)
        {
            return State.DONE;
        }
        return State.MOVING;
    }

    private static AirConversationModel.EntryStatus directStatus(final State state, final boolean online)
    {
        switch (state)
        {
            case DONE:
                return AirConversationModel.EntryStatus.DELIVERED;
            case WAITING:
                return online ? AirConversationModel.EntryStatus.SENDING : AirConversationModel.EntryStatus.TRANSIT;
            case FAILED:
                return AirConversationModel.EntryStatus.FAILED;
            case MOVING:
            case PAUSED:
            default:
                return AirConversationModel.EntryStatus.SENDING;
        }
    }

    // ---- a group ----

    /**
     * After the row holder and the caption: the frame of a group's file entry. The author is the name the
     * holder settled on (it keeps the rules on relayed history), with the founder's or a moderator's role.
     */
    static void bindGroup(@Nullable final View itemRoot, @Nullable final GroupMessage m,
                          @Nullable final ForwardLineUi.Index lines)
    {
        if (!isEntry(itemRoot) || m == null)
        {
            return;
        }
        final Context context = itemRoot.getContext();
        final boolean outgoing = m.direction == 1;
        final Views views = new Views(itemRoot);
        final AirBubbleFill fill = AirTranscript.fillOf(m, false);
        // KHANDAQ (15.12.2026, inbox #171): the line over a forwarded file and its words, as in a chat with a person.
        ForwardLineUi.bindFile(itemRoot, m, (lines == null) ? null : lines.lineOf(m.id), fill);
        // KHANDAQ (inbox #137): a picture a new member got as a preview says so to TalkBack (rule 31).
        itemRoot.setTag(R.id.air_file_spoken_preview,
                        NewMemberHistoryStore.isPreview(NewMemberHistoryStore.prefs(context), m.group_identifier,
                                                        m.msg_id_hash)
                        ? context.getString(R.string.air_history_preview_only) : null);
        String full;
        // KHANDAQ (redesign v2, W1): what stands over the bubble, the name alone (full adds a role for TalkBack).
        String shown = null;
        // The line of a row that names nobody ("Author not confirmed", GRP-29) is in the meta of its bubble.
        int color = AirUi.color(context, fill.meta);
        if (outgoing)
        {
            full = context.getString(R.string.air_you);
        }
        else
        {
            final CharSequence named = views.peerName == null ? null : views.peerName.getText();
            final String name = named == null ? "" : named.toString().trim();
            full = name;
            shown = name;
            if (GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, m))
            {
                // KHANDAQ (owner, D3 of 22.12.2026; GRP-29): a row that names nobody shows the line the holder put
                // (GroupRelayedRowLine), in the meta of the bubble and with no role; TalkBack hears it in words.
                final CharSequence spoken = views.peerName == null ? null : views.peerName.getContentDescription();
                if (!TextUtils.isEmpty(spoken))
                {
                    full = spoken.toString();
                }
            }
            else if (!name.isEmpty())
            {
                final int role = authorRole(m);
                if (role == AirGroupModel.ROLE_FOUNDER || role == AirGroupModel.ROLE_MODERATOR)
                {
                    full = context.getString(R.string.air_group_author_role_format, NameRules.isolate(name),
                                             AirGroupPanel.roleName(context, role));
                }
                final String key = m.tox_group_peer_pubkey;
                // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): in its tone, or the ink with Colored names off.
                color = AirTranscript.nameColor(context, true, false,
                                                AirUi.toneColor(context, AirModel.Tone.index(TextUtils.isEmpty(key)
                                                                                             ? name : key)),
                                                AirBubbleFill.OTHER);
            }
        }
        // "You" is drawn nowhere: the side and the tint say it. AirBubbles shows the name over the first of a run.
        look(views, m.id, AirTranscript.ours(m), fill);
        // KHANDAQ (redesign v2, W1): the name alone over the bubble, as the kit's; the role in what TalkBack says.
        frame(views, AirUi.localDigits(context, HelperGeneric.format_group_message_time(m, outgoing)), full,
              shown, color, fill);
        final MessageReplyHelper.ReplyMeta reply = HelperFileReply.replyOf(m.reply_header);
        HelperReply.markDeletedTarget(reply, m);
        bindQuote(itemRoot, reply, fill, true, HelperReply::scrollToReplyTargetInGroupChat);
        // The state came with the transfer helper during this bind; drawn again over what the frame reset.
        final Object stamp = itemRoot.getTag(R.id.air_file_group_snapshot);
        if (stamp instanceof GroupStamp && ((GroupStamp) stamp).messageId == m.id)
        {
            applyGroupState(context, itemRoot, m, outgoing, ((GroupStamp) stamp).snap);
        }
    }

    /**
     * KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): the words under a group's file that
     * waits. Ours waits for our own node while it is not online (send_group_file), in transit, and says so in the words
     * of the line under the field ("Waits in transit: this phone has no network. It will go on its own", or "the app is
     * connecting"), as the desktop does (FileNote::WaitsOwnNode): nothing is known of the members then. It said "Goes
     * when the group is online". Once our node is online, ours waits for the group; theirs waits for its sender.
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a sender whose presence is {@code approximate} it
     * does not say that they are offline: it waits for the connection.
     */
    static int groupWaitNote(final boolean outgoing, final boolean approximate, final AirModel.NetworkState network)
    {
        if (!outgoing)
        {
            return approximate ? R.string.air_file_waits_connection : R.string.file_transfer_sender_offline;
        }
        final AirConversationModel.ComposeHint ownNode = AirConversationModel.ComposeHint.ownNode(network);
        return ownNode != null ? AirChatPanel.ownNodeText(ownNode) : R.string.air_file_waits_group;
    }

    /** The state of a group's file in words, from the transfer helper's reading of it. */
    static void applyGroupState(@Nullable final Context context, @Nullable final View itemRoot,
                                @Nullable final GroupMessage m, final boolean outgoing,
                                @Nullable final ChatTransferProgressHelper.Snapshot snap)
    {
        if (context == null || !isEntry(itemRoot) || m == null || snap == null)
        {
            return;
        }
        itemRoot.setTag(R.id.air_file_group_snapshot, new GroupStamp(m.id, snap));
        final Entry e = new Entry();
        e.outgoing = outgoing;
        e.fill = AirTranscript.fillOf(m, false);
        e.voice = HelperFiletransfer.isGroupAudioMessage(context, m);
        e.voiceNote = HelperFiletransfer.isGroupVoiceMessage(m);
        e.video = HelperFiletransfer.isGroupVideoMessage(context, m);
        // KHANDAQ (MED-29): a name that gives no type is drawn by its first bytes once whole (PictureHead).
        e.picture = e.video || PictureHead.isGroupPicture(context, m);
        e.name = groupName(context, m, e.voice && !e.voiceNote);
        e.searchName = HelperFiletransfer.groupFileName(m);
        e.fileName = m.file_name;
        e.fileId = m.msg_id_hash;
        e.tailSha256 = m.file_tail_sha256;
        e.community = KhandaqCommunity.isCommunity(m.group_identifier);
        e.path = m.filename_fullpath;
        e.total = snap.bytesTotal > 0 ? snap.bytesTotal : Math.max(0L, m.filesize);
        e.done = Math.max(0L, Math.min(snap.bytesDone, e.total));
        // KHANDAQ (task 26): a circle by its tag, its name and its size (docs/VIDEO-MESSAGES.md section 3).
        e.group = true;
        e.rowId = m.id;
        e.storageFramework = m.storage_frame_work;
        e.circle = CircleRows.group(m);
        final ChatTransferProgressHelper.Callbacks calls = ChatTransferProgressHelper.groupCallbacks(context, m,
                                                                                                    outgoing);
        // KHANDAQ (PRS-02): whether the presence of its sender shows approximately.
        final boolean approximate = !outgoing && AirMemberPresence.approximate(m.group_identifier,
                                                                               m.tox_group_peer_pubkey);
        // KHANDAQ (task 14): ours while its copy for sending is made (GroupOutgoingCopy), as a file to a person: the
        // bar is the copy's, the bytes copied of the file's size, and Cancel stops the copy, which takes the row away.
        final OutgoingFilePreparation.Job copy = outgoing ? GroupOutgoingCopy.ACTIVE.get(m.id) : null;
        if (copy != null)
        {
            e.state = State.PREPARING;
            e.note = context.getString(R.string.air_file_preparing);
            e.done = Math.max(0L, Math.min(copy.copiedBytes(), e.total));
            e.bar = e.total > 0;
            e.cancel = view -> GroupOutgoingCopy.ACTIVE.cancel(m.id);
        }
        else switch (snap.phase)
        {
            case PENDING:
                e.state = State.WAITING;
                e.note = context.getString(groupWaitNote(outgoing, approximate, AirNetworkActivity.stateNow()));
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file with part of it here waits for its
                // sender as a person's file waits for its connection (FileResume.Wait.CONNECTION): paused, with its bar
                // (the ring of a circle), and goes on by itself once they are back.
                if (!outgoing && e.done > 0L)
                {
                    e.state = State.PAUSED;
                    e.note = context.getString(R.string.air_file_waits_connection);
                    e.bar = e.total > 0;
                }
                // KHANDAQ (inbox #106, task 14): a file of a member stops here too.
                e.cancel = view -> calls.onCancel();
                break;
            case TRANSFERRING:
                e.state = State.MOVING;
                sayLeft(context, e, groupRateKey(m));
                e.cancel = view -> calls.onCancel();
                break;
            case FAILED:
                if (!outgoing && e.done <= 0L
                    && !HelperGroup.ngc_incoming_download_allowed(m)
                    && !HelperGroup.is_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash))
                {
                    // Automatic download is off: the file waits until it is accepted, or declined
                    // (inbox #106), which keeps nothing of it and tells the group nothing.
                    e.state = State.WAITING;
                    e.accept = view -> calls.onRetry();
                    e.decline = view -> calls.onCancel();
                }
                else
                {
                    e.state = State.FAILED;
                    sayFailed(context, e);
                    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): why a file of theirs stopped, by the first
                    // that holds; nothing of a group file is lost at a start here, so never that the app closed.
                    if (!outgoing)
                    {
                        e.note = stoppedText(context, LargeFileRules.stoppedNote(
                                HelperGroup.is_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash), false,
                                AirPresence.offeredAsOnline(HelperGroup.is_group_message_sender_online(m),
                                                            approximate)), groupSenderNamed(context, m));
                    }
                    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a tap asked for it and nothing came.
                    if (!outgoing && GroupFileNotSentAgain.says(m.group_identifier, m.msg_id_hash))
                    {
                        e.note = notSentAgainText(context, groupSenderNamed(context, m));
                    }
                    e.retry = view -> calls.onRetry();
                }
                break;
            case COMPLETE:
            case IDLE:
            default:
                e.state = State.DONE;
                offerCopy(itemRoot, e, m);
                break;
        }
        e.status = outgoing ? groupStatus(e.state) : AirConversationModel.EntryStatus.NONE;
        if (!e.measured)
        {
            // Waiting for a member or its sender, failed or done: its next bytes start a new pass.
            TransferRates.SHARED.stopped(groupRateKey(m));
            EntryRefresh.stoppedOn(itemRoot);
        }
        else
        {
            // Drawn again each second on screen while no tick comes, from the state of its transfer then.
            EntryRefresh.of(itemRoot).moving(() -> applyGroupState(
                    context, itemRoot, m, outgoing,
                    ChatTransferProgressHelper.snapshotFromGroupMessage(context, m, outgoing)));
        }
        render(context, new Views(itemRoot), e);
    }

    /** Ours in a group: the transit mark while the group is away, a clock while it leaves, one check after. */
    private static AirConversationModel.EntryStatus groupStatus(final State state)
    {
        switch (state)
        {
            case WAITING:
                return AirConversationModel.EntryStatus.TRANSIT;
            case FAILED:
                return AirConversationModel.EntryStatus.FAILED;
            case DONE:
                return AirConversationModel.EntryStatus.SENT;
            case MOVING:
            case PAUSED:
            default:
                return AirConversationModel.EntryStatus.SENDING;
        }
    }

    static int authorRole(final GroupMessage m)
    {
        try
        {
            final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(m.group_identifier);
            if (groupNum >= 0 && m.tox_group_peer_pubkey != null)
            {
                final long peerId = MainActivity.tox_group_peer_by_public_key(groupNum, m.tox_group_peer_pubkey);
                if (peerId >= 0)
                {
                    final int role = MainActivity.tox_group_peer_get_role(groupNum, peerId);
                    if (AirGroupModel.isKnownRole(role))
                    {
                        return role;
                    }
                }
            }
        }
        catch (Throwable ignored)
        {
            // Not in the peer list now: the stored role below.
        }
        return AirGroupModel.isKnownRole(m.tox_group_peer_role) ? m.tox_group_peer_role : -1;
    }

    // ---- words ----

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): the words under a file under way. With a time left (3 s into
     * its pass, a speed above 0): "1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left"; before it, what is left: "900 MB left".
     * {@code rateKey}: the file's pass in TransferRates.
     */
    private static void sayLeft(final Context context, final Entry e, final String rateKey)
    {
        if (e.total <= 0)
        {
            return;
        }
        e.bar = true;
        e.measured = true;
        final TransferRates.Figures figures = TransferRates.SHARED.moving(rateKey, SystemClock.elapsedRealtime(),
                                                                          e.done, e.total);
        if (figures.etaSeconds < 0L)
        {
            e.note = context.getString(R.string.air_file_left_format,
                                       AirByteSize.text(context, Math.max(0L, e.total - e.done)));
            return;
        }
        e.note = context.getString(R.string.air_file_progress_format, AirByteSize.text(context, e.done),
                                   AirByteSize.text(context, e.total),
                                   AirByteSize.text(context, Math.round(figures.bytesPerSecond)),
                                   etaText(context, figures.etaSeconds));
    }

    /** The time left in words (section 6, words): "less than a minute", "5 min", "1 h 30 min", "more than a day". */
    static String etaText(final Context context, final long seconds)
    {
        final Resources res = context.getResources();
        return TransferRates.etaText(LargeFileRules.etaWords(seconds),
                                     context.getString(R.string.air_file_eta_less_than_minute),
                                     n -> res.getQuantityString(R.plurals.air_file_eta_minutes, n, n),
                                     n -> res.getQuantityString(R.plurals.air_file_eta_hours, n, n),
                                     context.getString(R.string.air_file_eta_hours_minutes_format),
                                     context.getString(R.string.air_file_eta_more_than_day));
    }

    /** The pass of a person's file in TransferRates: one a message. */
    static String directRateKey(final Message m)
    {
        return "m" + m.id;
    }

    /** The pass of a group's file in TransferRates: one a message, apart from a person's of the same row id. */
    static String groupRateKey(final GroupMessage m)
    {
        return "g" + m.id;
    }

    /**
     * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): the words of why a file of theirs stopped; {@code sender} is
     * the sender as a sentence names them, cleaned and isolated already (groupSenderInSentence), or null for a sender
     * the words name nobody for, who is "its sender" (groupSenderNamed).
     */
    static String stoppedText(final Context context, final LargeFileRules.StoppedNote note,
                              @Nullable final String sender)
    {
        switch (note)
        {
            case BY_YOU:
                return context.getString(R.string.air_file_stopped_by_you);
            case APP_CLOSED:
                return context.getString(R.string.air_file_stopped_app_closed);
            case SENDER_OFFLINE:
                return (sender == null) ? context.getString(R.string.air_file_stopped_sender_offline)
                                        : context.getString(R.string.air_file_stopped_sender_offline_format, sender);
            case SILENCE:
            default:
                return (sender == null) ? context.getString(R.string.air_file_stopped_silence)
                                        : context.getString(R.string.air_file_stopped_silence_format, sender);
        }
    }

    /**
     * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): the words of a member's file a tap asked for that its
     * sender did not send again, by {@code sender} as in stoppedText, or for "its sender" when it is null.
     */
    static String notSentAgainText(final Context context, @Nullable final String sender)
    {
        return (sender == null) ? context.getString(R.string.air_file_not_sent_again)
                                : context.getString(R.string.air_file_not_sent_again_format, sender);
    }

    private static void sayFailed(final Context context, final Entry e)
    {
        e.note = context.getString(e.outgoing ? R.string.air_file_failed_outgoing : R.string.air_file_failed_incoming);
        e.noteDanger = true;
    }

    /**
     * A finished file of theirs keeps its old Save and Share; a voice note is only listened to, an audio file that is
     * no voice note is a file (KHANDAQ, 15.12.2026). KHANDAQ (task 14,
     * 03.12.2026): a finished file of ours ({@code row}, its Message or GroupMessage) has Save too, as on iOS and the
     * desktop: asked first as theirs is, then put into the gallery by the way of Save all (MediaAlbumActions.saveOne).
     */
    private static void offerCopy(final View itemRoot, final Entry e, final Object row)
    {
        // KHANDAQ (docs/MESSAGE-MENU.md version 3; W1): a photo or a video is the kit's picture and its time only: its
        // Save is in the menu (Save to phone) and in the viewer, its Share in the viewer; a file keeps both here.
        if (e.voiceNote || e.picture)
        {
            return;
        }
        if (e.outgoing)
        {
            e.save = view -> askExport(view, () -> MediaAlbumActions.saveOne(view.getContext(), row));
            return;
        }
        final Object tag = itemRoot.getTag(R.id.air_file_copy_actions);
        if (tag instanceof CopyActions)
        {
            final CopyActions copy = (CopyActions) tag;
            e.save = copy::save;
            if (copy.canShare())
            {
                e.share = copy::share;
            }
        }
    }

    private static String personName(final Message m)
    {
        final String key = AirTranscript.personKey;
        final String name = AirTranscript.personName;
        if (key != null && key.equals(m.tox_friendpubkey) && !TextUtils.isEmpty(name))
        {
            return name;
        }
        try
        {
            final String found = HelperFriend.get_friend_name_from_pubkey(m.tox_friendpubkey);
            return found == null ? "" : found;
        }
        catch (Exception e)
        {
            return "";
        }
    }

    /**
     * KHANDAQ (docs/NAMES.md §5.2, §6.2): the other person of a conversation in a sentence of a file's entry: the first
     * word of the name this device shows them by; a person without a name of their own by the label of their key,
     * whole ("Contact #A1B2C3", not "Contact"), as a member of a group is named. Isolated, so that a name of another
     * script does not turn the sentence.
     */
    static String personInSentence(final Message m)
    {
        final String name = personName(m);
        final boolean keyLabel = !TextUtils.isEmpty(m.tox_friendpubkey)
                                 && name.equals(HelperFriend.contact_fallback_label(m.tox_friendpubkey));
        return NameRules.isolate(keyLabel ? name : AirConversationModel.shortName(name));
    }

    /**
     * KHANDAQ (docs/NAMES.md §5, §6.2): the member a file of the group is from, in a sentence of its entry: the first
     * word of their name as the group knows it now by key, else of the name the entry kept, both cleaned
     * (HelperGroup.group_entry_author_name, as the entry's author line); without a name the label of their key, whole
     * ("Member #A1B2C3"); without either "A member". Isolated, as the desktop says it, so that a name of another
     * script does not turn the sentence around.
     */
    static String groupSenderInSentence(final Context context, final GroupMessage m)
    {
        final String key = m.tox_group_peer_pubkey;
        final String named = HelperGroup.group_entry_author_name(m.group_identifier, key, m.tox_group_peername);
        final String shown = named != null ? AirConversationModel.shortName(named)
                                           : HelperGroup.group_entry_author_label(null, key);
        return NameRules.isolate(shown != null ? shown : context.getString(R.string.air_group_author_unknown));
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): the member a file of the group is from,
     * as the notes of its entry and of the gallery name them (groupSenderInSentence), or null for a row of the history
     * whose author nobody confirmed: outside its bubble such a row names nobody, so its notes say "its sender".
     */
    @Nullable
    static String groupSenderNamed(final Context context, final GroupMessage m)
    {
        return GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, m) ? null
               : groupSenderInSentence(context, m);
    }

    @Nullable
    /** The size the file table recorded for a finished transfer, or 0. */
    private static long storedSize(final Message m)
    {
        if (m.filedb_id <= 0)
        {
            return 0L;
        }
        try
        {
            return FileRowFacts.of(m).storedSize;
        }
        catch (Exception e)
        {
            return 0L;
        }
    }

    static Filetransfer transferOf(final Message m)
    {
        if (m.filetransfer_id <= 0)
        {
            return null;
        }
        try
        {
            return FileRowFacts.of(m).transfer;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    // ---- drawing ----

    /**
     * KHANDAQ (owner, 28.11): the reply the file was sent with (HelperFileReply), over the file as over a text reply:
     * the same quote, a tap goes to the message it answers, and TalkBack says it after the time. None: no quote.
     */
    private static void bindQuote(final View itemRoot, @Nullable final MessageReplyHelper.ReplyMeta reply,
                                  final AirBubbleFill fill, final boolean inGroup,
                                  final ChatBubbleUiHelper.ReplyQuoteClickListener jump)
    {
        ChatBubbleUiHelper.bind_reply_quote(itemRoot, reply, jump);
        AirTranscript.styleQuote(itemRoot, reply, fill, inGroup);
        itemRoot.setTag(R.id.air_file_spoken_quote, AirTranscript.spokenQuote(itemRoot.getContext(), reply));
    }

    /** The side of the bubble of the message {@code id} and its colours. */
    private static void look(final Views v, final long id, final boolean ours, final AirBubbleFill fill)
    {
        if (v.bubbleRow != null)
        {
            v.bubbleRow.setSide(ours ? AirBubbleRow.Side.END : AirBubbleRow.Side.START);
        }
        if (v.bubble instanceof AirBubbleLayout)
        {
            final AirBubbleLayout bubble = (AirBubbleLayout) v.bubble;
            bubble.bindMessage(id);
            bubble.setLook(AirBubbleLayout.Kind.BUBBLE, fill);
        }
    }

    /** The time of the meta, the day mark, the author, the words of the caption, and none of the old chrome. */
    private static void frame(final Views v, final CharSequence time, final String fullAuthor,
                              @Nullable final String shownAuthor, final int authorColor, final AirBubbleFill fill)
    {
        if (v.time != null)
        {
            // The old time style comes off: a caption in tabular figures, in the meta of the bubble (stand).
            v.time.setTextAppearance(R.style.TextAppearance_KQ_Caption);
            // KHANDAQ (task 16, stage 4): message-meta, a use of the message size.
            AirTranscript.useSize(v.time, R.dimen.kq_text_time, R.dimen.kq_line_time);
            AirTranscript.useOwnFace(v.time, KqType.REGULAR);
            v.time.setFontFeatureSettings("tnum");
            v.time.setBackground(null);
            v.time.setPadding(0, 0, 0, 0);
            v.time.setGravity(Gravity.START | Gravity.TOP);
            v.time.setText(time);
            v.time.setVisibility(View.VISIBLE);
        }
        if (v.frame != null)
        {
            // Under a photo with a caption the meta follows the caption's last line, as after a text.
            v.frame.setTailText(v.caption);
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): or the line of the mark under a caption of
            // ours that did not go with its file, while it shows.
            v.frame.setTailMark(v.root.findViewById(R.id.air_caption_not_sent));
        }
        if (v.dayRow != null)
        {
            v.dayRow.setBackground(null);
        }
        ChatDateSeparatorHelper.applyDayTheme(v.dayLabel);
        AirTranscript.nameAuthor(v.author, shownAuthor, authorColor);
        AirTranscript.useSize(v.author, R.dimen.kq_text_author_name, R.dimen.kq_line_author_name);
        v.root.setTag(R.id.air_file_spoken_author, fullAuthor);
        if (v.caption instanceof EmojiTextViewLinks)
        {
            // KHANDAQ (QA live, F3): the caption is the entry's text and reads as a text entry does. It
            // kept the bubble's 10dp/7dp padding, font and spacing from EmojiTextViewLinks and the legacy
            // text size from ChatCaptionHelper, so under the photo it stood inset ("centred") and larger
            // than the same words as an entry of their own.
            final EmojiTextViewLinks caption = (EmojiTextViewLinks) v.caption;
            AirTranscript.bodyFace(caption);
            AirTranscript.bodySize(caption, caption.getText());
            AirTranscript.inkWords(caption, fill);
        }
        if (v.caption != null)
        {
            v.caption.setBackground(null);
        }
        hideLegacy(v);
    }

    /**
     * The name in the first line of a person's file. KHANDAQ (15.12.2026, MED-06): an audio file that is no voice note
     * by its name, as any other file and as iOS and the desktop write it over its player, the word File with none
     * (docs/NAMES.md section 8); a voice note, a photo and a video by what they are. Its label "Audio" was the line's
     * while the player hid it, and stays the label of a quote of it (docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 5).
     */
    static String directName(final Context context, final Message m, final boolean audioFile)
    {
        return audioFile ? HelperFiletransfer.outgoingFileDisplayLabel(context, m)
                         : ChatMediaHelper.messageMediaDisplayLabel(context, m);
    }

    /** The name in the first line of a group's file, by the rule of {@link #directName}. */
    static String groupName(final Context context, final GroupMessage m, final boolean audioFile)
    {
        return audioFile ? HelperFiletransfer.groupFileDisplayLabel(context, m)
                         : ChatMediaHelper.groupMessageMediaDisplayLabel(context, m);
    }

    /**
     * Whether the first line of a file entry, its icon, name and size, shows. Under a photo, a video's preview or a
     * circle it goes, and under the player of a voice note, which says what the file is. An audio file that is no voice
     * note keeps it over its player, as iOS and the desktop do (design/DESIGN.md: a file by the rule of its name, a
     * voice note by its own; MED-06): on Android a song showed as a voice note, its name nowhere.
     */
    static boolean headShows(final boolean pictured, final boolean playable, final boolean voiceNote,
                             final boolean circle)
    {
        return !pictured && !circle && !(playable && voiceNote);
    }

    /**
     * KHANDAQ (MED-06, 16.12.2026, seen by hand): where the first line stands. Over the player of an audio file that is
     * no voice note ({@code overPlayer}), as iOS and the desktop show it, its name before its sound; first in its own
     * row (the bar, the state and the actions under it) for any other file. A row is recycled from one file to another,
     * so the line goes back into its row when the next file is no such audio file. Nothing moves when the views are not
     * as the file layouts hold them (the player and the row in one container).
     */
    static void placeHead(@Nullable final View head, @Nullable final View player, @Nullable final View row,
                          final boolean overPlayer)
    {
        if (head == null || player == null || !(row instanceof ViewGroup) || !(player.getParent() instanceof ViewGroup))
        {
            return;
        }
        final ViewGroup target = overPlayer ? (ViewGroup) player.getParent() : (ViewGroup) row;
        final ViewGroup now = (head.getParent() instanceof ViewGroup) ? (ViewGroup) head.getParent() : null;
        if (now == target && target.indexOfChild(head) == (overPlayer ? target.indexOfChild(player) - 1 : 0))
        {
            return;
        }
        if (now != null)
        {
            now.removeView(head);
        }
        target.addView(head, overPlayer ? target.indexOfChild(player) : 0);
    }

    /**
     * The icon of that line: the microphone of a voice note alone, the camera of a video, else the glyph of the file's
     * kind by the extension of its name (redesign v2, C05 files): a text, an archive, a table, or the plain file.
     */
    static int headIcon(final boolean voiceNote, final boolean video, @Nullable final String fileName)
    {
        if (voiceNote)
        {
            return R.drawable.kq_ic_mic;
        }
        if (video)
        {
            return R.drawable.kq_ic_video;
        }
        final String kind = kindLabel(fileName);
        if (kind == null)
        {
            return R.drawable.kq_ic_file;
        }
        switch (kind)
        {
            case "PDF":
            case "TXT":
            case "DOC":
            case "DOCX":
            case "ODT":
            case "RTF":
            case "MD":
                return R.drawable.kq_ic_file_text;
            case "ZIP":
            case "RAR":
            case "7Z":
            case "TAR":
            case "GZ":
            case "TGZ":
            case "BZ2":
            case "XZ":
                return R.drawable.kq_ic_file_archive;
            case "XLS":
            case "XLSX":
            case "ODS":
            case "CSV":
            case "TSV":
                return R.drawable.kq_ic_file_spreadsheet;
            default:
                return R.drawable.kq_ic_file;
        }
    }

    /**
     * The kind of a file as its entry shows it before its size ("PDF", a middle dot, "840 KB"): the extension of its
     * name in capitals, one to five Latin letters and digits after the last dot with something before it; null for any
     * other name, which shows its size alone.
     */
    @Nullable
    static String kindLabel(@Nullable final String fileName)
    {
        if (fileName == null)
        {
            return null;
        }
        final int dot = fileName.lastIndexOf('.');
        final int length = fileName.length() - dot - 1;
        if (dot < 1 || length < 1 || length > KIND_LABEL_MAX)
        {
            return null;
        }
        for (int i = dot + 1; i < fileName.length(); i++)
        {
            final char c = fileName.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')))
            {
                return null;
            }
        }
        return fileName.substring(dot + 1).toUpperCase(Locale.ROOT);
    }

    /** The second line of a file's head: its kind and its size, or its size alone (a voice note says no kind). */
    static String kindAndSize(@Nullable final String kind, final String size)
    {
        return kind == null ? size : kind + AirForward.DOT + size;
    }

    private static void render(final Context context, final Views v, final Entry e)
    {
        final Resources res = context.getResources();
        final int ink = AirUi.color(context, e.fill.ink);
        final int meta = AirUi.color(context, e.fill.meta);
        final int accent = AirUi.color(context, R.color.kq_accent);
        hideLegacy(v);
        // KHANDAQ (accessibility A-06): read before the entry shows its new state, and before its Retry is put on.
        final boolean notSent = notSentNow(v.root, e);
        // KHANDAQ (task 26): a circle is a round tile of its own (CircleTileView): no box, no player, no head, no bar
        // (its ring is the transfer's), no Save or Share under it (its menu has them, as a video's).
        final boolean circle = e.circle != null;
        final CircleTileView tile = (v.root == null) ? null : v.root.findViewById(R.id.circle_tile);
        if (circle)
        {
            e.picture = false;
            e.voice = false;
            e.bar = false;
            e.save = null;
            e.share = null;
            if (v.player != null)
            {
                v.player.setVisibility(View.GONE);
            }
            if (v.caption != null)
            {
                v.caption.setVisibility(View.GONE);
            }
        }
        else if (tile != null)
        {
            tile.setVisibility(View.GONE);
            tile.setSideListener(null);
            CirclePlayback.released(tile);
            CircleEntry.forget(v.container);
        }
        if (v.previewContainer != null)
        {
            v.previewContainer.setVisibility(View.VISIBLE);
            // KHANDAQ (QA live, F3): the row holders size this container for their old bubbles: a photo's
            // hugs its bitmap (wrap_content width), a finished file of theirs is pinned to 150dp. A recycled
            // row kept the last of them, so a plain file after a photo had its name cut down to the width of
            // its actions with the size right after it, and under the 150dp a blank gap. The content takes the
            // width its bubble gives it and the height of what it holds.
            matchColumn(v.previewContainer);
        }
        // A photo of theirs shows once it is here; until then the entry says the file and what it waits for.
        // KHANDAQ (0.2.56): ours, likewise until its copy is complete: the preview and the player would read
        // the copy's place, which holds nothing before.
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): one of theirs before its bytes stands in the box of its
        // kind, by its name, with a mark and nothing of the file; a tap does its first action.
        // KHANDAQ (task 26): a circle before its bytes is its own tile (CircleTileView), never the box of a video.
        e.before = (!circle && !e.outgoing && e.state != State.DONE && e.state != State.PREPARING && !e.voice)
                   ? beforeBytes(e.fileName) : null;
        // KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): Accept (not Show in Khandaq Community) and
        // Download again of a video of theirs before its bytes, on its row or on its box, ask for it: TalkBack hears
        // once it is all here (TheirVideosAskedFor).
        if (e.before == LargeFileRules.TheirFileKind.VIDEO)
        {
            final String asked = TheirVideosAskedFor.keyOf(e.group, e.rowId);
            if (e.accept != null && !e.community)
            {
                e.accept = TheirVideosAskedFor.asking(asked, e.accept);
            }
            if (e.retry != null)
            {
                e.retry = TheirVideosAskedFor.asking(asked, e.retry);
            }
        }
        if (v.preview != null && e.before != null)
        {
            showBefore(context, v, e);
        }
        else if (v.preview != null
                 && (!e.picture || (!e.outgoing && e.state != State.DONE) || e.state == State.PREPARING))
        {
            v.preview.setVisibility(View.GONE);
        }
        if (v.player != null && e.state == State.PREPARING)
        {
            v.player.setVisibility(View.GONE);
        }
        framesFollowPreview(v.preview);
        final boolean pictured = visible(v.preview);
        final boolean playable = visible(v.player);
        final boolean head = headShows(pictured, playable, e.voiceNote, circle);

        if (v.head != null)
        {
            v.head.setVisibility(head ? View.VISIBLE : View.GONE);
        }
        placeHead(v.head, v.player, v.row, head && playable);
        if (v.icon != null)
        {
            v.icon.setImageResource(headIcon(e.voiceNote, e.video, e.fileName));
            ImageViewCompat.setImageTintList(v.icon, ColorStateList.valueOf(accent));
        }
        if (v.name != null)
        {
            // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the name a search found the file by shows its places; a
            // word that stands for it (Photo, Voice message) is not what it was found by.
            final boolean named = (e.searchName != null) && e.searchName.equals(String.valueOf(e.name));
            v.name.setText(named ? ChatSearchMarks.marked(context, e.name,
                                                          e.group ? GroupMessageListFragment.group_search_messages_text
                                                                  : MessageListFragment.search_messages_text)
                                 : e.name);
            v.name.setTextColor(ink);
        }
        if (v.size != null)
        {
            // The line the meta of a file may end (stand): new words lay the meta out again.
            AirEntryMetaLayout.setAnchorWords(v.size, e.total > 0
                                                      ? kindAndSize(e.voiceNote ? null : kindLabel(e.fileName),
                                                                    AirByteSize.text(context, e.total))
                                                      : null);
            v.size.setTextColor(meta);
            v.size.setVisibility(e.total > 0 ? View.VISIBLE : View.GONE);
        }
        if (v.bar != null)
        {
            if (e.bar && e.total > 0)
            {
                v.bar.setProgressTintList(ColorStateList.valueOf(accent));
                v.bar.setProgressBackgroundTintList(ColorStateList.valueOf(
                        AirUi.color(context, e.fill == AirBubbleFill.OWN ? e.fill.selected : R.color.kq_line)));
                // No animation between ticks: the bar is where the bytes are.
                v.bar.setMax(BAR_MAX);
                v.bar.setProgress((int) Math.min(BAR_MAX, (BAR_MAX * e.done) / e.total));
                v.bar.setVisibility(View.VISIBLE);
            }
            else
            {
                v.bar.setVisibility(View.GONE);
            }
        }
        if (v.note != null)
        {
            final boolean says = !TextUtils.isEmpty(e.note);
            v.note.setText(says ? e.note : null);
            v.note.setTextColor(e.noteDanger ? AirUi.color(context, R.color.kq_danger) : meta);
            noteGlyph(v.note, says && e.noteDanger);
            v.note.setVisibility(says ? View.VISIBLE : View.GONE);
        }

        if (v.retry != null)
        {
            v.retry.setText(e.outgoing ? R.string.air_file_retry_outgoing : R.string.air_file_retry_incoming);
        }
        // Accept (or Show) filled in the accent, every other action quiet (redesign v2, C05 files).
        boolean offers = action(v.accept, e.accept, true);
        offers |= action(v.retry, e.retry, false);
        offers |= action(v.decline, e.decline, false);
        offers |= action(v.cancel, e.cancel, false);
        offers |= action(v.save, e.save, false);
        offers |= action(v.share, e.share, false);
        if (v.actions != null)
        {
            v.actions.setVisibility(offers ? View.VISIBLE : View.GONE);
            if (v.actions instanceof LinearLayout)
            {
                ((LinearLayout) v.actions).setOrientation(
                        res.getConfiguration().fontScale >= STACKED_ACTIONS_FONT_SCALE ? LinearLayout.VERTICAL
                                                                                       : LinearLayout.HORIZONTAL);
            }
        }

        if (v.row != null)
        {
            v.row.setBackground(null);
            v.row.setPadding(0, 0, 0, 0);
            v.row.setAlpha(1f);
            if (e.picture || e.voice || !head || e.state == State.PREPARING)
            {
                // KHANDAQ (QA live, F3): a photo, a video or a voice note opens from its preview or player,
                // never from this row; the open action a plain file's row got in an earlier bind of this
                // recycled row belongs to that other file. KHANDAQ (0.2.56): a file whose copy is still being
                // written does not open at all.
                v.row.setOnClickListener(null);
                v.row.setClickable(false);
                // KHANDAQ (MSG-45): nothing of this row waits for a double tap: it opens nothing.
                AirQuickReaction.mark(v.row, null);
            }
            final boolean says = head || visible(v.bar) || visible(v.note) || offers;
            v.row.setVisibility(says ? View.VISIBLE : View.GONE);
            // Under a picture the bubble's padding, under a player its gap.
            setTopMargin(v.row, head ? 0 : res.getDimensionPixelSize(pictured || circle ? R.dimen.kq_space_8
                                                                                        : R.dimen.kq_space_6));
        }

        if (circle)
        {
            CircleEntry.draw(context, v.root, v.previewContainer, v.bubble, v.frame, v.row, v.length, v.time,
                             v.edited, v.mark, v.container, e.circle, circleBinding(context, e), e.fill, e.status,
                             e.note, e.outgoing);
            if (notSent)
            {
                tellNotSent(v.root, CircleRows.spoken(context, e.circle, null, false));
            }
            return;
        }

        if (pictured && e.before != null)
        {
            // Its shape is not known before its bytes, unless the tail of its BEGIN said it (section 11.3): the box of
            // its kind, never read from a part of the file.
            final BeginTail.Tail tail = toldTail(e);
            size(v.frame, v.preview, (tail != null && tail.width > 0) ? new int[]{tail.width, tail.height}
                                                                     : LargeFileRules.boxBeforeShape(e.before));
            if (tail != null && tail.durationMs > 0)
            {
                showLength(v.preview, tail.durationMs);
            }
            else if (v.length != null)
            {
                v.length.setText(null);
                v.length.setVisibility(View.GONE);
            }
        }
        else if (pictured)
        {
            box(v, e);
        }
        if (playable)
        {
            inkPlayer(v.player, e.fill);
        }
        if (v.length != null && !e.video)
        {
            v.length.setText(null);
        }
        stand(v, e.fill, e.status);

        describe(context, v, e);
        if (notSent)
        {
            tellNotSent(v.root, spokenWhat(context, v, e));
        }
        // KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a video of theirs asked for before its bytes
        // is said to TalkBack once it is all here while its bubble is on the screen.
        if (v.root != null)
        {
            TheirVideosAskedFor.drawn(v.root, (!e.outgoing && e.video) ? TheirVideosAskedFor.keyOf(e.group, e.rowId)
                                                                       : null, e.state);
        }
    }

    /**
     * What fills the bubble and where its meta stands (#102): over a picture with nothing under it, on a plate; under
     * one on the last line of its caption or beside the state of its file; else beside the file or the player. The inks
     * of the meta are the bubble's, or those of the plate.
     */
    private static void stand(final Views v, final AirBubbleFill fill, final AirConversationModel.EntryStatus status)
    {
        final Context context = v.root.getContext();
        final View grid = v.root.findViewById(R.id.air_album_grid);
        final boolean album = visible(grid);
        final boolean pictured = album || visible(v.preview);
        final boolean over = pictured && !visible(v.caption) && !visible(v.row);
        if (v.frame != null)
        {
            v.frame.setRow(v.row);
            v.frame.setElastic(!pictured && visible(v.player));
            if (!pictured)
            {
                v.frame.setPicture(null, 0, 0);
            }
            else if (album)
            {
                // The grid of an album has a height of its own for each width.
                v.frame.setPicture(grid, ChatBubbleUiHelper.media_thumb_max_w_px(context), 0);
            }
            v.frame.setPlace(over ? AirEntryMetaLayout.Place.OVER : AirEntryMetaLayout.Place.BY_BODY, false);
            // Redesign v2, C03: reactions inside the bubble, but under a photo, a video or an album without a caption.
            v.frame.setReactionsUnder(pictured && !visible(v.caption));
            v.frame.setPlateColor(over ? AirUi.color(context, R.color.kq_media_shade) : Color.TRANSPARENT);
            // Redesign v2, C05 files: the meta of a file ends the line of its kind and size, as the kit's file does,
            // where that line leaves it room; a picture, a voice note and a caption keep their own places.
            v.frame.setMetaAnchor(!pictured && !visible(v.player) && !visible(v.caption) && visible(v.row)
                                  ? v.size : null);
        }
        if (v.length != null)
        {
            // Over a video on its own, once its length is known (showLength).
            v.length.setVisibility(pictured && !album && !TextUtils.isEmpty(v.length.getText()) ? View.VISIBLE
                                                                                               : View.GONE);
        }
        captionMargins(v.caption, pictured);
        if (v.time != null)
        {
            v.time.setTextColor(AirUi.color(context, over ? R.color.kq_fixed_white : fill.meta));
        }
        if (v.edited != null)
        {
            v.edited.setTextColor(AirUi.color(context, over ? R.color.kq_fixed_white : fill.meta));
        }
        if (v.mark != null)
        {
            v.mark.setTag(R.id.air_entry_status, status);
            if (status == AirConversationModel.EntryStatus.NONE)
            {
                // KHANDAQ (owner, 28.11.2026): gone, no column waits for it; the meta ends with the time.
                v.mark.setVisibility(View.GONE);
            }
            else
            {
                v.mark.animate().cancel();
                if (over)
                {
                    AirTranscript.setMarkIconOverPicture(v.mark, status);
                }
                else
                {
                    AirTranscript.setMarkIcon(v.mark, status, fill);
                }
                v.mark.setAlpha(AirTranscript.markAlpha(status));
                v.mark.setVisibility(View.VISIBLE);
            }
        }
    }

    /**
     * KHANDAQ (task 26): what the tile of a circle shows (docs/VIDEO-MESSAGES.md section 5): theirs is here once whole,
     * ours once its copy for sending is made; before that its length, its size and Download (a tap accepts), Download
     * again or Send again (a tap asks again), or the ring of its transfer.
     */
    private static CircleTileView.Binding circleBinding(final Context context, final Entry e)
    {
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.group = e.group;
        b.rowId = e.rowId;
        b.ours = e.outgoing;
        b.here = e.outgoing ? (e.state != State.PREPARING) : (e.state == State.DONE);
        b.path = e.path;
        b.storageFramework = e.storageFramework;
        b.durationMs = e.circle.durationMs;
        b.sizeText = (e.total > 0) ? AirByteSize.text(context, e.total) : null;
        final boolean moving = (e.state == State.MOVING) || (e.state == State.PAUSED) || (e.state == State.PREPARING)
                               || (e.outgoing && e.state == State.WAITING);
        b.transfer = (moving && e.total > 0 && e.state != State.DONE) ? (e.done / (float) e.total) : -1f;
        if (!b.here)
        {
            if (e.accept != null)
            {
                b.mark = CircleTileView.Mark.DOWNLOAD;
                final View.OnClickListener accept = e.accept;
                b.act = () -> accept.onClick(null);
            }
            else if (e.retry != null)
            {
                b.mark = CircleTileView.Mark.RETRY;
                final View.OnClickListener retry = e.retry;
                b.act = () -> retry.onClick(null);
            }
        }
        b.unread = !e.outgoing && b.here && !CircleRows.played(context, e.group, e.rowId);
        return b;
    }

    /** The grid and the caption of an album took the place of the photo (MediaAlbumUi): its meta goes by them. */
    static void albumDrawn(@Nullable final View itemRoot)
    {
        if (!isEntry(itemRoot))
        {
            return;
        }
        final Views v = new Views(itemRoot);
        final AirBubbleFill fill = fillOf(v);
        if (v.caption instanceof EmojiTextViewLinks && visible(v.caption))
        {
            // The caption of an album reads as the caption of a photo does (frame).
            final EmojiTextViewLinks caption = (EmojiTextViewLinks) v.caption;
            AirTranscript.bodySize(caption, caption.getText());
            AirTranscript.inkWords(caption, fill);
        }
        final Object status = v.mark == null ? null : v.mark.getTag(R.id.air_entry_status);
        stand(v, fill, status instanceof AirConversationModel.EntryStatus ? (AirConversationModel.EntryStatus) status
                                                                         : AirConversationModel.EntryStatus.NONE);
    }

    private static AirBubbleFill fillOf(final Views v)
    {
        return v.bubble instanceof AirBubbleLayout ? ((AirBubbleLayout) v.bubble).fill() : AirBubbleFill.OTHER;
    }

    /** The plate of the bubble {@code itemRoot} draws, under a picture that is not there yet. */
    static int plateColor(final View itemRoot)
    {
        final AirBubbleRow row = AirBubbleRow.of(itemRoot);
        final AirBubbleLayout bubble = row == null ? null : row.bubble();
        return AirUi.color(itemRoot.getContext(), (bubble == null ? AirBubbleFill.OTHER : bubble.fill()).plate);
    }

    /**
     * A caption keeps a padding of its own under a picture; under anything else it is in the bubble's. Since the
     * redesign v2 the frame of a picture stands AirBubbleLayout.PICTURE_INSET_DP (4) in from the bubble's sides and the
     * caption 10 from the bubble's edge (AirEntryMetaLayout.INSET_PICTURE_SIDE_DP), so 10 less 4 in the frame.
     */
    private static void captionMargins(@Nullable final TextView caption, final boolean pictured)
    {
        if (caption == null || !(caption.getLayoutParams() instanceof ViewGroup.MarginLayoutParams))
        {
            return;
        }
        final Resources res = caption.getResources();
        final int side = pictured ? res.getDimensionPixelSize(R.dimen.kq_space_10)
                                    - res.getDimensionPixelSize(R.dimen.kq_space_4) : 0;
        final int top = res.getDimensionPixelSize(pictured ? R.dimen.kq_space_8 : R.dimen.kq_space_6);
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) caption.getLayoutParams();
        if (params.getMarginStart() != side || params.getMarginEnd() != side || params.topMargin != top)
        {
            params.setMarginStart(side);
            params.setMarginEnd(side);
            params.topMargin = top;
            caption.setLayoutParams(params);
        }
        notSentMargins(caption, side);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): the mark of a caption of ours that did not go with
     * its file stands at the sides of its caption, under it.
     */
    private static void notSentMargins(final TextView caption, final int side)
    {
        final View box = (caption.getParent() instanceof View) ? (View) caption.getParent() : null;
        final View mark = (box == null) ? null : box.findViewById(R.id.air_caption_not_sent);
        if (mark == null || !(mark.getLayoutParams() instanceof ViewGroup.MarginLayoutParams))
        {
            return;
        }
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) mark.getLayoutParams();
        if (params.getMarginStart() != side || params.getMarginEnd() != side)
        {
            params.setMarginStart(side);
            params.setMarginEnd(side);
            mark.setLayoutParams(params);
        }
    }

    /**
     * The inks of a voice note's player (redesign v2, C05 voice): Play and Pause on a disc in the accent with the glyph
     * in on-accent, lighter under a finger or a pointer, and a note that waits on the plate of the bubble with its glyph
     * in meta; the heard part of the wave in the accent and the rest in the accent at a third; the length in meta; the
     * speed in the accent with no plate at rest, the selected fill of the bubble under a finger.
     */
    private static void inkPlayer(final View player, final AirBubbleFill fill)
    {
        final Context context = player.getContext();
        final int accent = AirUi.color(context, R.color.kq_accent);
        final int onAccent = AirUi.color(context, R.color.kq_on_accent);
        final int meta = AirUi.color(context, fill.meta);
        final int selected = AirUi.color(context, fill.selected);
        final int pressed = ColorUtils.blendARGB(accent, onAccent, VOICE_PRESSED_BLEND);
        final ColorStateList discs = new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_pressed},
                            {android.R.attr.state_hovered}, {}},
                new int[]{AirUi.color(context, fill.plate), pressed, pressed, accent});
        final ColorStateList glyphs = new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                                                         new int[]{meta, onAccent});
        inkVoiceButton(player.findViewById(R.id.imgPlay), discs, glyphs);
        inkVoiceButton(player.findViewById(R.id.imgPause), discs, glyphs);
        final View wave = player.findViewById(R.id.seekBarV);
        if (wave instanceof PlayerVisualizerSeekbar)
        {
            ((PlayerVisualizerSeekbar) wave).setColors(accent, ColorUtils.setAlphaComponent(accent, VOICE_REST_ALPHA));
            wave.invalidate();
        }
        final TextView length = player.findViewById(R.id.txtTime);
        if (length != null)
        {
            length.setTextColor(meta);
        }
        final TextView speed = player.findViewById(R.id.txtSpeed);
        if (speed != null)
        {
            speed.setTextColor(accent);
            inkPlate(speed, new ColorStateList(
                    new int[][]{{android.R.attr.state_pressed}, {android.R.attr.state_hovered}, {}},
                    new int[]{selected, selected, Color.TRANSPARENT}));
        }
        final ProgressBar waits = player.findViewById(R.id.pb_play);
        if (waits != null && waits.getIndeterminateDrawable() != null)
        {
            waits.getIndeterminateDrawable().setColorFilter(accent, PorterDuff.Mode.SRC_IN);
        }
    }

    private static void inkVoiceButton(@Nullable final View button, final ColorStateList plates,
                                       final ColorStateList glyphs)
    {
        if (!(button instanceof ImageView))
        {
            return;
        }
        ImageViewCompat.setImageTintList((ImageView) button, glyphs);
        inkPlate(button, plates);
    }

    /** The plate under a button of the player alone: the focus ring over it keeps its colour. */
    private static void inkPlate(final View button, final ColorStateList plates)
    {
        final Drawable ground = button.getBackground();
        final Drawable plate = ground instanceof LayerDrawable
                               ? ((LayerDrawable) ground).findDrawableByLayerId(R.id.air_voice_disc) : null;
        if (plate != null)
        {
            plate.mutate().setTintList(plates);
        }
    }

    /** The length of the video {@code preview} shows, over the start of its top; nothing while it is not known. */
    static void showLength(final View preview, final long durationMs)
    {
        ViewParent at = preview.getParent();
        while (at instanceof View && !(at instanceof AirEntryMetaLayout))
        {
            at = at.getParent();
        }
        final TextView length = at instanceof AirEntryMetaLayout
                                ? ((View) at).<TextView>findViewById(R.id.air_media_length) : null;
        if (length != null)
        {
            final String label = MediaAlbum.videoLength(durationMs);
            length.setText(label);
            length.setVisibility(label != null && visible(preview) ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * An action in words on its pill, filled in the accent ({@code primary}) or quiet: shown with its work, or hidden
     * without one. True when shown.
     */
    private static boolean action(@Nullable final TextView view, @Nullable final View.OnClickListener work,
                                  final boolean primary)
    {
        if (view == null)
        {
            return false;
        }
        view.setOnClickListener(work);
        final int ground = primary ? R.drawable.air_file_action_primary : R.drawable.air_file_action_quiet;
        final Object drawn = view.getTag(R.id.air_file_actions);
        if (!(drawn instanceof Integer) || (Integer) drawn != ground)
        {
            // Padding stays: the pill has none of its own.
            view.setBackgroundResource(ground);
            view.setTag(R.id.air_file_actions, ground);
        }
        view.setTextColor(AirUi.color(view.getContext(), primary ? R.color.kq_on_accent : R.color.kq_accent));
        view.setVisibility(work != null ? View.VISIBLE : View.GONE);
        return work != null;
    }

    /** The alert glyph at the start of a line of state that tells of a failure, in its colour; none on any other. */
    private static void noteGlyph(final TextView note, final boolean danger)
    {
        final Drawable shown = note.getCompoundDrawablesRelative()[0];
        if (!danger)
        {
            if (shown != null)
            {
                note.setCompoundDrawablesRelative(null, null, null, null);
            }
            return;
        }
        Drawable glyph = shown;
        if (glyph == null)
        {
            final Drawable source = AppCompatResources.getDrawable(note.getContext(), R.drawable.kq_ic_circle_alert);
            if (source == null)
            {
                return;
            }
            final int side = note.getResources().getDimensionPixelSize(R.dimen.kq_size_icon_small);
            glyph = DrawableCompat.wrap(source.mutate());
            glyph.setBounds(0, 0, side, side);
            note.setCompoundDrawablesRelative(glyph, null, null, null);
        }
        DrawableCompat.setTint(glyph, note.getCurrentTextColor());
    }

    private static void hideLegacy(final Views v)
    {
        for (final int id : LEGACY)
        {
            final View old = v.root.findViewById(id);
            if (old != null)
            {
                old.setVisibility(View.GONE);
            }
        }
        if (v.bubble != null)
        {
            v.bubble.setElevation(0f);
            v.bubble.setClipToOutline(false);
            final ViewGroup.LayoutParams params = v.bubble.getLayoutParams();
            if (params instanceof LinearLayout.LayoutParams)
            {
                // The old outgoing photo moved its bubble to the far side; the row has the side (AirBubbleRow).
                final LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) params;
                if (p.weight != 0f || p.width != ViewGroup.LayoutParams.WRAP_CONTENT || p.leftMargin != 0
                    || p.rightMargin != 0 || p.getMarginStart() != 0 || p.getMarginEnd() != 0)
                {
                    p.weight = 0f;
                    p.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    p.leftMargin = 0;
                    p.rightMargin = 0;
                    p.setMarginStart(0);
                    p.setMarginEnd(0);
                    v.bubble.setLayoutParams(p);
                }
            }
        }
        if (v.fileRow instanceof LinearLayout)
        {
            ((LinearLayout) v.fileRow).setGravity(Gravity.START | Gravity.TOP);
        }
    }

    /**
     * What TalkBack calls the file. KHANDAQ (12.12.2026): "Voice message" only for a voice note by the rule of its name
     * (HelperFiletransfer.isVoiceMessage, the label the row shows; iOS's VoiceMessageHelper and the desktop's
     * Air::isVoiceNote go by the name too). An audio file the voice player plays as well (any audio/*) is called by its
     * name, as a file is, not "Voice message"; anything else as its row names it.
     */
    static CharSequence spokenWhat(final CharSequence voiceWords, final boolean voiceNote, final boolean player,
                                   @Nullable final String fileName, final CharSequence name)
    {
        if (!player)
        {
            // No player shown (a voice note still coming says "Voice message" by its label too).
            return name;
        }
        if (voiceNote)
        {
            return voiceWords;
        }
        // KHANDAQ (12.12.2026, docs/NAMES.md section 8): the name as it is shown; with none (".mp3" too), as its row
        // names it.
        final String shown = NameRules.shownFileName(fileName);
        return shown.isEmpty() ? name : shown;
    }

    /** What TalkBack calls the file of {@code e} as its entry shows it now ({@link #spokenWhat}). */
    private static CharSequence spokenWhat(final Context context, final Views v, final Entry e)
    {
        return spokenWhat(context.getString(R.string.air_voice_spoken), e.voiceNote, e.voice && visible(v.player),
                          e.fileName, e.name);
    }

    /**
     * KHANDAQ (accessibility, 22.12.2026): the word of the mark {@code status} for a sentence that has just said
     * {@code note}, or none when the note says that state already. One of ours not sent was said "Not sent, not sent"
     * because its note (sayFailed) and the word of its mark are the same words, and in Arabic, Pashto, Portuguese
     * and Swahili the same in another form.
     */
    static String spokenState(final Context context, final AirConversationModel.EntryStatus status,
                              @Nullable final CharSequence note)
    {
        final String word = AirTranscript.statusWord(context, status);
        final String said = (note == null) ? "" : note.toString().trim();
        if (word.isEmpty() || said.isEmpty())
        {
            return word;
        }
        final boolean noted = said.equalsIgnoreCase(word.trim())
                              || (status == AirConversationModel.EntryStatus.FAILED
                                  && said.equals(context.getString(R.string.air_file_failed_outgoing)));
        return noted ? "" : word;
    }

    /** One sentence for TalkBack: who, when, what it answers, what, how big, the state, and the mark of our own. */
    private static void describe(final Context context, final Views v, final Entry e)
    {
        if (v.container == null)
        {
            return;
        }
        final StringBuilder sentence = new StringBuilder();
        final SpokenJoin join = SpokenJoin.of(context);
        final Object author = v.root.getTag(R.id.air_file_spoken_author);
        // KHANDAQ (UX-1): who sent it, isolated as in the entry of a text (docs/NAMES.md §6.2).
        append(sentence, author instanceof String ? AirTranscript.spokenName((String) author) : null, join);
        append(sentence, v.time == null ? null : v.time.getText(), join);
        final Object quote = v.root.getTag(R.id.air_file_spoken_quote);
        append(sentence, quote instanceof String ? (String) quote : null, join);
        // KHANDAQ (15.12.2026, inbox #171): whom a forwarded file came from, as over a forwarded text.
        final Object forward = v.root.getTag(R.id.air_file_spoken_forward);
        append(sentence, forward instanceof String ? (String) forward : null, join);
        append(sentence, spokenWhat(context, v, e), join);
        append(sentence, e.total > 0 ? AirByteSize.text(context, e.total) : null, join);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): a caption of ours that did not go with its file
        // is said with "not sent" as one, before the state of the file, and not again at the end.
        final String captionNotSent = ChatCaptionHelper.spokenNotSent(context, v.caption, join);
        append(sentence, captionNotSent, join);
        append(sentence, e.note, join);
        append(sentence, spokenState(context, e.status, e.note), join);
        final Object preview = v.root.getTag(R.id.air_file_spoken_preview);
        append(sentence, preview instanceof String ? (String) preview : null, join);
        if (captionNotSent == null)
        {
            if (visible(v.caption))
            {
                append(sentence, v.caption.getText(), join);
            }
        }
        v.container.setContentDescription(sentence.toString());
    }

    private static void append(final StringBuilder sentence, @Nullable final CharSequence part, final SpokenJoin join)
    {
        if (part == null || part.toString().trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            sentence.append(join.parts);
        }
        sentence.append(part);
    }

    // ---- the photo box ----

    /**
     * A photo or a video stands in a box of its own shape, on the still plate of its bubble, before its picture
     * comes: the shape is read once from the file's header (turned by its EXIF orientation) off the main
     * thread; until then, and for a video, the box has the usual shape of one. The bubble cuts its corners
     * (AirBubbleLayout).
     */
    /** The name a file to a person came with: its path's last part once it has one, else the first line of its row. */
    @Nullable
    static String directFileName(final Message m)
    {
        if (m.filename_fullpath != null && !m.filename_fullpath.isEmpty())
        {
            return new java.io.File(m.filename_fullpath).getName();
        }
        if (m.text == null)
        {
            return null;
        }
        final int end = m.text.indexOf('\n');
        return end < 0 ? m.text : m.text.substring(0, end);
    }

    /**
     * The tail of its BEGIN when it says what the name says (BeginTail.of checked it); null otherwise. KHANDAQ
     * (GRP-28, rule 5): a row that keeps its author's signature, only the tail of the hash it signed (BeginTail.drawn).
     */
    @Nullable
    private static BeginTail.Tail toldTail(final Entry e)
    {
        final BeginTail.Tail tail = (e.fileId != null && e.before != null) ? BeginTail.drawn(e.fileId, e.tailSha256)
                                                                           : null;
        return (tail != null && tail.kind == e.before) ? tail : null;
    }

    /**
     * The blurred posters drawn, by file id: one blur a poster, the oldest dropped. KHANDAQ (GRP-28, rule 5): each
     * with the poster it was made from, so a file whose entry is drawn with another poster (another tail) never shows
     * the blur of the first one.
     */
    private static final android.util.LruCache<String, Blurred> POSTERS = new android.util.LruCache<>(32);

    private static final class Blurred
    {
        final byte[] poster;
        final Bitmap drawn;

        Blurred(final byte[] poster, final Bitmap drawn)
        {
            this.poster = poster;
            this.drawn = drawn;
        }
    }

    /** Internal: its tests call it. */
    @Nullable
    static Bitmap posterOf(@Nullable final String fileId, final byte[] poster)
    {
        if (fileId == null)
        {
            return null;
        }
        final Blurred kept = POSTERS.get(fileId);
        if (kept != null && Arrays.equals(kept.poster, poster))
        {
            return kept.drawn;
        }
        final Bitmap drawn = BeginTailPictures.blurredPoster(poster);
        if (drawn != null)
        {
            POSTERS.put(fileId, new Blurred(poster, drawn));
        }
        return drawn;
    }

    /** The kind of a file of theirs before its bytes, by its name; null for a file. */
    @Nullable
    static LargeFileRules.TheirFileKind beforeBytes(@Nullable final CharSequence name)
    {
        final LargeFileRules.TheirFileKind kind = LargeFileRules.kindBeforeBytes(name == null ? null : name.toString());
        return kind == LargeFileRules.TheirFileKind.FILE ? null : kind;
    }

    /**
     * The box of one of theirs before its bytes: the plate, the mark of its kind, its first action on a tap. KHANDAQ
     * (task 24, D1, section 11.3): the poster the tail of its BEGIN sent stands blurred under the mark, in white; in
     * Khandaq Community only once it was tapped, as nothing of a file of another member shows there before.
     * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): the tap starts it (Accept, or Show in Khandaq
     * Community) or asks for it again (Download again); it never cancels, declines or pauses it, which the buttons of
     * its row do. It cancelled one under way, and one of a member that waited for its sender.
     */
    private static void showBefore(final Context context, final Views v, final Entry e)
    {
        final View preview = v.preview;
        final BeginTail.Tail tail = toldTail(e);
        final Bitmap poster = (tail != null && tail.poster != null && !(e.community && e.accept != null))
                              ? posterOf(e.fileId, tail.poster) : null;
        if (poster != null)
        {
            preview.setBackground(new BitmapDrawable(context.getResources(), poster));
        }
        else
        {
            preview.setBackgroundColor(AirUi.color(context, e.fill.plate));
        }
        if (preview instanceof ImageView)
        {
            final ImageView image = (ImageView) preview;
            image.setScaleType(ImageView.ScaleType.CENTER);
            image.setImageResource(e.before == LargeFileRules.TheirFileKind.VIDEO ? R.drawable.kq_ic_video
                                                                                  : R.drawable.kq_ic_image);
            ImageViewCompat.setImageTintList(image, ColorStateList.valueOf(
                    AirUi.color(context, poster != null ? R.color.kq_fixed_white : e.fill.meta)));
        }
        final View.OnClickListener first = e.accept != null ? e.accept : e.retry != null ? e.retry : asksAlone(e);
        preview.setOnClickListener(first);
        preview.setClickable(first != null);
        // KHANDAQ (accessibility A-02, docs/MEDIA-BOX.md section 7, rule 4): said by its kind, as once it is here;
        // TalkBack read it as a button with no name.
        preview.setContentDescription(context.getString(e.before == LargeFileRules.TheirFileKind.VIDEO
                                                        ? R.string.media_label_video : R.string.media_label_photo));
        // Its focus shows as on a picture that is here (rule 5).
        MediaTap.ring(preview);
        preview.setVisibility(View.VISIBLE);
    }

    /**
     * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a tap on the box of a video of theirs on its way
     * (under way, waiting for its connection or its sender, paused) asks for it alone, as on iOS: TalkBack hears once
     * it is here (TheirVideosAskedFor). Null for the box of a photo and of one that stopped.
     */
    @Nullable
    private static View.OnClickListener asksAlone(final Entry e)
    {
        return (e.before == LargeFileRules.TheirFileKind.VIDEO && e.state != State.FAILED)
               ? TheirVideosAskedFor.asking(TheirVideosAskedFor.keyOf(e.group, e.rowId), null) : null;
    }

    private static void box(final Views v, final Entry e)
    {
        final View preview = v.preview;
        if (preview == null)
        {
            return;
        }
        final AirEntryMetaLayout frame = v.frame;
        preview.setBackgroundColor(AirUi.color(preview.getContext(), e.fill.plate));
        if (preview instanceof ImageView)
        {
            ((ImageView) preview).setScaleType(ImageView.ScaleType.CENTER_CROP);
            // KHANDAQ (16.12.2026, the white bubble): the box before its bytes tints its mark (showBefore), and the
            // same row then shows the picture itself; the tint left on the view painted it over in one colour (white
            // over a poster) until the chat was opened again.
            ImageViewCompat.setImageTintList((ImageView) preview, null);
        }
        final String key = e.path == null ? "" : e.path;
        preview.setTag(R.id.air_file_aspect_key, key);
        final int[] known = key.isEmpty() ? null : ASPECTS.get(key);
        if (known != null)
        {
            size(frame, preview, known);
            return;
        }
        // KHANDAQ (inbox #177, docs/MEDIA-BOX.md): a video takes its own shape too, read from its header; it stood at
        // 16:9 whatever its shape, an upright one cut to a strip of its middle.
        final int[] kind = LargeFileRules.boxBeforeShape(e.video ? LargeFileRules.TheirFileKind.VIDEO
                                                                 : LargeFileRules.TheirFileKind.PHOTO);
        size(frame, preview, kind);
        if (key.isEmpty() || !READING.add(key))
        {
            return;
        }
        final Context app = preview.getContext().getApplicationContext();
        final boolean video = e.video;
        READER.execute(() -> {
            int[] read = null;
            try
            {
                read = video ? VideoPreview.uprightSize(app, key) : uprightSize(app, key);
            }
            finally
            {
                READING.remove(key);
            }
            ASPECTS.put(key, read != null ? read : kind);
            if (read != null)
            {
                final int[] found = read;
                MAIN.post(() -> {
                    if (key.equals(preview.getTag(R.id.air_file_aspect_key)) && visible(preview))
                    {
                        size(frame, preview, found);
                    }
                });
            }
        });
    }

    /**
     * KHANDAQ (QA live, F3): ChatFileBubbleHelper.ensureMediaPreviewFrame and
     * ChatTransferProgressHelper.wrapPreviewWithOverlay put the preview into id-less frames that stay
     * once made, and {@link #size} gives the outer one the box of the photo it held. Without a picture
     * the frames go with the preview: left visible they kept that box as a blank gap above a plain file.
     */
    private static void framesFollowPreview(@Nullable final View preview)
    {
        if (preview == null)
        {
            return;
        }
        final int shown = preview.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE;
        View child = preview;
        while (child.getParent() instanceof FrameLayout)
        {
            final View frame = (View) child.getParent();
            if (frame.getId() != View.NO_ID)
            {
                return;
            }
            if (frame.getVisibility() != shown)
            {
                frame.setVisibility(shown);
            }
            child = frame;
        }
    }

    /** The preview, or the outermost of the frames the video chrome and the transfer overlay put around it. */
    private static View boxOf(final View preview)
    {
        View box = preview;
        while (box.getParent() instanceof FrameLayout && ((View) box.getParent()).getId() == View.NO_ID)
        {
            box = (View) box.getParent();
        }
        return box;
    }

    /**
     * The box of a photo or a video of that shape, its width and its height as it shows (MediaBox, docs/MEDIA-BOX.md),
     * for the frame to fit into its bubble (AirEntryMetaLayout), which takes it down in proportion where the bubble is
     * narrower.
     */
    private static void size(@Nullable final AirEntryMetaLayout frame, final View preview, final int[] shape)
    {
        final View box = boxOf(preview);
        final float density = box.getContext().getResources().getDisplayMetrics().density;
        final int[] dp = MediaBox.box(shape[0], shape[1]);
        final int width = Math.max(1, Math.round(dp[0] * density));
        final int height = Math.max(1, Math.round(dp[1] * density));
        if (frame != null)
        {
            frame.setPicture(box, width, height);
        }
        // Whatever stands between the box and the picture is as large as the box.
        for (View inner = preview; inner != box; inner = (View) inner.getParent())
        {
            final ViewGroup.LayoutParams params = inner.getLayoutParams();
            if (params != null && (params.width != ViewGroup.LayoutParams.MATCH_PARENT
                                   || params.height != ViewGroup.LayoutParams.MATCH_PARENT))
            {
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.height = ViewGroup.LayoutParams.MATCH_PARENT;
                inner.setLayoutParams(params);
            }
        }
    }

    /**
     * The width and the height of the photo at {@code path} as it is shown, its EXIF turn applied, from its header;
     * null when the header cannot be read. KHANDAQ (task 14, part 2): the shape of a cell of an album as well
     * (MediaAlbumShapes). Reads the file: off the main thread.
     */
    @Nullable
    static int[] uprightSize(final Context context, final String path)
    {
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(context, path))
        {
            if (in == null)
            {
                return null;
            }
            BitmapFactory.decodeStream(in, null, bounds);
        }
        catch (Exception | OutOfMemoryError e)
        {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
        {
            return null;
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = open(context, path))
        {
            if (in != null)
            {
                orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                                                    ExifInterface.ORIENTATION_NORMAL);
            }
        }
        catch (Exception | OutOfMemoryError ignored)
        {
            // No orientation: as stored.
        }
        final boolean turned = orientation == ExifInterface.ORIENTATION_ROTATE_90
                               || orientation == ExifInterface.ORIENTATION_ROTATE_270
                               || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                               || orientation == ExifInterface.ORIENTATION_TRANSVERSE;
        return turned ? new int[]{bounds.outHeight, bounds.outWidth} : new int[]{bounds.outWidth, bounds.outHeight};
    }

    @Nullable
    private static InputStream open(final Context context, final String path) throws Exception
    {
        if (path.startsWith("content://"))
        {
            final InputStream in = context.getContentResolver().openInputStream(Uri.parse(path));
            return in == null ? null : new BufferedInputStream(in);
        }
        if (MainActivity.VFS_ENCRYPT && HelperFiletransfer.isIocipherVirtualPath(path))
        {
            return new BufferedInputStream(
                    new info.guardianproject.iocipher.FileInputStream(new info.guardianproject.iocipher.File(path)));
        }
        return new BufferedInputStream(new java.io.FileInputStream(path));
    }

    // ---- small things ----

    private static boolean visible(@Nullable final View view)
    {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    /** The full width the view is given and the height of what it holds; set only when it differs. */
    private static void matchColumn(final View view)
    {
        final ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && (params.width != ViewGroup.LayoutParams.MATCH_PARENT
                               || params.height != ViewGroup.LayoutParams.WRAP_CONTENT))
        {
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            view.setLayoutParams(params);
        }
    }

    private static void setTopMargin(@Nullable final View view, final int top)
    {
        if (view == null || !(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams))
        {
            return;
        }
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (params.topMargin != top)
        {
            params.topMargin = top;
            view.setLayoutParams(params);
        }
    }

    // ---- Not sent, told (accessibility A-06) ----

    /**
     * Whether ours of {@code e} turns Not sent now, from what its mark showed before on this screen
     * ({@link MarksShown}); it then holds what the mark shows now. Its Retry is made to mark the press first, as a
     * text's does: if it stays Not sent, that is told again. Theirs have no mark and tell nothing.
     */
    private static boolean notSentNow(final View root, final Entry e)
    {
        final MarksShown marks = e.outgoing ? MarksShown.of(root) : null;
        if (marks == null)
        {
            return false;
        }
        if (e.retry != null)
        {
            e.retry = marks.retryTold(e.group, e.rowId, e.retry);
        }
        return marks.turnsNotSent(e.group, e.rowId, e.status);
    }

    /**
     * KHANDAQ (accessibility A-06, WCAG 4.1.3, 22.12.2026): one of ours turned Not sent before the person's eyes: it is
     * told once, "not sent" and what it is, as a text of ours is (AirChatSpeech.notSent): the mark alone changed in
     * silence. Each of several that turn Not sent together is told on its own, as texts are.
     */
    static void tellNotSent(final View root, final CharSequence what)
    {
        AirChatSpeech.notSent(root, AirChatSpeech.notSentWords(root.getContext(), what));
    }

    /**
     * KHANDAQ (accessibility A-06, 22.12.2026): what the mark of each of our files showed on a screen, so one that
     * turns Not sent before the person's eyes is told once (AirTranscript.turnsNotSent, as for a text). A text's mark
     * keeps it on its row holder; a file's is kept by its screen and its message: a file to a person takes a holder of
     * another kind as its state changes (MessagelistAdapter.getItemViewType), and that holder never showed it. A
     * screen made again or a chat opened again starts with nothing kept: what turned Not sent while it was away tells
     * nothing, as for a text. Main thread.
     */
    static final class MarksShown
    {
        /** The files of a screen kept at most, of each kind; the oldest drawn goes first. */
        static final int KEPT = 512;
        private static final Map<Activity, MarksShown> SCREENS = new WeakHashMap<>();

        private final LruCache<Long, AirTranscript.MarkState> direct = new LruCache<>(KEPT);
        private final LruCache<Long, AirTranscript.MarkState> group = new LruCache<>(KEPT);

        /** The marks of the screen {@code root} stands on; null for a view on no screen. */
        @Nullable
        static MarksShown of(@Nullable final View root)
        {
            final Activity screen = (root == null) ? null : AirSheet.activityOf(root.getContext());
            if (screen == null)
            {
                return null;
            }
            MarksShown marks = SCREENS.get(screen);
            if (marks == null)
            {
                marks = new MarksShown();
                SCREENS.put(screen, marks);
            }
            return marks;
        }

        /** Whether the file {@code rowId} turns Not sent now; it then holds {@code status} as shown. */
        boolean turnsNotSent(final boolean inGroup, final long rowId, final AirConversationModel.EntryStatus status)
        {
            final LruCache<Long, AirTranscript.MarkState> kept = inGroup ? group : direct;
            final boolean notSent = AirTranscript.turnsNotSent(kept.get(rowId), rowId, status);
            kept.put(rowId, new AirTranscript.MarkState(rowId, status));
            return notSent;
        }

        /**
         * {@code retry} that marks the press first: Not sent, and its Retry pressed since. A circle's tile presses it
         * with no view.
         */
        View.OnClickListener retryTold(final boolean inGroup, final long rowId, final View.OnClickListener retry)
        {
            return view -> {
                final LruCache<Long, AirTranscript.MarkState> kept = inGroup ? group : direct;
                final AirTranscript.MarkState shown = kept.get(rowId);
                if (shown != null && shown.status == AirConversationModel.EntryStatus.FAILED)
                {
                    kept.put(rowId, new AirTranscript.MarkState(rowId, AirConversationModel.EntryStatus.FAILED, true));
                }
                retry.onClick(view);
            };
        }
    }

    /** What an entry says, worked out from the message and its transfer. */
    private static final class Entry
    {
        State state = State.DONE;
        /**
         * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the id of a group file, by which the tail of its
         * BEGIN is kept (BeginTail.theirs), and whether its group is Khandaq Community; null and false for a person's.
         */
        @Nullable
        String fileId;
        /**
         * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the hash of the tail its author
         * signed, of a member's row that keeps the signature, which is drawn only with a tail of that hash; null for
         * the rest.
         */
        @Nullable
        String tailSha256;
        boolean community;
        boolean outgoing;
        /** The colours of its bubble. */
        AirBubbleFill fill = AirBubbleFill.OTHER;
        /** An audio file the voice player plays (any audio/*). */
        boolean voice;
        /** A voice note by the rule of its name (HelperFiletransfer.isVoiceMessage), not any audio. */
        boolean voiceNote;
        boolean video;
        /** A photo or a video: shown in the box. */
        boolean picture;
        /**
         * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs whose bytes are not here,
         * by its name: its box stands on the plate with a mark, and a tap does its first action; null for the rest.
         */
        @Nullable
        LargeFileRules.TheirFileKind before;
        /** The name it came with, which says its kind before its bytes (name is what the row shows). */
        @Nullable
        String fileName;
        long total;
        long done;
        CharSequence name = "";
        /** KHANDAQ (MSG-13): the name a search finds it by (HelperFiletransfer.outgoingFileName); null for none. */
        @Nullable
        String searchName;
        @Nullable
        String path;
        @Nullable
        CharSequence note;
        boolean noteDanger;
        boolean bar;
        /** Under way, its speed measured (sayLeft): otherwise its pass in TransferRates ends. */
        boolean measured;
        @Nullable
        View.OnClickListener accept;
        @Nullable
        View.OnClickListener decline;
        @Nullable
        View.OnClickListener cancel;
        @Nullable
        View.OnClickListener retry;
        @Nullable
        View.OnClickListener save;
        @Nullable
        View.OnClickListener share;
        AirConversationModel.EntryStatus status = AirConversationModel.EntryStatus.NONE;
        /** KHANDAQ (task 26): a circle, with the length its tag says; null for any other file. */
        @Nullable
        VideoMessages.Shown circle;
        boolean group;
        long rowId = -1L;
        boolean storageFramework;
    }

    /** The transfer helper's last reading of a group's file, kept on the row for the frame after it. */
    private static final class GroupStamp
    {
        final long messageId;
        final ChatTransferProgressHelper.Snapshot snap;

        GroupStamp(final long messageId, final ChatTransferProgressHelper.Snapshot snap)
        {
            this.messageId = messageId;
            this.snap = snap;
        }
    }

    private static final class Views
    {
        final View root;
        @Nullable
        final View container;
        @Nullable
        final TextView time;
        /** KHANDAQ (task 24): "edited" before the time, for an edited caption (ChatCaptionHelper.show_caption). */
        @Nullable
        final TextView edited;
        @Nullable
        final View dayRow;
        @Nullable
        final TextView dayLabel;
        @Nullable
        final TextView author;
        /** The row of the bubble, the container again. */
        @Nullable
        final AirBubbleRow bubbleRow;
        @Nullable
        final TextView peerName;
        @Nullable
        final View fileRow;
        @Nullable
        final ViewGroup bubble;
        @Nullable
        final ImageView mark;
        /** KHANDAQ (owner, 28.11.2026): the content and its meta, the time and our mark. */
        @Nullable
        final AirEntryMetaLayout frame;
        /** The length of a video, over the start of its top. */
        @Nullable
        final TextView length;
        @Nullable
        final View previewContainer;
        @Nullable
        final View preview;
        @Nullable
        final View player;
        @Nullable
        final TextView caption;
        @Nullable
        final View row;
        @Nullable
        final View head;
        @Nullable
        final ImageView icon;
        @Nullable
        final TextView name;
        @Nullable
        final TextView size;
        @Nullable
        final ProgressBar bar;
        @Nullable
        final TextView note;
        @Nullable
        final View actions;
        @Nullable
        final TextView accept;
        @Nullable
        final TextView retry;
        @Nullable
        final TextView decline;
        @Nullable
        final TextView cancel;
        @Nullable
        final TextView save;
        @Nullable
        final TextView share;

        Views(final View root)
        {
            this.root = root;
            container = root.findViewById(R.id.layout_message_container);
            time = root.findViewById(R.id.date_time);
            edited = root.findViewById(R.id.air_entry_edited);
            dayRow = root.findViewById(R.id.message_text_date);
            dayLabel = root.findViewById(R.id.message_text_date_string);
            author = root.findViewById(R.id.air_file_author);
            bubbleRow = AirBubbleRow.of(root);
            peerName = root.findViewById(R.id.peer_name_text);
            fileRow = root.findViewById(R.id.air_file_row);
            ViewGroup found = root.findViewById(R.id.ft_incoming_rounded_bg);
            if (found == null)
            {
                found = root.findViewById(R.id.ft_outgoing_rounded_bg);
            }
            if (found == null)
            {
                found = root.findViewById(R.id.m_container);
            }
            bubble = found;
            mark = root.findViewById(R.id.m_icon);
            frame = root.findViewById(R.id.air_file_frame);
            length = root.findViewById(R.id.air_media_length);
            previewContainer = root.findViewById(R.id.ft_preview_container);
            preview = root.findViewById(R.id.ft_preview_image);
            player = root.findViewById(R.id.ft_audio_player);
            caption = root.findViewById(R.id.ft_caption_text);
            row = root.findViewById(R.id.ft_file_attachment_row);
            head = root.findViewById(R.id.air_file_head);
            icon = root.findViewById(R.id.ft_file_icon);
            name = root.findViewById(R.id.ft_file_name);
            size = root.findViewById(R.id.ft_file_size);
            bar = root.findViewById(R.id.ft_file_progress);
            note = root.findViewById(R.id.ft_file_progress_detail);
            actions = root.findViewById(R.id.air_file_actions);
            accept = root.findViewById(R.id.air_file_accept);
            retry = root.findViewById(R.id.air_file_retry);
            decline = root.findViewById(R.id.air_file_decline);
            cancel = root.findViewById(R.id.air_file_cancel);
            save = root.findViewById(R.id.air_file_save);
            share = root.findViewById(R.id.air_file_share);
        }
    }
}
