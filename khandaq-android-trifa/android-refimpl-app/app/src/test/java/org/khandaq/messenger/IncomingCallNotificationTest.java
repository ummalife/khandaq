package org.khandaq.messenger;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Build;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.CallingActivity;
import com.zoffcc.applications.trifa.StartMainActivityWrapper;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowNotificationManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (02.12.2026): a call that comes while the app is out of sight. From Android 12 on it is posted in the form of
 * a call, which Android 16 leaves out of the groups it makes: in one, beside an unread message, it lost its sound and
 * the full screen. Where that form is refused it is posted as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = IncomingCallNotificationTest.Shade.class)
public class IncomingCallNotificationTest
{
    /** The notifications of the phone, which may not allow the app a full screen, or refuse some forms. */
    @Implements(NotificationManager.class)
    public static class Shade extends ShadowNotificationManager
    {
        static boolean fullScreen;
        static boolean refusesCalls;
        static boolean refusesAll;

        @Implementation(minSdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        protected boolean canUseFullScreenIntent()
        {
            return fullScreen;
        }

        @Implementation
        @Override
        protected void notify(final String tag, final int id, final Notification n)
        {
            if (refusesAll || (refusesCalls && (template(n) != null)))
            {
                throw new IllegalArgumentException("refused");
            }
            super.notify(tag, id, n);
        }
    }

    private static final String CALL = Notification.CallStyle.class.getName();

    private Context context;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        Shade.fullScreen = true;
        Shade.refusesCalls = false;
        Shade.refusesAll = false;
        context = context();
        nm = context.getSystemService(NotificationManager.class);
    }

    @Test
    public void a_call_has_the_form_of_a_call_from_android_12_on()
    {
        assertFalse(HelperCallNotification.asCall(26));
        assertFalse(HelperCallNotification.asCall(30));
        assertTrue(HelperCallNotification.asCall(31));
        assertTrue(HelperCallNotification.asCall(36));
    }

    @Test
    public void the_form_of_a_call_names_the_caller_and_stands_in_no_group()
    {
        final Notification n = HelperCallNotification.notification(context, "Amina", false, true);
        assertEquals(CALL, template(n));
        assertNull(n.getGroup());
        assertEquals("Amina", text(n, Notification.EXTRA_TITLE));
        assertEquals("Incoming call", text(n, Notification.EXTRA_TEXT));
        assertEquals("Amina", person(n).getName().toString());
        assertFalse(n.extras.getBoolean(Notification.EXTRA_CALL_IS_VIDEO));
        assertWaitsForAnAnswer(n);
    }

