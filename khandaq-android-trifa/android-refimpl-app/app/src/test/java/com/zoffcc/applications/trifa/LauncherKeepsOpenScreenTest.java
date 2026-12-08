package com.zoffcc.applications.trifa;

import android.content.Intent;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #100): a tap on the app icon while the app runs brings back the screen the user left. The launcher
 * activity finishes as soon as it has started the next screen, so a running task never holds it, and it is
 * singleTask: the icon made a new one on top of the task, which started MainActivity, singleTask too, and that closed
 * every screen above it, the open chat among them. Every other start of the launcher activity goes the whole way: a
 * new task, a process that died with its task still listed, a notification, a link, a restart.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LauncherKeepsOpenScreenTest
{
    /** What a home screen sends for the app icon. */
    private static Intent icon()
    {
        final Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return intent;
    }

    @Test
    public void the_icon_while_the_app_runs_only_brings_back_the_task()
    {
        assertTrue(StartMainActivityWrapper.resumesRunningTask(false, true, icon()));
    }

    @Test
    public void the_icon_starts_the_app_in_a_new_task_and_after_its_process_died()
    {
        // The first start, and a start after the task was swiped away while the service kept the process.
        assertFalse(StartMainActivityWrapper.resumesRunningTask(true, false, icon()));
        assertFalse(StartMainActivityWrapper.resumesRunningTask(true, true, icon()));
        // The process died and the task still lists its screens: nothing behind them runs.
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, false, icon()));
    }

    @Test
    public void a_notification_a_link_or_a_restart_goes_the_whole_way()
    {
        // A message notification, as HelperMsgNotification builds it.
        final Intent message = new Intent();
        message.setAction("com.zoffcc.applications.trifa.12345");
        message.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        message.putExtra("CLEAR_NEW_MESSAGE_NOTIFICATION", "1");
        message.putExtra(HelperMsgNotification.EXTRA_OPEN_CHAT_KEY, "0123456789ABCDEF");
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, message));

        // A restart, as MainActivity and CheckPasswordActivity build it.
        final Intent restart = new Intent();
        restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, restart));

        // A launcher intent that carries a chat to open, a notification to clear, or a link.
        final Intent chat = icon();
        chat.putExtra(HelperMsgNotification.EXTRA_OPEN_CHAT_KEY, "0123456789ABCDEF");
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, chat));
        final Intent clear = icon();
        clear.putExtra("CLEAR_NEW_MESSAGE_NOTIFICATION", "1");
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, clear));
        final Intent link = icon();
        link.setData(Uri.parse("https://khandaq.org/u/example"));
        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, link));

        assertFalse(StartMainActivityWrapper.resumesRunningTask(false, true, null));
    }

    @Test
    public void the_launcher_activity_asks_before_it_does_anything_else() throws Exception
    {
        final String create = bare(body(AntispamOnRequestTest.code(source("StartMainActivityWrapper.java")),
                                        "protected void onCreate(Bundle savedInstanceState)"));
        final String check = "if(resumesRunningTask(isTaskRoot(),MainActivity.main_activity_s!=null,getIntent()))"
                             + "{Log.i(TAG,\"onCreate:theappiconwhiletheappruns,backtothescreentheuserleft\");"
                             + "finish();return;}";
        // KHANDAQ (task 16, stage 2): only the system's mode is pinned before it, which does nothing by itself.
        // KHANDAQ (task 18): and the window's theme while the lock is on, which only changes how it looks.
        assertTrue(create.startsWith("ProfileAppearance.beforeProfile(this);"
                                     + "LaunchTheme.startWindow(this,AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this));"
                                     + "super.onCreate(savedInstanceState);Log.i(TAG,\"onCreate\");" + check));
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace", open >= 0);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }
}
