package com.zoffcc.applications.trifa;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (inbox #122): what Send of a forward does (docs/DESIGN-forward-multi.md, section 5): the messages are read
 * again, each chat chosen gets the comment first and then every message as a message of its own, in the order of the
 * log, through the send path of that chat: a text under its forward header, a file as a new transfer of the same bytes
 * under its name, an album as one album with a new id and its caption. One chat that fails does not stop the others.
 */
final class AirForwardSend
{
    private static final String TAG = "trifa.AirForwardSend";

    private AirForwardSend()
    {
    }

    /** One message of a forward as it was chosen in the chat: a row, or the rows of an album. */
    static final class Pick
    {
        /** The row; of an album, the row of its first item. */
        final long id;
        /** The rows of the items of an album, in their order, or null for a row of its own. */
        @Nullable
        final List<Long> albumItems;
        /** Which items of the album are videos (its plan says so). */
        @Nullable
        final List<Boolean> albumVideos;
        /** The caption of the album as the chat shows it, or null. */
        @Nullable
        final String albumCaption;
        /**
         * KHANDAQ (inbox #153): the caption the chat shows under a photo or a video of its own, or null: it goes with its
         * picture (docs/DESIGN-forward-multi.md section 5).
         */
        @Nullable
        final String caption;
        /**
         * KHANDAQ (15.12.2026, inbox #171): the row of the line a file or an album came with here, or null for none: a
         * forward of it goes on under the header its row writes (docs/DESIGN-forward-multi.md 5.1).
         */
        @Nullable
        final Long line;

        private Pick(final long id, @Nullable final List<Long> albumItems, @Nullable final List<Boolean> albumVideos,
                     @Nullable final String albumCaption, @Nullable final String caption, @Nullable final Long line)
        {
            this.id = id;
            this.albumItems = albumItems;
            this.albumVideos = albumVideos;
            this.albumCaption = albumCaption;
            this.caption = caption;
            this.line = line;
        }

        static Pick row(final long id)
        {
            return new Pick(id, null, null, null, null, null);
        }

        /** KHANDAQ (inbox #153): a photo or a video and the caption the chat shows under it (null for none). */
        static Pick picture(final long id, @Nullable final String caption)
        {
            return picture(id, caption, null);
        }

        /** KHANDAQ (inbox #171): a file, its caption and the row of the line it came with (null for none). */
        static Pick picture(final long id, @Nullable final String caption, @Nullable final Long line)
        {
            return new Pick(id, null, null, null, caption, line);
        }

        static Pick album(final List<Long> items, final List<Boolean> videos, @Nullable final String caption)
        {
            return album(items, videos, caption, null);
        }

        /** KHANDAQ (inbox #171): an album, its caption and the row of its line, its caption row (null for none). */
        static Pick album(final List<Long> items, final List<Boolean> videos, @Nullable final String caption,
                          @Nullable final Long line)
        {
            return new Pick(items.get(0), Collections.unmodifiableList(new ArrayList<>(items)),
                            Collections.unmodifiableList(new ArrayList<>(videos)), caption, null, line);
        }
    }

    /** What a forward takes from the chat it starts in. */
    static final class Source
    {
        /** Rows of a group (GroupMessage); else of a person or of Saved Messages (Message). */
        final boolean group;
        /** The messages, in the order of the log. */
        final List<Pick> picks;
        /** The group of a private message among them, as its row of the list ("g:" + id), or null. */
        @Nullable
        final String privateOf;
        /**
         * A file among them is not on this device yet (still coming, not accepted, deleted from the disk): nothing is
         * forwarded, and the person is told why (section 3).
         */
        final boolean filesAway;

        Source(final boolean group, final List<Pick> picks, @Nullable final String privateOf)
        {
            this(group, picks, privateOf, false);
        }

        private Source(final boolean group, final List<Pick> picks, @Nullable final String privateOf,
                       final boolean filesAway)
        {
            this.group = group;
            this.picks = Collections.unmodifiableList(new ArrayList<>(picks));
            this.privateOf = privateOf;
            this.filesAway = filesAway;
        }

        static Source filesAway(final boolean group)
        {
            return new Source(group, Collections.<Pick>emptyList(), null, true);
        }

        boolean isEmpty()
        {
            return picks.isEmpty();
        }
    }

    /** A message as Send found it: its words written for Saved Messages and for people, or its files. */
    static final class Ready
    {
        final AirForwardTargets.Fact.Kind kind;
        final boolean gone;
        final String toSaved;
        final String toPeople;
        final List<File> files;
        final List<String> names;
        final List<Boolean> videos;
        @Nullable
        final String caption;
        /** KHANDAQ (task 26): the tag of a circle, whose forward is a new circle of its length and side; else null. */
        @Nullable
        VideoMessages.Tag circle;
        /**
         * KHANDAQ (MED-25): a file shared into Khandaq as a photo or a video, whatever its name says: it goes as media
         * (docs/MEDIA-METADATA.md section 1).
         */
        boolean sharedMedia;
        /**
         * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a file or an album goes with,
         * into Saved Messages and to people: a header and the words of its caption; null for none (a file of our own
         * into Saved Messages, a file shared from another app), when it goes with its caption as before.
         */
        @Nullable
        String lineToSaved;
        @Nullable
        String lineToPeople;

        Ready(final AirForwardTargets.Fact.Kind kind, final boolean gone, final String toSaved, final String toPeople,
              final List<File> files, final List<String> names, final List<Boolean> videos,
              @Nullable final String caption)
        {
            this.kind = kind;
            this.gone = gone;
            this.toSaved = (toSaved == null) ? "" : toSaved;
            this.toPeople = (toPeople == null) ? "" : toPeople;
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
            this.names = Collections.unmodifiableList(new ArrayList<>(names));
            this.videos = Collections.unmodifiableList(new ArrayList<>(videos));
            this.caption = caption;
        }

        static Ready text(final AirForwardTargets.Fact.Kind kind, final String toSaved, final String toPeople)
        {
            return new Ready(kind, false, toSaved, toPeople, Collections.<File>emptyList(),
                             Collections.<String>emptyList(), Collections.<Boolean>emptyList(), null);
        }

        static Ready file(final File file, final String name)
        {
            return file(file, name, null);
        }

        /** KHANDAQ (inbox #153): a photo or a video and its caption (null for none), which goes right after it. */
        static Ready file(final File file, final String name, @Nullable final String caption)
        {
            return new Ready(AirForwardTargets.Fact.Kind.FILE, false, "", "", Collections.singletonList(file),
                             Collections.singletonList(name), Collections.singletonList(false), caption);
        }

        static Ready album(final List<File> files, final List<String> names, final List<Boolean> videos,
                           @Nullable final String caption)
        {
            return new Ready(AirForwardTargets.Fact.Kind.ALBUM, false, "", "", files, names, videos, caption);
        }

        static Ready gone(final AirForwardTargets.Fact.Kind kind)
        {
            return new Ready(kind, true, "", "", Collections.<File>emptyList(), Collections.<String>emptyList(),
                             Collections.<Boolean>emptyList(), null);
        }

        AirForwardTargets.Fact fact()
        {
            return new AirForwardTargets.Fact(kind, gone);
        }
    }

    /**
     * What Forward takes from the chat on screen: the messages {@code ids} (of a group, or of a person or Saved
     * Messages), in the order of the log, each a text, a location, a file or a voice note, and an album whole with its
     * caption however many of its rows were chosen. A call's line and the old kinds are left out. A file that is not
     * here yet makes it {@link Source#filesAway}. Main thread: the albums are those of the chat on screen.
     */
    static Source sourceOf(final Context context, final boolean group, final java.util.Collection<Long> ids)
    {
        final List<Long> sorted = new ArrayList<>(ids);
        Collections.sort(sorted);
        final java.util.Set<Long> taken = new java.util.HashSet<>();
        final List<Pick> picks = new ArrayList<>();
        String privateOf = null;
        // KHANDAQ (inbox #153): the caption of a photo or a video chosen goes with it, never as a text of its own.
        final Map<Long, String> captions = new java.util.HashMap<>();
        // KHANDAQ (15.12.2026, inbox #171): so does the line a file came with, the words of a picture's its caption.
        final Map<Long, Long> lines = new java.util.HashMap<>();
        for (final Long id : sorted)
        {
            final Object file = (id == null) ? null : row(id, group);
            final Object caption = captionRow(context, group, file);
            if (caption != null)
            {
                captions.put(id, MediaAlbumUi.shownText(context, caption));
                taken.add(idOf(caption));
            }
            final long line = (file == null) ? -1L : ForwardLineUi.lineIdOf(group, id);
            if (line >= 0L)
            {
                lines.put(id, line);
                taken.add(line);
                final Object kept = ForwardLineUi.isPicture(file) ? row(line, group) : null;
                final String words = (kept == null) ? null : MediaAlbumUi.shownText(context, kept);
                if (words != null)
                {
                    captions.put(id, words);
                }
            }
        }
        for (final Long id : sorted)
        {
            if ((id == null) || !taken.add(id))
            {
                continue;
            }
            final MediaAlbumUi.Album album = MediaAlbumUi.albumOf(group, id);
            if (album != null)
            {
                taken.addAll(album.rowIds());
                final Pick pick = MediaAlbumActions.forwardPick(context, album);
                if (pick == null)
                {
                    return Source.filesAway(group);
                }
                picks.add(pick);
                final List<Object> rows = album.present();
                privateOf = (privateOf != null) ? privateOf : privateGroupOf(rows.isEmpty() ? null : rows.get(0));
                continue;
            }
            final Object row = row(id, group);
            if (row instanceof Message)
            {
                final Message m = (Message) row;
                if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                {
                    if (!MediaAlbumUi.Cell.hereDirect(m))
                    {
                        return Source.filesAway(group);
                    }
                    picks.add(Pick.picture(id, captions.get(id), lines.get(id)));
                }
                else if ((m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value) && !HelperMessageEdit.isLocalCallLogRow(m)
                         && !AutoDeleteFriend.isLine(m))
                {
                    picks.add(Pick.row(id));
                }
            }
            else if (row instanceof GroupMessage)
            {
                final GroupMessage g = (GroupMessage) row;
                if (g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                {
                    if (!MediaAlbumUi.Cell.hereGroup(g))
                    {
                        return Source.filesAway(group);
                    }
                    picks.add(Pick.picture(id, captions.get(id), lines.get(id)));
                }
                else if (g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                {
                    picks.add(Pick.row(id));
                }
                else
                {
                    continue;
                }
                privateOf = (privateOf != null) ? privateOf : privateGroupOf(g);
            }
        }
        return new Source(group, picks, privateOf);
    }

    /**
     * KHANDAQ (inbox #153): the row of the caption the chat on screen shows under the photo or the video {@code file}
     * (ChatCaptionHelper, by the adapter that draws it); null for none, for any other row and for a chat not on screen.
     * An album's caption is the album's (MediaAlbumUi), taken with it.
     */
    @Nullable
    private static Object captionRow(final Context context, final boolean group, @Nullable final Object file)
    {
        if (file instanceof GroupMessage)
        {
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            return ((log == null) || (log.adapter == null) || (MediaAlbumUi.albumOf(true, ((GroupMessage) file).id) != null))
                   ? null : log.adapter.captionOf((GroupMessage) file);
        }
        if (file instanceof Message)
        {
            final MessageListFragment log = MainActivity.message_list_fragment;
            return ((log == null) || (log.adapter == null) || (MediaAlbumUi.albumOf(false, ((Message) file).id) != null))
                   ? null : log.adapter.captionOf((Message) file);
        }
        return null;
    }

    private static long idOf(final Object row)
    {
        return (row instanceof Message) ? ((Message) row).id : ((GroupMessage) row).id;
    }

    /** The row of the group a private message of it was written in ("g:" + id); null for any other row. */
    @Nullable
    private static String privateGroupOf(@Nullable final Object row)
    {
        if (!(row instanceof GroupMessage) || (((GroupMessage) row).private_message == 0))
        {
            return null;
        }
        return AirRepository.GROUP_PREFIX + ((GroupMessage) row).group_identifier;
    }

    /** One message as a chat takes it: a text, a file, or the files of an album and its caption. */
    static final class Piece
    {
        enum Kind
        {
            TEXT,
            FILE,
            ALBUM
        }

        final Kind kind;
        /** The text to send; the caption of an album ("" for none). */
        final String text;
        final List<File> files;
        final List<String> names;
        final List<Boolean> videos;
        /** KHANDAQ (task 26): the tag of a circle forwarded; null for anything else. */
        @Nullable
        VideoMessages.Tag circle;
        /**
         * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): a file that came as a file (no photo, video or circle by
         * its name, not shared as one) is forwarded as a file, byte for byte; anything else goes as media.
         */
        boolean asFile;
        /**
         * KHANDAQ (15.12.2026, inbox #171): the line this chat gets with a file or an album, its header and the words
         * of its caption, tied to it by its id ({@link #going}); null for none, when its caption goes as before.
         */
        @Nullable
        String line;

        Piece(final Kind kind, final String text, final List<File> files, final List<String> names,
              final List<Boolean> videos)
        {
            this.kind = kind;
            this.text = (text == null) ? "" : text;
            this.files = files;
            this.names = names;
            this.videos = videos;
        }

        @Override
        public String toString()
        {
            return kind + (text.isEmpty() ? "" : " " + text) + (files.isEmpty() ? "" : " " + names)
                   + ((line == null) ? "" : " line " + line.replace('\n', '|'));
        }
    }

    /** The send path of the chats: the app's, or one that records what it is handed. */
    interface Sink
    {
        /**
         * Hands {@code chat} its pieces, which it sends in that chat's own way, and says what came of it: whether
         * something went, and why something did not, in the words of that chat.
         */
        AirForwardTargets.Outcome take(AirForwardTargets.Chat chat, List<Piece> pieces);
    }

    /**
     * KHANDAQ (task 26): a circle forwarded goes as a new circle, a new tag of its length and its side for each chat
     * (docs/VIDEO-MESSAGES.md section 3), handed to the row as an album's item is (MediaAlbumSend.writing); null for any
     * other file.
     */
    @Nullable
    static MediaAlbum.Plan circlePlan(final Piece piece)
    {
        if ((piece.kind != Piece.Kind.FILE) || (piece.circle == null) || (piece.files.size() != 1))
        {
            return null;
        }
        final String tag = VideoMessages.newTagHex(CIRCLE_RANDOM, piece.circle.durationMs, piece.circle.side);
        return new MediaAlbum.Plan("", 1, 1, false, Collections.singletonList(tag), null,
                                   Collections.singletonList(piece.names.get(0)));
    }

    private static final java.security.SecureRandom CIRCLE_RANDOM = new java.security.SecureRandom();

    /** What a file or an album goes with: the plan of its ids (null for files of their own) and the text after it. */
    static final class Going
    {
        @Nullable
        final MediaAlbum.Plan plan;
        @Nullable
        final String text;

        Going(@Nullable final MediaAlbum.Plan plan, @Nullable final String text)
        {
            this.plan = plan;
            this.text = text;
        }
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): what a file or an album goes with: with
     * its line, a single file takes the forward tag of a new forward id and its line the tag of the line; a circle a
     * new circle tag that says so, with that forward id; an album the tags of a new album, each saying it was
     * forwarded, its caption its line. Without one, as before: its own plan and its caption. {@code whole}: every
     * file of it goes (an album with an item over the limit goes as files of their own, its text after them).
     */
    static Going going(final Piece piece, final boolean whole)
    {
        final String line = piece.line;
        if (piece.kind == Piece.Kind.ALBUM)
        {
            final String caption = (line != null) ? line : captionOf(piece);
            if (!whole)
            {
                return new Going(null, caption);
            }
            final MediaAlbum.Plan plan = MediaAlbumSend.planForNames(piece.names, piece.videos, caption);
            return new Going(((line == null) || (plan == null)) ? plan : forwarded(plan), caption);
        }
        final MediaAlbum.Plan circle = circlePlan(piece);
        if ((line == null) || (piece.files.size() != 1))
        {
            return new Going(circle, captionOf(piece));
        }
        final byte[] forwardId = ForwardLine.newForwardId();
        // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the line wakes nobody; the wake of its file carries it.
        ForwardLine.keepLine(forwardId, line);
        final String file = (circle != null) ? ForwardLine.forwardedCircle(circle.itemIds.get(0), forwardId)
                                             : ForwardLine.tag(forwardId, ForwardLine.FILE);
        return new Going(new MediaAlbum.Plan("", 1, (circle != null) ? 1 : 0, true, Collections.singletonList(file),
                                             ForwardLine.tag(forwardId, ForwardLine.LINE),
                                             Collections.singletonList(piece.names.get(0))), line);
    }

    /** The album {@code plan} forwarded: each of its tags says so (flags bit 1), its caption its line. */
    private static MediaAlbum.Plan forwarded(final MediaAlbum.Plan plan)
    {
        final List<String> items = new ArrayList<>(plan.itemIds.size());
        for (final String item : plan.itemIds)
        {
            items.add(ForwardLine.forwardedAlbum(item));
        }
        return new MediaAlbum.Plan(plan.albumId, plan.count, plan.videos, true, items,
                                   ForwardLine.forwardedAlbum(plan.captionId), plan.names);
    }

    /**
     * The caption that goes with a piece: an album's, and (inbox #153) a photo's or a video's, sent right after its file
     * as the chat's own Send of a picture with a caption sends it; null for none and for anything else.
     */
    @Nullable
    static String captionOf(final Piece piece)
    {
        final String caption = piece.text.trim();
        final boolean pictures = (piece.kind == Piece.Kind.ALBUM)
                                 || ((piece.kind == Piece.Kind.FILE) && (piece.circle == null) && !piece.asFile);
        return (pictures && !caption.isEmpty()) ? caption : null;
    }

    /** The pieces of one chat: the comment as it is, a text as written for that chat, a file and an album as they are. */
    static List<Piece> pieces(final AirForwardTargets.ChatPlan chat, final List<Ready> ready)
    {
        return pieces(chat, ready, false);
    }

    /** As above; {@code saved}, the chat is Saved Messages, which take the line a file has there (inbox #171). */
    static List<Piece> pieces(final AirForwardTargets.ChatPlan chat, final List<Ready> ready, final boolean saved)
    {
        final List<Piece> pieces = new ArrayList<>();
        for (final AirForwardTargets.Send send : chat.sends)
        {
            switch (send.kind)
            {
                case COMMENT:
                    pieces.add(new Piece(Piece.Kind.TEXT, send.words, Collections.<File>emptyList(),
                                         Collections.<String>emptyList(), Collections.<Boolean>emptyList()));
                    break;
                case TEXT:
                {
                    final Ready message = ready.get(send.message);
                    final String words = send.toSaved ? message.toSaved : message.toPeople;
                    if (!words.trim().isEmpty())
                    {
                        pieces.add(new Piece(Piece.Kind.TEXT, words, Collections.<File>emptyList(),
                                             Collections.<String>emptyList(), Collections.<Boolean>emptyList()));
                    }
                    break;
                }
                case FILE:
                {
                    final Ready message = ready.get(send.message);
                    // KHANDAQ (inbox #153): a photo or a video with its caption, which goes right after it.
                    final Piece file = new Piece(Piece.Kind.FILE, (message.caption == null) ? "" : message.caption,
                                                 message.files, message.names, message.videos);
                    file.circle = message.circle;
                    file.asFile = (message.circle == null) && !message.sharedMedia && !message.names.isEmpty()
                                  && (LargeFileRules.kindBeforeBytes(message.names.get(0))
                                      == LargeFileRules.TheirFileKind.FILE);
                    file.line = saved ? message.lineToSaved : message.lineToPeople;
                    pieces.add(file);
                    break;
                }
                case ALBUM:
                default:
                {
                    final Ready message = ready.get(send.message);
                    final Piece album = new Piece(Piece.Kind.ALBUM, message.caption, message.files, message.names,
                                                  message.videos);
                    album.line = saved ? message.lineToSaved : message.lineToPeople;
                    pieces.add(album);
                    break;
                }
            }
        }
        return pieces;
    }

    /**
     * Hands each chat of {@code plan} its pieces through {@code sink}; the outcomes in the order sent. A chat the sink
     * throws on took nothing, and the others still get theirs.
     */
    static List<AirForwardTargets.Outcome> each(final AirForwardTargets.Plan plan,
                                                final Map<String, AirForwardTargets.Chat> chats,
                                                final List<Ready> ready, final String failed, final Sink sink)
    {
        final List<AirForwardTargets.Outcome> outcomes = new ArrayList<>();
        for (final AirForwardTargets.ChatPlan one : plan.chats)
        {
            final AirForwardTargets.Chat chat = chats.get(one.id);
            if (chat == null)
            {
                continue;
            }
            AirForwardTargets.Outcome outcome;
            try
            {
                outcome = sink.take(chat, pieces(one, ready, chat.kind == AirForwardTargets.Kind.SAVED));
            }
            catch (Exception e)
            {
                Log.i(TAG, "each:EE:" + e.getMessage());
                outcome = new AirForwardTargets.Outcome(chat.id, chat.title, false, failed);
            }
            outcomes.add(new AirForwardTargets.Outcome(chat.id, chat.title, outcome.went, outcome.refusal));
        }
        return outcomes;
    }

    /**
     * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): how a group is handed what a forward sends it: a text,
     * after what it was handed before; the files of a piece with their text after them, its line or its caption
     * ({@link #going}), and {@code released} run once that text went, or once the files are staged when it has none.
     */
    interface GroupWire
    {
        void text(String text);

        void media(Piece piece, List<Uri> uris, Going going, Runnable released);
    }

    /** A piece a group takes, with those of its files that go there (none for a text). */
    static final class GroupSend
    {
        final Piece piece;
        final List<Uri> uris;

        GroupSend(final Piece piece, final List<Uri> uris)
        {
            this.piece = piece;
            this.uris = uris;
        }
    }

    /**
     * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): hands a group the pieces of a forward one after another:
     * a text, then the next at once; a file or an album, then the next once its line or caption went. In a group a text
     * has no id that ties it to its file: the first text of ours after a file's offer is its line, and nothing else of
     * ours may go between the two. Every piece went at once before, and another file's offer, or a forwarded text, went
     * between a file and its line. {@code next} runs each next piece, on the thread the first ran on.
     */
    static void toGroupInOrder(final List<GroupSend> sends, final GroupWire wire, final Executor next)
    {
        handFrom(sends, 0, wire, next);
    }

    private static void handFrom(final List<GroupSend> sends, final int index, final GroupWire wire,
                                 final Executor next)
    {
        if (index >= sends.size())
        {
            return;
        }
        final AtomicBoolean handed = new AtomicBoolean(false);
        final Runnable onward = () -> {
            if (handed.compareAndSet(false, true))
            {
                next.execute(() -> handFrom(sends, index + 1, wire, next));
            }
        };
        final GroupSend send = sends.get(index);
        try
        {
            if (send.piece.kind == Piece.Kind.TEXT)
            {
                wire.text(send.piece.text);
                onward.run();
                return;
            }
            wire.media(send.piece, send.uris, going(send.piece, send.uris.size() == send.piece.files.size()), onward);
        }
        catch (Exception e)
        {
            Log.i(TAG, "toGroupInOrder:EE:" + e.getMessage());
            onward.run();
        }
    }

    // ---- the app ----

    /**
     * Send: reads the messages of {@code source} again off the main thread (a file out of the encrypted store is copied
     * once, for every chat), then sends to each chat of {@code chosen}, in the order they were marked, on the main
     * thread, and tells the person what came of it (AirForwardPicker.told). Main thread.
     */
    static void send(final Context context, final Source source, final List<AirForwardTargets.Chat> chosen,
                     final String comment)
    {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final Thread read = new Thread(() -> {
            final List<Ready> ready = new ArrayList<>();
            for (final Pick pick : source.picks)
            {
                ready.add(readyOf(app, pick, source.group));
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): the topics chosen, read here, off the main thread,
            // once the messages are read: one closed to us since it was chosen takes nothing (AppSink.toGroup).
            final Set<String> closed = closedPlaces(chosen);
            main.post(() -> sendReady(context, ready, chosen, comment, closed, null));
        }, "khandaq-forward");
        read.setDaemon(true);
        read.start();
    }

    /**
     * KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md 2.2, version 2): Save to Saved Messages of the menu of a message: what
     * Send of the picker would keep in Saved Messages alone, without the picker, and the person stays in the chat. The
     * messages are read again off the main thread as Send reads them, kept by the send path of Saved Messages
     * ({@link AppSink}), and a toast says that they are saved, or, in the words of Forward, that a message deleted
     * meanwhile was not or that a file is not here. Nothing goes over the wire and no sound plays. Main thread.
     */
    static void saveToSaved(final Context context, @Nullable final Source source)
    {
        if ((context == null) || (source == null))
        {
            return;
        }
        if (source.filesAway)
        {
            HelperGeneric.display_toast(context.getString(R.string.air_forward_files_away), false, 300);
            return;
        }
        if (source.isEmpty())
        {
            return;
        }
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final Thread read = new Thread(() -> {
            final List<Ready> ready = new ArrayList<>();
            for (final Pick pick : source.picks)
            {
                ready.add(readyOf(app, pick, source.group));
            }
            main.post(() -> keepInSaved(app, ready));
        }, "khandaq-save-to-saved");
        read.setDaemon(true);
        read.start();
    }

    /** Save to Saved Messages once its messages are read: kept as Send keeps them there, and the toast. Main thread. */
    private static void keepInSaved(final Context app, final List<Ready> ready)
    {
        final AirForwardTargets.Chat saved = new AirForwardTargets.Chat(
                AirRepository.SAVED_ID, AirForwardTargets.Kind.SAVED, app.getString(R.string.favorites_chat_title),
                false, 0, 0L, "", AirForwardTargets.Gone.NONE, null);
        final List<AirForwardTargets.Fact> facts = new ArrayList<>();
        for (final Ready one : ready)
        {
            facts.add(one.fact());
        }
        final AirForwardTargets.Plan plan = AirForwardTargets.plan(Collections.singletonList(saved), facts, null);
        final List<AirForwardTargets.Outcome> outcomes = each(plan, Collections.singletonMap(saved.id, saved), ready,
                                                              app.getString(R.string.dm_send_failed_not_ready),
                                                              new AppSink(app));
        // The one chat took something: it would open after a Forward; here the toast says it is saved, over what
        // Forward says of a message deleted meanwhile or of a copy that failed.
        final AirForwardTargets.Result result = AirForwardTargets.result(outcomes, plan.deleted);
        final String more = AirForwardPicker.toastText(app, result.lines);
        final String words = (result.open == null) ? more
                             : app.getString(R.string.air_msg_saved_to_saved) + (more.isEmpty() ? "" : "\n" + more);
        if (!words.isEmpty())
        {
            // SEC-01 (docs/DESIGN-spaces.md 7.1): it can come after a lock did; it waits for it to go.
            HelperGeneric.display_toast(words, false, 300, ToastGate.Keep.UNTIL_UNLOCK);
        }
    }

    /**
     * KHANDAQ (inbox #122, section 7): what a share from another app sends, read already (texts, or files copied into
     * the app while the share could read them), to each chat chosen as a forward sends it. KHANDAQ (GRP-16, rule 60):
     * {@code closed}, the chats whose topic was read closed to us off the main thread (closedPlaces), take nothing.
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): {@code done} runs once what came of it is told
     * (AirForwardPicker.told); the words of the sheet that stands then, null for none. Main thread.
     */
    @Nullable
    static String sendReady(final Context context, final List<Ready> ready, final List<AirForwardTargets.Chat> chosen,
                            final String comment, final Set<String> closed, @Nullable final Runnable done)
    {
        final List<AirForwardTargets.Fact> facts = new ArrayList<>();
        for (final Ready one : ready)
        {
            facts.add(one.fact());
        }
        final AirForwardTargets.Plan plan = AirForwardTargets.plan(chosen, facts, comment);
        final Map<String, AirForwardTargets.Chat> byId = new java.util.HashMap<>();
        for (final AirForwardTargets.Chat chat : chosen)
        {
            byId.put(chat.id, chat);
        }
        final List<AirForwardTargets.Outcome> outcomes = each(plan, byId, ready,
                                                              context.getString(R.string.dm_send_failed_not_ready),
                                                              new AppSink(context.getApplicationContext(), closed));
        return AirForwardPicker.told(context, AirForwardTargets.result(outcomes, plan.deleted), byId, done);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 5 and rule 60, docs/DESIGN-forward-multi.md section 8): the
     * chats of {@code chosen} that are a topic closed to us now, read off the main thread as the screen of a topic
     * reads it (ForumTopicScreens.readClosedToUs), whatever the main thread holds of it: a send into one takes nothing.
     * General, a group without topics, a person and Saved Messages are never closed.
     */
    @WorkerThread
    static Set<String> closedPlaces(final List<AirForwardTargets.Chat> chosen)
    {
        final Set<String> closed = new HashSet<>();
        for (final AirForwardTargets.Chat chat : chosen)
        {
            if ((chat.kind == AirForwardTargets.Kind.GROUP) && ForumTopicScreens.readClosedToUs(
                    chat.id.substring(AirRepository.GROUP_PREFIX.length()), chat.topic()))
            {
                closed.add(chat.id);
            }
        }
        return closed;
    }

    /**
     * KHANDAQ (inbox #122, section 7): files shared from another app, copied into the app once, while the share may
     * still read them, for every chat they go to: two to twenty photos and videos as one album, as the preview of one
     * chat sends them with "Group" on; anything else each a file of its own. One that could not be copied is left out.
     */
    @WorkerThread
    static List<Ready> sharedFiles(final Context context, final List<Uri> uris)
    {
        final List<File> files = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Boolean> videos = new ArrayList<>();
        final List<Boolean> each = new ArrayList<>();
        boolean media = true;
        for (final Uri uri : uris)
        {
            final File copy = copyShared(context, uri);
            if (copy == null)
            {
                continue;
            }
            files.add(copy);
            names.add(copy.getName());
            final boolean previewable = MediaSendPreviewHelper.isPreviewableMedia(context, uri);
            media &= previewable;
            each.add(previewable);
            videos.add(MediaSendPreviewHelper.isVideoUri(context, uri));
        }
        final List<Ready> ready = new ArrayList<>();
        if (media && (files.size() >= MediaAlbum.MIN_COUNT) && (files.size() <= MediaAlbum.MAX_COUNT))
        {
            ready.add(Ready.album(files, names, videos, null));
            return ready;
        }
        for (int index = 0; index < files.size(); index++)
        {
            final Ready one = Ready.file(files.get(index), files.get(index).getName());
            one.sharedMedia = each.get(index);
            ready.add(one);
        }
        return ready;
    }

    /** A shared file copied into a folder of its own under its name; null when it could not be read. */
    @Nullable
    @WorkerThread
    private static File copyShared(final Context context, final Uri uri)
    {
        final String name = HelperFiletransfer.resolve_attachment_display_name(context, uri, null);
        String safe = (name == null) ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (safe.isEmpty() || safe.startsWith("."))
        {
            safe = "file" + safe;
        }
        final File base = android.text.TextUtils.isEmpty(MainActivity.SD_CARD_TMP_DIR)
                          ? context.getCacheDir() : new File(MainActivity.SD_CARD_TMP_DIR);
        final File folder = new File(base, "share_" + System.nanoTime());
        if (!folder.mkdirs())
        {
            return null;
        }
        final File copy = new File(folder, safe);
        try (java.io.InputStream in = context.getContentResolver().openInputStream(uri);
             java.io.OutputStream out = new java.io.FileOutputStream(copy))
        {
            if (in == null)
            {
                return null;
            }
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0)
            {
                out.write(buffer, 0, read);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "copyShared:EE:" + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            copy.delete();
            return null;
        }
        return (copy.length() > 0L) ? copy : null;
    }

    /** A message read again at Send; gone when it was deleted meanwhile or its file is no longer here. */
    @WorkerThread
    static Ready readyOf(final Context context, final Pick pick, final boolean group)
    {
        try
        {
            if (pick.albumItems != null)
            {
                final List<File> files = new ArrayList<>();
                final List<String> names = new ArrayList<>();
                final List<Boolean> videos = new ArrayList<>();
                for (int index = 0; index < pick.albumItems.size(); index++)
                {
                    final Object row = row(pick.albumItems.get(index), group);
                    final File file = (row == null) ? null : FavoritesChatHelper.forwardFile(row);
                    if (file != null)
                    {
                        files.add(file);
                        names.add(file.getName());
                        videos.add((pick.albumVideos != null) && (index < pick.albumVideos.size())
                                   && pick.albumVideos.get(index));
                    }
                }
                if (files.isEmpty())
                {
                    return Ready.gone(AirForwardTargets.Fact.Kind.ALBUM);
                }
                final Ready album = Ready.album(files, names, videos, pick.albumCaption);
                // KHANDAQ (inbox #171): under the header its first item's row writes.
                withLines(context, album, row(pick.albumItems.get(0), group), pick.line, group, pick.albumCaption);
                return album;
            }
            final Object row = row(pick.id, group);
            if (row == null)
            {
                return Ready.gone(AirForwardTargets.Fact.Kind.TEXT);
            }
            final int type = (row instanceof Message) ? ((Message) row).TRIFA_MESSAGE_TYPE
                                                      : ((GroupMessage) row).TRIFA_MESSAGE_TYPE;
            if (type == TRIFA_MSG_FILE.value)
            {
                final File file = FavoritesChatHelper.forwardFile(row);
                if (file == null)
                {
                    return Ready.gone(AirForwardTargets.Fact.Kind.FILE);
                }
                final Ready ready = Ready.file(file, file.getName(), pick.caption);
                // KHANDAQ (task 26): a circle goes on as a new circle (docs/VIDEO-MESSAGES.md section 3).
                if (CircleRows.of(row) != null)
                {
                    ready.circle = VideoMessages.readTag((row instanceof Message) ? ((Message) row).ft_id_anchor_hex
                                                                                  : ((GroupMessage) row).msg_id_hash);
                }
                withLines(context, ready, row, pick.line, group, pick.caption);
                return ready;
            }
            if (type != TRIFA_MSG_TYPE_TEXT.value)
            {
                return Ready.gone(AirForwardTargets.Fact.Kind.TEXT);
            }
            final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(context, pick.id, !group);
            if (text.isEmpty())
            {
                return Ready.gone(AirForwardTargets.Fact.Kind.TEXT);
            }
            final String words = (row instanceof Message) ? ((Message) row).text : ((GroupMessage) row).text;
            final AirForwardTargets.Fact.Kind kind = (HelperLocationMessage.parse(words) != null)
                                                     ? AirForwardTargets.Fact.Kind.LOCATION
                                                     : AirForwardTargets.Fact.Kind.TEXT;
            return Ready.text(kind, text.toSaved, text.toPeople);
        }
        catch (Exception e)
        {
            Log.i(TAG, "readyOf:EE:" + e.getMessage());
            return Ready.gone(AirForwardTargets.Fact.Kind.TEXT);
        }
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the lines {@code ready}, a file or an album
     * of the row {@code row}, goes with: the header a forward of a text of that row writes, from the line
     * {@code line} it came with here (null for none), and the words of its caption {@code words}.
     */
    @WorkerThread
    private static void withLines(final Context context, final Ready ready, @Nullable final Object row,
                                  @Nullable final Long line, final boolean group, @Nullable final String words)
    {
        if (row == null)
        {
            return;
        }
        final FavoritesChatHelper.ForwardText lines = FavoritesChatHelper.forwardLine(
                context, row, (line == null) ? null : row(line, group), words);
        ready.lineToSaved = lines.toSaved.isEmpty() ? null : lines.toSaved;
        ready.lineToPeople = lines.toPeople.isEmpty() ? null : lines.toPeople;
    }

    @Nullable
    private static Object row(final long id, final boolean group)
    {
        if (orma == null)
        {
            return null;
        }
        try
        {
            final List<?> rows = group ? orma.selectFromGroupMessage().idEq(id).toList()
                                       : orma.selectFromMessage().idEq(id).toList();
            return rows.isEmpty() ? null : rows.get(0);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * The app's send path: to a person as from their chat (texts in parts, files copied for sending in the background,
     * offline people included: what waits is in transit), to a group as its queue takes them in order, into Saved
     * Messages as copies kept here, in order on a thread of their own.
     */
    private static final class AppSink implements Sink
    {
        private final Context app;
        /** KHANDAQ (GRP-16, rule 60): the chats whose topic was read closed to us before the send (closedPlaces). */
        private final Set<String> closed;

        /** For Saved Messages alone, which has no topics. */
        AppSink(final Context app)
        {
            this(app, Collections.emptySet());
        }

        AppSink(final Context app, final Set<String> closed)
        {
            this.app = app;
            this.closed = closed;
        }

        @Override
        public AirForwardTargets.Outcome take(final AirForwardTargets.Chat chat, final List<Piece> pieces)
        {
            switch (chat.kind)
            {
                case SAVED:
                    toSaved(pieces);
                    return new AirForwardTargets.Outcome(chat.id, chat.title, true, "");
                case GROUP:
                    return toGroup(chat, chat.id.substring(AirRepository.GROUP_PREFIX.length()), pieces);
                case PERSON:
                default:
                    return toPerson(chat, chat.id.substring(AirRepository.FRIEND_PREFIX.length()), pieces);
            }
        }

        private AirForwardTargets.Outcome toPerson(final AirForwardTargets.Chat chat, final String publicKey,
                                                   final List<Piece> pieces)
        {
            final long friend = HelperFriend.tox_friend_by_public_key__wrapper(publicKey);
            final List<String> refusals = new ArrayList<>();
            boolean went = false;
            for (final Piece piece : pieces)
            {
                if (piece.kind == Piece.Kind.TEXT)
                {
                    MessageListActivity.send_caption_text(publicKey, piece.text, piece.text);
                    went = true;
                    continue;
                }
                if (friend < 0)
                {
                    // No toxcore friend to offer a file to yet (the node is starting): the texts wait, a file cannot.
                    addOnce(refusals, app.getString(R.string.dm_send_failed_not_ready));
                    continue;
                }
                final List<Uri> uris = fitting(piece, false, refusals);
                if (uris.isEmpty())
                {
                    continue;
                }
                // KHANDAQ (MED-25): a file goes as a file; a photo, a video, an album and a circle as media.
                // KHANDAQ (inbox #171): with its line after it, tied to it by its tag (going).
                final Going going = going(piece, uris.size() == piece.files.size());
                OutgoingMedia.sendingAsFiles(piece.asFile ? uris : null,
                        () -> MediaSendPreviewHelper.sendForwardedMedia(app, uris, going.text,
                                                                        MediaSendPreviewHelper.TARGET_FRIEND, friend,
                                                                        null, going.plan, publicKey, null));
                went = true;
            }
            return new AirForwardTargets.Outcome(chat.id, chat.title, went, joined(refusals));
        }

        private AirForwardTargets.Outcome toGroup(final AirForwardTargets.Chat chat, final String groupId,
                                                  final List<Piece> pieces)
        {
            // Read only since the picker opened: nothing goes, as the chat's own Send would not.
            final String refusal = AirForwardPicker.groupRefusal(app, groupId);
            if (!refusal.isEmpty())
            {
                return new AirForwardTargets.Outcome(chat.id, chat.title, false, refusal);
            }
            // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): into the topic chosen for it, General writing
            // none (docs/DESIGN-group-topics.md 12.2 rule 2); a topic closed to us since it was chosen takes nothing,
            // as its own field would not: as read off the main thread before the send (closedPlaces).
            final String topic = chat.topic();
            if (closed.contains(chat.id))
            {
                return new AirForwardTargets.Outcome(chat.id, chat.title, false,
                                                     app.getString(R.string.forum_topic_closed));
            }
            final List<String> refusals = new ArrayList<>();
            final List<GroupSend> sends = new ArrayList<>();
            for (final Piece piece : pieces)
            {
                if (piece.kind == Piece.Kind.TEXT)
                {
                    sends.add(new GroupSend(piece, Collections.emptyList()));
                    continue;
                }
                final List<Uri> uris = fitting(piece, true, refusals);
                if (!uris.isEmpty())
                {
                    sends.add(new GroupSend(piece, uris));
                }
            }
            // KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): one after another, a file's line before what
            // follows it; the next ones on the main thread, as this one runs.
            final Handler main = new Handler(Looper.getMainLooper());
            toGroupInOrder(sends, new AppGroupWire(app, groupId, topic), main::post);
            return new AirForwardTargets.Outcome(chat.id, chat.title, !sends.isEmpty(), joined(refusals));
        }

        /**
         * The app's way to a group: a text after the files handed to the group before it, files through its queue;
         * each into the topic {@code topic}, null for General (GRP-16).
         */
        private static final class AppGroupWire implements GroupWire
        {
            private final Context app;
            private final String groupId;
            @Nullable
            private final String topic;

            AppGroupWire(final Context app, final String groupId, @Nullable final String topic)
            {
                this.app = app;
                this.groupId = groupId;
                this.topic = topic;
            }

            @Override
            public void text(final String text)
            {
                // After the files handed to the group before it: the same queue, in order.
                OutgoingAttachmentQueue.inGroupOrder(
                        () -> MediaSendPreviewHelper.sendGroupCaption(app, groupId, text, 0L, topic));
            }

            @Override
            public void media(final Piece piece, final List<Uri> uris, final Going going, final Runnable released)
            {
                // KHANDAQ (MED-25): a file goes as a file; a photo, a video, an album and a circle as media.
                // KHANDAQ (inbox #171): with its line as the first text of ours after it (going).
                OutgoingMedia.sendingAsFiles(piece.asFile ? uris : null,
                        () -> MediaSendPreviewHelper.sendForwardedMedia(app, uris, going.text,
                                                                        MediaSendPreviewHelper.TARGET_GROUP, -1,
                                                                        groupId, going.plan, null, released, topic));
            }
        }

        /** Into Saved Messages, in order, off the main thread: a copy of each file is kept here. */
        private void toSaved(final List<Piece> pieces)
        {
            final Thread copy = new Thread(() -> {
                final boolean refresh = FavoritesChatHelper.shouldRefreshFavoritesMessageView();
                for (final Piece piece : pieces)
                {
                    try
                    {
                        if (piece.kind == Piece.Kind.TEXT)
                        {
                            FavoritesChatHelper.sendTextMessage(piece.text, refresh);
                            continue;
                        }
                        // KHANDAQ (inbox #171): a file kept with its line, its note (going).
                        final Going going = going(piece, true);
                        final MediaAlbum.Plan plan = going.plan;
                        int kept = 0;
                        for (int index = 0; index < piece.files.size(); index++)
                        {
                            final File file = piece.files.get(index);
                            final long row = MediaAlbumSend.writing(
                                    MediaAlbumSend.item(plan, index),
                                    () -> FavoritesChatHelper.sendLocalOutgoingFile(app, file.getParent(),
                                                                                    file.getName(), file.length(),
                                                                                    refresh));
                            kept += (row > 0L) ? 1 : 0;
                        }
                        final String caption = going.text;
                        if ((caption != null) && (kept > 0))
                        {
                            // A line is kept whole here, with its tag: Saved Messages have no limit of a message.
                            FavoritesChatHelper.sendTextMessage(caption, refresh,
                                                                ((plan != null) && ((piece.line != null)
                                                                                    || MediaAlbum.captionFits(caption)))
                                                                ? plan.captionId : null);
                        }
                    }
                    catch (Exception e)
                    {
                        Log.i(TAG, "toSaved:EE:" + e.getMessage());
                    }
                }
            }, "khandaq-forward-saved");
            copy.setDaemon(true);
            copy.start();
        }

        /**
         * The files of a piece the chat takes; one over its limit is left out, and why is said for the chat. KHANDAQ
         * (MED-14, docs/LARGE-FILES.md section 2): and an empty one, by its name: a file here has its size.
         */
        private List<Uri> fitting(final Piece piece, final boolean group, final List<String> refusals)
        {
            final List<Uri> uris = new ArrayList<>();
            for (int index = 0; index < piece.files.size(); index++)
            {
                final File file = piece.files.get(index);
                final long size = file.length();
                if (file.isFile() && (size == 0L))
                {
                    final String format = app.getString(R.string.air_file_empty_format);
                    addOnce(refusals, OutgoingFileLimit.emptyWords(format, piece.names.get(index)));
                    continue;
                }
                if (OutgoingFileLimit.tooLarge(size, group))
                {
                    addOnce(refusals, OutgoingFileLimit.refusal(app, piece.names.get(index), size, group));
                    continue;
                }
                uris.add(Uri.fromFile(file));
            }
            return uris;
        }

        private static void addOnce(final List<String> refusals, final String refusal)
        {
            if (!refusals.contains(refusal))
            {
                refusals.add(refusal);
            }
        }

        private static String joined(final List<String> refusals)
        {
            return String.join(" ", refusals);
        }
    }
}
