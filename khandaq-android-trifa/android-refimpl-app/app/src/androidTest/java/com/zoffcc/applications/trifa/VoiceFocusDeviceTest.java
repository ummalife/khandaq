package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import info.guardianproject.iocipher.VirtualFileSystem;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-11 and A-37, 23.12.2026; docs/SPOKEN.md section 4): on a device, a voice note's own player
 * as a chat's row has it, a sent note's (VoicePlayerView) and a received one's (vVoicePlayerView). Listen and Pause
 * take each other's place at a tap and at the note's end, and the speed pill goes at the end: the focus the control
 * that goes held, TalkBack's or a keyboard's, goes straight to the one in its place; a person who went on is pulled
 * back neither while the note plays on nor as it ends; nothing is announced. The wave says its name and its place in
 * words, before and after a step of TalkBack's. TalkBack is the test's own UiAutomation, which asks for touch
 * exploration as TalkBack does: its focus and its double tap are the actions the framework hands the control, and what
 * it is told is every event it gets. A keyboard is the window out of touch mode and its Enter. A sent note is silence
 * the test writes in the app's cache. A received one lives where every received file does, in the app's encrypted
 * store (IOCipher's): the test makes a store of its own in the app's cache, with a key of its own, and gives it back
 * and deletes it after the class; where a profile is on the phone, or a store is open already, it refuses and writes
 * nothing. The players stand in the app's first screen under a Back of their own; no profile is made, and UDP and the
 * local network are off before the app's first start. On a phone that plays no sound the note's ticks are the
 * player's own entry for them (ChatVoicePlaybackManager.Listener), and the log says so.
 */
@RunWith(AndroidJUnit4.class)
public class VoiceFocusDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    /** A note short enough to play to its end in each step, long enough for the steps of a slow phone before it. */
    private static final int SHORT_MS = 4000;
    /** A note longer than a step of the wave and the last moment shown as reset (MediaSeek.atEnd). */
    private static final int LONG_MS = 8000;
    /** The test's own store in the app's cache, and its key: no person's and no profile's. */
    private static final String STORE_NAME = "kq-a11y-voice.store";
    private static final String STORE_KEY = "kq-a11y-voice-test";
    /**
     * IOCipher keeps a mount as the own connection of the thread that made it, until that thread ends
     * (ProfileStore.FILES_THREAD), and gives it back on that thread (AndroidBackupImport.build): the test's store is
     * made, written and given back on one thread of its own, alive as long as the run.
     */
    private static final ExecutorService STORE_THREAD = Executors.newSingleThreadExecutor(task -> {
        final Thread thread = new Thread(task, "kq-a11y-store");
        thread.setDaemon(true);
        return thread;
    });

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    /** The test's store once made; null before, and after it went. */
    @Nullable
    private static File store;
    /** The notes deleted from the test's store. */
    private static int storeNotesGone;

    @Nullable
    private LinearLayout column;
    @Nullable
    private String path;
    /** Whether the note is a received one, in the test's store. */
    private boolean received;
    private View player;
    private View listen;
    private View pause;
    private View pill;
    private View wave;
    private Button back;
    /** Whether the note's ticks were the test's: a phone that plays no sound. */
    private boolean driven;
    /** What the service was told: the controls TalkBack's focus came to, and every announcement. */
    private final List<String> told = Collections.synchronizedList(new ArrayList<>());
    /** Every announcement since the player stood in its screen. */
    private final List<String> announced = Collections.synchronizedList(new ArrayList<>());
    /** The controls a keyboard's focus came to, in turn. */
    private final List<String> keys = Collections.synchronizedList(new ArrayList<>());

    @BeforeClass
    public static void theNetworkOff()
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
    }

    @After
    public void asBefore()
    {
        ui.setOnAccessibilityEventListener(null);
        final String note = path;
        onMain(() -> {
            if (note != null)
            {
                ChatVoicePlaybackManager.stopAndForget(note);
            }
            if ((column != null) && (column.getParent() instanceof ViewGroup))
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            return null;
        });
        spoken(false);
        instr.setInTouchMode(true);
        if ((note != null) && received)
        {
            if (onStore(() -> new info.guardianproject.iocipher.File(note).delete()))
            {
                storeNotesGone++;
            }
        }
        else if (note != null)
        {
            //noinspection ResultOfMethodCallIgnored
            new File(note).delete();
        }
    }

    /** The test's store given back, on the thread that made it, and its files deleted from the app's cache. */
    @AfterClass
    public static void theStoreGone()
    {
        final File made = store;
        if (made == null)
        {
            return;
        }
        store = null;
        onStore(() -> {
            VirtualFileSystem.get().unmount();
            return null;
        });
        final List<String> gone = new ArrayList<>();
        final List<String> left = new ArrayList<>();
        final File[] files = app.getCacheDir().listFiles((dir, name) -> name.startsWith(STORE_NAME));
        for (final File file : (files == null) ? new File[0] : files)
        {
            final String named = file.getName() + " (" + file.length() + " bytes)";
            (file.delete() ? gone : left).add(named);
        }
        log("store: " + storeNotesGone + " note(s) deleted in it; unmounted; deleted from the app's cache " + gone
            + "; left " + left);
    }

    @Test
    public void a_sent_notes_button_keeps_talkbacks_focus()
    {
        talkBack(R.layout.message_list_ft_outgoing);
    }

    @Test
    public void a_received_notes_button_keeps_talkbacks_focus()
    {
        talkBack(R.layout.message_list_ft_incoming);
    }

    @Test
    public void a_sent_notes_button_keeps_a_keyboards_focus()
    {
        keyboard(R.layout.message_list_ft_outgoing);
    }

    @Test
    public void a_received_notes_button_keeps_a_keyboards_focus()
    {
        keyboard(R.layout.message_list_ft_incoming);
    }

    @Test
    public void a_sent_notes_wave_says_its_name_and_its_place_in_words()
    {
        wave(R.layout.message_list_ft_outgoing);
    }

    @Test
    public void a_received_notes_wave_says_its_name_and_its_place_in_words()
    {
        wave(R.layout.message_list_ft_incoming);
    }

    /** TalkBack's focus: a tap on Listen and on Pause, the end on Pause and on the pill, and a person who went on. */
    private void talkBack(final int row)
    {
        spoken(true);
        front(row, SHORT_MS, false);
        final String name = rowName(row) + " talkback";

        give(listen);
        tap(listen, true);
        assertSpokenOn(name + ", a tap on Listen", pause);
        tap(pause, false);
        assertSpokenOn(name + ", a tap on Pause", listen);

        tap(listen, true);
        give(back);
        told.clear();
        ended();
        assertSpokenOn(name + ", the person went on to Back and the note played on to its end", back);
        assertEquals(name + ": nothing moved TalkBack's focus meanwhile", Collections.emptyList(), told);

        give(listen);
        tap(listen, true);
        told.clear();
        ended();
        assertSpokenOn(name + ", the note ended on Pause", listen);

        give(listen);
        tap(listen, true);
        give(pill);
        told.clear();
        ended();
        assertSpokenOn(name + ", the note ended on its speed", listen);

        log(name + ": the note " + (driven ? "played no sound here: its ticks were the test's" : "played"));
        assertEquals(name + ": nothing announced", Collections.emptyList(), announced);
    }

    /** A keyboard's focus: Enter on Listen and on Pause, the end on Pause, and a person who went on. */
    private void keyboard(final int row)
    {
        front(row, SHORT_MS, true);
        final String name = rowName(row) + " keyboard";
        assertFalse(name + ": a keyboard's window", onMain(() -> listen.isInTouchMode()));

        focusOn(listen);
        keys.clear();
        enter(true);
        assertKeyOn(name + ", Enter on Listen", pause, "Pause");
        keys.clear();
        enter(false);
        settle();
        assertKeyOn(name + ", Enter on Pause", listen, "Listen");

        enter(true);
        keys.clear();
        ended();
        assertKeyOn(name + ", the note ended on Pause", listen, "Listen");

        enter(true);
        focusOn(back);
        keys.clear();
        ended();
        assertTrue(name + ": the person went on to Back and stays there; the focus on " + focusName(),
                   onMain(() -> back.isFocused()));
        assertEquals(name + ": nothing moved a keyboard's focus meanwhile", Collections.emptyList(), keys);
        log(name + ": the note " + (driven ? "played no sound here: its ticks were the test's" : "played"));
        assertEquals(name + ": nothing announced", Collections.emptyList(), announced);
    }

    /** The wave's name and its place in words, as the service reads its node, before and after a step of TalkBack's. */
    private void wave(final int row)
    {
        front(row, LONG_MS, false);
        final String name = rowName(row) + " wave";
        assertEquals("the phone speaks English", "en", Locale.getDefault().getLanguage());
        AccessibilityNodeInfo node = waveNode(name);
        final String nameSaid = String.valueOf(node.getContentDescription());
        final String placeSaid = String.valueOf(AccessibilityNodeInfoCompat.wrap(node).getStateDescription());
        log(name + ": before a step: '" + nameSaid + "', '" + placeSaid + "', range " + range(node));
        assertTrue(name + ": a step of TalkBack's on offer",
                   node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD));
        told.clear();
        assertTrue(name + ": a step on", node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD));
        settle();
        node = waveNode(name);
        final String placeAfter = String.valueOf(AccessibilityNodeInfoCompat.wrap(node).getStateDescription());
        log(name + ": after a step: '" + node.getContentDescription() + "', '" + placeAfter + "', range "
            + range(node) + ", told " + told);
        // Its length as the player knows it: the file's, which may be a millisecond short of the samples written.
        final String note = path;
        final boolean inStore = received;
        final int length = onMain(() -> ChatVoicePlaybackManager.durationMs(note, inStore));
        assertEquals(name + ": its name", "Playback position", nameSaid);
        assertEquals(name + ": its place", MediaSeek.time(0) + " of " + MediaSeek.time(length), placeSaid);
        assertEquals(name + ": its place after a step",
                     MediaSeek.time(MediaSeek.step(0, length, true)) + " of " + MediaSeek.time(length), placeAfter);
        assertEquals(name + ": nothing announced", Collections.emptyList(), announced);
    }

    /**
     * The app's first screen in front, a window of a keyboard or of a finger, and the player of {@code row} in it
     * under a Back of its own, with a note of {@code noteMs} of silence; what the service gets recorded from then on.
     */
    private void front(final int row, final int noteMs, final boolean keyboard)
    {
        instr.setInTouchMode(!keyboard);
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        // The note once the app has started: a store it opened by then would be a profile's.
        received = (row == R.layout.message_list_ft_incoming);
        final String named = "kq-a11y-voice-" + noteMs + ".wav";
        path = received ? stored(named, noteMs) : silence(named, noteMs).getAbsolutePath();
        final String note = path;
        onMain(() -> {
            final View made = LayoutInflater.from(screen).inflate(row, null, false);
            final View found = made.findViewById(R.id.ft_audio_player);
            ((ViewGroup) found.getParent()).removeView(found);
            found.setVisibility(View.VISIBLE);
            back = new Button(screen);
            back.setText("Back");
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(back);
            column.addView(found, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            player = found;
            listen = found.findViewById(R.id.imgPlay);
            pause = found.findViewById(R.id.imgPause);
            pill = found.findViewById(R.id.txtSpeed);
            wave = found.findViewById(R.id.seekBarV);
            if (found instanceof me.jagar.chatvoiceplayerlibrary.VoicePlayerView)
            {
                ((me.jagar.chatvoiceplayerlibrary.VoicePlayerView) found).setAudio(note);
            }
            else
            {
                ((me.jagar.chatvoiceplayerlibrary.vVoicePlayerView) found).setAudio(note);
            }
            screen.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
                if (now != null)
                {
                    keys.add(named(now));
                }
            });
            return null;
        });
        settle();
        assertEquals("the wave shows", View.VISIBLE, (int) onMain(() -> wave.getVisibility()));
        ui.setOnAccessibilityEventListener(event -> {
            // Read off the event alone: a node read here, on the app's main thread, waits for the app's own
            // (SpokenLineDeviceTest.READER).
            final int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                told.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                told.add("announcement '" + words(event) + "'");
                announced.add(words(event));
            }
        });
    }

    /** TalkBack's focus put on {@code control}, as its swipe puts it. */
    private void give(@NonNull final View control)
    {
        onMain(() -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus put on " + onMain(() -> named(control)) + "; it is on " + spokenName(),
                   onMain(control::isAccessibilityFocused));
    }

    /** TalkBack's double tap on {@code control}: the click of its node; then the note plays, or stands. */
    private void tap(@NonNull final View control, final boolean plays)
    {
        told.clear();
        assertTrue("the click of " + onMain(() -> named(control)),
                   onMain(() -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)));
        if (plays)
        {
            playing();
        }
        else
        {
            settle();
        }
    }

    /** A keyboard's focus put on {@code control}. */
    private void focusOn(@NonNull final View control)
    {
        onMain(control::requestFocus);
        settle();
        assertTrue("a keyboard's focus put on " + onMain(() -> named(control)) + "; it is on " + focusName(),
                   onMain(control::isFocused));
    }

    /** A keyboard's Enter on the control that holds its focus; then the note plays, or stands. */
    private void enter(final boolean plays)
    {
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        if (plays)
        {
            playing();
        }
    }

    /**
     * The note plays: Pause in Listen's place. A phone that plays no sound stops the note by itself right after its
     * start, and the player shows Listen again; from then on the note's tick of a note that plays is the test's, once
     * the player heard the stop, and what was told before it goes to the log.
     */
    private void playing()
    {
        settle();
        if (!driven && onMain(() -> ChatVoicePlaybackManager.isPlaying() && (pause.getVisibility() == View.VISIBLE)))
        {
            return;
        }
        if (!driven)
        {
            driven = true;
            log("the note did not play on this phone: its ticks are the test's from now on; TalkBack was told " + told
                + ", a keyboard's focus went " + keys);
        }
        told.clear();
        keys.clear();
        final String note = path;
        onMain(() -> {
            ((ChatVoicePlaybackManager.Listener) player).onVoicePlaybackTick(note, true, 100);
            return null;
        });
        settle();
        assertTrue("Pause in Listen's place", onMain(() -> pause.getVisibility() == View.VISIBLE));
    }

    /** The note at its end: Listen in Pause's place and the pill gone. */
    private void ended()
    {
        final BooleanSupplier atRest = () -> onMain(() -> listen.getVisibility() == View.VISIBLE
                                                          && pill.getVisibility() == View.GONE);
        if (driven)
        {
            final String note = path;
            onMain(() -> {
                ((ChatVoicePlaybackManager.Listener) player).onVoicePlaybackTick(note, false, 0);
                return null;
            });
        }
        else if (!waitFor(atRest, SHORT_MS + 4000L))
        {
            log("the note did not reach its end: stopped");
            final String note = path;
            onMain(() -> {
                ChatVoicePlaybackManager.stopAndForget(note);
                return null;
            });
        }
        settle();
        assertTrue("Listen in Pause's place and the pill gone", atRest.getAsBoolean());
    }

    private void assertSpokenOn(@NonNull final String step, @NonNull final View control)
    {
        final String on = spokenName();
        final String service = serviceFocus();
        log(step + ": TalkBack's focus on " + on + " (the service: " + service + "), told " + told);
        assertTrue(step + ": TalkBack's focus on " + onMain(() -> named(control)) + "; it is on " + on,
                   onMain(control::isAccessibilityFocused));
        final String words = onMain(() -> named(control));
        if (control != back)
        {
            assertEquals(step + ": it alone told", Collections.singletonList(words), told);
        }
    }

    private void assertKeyOn(@NonNull final String step, @NonNull final View control, @NonNull final String alone)
    {
        log(step + ": a keyboard's focus on " + focusName() + ", went " + keys);
        assertTrue(step + ": a keyboard's focus on " + alone + "; it is on " + focusName(),
                   onMain(control::isFocused));
        assertEquals(step + ": straight there, through no other control", Collections.singletonList(alone), keys);
    }

    /** The wave's node as the service reads it. */
    @NonNull
    private AccessibilityNodeInfo waveNode(@NonNull final String name)
    {
        final String id = app.getResources().getResourceName(R.id.seekBarV);
        final AtomicReference<AccessibilityNodeInfo> found = new AtomicReference<>();
        waitFor(() -> {
            final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null)
            {
                return false;
            }
            for (final AccessibilityNodeInfo one : root.findAccessibilityNodeInfosByViewId(id))
            {
                if (one.isVisibleToUser())
                {
                    found.set(one);
                    return true;
                }
            }
            return false;
        }, 10_000L);
        assertNotNull(name + ": the wave's node", found.get());
        return found.get();
    }

    @NonNull
    private static String range(@NonNull final AccessibilityNodeInfo node)
    {
        final AccessibilityNodeInfo.RangeInfo range = node.getRangeInfo();
        return (range == null) ? "none" : range.getCurrent() + "/" + range.getMax();
    }

    /** What TalkBack's focus stands on, as the service finds it. */
    @NonNull
    private static String serviceFocus()
    {
        final AccessibilityNodeInfo focus = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focus == null)
        {
            return "nothing";
        }
        return "'" + (TextUtils.isEmpty(focus.getContentDescription()) ? focus.getText()
                                                                         : focus.getContentDescription()) + "'";
    }

    @NonNull
    private String spokenName()
    {
        return onMain(() -> named(spokenFocus(column)));
    }

    @NonNull
    private String focusName()
    {
        return onMain(() -> named(player.getRootView().findFocus()));
    }

    @Nullable
    private static View spokenFocus(@Nullable final View view)
    {
        if (view == null)
        {
            return null;
        }
        if (view.isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = spokenFocus(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** A control by its words: what TalkBack says of it first. */
    @NonNull
    private static String named(@Nullable final View view)
    {
        if (view == null)
        {
            return "nothing";
        }
        if (!TextUtils.isEmpty(view.getContentDescription()))
        {
            return view.getContentDescription().toString();
        }
        if ((view instanceof android.widget.TextView) && !TextUtils.isEmpty(((android.widget.TextView) view).getText()))
        {
            return ((android.widget.TextView) view).getText().toString();
        }
        return view.getClass().getSimpleName()
               + ((view.getId() == View.NO_ID) ? "" : " " + view.getResources().getResourceEntryName(view.getId()));
    }

    @NonNull
    private static String words(@NonNull final AccessibilityEvent event)
    {
        return TextUtils.isEmpty(event.getContentDescription()) ? TextUtils.join("", event.getText())
                                                                : event.getContentDescription().toString();
    }

    @NonNull
    private static String rowName(final int row)
    {
        return (row == R.layout.message_list_ft_outgoing) ? "sent note" : "received note";
    }

    /** A WAV of {@code ms} of silence, 8 kHz mono 16-bit. */
    @NonNull
    private static byte[] wav(final int ms)
    {
        final int rate = 8000;
        final int data = rate * ms / 1000 * 2;
        final ByteBuffer wav = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + data)
           .put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
           .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data);
        return wav.array();
    }

    /** {@code ms} of silence in the app's cache, as a sent note lies. */
    @NonNull
    private static File silence(@NonNull final String name, final int ms)
    {
        final File file = new File(app.getCacheDir(), name);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(wav(ms));
        }
        catch (IOException e)
        {
            throw new AssertionError("the note not written: " + e);
        }
        return file;
    }

    /** {@code ms} of silence in the test's store, as a received note lies; its path there. */
    @NonNull
    private static String stored(@NonNull final String name, final int ms)
    {
        storeMade();
        final String inStore = "/" + name;
        onStore(() -> {
            try (info.guardianproject.iocipher.FileOutputStream out =
                         new info.guardianproject.iocipher.FileOutputStream(inStore))
            {
                out.write(wav(ms));
            }
            return null;
        });
        return inStore;
    }

    /**
     * The test's store, once: in the app's cache, with the test's key. A profile on the phone, its database or its
     * store, or a store open already, and the test refuses with nothing written.
     */
    private static void storeMade()
    {
        if (store != null)
        {
            return;
        }
        // Where the app keeps a profile (ProfileStore.databasePath and filesPath), read without making its folders:
        // Context.getDir(name) is "app_" + name in the app's data.
        final File data = new File(app.getApplicationInfo().dataDir);
        final File database = new File(data, "app_dbs/" + MainActivity.MAIN_DB_NAME);
        final File files = new File(data, "app_vfs/" + MainActivity.MAIN_VFS_NAME);
        assertFalse("a profile on this phone: the test makes no store and writes nothing",
                    database.exists() || files.exists());
        final File made = new File(app.getCacheDir(), STORE_NAME);
        onStore(() -> {
            final VirtualFileSystem vfs = VirtualFileSystem.get();
            assertFalse("a store open already: the test writes nothing", vfs.isMounted());
            if (made.exists())
            {
                assertTrue("the test's store of a run before deleted", made.delete());
            }
            vfs.createNewContainer(made.getAbsolutePath(), STORE_KEY);
            vfs.mount(STORE_KEY);
            return null;
        });
        store = made;
        log("store: made in the app's cache, " + made.getName());
    }

    /** What {@code what} gives on the store's own thread; what fails there fails the test. */
    private static <T> T onStore(@NonNull final Callable<T> what)
    {
        try
        {
            return STORE_THREAD.submit(what).get(30L, TimeUnit.SECONDS);
        }
        catch (ExecutionException e)
        {
            throw new AssertionError("on the store's thread: " + e.getCause(), e.getCause());
        }
        catch (InterruptedException | TimeoutException e)
        {
            throw new AssertionError("on the store's thread: " + e, e);
        }
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private static void spoken(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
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
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on, 5_000L));
    }

    /** The screen at rest: the drawing done, the events sent. */
    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void log(@NonNull final String line)
    {
        Log.i(TAG, "voice " + line);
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
     * What {@code what} gives on the main thread. What fails there fails the test on its own thread: a failure on the
     * main thread would end the app's process, and the run with it.
     */
    private static <T> T onMain(@NonNull final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            try
            {
                got.set(what.get());
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        if (thrown.get() != null)
        {
            throw new AssertionError("on the main thread: " + thrown.get(), thrown.get());
        }
        return got.get();
    }

    private static boolean waitFor(@NonNull final BooleanSupplier condition, final long ms)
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
