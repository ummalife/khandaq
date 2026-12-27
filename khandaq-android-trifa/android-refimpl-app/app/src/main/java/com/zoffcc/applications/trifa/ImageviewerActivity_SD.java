/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;

import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.signature.ObjectKey;
import com.github.chrisbanes.photoview.PhotoView;

import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;

public class ImageviewerActivity_SD extends KqActivity
{
    private static final String TAG = "trifa.ImageviewerActySD";

    /** KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): drawn in the dark side of the theme in force. */
    @Override
    protected boolean drawnDark()
    {
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(final MotionEvent event)
    {
        MediaAlbumViewer.onTouch(this, event);
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): it closes when its message goes at its end.
        AutoDeleteOpen.viewerShows(this, getIntent());
        setContentView(R.layout.activity_imageviewer);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        ChatMediaHelper.bindMediaOverlay(this);
        // KHANDAQ (inbox #92): a drag up or down closes the viewer, not while the photo is zoomed in.
        MediaSwipeDismissLayout.attach(this, findViewById(R.id.media_swipe_dismiss), findViewById(R.id.media_overlay_bar),
                                       findViewById(R.id.big_image), null);
        // KHANDAQ (owner task 4): a photo of an album pages through the album.
        MediaAlbumViewer.attach(this, MediaAlbumViewer.idOfCacheKey(getIntent().getStringExtra("image_cache_key")),
                                findViewById(R.id.big_image));

        String image_filename = getIntent().getStringExtra("image_filename");
        String storage_frame_work = getIntent().getStringExtra("storage_frame_work");
        if (storage_frame_work == null)
        {
            storage_frame_work = "0";
        }

        if (image_filename == null || image_filename.isEmpty())
        {
            AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
            finish();
            return;
        }

        if (!storage_frame_work.equals("1")
                && !HelperFiletransfer.isMediaFileReadyToView(image_filename, false, null))
        {
            AirComposerNotice.sayOnReturn(getString(R.string.chat_media_still_downloading), false);
            finish();
            return;
        }

        // KHANDAQ (Khandaq Testers 8263): Share and Open in another app, in the More button of the top bar.
        final Supplier<ChatFileShare.Source> shared = () -> shareSource(getIntent());
        ChatFileShare.bindMoreButton(this, shared, null, () -> MediaAlbumViewer.saveOf(this));
        // KHANDAQ (redesign v2, C05 viewer): Share and Save in the bottom bar too.
        ChatFileShare.bindBottomBar(this, shared, null, MediaAlbumViewer.maySave(this),
                                    () -> MediaAlbumViewer.saveOf(this));

        final PhotoView photoView = (PhotoView) findViewById(R.id.big_image);
        photoView.setImageResource(R.drawable.round_loading_animation);
        // KHANDAQ (accessibility A-39, WCAG 1.1.1; docs/DESIGN-history-new-members.md rule 31): TalkBack comes to the
        // picture after the top bar and says what it is; a picture a new member got as a preview says so after it,
        // and shows the words over the album's caption, as on iOS.
        final boolean preview = ChatMediaHelper.isGroupPreview(this, getIntent());
        photoView.setContentDescription(photoWords(this, preview));
        if (preview)
        {
            MediaAlbumViewer.showOverCaption(this, getString(R.string.air_history_preview_only));
        }

        String image_cache_key = getIntent().getStringExtra("image_cache_key");
        if ((image_cache_key == null) || (image_cache_key.isEmpty()))
        {
            image_cache_key = image_filename;
        }
        final ObjectKey glide_signature = new ObjectKey(image_cache_key);

        if (VFS_ENCRYPT)
        {
            if (storage_frame_work.equals("0"))
            {
                final String image_filename_ = image_filename;
                try
                {
                    if (!HelperFiletransfer.isIocipherVirtualPath(image_filename_))
                    {
                        final java.io.File plainFile = new java.io.File(image_filename_);
                        if (!plainFile.isFile() || plainFile.length() <= 0L)
                        {
                            AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                            finish();
                            return;
                        }

                        final RequestOptions plainOptions = new RequestOptions().
                                signature(glide_signature).
                                diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                                skipMemoryCache(false);

                        GlideApp.
                                with(this).
                                load(plainFile).
                                apply(plainOptions).
                                placeholder(R.drawable.round_loading_animation).
                                error(R.drawable.round_loading_animation).
                                listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>()
                                {
                                    @Override
                                    public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e,
                                                                Object model,
                                                                com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                                boolean isFirstResource)
                                    {
                                        AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                                        finish();
                                        return false;
                                    }

                                    @Override
                                    public boolean onResourceReady(android.graphics.drawable.Drawable resource,
                                                                   Object model,
                                                                   com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                                   com.bumptech.glide.load.DataSource dataSource,
                                                                   boolean isFirstResource)
                                    {
                                        return false;
                                    }
                                }).
                                into(photoView);
                        return;
                    }

                    final info.guardianproject.iocipher.File vfsFile =
                            new info.guardianproject.iocipher.File(image_filename_);
                    if (!vfsFile.exists() || vfsFile.length() <= 0L)
                    {
                        AirComposerNotice.sayOnReturn(getString(R.string.chat_media_still_downloading), false);
                        finish();
                        return;
                    }

                    RequestOptions req_options = new RequestOptions().
                            signature(glide_signature).
                            diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                            skipMemoryCache(false);

                    GlideApp.
                            with(this).
                            load(vfsFile).
                            apply(req_options).
                            placeholder(R.drawable.round_loading_animation).
                            listener(imageLoadListener()).
                            into(photoView);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                    finish();
                }
            }
            else
            {
                try
                {
                    final Uri uri = Uri.parse(image_filename);
                    RequestOptions req_options = new RequestOptions().
                            signature(glide_signature).
                            diskCacheStrategy(DiskCacheStrategy.NONE).
                            skipMemoryCache(true);

                    GlideApp.
                            with(this).
                            load(uri).
                            apply(req_options).
                            placeholder(R.drawable.round_loading_animation).
                            listener(imageLoadListener()).
                            into(photoView);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                    finish();
                }
            }
        }
        else
        {
            final java.io.File f2 = new java.io.File(image_filename);
            if (!f2.exists() || f2.length() <= 0L)
            {
                AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                finish();
                return;
            }

            try
            {
                RequestOptions req_options = new RequestOptions().
                        signature(glide_signature).
                        diskCacheStrategy(DiskCacheStrategy.NONE).
                        skipMemoryCache(true);

                GlideApp.
                        with(this).
                        load(f2).
                        apply(req_options).
                        placeholder(R.drawable.round_loading_animation).
                        listener(imageLoadListener()).
                        into(photoView);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                finish();
            }
        }
    }

    /**
     * What Share and Open in another app hand over: the file shown, with the type its opener opened it by
     * (KHANDAQ MED-29, ChatMediaHelper.EXTRA_MIME_TYPE), so a picture named without a known extension goes as the
     * picture of its first bytes; an opener that tells none leaves ChatFileShare the type of the name, as before.
     */
    static ChatFileShare.Source shareSource(final Intent intent)
    {
        return new ChatFileShare.Source(intent.getStringExtra("image_filename"),
                                        "1".equals(intent.getStringExtra("storage_frame_work")), null,
                                        intent.getStringExtra(ChatMediaHelper.EXTRA_MIME_TYPE));
    }

    /**
     * KHANDAQ (accessibility A-39): what TalkBack says of the picture, "Photo", and for a picture a new member got as a
     * preview the words of rule 31 after it, joined as its tile in the chat's gallery joins them. They are not
     * announced as the viewer opens: AirComposerNotice.say from a viewer puts them under the field of the chat
     * behind it.
     */
    static String photoWords(final Context context, final boolean preview)
    {
        return MediaAlbumPlates.spoken(context.getString(R.string.media_label_photo),
                                       preview ? context.getString(R.string.air_history_preview_only) : null,
                                       SpokenJoin.of(context));
    }

    private com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable> imageLoadListener()
    {
        return new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>()
        {
            @Override
            public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e,
                                        Object model,
                                        com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                        boolean isFirstResource)
            {
                AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                finish();
                return false;
            }

            @Override
            public boolean onResourceReady(android.graphics.drawable.Drawable resource,
                                           Object model,
                                           com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                           com.bumptech.glide.load.DataSource dataSource,
                                           boolean isFirstResource)
            {
                return false;
            }
        };
    }

    @Override
    protected void onDestroy()
    {
        AutoDeleteOpen.viewerCloses(this);
        // KHANDAQ (APP-13 level 2): its page of an album goes too, which would keep this screen till the app ends.
        MediaAlbumViewer.detach(this);
        super.onDestroy();
    }
}
