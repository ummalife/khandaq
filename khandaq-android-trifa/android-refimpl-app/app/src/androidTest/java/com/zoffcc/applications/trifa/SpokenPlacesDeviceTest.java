package com.zoffcc.applications.trifa;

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
import android.net.Uri;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.Message;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (APP-13, docs/SPOKEN.md sections 4 and 5): the places of section 5 that the JVM's tests check by their source
 * alone, on a device, with the app's own classes and the test's own UiAutomation as the screen reader: what an
 * accessibility service is given as each place shows its words, each event timed when the app sent it, the place's
 * state read as the event came (on the app's main thread, where UiAutomation's listener runs) and its node read right
 * after. The band of no network says its title once it stands open, and not the words that follow; the band of a
 * message says the sender and the text once it came down, and nothing when it is put away on its way; the plate of the
 * preview's counter says a failed edit each time it shows it; the line over Send of New contact says a request that did
 * not go each time; the page of a request on its way says its title as its pane's; the swap of a call's pictures by
 * the person's own double tap gives TalkBack's focus to the small picture, which a change from the other side does not;
 * and the card of a link, drawn anew at Add to contacts, gives the focus that stood on Add, TalkBack's or a keyboard's,
 * to Open chat in its place and says "Request sent" by its line after it (APP-13 a2), the focus on Show the whole ID
 * going to Hide the ID; the line of the verdict of New contact says a change of its kind once, and not each key
 * (APP-13 a3); the link of New contact that offers a member of a group a request gives the focus on it, TalkBack's or
 * a keyboard's, to the line of the verdict as the offer waits and the link goes (APP-13 a7); the message a quote
 * brings up, near it or far off, takes TalkBack's focus that stood on the quote as it glows, which a focus elsewhere
 * and a keyboard's do not follow (APP-13 a11); and the line under the field of a chat, as its panels make it, says
 * plain words once by itself as it shows them, nothing of words that end on their way, and words with Details by an
 * announcement (APP-13 a14). The card of a link, drawn again in place (APP-15 level 6), keeps the focus on an Add whose
 * request fails, TalkBack's or a keyboard's, and says why once, by the line under it, and not again as the same link
 * comes, as the whole ID shows and as the card comes back from a screen over it, giving the focus to no control then.
 * No profile is made, so Tox never starts and a request never goes: UDP and the local network are off before the app's
 * first start, and the card's actions are the test's, which only write down what was asked and answer Add as the test
 * says. No call is made and no camera opens: the call's own layout stands over the app's first screen.
 */
