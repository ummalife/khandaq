package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, sections 8 and 11, commit 3): what a running Tox needs (section 1,
 * second table) is made from the application's context, with no activity ever made: the metrics, the handler of the
 * main thread and the context of the helpers, the folders for files with their dummy file, the audio manager, the
 * notification channels with their ids, and the folder of the save. Making them opens no database, makes no profile,
 * and starts no screen and no service. The main screen, the first screen and the QA receiver take them from ToxStart
 * where they made them before. One start at a time (commit 6): the main screen takes the start, three give it back,
 * and the rest read it from here; OneStartTest runs the starts themselves. A start by itself comes with the commit that
 * builds it. A plain Application, so that only these tests make channels; xhdpi, so that metrics taken differ from
 * none: without metrics dp2px gives back the size it got.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, qualifiers = "xhdpi")
public class ToxStartTest
{
    private static final String[] JAVA = {"src/main/java/com/zoffcc/applications/trifa/",
                                          "src/main/java/org/khandaq/messenger/"};
    /** The picture the dummy file copies (HelperGeneric.make_some_static_dummy_file), as this context gives it. */
    private static final int PLUS_SIGN = 0x7f08ff01;
    private static final byte[] PLUS_SIGN_BYTES = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    @Rule
    public final OwnFolders own = new OwnFolders();

    /** Every static of MainActivity as it was: they live on in the next test of this JVM. */
    private final Map<Field, Object> kept = new HashMap<>();
    private Application app;