    @Test
    public void a_video_call_says_so()
    {
        final Notification n = HelperCallNotification.notification(context, "Amina", true, true);
        assertEquals("Incoming call · Video", text(n, Notification.EXTRA_TEXT));
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CALL_IS_VIDEO));
        final Notification plain = HelperCallNotification.notification(context, "Amina", true, false);
        assertEquals("Amina · Video", text(plain, Notification.EXTRA_TEXT));
    }

    @Test
    public void a_caller_without_a_name_is_a_contact()
    {
        for (final String none : new String[]{null, ""})
        {
            final Notification n = HelperCallNotification.notification(context, none, false, true);
            assertEquals(CALL, template(n));
            assertEquals("Contact", text(n, Notification.EXTRA_TITLE));
            assertEquals("Contact", person(n).getName().toString());
            assertEquals("Contact", text(HelperCallNotification.notification(context, none, false, false),
                                         Notification.EXTRA_TEXT));
        }
    }

    @Test
    public void its_buttons_are_the_ones_of_the_app()
    {
        final Notification n = HelperCallNotification.notification(context, "Amina", false, true);
        assertAccepts(n.extras.getParcelable(Notification.EXTRA_ANSWER_INTENT, PendingIntent.class));
        assertDeclines(n.extras.getParcelable(Notification.EXTRA_DECLINE_INTENT, PendingIntent.class));
    }

    @Test
    public void the_plain_form_is_as_it_was()
    {
        final Notification n = HelperCallNotification.notification(context, "Amina", false, false);
        assertNull(template(n));
        assertNull(n.getGroup());
        assertEquals("Incoming call", text(n, Notification.EXTRA_TITLE));
        assertEquals("Amina", text(n, Notification.EXTRA_TEXT));
        assertEquals(2, n.actions.length);
        assertEquals("Accept", n.actions[0].title.toString());
        assertAccepts(n.actions[0].actionIntent);
        assertEquals("Decline", n.actions[1].title.toString());
        assertDeclines(n.actions[1].actionIntent);
        assertWaitsForAnAnswer(n);
    }

    @Test
    public void a_phone_that_allows_no_full_screen_still_gets_the_form_of_a_call()
    {
        Shade.fullScreen = false;
        // The system takes the full screen out by itself; without one it would refuse the form.
        final Notification n = HelperCallNotification.notification(context, "Amina", false, true);
        assertEquals(CALL, template(n));
        assertNotNull(n.fullScreenIntent);
        assertNull(HelperCallNotification.notification(context, "Amina", false, false).fullScreenIntent);
    }

    @Test
    public void a_call_is_shown_once_and_taken_back()
    {
        HelperCallNotification.show(context, "Amina", true);
        assertEquals(1, shadowOf(nm).getAllNotifications().size());
        final Notification n = shadowOf(nm).getNotification(HelperCallNotification.INCOMING_CALL_NOTIFICATION_ID);
        assertEquals(CALL, template(n));
        assertEquals("Amina", text(n, Notification.EXTRA_TITLE));
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CALL_IS_VIDEO));
        assertEquals(KhandaqPush.INCOMING_CALL_CHANNEL_ID, n.getChannelId());
        assertEquals(NotificationManager.IMPORTANCE_HIGH,
                     nm.getNotificationChannel(KhandaqPush.INCOMING_CALL_CHANNEL_ID).getImportance());
        HelperCallNotification.cancel(context);
        assertEquals(0, shadowOf(nm).getAllNotifications().size());
    }

    @Test
    public void where_the_form_of_a_call_is_refused_it_is_shown_as_before()
    {
        Shade.refusesCalls = true;
        HelperCallNotification.show(context, "Amina", false);
        final Notification n = shadowOf(nm).getNotification(HelperCallNotification.INCOMING_CALL_NOTIFICATION_ID);
        assertNotNull(n);
        assertNull(template(n));
        assertEquals("Amina", text(n, Notification.EXTRA_TEXT));
        assertNull(shadowOf((Application) ApplicationProvider.getApplicationContext()).getNextStartedActivity());
    }

    @Test
    public void where_every_form_is_refused_the_app_opens()
    {
        Shade.refusesAll = true;
        HelperCallNotification.show(context, "Amina", false);
        assertEquals(0, shadowOf(nm).getAllNotifications().size());
        final Intent opened = shadowOf((Application) ApplicationProvider.getApplicationContext())
                .getNextStartedActivity();
        assertNotNull(opened);
        assertEquals(StartMainActivityWrapper.class.getName(), opened.getComponent().getClassName());
    }

    private static void assertWaitsForAnAnswer(final Notification n)
    {
        assertEquals(KhandaqPush.INCOMING_CALL_CHANNEL_ID, n.getChannelId());
        assertEquals(Notification.CATEGORY_CALL, n.category);
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility);
        assertTrue((n.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        assertFalse((n.flags & Notification.FLAG_AUTO_CANCEL) != 0);
        assertNotNull(n.fullScreenIntent);
        assertOpensTheCall(n.fullScreenIntent);
        assertOpensTheCall(n.contentIntent);
    }

    private static void assertOpensTheCall(final PendingIntent intent)
    {
        final Intent saved = shadowOf(intent).getSavedIntent();
        assertEquals(CallingActivity.class.getName(), saved.getComponent().getClassName());
        assertFalse(saved.hasExtra(HelperCallNotification.EXTRA_ACCEPT_NOW));
    }

    private static void assertAccepts(final PendingIntent intent)
    {
        assertTrue(shadowOf(intent).isActivityIntent());
        final Intent saved = shadowOf(intent).getSavedIntent();
        assertEquals(CallingActivity.class.getName(), saved.getComponent().getClassName());
        assertTrue(saved.getBooleanExtra(HelperCallNotification.EXTRA_ACCEPT_NOW, false));
    }

    private static void assertDeclines(final PendingIntent intent)
    {
        assertTrue(shadowOf(intent).isBroadcastIntent());
        final Intent saved = shadowOf(intent).getSavedIntent();
        assertEquals(IncomingCallReceiver.class.getName(), saved.getComponent().getClassName());
        assertEquals(HelperCallNotification.ACTION_DECLINE, saved.getAction());
    }

    private static String template(final Notification n)
    {
        return n.extras.getString(Notification.EXTRA_TEMPLATE);
    }

    private static String text(final Notification n, final String extra)
    {
        return n.extras.getCharSequence(extra).toString();
    }

    private static android.app.Person person(final Notification n)
    {
        return n.extras.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person.class);
    }

    /** No resources of the app are in Robolectric's here: these strings are as values/strings.xml has them. */
    private static Context context()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources strings = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                if (id == R.string.notification_incoming_call_title)
                {
                    return "Incoming call";
                }
                if (id == R.string.notification_incoming_call_unknown)
                {
                    return "Contact";
                }
                if (id == R.string.notification_incoming_call_video)
                {
                    return "Video";
                }
                if (id == R.string.notification_incoming_call_accept)
                {
                    return "Accept";
                }
                if (id == R.string.notification_incoming_call_decline)
                {
                    return "Decline";
                }
                return "string " + id;
            }

            // What the form of a call looks up for its buttons.
            @Override
            public int getColor(final int id, final Theme theme)
            {
                return 0;
            }

            @Override
            public String getResourceName(final int id)
            {
                return "org.khandaq.messenger:drawable/icon_" + id;
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return strings;
            }
        };
    }
}