@RunWith(AndroidJUnit4.class)
public class SpokenPlacesDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    /** A whole ID with its check and a key toxcore takes (AirNewContactModelTest). */
    private static final String ADDRESS = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855"
                                          + "D34D34D37CB5";
    /** Our own key on the card of a link: another than the link's, so the card is a person's who is no contact. */
    private static final String SELF_KEY = "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B2";
    /** The key of ADDRESS alone: 64 characters, a key and never an ID short of 12 (APP-13 a7). */
    private static final String KEY = ADDRESS.substring(0, 64);
    /** The test's member of a group and the group, of no group the app has: nothing is offered to them. */
    private static final String MEMBER = "Amina";
    private static final String GROUP = "Book club";
    private static final String GROUP_ID = "6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A";
    /** The rows of the log of the jumps (APP-13 a11), each an entry of ours as the log draws it. */
    private static final int ROWS = 40;
    /** A message a few rows under the top of the log: the glide has it from its start. */
    private static final int NEAR = 12;
    /** A message past ReplyTargetJump.GLIDE_ROWS rows under the last row shown: the log jumps near it, then glides. */
    private static final int FAR = 30;
    /** Past the glide and the post after it that lights the message and gives the focus (ReplyTargetJump.flash). */
    private static final long JUMP_MS = 2500L;
    /** Past the words a view keeps for a screen reader (SpokenOnce.SAYING_MS), so each show stands alone. */
    private static final long AFTER_MS = SpokenOnce.SAYING_MS + 500L;
    /** The words of the test's probe in the window of the card: before a screen comes over the card, and after it. */
    private static final String PROBE_ONE = "way back probe one";
    private static final String PROBE_TWO = "way back probe two";
    /** The ids AirCallStageController finds in its screen. */
    private static final int[] CALL_IDS = {R.id.calling_activity_top_viewgroup, R.id.video_view,
                                           R.id.video_box_self_preview_01, R.id.camera_surfaceview,
                                           R.id.air_call_chrome, R.id.air_call_top_bar, R.id.air_call_head_zone,
                                           R.id.air_call_head, R.id.air_call_avatar_slot, R.id.air_call_link_row,
                                           R.id.air_call_title_line, R.id.air_call_name, R.id.right_left_text_1,
                                           R.id.bottom, R.id.air_call_link_mark};

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    @Nullable
    private static Uri photo;
    @Nullable
    private String scaleBefore;
    @Nullable
    private ActivityScenario<? extends Activity> scenario;
    /** What the test put over the app's first screen, taken away after it. */
    @Nullable
    private View put;

    /** An event of the app as the service got it: the place's state as it came, its node read right after. */
    private static final class Seen
    {
        final long at;
        final int type;
        final int changes;
        final String state;
        final int live;
        final boolean visible;
        final String id;
        final String words;
        /** The description the event carries, as the view had it when the event was sent; "" for none. */
        final String described;

        Seen(final long at, final String state, final AccessibilityEvent event,
             @Nullable final AccessibilityNodeInfo node)
        {
            this.at = at;
            this.state = state;
            this.type = event.getEventType();
            this.changes = event.getContentChangeTypes();
            this.live = (node == null) ? NONE : node.getLiveRegion();
            this.visible = (node != null) && node.isVisibleToUser();
            final String name = (node == null) ? null : node.getViewIdResourceName();
            this.id = (name == null) ? "" : name.substring(name.indexOf('/') + 1);
            this.described = (event.getContentDescription() == null) ? ""
                                                                     : event.getContentDescription().toString();
            if ((type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
                || (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
            {
                this.words = TextUtils.join("", event.getText());
            }
            else if ((node != null) && !TextUtils.isEmpty(node.getContentDescription()))
            {
                this.words = node.getContentDescription().toString();
            }
            else
            {
                this.words = ((node == null) || (node.getText() == null)) ? "" : node.getText().toString();
            }
        }

        boolean announcement()
        {
            return type == AccessibilityEvent.TYPE_ANNOUNCEMENT;
        }

        /** A pane that came or a pane's title that changed: a screen reader says the title. */
        boolean pane()
        {
            return (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                   && ((changes & (AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
                                   | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE)) != 0);
        }

        boolean byLiveRegion()
        {
            return (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) && (live != NONE);
        }

        /** TalkBack's focus given to an element, which a screen reader says as it comes to it. */
        boolean focused()
        {
            return type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED;
        }

        @Override
        public String toString()
        {
            final String kind;
            if (announcement())
            {
                kind = "announcement";
            }
            else if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            {
                kind = "window changes=" + changes;
            }
            else if (focused())
            {
                kind = "focus id=" + id;
            }
            else
            {
                kind = "change live=" + live + " id=" + id + " types=" + changes;
            }
            return "+" + at + " " + kind + " [" + state + "] visible=" + visible + " '" + words + "'";
        }
    }

    @BeforeClass
    public static void theNetworkOffAndAPhoto() throws IOException
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        // The helpers' context, as a profile's start gives it (ToxStart): with no profile no screen gave one.
        instr.runOnMainSync(() -> ToxStart.takeApplicationContextIfNone(app));
        final File file = new File(app.getCacheDir(), "a11y-places-1.jpg");
        final Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
        new Canvas(bitmap).drawColor(Color.rgb(21, 101, 192));
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        bitmap.recycle();
        photo = Uri.fromFile(file);
    }

    @Before
    public void theAnimationsKept()
    {
        scaleBefore = shell("settings get global animator_duration_scale").trim();
    }

    @After
    public void allAway()
    {
        ui.setOnAccessibilityEventListener(null);
        spoken(false);
        final View mine = put;
        put = null;
        instr.runOnMainSync(() -> {
            takeAway(mine);
            AirBand.dismiss(false);
        });
        quietNotice();
        if (scenario != null)
        {
            scenario.close();
            scenario = null;
        }
        if ((scaleBefore != null) && !scaleBefore.isEmpty() && !"null".equals(scaleBefore))
        {
            shell("settings put global animator_duration_scale " + scaleBefore);
        }
        else
        {
            shell("settings delete global animator_duration_scale");
        }
    }

    @Test
    public void the_band_of_no_network_says_its_title_once_it_stands_open_and_not_its_next_words()
    {
        final Activity screen = firstScreen();
        final String title = app.getString(R.string.air_network_title_offline);
        final String connecting = app.getString(R.string.air_network_title_connecting);
        final Predicate<Seen> place = s -> "air_no_network_title".equals(s.id) || title.equals(s.words)
                                           || connecting.equals(s.words);
        for (final boolean motion : new boolean[]{true, false})
        {
            motion(motion);
            quietNotice();
            final AirNoNetworkBand band = onMain(() -> {
                final AirNoNetworkBand made = (AirNoNetworkBand) LayoutInflater.from(screen).inflate(
                        R.layout.air_no_network_band, null, false);
                final LinearLayout column = new LinearLayout(screen);
                column.setOrientation(LinearLayout.VERTICAL);
                column.addView(made, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
                final TextView under = new TextView(screen);
                under.setText("Chats");
                column.addView(under);
                takeAway(put);
                put = column;
                screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                           ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                           Gravity.CENTER));
                return made;
            });
            SystemClock.sleep(1500L);
            assertEquals("the test's band the only one up", 1, bandsUp());
            assertEquals("gone until the network goes", View.GONE, (int) onMain(band::getVisibility));
            // Standing open: no motion of its own under way, in sight.
            final Supplier<String> state = () -> ((band.motion == null) && (band.getVisibility() == View.VISIBLE))
                                                 ? "open" : "opening";
            final long open = NoNetworkNotice.SHOW_AFTER_MS
                              + (motion ? onMain(() -> AirUi.duration(app, R.integer.kq_dur_layout)) : 0L);
            final List<Seen> came = during(() -> AirNoNetworkBand.networkChanged(false), state, open + AFTER_MS + 500L);
            log("the band of no network comes, animations " + onOff(motion), came);
            final List<Seen> told = told(came, place);
            assertEquals("said once: " + came, 1, told.size());
            final Seen said = told.get(0);
            assertTrue("by its title, a live region: " + came, said.byLiveRegion());
            assertEquals("its title alone", title, said.words);
            assertEquals("once it stands open: " + came, "open", said.state);
            assertTrue("not before " + open + " ms: " + came, said.at >= open);
            assertTrue("seen as it is said: " + came, said.visible);
            final List<Seen> next = during(() -> AirNoNetworkBand.networkChanged(true), state, AFTER_MS);
            log("the band says Connecting, animations " + onOff(motion), next);
            assertEquals("its next words show", connecting,
                         onMain(() -> ((TextView) band.findViewById(R.id.air_no_network_title)).getText().toString()));
            assertTrue("and are not said: " + next, told(next, place).isEmpty());
        }
    }

    @Test
    public void the_band_of_a_message_says_its_words_once_it_came_down_and_nothing_put_away_on_its_way()
    {
        openPreview();
        final AirBand.Content content = new AirBand.Content("Amina", "See you at five", AirTileView.Kind.PERSON,
                                                            "Amina", 0, null, AirBand.Content.Opens.FRIEND, null,
                                                            R.string.air_band_hint_chat);
        final String words = onMain(() -> content.spoken(SpokenJoin.of(app)));
        final Predicate<Seen> place = s -> words.equals(s.words);
        // Down: the band of the moment where it rests, its motion over.
        final Supplier<String> state = () -> {
            final View band = (View) field(null, AirBand.class, "band");
            return (band == null) ? "none" : (band.getTranslationY() == 0f) ? "down" : "coming";
        };
        for (final boolean motion : new boolean[]{true, false})
        {
            motion(motion);
            final long down = motion ? onMain(() -> AirUi.duration(app, R.integer.kq_dur_layout)) : 0L;
            final AtomicBoolean shown = new AtomicBoolean();
            final List<Seen> came = during(() -> shown.set(AirBand.show(content)), state, down + AFTER_MS);
            log("the band of a message comes, animations " + onOff(motion), came);
            assertTrue("the band up over a screen with content", shown.get());
            final List<Seen> told = told(came, place);
            assertEquals("said once: " + came, 1, told.size());
            final Seen said = told.get(0);
            assertTrue("by its words, a live region: " + came, said.byLiveRegion());
            assertEquals("once it came down: " + came, "down", said.state);
            assertTrue("not before " + down + " ms: " + came, said.at >= down);
            assertTrue("seen as it is said: " + came, said.visible);
            instr.runOnMainSync(() -> AirBand.dismiss(false));
            SystemClock.sleep(500L);
        }
        motion(true);
        final AtomicBoolean shown = new AtomicBoolean();
        final List<Seen> seen = listen(state);
        instr.runOnMainSync(() -> shown.set(AirBand.show(content)));
        // Put away while it comes down: its motion under way, a third of it.
        SystemClock.sleep(onMain(() -> AirUi.duration(app, R.integer.kq_dur_layout)) / 3);
        instr.runOnMainSync(() -> AirBand.dismiss(false));
        SystemClock.sleep(AFTER_MS);
        final List<Seen> away = stop(seen);
        log("the band of a message put away on its way", away);
        assertTrue("the band up", shown.get());
        assertTrue("nothing said: " + away, told(away, place).isEmpty());
    }

    @Test
    public void the_plate_of_the_counter_says_a_failed_edit_each_time_it_shows_it()
    {
        final MediaSendPreviewActivity preview = openPreview();
        final String words = app.getString(R.string.media_send_edit_failed);
        final Predicate<Seen> place = s -> "media_preview_counter".equals(s.id) || words.equals(s.words);
        final long stay = onMain(() -> AirComposerNotice.stayMs(preview, false));
        for (int time = 1; time <= 2; time++)
        {
            final AtomicReference<Throwable> failed = new AtomicReference<>();
            final List<Seen> shown = during(() -> call(preview, MediaSendPreviewActivity.class, "sayEditFailed",
                                                       new Class<?>[0], new Object[0], failed),
                                            () -> "", stay + AFTER_MS);
            log("the plate says a failed edit, time " + time, shown);
            assertNull("the preview said it", failed.get());
            final List<Seen> told = told(shown, place);
            assertEquals("said once, the counter coming back after it not: " + shown, 1, told.size());
            final Seen said = told.get(0);
            assertTrue("by the plate, a live region: " + shown, said.byLiveRegion());
            assertEquals(words, said.words);
            assertTrue("seen as it is said: " + shown, said.visible);
        }
    }

    @Test
    public void the_line_over_send_says_a_request_that_did_not_go_each_time()
    {
        final AirNewContactActivity contact = openNewContact();
        final View send = (View) field(contact, AirNewContactActivity.class, "send");
        final TextView line = (TextView) field(contact, AirNewContactActivity.class, "sendError");
        assertNotNull(send);
        assertNotNull(line);
        assertTrue("Send on for a whole ID", onMain(send::isEnabled));
        final String error = app.getString(R.string.add_friend_failed_not_ready);
        final Predicate<Seen> place = s -> error.equals(s.words);
        for (int time = 1; time <= 2; time++)
        {
            final List<Seen> tapped = during(send::performClick, () -> "", AFTER_MS);
            log("Send taps with no profile, time " + time, tapped);
            assertEquals("the line shows why", error, onMain(() -> line.getText().toString()));
            assertTrue("the line in sight", onMain(line::isShown));
            final List<Seen> told = told(tapped, place);
            assertEquals("said once: " + tapped, 1, told.size());
            final Seen said = told.get(0);
            assertTrue("by the line, a live region: " + tapped, said.byLiveRegion());
            assertTrue("seen as it is said: " + tapped, said.visible);
        }
    }

    @Test
    public void the_page_of_a_request_on_its_way_says_its_title_as_its_panes()
    {
        final AirNewContactActivity contact = openNewContact();
        final String title = app.getString(R.string.air_nc_sent_title);
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final List<Seen> sent = during(() -> call(contact, AirNewContactActivity.class, "showSent",
                                                  new Class<?>[]{String.class, String.class, boolean.class},
                                                  new Object[]{ADDRESS.substring(0, 64), ADDRESS, true}, failed),
                                       () -> "", AFTER_MS);
        log("the page of a request on its way", sent);
        assertNull("the page shown", failed.get());
        final List<Seen> told = told(sent, s -> s.words.contains(title));
        assertEquals("said once: " + sent, 1, told.size());
        assertTrue("as the title of its pane: " + sent, told.get(0).pane());
        assertEquals("its title: " + sent, title, told.get(0).words);
    }

    @Test
    public void the_persons_swap_takes_talkbacks_focus_to_the_small_picture_and_the_other_side_moves_none()
    {
        final Activity screen = firstScreen();
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final AtomicReference<String> clash = new AtomicReference<>();
        final AirCallStageController stage = onMain(() -> {
            try
            {
                final View call = LayoutInflater.from(screen).inflate(R.layout.activity_calling, null, false);
                put = call;
                screen.addContentView(call, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                         ViewGroup.LayoutParams.MATCH_PARENT));
                // Each id the stage finds is the call's own, none of the screen's under it.
                for (final int id : CALL_IDS)
                {
                    if (!inside(screen.findViewById(id), call))
                    {
                        clash.set(app.getResources().getResourceEntryName(id));
                        return null;
                    }
                }
                // Your camera's box and its preview shown, as when your camera is on; no camera opens.
                call.findViewById(R.id.video_box_self_preview_01).setVisibility(View.VISIBLE);
                call.findViewById(R.id.camera_surfaceview).setVisibility(View.VISIBLE);
                return new AirCallStageController(screen);
            }
            catch (final RuntimeException e)
            {
                failed.set(e);
                return null;
            }
        });
        assertNull("the ids of the call its own", clash.get());
        assertNull("the call's stage over the screen", failed.get());
        assertNotNull(stage);
        final View self = onMain(() -> screen.findViewById(R.id.video_box_self_preview_01));
        final View remote = onMain(() -> screen.findViewById(R.id.video_view));
        // The other person's picture comes, as its first frame tells the stage (CustomVideoImageView).
        instr.runOnMainSync(() -> {
            setField(remote, CustomVideoImageView.class, "hasPicture", true);
            stage.requestRelayout();
        });
        settle();
        assertSame("your picture the small one", self, field(stage, AirCallStageController.class, "wiredSmall"));
        spoken(true);
        onMain(() -> self.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on your picture; the service has it on " + serviceFocus(),
                   onMain(self::isAccessibilityFocused));
        // The person's double tap: TalkBack clicks the node its focus stands on.
        assertTrue("the tap", onMain(() -> self.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)));
        settle();
        assertSame("theirs the small one now", remote, field(stage, AirCallStageController.class, "wiredSmall"));
        assertEquals("TalkBack's focus on the small picture they moved", "video_view", serviceFocus());
        // From the other side: their picture goes, and the pictures swap back by themselves.
        instr.runOnMainSync(() -> {
            setField(remote, CustomVideoImageView.class, "hasPicture", false);
            stage.requestRelayout();
        });
        settle();
        assertSame("swapped back", self, field(stage, AirCallStageController.class, "wiredSmall"));
        log("the pictures swapped back from the other side: TalkBack's focus on " + serviceFocus(), new ArrayList<>());
        assertNotEquals("no focus moved to the picture that came back small", "video_box_self_preview_01",
                        serviceFocus());
    }

    @Test
    public void the_card_of_a_link_says_a_request_sent_by_its_line_after_talkbacks_focus_comes_to_open_chat()
    {
        final List<String> calls = new ArrayList<>();
        final LinkCardActivity card = openCard(calls);
        spoken(true);
        final TextView add = control(card, LinkCardActivity.ACTION_KEY);
        assertEquals(app.getString(R.string.link_card_add), onMain(() -> add.getText().toString()));
        onMain(() -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Add to contacts; the service has it on " + serviceFocusWords(),
                   onMain(add::isAccessibilityFocused));
        final String sent = app.getString(R.string.link_card_status_request_sent);
        final String chat = app.getString(R.string.link_card_open_chat);
        // The person's double tap: TalkBack clicks the node its focus stands on.
        final List<Seen> tapped = during(
                () -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null), () -> "", AFTER_MS);
        log("Add to contacts on the card of a link, TalkBack's focus on it", tapped);
        assertEquals("the request asked for once", List.of("add:" + ADDRESS), calls);
        final List<Seen> told = told(tapped, s -> sent.equals(s.words));
        assertEquals("said once: " + tapped, 1, told.size());
        final Seen said = told.get(0);
        assertTrue("by the line of the relation, a live region: " + tapped, said.byLiveRegion());
        assertTrue("seen as it is said: " + tapped, said.visible);
        final int focus = first(tapped, s -> s.focused() && chat.equals(s.words));
        assertTrue("TalkBack's focus given to Open chat in the place of Add: " + tapped, focus >= 0);
        assertTrue("before the words, so they come after its name: " + tapped, focus < tapped.indexOf(said));
        assertEquals("the focus stays on Open chat", chat, serviceFocusWords());
        assertEquals("nothing announced: " + tapped, -1, first(tapped, Seen::announcement));
    }

    @Test
    public void the_card_of_a_link_says_a_request_sent_by_its_line_with_a_keyboards_focus_on_open_chat()
    {
        instr.setInTouchMode(false);
        try
        {
            final List<String> calls = new ArrayList<>();
            final LinkCardActivity card = openCard(calls);
            final TextView add = control(card, LinkCardActivity.ACTION_KEY);
            assertFalse("a keyboard's window", onMain(add::isInTouchMode));
            onMain(add::requestFocus);
            settle();
            assertTrue("a keyboard's focus on Add to contacts", onMain(add::isFocused));
            final String sent = app.getString(R.string.link_card_status_request_sent);
            final List<Seen> seen = listen(() -> "");
            instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            SystemClock.sleep(AFTER_MS);
            final List<Seen> entered = stop(seen);
            log("Enter on Add to contacts on the card of a link", entered);
            assertEquals("the request asked for once", List.of("add:" + ADDRESS), calls);
            final TextView chat = control(card, LinkCardActivity.ACTION_KEY);
            assertNotEquals("the card drawn anew", add, chat);
            assertEquals(app.getString(R.string.link_card_open_chat), onMain(() -> chat.getText().toString()));
            assertTrue("a keyboard's focus on Open chat in the place of Add, which Off took it from",
                       onMain(chat::isFocused));
            final List<Seen> told = told(entered, s -> sent.equals(s.words));
            assertEquals("said once: " + entered, 1, told.size());
            assertTrue("by the line of the relation, a live region: " + entered, told.get(0).byLiveRegion());
            assertEquals("nothing announced: " + entered, -1, first(entered, Seen::announcement));
        }
        finally
        {
            instr.setInTouchMode(true);
        }
    }

    @Test
    public void the_card_of_a_link_drawn_anew_gives_talkbacks_focus_on_show_the_id_to_hide_the_id()
    {
        final LinkCardActivity card = openCard(new ArrayList<>());
        spoken(true);
        final TextView show = control(card, LinkCardActivity.ID_KEY);
        assertEquals(app.getString(R.string.link_card_show_id), onMain(() -> show.getText().toString()));
        onMain(() -> show.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Show the whole ID; the service has it on " + serviceFocusWords(),
                   onMain(show::isAccessibilityFocused));
        final String hide = app.getString(R.string.link_card_hide_id);
        final List<Seen> tapped = during(
                () -> show.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null), () -> "", AFTER_MS);
        log("Show the whole ID on the card of a link, TalkBack's focus on it", tapped);
        final TextView now = control(card, LinkCardActivity.ID_KEY);
        assertNotEquals("the card drawn anew", show, now);
        assertEquals(hide, onMain(() -> now.getText().toString()));
        assertTrue("TalkBack's focus given to Hide the ID in its place: " + tapped,
                   first(tapped, s -> s.focused() && hide.equals(s.words)) >= 0);
        assertEquals("the focus stays on Hide the ID", hide, serviceFocusWords());
        assertTrue("nothing else said: " + tapped, told(tapped, s -> true).isEmpty());
    }

    @Test
    public void the_card_of_a_link_keeps_talkbacks_focus_on_add_to_contacts_that_fails_and_says_the_failure_once()
    {
        final List<String> calls = new ArrayList<>();
        final String failure = app.getString(R.string.add_friend_failed_not_ready);
        final LinkCardActivity card = openCard(calls, failure);
        spoken(true);
        final TextView add = control(card, LinkCardActivity.ACTION_KEY);
        final String words = app.getString(R.string.link_card_add);
        assertEquals(words, onMain(() -> add.getText().toString()));
        onMain(() -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Add to contacts; the service has it on " + serviceFocusWords(),
                   onMain(add::isAccessibilityFocused));
        // The person's double tap: TalkBack clicks the node its focus stands on, and the request does not go.
        final List<Seen> tapped = during(
                () -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null), () -> "", AFTER_MS);
        log("Add to contacts that fails on the card of a link, TalkBack's focus on it", tapped);
        assertEquals("the request asked for once", List.of("add:" + ADDRESS), calls);
        assertSame("Add to contacts stays the same view, drawn again in place", add,
                   control(card, LinkCardActivity.ACTION_KEY));
        assertTrue("Add to contacts on again for another try", onMain(add::isEnabled));
        assertEquals("TalkBack's focus given to nothing: " + tapped, -1, first(tapped, Seen::focused));
        final List<Seen> told = told(tapped, s -> failure.equals(s.words));
        assertEquals("the failure said once: " + tapped, 1, told.size());
        final Seen said = told.get(0);
        assertTrue("by the line under Add to contacts, a live region: " + tapped, said.byLiveRegion());
        assertTrue("seen as it is said: " + tapped, said.visible);
        assertEquals("the focus stays on Add to contacts", words, serviceFocusWords());
        assertEquals("nothing announced: " + tapped, -1, first(tapped, Seen::announcement));
    }

    @Test
    public void the_card_of_a_link_keeps_a_keyboards_focus_on_add_to_contacts_that_fails_and_says_the_failure_once()
    {
        instr.setInTouchMode(false);
        try
        {
            final List<String> calls = new ArrayList<>();
            final String failure = app.getString(R.string.add_friend_failed_not_ready);
            final LinkCardActivity card = openCard(calls, failure);
            final TextView add = control(card, LinkCardActivity.ACTION_KEY);
            assertFalse("a keyboard's window", onMain(add::isInTouchMode));
            onMain(add::requestFocus);
            settle();
            assertTrue("a keyboard's focus on Add to contacts", onMain(add::isFocused));
            final List<Seen> seen = listen(() -> "");
            instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            SystemClock.sleep(AFTER_MS);
            final List<Seen> entered = stop(seen);
            log("Enter on Add to contacts that fails on the card of a link", entered);
            assertEquals("the request asked for once", List.of("add:" + ADDRESS), calls);
            assertSame("Add to contacts stays the same view, drawn again in place", add,
                       control(card, LinkCardActivity.ACTION_KEY));
            assertTrue("Add to contacts on again for another try", onMain(add::isEnabled));
            assertTrue("a keyboard's focus back on Add to contacts, which Off took it from", onMain(add::isFocused));
            final List<Seen> told = told(entered, s -> failure.equals(s.words));
            assertEquals("the failure said once: " + entered, 1, told.size());
            assertTrue("by the line under Add to contacts, a live region: " + entered, told.get(0).byLiveRegion());
            assertEquals("nothing announced: " + entered, -1, first(entered, Seen::announcement));
        }
        finally
        {
            instr.setInTouchMode(true);
        }
    }

    @Test
    public void the_card_of_a_link_given_again_keeps_talkbacks_focus_on_add_to_contacts_and_says_its_failure_not_again()
    {
        final String failure = app.getString(R.string.add_friend_failed_not_ready);
        final LinkCardActivity card = openCard(new ArrayList<>(), failure);
        spoken(true);
        final TextView add = failedAdd(card, failure);
        final TextView line = lineUnder(add);
        // The same link opened again comes to the card in front (LinkCardActivity.onNewIntent), which stays.
        final Intent again = new Intent(app, LinkCardActivity.class).putExtra(LinkCardActivity.EXTRA_TEXT, cardLink());
        final List<Seen> came = during(() -> instr.callActivityOnNewIntent(card, again), () -> "", AFTER_MS);
        log("The same link again on its card, the failure under Add to contacts, TalkBack's focus on it", came);
        assertSame("Add to contacts stays the same view, drawn again in place", add,
                   control(card, LinkCardActivity.ACTION_KEY));
        assertEquals("TalkBack's focus given to nothing: " + came, -1, first(came, Seen::focused));
        assertTrue("the failure not said again: " + came, told(came, s -> failure.equals(s.words)).isEmpty());
        assertSame("its line stays the same view", line, lineUnder(add));
        assertEquals("the failure on it", failure, onMain(() -> line.getText().toString()));
        assertEquals("the focus stays on Add to contacts", app.getString(R.string.link_card_add), serviceFocusWords());
        assertTrue("nothing else said: " + came, told(came, s -> true).isEmpty());
    }

    @Test
    public void the_card_of_a_link_showing_the_whole_id_says_the_failure_under_add_to_contacts_not_again()
    {
        final String failure = app.getString(R.string.add_friend_failed_not_ready);
        final LinkCardActivity card = openCard(new ArrayList<>(), failure);
        spoken(true);
        failedAdd(card, failure);
        final TextView show = control(card, LinkCardActivity.ID_KEY);
        assertEquals(app.getString(R.string.link_card_show_id), onMain(() -> show.getText().toString()));
        onMain(() -> show.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Show the whole ID; the service has it on " + serviceFocusWords(),
                   onMain(show::isAccessibilityFocused));
        final String hide = app.getString(R.string.link_card_hide_id);
        final List<Seen> tapped = during(
                () -> show.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null), () -> "", AFTER_MS);
        log("Show the whole ID on the card of a link, the failure under Add to contacts, TalkBack's focus on it",
            tapped);
        final TextView now = control(card, LinkCardActivity.ID_KEY);
        assertEquals(hide, onMain(() -> now.getText().toString()));
        assertTrue("TalkBack's focus given to Hide the ID in its place: " + tapped,
                   first(tapped, s -> s.focused() && hide.equals(s.words)) >= 0);
        assertTrue("the failure not said again: " + tapped, told(tapped, s -> failure.equals(s.words)).isEmpty());
        assertEquals("the focus stays on Hide the ID", hide, serviceFocusWords());
        assertTrue("nothing else said: " + tapped, told(tapped, s -> true).isEmpty());
    }

    @Test
    public void the_card_of_a_link_back_from_a_screen_over_it_gives_no_focus_and_says_the_failure_not_again()
    {
        final String failure = app.getString(R.string.add_friend_failed_not_ready);
        final LinkCardActivity card = openCard(new ArrayList<>(), failure);
        spoken(true);
        final TextView add = failedAdd(card, failure);
        final TextView line = lineUnder(add);
        final ActivityScenario<? extends Activity> opened = scenario;
        assertNotNull("the card's scenario", opened);
        // The events of every window shown, as TalkBack gets them: the card draws again in its onResume while the
        // test's screen may still be the active window, the one window whose changes a service gets without the flag.
        final boolean everyWindowBefore = everyWindow(true);
        try
        {
            final TextView probe = probe(card);
            // A screen of the test's floats over the card and goes: the card paused under it, still seen, and
            // resumed (LinkCardActivity.onResume draws it again), never stopped. The probe's change after it is
            // heard as the card's own changes are, or the way back is not.
            final List<Seen> seen = listen(() -> "");
            opened.moveToState(Lifecycle.State.STARTED);
            opened.moveToState(Lifecycle.State.RESUMED);
            instr.runOnMainSync(() -> probe.setText(PROBE_TWO));
            SystemClock.sleep(AFTER_MS);
            final List<Seen> back = stop(seen);
            log("The card of a link back from a screen over it, the failure under Add to contacts, "
                + "TalkBack's focus on it", back, "the service's focus on '" + serviceFocusWords() + "'");
            assertTrue("UNREADABLE: the way back not heard: " + back,
                       first(back, s -> s.byLiveRegion() && PROBE_TWO.equals(s.words)) >= 0);
            assertSame("Add to contacts stays the same view, drawn again in place", add,
                       control(card, LinkCardActivity.ACTION_KEY));
            assertEquals("TalkBack's focus given to nothing: " + back, -1, first(back, Seen::focused));
            assertTrue("the failure not said again: " + back, told(back, s -> failure.equals(s.words)).isEmpty());
            assertSame("its line stays the same view", line, lineUnder(add));
            assertEquals("the failure on it", failure, onMain(() -> line.getText().toString()));
            // The card back gives the focus to no control. Getting every window as TalkBack does, the test saw
            // Android 9 leave it on Add; a run before, without the flag, read nothing on one build, maybe as Android
            // then holds it in the active window alone (an assumption: mAccessibilityFocusOnlyInActiveWindow).
            final String focus = serviceFocusWords();
            assertTrue("TalkBack's focus on Add to contacts or on nothing, on no other control: " + focus,
                       app.getString(R.string.link_card_add).equals(focus) || "nothing".equals(focus));
            assertTrue("nothing else said: " + back, told(back, s -> !ofProbe(s)).isEmpty());
        }
        finally
        {
            everyWindow(everyWindowBefore);
        }
    }

    @Test
    public void retry_of_a_text_not_sent_gives_talkbacks_focus_to_its_entry_as_the_text_goes_again()
    {
        final View entry = putEntry(notSent());
        spoken(true);
        final View retry = onMain(() -> entry.findViewById(R.id.air_entry_retry));
        final View container = onMain(() -> entry.findViewById(R.id.layout_message_container));
        assertEquals("Retry under the words of a text not sent", View.VISIBLE, (int) onMain(retry::getVisibility));
        onMain(() -> retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Retry; the service has it on " + serviceFocusWords(),
                   onMain(retry::isAccessibilityFocused));
        // Retry pressed with the person online: the entry drawn again in its place as the text goes again
        // (MessageDeliveryRetryHelper.retryDirectMessage).
        final Message again = inTransit();
        final List<Seen> went = during(() -> AirTranscript.refreshState(entry, again), () -> "", AFTER_MS);
        log("Retry of a text not sent with TalkBack's focus on it, the text going again", went);
        final String state = onMain(() -> AirTranscript.statusWord(app, AirTranscript.statusOf(again)));
        final String words = onMain(() -> String.valueOf(container.getContentDescription()));
        assertEquals("Retry gone", View.GONE, (int) onMain(retry::getVisibility));
        assertTrue("the entry says its new state, " + state + ": " + words, words.endsWith(state));
        assertTrue("TalkBack's focus given to the entry with its new words: " + went,
                   first(went, s -> s.focused() && words.equals(s.words)) >= 0);
        assertTrue("which its event says as it comes: " + went,
                   first(went, s -> s.focused() && words.equals(s.described)) >= 0);
        assertEquals("the focus stays on the entry", words, serviceFocusWords());
        assertTrue("nothing said: " + went, told(went, s -> true).isEmpty());
    }

    @Test
    public void retry_of_a_text_not_sent_gives_a_keyboards_focus_to_its_entry_as_the_text_goes_again()
    {
        instr.setInTouchMode(false);
        try
        {
            final View entry = putEntry(notSent());
            final View retry = onMain(() -> entry.findViewById(R.id.air_entry_retry));
            final View container = onMain(() -> entry.findViewById(R.id.layout_message_container));
            assertFalse("a keyboard's window", onMain(retry::isInTouchMode));
            onMain(retry::requestFocus);
            settle();
            assertTrue("a keyboard's focus on Retry", onMain(retry::isFocused));
            instr.runOnMainSync(() -> AirTranscript.refreshState(entry, inTransit()));
            settle();
            assertEquals("Retry gone", View.GONE, (int) onMain(retry::getVisibility));
            assertTrue("a keyboard's focus on the entry, not on the top of the screen",
                       onMain(container::isFocused));
        }
        finally
        {
            instr.setInTouchMode(true);
        }
    }

    /**
     * The person away, Retry's press takes the text out of the log into the tray (AirChatPanel.retryEntry): the focus
     * that stood on Retry follows it to its place there (AirRetryFocus), given by the tray once it stands still
     * (AirChatPanel.followRetry). Retry is not pressed here, which would send a text: the press and the tray are the
     * calls they make, on a place of the tray's look.
     */
    @Test
    public void retry_of_a_text_not_sent_whose_text_goes_to_the_tray_gives_talkbacks_focus_to_its_place_there()
    {
        final View entry = putEntry(notSent());
        spoken(true);
        final View retry = onMain(() -> entry.findViewById(R.id.air_entry_retry));
        onMain(() -> retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Retry; the service has it on " + serviceFocusWords(),
                   onMain(retry::isAccessibilityFocused));
        instr.runOnMainSync(() -> AirRetryFocus.pressed(retry, 41L));
        assertEquals("the text waited for", 41L, (long) onMain(AirRetryFocus::followed));
        final String words = "9:41 PM, See you at six";
        final List<Seen> went = during(() -> {
            // The log takes the entry away; the tray shows the text in its place.
            final ViewGroup parent = (ViewGroup) entry.getParent();
            takeAway(entry);
            final TextView row = new TextView(entry.getContext());
            row.setText(words);
            AirUi.markAsButton(row);
            row.setOnClickListener(v -> {
            });
            put = row;
            parent.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            OneShotPreDrawListener.add(row, () -> AirRetryFocus.cameTo(41L, row));
        }, () -> "", AFTER_MS);
        log("Retry of a text not sent with TalkBack's focus on it, the text gone to the tray", went);
        assertTrue("TalkBack's focus given to the text's place in the tray: " + went,
                   first(went, s -> s.focused() && words.equals(s.words)) >= 0);
        assertEquals("the focus stays there", words, serviceFocusWords());
        assertEquals("nothing waits any more", -1L, (long) onMain(AirRetryFocus::followed));
        assertTrue("nothing said: " + went, told(went, s -> true).isEmpty());
    }

    @Test
    public void retry_of_a_text_refused_again_stays_with_talkbacks_focus()
    {
        final View entry = putEntry(notSent());
        spoken(true);
        final View retry = onMain(() -> entry.findViewById(R.id.air_entry_retry));
        onMain(() -> retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Retry; the service has it on " + serviceFocusWords(),
                   onMain(retry::isAccessibilityFocused));
        final String retryWords = serviceFocusWords();
        // Pressed, and refused again: the entry drawn again, Not sent still.
        instr.runOnMainSync(() -> AirTranscript.retried(entry.findViewById(R.id.m_icon), 41L));
        final List<Seen> drawn = during(() -> AirTranscript.refreshState(entry, notSent()), () -> "", AFTER_MS);
        log("Retry of a text not sent with TalkBack's focus on it, the text refused again", drawn);
        assertEquals("Retry stays", View.VISIBLE, (int) onMain(retry::getVisibility));
        assertTrue("TalkBack's focus stays on it", onMain(retry::isAccessibilityFocused));
        assertEquals(retryWords, serviceFocusWords());
        assertEquals("no focus given to another element: " + drawn, -1, first(drawn, Seen::focused));
    }

    @Test
    public void an_entry_drawn_for_another_message_takes_no_focus_from_the_retry_that_goes()
    {
        final View entry = putEntry(notSent());
        spoken(true);
        final View retry = onMain(() -> entry.findViewById(R.id.air_entry_retry));
        final View container = onMain(() -> entry.findViewById(R.id.layout_message_container));
        onMain(() -> retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on Retry; the service has it on " + serviceFocusWords(),
                   onMain(retry::isAccessibilityFocused));
        // The holder drawn for another message as the log goes on: Retry went with the message it was for.
        final Message other = inTransit();
        other.id = 42L;
        final List<Seen> drawn = during(() -> AirTranscript.refreshState(entry, other), () -> "", AFTER_MS);
        log("an entry with Retry under TalkBack's focus drawn for another message", drawn);
        assertEquals("Retry gone", View.GONE, (int) onMain(retry::getVisibility));
        assertEquals("no focus given to the entry of another message: " + drawn, -1,
                     first(drawn, s -> s.focused() && "layout_message_container".equals(s.id)));
        assertFalse(onMain(container::isAccessibilityFocused));
    }

    @Test
    public void the_verdict_of_new_contact_says_a_change_of_its_kind_once_by_its_line_and_not_each_key()
    {
        final AirNewContactActivity contact = openNewContact();
        // The whole ID with the last character of its check typed wrong: a typo, then the whole ID again.
        final char last = ADDRESS.charAt(ADDRESS.length() - 1);
        final String typo = ADDRESS.substring(0, ADDRESS.length() - 1) + ((last == '0') ? '1' : '0');
        final String[][] steps = {{typo, app.getString(R.string.air_nc_verdict_bad)},
                                  {ADDRESS, app.getString(R.string.air_nc_verdict_ok)}};
        for (final String[] step : steps)
        {
            final String words = step[1];
            final List<Seen> typed = typed(contact, step[0]);
            log("New contact: the verdict turns to '" + words + "'", typed);
            final List<Seen> told = told(typed, s -> words.equals(s.words));
            assertEquals("said once: " + typed, 1, told.size());
            assertTrue("by the line of the verdict, a live region: " + typed, told.get(0).byLiveRegion());
            assertTrue("seen as it is said: " + typed, told.get(0).visible);
            assertEquals("nothing announced: " + typed, -1, first(typed, Seen::announcement));
        }
        // Short of a whole ID, a key after a key: what is left, the same kind each time, is not said.
        for (final int length : new int[]{70, 69})
        {
            final List<Seen> typed = typed(contact, ADDRESS.substring(0, length));
            log("New contact: " + length + " characters of the ID", typed);
            assertTrue("nothing said: " + typed, told(typed, s -> true).isEmpty());
        }
    }

    /**
     * APP-13 a7: the offer to a member of a group sent from the link of New contact waits for them, and the line of
     * the verdict says so as the link goes: TalkBack's focus on the link goes to the line first, the service told it
     * with the line's new words, which nothing says besides, no change of a live region and no announcement. The
     * focus went with the link.
     */
    @Test
    public void the_offer_that_waits_gives_talkbacks_focus_on_its_link_to_the_line_of_the_verdict()
    {
        final AirNewContactActivity contact = memberOnNewContact();
        spoken(true);
        final TextView link = (TextView) onMain(() -> field(contact, AirNewContactActivity.class, "verdictLink"));
        onMain(() -> link.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus on the link; the service has it on " + serviceFocusWords(),
                   onMain(link::isAccessibilityFocused));
        final String waits = waitingWords(contact);
        final AtomicBoolean onLine = new AtomicBoolean();
        final List<Seen> seen = waiting(contact, onLine);
        log("New contact: the offer from the link waits, TalkBack's focus on the link", seen);
        assertTrue("TalkBack's focus given to the line of the verdict with its words: " + seen,
                   first(seen, s -> s.focused() && waits.equals(s.words)) >= 0);
        assertTrue("right after the verdict is drawn, where followVerdict asks, TalkBack's focus is on the line, so "
                   + "the line says nothing more", onLine.get());
        assertEquals("the focus stays on the line", waits, serviceFocusWords());
        assertEquals("the link gone", View.GONE, linkLineShown(contact));
        assertTrue("nothing said besides: " + seen, told(seen, s -> true).isEmpty());
    }

    /**
     * APP-13 a7: as above, a keyboard's focus on the link goes to the line of the verdict, a line a keyboard reaches.
     */
    @Test
    public void the_offer_that_waits_gives_a_keyboards_focus_on_its_link_to_the_line_of_the_verdict()
    {
        instr.setInTouchMode(false);
        try
        {
            final AirNewContactActivity contact = memberOnNewContact();
            final TextView link = (TextView) onMain(() -> field(contact, AirNewContactActivity.class, "verdictLink"));
            final TextView line = (TextView) onMain(() -> field(contact, AirNewContactActivity.class, "verdictText"));
            assertFalse("a keyboard's window", onMain(link::isInTouchMode));
            onMain(link::requestFocus);
            settle();
            assertTrue("a keyboard's focus on the link", onMain(link::isFocused));
            final List<Seen> seen = waiting(contact, null);
            log("New contact: the offer from the link waits, a keyboard's focus on the link", seen);
            assertTrue("a keyboard's focus on the line of the verdict; it is on " + keyFocus(contact),
                       onMain(line::isFocused));
            assertEquals("the link gone", View.GONE, linkLineShown(contact));
            assertEquals("nothing announced: " + seen, -1, first(seen, Seen::announcement));
        }
        finally
        {
            instr.setInTouchMode(true);
        }
    }

    // ---- the message a press brings up (APP-13 a11) ----

    /**
     * TalkBack's double tap on a quote, as the service makes it (the click of the node its focus stands on): the
     * message the quote names comes to the middle of the log and glows, and TalkBack's focus goes to the entry of its
     * row, which speaks for it (ReplyReturn.tap, ReplyTargetJump.follow), and to no row it passes on its way.
     */
    @Test
    public void a_quote_with_talkbacks_focus_gives_it_to_the_message_it_brings_up_as_it_glows()
    {
        jumpWithTalkBacksFocus(NEAR);
    }

    /** The same past GLIDE_ROWS rows: the log jumps near the message first, then glides the rest of the way. */
    @Test
    public void a_quote_with_talkbacks_focus_gives_it_to_a_message_far_off_after_the_jump_and_the_glide()
    {
        jumpWithTalkBacksFocus(FAR);
    }

    /**
     * The quote pressed while TalkBack's focus stands elsewhere, as a switch or a finger's tap may press it: the
     * message glows, and the focus stays where it stood.
     */
    @Test
    public void a_quote_pressed_with_talkbacks_focus_elsewhere_moves_none()
    {
        final Jumps chat = putJumps(NEAR);
        spoken(true);
        focusOn(chat.elsewhere);
        final String stood = serviceFocusWords();
        final List<Seen> went = during(chat.quote::performClick, () -> "", JUMP_MS);
        log("a quote pressed with TalkBack's focus elsewhere", went);
        assertEquals("the quote pressed once", 1, chat.pressed.get());
        assertTrue("the message brought up", onMain(() -> chat.shows(NEAR)));
        assertEquals("no focus given: " + went, -1, first(went, Seen::focused));
        assertEquals("TalkBack's focus stays where it stood", stood, serviceFocusWords());
        assertTrue("nothing said: " + went, told(went, s -> true).isEmpty());
    }

    /** The quote pressed with a keyboard's focus on it: the message glows, and the keyboard's focus stays there. */
    @Test
    public void a_quote_pressed_with_a_keyboards_focus_moves_none()
    {
        instr.setInTouchMode(false);
        try
        {
            final Jumps chat = putJumps(NEAR);
            assertFalse("a keyboard's window", onMain(chat.quote::isInTouchMode));
            onMain(chat.quote::requestFocus);
            settle();
            assertTrue("a keyboard's focus on the quote", onMain(chat.quote::isFocused));
            final List<Seen> seen = listen(() -> "");
            instr.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            SystemClock.sleep(JUMP_MS);
            final List<Seen> went = stop(seen);
            log("a quote pressed with a keyboard's focus on it", went);
            assertEquals("the quote pressed once", 1, chat.pressed.get());
            assertTrue("the message brought up", onMain(() -> chat.shows(NEAR)));
            assertTrue("a keyboard's focus stays on the quote", onMain(chat.quote::isFocused));
            assertEquals("no TalkBack's focus given: " + went, -1, first(went, Seen::focused));
        }
        finally
        {
            instr.setInTouchMode(true);
        }
    }

    /**
     * The line under the field of a chat says plain words once, by itself, as it shows them: a change of its own live
     * region once their fade is over, and no announcement (APP-13 a14).
     */
    @Test
    public void the_line_under_the_field_of_a_chat_says_plain_words_once_by_itself_as_it_shows_them()
    {
        final Composer composer = composerOver(firstScreen());
        final Predicate<Seen> place = composer.place(Composer.WORDS);
        for (final boolean motion : new boolean[]{true, false})
        {
            motion(motion);
            final long shows = motion ? onMain(() -> AirUi.duration(app, R.integer.kq_dur_state)) : 0L;
            final List<Seen> came = during(() -> composer.say(Composer.WORDS, null), composer::state,
                                           shows + AFTER_MS);
            log("the line under the field of a chat says plain words, animations " + onOff(motion), came);
            final List<Seen> told = told(came, place);
            assertEquals("said once: " + came, 1, told.size());
            final Seen said = told.get(0);
            assertTrue("by the line, a live region: " + came, said.byLiveRegion());
            assertEquals("once it shows them: " + came, "shown", said.state);
            assertTrue("not before " + shows + " ms: " + came, said.at >= shows);
            assertTrue("seen as it is said: " + came, said.visible);
            instr.runOnMainSync(composer.notice::end);
            assertEquals("out of a screen reader's reach again as the notice ends", View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                         (int) onMain(composer.line::getImportantForAccessibility));
            settle();
        }
    }

    /** Plain words whose notice ends while they come into sight are not said, by the line or otherwise (APP-13 a14). */
    @Test
    public void the_line_under_the_field_of_a_chat_says_nothing_of_plain_words_that_end_on_their_way()
    {
        final Composer composer = composerOver(firstScreen());
        motion(true);
        final List<Seen> seen = listen(composer::state);
        instr.runOnMainSync(() -> composer.say(Composer.WORDS, null));
        // Ended while they come into sight: their fade under way, a third of it.
        SystemClock.sleep(onMain(() -> AirUi.duration(app, R.integer.kq_dur_state)) / 3);
        instr.runOnMainSync(composer.notice::end);
        SystemClock.sleep(AFTER_MS);
        final List<Seen> away = stop(seen);
        log("the line under the field of a chat ends plain words on their way", away);
        assertEquals("the panel's words back", 1, composer.restored.get());
        assertTrue("nothing said: " + away, told(away, composer.place(Composer.WORDS)).isEmpty());
    }

    /**
     * Words with Details, which make the row under the field a button that opens the code, stay announced, once, and
     * the line stays out of a screen reader's reach (docs/SPOKEN.md section 6).
     */
    @Test
    public void the_line_under_the_field_of_a_chat_announces_words_with_details_once()
    {
        final Composer composer = composerOver(firstScreen());
        motion(true);
        final long shows = onMain(() -> AirUi.duration(app, R.integer.kq_dur_state));
        final List<Seen> came = during(() -> composer.say(Composer.FAILED, Composer.CODE), composer::state,
                                       shows + AFTER_MS);
        log("the line under the field of a chat says words with Details", came);
        final List<Seen> told = told(came, composer.place(Composer.FAILED));
        assertEquals("said once: " + came, 1, told.size());
        assertTrue("by an announcement: " + came, told.get(0).announcement());
        assertFalse("the line out of a screen reader's reach", onMain(composer.line::isImportantForAccessibility));
        instr.runOnMainSync(composer.notice::end);
    }

    /** TalkBack's focus on the quote of a log whose quote names the message at {@code target}, and its double tap. */
    private void jumpWithTalkBacksFocus(final int target)
    {
        final Jumps chat = putJumps(target);
        spoken(true);
        focusOn(chat.quote);
        final List<Seen> seen = listen(() -> "");
        final AccessibilityNodeInfo node = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        assertNotNull("TalkBack's focus found by the service", node);
        assertTrue("TalkBack's double tap on the quote", node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        SystemClock.sleep(JUMP_MS);
        final List<Seen> went = stop(seen);
        log("a quote with TalkBack's focus on it, its message the row " + target, went);
        assertEquals("the quote pressed once", 1, chat.pressed.get());
        assertTrue("the message brought up", onMain(() -> chat.shows(target)));
        final String words = onMain(() -> chat.wordsOf(target));
        assertTrue("TalkBack's focus given to the entry of the message, " + words + ": " + went,
                   first(went, s -> s.focused() && "layout_message_container".equals(s.id) && words.equals(s.words))
                   >= 0);
        assertEquals("and to nothing else: " + went, -1, first(went, s -> s.focused() && !words.equals(s.words)));
        assertEquals("the focus stays on it", words, serviceFocusWords());
        assertTrue("nothing said: " + went, told(went, s -> true).isEmpty());
    }

    // ---- the places ----

    /**
     * The row under the field of a chat and its line, as activity_message_list.xml and AirChatPanel make them (the
     * notice made first, then the line out of a screen reader's reach and no live region, the row one stop that reads
     * it), over the app's first screen.
     */
    private Composer composerOver(final Activity screen)
    {
        final Composer composer = onMain(() -> new Composer(screen));
        instr.runOnMainSync(() -> {
            takeAway(put);
            put = composer.row;
            screen.addContentView(composer.row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                             ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                             Gravity.BOTTOM));
        });
        settle();
        return composer;
    }

    /** The row under the field of a chat, its line and its notice (AirComposerNotice), with the panel's words. */
    private static final class Composer
    {
        static final String HINT = "Messages here disappear after 1 day";
        static final String WORDS = "Not sent: no room on the phone";
        static final String FAILED = "The file was not sent";
        static final String CODE = "E21-4096";
        final LinearLayout row;
        final TextView line;
        final AirComposerNotice notice;
        /** How many times the panel drew its own words again, once a notice was over. */
        final AtomicInteger restored = new AtomicInteger();

        Composer(final Context context)
        {
            row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            final View dot = new View(context);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line = new TextView(context);
            line.setId(R.id.air_compose_hint);
            line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            row.addView(dot, new LinearLayout.LayoutParams(8, 8));
            row.addView(line, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            notice = new AirComposerNotice(line, dot, () -> {
                restored.incrementAndGet();
                line.setText(HINT);
                row.setContentDescription(HINT);
            });
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.setAccessibilityLiveRegion(NONE);
            ViewCompat.setScreenReaderFocusable(row, true);
            line.setText(HINT);
            row.setContentDescription(HINT);
        }

        /** As AirChatPanel.sayAtComposer: the notice, then the row's words drawn from the line (updateHintRow). */
        void say(final String text, @Nullable final String code)
        {
            notice.show(text, true, code);
            row.setContentDescription(line.getText().toString());
        }

        /** Shown: the words at rest, their fade over; on the main thread, as the service's events come. */
        String state()
        {
            return ((line.getAlpha() == 1f) && (line.getTranslationY() == 0f)) ? "shown" : "coming";
        }

        /** The words, with Details after them or not, said by any view or announced. */
        Predicate<Seen> place(final String words)
        {
            return s -> s.words.startsWith(words) || s.described.startsWith(words);
        }
    }

    /**
     * An entry of ours as the log draws it (air_entry_text, AirTranscript.prepare and bindText, its holder's
     * listeners), over the app's first screen: no list, no profile, the message the test's alone.
     */
    private View putEntry(final Message m)
    {
        final Activity screen = firstScreen();
        final View entry = onMain(() -> {
            final View made = LayoutInflater.from(screen).inflate(R.layout.air_entry_text, null, false);
            final EmojiTextViewLinks text = made.findViewById(R.id.m_text);
            AirTranscript.prepare(made, text);
            final MessageReplyHelper.ParsedMessage parsed = MessageReplyHelper.parse(m.text);
            AirTranscript.beforeText(text, m, parsed);
            text.setAutoLinkText(parsed.bodyText);
            AirTranscript.bindText(made, m, parsed, false);
            // As its holder hangs them (MessageListHolder_text_outgoing_not_read): a tap and a long press open it.
            final View container = made.findViewById(R.id.layout_message_container);
            container.setOnClickListener(v -> {
            });
            container.setOnLongClickListener(v -> true);
            takeAway(put);
            put = made;
            screen.addContentView(made, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                     ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                     Gravity.CENTER));
            return made;
        });
        settle();
        return entry;
    }

    /**
     * A text of ours that left (toxcore gave it an id) and was never delivered, which the watchdog gave up on, to the
     * key of a person who is no contact (KEY): Not sent, with Retry. Never stored: Retry is not pressed here.
     */
    private static Message notSent()
    {
        final Message m = new Message();
        m.id = 41L;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.tox_friendpubkey = KEY;
        m.message_id = 7L;
        m.read = false;
        m.send_retries = MessageDeliveryWatchdog.MAX_SEND_RETRIES;
        m.text = "See you at six";
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    /** The same text as it goes again: a fresh budget, on its way (MessageDeliveryRetryHelper.retryDirectMessage). */
    private static Message inTransit()
    {
        final Message m = notSent();
        m.send_retries = 0;
        m.resend_count = 1;
        return m;
    }

    /**
     * The log of the jumps of APP-13 a11 over the app's first screen (Jumps), its top rows shown: no chat, no profile,
     * the messages the test's alone.
     */
    private Jumps putJumps(final int target)
    {
        final Activity screen = firstScreen();
        final Jumps chat = onMain(() -> {
            final Jumps made = new Jumps(screen, target);
            takeAway(put);
            put = made.root;
            screen.addContentView(made.root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                          ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                          Gravity.CENTER));
            return made;
        });
        settle();
        assertTrue("the log shows its first row", onMain(() -> chat.shows(0)));
        assertFalse("and not the message", onMain(() -> chat.shows(target)));
        return chat;
    }

    /** TalkBack's focus put on {@code view}, as the person's swipe brings it there. */
    private static void focusOn(final View view)
    {
        onMain(() -> view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus there; the service has it on " + serviceFocusWords(),
                   onMain(view::isAccessibilityFocused));
    }

    /**
     * A log of a chat for the jumps of APP-13 a11: the quote of a reply, whose press goes to the message at its target
     * through ReplyReturn.tap as the quote of a bubble's does (ChatBubbleUiHelper.bind_reply_quote), a line elsewhere,
     * and under them a list of ROWS entries of ours as the log draws them (air_entry_text, AirTranscript.prepare and
     * bindText, their holders' listeners), a few of them shown. Made on the main thread.
     */
    private static final class Jumps
    {
        final LinearLayout root;
        final TextView quote;
        final TextView elsewhere;
        final RecyclerView list;
        /** The quote's presses. */
        final AtomicInteger pressed = new AtomicInteger();

        Jumps(final Activity screen, final int target)
        {
            root = new LinearLayout(screen);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Color.WHITE);
            list = new RecyclerView(screen);
            list.setLayoutManager(new LinearLayoutManager(screen));
            list.setAdapter(new Entries());
            quote = line(screen, "Reply to Message " + target);
            AirUi.markAsButton(quote);
            quote.setFocusable(true);
            quote.setOnClickListener(v -> {
                pressed.incrementAndGet();
                ReplyReturn.tap(v, new MessageReplyHelper.ReplyMeta(), meta -> ReplyTargetJump.show(list, target));
            });
            elsewhere = line(screen, "Elsewhere on the screen");
            root.addView(quote, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(elsewhere, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                  ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(
                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 320f,
                                              screen.getResources().getDisplayMetrics()))));
        }

        private static TextView line(final Activity screen, final String words)
        {
            final TextView line = new TextView(screen);
            line.setText(words);
            line.setTextColor(Color.BLACK);
            final int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16f,
                                                                 screen.getResources().getDisplayMetrics()));
            line.setPadding(pad, pad, pad, pad);
            return line;
        }

        /** Whether the row of {@code position} is laid out within the list's height. Main thread. */
        boolean shows(final int position)
        {
            final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
            return (row != null) && (row.itemView.getHeight() > 0) && (row.itemView.getBottom() > 0)
                   && (row.itemView.getTop() < list.getHeight());
        }

        /** What the entry of the row of {@code position} says; "" for none laid out. Main thread. */
        String wordsOf(final int position)
        {
            final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
            final View entry = (row == null) ? null : row.itemView.findViewById(R.id.layout_message_container);
            return ((entry == null) || (entry.getContentDescription() == null)) ? ""
                                                                                : entry.getContentDescription()
                                                                                       .toString();
        }
    }

    /** The entries of the log of the jumps: "Message 0" to "Message 39", texts of ours delivered a minute apart. */
    private static final class Entries extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final long first = System.currentTimeMillis() - ROWS * 60_000L;

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int type)
        {
            final View made = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
            final EmojiTextViewLinks text = made.findViewById(R.id.m_text);
            AirTranscript.prepare(made, text);
            // As its holder hangs them (MessageListHolder_text_outgoing_read): a tap and a long press open it.
            final View container = made.findViewById(R.id.layout_message_container);
            container.setOnClickListener(v -> {
            });
            container.setOnLongClickListener(v -> true);
            return new RecyclerView.ViewHolder(made)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final Message m = new Message();
            m.id = 100L + position;
            m.direction = 1;
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            m.tox_friendpubkey = KEY;
            m.message_id = 100L + position;
            m.read = true;
            m.text = "Message " + position;
            m.sent_timestamp = first + position * 60_000L;
            m.rcvd_timestamp = m.sent_timestamp;
            final EmojiTextViewLinks text = holder.itemView.findViewById(R.id.m_text);
            final MessageReplyHelper.ParsedMessage parsed = MessageReplyHelper.parse(m.text);
            AirTranscript.beforeText(text, m, parsed);
            text.setAutoLinkText(parsed.bodyText);
            AirTranscript.bindText(holder.itemView, m, parsed, false);
        }

        @Override
        public int getItemCount()
        {
            return ROWS;
        }
    }

    /** The app's first screen, opened for the test: the runner finishes every screen as a test starts. */
    private Activity firstScreen()
    {
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        assertTrue("accessibility on in the app", waitFor(() -> onMain(
                () -> ((AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE)).isEnabled()),
                                                         10_000L));
        return screen;
    }

    /** The preview of a photo to send, a screen with content (AirBand.screenOf), laid out. */
    private MediaSendPreviewActivity openPreview()
    {
        final ArrayList<Uri> one = new ArrayList<>();
        one.add(photo);
        final Intent open = new Intent(app, MediaSendPreviewActivity.class)
                .putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, one);
        final ActivityScenario<MediaSendPreviewActivity> opened = ActivityScenario.launchActivityForResult(open);
        scenario = opened;
        final AtomicReference<MediaSendPreviewActivity> preview = new AtomicReference<>();
        opened.onActivity(preview::set);
        assertNotNull("the preview open", preview.get());
        settle();
        return preview.get();
    }

    /** New contact with a whole ID handed over, checked as if pasted: Send is on. */
    private AirNewContactActivity openNewContact()
    {
        final Intent open = new Intent(app, AirNewContactActivity.class).putExtra(AirNewContactActivity.EXTRA_ID,
                                                                                  ADDRESS);
        final ActivityScenario<AirNewContactActivity> opened = ActivityScenario.launch(open);
        scenario = opened;
        final AtomicReference<AirNewContactActivity> contact = new AtomicReference<>();
        opened.onActivity(contact::set);
        assertNotNull("New contact open", contact.get());
        settle();
        return contact.get();
    }

    /** {@code hex} put in the ID field of New contact as a paste puts it (setId, the person's own), and what came. */
    private static List<Seen> typed(final AirNewContactActivity contact, final String hex)
    {
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final List<Seen> seen = during(() -> call(contact, AirNewContactActivity.class, "setId",
                                                  new Class<?>[]{String.class, boolean.class},
                                                  new Object[]{hex, true}, failed), () -> "", AFTER_MS);
        assertNull("the ID in the field", failed.get());
        return seen;
    }

    /**
     * New contact with KEY typed whole as a paste types it, its verdict the test's own put in the page's cache of a
     * key: MEMBER of GROUP, to whom the link sends a contact request through the group, shown with its words.
     */
    private AirNewContactActivity memberOnNewContact()
    {
        final AirNewContactActivity contact = openNewContact();
        instr.runOnMainSync(() -> {
            setField(contact, AirNewContactActivity.class, "keyVerdictHex", KEY);
            setField(contact, AirNewContactActivity.class, "keyVerdict", member(false));
        });
        assertEquals("the page's cache of a key", KEY,
                     onMain(() -> field(contact, AirNewContactActivity.class, "keyVerdictHex")));
        typed(contact, KEY);
        assertEquals("the link shown", View.VISIBLE, linkLineShown(contact));
        final TextView link = (TextView) onMain(() -> field(contact, AirNewContactActivity.class, "verdictLink"));
        assertEquals(app.getString(R.string.air_nc_send_member_request), onMain(() -> link.getText().toString()));
        return contact;
    }

    /** The test's verdict of KEY: MEMBER of GROUP, an offer to them waiting or not. */
    private static AirNewContactModel.Verdict member(final boolean waiting)
    {
        return AirNewContactModel.Verdict.of(KEY, "", key -> false, key -> false, key -> false,
                                             key -> new AirNewContactModel.GroupMember(GROUP_ID, key, MEMBER, GROUP,
                                                                                       waiting));
    }

    /**
     * The offer from the link waiting now, as followVerdict comes to it: the page's verdict drawn again, the cache of
     * the key holding the offer that waits; and what came. Into {@code onLine}, where given: whether TalkBack's focus
     * stands on the line of the verdict right after, in the same turn of the main thread, as followVerdict asks
     * before it says the line (AirFocusKeep.spokenOn).
     */
    private static List<Seen> waiting(final AirNewContactActivity contact, @Nullable final AtomicBoolean onLine)
    {
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final List<Seen> seen = during(() -> {
            setField(contact, AirNewContactActivity.class, "keyVerdict", member(true));
            call(contact, AirNewContactActivity.class, "refreshVerdict", new Class<?>[]{boolean.class},
                 new Object[]{false}, failed);
            final Object line = field(contact, AirNewContactActivity.class, "verdictText");
            if (onLine != null)
            {
                onLine.set((line instanceof View) && AirFocusKeep.spokenOn((View) line));
            }
        }, () -> "", AFTER_MS);
        assertNull("the verdict drawn again", failed.get());
        return seen;
    }

    /** The words of the line of the verdict while the offer to MEMBER waits, as the page writes them. */
    private static String waitingWords(final AirNewContactActivity contact)
    {
        return onMain(() -> AirUi.localDigits(contact, contact.getString(
                R.string.air_group_contact_waiting_format, NameRules.isolate(MEMBER),
                NameRules.isolate(GroupContactExchange.groupLabel(GROUP_ID, GROUP)))));
    }

    /** Whether the line of the link of the verdict is shown: View.VISIBLE or View.GONE. */
    private static int linkLineShown(final AirNewContactActivity contact)
    {
        return onMain(() -> ((View) field(contact, AirNewContactActivity.class, "verdictLinkLine")).getVisibility());
    }

    /** What a keyboard's focus stands on in New contact: its words, or its class. */
    private static String keyFocus(final AirNewContactActivity contact)
    {
        return onMain(() -> {
            final View focus = contact.getWindow().getDecorView().findFocus();
            if (focus == null)
            {
                return "nothing";
            }
            if ((focus instanceof TextView) && !TextUtils.isEmpty(((TextView) focus).getText()))
            {
                return "'" + ((TextView) focus).getText() + "'";
            }
            return focus.getClass().getSimpleName();
        });
    }

    /**
     * The card of a link of a person who is no contact, laid out, with the test's actions in place of the app's: they
     * write down what was asked into {@code calls} and send nothing. Its poll for our own key is stopped.
     */
    private LinkCardActivity openCard(final List<String> calls)
    {
        return openCard(calls, null);
    }

    /**
     * {@link #openCard(List)} with its Add to contacts answered by {@code failure}: why the request did not go, as the
     * app's Add tells it; null for a request that went.
     */
    private LinkCardActivity openCard(final List<String> calls, @Nullable final String failure)
    {
        final String link = cardLink();
        final Intent open = new Intent(app, LinkCardActivity.class).putExtra(LinkCardActivity.EXTRA_TEXT, link);
        final ActivityScenario<LinkCardActivity> opened = ActivityScenario.launch(open);
        scenario = opened;
        final AtomicReference<LinkCardActivity> card = new AtomicReference<>();
        opened.onActivity(card::set);
        assertNotNull("the card of a link open", card.get());
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            final Handler handler = (Handler) field(card.get(), LinkCardActivity.class, "handler");
            if (handler != null)
            {
                handler.removeCallbacksAndMessages(null);
            }
            setField(card.get(), LinkCardActivity.class, "model",
                     new LinkCardModel(link, target -> KhandaqLink.RELATION_NONE, () -> SELF_KEY,
                                       written(calls, failure)));
            call(card.get(), LinkCardActivity.class, "render", new Class<?>[0], new Object[0], failed);
        });
        assertNull("the card drawn with the test's actions", failed.get());
        settle();
        return card.get();
    }

    /** The link of the test's card: of the person of ADDRESS, with no name. */
    private static String cardLink()
    {
        return KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, ADDRESS, null);
    }

    /**
     * Actions of the card of a link that only write down what was asked of them; Add to contacts answers
     * {@code failure}, null as for a request that went.
     */
    private static LinkCardModel.Actions written(final List<String> calls, @Nullable final String failure)
    {
        return new LinkCardModel.Actions()
        {
            @Nullable
            @Override
            public String addContact(final String toxId)
            {
                calls.add("add:" + toxId);
                return failure;
            }

            @Override
            public void unblock(final String publicKey)
            {
                calls.add("unblock:" + publicKey);
            }

            @Override
            public void acceptRequest(final String publicKey)
            {
                calls.add("accept:" + publicKey);
            }

            @Override
            public void openChat(final String publicKey)
            {
                calls.add("chat:" + publicKey);
            }

            @Override
            public void openGroup(final String groupKey)
            {
                calls.add("group:" + groupKey);
            }

            @Override
            public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
            {
                calls.add("join:" + groupKey);
            }
        };
    }

    /** The control of the card with {@code key} in its drawing now (AirFocusKeep), read on the main thread. */
    private static TextView control(final LinkCardActivity card, final String key)
    {
        final View found = onMain(() -> AirFocusKeep.find(card.getWindow().getDecorView(), key));
        assertTrue("the control " + key + " on the card", found instanceof TextView);
        return (TextView) found;
    }

    /**
     * The line AirUi.sayUnder puts under {@code control}: the next view of the column that holds it, a text marked as
     * that line; null for none. Read on the main thread.
     */
    @Nullable
    private static TextView lineUnder(final View control)
    {
        return onMain(() -> {
            View child = control;
            ViewParent parent = control.getParent();
            while (parent instanceof ViewGroup)
            {
                if ((parent instanceof LinearLayout)
                    && (((LinearLayout) parent).getOrientation() == LinearLayout.VERTICAL))
                {
                    final LinearLayout column = (LinearLayout) parent;
                    final View next = column.getChildAt(column.indexOfChild(child) + 1);
                    return ((next instanceof TextView) && Boolean.TRUE.equals(next.getTag(R.id.air_note_under)))
                           ? (TextView) next : null;
                }
                child = (View) parent;
                parent = parent.getParent();
            }
            return null;
        });
    }

    /**
     * Add to contacts of {@code card} double tapped with TalkBack's focus on it, its request answered by
     * {@code failure}, and the screen at rest after it: the failure said and its time over. Gives Add as it stands
     * then, with TalkBack's focus on it and the failure on the line under it.
     */
    private static TextView failedAdd(final LinkCardActivity card, final String failure)
    {
        final TextView add = control(card, LinkCardActivity.ACTION_KEY);
        assertEquals(app.getString(R.string.link_card_add), onMain(() -> add.getText().toString()));
        onMain(() -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        instr.runOnMainSync(() -> add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        SystemClock.sleep(AFTER_MS);
        settle();
        final TextView now = control(card, LinkCardActivity.ACTION_KEY);
        assertTrue("TalkBack's focus on Add to contacts, the failure under it; the service has it on "
                   + serviceFocusWords(), onMain(now::isAccessibilityFocused));
        final TextView line = lineUnder(now);
        assertNotNull("a line under Add to contacts", line);
        assertEquals("the failure on the line under Add to contacts", failure,
                     onMain(() -> line.getText().toString()));
        return now;
    }

    /**
     * A probe of the test's own in the window of {@code card}: a text in its content over the card, out of the card's
     * column, a polite live region showing PROBE_ONE, taken away after the test (allAway). A change of it is told from
     * the card's window as the card's own changes are.
     */
    private TextView probe(final LinkCardActivity card)
    {
        final TextView probe = onMain(() -> {
            final TextView made = new TextView(card);
            made.setText(PROBE_ONE);
            made.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            takeAway(put);
            put = made;
            card.addContentView(made, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                   Gravity.BOTTOM));
            return made;
        });
        settle();
        return probe;
    }

    /** Whether {@code seen} is of the test's probe ({@link #probe(LinkCardActivity)}), by its words. */
    private static boolean ofProbe(final Seen seen)
    {
        return PROBE_ONE.equals(seen.words) || PROBE_TWO.equals(seen.words);
    }

    /**
     * No notice of a network in the app: the notice as the app starts with a network and nothing waiting. The app's own
     * start with no network (NetworkConnectivityMonitor) put one up, on no screen of the test's.
     */
    private static void quietNotice()
    {
        instr.runOnMainSync(() -> {
            final Handler main = (Handler) field(null, AirNoNetworkBand.class, "MAIN");
            final Runnable step = (Runnable) field(null, AirNoNetworkBand.class, "STEP");
            if ((main != null) && (step != null))
            {
                main.removeCallbacks(step);
            }
            final Object notice = field(null, AirNoNetworkBand.class, "NOTICE");
            setField(notice, NoNetworkNotice.class, "network", true);
            setField(notice, NoNetworkNotice.class, "node", false);
            setField(notice, NoNetworkNotice.class, "lostAt", -1L);
            setField(notice, NoNetworkNotice.class, "backAt", -1L);
            setField(notice, NoNetworkNotice.class, "backOnlineAt", -1L);
            setField(notice, NoNetworkNotice.class, "phase", NoNetworkNotice.Phase.HIDDEN);
            setField(null, AirNoNetworkBand.class, "phase", NoNetworkNotice.Phase.HIDDEN);
        });
    }

    /** How many bands of no network stand in a window now. */
    private static int bandsUp()
    {
        return onMain(() -> {
            final List<?> bands = (List<?>) field(null, AirNoNetworkBand.class, "BANDS");
            return (bands == null) ? -1 : bands.size();
        });
    }

    // ---- what the service gets ----

    /** The events of {@code ms} after {@code act}, run on the main thread, timed from it. */
    private static List<Seen> during(final Runnable act, final Supplier<String> state, final long ms)
    {
        final List<Seen> seen = listen(state);
        instr.runOnMainSync(act);
        SystemClock.sleep(ms);
        return stop(seen);
    }

    /**
     * The app's events from now on, into the list it gives, until {@link #stop}: what {@code state} says of the place
     * as each comes, on the main thread, where UiAutomation's listener runs, and its node read off it.
     */
    private static List<Seen> listen(final Supplier<String> state)
    {
        final List<Seen> seen = new ArrayList<>();
        final long t0 = SystemClock.uptimeMillis();
        ui.setOnAccessibilityEventListener(event -> {
            final int type = event.getEventType();
            final boolean kept = (type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
                                 || (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                                 || (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                                 || (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
            if (!kept || !PKG.contentEquals(packageOf(event)))
            {
                return;
            }
            final long at = ((event.getEventTime() > 0L) ? event.getEventTime() : SystemClock.uptimeMillis()) - t0;
            final String now = state.get();
            final AccessibilityEvent got = AccessibilityEvent.obtain(event);
            // Its node is read off this thread, the app's main one (SpokenLineDeviceTest.READER).
            SpokenLineDeviceTest.READER.execute(() -> {
                final AccessibilityNodeInfo node = (type == AccessibilityEvent.TYPE_ANNOUNCEMENT) ? null
                                                                                                 : got.getSource();
                final Seen s = new Seen(at, now, got, node);
                synchronized (seen)
                {
                    seen.add(s);
                }
            });
        });
        return seen;
    }

    @NonNull
    private static CharSequence packageOf(final AccessibilityEvent event)
    {
        return (event.getPackageName() == null) ? "" : event.getPackageName();
    }

    /** What came by now, every event read. */
    private static List<Seen> stop(final List<Seen> seen)
    {
        ui.setOnAccessibilityEventListener(null);
        SpokenLineDeviceTest.caughtUp(instr);
        synchronized (seen)
        {
            return new ArrayList<>(seen);
        }
    }

    /**
     * What a screen reader speaks of the place: an announcement, a pane's title and a change of a live region, each of
     * the place (its view, or its words). The other views of the screen under it are not the place's.
     */
    private static List<Seen> told(final List<Seen> seen, final Predicate<Seen> place)
    {
        final List<Seen> told = new ArrayList<>();
        for (final Seen one : seen)
        {
            if ((one.announcement() || one.pane() || one.byLiveRegion()) && place.test(one))
            {
                told.add(one);
            }
        }
        return told;
    }

    /** Logged before any check, so a run on code that does otherwise shows what it does. */
    private static void log(final String what, final List<Seen> seen)
    {
        Log.i(TAG, "spoken place: " + what + ": " + seen.size() + " events " + seen);
    }

    /** {@link #log}, with what the test read before its checks ({@code read}) after the number of the events. */
    private static void log(final String what, final List<Seen> seen, final String read)
    {
        Log.i(TAG, "spoken place: " + what + ": " + seen.size() + " events (" + read + ") " + seen);
    }

    /** The view id TalkBack's focus stands on, as the service finds it. */
    @NonNull
    private static String serviceFocus()
    {
        final AccessibilityNodeInfo focus = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focus == null)
        {
            return "nothing";
        }
        final String name = focus.getViewIdResourceName();
        return (name == null) ? String.valueOf(focus.getClassName()) : name.substring(name.indexOf('/') + 1);
    }

    /** Where the first event {@code which} takes is in {@code seen}, or -1. */
    private static int first(final List<Seen> seen, final Predicate<Seen> which)
    {
        for (int i = 0; i < seen.size(); i++)
        {
            if (which.test(seen.get(i)))
            {
                return i;
            }
        }
        return -1;
    }

    /** The words of the element TalkBack's focus stands on, as the service reads its node. */
    @NonNull
    private static String serviceFocusWords()
    {
        final AccessibilityNodeInfo focus = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focus == null)
        {
            return "nothing";
        }
        final CharSequence words = !TextUtils.isEmpty(focus.getContentDescription()) ? focus.getContentDescription()
                                                                                     : focus.getText();
        return (words == null) ? "" : words.toString();
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private static void spoken(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        final boolean was = (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE) != 0;
        if (was == on)
        {
            return;
        }
        if (on)
        {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        else
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        ui.setServiceInfo(info);
        final AccessibilityManager manager = (AccessibilityManager) app.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        assertTrue("touch exploration " + onOff(on) + " for the app",
                   waitFor(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on, 5_000L));
    }

    /**
     * The events of every window shown for the test's UiAutomation (FLAG_RETRIEVE_INTERACTIVE_WINDOWS), as TalkBack
     * gets them, or those of the active window alone, as the class asks (theNetworkOffAndAPhoto): that flag alone
     * changes. Gives whether it was on.
     */
    private static boolean everyWindow(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        final boolean was = (info.flags & AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) != 0;
        if (was == on)
        {
            return was;
        }
        if (on)
        {
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        }
        else
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        }
        ui.setServiceInfo(info);
        settle();
        return was;
    }

    /** The system's animations on or off, and the app seeing it so. */
    private static void motion(final boolean on)
    {
        shell("settings put global animator_duration_scale " + (on ? "1" : "0"));
        assertTrue("the animations " + onOff(on) + " in the app",
                   waitFor(() -> onMain(AirUi::reducedMotion) != on, 10_000L));
    }

    private static String onOff(final boolean on)
    {
        return on ? "on" : "off";
    }

    // ---- plumbing ----

    /** The screen at rest: the drawing done, the events sent. */
    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void takeAway(@Nullable final View view)
    {
        if ((view != null) && (view.getParent() instanceof ViewGroup))
        {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    /** Whether {@code view} stands in {@code root}, or is it. */
    private static boolean inside(@Nullable final View view, final View root)
    {
        View at = view;
        while (at != null)
        {
            if (at == root)
            {
                return true;
            }
            final ViewParent parent = at.getParent();
            at = (parent instanceof View) ? (View) parent : null;
        }
        return false;
    }

    /** A field of {@code type}'s, static for a null owner; null where it cannot be read. */
    @Nullable
    private static Object field(@Nullable final Object owner, final Class<?> type, final String name)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        }
        catch (final ReflectiveOperationException e)
        {
            Log.i(TAG, "spoken place: no field " + type.getSimpleName() + "." + name + ": " + e);
            return null;
        }
    }

    private static void setField(@Nullable final Object owner, final Class<?> type, final String name,
                                 final Object value)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        }
        catch (final ReflectiveOperationException e)
        {
            Log.i(TAG, "spoken place: field " + type.getSimpleName() + "." + name + " not set: " + e);
        }
    }

    /** A method of {@code type}'s on {@code owner}, on the main thread; what it threw goes to {@code failed}. */
    private static void call(final Object owner, final Class<?> type, final String name, final Class<?>[] types,
                             final Object[] args, final AtomicReference<Throwable> failed)
    {
        try
        {
            final Method method = type.getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(owner, args);
        }
        catch (final ReflectiveOperationException | RuntimeException e)
        {
            failed.set(e);
        }
    }

    /** What the shell gives for a command, run as the shell. */
    private static String shell(final String command)
    {
        final ParcelFileDescriptor out = ui.executeShellCommand(command);
        final StringBuilder text = new StringBuilder();
        try (InputStream in = new FileInputStream(out.getFileDescriptor()))
        {
            final byte[] buffer = new byte[1024];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer))
            {
                text.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
            }
        }
        catch (final IOException e)
        {
            throw new AssertionError(command, e);
        }
        finally
        {
            try
            {
                out.close();
            }
            catch (final IOException ignored)
            {
                // Nothing more is read from it.
            }
        }
        return text.toString();
    }

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
    @Nullable
    private static Activity steady()
    {
        Activity last = null;
        long since = 0L;
        final long end = SystemClock.uptimeMillis() + 60_000L;
        while (SystemClock.uptimeMillis() < end)
        {
            final Activity now = resumed();
            if ((now == null) || (now instanceof StartMainActivityWrapper))
            {
                last = null;
            }
            else if (now != last)
            {
                last = now;
                since = SystemClock.uptimeMillis();
            }
            else if (SystemClock.uptimeMillis() - since >= 3000L)
            {
                return now;
            }
            SystemClock.sleep(250L);
        }
        return null;
    }

    @Nullable
    private static Activity resumed()
    {
        return onMain(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                return a;
            }
            return null;
        });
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

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(200L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
