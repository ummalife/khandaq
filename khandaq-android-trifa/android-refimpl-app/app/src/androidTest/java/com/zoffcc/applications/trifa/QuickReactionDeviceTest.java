package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.zoffcc.applications.sorm.Message;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md): the double-tap reaction on a device, by a finger's taps injected with their
 * real times, in Saved Messages of a test profile: a note and a photo under it. The profile is made here if the install
 * has none, with UDP and the local network off before its first start; Saved Messages sends nothing out, and its
 * reactions stay on the device. A double tap on the note or on the photo puts the reaction of the setting and a second
 * one takes it back; a tap on the photo opens it once no second tap can come, and a double tap opens nothing; a long
 * press and a swipe do what they did; the reaction picked in Settings > Chats is the one a double tap puts. The test
 * leans on nothing the code before the double tap lacks (the setting's key, its default and its words by their name),
 * so the same file runs on that code too, where it shows what was missing. The times it measures go to the log under
 * its tag, one line each.
 */
@RunWith(AndroidJUnit4.class)
public class QuickReactionDeviceTest
{
    private static final String TAG = "KQQUICK";
    private static final String PKG = "com.khandaq.messenger";
    /** QuickReaction.PREF: the key of the setting (docs/QUICK-REACTION.md section 4). */
    private static final String SETTING = "double_tap_reaction";
    /** QuickReaction.DEFAULT: what a double tap puts while the setting keeps nothing. */
    private static final String THUMBS_UP = "\uD83D\uDC4D";
    /** The longest a tap on a part that waits may wait once the finger lifts (docs/QUICK-REACTION.md, D11). */
    private static final long CEILING_AFTER_LIFT_MS = 350L;
    /** How long a finger rests on the glass in each tap. */
    private static final long PRESS_MS = 50L;
    /** From the press of the first tap to the press of the second: well inside the double-tap timeout. */
    private static final long GAP_MS = 150L;
    private static final int SWIPE_STEPS = 16;
    private static final long SWIPE_STEP_MS = 20L;
    private static final long REACT_MS = 3000L;
    private static final long QUIET_MS = 1500L;
    private static final long CHOOSE_MS = 5000L;
    private static final long OPEN_MS = 5000L;
    private static final String[] VIEWERS = {ImageviewerActivity_SD.class.getName(),
                                             ImageviewerActivity.class.getName(),
                                             MediaViewerActivity.class.getName()};

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    private static SharedPreferences prefs;
    /**
     * The resource name of the picture, as the accessibility framework reports it. The words of a text are found among
     * the views: a text without links is no node of its own, its row speaks for it (AirTranscript).
     */
    private static String pictureId;
    private static String note;
    private static long photoRow;
    private static long noteRow;
    private final List<Instrumentation.ActivityMonitor> viewers = new ArrayList<>();

    @BeforeClass
    public static void aProfileWithAPhotoAndANoteInSavedMessages() throws Exception
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        // The ids of views, and every window: the message's menu and the choice of the setting are windows of their
        // own.
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                      | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        pictureId = app.getResources().getResourceName(R.id.ft_preview_image);
        // The network switches of a test profile, before its first start (NetworkDefaults.takeSwitchesOnce), and the
        // setting as a person finds it. The battery question as answered: held at the first start by the page of the
        // ID, it would come at the next start of the main screen (the test of the setting), over its tabs.
        prefs.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
             .putBoolean(NetworkDefaults.LAN, false).putBoolean(AirBatteryQuestion.PREF_ASKED, true).remove(SETTING)
             .commit();
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        if (!waitFor(KhandaqFirstRun::profileIsOpen, 15_000L))
        {
            firstLaunch();
        }
        assertTrue("a profile open", waitFor(KhandaqFirstRun::profileIsOpen, 90_000L));
        assertFalse(prefs.getBoolean(NetworkDefaults.UDP, true));
        assertFalse(prefs.getBoolean(NetworkDefaults.LAN, true));
        FavoritesChatHelper.ensureInitialized(app);
        // The folder of the copies of what is sent is set as the node starts (ToxStart): a profile made just now has
        // it a moment later.
        assertTrue("the folder of what is sent", waitFor(
                () -> !TextUtils.isEmpty(MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR), 60_000L));
        // The note first, then the photo, the newest line at the bottom of the chat: a text of ours that comes within
        // 5 s after a photo of ours is drawn in the photo's bubble as its caption, and its own row stands at no height
        // (ChatCaptionHelper), so a note written after the photo was never on the screen as a line of its own.
        note = "qa double tap " + SystemClock.uptimeMillis();
        noteRow = FavoritesChatHelper.sendTextMessage(note, true);
        assertTrue("the note is in Saved Messages", noteRow > 0L);
        final File jpeg = new File(app.getCacheDir(), "quick-reaction.jpg");
        writePhoto(jpeg);
        photoRow = FavoritesChatHelper.sendLocalOutgoingFile(app, jpeg.getParent(), jpeg.getName(), jpeg.length(),
                                                             false);
        assertTrue("the photo is in Saved Messages", photoRow > 0L);
        final Message noteLine = row(noteRow);
        final Message photoLine = row(photoRow);
        assertTrue("the photo after the note", photoLine.sent_timestamp > noteLine.sent_timestamp);
        assertFalse("the note is no caption of the photo", ChatCaptionHelper.is_caption_pair(photoLine, noteLine));
        Log.i(TAG, "note row " + noteRow + ", photo row " + photoRow);
    }

    /** The first launch, as a person goes: a name, Next, Continue without a password, Create profile. */
    private static void firstLaunch()
    {
        final AccessibilityNodeInfo field = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(app.getString(R.string.air_first_name_placeholder)))
            {
                if (n.isEditable())
                {
                    return n;
                }
            }
            return null;
        }, 30_000L);
        assertNotNull("the page of the name", field);
        final Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "qa");
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text));
        assertTrue("Next", clickText(app.getString(R.string.air_first_next)));
        if (waitForNode(() -> first(byText(app.getString(R.string.air_first_password_skip))), 10_000L) != null)
        {
            assertTrue(clickText(app.getString(R.string.air_first_password_skip)));
        }
        assertTrue("Create profile", clickText(app.getString(R.string.air_first_create)));
        Log.i(TAG, "first launch walked");
    }

    private static void writePhoto(final File file) throws Exception
    {
        final Bitmap bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(21, 101, 192));
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(255, 214, 0));
        canvas.drawCircle(600f, 450f, 260f, paint);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        bitmap.recycle();
    }

    @Before
    public void savedMessagesWithNoReactionOfOurs()
    {
        endSelect();
        noReply();
        prefs.edit().remove(SETTING).commit();
        FavoritesChatHelper.openChat(app);
        assertTrue("Saved Messages in front", waitFor(() -> {
            awayFromOthers();
            return chat() != null;
        }, 20_000L));
        assertTrue("the note", waitFor(() -> noteBounds() != null, 20_000L));
        assertNotNull("the photo's picture", waitForNode(QuickReactionDeviceTest::pictureNode, 20_000L));
        noneOfOurs(noteRow);
        noneOfOurs(photoRow);
        for (final String viewer : VIEWERS)
        {
            viewers.add(instr.addMonitor(viewer, null, false));
        }
    }

    @After
    public void closeWhatOpened()
    {
        for (final Instrumentation.ActivityMonitor monitor : viewers)
        {
            final Activity opened = monitor.getLastActivity();
            if (opened != null)
            {
                instr.runOnMainSync(opened::finish);
            }
            instr.removeMonitor(monitor);
        }
        viewers.clear();
        endSelect();
        noReply();
        prefs.edit().remove(SETTING).commit();
        instr.setInTouchMode(true);
    }

    // ---- the double tap ----

    @Test
    public void a_double_tap_on_a_text_puts_the_reaction_and_a_second_takes_it_back()
    {
        doubleTap(note(), "the note");
        assertTrue("the reaction of the setting on the note",
                   waitFor(() -> THUMBS_UP.equals(ours(noteRow)), REACT_MS));
        assertTrue("its chip under the note", waitFor(() -> chipUnderNote(THUMBS_UP), REACT_MS));
        assertFalse("no menu", menuUp());
        assertFalse("nothing chosen", choosing());

        doubleTap(note(), "the note again");
        assertTrue("a second double tap takes it back", waitFor(() -> ours(noteRow) == null, REACT_MS));
        assertTrue("its chip gone", waitFor(() -> !chipUnderNote(THUMBS_UP), REACT_MS));
        assertFalse("no menu", menuUp());
    }

    @Test
    public void a_tap_on_the_photo_opens_it_once_no_second_tap_can_come()
    {
        final Rect on = boundsOf(pictureNode());
        final long[] tap = tap(on.centerX(), on.centerY());
        final long opened = firstHit(tap[1] + OPEN_MS);
        assertTrue("the viewer of the photo", opened > 0L);
        final long afterPress = opened - tap[0];
        final long afterLift = opened - tap[1];
        Log.i(TAG, "a tap on the photo: its viewer started " + afterPress + " ms after the press, " + afterLift
                   + " ms after the lift (double-tap timeout " + ViewConfiguration.getDoubleTapTimeout() + " ms)");
        assertTrue("not before a second tap could come: " + afterPress + " ms after the press",
                   afterPress >= ViewConfiguration.getDoubleTapTimeout());
        assertTrue("at most " + CEILING_AFTER_LIFT_MS + " ms after the lift: " + afterLift + " ms",
                   afterLift <= CEILING_AFTER_LIFT_MS);
        SystemClock.sleep(QUIET_MS);
        assertEquals("opened once", 1, hits());
        assertNull("no reaction", ours(photoRow));
    }

    @Test
    public void a_double_tap_on_the_photo_puts_the_reaction_and_opens_nothing()
    {
        doubleTap(boundsOf(pictureNode()), "the photo");
        final boolean reacted = waitFor(() -> THUMBS_UP.equals(ours(photoRow)), REACT_MS);
        assertTrue("the reaction of the setting on the photo (its viewer started " + hits() + " times)", reacted);
        SystemClock.sleep(QUIET_MS);
        assertEquals("the photo did not open", 0, hits());
        assertFalse("no menu", menuUp());
        assertTrue("its chip under the photo", waitFor(() -> chipUnderPhoto(THUMBS_UP), REACT_MS));

        doubleTap(boundsOf(pictureNode()), "the photo again");
        assertTrue("a second double tap takes it back", waitFor(() -> ours(photoRow) == null, REACT_MS));
        SystemClock.sleep(QUIET_MS);
        assertEquals("the photo did not open", 0, hits());
    }

    // ---- what was there before ----

    @Test
    public void a_long_press_on_a_text_opens_the_messages_menu_as_before()
    {
        final Rect on = note();
        final long press = SystemClock.uptimeMillis();
        inject(press, press, MotionEvent.ACTION_DOWN, on.centerX(), on.centerY());
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 400L);
        inject(press, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, on.centerX(), on.centerY());
        assertTrue("the message's menu", waitFor(QuickReactionDeviceTest::menuUp, CHOOSE_MS));
        assertEquals("its message held", 1, MainActivity.selected_messages.size());
        SystemClock.sleep(500L);
        assertNull("no reaction", ours(noteRow));
        assertEquals("the photo did not open", 0, hits());
        closeMenu();
    }

    @Test
    public void a_swipe_on_a_text_starts_a_reply_as_before()
    {
        swipeToStart(note());
        assertTrue("a reply to the note", waitFor(() -> replyingTo() == noteRow, CHOOSE_MS));
        assertNull("no reaction", ours(noteRow));
        assertFalse("no menu", menuUp());
        assertFalse("nothing chosen", choosing());
    }

    // ---- the setting ----

    @Test
    public void the_reaction_picked_in_settings_is_the_one_a_double_tap_puts()
    {
        // The first of the bar other than the reaction by default.
        String other = null;
        for (final String emoji : HelperMessageReaction.QUICK_REACTIONS)
        {
            if ((other == null) && !THUMBS_UP.equals(emoji))
            {
                other = emoji;
            }
        }
        assertNotNull("a reaction other than the one by default", other);
        final String picked = other;
        final int tabTop = openChatsSettings();
        final int words = settingWords();
        assertNotEquals("Settings > Chats holds no Double-tap reaction", 0, words);
        final AccessibilityNodeInfo setting = onScreen(app.getString(words), tabTop);
        assertNotNull("the row of the setting", setting);
        fingerOn(setting);
        final AccessibilityNodeInfo choice = waitForNode(() -> first(saying(picked)), CHOOSE_MS);
        assertNotNull("the bar of the choice", choice);
        fingerOn(choice);
        assertTrue("the setting keeps the pick", waitFor(() -> picked.equals(prefs.getString(SETTING, null)),
                                                         REACT_MS));
        // Once the choice is gone the pick is said on the screen once: at the end of the row of the setting.
        assertTrue("its row shows it, the choice gone",
                   waitFor(() -> (saying(picked).size() == 1) && rowSays(app.getString(words), picked), REACT_MS));

        // From the main screen, as its list of chats opens a chat. An intent of the app's own context with a new task
        // brought the task to the front and started no chat.
        final Activity main = mainScreen();
        assertNotNull("the main screen in front", main);
        instr.runOnMainSync(() -> FavoritesChatHelper.openChat(main));
        assertTrue("Saved Messages in front", waitFor(() -> chat() != null, 20_000L));
        assertTrue("the note", waitFor(() -> noteBounds() != null, 20_000L));
        doubleTap(note(), "the note, after the pick");
        assertTrue("a double tap puts the pick", waitFor(() -> picked.equals(ours(noteRow)), REACT_MS));
        doubleTap(note(), "the note, after the pick, again");
        assertTrue("a second double tap takes it back", waitFor(() -> ours(noteRow) == null, REACT_MS));
    }

    // ---- a finger ----

    private static void inject(final long press, final long at, final int action, final int x, final int y)
    {
        final MotionEvent event = MotionEvent.obtain(press, at, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue(ui.injectInputEvent(event, true));
        event.recycle();
    }

    private static void sleepUntil(final long uptime)
    {
        final long left = uptime - SystemClock.uptimeMillis();
        if (left > 0L)
        {
            SystemClock.sleep(left);
        }
    }

    /** A tap held PRESS_MS: the times of its press and of its lift. */
    private static long[] tap(final int x, final int y)
    {
        final long press = SystemClock.uptimeMillis();
        inject(press, press, MotionEvent.ACTION_DOWN, x, y);
        sleepUntil(press + PRESS_MS);
        final long lift = SystemClock.uptimeMillis();
        inject(press, lift, MotionEvent.ACTION_UP, x, y);
        return new long[]{press, lift};
    }

    private static void doubleTap(final Rect on, final String what)
    {
        final long[] first = tap(on.centerX(), on.centerY());
        sleepUntil(first[0] + GAP_MS);
        final long[] second = tap(on.centerX(), on.centerY());
        Log.i(TAG, "a double tap on " + what + ": the presses " + (second[0] - first[0]) + " ms apart, held "
                   + (first[1] - first[0]) + " and " + (second[1] - second[0]) + " ms (double-tap timeout "
                   + ViewConfiguration.getDoubleTapTimeout() + " ms)");
    }

    /** From the middle of {@code on} toward the start edge, by four tenths of the screen's width. */
    private static void swipeToStart(final Rect on)
    {
        final int width = app.getResources().getDisplayMetrics().widthPixels;
        final boolean rtl = TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL;
        final int fromX = on.centerX();
        final int toX = Math.max(1, Math.min(width - 1, fromX + (rtl ? 1 : -1) * (int) (0.4f * width)));
        final int y = on.centerY();
        final long press = SystemClock.uptimeMillis();
        inject(press, press, MotionEvent.ACTION_DOWN, fromX, y);
        for (int step = 1; step <= SWIPE_STEPS; step++)
        {
            sleepUntil(press + step * SWIPE_STEP_MS);
            inject(press, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                   fromX + (toX - fromX) * step / SWIPE_STEPS, y);
        }
        sleepUntil(press + (SWIPE_STEPS + 5) * SWIPE_STEP_MS);
        inject(press, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, toX, y);
        Log.i(TAG, "a swipe on the note: " + Math.abs(toX - fromX) + " px in " + (SystemClock.uptimeMillis() - press)
                   + " ms");
    }

    /** A tap in the middle of the node. */
    private static void fingerOn(final AccessibilityNodeInfo node)
    {
        final Rect on = boundsOf(node);
        tap(on.centerX(), on.centerY());
        SystemClock.sleep(800L);
    }

    private static Rect boundsOf(final AccessibilityNodeInfo node)
    {
        assertNotNull(node);
        final Rect at = new Rect();
        node.getBoundsInScreen(at);
        return at;
    }

    // ---- what the app holds ----

    private static Message row(final long id)
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().idEq(id).toList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Our reaction on the row, as its database keeps it; null for none. */
    private static String ours(final long id)
    {
        final Message m = row(id);
        return (m == null) ? null : HelperMessageReaction.actorEmoji(m.reactions, HelperMessageReaction.OWN_MARKER);
    }

    /** A reaction of ours that a test before left on the row is taken back, as the menu's bar would. */
    private static void noneOfOurs(final long id)
    {
        final String left = ours(id);
        if (left != null)
        {
            HelperMessageReaction.toggleOwnFriendReaction(row(id), left);
            assertTrue("our reaction taken back before the test", waitFor(() -> ours(id) == null, REACT_MS));
        }
    }

    /** The row the field is set to answer, -1 for none. */
    private static long replyingTo()
    {
        final Long id = onMain(() -> {
            final MessageReplyHelper.ReplyMeta meta = ChatReplyPreviewController.peekPending();
            return (meta == null) ? -1L : meta.localMessageId;
        });
        return (id == null) ? -1L : id;
    }

    private static void noReply()
    {
        instr.runOnMainSync(ChatReplyPreviewController::clear);
    }

    private int hits()
    {
        int sum = 0;
        for (final Instrumentation.ActivityMonitor monitor : viewers)
        {
            sum += monitor.getHits();
        }
        return sum;
    }

    /** When a viewer was first seen starting, looked for every 5 ms until {@code end}; -1 when none did. */
    private long firstHit(final long end)
    {
        while (SystemClock.uptimeMillis() < end)
        {
            if (hits() > 0)
            {
                return SystemClock.uptimeMillis();
            }
            SystemClock.sleep(5L);
        }
        return (hits() > 0) ? SystemClock.uptimeMillis() : -1L;
    }

    // ---- what the screen shows ----

    /** Whether the chip of {@code emoji} stands under the note. */
    private static boolean chipUnderNote(final String emoji)
    {
        return chipUnder(QuickReactionDeviceTest::isNote, emoji);
    }

    /** Whether the chip of {@code emoji} stands under the photo. */
    private static boolean chipUnderPhoto(final String emoji)
    {
        return chipUnder(view -> view.getId() == R.id.ft_preview_image, emoji);
    }

    private static boolean chipUnder(final Predicate<View> part, final String emoji)
    {
        final MessageListActivity chat = chat();
        if (chat == null)
        {
            return false;
        }
        return Boolean.TRUE.equals(onMain(() -> {
            final View item = itemOf(lowest(chat.getWindow().getDecorView(), null, part));
            final View chips = (item == null) ? null : item.findViewById(R.id.reactions_row);
            return (chips != null) && chips.isShown() && says(chips, emoji);
        }));
    }

    private static boolean isNote(final View view)
    {
        return (view.getId() == R.id.m_text) && (view instanceof TextView)
               && String.valueOf(((TextView) view).getText()).contains(note);
    }

    /** Whether a shown text in {@code view} is {@code emoji}, alone or with its count. */
    private static boolean says(final View view, final String emoji)
    {
        if ((view instanceof TextView) && view.isShown())
        {
            final String words = String.valueOf(((TextView) view).getText());
            if (words.equals(emoji) || words.startsWith(emoji + " "))
            {
                return true;
            }
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                if (says(group.getChildAt(i), emoji))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** The lowest shown view on the screen that {@code is}, or null. On the main thread. */
    private static View lowest(final View view, final View best, final Predicate<View> is)
    {
        View found = best;
        if (is.test(view) && view.isShown())
        {
            final int[] at = new int[2];
            view.getLocationOnScreen(at);
            int[] bestAt = null;
            if (found != null)
            {
                bestAt = new int[2];
                found.getLocationOnScreen(bestAt);
            }
            if ((bestAt == null) || (at[1] > bestAt[1]))
            {
                found = view;
            }
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                found = lowest(group.getChildAt(i), found, is);
            }
        }
        return found;
    }

    /** The line of the list that holds {@code view}, or null. */
    private static View itemOf(final View view)
    {
        View at = view;
        while ((at != null) && !(at.getParent() instanceof RecyclerView))
        {
            at = (at.getParent() instanceof View) ? (View) at.getParent() : null;
        }
        return at;
    }

    /** Where the note's words stand on the screen, the lowest of them; null while Saved Messages does not show them. */
    private static Rect noteBounds()
    {
        final MessageListActivity chat = chat();
        if (chat == null)
        {
            return null;
        }
        return onMain(() -> {
            final View words = lowest(chat.getWindow().getDecorView(), null, QuickReactionDeviceTest::isNote);
            if ((words == null) || (words.getWidth() == 0) || (words.getHeight() == 0))
            {
                return null;
            }
            final int[] at = new int[2];
            words.getLocationOnScreen(at);
            return new Rect(at[0], at[1], at[0] + words.getWidth(), at[1] + words.getHeight());
        });
    }

    /** Where the note's words stand; the test fails where they are not on the screen. */
    private static Rect note()
    {
        final Rect on = noteBounds();
        assertNotNull("the note's words on the screen", on);
        return on;
    }

    /** The node of the lowest picture on the screen, or null. */
    private static AccessibilityNodeInfo pictureNode()
    {
        return lowestNode(pictureId, n -> true);
    }

    private static AccessibilityNodeInfo lowestNode(final String id, final Predicate<AccessibilityNodeInfo> is)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null)
        {
            return null;
        }
        AccessibilityNodeInfo best = null;
        int bestTop = Integer.MIN_VALUE;
        for (final AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(id))
        {
            final Rect at = new Rect();
            n.getBoundsInScreen(at);
            if (n.isVisibleToUser() && is.test(n) && (at.top > bestTop))
            {
                best = n;
                bestTop = at.top;
            }
        }
        return best;
    }

    // ---- Settings > Chats ----

    /**
     * Settings > Chats by a finger: the main screen as a person opens the app, the tab of Settings in its bar, then the
     * row of Chats. The runner closes every screen of the app between tests and Saved Messages opens alone, so no main
     * screen lies under it to go back to. Gives the top of the bar, under which nothing of the section is tapped.
     */
    private static int openChatsSettings()
    {
        final Intent main = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(main);
        main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        app.startActivity(main);
        final String settings = app.getString(R.string.tab_settings);
        final AccessibilityNodeInfo tab = waitForNode(() -> lowestSaying(settings), 20_000L);
        assertNotNull("the tab of Settings", tab);
        final int tabTop = boundsOf(tab).top;
        fingerOn(tab);
        final String chats = app.getString(R.string.air_pref_section_chats);
        final AccessibilityNodeInfo row = waitForNode(() -> {
            AccessibilityNodeInfo best = null;
            for (final AccessibilityNodeInfo n : saying(chats))
            {
                if ((boundsOf(n).bottom <= tabTop) && ((best == null) || (boundsOf(n).top < boundsOf(best).top)))
                {
                    best = n;
                }
            }
            return best;
        }, 10_000L);
        assertNotNull("the row of Chats in Settings", row);
        fingerOn(row);
        return tabTop;
    }

    /** The words of the setting, by their name: 0 where the app has none (the code before the double tap). */
    private static int settingWords()
    {
        final int id = app.getResources().getIdentifier("quick_reaction_setting", "string", app.getPackageName());
        return (id != 0) ? id : app.getResources().getIdentifier("quick_reaction_setting", "string",
                                                                 R.class.getPackage().getName());
    }

    /** The node that says {@code words}, brought above {@code bottom} if it is not there yet; null for none. */
    private static AccessibilityNodeInfo onScreen(final String words, final int bottom)
    {
        for (int tries = 0; tries < 8; tries++)
        {
            AccessibilityNodeInfo off = null;
            for (final AccessibilityNodeInfo n : byText(words))
            {
                if (words.contentEquals(n.getText() == null ? "" : n.getText()))
                {
                    if (n.isVisibleToUser() && (boundsOf(n).bottom <= bottom))
                    {
                        return n;
                    }
                    off = n;
                }
            }
            if ((off != null) && !off.isVisibleToUser())
            {
                off.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());
            }
            else
            {
                scrollForward();
            }
            SystemClock.sleep(800L);
        }
        return null;
    }

    private static void scrollForward()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final AccessibilityNodeInfo list = (root == null) ? null : scrollable(root);
        if (list != null)
        {
            list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        }
    }

    private static AccessibilityNodeInfo scrollable(final AccessibilityNodeInfo node)
    {
        if (node.isScrollable())
        {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++)
        {
            final AccessibilityNodeInfo child = node.getChild(i);
            final AccessibilityNodeInfo found = (child == null) ? null : scrollable(child);
            if (found != null)
            {
                return found;
            }
        }
        return null;
    }

    /** The shown nodes of any window that say exactly {@code words}, in their text or their description. */
    private static List<AccessibilityNodeInfo> saying(final String words)
    {
        final List<AccessibilityNodeInfo> out = new ArrayList<>();
        final List<AccessibilityNodeInfo> roots = new ArrayList<>();
        for (final AccessibilityWindowInfo window : ui.getWindows())
        {
            final AccessibilityNodeInfo root = window.getRoot();
            if (root != null)
            {
                roots.add(root);
            }
        }
        if (roots.isEmpty() && (ui.getRootInActiveWindow() != null))
        {
            roots.add(ui.getRootInActiveWindow());
        }
        for (final AccessibilityNodeInfo root : roots)
        {
            for (final AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(words))
            {
                if (n.isVisibleToUser() && (words.contentEquals(n.getText() == null ? "" : n.getText())
                                            || words.contentEquals(n.getContentDescription() == null
                                                                   ? "" : n.getContentDescription())))
                {
                    out.add(n);
                }
            }
        }
        return out;
    }

    /** Whether the row whose title is {@code title} (its nearest clickable node) says {@code value} inside it. */
    private static boolean rowSays(final String title, final String value)
    {
        for (final AccessibilityNodeInfo n : saying(title))
        {
            AccessibilityNodeInfo row = n;
            while ((row != null) && !row.isClickable())
            {
                row = row.getParent();
            }
            if ((row != null) && holds(row, value))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean holds(final AccessibilityNodeInfo node, final String words)
    {
        if (words.contentEquals(node.getText() == null ? "" : node.getText()))
        {
            return true;
        }
        for (int i = 0; i < node.getChildCount(); i++)
        {
            final AccessibilityNodeInfo child = node.getChild(i);
            if ((child != null) && holds(child, words))
            {
                return true;
            }
        }
        return false;
    }

    private static AccessibilityNodeInfo lowestSaying(final String words)
    {
        AccessibilityNodeInfo best = null;
        for (final AccessibilityNodeInfo n : saying(words))
        {
            if ((best == null) || (boundsOf(n).top > boundsOf(best).top))
            {
                best = n;
            }
        }
        return best;
    }

    // ---- plumbing ----

    /**
     * A dialog of the system over ours goes with Back. The launcher is the active window only while the chat starts
     * (the runner finishes every screen between tests): nothing is done about it.
     */
    private static void awayFromOthers()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final CharSequence of = (root == null) ? null : root.getPackageName();
        if ((of != null) && ("android".contentEquals(of) || "com.android.systemui".contentEquals(of)))
        {
            Log.i(TAG, "a window of " + of + " over the app: Back");
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            SystemClock.sleep(800L);
        }
    }

    /**
     * What {@code what} gives on the main thread. No assertion runs there: one that failed would end the app's process,
     * and the run with it.
     */
    private static <T> T onMain(final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        instr.runOnMainSync(() -> got.set(what.get()));
        return got.get();
    }

    /** The message's menu is up (AirMessagePopup, a window of its own): its Select is in the active window. */
    private static boolean menuUp()
    {
        for (final AccessibilityNodeInfo n : byText(app.getString(R.string.air_msg_select)))
        {
            if (app.getString(R.string.air_msg_select).contentEquals(n.getText() == null ? "" : n.getText()))
            {
                return true;
            }
        }
        return false;
    }

    /** Back out of the message's menu, if it is up: nothing done, its message let go. */
    private static void closeMenu()
    {
        if (menuUp())
        {
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            waitFor(() -> !menuUp(), 5000L);
        }
    }

    /** No menu, no bar of Select, nothing chosen. */
    private static void endSelect()
    {
        closeMenu();
        instr.runOnMainSync(() -> {
            if (MessageListActivity.amode != null)
            {
                MessageListActivity.amode.finish();
            }
            ToolbarActionMode.clear_selection();
        });
    }

    private static boolean choosing()
    {
        final boolean[] on = {false};
        instr.runOnMainSync(() -> on[0] = MessageListActivity.amode != null);
        return on[0];
    }

    /** Saved Messages in front, or null. */
    private static MessageListActivity chat()
    {
        final MessageListActivity[] found = {null};
        instr.runOnMainSync(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                if (a instanceof MessageListActivity)
                {
                    found[0] = (MessageListActivity) a;
                }
            }
        });
        return found[0];
    }

    /** The main screen in front, or null. */
    private static MainActivity mainScreen()
    {
        final MainActivity[] found = {null};
        instr.runOnMainSync(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                if (a instanceof MainActivity)
                {
                    found[0] = (MainActivity) a;
                }
            }
        });
        return found[0];
    }

    /** The nodes with the text in the active window, else in any other window on the display. */
    private static List<AccessibilityNodeInfo> byText(final String text)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final List<AccessibilityNodeInfo> found = new ArrayList<>();
        if (root != null)
        {
            found.addAll(root.findAccessibilityNodeInfosByText(text));
        }
        if (found.isEmpty())
        {
            for (final AccessibilityWindowInfo window : ui.getWindows())
            {
                final AccessibilityNodeInfo other = window.getRoot();
                if (other != null)
                {
                    found.addAll(other.findAccessibilityNodeInfosByText(text));
                }
            }
        }
        return found;
    }

    private static AccessibilityNodeInfo first(final List<AccessibilityNodeInfo> nodes)
    {
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** Clicks the node that says {@code text}, or the nearest clickable one around it. */
    private static boolean clickText(final String text)
    {
        final AccessibilityNodeInfo found = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(text))
            {
                if (text.contentEquals(n.getText() == null ? "" : n.getText())
                    || text.contentEquals(n.getContentDescription() == null ? "" : n.getContentDescription()))
                {
                    return n;
                }
            }
            return null;
        }, 15_000L);
        AccessibilityNodeInfo at = found;
        while ((at != null) && !at.isClickable())
        {
            at = at.getParent();
        }
        final boolean done = (at != null) && at.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        SystemClock.sleep(1500L);
        return done;
    }

    interface NodeSource
    {
        AccessibilityNodeInfo get();
    }

    private static AccessibilityNodeInfo waitForNode(final NodeSource source, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            final AccessibilityNodeInfo n = source.get();
            if (n != null)
            {
                return n;
            }
            SystemClock.sleep(250L);
        }
        while (SystemClock.uptimeMillis() < end);
        return null;
    }

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
