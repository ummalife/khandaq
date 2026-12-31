package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Rect;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.RecyclerView;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #185, design/DESIGN.md "Text and its meta", The history of an edit): what the sheet of an edited
 * message lists (the words now, each version kept, the original, where versions went, a message edited before this
 * version of the app), read from the database as it is; how its rows say and draw it; and the "edited" mark that opens
 * it: a button of 48 by 48 within its row, which leaves every tap of the row's own pieces to them and every long press
 * to the message. Then, read from the source, the entries that bind the mark and the ways a message goes that close
 * the sheet. The app's resources are not in the unit tests, so the sheet itself (AirSheet) is the emulator's to show.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirEditHistoryTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON_C = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final long T0 = 1766300000000L;
    /** Always removed by the emoji rules (tools/emoji/emoji_vectors.json, offered). */
    private static final String BEER = "\uD83C\uDF7A";

    @Rule
    public final Screens screens = new Screens();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Context context;
    private InMemoryOrma orma;
    private SQLiteDatabase db;
    private Connection savedConnection;

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Before
    public void setUp()
    {
        context = AirReactionFacesTest.appContext();
        savedConnection = OrmaDatabase.sqldb;
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        // The versions are read from a real table; the messages, from the lists of InMemoryOrma.
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        for (final String one : EditHistoryBook.SCHEMA_SQL.split(";"))
        {
            db.execSQL(one);
        }
    }

    @After
    public void tearDown()
    {
        MainActivity.clipboard = null;
        TrifaToxService.orma = null;
        OrmaDatabase.sqldb = savedConnection;
        db.close();
    }

    // ---- what the sheet lists ----

    private static EditHistoryBook.Version version(final long seq, final String text, final boolean first)
    {
        return new EditHistoryBook.Version(seq, text, T0 + seq * 60_000L, first);
    }

    private static List<String> listed(final List<AirEditHistory.Line> lines)
    {
        final List<String> listed = new ArrayList<>();
        for (final AirEditHistory.Line line : lines)
        {
            listed.add(line.toString());
        }
        return listed;
    }

    @Test
    public void the_words_now_then_the_versions_newest_first_and_the_original_last()
    {
        final List<AirEditHistory.Line> lines = AirEditHistory.lines(EditHistoryBook.PERSON, "At eight", T0 + 999L,
                Arrays.asList(version(2, "At seven", false), version(1, "At six", true)));
        assertEquals(Arrays.asList("NOW At eight", "VERSION At seven", "ORIGINAL At six"), listed(lines));
        assertEquals(T0 + 999L, lines.get(0).atMs);
        assertEquals(T0 + 120_000L, lines.get(1).atMs);
        assertEquals(T0 + 60_000L, lines.get(2).atMs);
    }

    @Test
    public void a_line_stands_where_versions_in_between_went_past_the_bounds()
    {
        assertEquals(Arrays.asList("NOW e", "VERSION d", "VERSION c", "GAP", "ORIGINAL a"),
                     listed(AirEditHistory.lines(EditHistoryBook.PERSON, "e", T0, Arrays.asList(
                             version(14, "d", false), version(13, "c", false), version(1, "a", true)))));
    }

    @Test
    public void a_message_edited_before_this_version_of_the_app_says_so_in_one_line()
    {
        assertEquals(Arrays.asList("NOW At eight", "NOT_KEPT"),
                     listed(AirEditHistory.lines(EditHistoryBook.PERSON, "At eight", T0, Collections.emptyList())));
        // Edited once before it and once since: what was kept, and the same line for the first words.
        assertEquals(Arrays.asList("NOW At nine", "VERSION At eight", "NOT_KEPT"),
                     listed(AirEditHistory.lines(EditHistoryBook.PERSON, "At nine", T0,
                                                 Collections.singletonList(version(1, "At eight", false)))));
    }

    @Test
    public void the_words_are_those_the_bubble_showed()
    {
        final String reply = "[KQ|1|" + PERSON_C + "|1766300000|Birch]At five?[KQ/end]\nAt six";
        assertEquals("At six", MessageReplyHelper.parse(reply).bodyText);
        assertEquals("At six", AirEditHistory.shownWords(EditHistoryBook.PERSON, reply));
        assertEquals("At six", AirEditHistory.shownWords(EditHistoryBook.GROUP, reply));
        final String mention = GroupMentionHelper.MENTION_BLOCK_PREFIX + PERSON_C + ":Birch"
                               + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n@Birch at six";
        assertEquals("@Birch at six", AirEditHistory.shownWords(EditHistoryBook.GROUP, mention));
        final String forwarded = "\u21AA Forwarded from Ample\nBring dates";
        assertNotNull(AirForward.of(forwarded));
        assertEquals("Bring dates", AirEditHistory.shownWords(EditHistoryBook.PERSON, forwarded));
        assertEquals("Bring dates", AirEditHistory.shownWords(EditHistoryBook.GROUP, forwarded));
        final String place = "khandaq-location:21.42250,39.82620";
        assertNotNull(HelperLocationMessage.parse(place));
        assertEquals(HelperLocationMessage.coordinatesText(21.4225, 39.8262),
                     AirEditHistory.shownWords(EditHistoryBook.PERSON, place));
        assertEquals("", AirEditHistory.shownWords(EditHistoryBook.PERSON, null));
        assertEquals("", AirEditHistory.shownWords(EditHistoryBook.GROUP, null));
    }

    // ---- the message as the database has it ----

    private Message message(final String text, final boolean edited)
    {
        final Message m = new Message();
        m.message_id = 7;
        m.tox_friendpubkey = PERSON_C;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.edited = edited;
        m.edited_timestamp = edited ? T0 / 1000L + 60L : 0L;
        return m;
    }

    private GroupMessage groupMessage(final String text, final boolean edited)
    {
        final GroupMessage gm = GroupSystemLineTest.systemRow(text);
        gm.tox_group_peer_pubkey = PERSON_C;
        gm.tox_group_peername = "Birch";
        gm.edited = edited;
        gm.edited_timestamp = edited ? T0 / 1000L + 60L : 0L;
        return gm;
    }

    @Test
    public void the_sheet_lists_the_message_as_the_database_has_it_when_it_opens()
    {
        final long id = orma.insertIntoMessage(message("At seven", true));
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "At six", T0, true, "At seven");
        final List<AirEditHistory.Line> lines = AirEditHistory.read(EditHistoryBook.PERSON, id);
        assertEquals(Arrays.asList("NOW At seven", "ORIGINAL At six"), listed(lines));
        assertEquals(T0 + 60_000L, lines.get(0).atMs);
        assertEquals(T0, lines.get(1).atMs);

        final long group = orma.insertIntoGroupMessage(groupMessage("Bring water", true));
        assertEquals("the same row id in the other table", id, group);
        EditHistoryBook.keep(EditHistoryBook.GROUP, group, "Bring dates", T0, true, "Bring water");
        assertEquals(Arrays.asList("NOW Bring water", "ORIGINAL Bring dates"),
                     listed(AirEditHistory.read(EditHistoryBook.GROUP, group)));
        assertEquals(Arrays.asList("NOW At seven", "ORIGINAL At six"),
                     listed(AirEditHistory.read(EditHistoryBook.PERSON, id)));
    }

    @Test
    public void nothing_of_a_message_that_is_gone_or_was_never_edited_is_listed()
    {
        final long id = orma.insertIntoMessage(message("At seven", true));
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "At six", T0, true, "At seven");
        assertNotNull(AirEditHistory.read(EditHistoryBook.PERSON, id));
        // Deleted for everyone: its words stay unread even were they still in the table.
        orma.deleteFromMessage().idEq(id).execute();
        assertEquals(1, EditHistoryBook.versions(EditHistoryBook.PERSON, id).size());
        assertNull(AirEditHistory.read(EditHistoryBook.PERSON, id));
        assertNull(AirEditHistory.read(EditHistoryBook.GROUP, id));

        final long plain = orma.insertIntoMessage(message("At eight", false));
        assertNull(AirEditHistory.read(EditHistoryBook.PERSON, plain));
        final long group = orma.insertIntoGroupMessage(groupMessage("Bring water", false));
        assertNull(AirEditHistory.read(EditHistoryBook.GROUP, group));
        assertNull(AirEditHistory.read(EditHistoryBook.PERSON, 4321L));
        // The database is closed (a lock of the profile, the end of the service): nothing, and no crash.
        TrifaToxService.orma = null;
        assertNull(AirEditHistory.read(EditHistoryBook.PERSON, id));
    }

    @Test
    public void only_an_edited_text_has_a_history()
    {
        final Message m = message("At seven", true);
        assertFalse("a row not in the database yet", AirEditHistory.hasHistory(m));
        m.id = 5L;
        assertTrue(AirEditHistory.hasHistory(m));
        m.edited = false;
        assertFalse(AirEditHistory.hasHistory(m));
        m.edited = true;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertFalse(AirEditHistory.hasHistory(m));
        assertFalse(AirEditHistory.hasHistory((Message) null));
        // The app's own lines among the messages of a person: a change of the timer, a call.
        final Message line = message("line", true);
        line.id = 6L;
        line.direction = 1;
        line.message_id = -1;
        line.resend_count = AutoDeleteFriend.LINE_RESEND_COUNT;
        assertTrue(AutoDeleteFriend.isLine(line));
        assertFalse(AirEditHistory.hasHistory(line));
        final Message call = message("call", true);
        call.id = 7L;
        call.message_id = -1;
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertTrue(HelperMessageEdit.isLocalCallLogRow(call));
        assertFalse(AirEditHistory.hasHistory(call));

        final GroupMessage gm = groupMessage("Bring water", true);
        assertFalse(AirEditHistory.hasHistory(gm));
        gm.id = 5L;
        assertTrue(AirEditHistory.hasHistory(gm));
        gm.edited = false;
        assertFalse(AirEditHistory.hasHistory(gm));
        assertFalse(AirEditHistory.hasHistory((GroupMessage) null));
        final GroupMessage timer = groupMessage("line", true);
        timer.id = 8L;
        timer.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        timer.message_id_tox = AutoDeleteGroup.LINE_MARK;
        assertTrue(AutoDeleteGroup.isLine(timer));
        assertFalse(AirEditHistory.hasHistory(timer));
    }

    // ---- the rows ----

    @Test
    public void a_long_version_is_laid_out_whole_in_the_pieces_of_the_reader()
    {
        final StringBuilder note = new StringBuilder();
        for (int i = 0; i < 400; i++)
        {
            note.append("word").append(i).append(i % 9 == 8 ? '\n' : ' ');
        }
        final List<AirEditHistory.Row> rows = AirEditHistory.rows(context, AirEditHistory.lines(
                EditHistoryBook.PERSON, "short", T0,
                Collections.singletonList(version(1, note.toString().trim(), true))));
        // The moment and the words now, the moment of the original, its pieces.
        assertNull(rows.get(0).piece);
        assertEquals("short", rows.get(1).piece);
        assertNull(rows.get(2).piece);
        assertEquals(AirEditHistory.LineKind.ORIGINAL, rows.get(2).line.kind);
        assertEquals(3 + AirLongText.pieces(note.toString().trim()).size(), rows.size());
        assertTrue(rows.size() > 5);
        final StringBuilder whole = new StringBuilder();
        for (final AirEditHistory.Row row : rows.subList(3, rows.size()))
        {
            assertTrue(row.piece.length() <= AirLongText.PIECE_MAX_CHARS + 1);
            whole.append(row.piece).append(' ');
        }
        assertEquals(note.toString().trim().replaceAll("\\s+", " "), whole.toString().trim().replaceAll("\\s+", " "));
    }

    @Test
    public void the_words_are_drawn_without_the_emoji_the_rules_hide()
    {
        assertFalse(KhandaqEmojiShown.offered(BEER));
        final List<AirEditHistory.Row> rows = AirEditHistory.rows(context, AirEditHistory.lines(
                EditHistoryBook.PERSON, "Tea " + BEER, T0, Collections.singletonList(version(1, BEER, true))));
        assertEquals(KhandaqEmojiShown.line(context, "Tea " + BEER).trim(), rows.get(1).piece);
        assertFalse(rows.get(1).piece.contains(BEER));
        // Nothing visible is left of it: the line its bubble shows.
        assertEquals("Emoji hidden", rows.get(3).piece);
    }

    @Test
    public void each_row_says_its_moment_or_draws_its_words_and_a_long_press_copies_the_whole_version()
    {
        MainActivity.clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        final String note = "a".repeat(700) + " " + "b".repeat(700);
        final List<AirEditHistory.Row> rows = AirEditHistory.rows(context, AirEditHistory.lines(
                EditHistoryBook.PERSON, "At eight", T0 + 600_000L,
                Arrays.asList(version(9, "At seven " + BEER, false), version(1, note, true))));
        rows.addAll(AirEditHistory.rows(context, AirEditHistory.lines(EditHistoryBook.PERSON, "x", T0,
                                                                      Collections.emptyList())));
        final AirEditHistory.Rows adapter = new AirEditHistory.Rows(context, rows);
        final FrameLayout parent = new FrameLayout(context);
        final List<String> said = new ArrayList<>();
        final List<TextView> words = new ArrayList<>();
        for (int i = 0; i < adapter.getItemCount(); i++)
        {
            final RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(i));
            adapter.onBindViewHolder(holder, i);
            final TextView view = (TextView) holder.itemView;
            if (rows.get(i).piece == null)
            {
                said.add(view.getText().toString());
                assertFalse(view.isLongClickable());
                assertEquals("the first moment stands under the title", (i == 0) ? 0 : 16, view.getPaddingTop());
            }
            else
            {
                words.add(view);
                assertTrue(view.isLongClickable());
            }
        }
        assertEquals(Arrays.asList(moment(T0 + 600_000L), moment(T0 + 540_000L),
                                   "Some versions in between were not kept.", "Original, " + moment(T0 + 60_000L),
                                   moment(T0), "Earlier versions of this message were not kept on this device."), said);
        assertEquals("At eight", words.get(0).getText().toString());
        assertEquals("a".repeat(700), words.get(2).getText().toString());
        assertEquals("b".repeat(700), words.get(3).getText().toString());

        // The whole version, from any piece of it, without the emoji Khandaq never hands on.
        words.get(3).performLongClick();
        assertEquals(note, copied());
        words.get(1).performLongClick();
        assertEquals(KhandaqEmojiShown.typed("At seven " + BEER), copied());
        assertFalse(copied().contains(BEER));
        String action = null;
        for (final AccessibilityNodeInfoCompat.AccessibilityActionCompat one : nodeOf(words.get(3)).getActionList())
        {
            if (one.getId() == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK)
            {
                action = String.valueOf(one.getLabel());
            }
        }
        assertEquals(context.getString(R.string.air_msg_copy_text), action);
    }

    private String moment(final long atMs)
    {
        final Locale locale = AirUi.locale(context);
        final String moment = AirUi.localDigits(context, AirMessageMenu.momentText(
                atMs, System.currentTimeMillis(), TimeZone.getDefault(), locale,
                AirMessagePopup.momentWords(context, locale)));
        assertFalse(moment.isEmpty());
        return moment;
    }

    private static String copied()
    {
        return MainActivity.clipboard.getPrimaryClip().getItemAt(0).getText().toString();
    }

    /** What TalkBack reads of a view. */
    private static AccessibilityNodeInfoCompat nodeOf(final View view)
    {
        return AccessibilityNodeInfoCompat.wrap(view.createAccessibilityNodeInfo());
    }

    // ---- the mark ----

    /** An entry of a chat on a screen: its words, the mark under them at the end, a chip; and what was tapped. */
    private final class Entry
    {
        final AirBubbleRow row;
        final TextView words;
        final TextView mark;
        final View chip;
        final List<String> taken = new ArrayList<>();

        /** The entry in {@code of}, its text {@code said} on one line, 240 by 60, the mark at 190, 44 of it. */
        Entry(final Context of, final CharSequence said)
        {
            row = new AirBubbleRow(of);
            row.setId(R.id.layout_message_container);
            row.setOnClickListener(v -> taken.add("row"));
            row.setOnLongClickListener(v -> {
                taken.add("menu");
                return true;
            });
            final LinearLayout body = new LinearLayout(of);
            body.setOrientation(LinearLayout.VERTICAL);
            row.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
            final AirBubbleLayout bubble = new AirBubbleLayout(of);
            bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFD9EFEA, 0xFFC3E3DB, 0xFFF4F5F8, 0x420A0C10);
            body.addView(bubble, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
            final FrameLayout frame = new FrameLayout(of);
            bubble.addView(frame, new LinearLayout.LayoutParams(240, 60));
            words = new TextView(of);
            words.setId(R.id.m_text);
            words.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
            words.setIncludeFontPadding(false);
            words.setPadding(0, 24, 0, 0);
            words.setText(said, TextView.BufferType.SPANNABLE);
            // As AirTranscript has them: a tap on the words is the row's, and so is a long press.
            words.setOnClickListener(v -> taken.add("words"));
            words.setOnLongClickListener(v -> row.performLongClick());
            frame.addView(words, new FrameLayout.LayoutParams(240, 60));
            mark = new TextView(of);
            mark.setId(R.id.air_entry_edited);
            mark.setText("edited");
            frame.addView(mark, at(40, 14, 190, 44));
            chip = new View(of);
            chip.setOnClickListener(v -> taken.add("chip"));
            frame.addView(chip, at(24, 20, 164, 40));

            final Activity screen = screens.build(Activity.class).setup().get();
            final FrameLayout root = new FrameLayout(screen);
            root.addView(row, new FrameLayout.LayoutParams(360, ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.setContentView(root);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(mark.isShown());
            assertEquals(40, mark.getWidth());
        }

        private FrameLayout.LayoutParams at(final int width, final int height, final int left, final int top)
        {
            final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
            params.leftMargin = left;
            params.topMargin = top;
            return params;
        }

        /** The mark's taps are heard here instead of opening the sheet. */
        Entry heard()
        {
            mark.setOnClickListener(v -> taken.add("mark"));
            return this;
        }

        /** The box of {@code view} in the row. */
        Rect box(final View view)
        {
            final Rect box = new Rect(0, 0, view.getWidth(), view.getHeight());
            row.offsetDescendantRectToMyCoords(view, box);
            return box;
        }

        void touch(final int action, final int x, final int y)
        {
            final MotionEvent event = MotionEvent.obtain(0L, 0L, action, x, y, 0);
            row.dispatchTouchEvent(event);
            event.recycle();
        }

        /** What a tap at {@code x}, {@code y} of the row did. */
        List<String> tap(final int x, final int y)
        {
            taken.clear();
            touch(MotionEvent.ACTION_DOWN, x, y);
            touch(MotionEvent.ACTION_UP, x, y);
            shadowOf(Looper.getMainLooper()).idle();
            return new ArrayList<>(taken);
        }

        /** What a long press there did, the finger lifted after it. */
        List<String> hold(final int x, final int y)
        {
            taken.clear();
            touch(MotionEvent.ACTION_DOWN, x, y);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(
                    ViewConfiguration.getLongPressTimeout() + ViewConfiguration.getTapTimeout() + 100L));
            touch(MotionEvent.ACTION_UP, x, y);
            shadowOf(Looper.getMainLooper()).idle();
            return new ArrayList<>(taken);
        }
    }

    private static Message edited(final long id)
    {
        final Message m = new Message();
        m.id = id;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.edited = true;
        return m;
    }

    @Test
    public void the_mark_of_an_edited_message_is_a_button_and_of_any_other_words_only()
    {
        final Entry e = new Entry(context, "At seven");
        AirEditHistory.bindMark(e.mark, e.row, edited(5L));
        assertTrue(e.mark.isClickable());
        assertTrue(e.mark.isLongClickable());
        assertTrue(e.mark.hasOnClickListeners());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, e.mark.getImportantForAccessibility());
        final AccessibilityNodeInfoCompat node = nodeOf(e.mark);
        assertEquals("android.widget.Button", String.valueOf(node.getClassName()));
        assertEquals("edited", String.valueOf(node.getText()));
        assertEquals("Edit history", String.valueOf(node.getHintText()));

        // The view of the list shows a message that was never edited next: nothing of the last one stays.
        final Message plain = edited(6L);
        plain.edited = false;
        AirEditHistory.bindMark(e.mark, e.row, plain);
        assertFalse(e.mark.isClickable());
        assertFalse(e.mark.isLongClickable());
        assertFalse(e.mark.hasOnClickListeners());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, e.mark.getImportantForAccessibility());
        assertNull(ViewCompat.getAccessibilityDelegate(e.mark));
        assertNull(AirEditHistory.targetAt(e.row, e.box(e.mark).centerX(), e.box(e.mark).centerY()));

        // A caption's, of a chat with a person and of a group; a file without one, and an entry without the mark.
        final GroupMessage caption = groupMessage("Bring dates", true);
        caption.id = 9L;
        AirEditHistory.bindCaption(e.row, caption);
        assertTrue(e.mark.isClickable());
        AirEditHistory.bindCaption(e.row, null);
        assertFalse(e.mark.isClickable());
        AirEditHistory.bindCaption(e.row, edited(5L));
        assertTrue(e.mark.isClickable());
        AirEditHistory.bindMark(null, e.row, edited(5L));
        AirEditHistory.bindCaption(new FrameLayout(context), edited(5L));
    }

    @Test
    public void the_target_of_the_mark_is_forty_eight_each_way_kept_within_the_row()
    {
        final int target = context.getResources().getDimensionPixelSize(R.dimen.kq_size_target_android);
        assertEquals(48, target);
        final Rect middle = new Rect(100, 50, 140, 64);
        AirEditHistory.grow(middle, 48, 300, 200);
        assertEquals(new Rect(96, 33, 144, 81), middle);
        // At the bottom and the end of the row, moved in and not cut.
        final Rect corner = new Rect(260, 44, 300, 58);
        AirEditHistory.grow(corner, 48, 300, 60);
        assertEquals(new Rect(252, 12, 300, 60), corner);
        // At the start (right to left), and in a row lower than the target.
        final Rect start = new Rect(0, 4, 40, 18);
        AirEditHistory.grow(start, 48, 300, 30);
        assertEquals(new Rect(0, 0, 48, 30), start);
        // A mark wider than the target keeps its width.
        final Rect wide = new Rect(100, 50, 190, 64);
        AirEditHistory.grow(wide, 48, 300, 200);
        assertEquals(new Rect(100, 33, 190, 81), wide);
    }

    @Test
    public void a_tap_over_the_words_above_the_mark_opens_its_history_and_the_rest_stays_with_the_words()
    {
        final Entry e = new Entry(context, "At seven");
        AirEditHistory.bindMark(e.mark, e.row, edited(5L));
        e.heard();
        final Rect mark = e.box(e.mark);
        assertEquals(Collections.singletonList("mark"), e.tap(mark.centerX(), mark.centerY()));
        final Rect target = new Rect(mark);
        AirEditHistory.grow(target, 48, e.row.getWidth(), e.row.getHeight());
        assertTrue(target.top < mark.top - 10);
        assertEquals(Collections.singletonList("mark"), e.tap(mark.centerX(), target.top));
        assertEquals(Collections.singletonList("mark"), e.tap(target.right - 1, target.bottom - 1));
        assertEquals(Collections.singletonList("words"), e.tap(mark.centerX(), target.top - 1));
        assertEquals(Collections.singletonList("words"), e.tap(e.box(e.words).left + 4, mark.centerY()));
        // A finger that leaves the target, or a scroll of the log, opens nothing.
        e.taken.clear();
        e.touch(MotionEvent.ACTION_DOWN, mark.centerX(), mark.centerY());
        e.touch(MotionEvent.ACTION_CANCEL, mark.centerX(), mark.centerY());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.emptyList(), e.taken);
        // The mark is gone with the next message of the view: the words have all of it.
        e.mark.setVisibility(View.GONE);
        assertEquals(Collections.singletonList("words"), e.tap(mark.centerX(), target.top));
    }

    @Test
    public void a_long_press_on_the_mark_opens_the_menu_of_the_message_and_not_the_history()
    {
        final Entry e = new Entry(context, "At seven");
        AirEditHistory.bindMark(e.mark, e.row, edited(5L));
        e.heard();
        final Rect mark = e.box(e.mark);
        assertEquals(Collections.singletonList("menu"), e.hold(mark.centerX(), mark.centerY()));
        assertEquals(Collections.singletonList("menu"), e.hold(mark.centerX(), mark.top - 10));
    }

    @Test
    public void what_takes_a_tap_of_its_own_in_the_target_keeps_it()
    {
        // A link that ends over the mark: its words are the link's, the empty rest of its line is the mark's.
        final SpannableString said = new SpannableString("See https://example.org/abcd");
        said.setSpan(new URLSpan("https://example.org/abcd"), 4, said.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final Entry e = new Entry(context, said);
        AirEditHistory.bindMark(e.mark, e.row, edited(5L));
        e.heard();
        final Rect mark = e.box(e.mark);
        final Rect words = e.box(e.words);
        final int end = words.left + (int) Math.ceil(e.words.getLayout().getLineRight(0));
        assertTrue("the link ends over the target: " + end + " of " + mark,
                   (end > mark.left + 2) && (end < mark.right));
        final int line = words.top + 24 + 8;
        assertTrue(AirEditHistory.linkAt(e.words, end - 3 - words.left, line - words.top));
        assertFalse(AirEditHistory.linkAt(e.words, end + 3 - words.left, line - words.top));
        assertFalse("above the line", AirEditHistory.linkAt(e.words, end - 3 - words.left, 4));
        assertNull(AirEditHistory.targetAt(e.row, end - 3, line));
        assertNotNull(AirEditHistory.targetAt(e.row, end + 3, line));
        assertEquals(Collections.singletonList("words"), e.tap(end - 3, line));
        assertEquals(Collections.singletonList("mark"), e.tap(end + 3, line));

        // The chip of a reaction beside the mark, that the target reaches over.
        final Rect chip = e.box(e.chip);
        final Rect target = new Rect(mark);
        AirEditHistory.grow(target, 48, e.row.getWidth(), e.row.getHeight());
        final int beside = target.left + 1;
        assertTrue(beside < mark.left);
        assertTrue(chip.contains(beside, chip.centerY()));
        assertEquals(Collections.singletonList("chip"), e.tap(beside, chip.centerY()));
        // A view that takes no tap does not stand in the way.
        e.chip.setOnClickListener(null);
        e.chip.setClickable(false);
        assertEquals(Collections.singletonList("mark"), e.tap(beside, chip.centerY()));
        // A group of views with a tap of its own, as a quote is.
        final FrameLayout quote = new FrameLayout(context);
        quote.addView(new View(context), new FrameLayout.LayoutParams(20, 10));
        quote.setOnClickListener(v -> e.taken.add("quote"));
        ((ViewGroup) e.chip.getParent()).addView(quote, e.at(20, 10, e.box(e.mark).left - words.left + 4, 26));
        shadowOf(Looper.getMainLooper()).idle();
        final Rect quoted = e.box(quote);
        assertTrue(target.contains(quoted));
        assertEquals(Collections.singletonList("quote"), e.tap(quoted.centerX(), quoted.centerY()));
    }

    @Test
    public void while_messages_are_being_selected_a_tap_on_the_mark_picks_the_message()
    {
        final Activity chat = screens.build(MessageListActivity.class).get();
        final Resources both = context.getResources();
        final Context inChat = new ContextWrapper(chat)
        {
            @Override
            public Resources getResources()
            {
                return both;
            }

            @Override
            public Resources.Theme getTheme()
            {
                return context.getTheme();
            }
        };
        final Entry e = new Entry(inChat, "At seven");
        AirEditHistory.bindMark(e.mark, e.row, edited(5L));
        e.heard();
        final Rect mark = e.box(e.mark);
        try
        {
            MessageListActivity.amode = new SelectMode();
            assertTrue(AirBubbles.choosing(inChat));
            assertEquals(Collections.singletonList("row"), e.tap(mark.centerX(), mark.centerY()));
            assertEquals(Collections.singletonList("row"), e.tap(mark.centerX(), mark.top - 10));
        }
        finally
        {
            MessageListActivity.amode = null;
        }
        assertEquals(Collections.singletonList("mark"), e.tap(mark.centerX(), mark.top - 10));
    }

    /** The mode of Select, as far as AirBubbles.choosing asks: it is there. */
    private static final class SelectMode extends androidx.appcompat.view.ActionMode
    {
        @Override
        public void setTitle(final CharSequence title)
        {
        }

        @Override
        public void setTitle(final int resId)
        {
        }

        @Override
        public void setSubtitle(final CharSequence subtitle)
        {
        }

        @Override
        public void setSubtitle(final int resId)
        {
        }

        @Override
        public void setCustomView(final View view)
        {
        }

        @Override
        public void invalidate()
        {
        }

        @Override
        public void finish()
        {
        }

        @Override
        public android.view.Menu getMenu()
        {
            return null;
        }

        @Override
        public CharSequence getTitle()
        {
            return null;
        }

        @Override
        public CharSequence getSubtitle()
        {
            return null;
        }

        @Override
        public View getCustomView()
        {
            return null;
        }

        @Override
        public android.view.MenuInflater getMenuInflater()
        {
            return null;
        }
    }

    // ---- where it is wired ----

    private static String bare(final String file, final String signature)
    {
        return ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + file), signature));
    }

    @Test
    public void every_entry_with_the_mark_binds_it_to_its_message()
    {
        final String direct = bare("AirTranscript.java", "static void bindText(final View itemView, final Message m,");
        ChatPinsTest.assertInOrder(direct, "views.edited.setVisibility(m.edited?View.VISIBLE:View.GONE);",
                                   "AirEditHistory.bindMark(views.edited,views.container,m);");
        final String group = bare("AirTranscript.java", "static void bindGroupText(");
        ChatPinsTest.assertInOrder(group, "views.edited.setVisibility(m.edited?View.VISIBLE:View.GONE);",
                                   "AirEditHistory.bindMark(views.edited,views.container,m);");
        final String captions = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatCaptionHelper.java"));
        assertEquals("each show_caption of an edited caption is followed by its mark", 3, captions.split(
                "\\(caption!=null\\)&&caption\\.edited\\);AirEditHistory\\.bindCaption\\(holder\\.itemView,caption\\);",
                -1).length);
        assertEquals(3, captions.split("caption\\.edited\\);", -1).length);
        final String album = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MediaAlbumUi.java"));
        assertTrue(album.contains("ChatCaptionHelper.show_caption(itemView,caption,album.groupCaption(),"
                                  + "album.captionEdited());AirEditHistory.bindCaption(itemView,album.caption);"));
    }

    @Test
    public void the_row_gives_the_target_of_the_mark_its_touches_outside_select()
    {
        // KHANDAQ (MSG-45): the touches as the double tap hands them on (QuickReactionWiringTest).
        assertEquals("{if(event.getActionMasked()==MotionEvent.ACTION_DOWN){markTarget=AirBubbles.choosing("
                     + "getContext())?null:AirEditHistory.targetAt(this,(int)event.getX(),(int)event.getY());}"
                     + "if(markTarget==null){returnsuper.dispatchTouchEvent(event);}finalMotionEventhanded="
                     + "MotionEvent.obtain(event);try{returnmarkTarget.onTouchEvent(handed);}finally{"
                     + "handed.recycle();}}",
                     bare("AirBubbleRow.java", "private boolean dispatchSeen(final MotionEvent event)"));
    }

    @Test
    public void the_sheet_is_the_kit_s_reads_off_the_main_thread_and_closes_with_its_message()
    {
        final String open = bare("AirEditHistory.java", "static void open(");
        ChatPinsTest.assertInOrder(open, "READER.execute(()->{", "read(kind,rowId);", "if(lines!=null)",
                                   "newHandler(Looper.getMainLooper()).post(()->show(context,kind,rowId,rows));");
        final String show = bare("AirEditHistory.java", "static AirSheet show(");
        ChatPinsTest.assertInOrder(show, "if((up!=null)&&up.dialog.isShowing()){returnnull;}",
                                   "AirSheet.create(context,context.getString(R.string.air_edit_history_title),null);",
                                   "list.setAdapter(newRows(sheet.context,rows));",
                                   "sheet.add(list,R.dimen.kq_space_8);", "if(!sheet.show()){returnnull;}", "open=now;",
                                   "closeIfGone(now);");
        final String gone = bare("AirEditHistory.java", "private static void closeIfGone(");
        ChatPinsTest.assertInOrder(gone, "READER.execute(()->{", "if(stands(shown.kind,shown.rowId)){return;}",
                                   "newHandler(Looper.getMainLooper()).post(()->{", "sheet.dismiss();");
        // Every delete of a message or of a chat's history that leaves its chat open tells these two.
        assertTrue(bare("AirRepository.java", "static void onFriendMessageDeleted(").startsWith(
                "{AirEditHistory.messageGone();"));
        assertTrue(bare("AirRepository.java", "static void onGroupMessageDeleted(").startsWith(
                "{AirEditHistory.messageGone();"));
        final String deletes = ChatPinsTest.read(JAVA + "HelperMessageDelete.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(deletes, "private static void deleteLocalFriendMessage("))
                               .contains("onFriendMessageDeleted("));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(deletes, "static void handleIncomingGroupDelete(")).contains(
                "onGroupMessageDeleted("));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(deletes, "static void deleteGroupMessageHere(")).contains(
                "onGroupMessageDeleted("));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "FriendHistory.java"),
                                                       "static void clearHere(")).contains("onFriendMessageDeleted("));
    }
}
