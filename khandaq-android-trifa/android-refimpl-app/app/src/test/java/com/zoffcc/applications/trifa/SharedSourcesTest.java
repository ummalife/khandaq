package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md section 7.1; found by hand, 24.12.2026): a file shared from another
 * app to one person or group did not go. Its copy for sending opened it after the share screen had closed, when the
 * right to read it, which the screen held, had ended; the provider refused it, the copy then looked for a file of
 * that name, and only that file's absence was written in the log. Its row came and went. The share screen now opens
 * its files first (SharedSources), and the copy reads what was opened.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SharedSourcesTest
{
    private static final String GALLERY = "org.example.gallery";
    private static final String NOT_SENT = "The file was not sent. Try again";
    private static final long WAIT_MS = 10_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Context app;
    private Context contextBefore;
    private Handler handlerBefore;
    private MessageListActivity chatBefore;
    private GroupMessageListActivity groupBefore;

    /**
     * A gallery's provider: it reads its photos to the app while the share's right to read them lasts, and refuses
     * them once it has ended, in the words of the media provider of Android. A photo can be refused alone (shared
     * without the right), and its opening can hang, as a cloud's does while it fetches the file.
     */
    public static final class Gallery extends ContentProvider
    {
        static File dir;
        /** The share's right to read has ended. */
        static volatile boolean revoked;
        /** The photos shared without the right to read them. */
        static final Set<String> refused = ConcurrentHashMap.newKeySet();
        /** The photos whose opening hangs until the test lets it go, or until it is cancelled. */
        static final Set<String> slow = ConcurrentHashMap.newKeySet();
        static volatile CountDownLatch letGo = new CountDownLatch(1);
        /** Whether a hanging opening stops when it is cancelled: a provider may not hear it. */
        static volatile boolean hearsCancel;
        /** The file given last for each photo. */
        static final Map<String, ParcelFileDescriptor> given = new ConcurrentHashMap<>();
        static final AtomicInteger openings = new AtomicInteger();
        static final AtomicInteger hangsEnded = new AtomicInteger();
        /** The questions asked of it (query), a document's name among them, answered or refused. */
        static final AtomicInteger queries = new AtomicInteger();

        static void reset(final File photos)
        {
            dir = photos;
            revoked = false;
            refused.clear();
            slow.clear();
            letGo = new CountDownLatch(1);
            hearsCancel = true;
            given.clear();
            openings.set(0);
            hangsEnded.set(0);
            queries.set(0);
        }

        @Override
        public boolean onCreate()
        {
            return true;
        }

        @Override
        public AssetFileDescriptor openTypedAssetFile(final Uri uri, final String mimeTypeFilter, final Bundle opts,
                                                      final CancellationSignal signal) throws FileNotFoundException
        {
            // As a provider of documents does: its opening hears a cancel.
            return new AssetFileDescriptor(openFile(uri, "r", signal), 0, AssetFileDescriptor.UNKNOWN_LENGTH);
        }

        @Override
        public ParcelFileDescriptor openFile(final Uri uri, final String mode) throws FileNotFoundException
        {
            return openFile(uri, mode, null);
        }

        @Override
        public ParcelFileDescriptor openFile(final Uri uri, final String mode, final CancellationSignal signal)
                throws FileNotFoundException
        {
            refuseWithoutTheRight(uri);
            openings.incrementAndGet();
            final String photo = uri.getLastPathSegment();
            if (slow.contains(photo))
            {
                try
                {
                    hang(signal);
                }
                finally
                {
                    hangsEnded.incrementAndGet();
                }
            }
            final ParcelFileDescriptor file = ParcelFileDescriptor.open(new File(dir, photo),
                                                                        ParcelFileDescriptor.MODE_READ_ONLY);
            given.put(photo, file);
            return file;
        }

        private static void hang(final CancellationSignal signal)
        {
            final CountDownLatch cancelled = new CountDownLatch(1);
            if ((signal != null) && hearsCancel)
            {
                signal.setOnCancelListener(cancelled::countDown);
            }
            final long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2 * WAIT_MS);
            while (System.nanoTime() < end)
            {
                if (cancelled.getCount() == 0)
                {
                    throw new OperationCanceledException();
                }
                try
                {
                    if (letGo.await(10L, TimeUnit.MILLISECONDS))
                    {
                        return;
                    }
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        private static void refuseWithoutTheRight(final Uri uri)
        {
            if (revoked || refused.contains(uri.getLastPathSegment()))
            {
                throw new SecurityException("this app has no access to " + uri);
            }
        }

        @Override
        public Cursor query(final Uri uri, final String[] projection, final String selection,
                            final String[] selectionArgs, final String sortOrder)
        {
            queries.incrementAndGet();
            refuseWithoutTheRight(uri);
            final String[] columns = (projection != null) ? projection
                                     : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            final MatrixCursor cursor = new MatrixCursor(columns);
            final Object[] row = new Object[columns.length];
            final File file = new File(dir, uri.getLastPathSegment());
            for (int index = 0; index < columns.length; index++)
            {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[index]))
                {
                    row[index] = nameOf(uri.getLastPathSegment());
                }
                else if (OpenableColumns.SIZE.equals(columns[index]))
                {
                    row[index] = file.length();
                }
            }
            cursor.addRow(row);
            return cursor;
        }

        @Override
        public String getType(final Uri uri)
        {
            return "image/png";
        }

        @Override
        public Uri insert(final Uri uri, final ContentValues values)
        {
            return null;
        }

        @Override
        public int delete(final Uri uri, final String selection, final String[] selectionArgs)
        {
            return 0;
        }

        @Override
        public int update(final Uri uri, final ContentValues values, final String selection,
                          final String[] selectionArgs)
        {
            return 0;
        }
    }

    @Before
    public void aGalleryAndNoChatOnScreen() throws IOException
    {
        app = ApplicationProvider.getApplicationContext();
        Gallery.reset(folder.newFolder("gallery"));
        Robolectric.setupContentProvider(Gallery.class, GALLERY);
        contextBefore = MainActivity.context_s;
        handlerBefore = MainActivity.main_handler_s;
        chatBefore = MainActivity.message_list_activity;
        groupBefore = MainActivity.group_message_list_activity;
        // With no conversation on screen the words come as a toast, which the test can read.
        MainActivity.context_s = app;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        MainActivity.message_list_activity = null;
        MainActivity.group_message_list_activity = null;
        ShadowToast.reset();
        SharedSourcesApi.closeAllIfThere();
    }

    @After
    public void putBack()
    {
        Gallery.letGo.countDown();
        SharedSourcesApi.closeAllIfThere();
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.message_list_activity = chatBefore;
        MainActivity.group_message_list_activity = groupBefore;
    }

    @Test
    public void a_file_held_for_a_share_is_read_whole_by_its_copy_after_the_right_to_read_it_ended()
            throws IOException
    {
        final Uri photo = photo("1", 300_000);

        final Object held = hold(photo);
        assertEquals(Collections.singletonList(photo), SharedSourcesApi.uris(held));
        assertEquals(0, SharedSourcesApi.failed(held));

        Gallery.revoked = true;
        assertArrayEquals(bytes("1"), copied(photo));
    }

    @Test
    public void a_copy_whose_right_to_read_ended_says_the_providers_words_not_that_a_file_of_its_name_is_missing()
    {
        final Uri photo = photo("2", 1_000);
        Gallery.revoked = true;

        assertRefused(photo);
    }

    @Test
    public void a_file_held_is_taken_once_and_then_read_from_its_provider_again() throws IOException
    {
        final Uri photo = photo("3", 2_000);
        hold(photo);

        assertArrayEquals(bytes("3"), copied(photo));
        assertEquals(0, SharedSourcesApi.heldCount());
        Gallery.revoked = true;
        assertRefused(photo);
    }

    @Test
    public void a_file_held_keeps_the_name_and_the_size_its_provider_gave_while_it_could_be_read()
    {
        final Uri photo = photo("4", 5_000);
        hold(photo);
        Gallery.revoked = true;

        // Without them it went as "4", the gallery's number of the photo, and of a size not known.
        assertEquals(nameOf("4"), HelperFiletransfer.resolve_attachment_display_name(app, photo, null));
        assertEquals(5_000L, HelperFiletransfer.resolve_uri_file_size(app, photo));
    }

    @Test
    public void the_files_held_are_named_as_their_provider_named_them_then_and_it_is_not_asked_again()
    {
        final List<Uri> photos = photos("n", 2);
        hold(photos);
        Gallery.revoked = true;
        Gallery.queries.set(0);

        // The names of an album, as the paths that send a file give them. They asked the provider first, which
        // refuses once the share's right to read has ended, and its refusal went to the log for each file; the name
        // kept was taken only after that.
        final MediaAlbum.Plan album = MediaAlbumSend.planFor(app, photos, null, true);

        assertNotNull(album);
        assertEquals(Arrays.asList(nameOf("n0"), nameOf("n1")), album.names);
        assertEquals("its provider was asked", 0, Gallery.queries.get());
    }

    @Test
    public void the_files_not_held_are_named_by_their_provider()
    {
        final List<Uri> photos = photos("o", 2);

        final MediaAlbum.Plan album = MediaAlbumSend.planFor(app, photos, null, true);

        assertNotNull(album);
        assertEquals(Arrays.asList(nameOf("o0"), nameOf("o1")), album.names);
        assertTrue("its provider was not asked", Gallery.queries.get() > 0);
    }

    @Test
    public void a_file_no_copy_takes_is_closed_after_its_time()
    {
        final Uri photo = photo("5", 1_000);
        hold(photo);

        ShadowSystemClock.advanceBy(Duration.ofMillis(SharedSourcesApi.keepMs() - 1_000L));
        assertEquals(1, SharedSourcesApi.heldCount());
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000L));
        assertEquals(0, SharedSourcesApi.heldCount());
        assertClosed("5");
        Gallery.revoked = true;
        assertRefused(photo);
    }

    @Test
    public void the_files_of_a_share_whose_copies_go_on_stay_held_while_they_go_on() throws IOException
    {
        final Uri first = photo("k1", 1_000);
        final Uri second = photo("k2", 1_000);
        hold(Arrays.asList(first, second));
        Gallery.revoked = true;
        final long keep = SharedSourcesApi.keepMs();

        // The copies of a share go one after another: a slow provider can take minutes for each.
        ShadowSystemClock.advanceBy(Duration.ofMillis(keep - 1_000L));
        assertArrayEquals(bytes("k1"), copied(first));
        ShadowSystemClock.advanceBy(Duration.ofMillis(keep - 1_000L));
        assertEquals(1, SharedSourcesApi.heldCount());
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000L));
        assertEquals(0, SharedSourcesApi.heldCount());
        assertClosed("k2");
    }

    @Test
    public void no_more_files_are_held_than_the_limit_and_a_new_one_closes_the_first_one_held() throws IOException
    {
        final int max = SharedSourcesApi.maxHeld();
        final List<Uri> share = photos("a", max);
        assertEquals(share, SharedSourcesApi.uris(hold(share)));
        assertEquals(max, SharedSourcesApi.heldCount());

        // The next share: its file is held, the first file of the first share is closed for it.
        final Uri next = photo("next", 1_000);
        assertEquals(Collections.singletonList(next), SharedSourcesApi.uris(hold(Collections.singletonList(next))));
        assertEquals(max, SharedSourcesApi.heldCount());
        assertClosed("a0");

        Gallery.revoked = true;
        assertRefused(share.get(0));
        assertArrayEquals(bytes("a1"), copied(share.get(1)));
        assertArrayEquals(bytes("next"), copied(next));
    }

    @Test
    public void a_share_of_more_files_than_the_limit_opens_no_more_than_the_limit()
    {
        final int max = SharedSourcesApi.maxHeld();
        final List<Uri> share = photos("b", max + 1);

        final Object held = hold(share);

        assertEquals(share.subList(0, max), SharedSourcesApi.uris(held));
        assertEquals(1, SharedSourcesApi.failed(held));
        assertEquals(max, Gallery.openings.get());
        assertEquals(max, SharedSourcesApi.heldCount());
    }

    @Test
    public void a_file_that_does_not_open_in_time_does_not_go_and_is_closed_when_it_comes() throws IOException
    {
        final Uri first = photo("c1", 1_000);
        final Uri hanging = photo("c2", 1_000);
        final Uri last = photo("c3", 1_000);
        Gallery.slow.add("c2");
        // A provider that does not hear the cancel, and gives the file after all.
        Gallery.hearsCancel = false;

        final long start = System.nanoTime();
        final Object held = SharedSourcesApi.hold(app, Arrays.asList(first, hanging, last), 300L,
                                                  SharedSourcesApi.preparation());
        final long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue("it waited " + tookMs + " ms", tookMs < 5_000L);
        assertEquals(Arrays.asList(first, last), SharedSourcesApi.uris(held));
        assertEquals(1, SharedSourcesApi.failed(held));
        assertEquals(2, SharedSourcesApi.heldCount());

        Gallery.letGo.countDown();
        waitUntil("the late file is given", () -> Gallery.given.containsKey("c2"));
        waitUntil("the late file is closed", () -> closed("c2"));
        assertEquals(2, SharedSourcesApi.heldCount());
        Gallery.revoked = true;
        assertRefused(hanging);
        assertArrayEquals(bytes("c3"), copied(last));
    }

    @Test
    public void a_cancelled_share_holds_nothing_closes_what_opened_and_stops_what_still_opens() throws Exception
    {
        final Uri first = photo("d1", 1_000);
        final Uri hanging = photo("d2", 1_000);
        Gallery.slow.add("d2");
        final Object preparation = SharedSourcesApi.preparation();
        final AtomicReference<Object> held = new AtomicReference<>();
        final Thread opening = new Thread(() -> held.set(
                SharedSourcesApi.hold(app, Arrays.asList(first, hanging), WAIT_MS, preparation)));
        opening.start();
        waitUntil("both are being opened", () -> Gallery.given.containsKey("d1") && (Gallery.openings.get() == 2));

        SharedSourcesApi.cancel(preparation);
        opening.join(WAIT_MS);

        assertFalse(opening.isAlive());
        assertNotNull(held.get());
        assertTrue(SharedSourcesApi.uris(held.get()).isEmpty());
        assertEquals(0, SharedSourcesApi.heldCount());
        // Closed by the share, or as it came when the share was cancelled before it was handed over.
        waitUntil("the file opened is closed", () -> closed("d1"));
        // The provider heard the cancel: the opening of the second one stopped, and no file of it was given.
        waitUntil("the hanging opening ended", () -> Gallery.hangsEnded.get() == 1);
        assertFalse(Gallery.given.containsKey("d2"));
    }

    @Test
    public void the_files_opened_go_in_their_order_and_one_that_could_not_be_opened_is_said_once()
    {
        final Uri first = photo("e1", 1_000);
        final Uri refused = photo("e2", 1_000);
        final Uri other = photo("e3", 1_000);
        final Uri last = photo("e4", 1_000);
        Gallery.refused.add("e2");
        Gallery.refused.add("e3");
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        final List<Object> sent = new ArrayList<>();

        final Object preparation = SharedSourcesApi.prepare(screen.get(), Arrays.asList(first, refused, other, last),
                                                            WAIT_MS, NOT_SENT, sent::add);
        handed(preparation);

        assertEquals(1, sent.size());
        assertEquals(Arrays.asList(first, last), SharedSourcesApi.uris(sent.get(0)));
        assertEquals(2, SharedSourcesApi.failed(sent.get(0)));
        assertEquals(2, SharedSourcesApi.heldCount());
        settle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(NOT_SENT, ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_file_the_preview_made_needs_no_right_and_goes_as_it_is() throws IOException
    {
        final File cropped = folder.newFile("cropped.png");
        Files.write(cropped.toPath(), new byte[]{1, 2, 3});
        final Uri own = Uri.fromFile(cropped);
        final Uri shared = photo("f1", 1_000);

        final Object held = hold(Arrays.asList(own, shared));

        assertEquals(Arrays.asList(own, shared), SharedSourcesApi.uris(held));
        assertEquals(0, SharedSourcesApi.failed(held));
        assertEquals(1, SharedSourcesApi.heldCount());
    }

    @Test
    public void a_share_screen_closed_while_its_files_opened_sends_nothing_and_closes_them()
    {
        final Uri first = photo("g1", 1_000);
        final Uri hanging = photo("g2", 1_000);
        Gallery.slow.add("g2");
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        final List<Object> sent = new ArrayList<>();
        final Object preparation = SharedSourcesApi.prepare(screen.get(), Arrays.asList(first, hanging), WAIT_MS,
                                                            NOT_SENT, sent::add);
        waitUntil("both are being opened", () -> Gallery.given.containsKey("g1") && (Gallery.openings.get() == 2));

        // As ShareActivity.onDestroy, and a newer share, do.
        SharedSourcesApi.cancel(preparation);
        screen.pause().stop().destroy();
        handed(preparation);

        assertTrue(sent.isEmpty());
        assertEquals(0, SharedSourcesApi.heldCount());
        waitUntil("the file opened is closed", () -> closed("g1"));
        settle();
        assertEquals(0, ShadowToast.shownToastCount());
    }

    @Test
    public void a_share_screen_finishing_when_its_files_come_sends_nothing_and_closes_them()
    {
        final Uri photo = photo("h1", 1_000);
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        final List<Object> sent = new ArrayList<>();
        final Object preparation = SharedSourcesApi.prepare(screen.get(), Collections.singletonList(photo), WAIT_MS,
                                                            NOT_SENT, sent::add);

        // Back, before what came of the opening reached the main thread.
        screen.get().finish();
        handed(preparation);

        assertTrue(sent.isEmpty());
        assertEquals(0, SharedSourcesApi.heldCount());
        assertClosed("h1");
    }

    @Test
    public void the_limits_are_those_the_share_screen_was_written_for()
    {
        assertEquals(40, SharedSourcesApi.maxHeld());
        assertEquals(30_000L, SharedSourcesApi.openTimeoutMs());
        assertEquals(30L * 60L * 1000L, SharedSourcesApi.keepMs());
    }

    // ---- helpers ----

    private Object hold(final Uri photo)
    {
        return hold(Collections.singletonList(photo));
    }

    private Object hold(final List<Uri> photos)
    {
        return SharedSourcesApi.hold(app, photos, WAIT_MS, SharedSourcesApi.preparation());
    }

    /** Waits for what came of the opening to reach the main thread, and runs it there. */
    private static void handed(final Object preparation)
    {
        assertTrue("the opening ended", SharedSourcesApi.awaitHanded(preparation, WAIT_MS));
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The words wait up to AirComposerNotice.RETURN_MS for a conversation, then come as a toast. */
    private static void settle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirComposerNotice.RETURN_MS + 100L));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static String nameOf(final String photo)
    {
        return "IMG_" + photo + ".png";
    }

    /** A photo of the gallery, its bytes those of its name repeated to {@code size}. */
    private Uri photo(final String name, final int size)
    {
        try
        {
            Files.write(new File(Gallery.dir, name).toPath(), content(name, size));
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
        return Uri.parse("content://" + GALLERY + "/photos/" + name);
    }

    private List<Uri> photos(final String prefix, final int count)
    {
        final List<Uri> photos = new ArrayList<>(count);
        for (int index = 0; index < count; index++)
        {
            photos.add(photo(prefix + index, 500));
        }
        return photos;
    }

    private static byte[] content(final String name, final int size)
    {
        final byte[] seed = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final byte[] bytes = new byte[size];
        for (int index = 0; index < size; index++)
        {
            bytes[index] = seed[index % seed.length];
        }
        return bytes;
    }

    private static byte[] bytes(final String photo) throws IOException
    {
        return Files.readAllBytes(new File(Gallery.dir, photo).toPath());
    }

    /** What the copy for sending reads of {@code photo}, as GroupOutgoingCopy and a person's copy read it. */
    private static byte[] copied(final Uri photo) throws IOException
    {
        try (InputStream in = HelperFiletransfer.open_outgoing_copy_source(photo.toString(),
                                                                           nameOf(photo.getLastPathSegment())))
        {
            assertNotNull(in);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1)
            {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    /** The copy cannot read {@code photo}, and says why in the provider's words. */
    private static void assertRefused(final Uri photo)
    {
        try
        {
            copied(photo);
            fail("read without the right to read it");
        }
        catch (Exception e)
        {
            assertTrue(String.valueOf(e), String.valueOf(e.getMessage()).contains("has no access to " + photo));
        }
    }

    private static void assertClosed(final String photo)
    {
        assertNotNull(photo + " was given", Gallery.given.get(photo));
        assertTrue(photo + " is closed", closed(photo));
    }

    /** Whether the file the gallery gave for {@code photo} is closed: the app's side of it shares its descriptor. */
    private static boolean closed(final String photo)
    {
        final ParcelFileDescriptor file = Gallery.given.get(photo);
        return (file != null) && !file.getFileDescriptor().valid();
    }

    private static void waitUntil(final String what, final BooleanSupplier condition)
    {
        final long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (!condition.getAsBoolean())
        {
            if (System.nanoTime() > end)
            {
                fail("not within " + WAIT_MS + " ms: " + what);
            }
            try
            {
                Thread.sleep(10L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                fail("interrupted: " + what);
            }
        }
    }
}
