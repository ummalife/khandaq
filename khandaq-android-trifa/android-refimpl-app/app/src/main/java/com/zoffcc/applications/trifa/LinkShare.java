package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * KHANDAQ (task 46, docs/LINKS.md section 5): one of our links to another app through the system's share sheet, with
 * the preview that Android 10 and later show over its targets, drawn on the phone: the name as its title
 * (EXTRA_TITLE), the tile as its picture (a PNG of it through the app's FileProvider, the ClipData of the intent with a
 * grant to read it), and from Android 15 a line under them (EXTRA_METADATA_TEXT). Nothing is fetched and nothing goes
 * to a server: the page the link opens is not read. The tile, never a photo: a group's photo is for its members
 * (docs/GROUP-PHOTO.md, rules 39 and 40), and one's own stays out of it too (main, 22.12.2026).
 */
final class LinkShare
{
    private static final String TAG = "trifa.LinkShare";
    /** The folder of the picture under tmpdir (a second space's own), which a start empties as it empties tmpdir. */
    static final String PREVIEW_FOLDER = "link-preview";
    /** The MIME type of what is shared: the words with the link. */
    static final String TEXT = "text/plain";
    /** The first Android whose share sheet shows EXTRA_METADATA_TEXT: 15 (API 35). */
    static final int METADATA_SDK = 35;

    /** One share writes its picture at a time: each removes the pictures before it. */
    private static final Object WRITING = new Object();

    private LinkShare()
    {
    }

    /** Our own link, with the words Share profile sends ("Add me on Khandaq: <link>"), our name and our tile. */
    static void own(final Activity activity, final String link, @Nullable final String name,
                    final CharSequence chooserTitle)
    {
        final String shown = NameRules.sanitizeIncomingName(name);
        start(activity, OwnLink.shareText(activity, link), shown, AirTileView.Kind.ME, 0, false, null, chooserTitle);
    }

    /**
     * An open group's link, with the words of its dossier's Share link ("Join «G» on Khandaq: <link>"), its name and
     * its tile (its initials on its tone, Khandaq Community's logo), and "Group on Khandaq" under them from Android 15.
     */
    static void group(final Activity activity, final String groupId, @Nullable final String name, final String link)
    {
        final String shown = NameRules.sanitizeDisplayText(name).trim();
        start(activity, GroupLink.shareText(activity, shown, link), shown, AirTileView.Kind.GROUP,
              AirModel.Tone.index(groupId), KhandaqCommunity.isCommunity(groupId),
              activity.getString(R.string.link_group_share_metadata), activity.getString(R.string.link_group_share));
    }

