package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.khandaq.messenger.R;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SYS-03, commit 8; docs/DESIGN-start-without-screen.md, sections 1 and 11): Khandaq started by itself, with
 * no screen ever made. The start calls init and the registrar of packets on an instance of MainActivity it made and
 * never shows (Q16 B), and the core calls every callback on the class (ToxStartTest holds both in the code). Each kind
 * a person sees comes in this way and does what it does with a screen: a text, a request to be a contact, a file, an
 * invitation to a group and to an old conference, a call. Each is a step of its own, which fails by its name. The
 * instance stays as it was made: no context of its own, never the main screen, never started, so never in the recent
 * apps; only the call opens a screen, the call's own.
 */
@Config(shadows = NeverShownScreenTest.NoFileIds.class)
public class NeverShownScreenTest extends OnOldAndroid
{
    private static final String TEXT = "Peace be upon you, are you there?";
    private static final String ASKED = "Salam, this is Amina from the course";
    private static final String FILE = "notes.txt";
    private static final String GROUP = "Family";
    /** Past the two seconds a chat waits for its next notification (Notification_new_message_every_millis). */
    private static final long BETWEEN_MS = 2_500L;

    @Test
    public void each_kind_of_callback_comes_in_with_no_screen_and_the_instance_of_the_natives_stays_unseen()
    {
        start(null, "en-US");
        final Activity natives = OldAndroidProfile.startedByItself(app());
        assertSame("the callbacks' context", app(), OldAndroidProfile.callbacksContext());
        final Map<String, Throwable> failed = new LinkedHashMap<>();

        step(failed, "a text", () -> {
            OldAndroidProfile.contactWrites(TEXT);
            idle(BETWEEN_MS);
            assertTrue("not kept", OldAndroidProfile.kept(TEXT));
            told(OldAndroidProfile.contactShown(), TEXT);
        });
        step(failed, "a request to be a contact", () -> {
            OldAndroidProfile.someoneAsks(ASKED);
            idle(BETWEEN_MS);
            assertTrue("no card", OldAndroidProfile.requestWaits());
            told(app().getString(R.string.air_band_request_title), ASKED);
        });
        step(failed, "a file", () -> {
            OldAndroidProfile.contactOffers(FILE, 1_000L);
            idle(BETWEEN_MS);
            assertTrue("no entry", OldAndroidProfile.offered(FILE));
            told(OldAndroidProfile.contactShown(), OldAndroidProfile.fileWords(app(), FILE));
        });
        step(failed, "an invitation to a group and to a conference", () -> {
            OldAndroidProfile.contactInvites(GROUP);
            idle(BETWEEN_MS);
            assertEquals("the cards", "[CONFERENCE, GROUP]", OldAndroidProfile.invitations());
            told(OldAndroidProfile.contactShown(), GROUP);
            told(OldAndroidProfile.contactShown(), app().getString(R.string.air_band_invite));
        });
        step(failed, "a call", () -> {
            OldAndroidProfile.contactCalls();
            idle(BETWEEN_MS);
            assertTrue("not ringing", OldAndroidProfile.ringing());
            final Intent screen = Shadows.shadowOf(app()).getNextStartedActivity();
            assertNotNull("no call screen", screen);
            assertEquals("com.zoffcc.applications.trifa.CallingActivity", screen.getComponent().getClassName());
            // Who calls is the title from Android 12, the call's own form, and the text before it.
            final Notification call = called();
            assertTrue("who calls", (call.extras.getCharSequence(Notification.EXTRA_TITLE) + " "
                                     + call.extras.getCharSequence(Notification.EXTRA_TEXT))
                    .contains(OldAndroidProfile.contactShown()));
            assertNotNull("not over the screen", call.fullScreenIntent);
        });
        none(failed);

        assertNull("attached", natives.getBaseContext());
        assertTrue("the main screen", OldAndroidProfile.noMainScreen());
        assertNull("another screen", Shadows.shadowOf(app()).getNextStartedActivity());
    }

    private static void step(final Map<String, Throwable> failed, final String kind, final Runnable comes)
    {
        try
        {
            comes.run();
        }
        catch (Throwable fault)
        {
            failed.put(kind, fault);
        }
    }

    private static NotificationManager manager()
    {
        return app().getSystemService(NotificationManager.class);
    }

    /** The notification of the incoming call. */
    private static Notification called()
    {
        for (final Notification n : Shadows.shadowOf(manager()).getAllNotifications())
        {
            if (Notification.CATEGORY_CALL.equals(n.category))
            {
                return n;
            }
        }
        throw new AssertionError("no notification of the call");
    }

    /** A notification of the app has {@code title} and says {@code words}. */
    private static void told(final String title, final String words)
    {
        final List<String> shown = new ArrayList<>();
        for (final Notification n : Shadows.shadowOf(manager()).getAllNotifications())
        {
            final String saidTitle = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE));
            final String said = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT));
            if (saidTitle.equals(title) && said.contains(words))
            {
                return;
            }
            shown.add(saidTitle + ": " + said);
        }
        throw new AssertionError("no notification " + title + ": " + words + " in " + shown);
    }

    /**
     * toxcore that gives no id of an offered file, as MainActivity allows: its buffer is a direct one, whose bytes ART
     * keeps in an array and the JVM does not.
     */
    @Implements(className = "com.zoffcc.applications.trifa.MainActivity", isInAndroidSdk = false)
    public static class NoFileIds extends CountedRemakes
    {
        @Implementation
        protected static int tox_file_get_file_id(final long friendNumber, final long fileNumber,
                                                  final ByteBuffer fileId)
        {
            return -1;
        }
    }
}
