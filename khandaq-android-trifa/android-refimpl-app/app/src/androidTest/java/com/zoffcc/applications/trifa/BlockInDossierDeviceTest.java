package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.NonNull;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CNT-04): Block in a person's dossier on a device, as a person does it: the chat opened on the dossier,
 * Block, then the verb of the question. The chat closes with the dossier still over it (closed first, it showed the
 * chat again for a moment), and the list it closes onto has lost the person when it comes back: the snapshot Air
 * built before, which a list shows until it is built again, no longer holds them. The contact is a row of this
 * profile's database, added to toxcore as a chat of it adds any contact of the database toxcore lacks; the removal
 * takes it from both. The test takes the block away again, and the contact too if the removal failed.
 */
@RunWith(AndroidJUnit4.class)
public class BlockInDossierDeviceTest
{
    private static final String TAG = "KQBLOCK";
    private static final long WAIT_MS = 20_000L;

    private UiAutomation ui;

    @Test
    public void block_in_the_dossier_closes_the_chat_over_it_onto_a_list_without_them()
    {
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        final Context app = instrumentation.getTargetContext();
        assertNotNull("the main screen of a test profile", MainScreenDevice.open());
        ui = instrumentation.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);

        final String key = randomKey();
        final String id = AirRepository.FRIEND_PREFIX + key;
        final AtomicReference<Boolean> dossierOpenAsItClosed = new AtomicReference<>();
        final AtomicReference<Boolean> listHeldThem = new AtomicReference<>();
        final AtomicBoolean chatGone = new AtomicBoolean(false);
        final Application.ActivityLifecycleCallbacks watch = new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityPaused(@NonNull final Activity activity)
            {
                if (activity instanceof MessageListActivity && activity.isFinishing() && !chatGone.get())
                {
                    dossierOpenAsItClosed.set(dossierOpen((MessageListActivity) activity));
                    chatGone.set(true);
                }
            }

            @Override
            public void onActivityStarted(@NonNull final Activity activity)
            {
                if (activity instanceof MainActivity && chatGone.get() && listHeldThem.get() == null)
                {
                    listHeldThem.set(AirRepository.snapshot().entry(id) != null);
                }
            }

            @Override
            public void onActivityCreated(@NonNull final Activity activity, final Bundle state)
            {
            }

