package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): a share to several chats stands under the sheet Forward
 * of what came of it until that sheet is closed, then its screen closes; made anew in between (a change of the
 * system's look), the screen lists nothing again, sends nothing again, and shows the same sheet again (ShareTold).
 *
 * <p>A unit test has no resources of the app, so no screen of the app is made here (MediaViewerRemadeTest):
 * ShareScreen is a share screen to ShareTold as ShareActivity is one, its list, its sheet and its closing counted, and
 * ShareActivity is read to be that (the_share_screen_hands_its_send_and_its_sheet_to_share_told). Its sheet is a
 * platform dialog with AirSheet.closesThen, as AirSheet.tell's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ShareToldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String WORDS = "Forwarded to chats: 1\nNot sent to Archive: The topic is closed";

    @Rule
    public final Screens screens = new Screens();

    private Application app;
    /** Where each send went from, in their order. */
    private final List<Context> sent = new ArrayList<>();
    /** What was to follow each send, in their order (null for nothing). */
    private final List<Runnable> following = new ArrayList<>();

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        // What the screens of the test before left on the main thread (their sheets closed with them) runs first.
        idle();
        ShareScreen.reset();
    }

    /**
     * A share screen to ShareTold, as ShareActivity is one: a list of chats it shows (handleShare), the sheet Forward
     * over it (AirForwardPicker.tellHeld), its closing unless a list is open (finishUnlessNewerShare), and its sheet
     * gone with it, as AirSheet.ClosesWithScreen takes it.
     */
    public static class ShareScreen extends Activity
    {
        static int lists = 0;
        /** Lists of a newer share, as onNewIntent opens them (ShareActivity.handleShare of its intent). */
        static int newer = 0;
        static int closes = 0;
        /** The words of every sheet shown, in their order. */
        static final List<String> told = new ArrayList<>();

        Object kept;
        @Nullable
        Dialog sheet;
        /** Lists open and not answered, as ShareActivity's targetListsOpen. */
        int listsOpen = 0;

        static void reset()
        {
            lists = 0;
            newer = 0;
            closes = 0;
            told.clear();
        }

        @Override
        protected void onCreate(@Nullable final Bundle saved)
        {
            super.onCreate(saved);
            kept = ShareToldApi.made(this, new ShareToldApi.Does()
            {
                @Override
                public void list()
                {
                    lists++;
                    listsOpen++;
                }

                @Override
                public void tell(final String words, final Runnable closed)
                {
                    sheetOf(words, closed);
                }

                @Override
                public void close()
                {
                    closes++;
                    if (listsOpen == 0)
                    {
                        finish();
                    }
                }
            });
            ShareToldApi.takeUp(kept, saved);
        }

        /** The sheet Forward with {@code words} over this screen, {@code closed} run once it is gone. */
        void sheetOf(final String words, final Runnable closed)
        {
            sheet = new Dialog(this);
            ShareToldApi.closesThen(sheet, closed);
            sheet.show();
            told.add(words);
        }

        @Override
        protected void onNewIntent(final Intent intent)
        {
            super.onNewIntent(intent);
            setIntent(intent);
            newer++;
            listsOpen++;
        }

        /** Send pressed in its list: the list answered, the send read off the main thread from now on. */
        String send()
        {
            listsOpen = Math.max(0, listsOpen - 1);
            return ShareToldApi.reads(kept);
        }

        @Override
        protected void onSaveInstanceState(final Bundle out)
        {
            super.onSaveInstanceState(out);
            ShareToldApi.save(kept, out);
        }

        @Override
        protected void onDestroy()
        {
            if ((sheet != null) && sheet.isShowing())
            {
                sheet.dismiss();
            }
            ShareToldApi.gone(kept);
            super.onDestroy();
        }
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A send whose result names a chat: it goes from the screen given, and its sheet Forward stands over it. */
    private ShareToldApi.Sends held()
    {
        return (where, done) -> {
            sent.add(where);
            following.add(done);
            ((ShareScreen) where).sheetOf(WORDS, done);
            return WORDS;
        };
    }

    /** A send every chat took: told by a toast, and what follows it runs at once. */
    private ShareToldApi.Sends toasted()
    {
        return (where, done) -> {
            sent.add(where);
            following.add(done);
            if (done != null)
            {
                done.run();
            }
            return null;
        };
    }

    /** A send that goes and only says where from. */
    private ShareToldApi.Sends noted()
    {
        return (where, done) -> {
            sent.add(where);
            following.add(done);
            return null;
        };
    }

    // ---- the sheet stays ----

    @Test
    public void the_sheet_of_a_share_stands_over_its_screen_until_it_is_closed_then_the_screen_closes()
    {
        final ShareScreen screen = screens.build(ShareScreen.class).setup().get();
        assertEquals(1, ShareScreen.lists);
        final String mark = screen.send();
        ShareToldApi.landed(mark, app, held());
        idle();
        assertEquals(Collections.singletonList(screen), sent);
        assertNotNull(screen.sheet);
        assertTrue(screen.sheet.isShowing());
        assertFalse("the screen stands under its sheet", screen.isFinishing());
        assertEquals(0, ShareScreen.closes);

        screen.sheet.dismiss();
        idle();
        assertTrue(screen.isFinishing());
        assertEquals(1, ShareScreen.closes);
    }

    @Test
    public void a_send_told_without_a_sheet_closes_its_screen_at_once()
    {
        final ShareScreen screen = screens.build(ShareScreen.class).setup().get();
        ShareToldApi.landed(screen.send(), app, toasted());
        idle();
        assertEquals(Collections.singletonList(screen), sent);
        assertNotNull("what follows a send told", following.get(0));
        assertTrue(screen.isFinishing());
        assertEquals(1, ShareScreen.closes);

        // Nothing left to send (every file lost in the copy): the screen closes as well.
        final ShareScreen next = screens.build(ShareScreen.class).setup().get();
        ShareToldApi.landed(next.send(), app, null);
        idle();
        assertEquals(1, sent.size());
        assertTrue(next.isFinishing());
        assertEquals(2, ShareScreen.closes);
    }

    @Test
    public void what_follows_a_sheet_runs_once_whichever_way_it_goes()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        final String[] ways = {"OK", "Back", "a tap outside", "a swipe down", "OK and the screen gone at once"};
        for (final String way : ways)
        {
            final int[] runs = {0};
            final Dialog dialog = new Dialog(screen);
            ShareToldApi.closesThen(dialog, () -> runs[0]++);
            dialog.show();
            switch (way)
            {
                case "OK":
                    dialog.dismiss();
                    break;
                case "Back":
                    dialog.onBackPressed();
                    break;
                case "a tap outside":
                case "a swipe down":
                    // Each cancels the dialog (Dialog.onTouchEvent outside it; BottomSheetDialog on a swipe down).
                    dialog.cancel();
                    break;
                default:
                    dialog.dismiss();
                    dialog.dismiss();
                    break;
            }
            idle();
            dialog.dismiss();
            idle();
            assertEquals(way, 1, runs[0]);
        }
        final int[] none = {0};
        final Dialog never = new Dialog(screen);
        ShareToldApi.closesThen(never, () -> none[0]++);
        never.dismiss();
        idle();
        assertEquals("a sheet never shown", 0, none[0]);
    }

    // ---- made anew ----

    @Test
    public void a_screen_made_anew_under_the_sheet_shows_that_sheet_and_sends_nothing_again()
    {
        final ActivityController<ShareScreen> controller = screens.build(ShareScreen.class).setup();
        final ShareScreen first = controller.get();
        ShareToldApi.landed(first.send(), app, held());
        idle();

        controller.recreate();
        idle();
        final ShareScreen again = controller.get();
        assertNotSame(first, again);
        assertEquals("no second list of chats", 1, ShareScreen.lists);
        assertEquals("no second send", 1, sent.size());
        assertEquals("the same sheet again", Arrays.asList(WORDS, WORDS), ShareScreen.told);
        assertNotNull(again.sheet);
        assertTrue(again.sheet.isShowing());
        assertFalse(again.isFinishing());
        assertEquals("the sheet that went with the screen made anew closes nothing", 0, ShareScreen.closes);

        again.sheet.dismiss();
        idle();
        assertTrue(again.isFinishing());
        assertEquals(1, ShareScreen.closes);
    }

    @Test
    public void a_screen_made_anew_while_its_send_is_read_takes_what_it_comes_to()
    {
        final ActivityController<ShareScreen> controller = screens.build(ShareScreen.class).setup();
        final String mark = controller.get().send();
        controller.recreate();
        idle();
        final ShareScreen again = controller.get();
        assertEquals(1, ShareScreen.lists);
        assertFalse("it waits for its send", again.isFinishing());
        assertNull(again.sheet);

        ShareToldApi.landed(mark, app, held());
        idle();
        assertEquals("from the screen made anew", Collections.singletonList(again), sent);
        assertTrue(again.sheet.isShowing());
        assertFalse(again.isFinishing());

        again.sheet.dismiss();
        idle();
        assertTrue(again.isFinishing());
        assertEquals(1, ShareScreen.closes);
    }

    @Test
    public void a_screen_restored_with_its_send_lost_with_the_process_closes()
    {
        final ActivityController<ShareScreen> controller = screens.build(ShareScreen.class).setup();
        controller.get().send();
        ShareToldApi.readingLost();
        controller.recreate();
        idle();
        final ShareScreen again = controller.get();
        assertTrue("no empty screen left", again.isFinishing());
        assertEquals(1, ShareScreen.lists);
        assertTrue(sent.isEmpty());
        assertTrue(ShareScreen.told.isEmpty());
    }

    @Test
    public void a_share_goes_once_however_often_its_screen_is_made_anew()
    {
        final ActivityController<ShareScreen> controller = screens.build(ShareScreen.class).setup();
        // Before Send nothing went: the list of chats comes again.
        controller.recreate();
        idle();
        assertEquals(2, ShareScreen.lists);
        final String mark = controller.get().send();
        for (int i = 0; i < 2; i++)
        {
            controller.recreate();
            idle();
            assertFalse(controller.get().isFinishing());
        }
        ShareToldApi.landed(mark, app, held());
        idle();
        for (int i = 0; i < 2; i++)
        {
            controller.recreate();
            idle();
            assertTrue(controller.get().sheet.isShowing());
        }
        assertEquals("one send", 1, sent.size());
        assertEquals("no list after Send", 2, ShareScreen.lists);
        assertEquals(Arrays.asList(WORDS, WORDS, WORDS), ShareScreen.told);
        assertEquals(0, ShareScreen.closes);

        controller.get().sheet.dismiss();
        idle();
        assertTrue(controller.get().isFinishing());
        assertEquals(1, ShareScreen.closes);
        assertEquals(1, sent.size());
    }

    @Test
    public void a_screen_made_anew_after_its_send_lists_nothing_a_newer_share_included()
    {
        final ActivityController<ShareScreen> controller = screens.build(ShareScreen.class).setup();
        ShareToldApi.landed(controller.get().send(), app, held());
        idle();
        // A second share comes while the sheet of the first stands: its own list opens over it.
        controller.newIntent(new Intent(Intent.ACTION_SEND).setType("text/plain")
                                                           .putExtra(Intent.EXTRA_TEXT, "the second share"));
        idle();
        assertEquals(1, ShareScreen.newer);
        assertEquals(0, ShareScreen.closes);

        controller.recreate();
        idle();
        final ShareScreen again = controller.get();
        assertEquals("no list of the first share, sent", 1, ShareScreen.lists);
        assertEquals("the first share went once", 1, sent.size());
        assertEquals(Arrays.asList(WORDS, WORDS), ShareScreen.told);
        assertTrue(again.sheet.isShowing());
        assertEquals(0, ShareScreen.closes);

        // The second share's list went with the screen made anew: OK closes the screen, and it is shared again.
        again.sheet.dismiss();
        idle();
        assertTrue(again.isFinishing());
        assertEquals(1, sent.size());
    }

    @Test
    public void a_send_goes_from_the_share_screen_made_last_or_from_the_app_with_none()
    {
        final ActivityController<ShareScreen> one = screens.build(ShareScreen.class).setup();
        final String mark = one.get().send();
        final ActivityController<ShareScreen> two = screens.build(ShareScreen.class).setup();
        // The first goes: the holder lets go of it, not of the one made after it.
        one.pause().stop().destroy();
        ShareToldApi.landed(mark, app, noted());
        assertSame(two.get(), sent.get(0));

        final String last = two.get().send();
        two.pause().stop().destroy();
        ShareToldApi.landed(last, app, noted());
        assertSame("no share screen stands", app, sent.get(1));
        assertNull("nothing follows it", following.get(1));
    }

    // ---- what a forward came to, with what follows it ----

    @Test
    public void the_share_screen_hands_its_send_and_its_sheet_to_share_told()
    {
        final String share = bare(read(JAVA + "ShareActivity.java"));
        assertInOrder(share, "privatefinalShareToldtold=newShareTold(this,newShareTold.Screen(){",
                      "publicvoidlist(){handleShare(getIntent());}",
                      "publicvoidtell(finalStringwords,finalRunnableclosed){"
                      + "AirForwardPicker.tellHeld(ShareActivity.this,words,closed);}",
                      "publicvoidclose(){finishUnlessNewerShare();}});");
        final String create = body(share, "protectedvoidonCreate(BundlesavedInstanceState)");
        assertTrue(create.endsWith("told.takeUp(savedInstanceState);}"));
        assertFalse("the list only for a share not sent", create.contains("handleShare("));
        assertTrue(body(share, "protectedvoidonSaveInstanceState(@NonNullfinalBundleoutState)").contains(
                "super.onSaveInstanceState(outState);told.save(outState);"));
        assertTrue(body(share, "protectedvoidonDestroy()").contains("told.gone();"));
        final String to = body(share, "privatevoidshareTo(");
        assertInOrder(to, "if(words){", "finalStringmark=told.reads();",
                      "runOnUiThread(()->ShareTold.landed(mark,app,(where,done)->AirForwardSend.sendReady("
                      + "where,ready,chats,comment,closed,done)));",
                      "},\"khandaq-share-words\");", "finalStringmark=told.reads();",
                      "ShareTold.landed(mark,app,ready.isEmpty()?null:(where,done)->AirForwardSend.sendReady("
                      + "where,ready,chats,comment,closed,done));",
                      "},\"khandaq-share-copy\");");
        assertFalse(to.contains("?app:ShareActivity.this"));
        assertEquals(2, count(to, "finishUnlessNewerShare();"));

        final String told = bare(read(JAVA + "ShareTold.java"));
        assertTrue(body(told, "privatevoidtoldThen(finalStringmark)").startsWith(
                "{if(screen.isChangingConfigurations()){return;}"));

        final String picker = bare(read(JAVA + "AirForwardPicker.java"));
        assertInOrder(body(picker, "staticStringtold(finalContextcontext,"), "returnnull;",
                      "returntellHeld(context,words,done)?words:null;");
        assertEquals(3, count(body(picker, "staticStringtold(finalContextcontext,"), "runNow(done);returnnull;"));
        assertInOrder(body(picker, "staticbooleantellHeld("), "finalRunnableonce=newAirMenuBlur.Once(done);",
                      "AirSheet.tell(context,context.getString(R.string.air_msg_forward),words,once)", "once.run();");
        final String sheet = bare(read(JAVA + "AirSheet.java"));
        assertInOrder(body(sheet, "staticbooleantell(finalContextcontext,finalCharSequencetitle,finalCharSequencewords,"
                                  + "@NullablefinalRunnableclosed)"),
                      "closesThen(sheet.dialog,closed);", "sheet.verb(");
        assertInOrder(body(sheet, "staticvoidclosesThen(finalDialogdialog,"), "newAirMenuBlur.Once(closed);",
                      "dialog.setOnDismissListener(d->once.run());");
    }

    @Test
    public void a_rotation_leaves_the_share_screen_as_it_is()
    {
        final String manifest = read("src/main/AndroidManifest.xml");
        final Matcher share = Pattern.compile("(?s)<activity[^>]*android:name=\"com\\.zoffcc\\.applications\\.trifa"
                                              + "\\.ShareActivity\"[^>]*>").matcher(manifest);
        assertTrue(share.find());
        final Matcher changes = Pattern.compile("android:configChanges=\"([^\"]*)\"").matcher(share.group());
        assertTrue(changes.find());
        final List<String> taken = Arrays.asList(changes.group(1).split("\\|"));
        assertTrue(taken.toString(), taken.contains("orientation") && taken.contains("screenSize"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }
}