    @Before
    public void setUp() throws IllegalAccessException
    {
        for (final Field f : MainActivity.class.getDeclaredFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()))
            {
                f.setAccessible(true);
                kept.put(f, f.get(null));
            }
        }
        // As in a process where no activity ever ran.
        MainActivity.resources = null;
        MainActivity.metrics = null;
        MainActivity.main_handler_s = null;
        MainActivity.context_s = null;
        MainActivity.main_activity_s = null;
        MainActivity.audio_manager_s = null;
        MainActivity.nmn3 = null;
        MainActivity.notification_channel_toxservice = null;
        MainActivity.channelId_toxservice = null;
        MainActivity.channelId_newmessage_vibrate = null;
        MainActivity.channelId_newmessage_silent = null;
        // The folders are those of the test (OwnFolders), never "": a cleanup with them empty deletes from the root of
        // the disk of the computer that runs the tests.
        MainActivity.SD_CARD_TMP_DUMMYFILE = null;
        app = ApplicationProvider.getApplicationContext();
    }

    @After
    public void tearDown() throws IllegalAccessException
    {
        for (final Map.Entry<Field, Object> was : kept.entrySet())
        {
            was.getKey().set(null, was.getValue());
        }
    }

    /**
     * The application's context with the app's strings and the picture of the dummy file, which Robolectric's resources
     * here do not have (the unit tests do not include the Android resources): a string is given as its id.
     */
    private Context context()
    {
        final Resources real = app.getResources();
        final String pkg = app.getPackageName();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return "string " + id;
            }

            @Override
            public int getIdentifier(final String name, final String type, final String in)
            {
                return "ic_plus_sign".equals(name) && "drawable".equals(type) && pkg.equals(in) ? PLUS_SIGN : 0;
            }

            @Override
            public InputStream openRawResource(final int id)
            {
                if (id != PLUS_SIGN)
                {
                    throw new NotFoundException("no resource " + id);
                }
                return new ByteArrayInputStream(PLUS_SIGN_BYTES);
            }
        };
        return new ContextWrapper(app)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    @Test
    public void what_a_running_tox_needs_is_made_from_the_application_s_context() throws IOException
    {
        final Context context = context();
        ToxStart.takeMetrics(context);
        ToxStart.takeContext(context);
        ToxStart.makeFoldersAudioAndChannels(context);
        ToxStart.takeSaveFolder(context);

        // Sizes made in code.
        assertSame(context.getResources(), MainActivity.resources);
        assertSame(context.getResources().getDisplayMetrics(), MainActivity.metrics);
        assertEquals("dp2px on xhdpi", 20f, HelperGeneric.dp2px(10), 0f);

        // The context of the helpers, and work posted to the main thread.
        assertSame(context, MainActivity.context_s);
        assertNotNull(MainActivity.main_handler_s);
        assertSame(Looper.getMainLooper(), MainActivity.main_handler_s.getLooper());

        // The folders for files sent and received, and the dummy file in the static one.
        final String external = app.getExternalFilesDir(null).getAbsolutePath();
        assertEquals(external + "/tmpdir/", MainActivity.SD_CARD_TMP_DIR);
        assertEquals(external + "/_staticdir/", MainActivity.SD_CARD_STATIC_DIR);
        assertEquals(external + "/vfs_export/", MainActivity.SD_CARD_FILES_EXPORT_DIR);
        assertEquals(external + "/debug/", MainActivity.SD_CARD_FILES_DEBUG_DIR);
        assertEquals(external + "/outgoing/", MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR);
        assertNotNull("no dummy file", MainActivity.SD_CARD_TMP_DUMMYFILE);
        final File dummy = new File(MainActivity.SD_CARD_TMP_DUMMYFILE);
        assertEquals(new File(external, "_staticdir/__dummy__dummy_.jpg").getAbsolutePath(), dummy.getAbsolutePath());
        assertArrayEquals(PLUS_SIGN_BYTES, Files.readAllBytes(dummy.toPath()));

        // The audio of a call.
        assertNotNull(MainActivity.audio_manager_s);
        assertSame(app.getSystemService(Context.AUDIO_SERVICE), MainActivity.audio_manager_s);

        // The channels with their ids: the background one as HelperToxNotification makes it first (a channel made
        // again keeps all but its name and description), with its description; the message ones are there.
        final NotificationManager nm = app.getSystemService(NotificationManager.class);
        assertSame(nm, MainActivity.nmn3);
        assertEquals(HelperToxNotification.CHANNEL_ID_TOX_SERVICE, MainActivity.channelId_toxservice);
        final NotificationChannel background = nm.getNotificationChannel(HelperToxNotification.CHANNEL_ID_TOX_SERVICE);
        assertNotNull("no background channel", background);
        assertFalse("a badge", background.canShowBadge());
        assertEquals(NotificationManager.IMPORTANCE_MIN, background.getImportance());
        assertEquals("string " + R.string.notification_channel_toxservice, background.getName().toString());
        assertEquals("string " + R.string.notification_channel_toxservice_desc, background.getDescription());
        assertNull(background.getSound());
        assertFalse(background.shouldVibrate());
        for (final String id : new String[]{MainActivity.channelId_newmessage_vibrate,
                MainActivity.channelId_newmessage_silent, HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND, HelperMsgNotification.CHANNEL_ID_REQUESTS})
        {
            assertNotNull("no id", id);
            assertNotNull("no channel " + id, nm.getNotificationChannel(id));
        }

        // The folder of the save: that of the main space here.
        assertEquals(app.getFilesDir().getAbsolutePath(), MainActivity.app_files_directory);

        // Nothing of a profile, no screen, no service.
        assertNull(MainActivity.main_activity_s);
        assertEquals("a database", 0, app.databaseList().length);
        final String[] save = new File(MainActivity.app_files_directory).list();
        assertTrue("files in the folder of the save", save == null || save.length == 0);
        assertNull("a screen", shadowOf(app).getNextStartedActivity());
        assertNull("a service", shadowOf(app).getNextStartedService());
    }

    @Test
    public void a_receiver_gives_the_application_s_context_only_when_no_screen_gave_one()
    {
        final Context receiver = new ContextWrapper(app);
        ToxStart.takeApplicationContextIfNone(receiver);
        assertSame(app, MainActivity.context_s);
        assertNull("a handler", MainActivity.main_handler_s);

        final Context screen = new ContextWrapper(app);
        MainActivity.context_s = screen;
        ToxStart.takeApplicationContextIfNone(receiver);
        assertSame("the screen's went", screen, MainActivity.context_s);
    }

    @Test
    public void the_screens_and_the_receiver_take_them_from_tox_start_where_they_made_them()
    {
        final String main = read(JAVA[0] + "MainActivity.java");
        final String create = bare(body(main, "protected void onCreate(Bundle savedInstanceState)"));
        assertInOrder(create, "}ToxStart.takeMetrics(this);global_showing_messageview=false;", "dp2px(");
        assertTrue("a size before the metrics",
                   create.indexOf("ToxStart.takeMetrics(this);") < create.indexOf("dp2px("));
        assertInOrder(create, "PREF__DB_secrect_key=handedOver!=null",
                      "ToxStart.takeContext(this.getBaseContext());main_handler=main_handler_s;main_activity_s=this;",
                      "TRIFAGlobals.CONFERENCE_CHAT_BG_CORNER_RADIUS_IN_PX=(int)HelperGeneric.dp2px(10);",
                      "if(ProfileStore.mustOpen(handedOver,ToxStart.started(),orma!=null))");
        final String go = bare(body(main, "private void onCreateContinue(final Bundle savedInstanceState)"));
        assertInOrder(go, "normal_container.setVisibility(View.VISIBLE);ToxStart.makeFoldersAudioAndChannels(this);",
                      "na_set_audio_play_volume_percent(100);", "AppSettings.load(this,settings);");
        assertInOrder(go, "HelperGeneric.cleanup_temp_dirs();}ToxStart.takeSaveFolder(this);", "startTox(i);");
        assertInOrder(bare(body(main, "void startTox(final Intent i)")), "startService(i);",
                      "tox_thread_start(this,this);");
        assertEquals(1, count(go, "ToxStart.makeFoldersAudioAndChannels(this);"));
        assertEquals(1, count(go, "ToxStart.takeSaveFolder(this);"));

        final String first = bare(body(read(JAVA[0] + "StartMainActivityWrapper.java"),
                                       "protected void onCreate(Bundle savedInstanceState)"));
        assertInOrder(first, "finish();return;}ToxStart.takeMetrics(this);", "try{");

        final String qa = bare(body(read(JAVA[0] + "QaGroupBroadcastReceiver.java"),
                                    "private static void ensure_app_context(@NonNull final Context context)"));
        assertTrue(qa.startsWith("{ToxStart.takeApplicationContextIfNone(context);try{finalIntentsvc="));

        // None of them makes one itself any more.
        for (final String name : new String[]{"context_s", "main_handler_s", "audio_manager_s", "resources", "metrics",
                "nmn3", "SD_CARD_TMP_DIR", "SD_CARD_STATIC_DIR", "SD_CARD_FILES_EXPORT_DIR", "SD_CARD_FILES_DEBUG_DIR",
                "SD_CARD_FILES_OUTGOING_WRAPPER_DIR", "SD_CARD_TMP_DUMMYFILE", "app_files_directory",
                "channelId_toxservice", "notification_channel_toxservice"})
        {
            for (final String file : new String[]{"MainActivity.java", "StartMainActivityWrapper.java",
                    "QaGroupBroadcastReceiver.java"})
            {
                assertEquals(file + " sets " + name, 0, assignments(bare(read(JAVA[0] + file)), name));
            }
        }
    }

    @Test
    public void only_tox_start_sets_the_context_the_handler_the_audio_and_the_metrics()
    {
        final List<String> setters = new ArrayList<>();
        for (final File f : sources())
        {
            final String code = bare(read(f.getPath()));
            final boolean own = f.getName().equals("ToxStart.java") || f.getName().equals("MainActivity.java");
            for (final String name : new String[]{"context_s", "main_handler_s", "audio_manager_s", "resources",
                    "metrics"})
            {
                // Elsewhere resources and metrics are names of local variables as well: there only MainActivity's.
                final boolean common = name.equals("resources") || name.equals("metrics");
                final int found = assignments(code, common && !own ? "MainActivity." + name : name);
                if (found > 0)
                {
                    setters.add(f.getName() + " " + name + " " + found);
                }
            }
        }
        assertEquals("[ToxStart.java context_s 2, ToxStart.java main_handler_s 2, ToxStart.java audio_manager_s 1, "
                     + "ToxStart.java resources 1, ToxStart.java metrics 1]", setters.toString());
    }

    /**
     * Commit 6, one start at a time (section 6): the main screen takes the one start of Tox and starts the service and
     * the thread of the start under it; the flag the service set is gone, so a service the system made counts for
     * nothing; Log out and an import give the start back once Tox is down, a crash before the process ends; and the
     * rest read it here: the open of the main screen, the 15-minute worker, the QA receiver, the start gate and the
     * restart after an import.
     */
    @Test
    public void the_main_screen_takes_the_one_start_and_three_give_it_back()
    {
        final String go = bare(body(read(JAVA[0] + "MainActivity.java"),
                                    "private void onCreateContinue(final Bundle savedInstanceState)"));
        assertTrue(go.contains("if(!ToxStart.started()){HelperGeneric.logI(TAG,"
                               + "\"M:STARTUP:cleanup_temp_dirs(background)\");HelperGeneric.cleanup_temp_dirs();}"));
        assertEquals(1, count(go, "startTox(i);"));
        // Commit 8: the screen asks ToxStart, which also knows a start by itself under way (OneStartTest,
        // StartByItselfTest).
        assertEquals("{if(ToxStart.screenStarts(this)){HelperGeneric.logI(TAG,\"M:STARTUP:startToxService\");"
                     + "HelperGeneric.logI(TAG,\"set_all_conferences_inactive:005\");"
                     + "HelperConference.set_all_conferences_inactive();startService(i);"
                     + "HelperGeneric.logI(TAG,\"M:STARTUP:startToxThread\");tox_thread_start(this,this);}}",
                     bare(body(read(JAVA[0] + "MainActivity.java"), "void startTox(final Intent i)")));
        assertEquals("{MainActivity.java=1}", callers("ToxStart.screenStarts("));
        assertEquals("{}", callers("ToxStart.claim()"));
        final String toxStart = bare(read(JAVA[0] + "ToxStart.java"));
        assertEquals("the screen and the start by itself", 2, count(toxStart, "STARTED.compareAndSet(false,true)"));
        assertTrue(bare(body(read(JAVA[0] + "ToxStart.java"), "static void alone(")).contains(
                "if(!claim()){HelperGeneric.logI(TAG,\"alone:thestartistaken\");return;}"));
        // In one step: with a read and a write apart, two starts that come at once may both take it, and the eight of
        // OneStartTest at once do not show a gap that narrow.
        assertEquals("{returnSTARTED.compareAndSet(false,true);}",
                     bare(body(read(JAVA[0] + "ToxStart.java"), "static boolean claim()")));
        assertEquals("{}", callers("TOX_SERVICE_STARTED"));
        assertEquals("{HelperGeneric.java=1, MainApplication.java=1, ProfileContentFragment.java=1}",
                     callers("ToxStart.stopped()"));
        assertEquals("{HelperGeneric.java=2, MainActivity.java=2, NetworkKeepAliveWorker.java=1, "
                     + "QaGroupBroadcastReceiver.java=2, StartGate.java=1}", callers("ToxStart.started()"));

        assertInOrder(bare(body(read(JAVA[0] + "ProfileContentFragment.java"), "private void performLogout()")),
                      "while(is_tox_started&&guard<200)", "ToxStart.stopped();if(act!=null)");
        final String helpers = bare(read(JAVA[0] + "HelperGeneric.java"));
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): the one-time permission of the new identity goes in before the rename,
        // with the marks of the import (ImportSwap.swapIn).
        assertInOrder(helpers, "finalbooleanrestart_in_process=copied&&tox_is_down;if(restart_in_process){",
                      "ToxStart.stopped();}",
                      "while((restart_guard<100)&&(!ToxStart.started()))", "if(!ToxStart.started()){Log.i(TAG,");
        assertInOrder(bare(read(JAVA[0] + "MainApplication.java")), "TrifaToxService.trifa_service_thread=null;",
                      "ToxStart.stopped();finalThread.UncaughtExceptionHandlersystem=systemHandler;");
        assertTrue(bare(read(JAVA[0] + "NetworkKeepAliveWorker.java")).contains(
                "if(!ToxStart.started()){NetworkDiagnosticsLog.log(\"background_wake\",\"toxservicenotstarted,skip\");"
                + "returnResult.success();}"));
        assertTrue(bare(read(JAVA[0] + "StartGate.java")).contains(
                "facts.running=((why!=ToxStart.Why.UNDER_LOCK)&&AppLockHelper.screenOpen())||ToxStart.started();"));
        final String qa = bare(read(JAVA[0] + "QaGroupBroadcastReceiver.java"));
        assertTrue(qa.contains("if(!ToxStart.started()&&!in_front.getAsBoolean()){"));
        assertInOrder(qa, "context.startService(svc);", "if(!ToxStart.started()){try{finalIntentlaunch=");
    }

    /**
     * Commit 8 (section 6): the start by itself makes what a running Tox needs as the main screen does, step by step
     * and in its order, from the application's context; the main screen's own steps for what it draws are not among
     * them.
     */
    @Test
    public void the_start_by_itself_takes_the_steps_of_the_main_screen_in_their_order()
    {
        final String main = read(JAVA[0] + "MainActivity.java");
        final String screen = bare(body(main, "private void onCreateContinue(final Bundle savedInstanceState)"));
        final String alone = bare(body(read(JAVA[0] + "ToxStart.java"), "private static void start("));
        final String[] steps = {"FavoritesChatHelper.ensureInitialized(", "apply_notification_token_waiting_for_db();",
                "ToxStart.makeFoldersAudioAndChannels(", "na_set_audio_play_volume_percent(100);", "AppSettings.load(",
                "SocksProxy.load(settings);", "OrbotHelper.requestStartTor(", "PushRoutes.started();",
                "own_push_token_load();", "HelperGeneric.cleanup_temp_dirs();", "takeSaveFolder(",
                "set_all_conferences_inactive();", "tox_thread_start("};
        assertInOrder(screen, steps[0], steps[1], steps[2], steps[3], steps[4], steps[5], steps[6], steps[7],
                      steps[8], steps[9], steps[10]);
        assertInOrder(bare(body(main, "void startTox(final Intent i)")), steps[11], steps[12]);
        final String[] own = new String[steps.length];
        for (int i = 0; i < steps.length; i++)
        {
            own[i] = steps[i].replace("ToxStart.", "");
        }
        assertInOrder(alone, own);
        assertTrue(alone.contains("MainActivity.tox_thread_start(app,natives(),false);"));
        assertTrue("the version, as getVersionInfo", alone.contains(
                "MainActivity.versionName=info.versionName;MainActivity.versionCode=info.versionCode;"));
        // What only a screen does is not done: no window, no view, no activity, and main_activity_s stays as it was.
        final String toxStart = bare(read(JAVA[0] + "ToxStart.java"));
        for (final String screenOnly : new String[]{"setContentView(", "findViewById(", "startActivity(", "getWindow(",
                "main_activity_s="})
        {
            assertFalse(screenOnly, toxStart.contains(screenOnly));
        }
    }

    /**
     * Commit 8 (Q8, Q16 B): the instance of MainActivity the start by itself calls init and the registrar of packets on
     * is made once by ToxStart and given to the start of Tox alone: never main_activity_s, never a context, never
     * started. In MainActivity it reaches those two native methods and nothing else. Their C code takes only the class
     * from it, and nothing else of the C reads the instance, so a callback of the core never gets it: each comes on the
     * class, with the application's context (NeverShownScreenTest sends each kind of callback on each version).
     */
    @Test
    public void the_instance_of_the_natives_reaches_only_the_two_native_methods()
    {
        final String toxStart = bare(read(JAVA[0] + "ToxStart.java"));
        assertEquals("{if(natives==null){natives=newMainActivity();}returnnatives;}",
                     bare(body(read(JAVA[0] + "ToxStart.java"), "static MainActivity natives()")));
        // The field, the method with its body, and the start of Tox it is given to.
        assertEquals(6, count(toxStart, "natives"));
        assertEquals(1, count(toxStart, "MainActivity.tox_thread_start(app,natives(),false);"));
        assertEquals("{ToxStart.java=1}", callers("newMainActivity()"));

        String main = bare(read(JAVA[0] + "MainActivity.java"));
        for (final String use : new String[]{"finalMainActivitynatives", "tox_thread_start(context,natives,true);",
                "natives,byPerson);", "natives.init(", "register_khandaq_lossless_pktids(natives);",
                "natives.tox_callback_friend_lossless_packet_per_pktid("})
        {
            assertTrue(use, main.contains(use));
            main = main.replace(use, "");
        }
        assertFalse("natives used otherwise", main.contains("natives"));

        // The C code: init takes the class of the instance, the registrar takes nothing of it, and no other line of
        // the C reads an instance it is called on; every callback is a static method of the class.
        String jni = bare(read("../../jni-c-toxcore/jni-c-toxcore.c"));
        assertEquals(1, count(bare(body(read("../../jni-c-toxcore/jni-c-toxcore.c"),
                                        "void Java_com_zoffcc_applications_trifa_MainActivity_init__real(")),
                              "(*env)->GetObjectClass(env,thiz)"));
        assertFalse(bare(body(read("../../jni-c-toxcore/jni-c-toxcore.c"),
                              "Java_com_zoffcc_applications_trifa_MainActivity_tox_1callback_1friend_1lossless_1packet_"
                              + "1per_1pktid(")).contains("thiz"));
        jni = jni.replaceAll("jobjectthiz", "").replaceAll("(?:__real|_XX_real)\\(env,thiz", "")
                 .replace("(*env)->GetObjectClass(env,thiz)", "");
        assertFalse("the C reads the instance", jni.contains("thiz"));
        assertTrue(count(jni, "(*jnienv2)->CallStaticVoidMethod(jnienv2,MainActivity,") > 50);
    }

    /** The files of the app's code that call {@code call}, with how often, in their code without comments. */
    private static String callers(final String call)
    {
        final Map<String, Integer> found = new TreeMap<>();
        for (final File f : sources())
        {
            final int n = count(bare(read(f.getPath())), call);
            if (n > 0)
            {
                found.put(f.getName(), n);
            }
        }
        return found.toString();
    }

    /**
     * The statements of {@code code} (without white space) that set {@code name}, with MainActivity before it or not; a
     * declaration is not one.
     */
    private static int assignments(final String code, final String name)
    {
        final String target = name.startsWith("MainActivity.") ? Pattern.quote(name)
                                                                : "(?:MainActivity\\.)?" + Pattern.quote(name);
        final Matcher m = Pattern.compile("[;{}]" + target + "=(?!=)").matcher(code);
        int n = 0;
        while (m.find())
        {
            n++;
        }
        return n;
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

    private static void assertInOrder(final String text, final String... parts)
    {
        int at = 0;
        for (final String part : parts)
        {
            final int found = text.indexOf(part, at);
            assertTrue(part + " not found in order", found >= 0);
            at = found + part.length();
        }
    }

    private static List<File> sources()
    {
        final List<File> out = new ArrayList<>();
        for (final String dir : JAVA)
        {
            File found = null;
            for (final String root : new String[]{"", "app/"})
            {
                if (new File(root + dir).isDirectory())
                {
                    found = new File(root + dir);
                }
            }
            assertNotNull(dir, found);
            final File[] files = found.listFiles((d, name) -> name.endsWith(".java"));
            assertNotNull(files);
            for (final File f : files)
            {
                out.add(f);
            }
        }
        return out;
    }
}