            @Override
            public void onActivityResumed(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivityStopped(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity activity, @NonNull final Bundle state)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity activity)
            {
            }
        };
        final Application application = (Application) app.getApplicationContext();
        try
        {
            insertContact(key);
            assertTrue("the contact in toxcore", waitFor(() -> inToxcore(instrumentation, key)));
            AirRepository.requestRefreshNow();
            assertTrue("the list holds the contact", waitFor(() -> AirRepository.snapshot().entry(id) != null));
            application.registerActivityLifecycleCallbacks(watch);

            final Intent open = new Intent(app, MessageListActivity.class);
            open.putExtra("friendnum", -1L);
            open.putExtra("friend_pubkey", key);
            open.putExtra(MessageListActivity.EXTRA_OPEN_DOSSIER, true);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(open);
            assertTrue("the chat open on the dossier", waitFor(() -> {
                final Activity front = MainScreenDevice.resumed();
                return front instanceof MessageListActivity && dossierOpen((MessageListActivity) front);
            }));
            MainScreenDevice.settle();
            final MessageListActivity chat = (MessageListActivity) MainScreenDevice.resumed();
            final AccessibilityNodeInfo chatRoot = ui.getRootInActiveWindow();
            assertNotNull("the window of the chat", chatRoot);
            final int chatWindow = chatRoot.getWindowId();

            instrumentation.runOnMainSync(() -> chat.airPanel.onDossierBlock());
            assertTrue("the verb of the question, in its own window",
                       clickTextOutside(app.getString(R.string.air_dossier_block), chatWindow));
            assertTrue("back on the main screen", waitFor(
                    () -> MainScreenDevice.resumed() instanceof MainActivity && listHeldThem.get() != null));
            Log.i(TAG, "dossier open as the chat closed: " + dossierOpenAsItClosed.get() + ", list held them: "
                       + listHeldThem.get());
            assertEquals("the dossier stayed over the chat as it closed", Boolean.TRUE, dossierOpenAsItClosed.get());
            assertEquals("the list the chat closed onto no longer held them", Boolean.FALSE, listHeldThem.get());
            assertTrue("gone from the database", contactRows(key).isEmpty());
            assertTrue("blocked", AirBlockList.isBlocked(key));
            MainScreenDevice.settle();
            assertNull("not built back into the list", AirRepository.snapshot().entry(id));
        }
        finally
        {
            application.unregisterActivityLifecycleCallbacks(watch);
            if (!contactRows(key).isEmpty())
            {
                instrumentation.runOnMainSync(() -> FriendListHolder.delete_friend_now(key));
            }
            AirBlockList.unblock(key);
        }
    }

    // ---- helpers ----

    /** Whether the chat's dossier stands open over it now. */
    private static boolean dossierOpen(final MessageListActivity chat)
    {
        if (chat.airPanel == null)
        {
            return false;
        }
        try
        {
            final Field dossier = AirChatPanel.class.getDeclaredField("dossier");
            dossier.setAccessible(true);
            final AirDossier shown = (AirDossier) dossier.get(chat.airPanel);
            return shown != null && shown.isOpen();
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private static String randomKey()
    {
        final byte[] bytes = new byte[32];
        ThreadLocalRandom.current().nextBytes(bytes);
        // toxcore takes a public key only when the top bit of its last byte is clear (public_key_valid).
        bytes[31] &= 0x7F;
        final StringBuilder hex = new StringBuilder(64);
        for (final byte b : bytes)
        {
            hex.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return hex.toString();
    }

    /** A contact as a restore writes one: a row of the database only, offline, never seen. */
    private static void insertContact(final String key)
    {
        final FriendList row = new FriendList();
        row.tox_public_key_string = key;
        row.name = "Probe label";
        row.alias_name = "";
        row.status_message = "";
        row.added_timestamp = System.currentTimeMillis();
        row.last_online_timestamp = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        row.last_online_timestamp_real = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        TrifaToxService.orma.insertIntoFriendList(row);
    }

    /** The contact added to toxcore as a chat of it adds it; true once it is there. */
    private static boolean inToxcore(final Instrumentation instrumentation, final String key)
    {
        final AtomicLong number = new AtomicLong(-1L);
        instrumentation.runOnMainSync(() -> number.set(HelperFriend.ensure_friend_in_tox_core(key)));
        return number.get() >= 0;
    }

    private static List<FriendList> contactRows(final String key)
    {
        return TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(key).toList();
    }

    /** The nodes that say {@code text}, in every window on the screen. */
    private List<AccessibilityNodeInfo> byText(final String text)
    {
        final List<AccessibilityNodeInfo> found = new ArrayList<>();
        for (final AccessibilityWindowInfo window : ui.getWindows())
        {
            final AccessibilityNodeInfo root = window.getRoot();
            if (root != null)
            {
                found.addAll(root.findAccessibilityNodeInfosByText(text));
            }
        }
        return found;
    }

    /**
     * Clicks the node that says exactly {@code text} in a window other than {@code notWindow} (the question's sheet,
     * not the dossier under it, whose own row says the same), or the nearest clickable node around it.
     */
    private boolean clickTextOutside(final String text, final int notWindow)
    {
        final long end = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < end)
        {
            for (final AccessibilityNodeInfo node : byText(text))
            {
                final CharSequence says = node.getText();
                if (node.getWindowId() == notWindow || says == null || !text.contentEquals(says))
                {
                    continue;
                }
                AccessibilityNodeInfo at = node;
                while (at != null && !at.isClickable())
                {
                    at = at.getParent();
                }
                if (at != null && at.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                {
                    return true;
                }
            }
            SystemClock.sleep(250L);
        }
        return false;
    }

    private static boolean waitFor(final BooleanSupplier condition)
    {
        final long end = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < end)
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        return condition.getAsBoolean();
    }
}
