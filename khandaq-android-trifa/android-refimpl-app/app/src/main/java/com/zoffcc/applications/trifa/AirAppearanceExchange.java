package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail", "The screens"): Export appearance and
 * Import appearance of Settings > Appearance. Export opens a sheet: Include my photo (N KB), off each time it opens and
 * shown only while the wallpaper of every chat is a photo whose file is here; Save as a file (the system's "save as",
 * no permission); Show code (the full-screen code), or in its place the line that the look is too large for a code;
 * Copy link. Import offers Choose a file (the system's "open", any type: the content decides) and Scan a code (the
 * scanner of IDs, whose result goes through the router: a look's link opens the preview, a person's or a group's its
 * card). The file is written off the main thread; its outcome stands under the row of Export. Nothing is logged but the
 * step and a size.
 */
final class AirAppearanceExchange
{
    private static final String TAG = "trifa.AirLookExchange";
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(run -> {
        final Thread thread = new Thread(run, "kq-look-export");
        thread.setDaemon(true);
        return thread;
    });

    /** The ways out of the sheets that only the screen holding them can take (its launchers). */
    interface Host
    {
        /** The system's "save as" under {@code name}; the photo is in the file when {@code includePhoto}. */
        void saveAs(@NonNull String name, boolean includePhoto);

        /** The system's "open" for any type. */
        void chooseFile();

        /** The scanner of IDs. */
        void scan();
    }

    /** Where the clipboard is: the system's in the app, a fake in the tests (never the Mac's). */
    interface Clipboard
    {
        void put(@NonNull String text);
    }

    @VisibleForTesting
    static Clipboard clipboard = null;

    private AirAppearanceExchange()
    {
    }

    /** The words of Include my photo: the size of the stored file, as the files of the app say a size. */
    @NonNull
    static String includePhotoWords(@NonNull final Context context, final long bytes)
    {
        return context.getString(R.string.air_appearance_include_photo, AirByteSize.text(context, bytes));
    }

    /** The sheet of Export appearance over {@code context}'s activity. */
    static void showExport(@NonNull final Context context, @NonNull final Host host, @Nullable final View anchor)
    {
        final AirSheet sheet = AirSheet.create(context, context.getString(R.string.air_appearance_export), null);
        if (sheet == null)
        {
            return;
        }
        final boolean[] include = {false};
        final File photo = ProfileAppearance.exportPhoto();
        if (photo != null)
        {
            final AirSettingRow row = new AirSettingRow(sheet.context, includePhotoWords(sheet.context, photo.length()),
                                                        false);
            row.withSwitch(false, (button, checked) -> include[0] = checked);
            sheet.add(row, R.dimen.kq_space_12);
        }
        sheet.verbThen(context.getString(R.string.air_appearance_save_file), false,
                       () -> host.saveAs(KqExchange.fileName(LocalDate.now()), include[0]));
        // The link never holds the photo: the same link whatever the switch says.
        final String link = KqExchange.linkOf(ProfileAppearance.exportLook(false));
        if (KqExchange.qrOffered(link))
        {
            sheet.otherVerb(context.getString(R.string.air_appearance_show_code), () -> {
                final Activity activity = AirSheet.activityOf(context);
                if (activity != null)
                {
                    AirQrFullScreen.showAppearance(activity, link);
                }
            });
        }
        else
        {
            sheet.words(context.getString(R.string.air_appearance_too_large_for_code));
        }
        sheet.otherVerb(context.getString(R.string.link_copy), () -> copy(context, link, anchor));
        sheet.cancel(null);
        sheet.show();
    }

    /** The sheet of Import appearance over {@code context}'s activity. */
    static void showImport(@NonNull final Context context, @NonNull final Host host)
    {
        final AirSheet sheet = AirSheet.create(context, context.getString(R.string.air_appearance_import), null);
        if (sheet == null)
        {
            return;
        }
        sheet.verbThen(context.getString(R.string.air_appearance_choose_file), false, host::chooseFile);
        sheet.otherVerb(context.getString(R.string.air_appearance_scan_code), host::scan);
        sheet.cancel(null);
        sheet.show();
    }

    /** Copy link: the link on the clipboard, and the words that say so, as Copy link of the profile does. */
    static void copy(@NonNull final Context context, @NonNull final String link, @Nullable final View anchor)
    {
        try
        {
            if (clipboard != null)
            {
                clipboard.put(link);
            }
            else
            {
                final ClipboardManager system = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (system == null)
                {
                    return;
                }
                system.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.link_copy), link));
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "copy: failed");
            return;
        }
        if (anchor == null || !anchor.isAttachedToWindow())
        {
            return;
        }
        // Android 13 and later say it themselves under the clipboard's own preview; TalkBack still hears it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            AirToast.show(anchor, context.getString(R.string.link_copied));
        }
        else
        {
            anchor.announceForAccessibility(context.getString(R.string.link_copied));
        }
    }

    /**
     * The bytes of the file of the open profile's look (KqExchange.fileBytes): with the stored JPEG of its photo when
     * the person included it and the file is still here, else without (the receiver keeps its own wallpaper).
     */
    @NonNull
    static byte[] fileOfProfile(final boolean includePhoto) throws IOException
    {
        final File photo = includePhoto ? ProfileAppearance.exportPhoto() : null;
        final Map<String, Object> look = ProfileAppearance.exportLook(photo != null);
        return KqExchange.fileBytes(look, photo == null ? null : Files.readAllBytes(photo.toPath()));
    }

    /** The chosen file to write, emptied first where the provider can ("wt"), else as it opens it ("w"). */
    @Nullable
    private static OutputStream open(@NonNull final ContentResolver resolver, @NonNull final Uri uri)
            throws IOException
    {
        try
        {
            return resolver.openOutputStream(uri, "wt");
        }
        catch (IllegalArgumentException | UnsupportedOperationException | java.io.FileNotFoundException e)
        {
            return resolver.openOutputStream(uri, "w");
        }
    }

    /**
     * Save as a file, once the person chose where: the file written off the main thread, then "Appearance exported"
     * or why not under {@code anchor} (or from below when it is gone).
     */
    static void write(@NonNull final Context context, @NonNull final Uri uri, final boolean includePhoto,
                      @Nullable final View anchor)
    {
        final ContentResolver resolver = context.getContentResolver();
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        WRITER.execute(() -> {
            boolean wrote = false;
            int size = 0;
            try
            {
                final byte[] data = fileOfProfile(includePhoto);
                size = data.length;
                try (OutputStream out = open(resolver, uri))
                {
                    if (out == null)
                    {
                        throw new IOException("open");
                    }
                    out.write(data);
                }
                wrote = true;
            }
            catch (IOException | RuntimeException e)
            {
                // The step and the size only (design/DESIGN.md "Privacy").
                Log.i(TAG, "export: write failed, " + size + " bytes");
            }
            final boolean done = wrote;
            main.post(() -> AirSheet.sayUnderOrTell(anchor, anchor != null ? anchor.getContext() : app,
                                                    app.getString(R.string.air_appearance_export),
                                                    app.getString(done ? R.string.air_appearance_exported
                                                                       : R.string.air_appearance_export_failed),
                                                    !done));
        });
    }
}