    /**
     * What the target app gets: {@code text}, and for the share sheet's preview {@code title} and the picture at
     * {@code preview}, which the sheet may read; each left out when there is none.
     */
    static Intent send(final String text, @Nullable final String title, @Nullable final Uri preview)
    {
        final Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(TEXT);
        send.putExtra(Intent.EXTRA_TEXT, text);
        if (!TextUtils.isEmpty(title))
        {
            send.putExtra(Intent.EXTRA_TITLE, title);
        }
        if (preview != null)
        {
            // The type stays the words': the picture is the preview's, not something shared (setData would clear the
            // type and offer the apps of pictures).
            send.setClipData(ClipData.newRawUri(title == null ? "" : title, preview));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        return send;
    }

    /**
     * The system's sheet over {@code send}, which takes its picture and its grant along (Intent.createChooser), with
     * {@code metadata} under the preview on Android 15 ({@code sdk}) and later.
     */
    @SuppressLint("InlinedApi") // sdk is the version of the phone
    static Intent chooser(final Intent send, final CharSequence chooserTitle, @Nullable final CharSequence metadata,
                          final int sdk)
    {
        final Intent chooser = Intent.createChooser(send, chooserTitle);
        if (metadata != null && sdk >= METADATA_SDK)
        {
            chooser.putExtra(Intent.EXTRA_METADATA_TEXT, metadata);
        }
        return chooser;
    }

    /**
     * The tile drawn here, on the main thread, as a view is drawn; its PNG written off it, then the sheet, unless the
     * screen went meanwhile. Without a name, or when the picture cannot be made, the sheet shows the words alone.
     */
    private static void start(final Activity activity, final String text, @Nullable final String title,
                              final AirTileView.Kind kind, final int tone, final boolean community,
                              @Nullable final CharSequence metadata, final CharSequence chooserTitle)
    {
        Bitmap drawn = null;
        if (!TextUtils.isEmpty(title))
        {
            try
            {
                drawn = tile(activity, kind, title, tone, community,
                             activity.getResources().getDimensionPixelSize(R.dimen.kq_size_avatar_large));
            }
            catch (RuntimeException | OutOfMemoryError e)
            {
                Log.i(TAG, "tile:EE:" + e.getClass().getSimpleName());
            }
        }
        final Bitmap picture = drawn;
        final Context app = activity.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Uri preview = null;
            if (picture != null)
            {
                try
                {
                    synchronized (WRITING)
                    {
                        preview = FileProvider.getUriForFile(app, KhandaqProviders.STD_FILE_PROVIDER,
                                                             write(app, picture, previewFolder()));
                    }
                }
                catch (IOException | RuntimeException e)
                {
                    // No path in the log: it names the profile's folder.
                    Log.i(TAG, "preview:EE:" + e.getClass().getSimpleName());
                }
                finally
                {
                    picture.recycle();
                }
            }
            final Intent chooser = chooser(send(text, title, preview), chooserTitle, metadata, Build.VERSION.SDK_INT);
            main.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed())
                {
                    return;
                }
                try
                {
                    activity.startActivity(chooser);
                }
                catch (ActivityNotFoundException e)
                {
                    Log.i(TAG, "share:EE:" + e.getMessage());
                }
            });
        }, "khandaq-link-share").start();
    }

    /**
     * The tile of {@code kind} for {@code name}, {@code side} pixels on a side, as the app's screens draw it: laid out
     * twice, as the first layout gives the tile the side its initials are sized by.
     */
    static Bitmap tile(final Context context, final AirTileView.Kind kind, final String name, final int tone,
                       final boolean community, final int side)
    {
        final AirTileView tile = new AirTileView(context);
        tile.bind(kind, name, tone);
        if (community)
        {
            tile.showCommunityLogo();
        }
        final int exactly = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
        for (int pass = 0; pass < 2; pass++)
        {
            tile.measure(exactly, exactly);
            tile.layout(0, 0, side, side);
        }
        final Bitmap bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        tile.draw(new Canvas(bitmap));
        return bitmap;
    }

    /** tmpdir/link-preview of the space in use; it is set once Tox has its folders (ToxStart). */
    @NonNull
    private static File previewFolder() throws IOException
    {
        final String temp = MainActivity.SD_CARD_TMP_DIR;
        if (TextUtils.isEmpty(temp))
        {
            throw new IOException("no tmpdir yet");
        }
        return new File(temp, PREVIEW_FOLDER);
    }

    /**
     * {@code picture} as a PNG of a name of its own in {@code folder}, the pictures of earlier shares removed first:
     * a sheet still open over another share keeps nothing to read, which costs it only its picture. The folder is one
     * of the app's own (DeleteGuard), or nothing is written.
     */
    static File write(@Nullable final Context context, final Bitmap picture, final File folder) throws IOException
    {
        if (!DeleteGuard.allows(context, folder))
        {
            throw new IOException("preview folder not the app's");
        }
        DeleteGuard.emptyFolder(context, folder, null);
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new IOException("no folder");
        }
        final File file = new File(folder, "tile-" + System.nanoTime() + ".png");
        try (OutputStream out = new FileOutputStream(file))
        {
            if (!picture.compress(Bitmap.CompressFormat.PNG, 100, out))
            {
                throw new IOException("not written");
            }
        }
        catch (IOException | RuntimeException e)
        {
            if (file.exists() && !file.delete())
            {
                Log.i(TAG, "write:half:EE");
            }
            throw e;
        }
        return file;
    }
}
