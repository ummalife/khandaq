package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.ProgressBar;

import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.github.chrisbanes.photoview.PhotoView;

import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerControlView;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TimeBar;

import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;

public class MediaViewerActivity extends KqActivity
{
    private static final String TAG = "trifa.MediaViewerActy";

    /** KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): drawn in the dark side of the theme in force. */
    @Override
    protected boolean drawnDark()
    {
        return true;
    }

    private PhotoView photoView;
    private PlayerView playerView;
    private ProgressBar loadingView;
    private ExoPlayer exoPlayer;
    // Player is fully released in onStop and rebuilt in onStart: keeping the codec
    // attached across screen-off surface destruction ANRs on some OEM ROMs.
    private Uri currentPlaybackUri;
    private String currentMimeType;
    private long resumePositionMs = 0L;
    private boolean resumePlayWhenReady = true;
    private boolean activityStarted = false;

    // KHANDAQ (owner, 30.11): a finger on the video's bar does what it does on a voice note's knob (MediaSeek.Scrub):
    // a paused video stays paused where the bar is let go, and one that played as the bar was taken and came to its
    // end meanwhile plays on from there. Media3's controller puts the video at the place itself.
    private final MediaSeek.Scrub scrub = new MediaSeek.Scrub();

    /** KHANDAQ (accessibility A-15): TalkBack turned on or off while a video is shown changes how its controls stay. */
    private final AccessibilityManager.TouchExplorationStateChangeListener readerSwitched = on -> timeControls();
    private final TimeBar.OnScrubListener scrubListener = new TimeBar.OnScrubListener()
    {
        @Override
        public void onScrubStart(TimeBar timeBar, long position)
        {
            scrub.take(videoPlays());
        }

        @Override
        public void onScrubMove(TimeBar timeBar, long position)
        {
        }

        @Override
        public void onScrubStop(TimeBar timeBar, long position, boolean canceled)
        {
            if (canceled || (exoPlayer == null))
            {
                scrub.drop();
                return;
            }
            if (scrub.release(videoPlays()))
            {
                exoPlayer.play();
            }
        }
    };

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
        setContentView(R.layout.activity_media_viewer);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        photoView = findViewById(R.id.media_photo_view);
        playerView = findViewById(R.id.media_player_view);
        loadingView = findViewById(R.id.media_loading);

        ChatMediaHelper.bindMediaOverlay(this);
        bindTimeBar();
        // KHANDAQ (inbox #92): a drag up or down closes the viewer, not while the photo is zoomed in or from the
        // seek bar of a video.
        MediaSwipeDismissLayout.attach(this, findViewById(R.id.media_swipe_dismiss), findViewById(R.id.media_overlay_bar),
                                       photoView, playerView);
        // KHANDAQ (owner task 4): a photo or a video of an album pages through the album.
        MediaAlbumViewer.attach(this, getIntent().getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L), photoView);

        final String mode = getIntent().getStringExtra(ChatMediaHelper.EXTRA_MODE);
        final String vfsPath = getIntent().getStringExtra(ChatMediaHelper.EXTRA_VFS_PATH);
        final String exportPath = getIntent().getStringExtra(ChatMediaHelper.EXTRA_EXPORT_PATH);
        final boolean storageFramework = "1".equals(getIntent().getStringExtra(ChatMediaHelper.EXTRA_STORAGE_FRAMEWORK));
        final String mimeType = getIntent().getStringExtra(ChatMediaHelper.EXTRA_MIME_TYPE);
        final Supplier<ChatFileShare.Source> shared = () -> shareSource(vfsPath, exportPath, storageFramework,
                                                                       mimeType);
        ChatFileShare.bindMoreButton(this, shared, loadingView, () -> MediaAlbumViewer.saveOf(this));
        // KHANDAQ (redesign v2, C05 viewer): Share and Save in the bottom bar too; the player stands above it.
        ChatFileShare.bindBottomBar(this, shared, loadingView, MediaAlbumViewer.maySave(this),
                                    () -> MediaAlbumViewer.saveOf(this));
        keepPlayerAboveBottomBar();

        if (ChatMediaHelper.MODE_VIDEO.equals(mode))
        {
            showVideo(vfsPath, exportPath, storageFramework, mimeType);
        }
        else
        {
            showImage(vfsPath, exportPath, storageFramework);
            sayIfPreview();
        }
    }

    /**
     * KHANDAQ (redesign v2, C05 viewer): the picture of a video and its controls end where the bottom bar begins, so
     * the bar hides neither the seek bar nor the time; the padding follows the bar's height.
     */
    private void keepPlayerAboveBottomBar()
    {
        final View bar = findViewById(R.id.media_viewer_bottom_bar);
        if ((bar == null) || (playerView == null))
        {
            return;
        }
        bar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            final int height = b - t;
            if (playerView.getPaddingBottom() != height)
            {
                // Not inside this layout pass: the player is laid out again on the next one.
                playerView.post(() -> playerView.setPadding(0, 0, 0, height));
            }
        });
    }

    /**
     * KHANDAQ (inbox #137): a picture a new member got as a preview says so, on the screen and to TalkBack
     * (docs/DESIGN-history-new-members.md, rule 31).
     */
    private void sayIfPreview()
    {
        if (!ChatMediaHelper.CHAT_GROUP.equals(getIntent().getStringExtra(ChatMediaHelper.EXTRA_MESSAGE_CHAT)))
        {
            return;
        }
        final long id = getIntent().getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L);
        try
        {
            final java.util.List<com.zoffcc.applications.sorm.GroupMessage> rows =
                    TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
            if (rows == null || rows.isEmpty())
            {
                return;
            }
            final com.zoffcc.applications.sorm.GroupMessage m = rows.get(0);
            if (!NewMemberHistoryStore.isPreview(NewMemberHistoryStore.prefs(this), m.group_identifier,
                                                 m.msg_id_hash))
            {
                return;
            }
            final String words = getString(R.string.air_history_preview_only);
            if (photoView != null)
            {
                photoView.setContentDescription(words);
            }
            AirComposerNotice.say(words, false);
        }
        catch (Exception e)
        {
            Log.i(TAG, "sayIfPreview:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (Khandaq Testers 8263): what Share and Open in another app hand over. A video the viewer has
     * already decrypted to play goes as that plain copy, which is not decrypted a second time.
     */
    private ChatFileShare.Source shareSource(final String vfsPath, final String exportPath,
                                             final boolean storageFramework, final String mimeType)
    {
        if ((currentPlaybackUri != null) && "file".equals(currentPlaybackUri.getScheme()))
        {
            return new ChatFileShare.Source(currentPlaybackUri.getPath(), false, null, mimeType);
        }
        final boolean exported = (exportPath != null) && !exportPath.isEmpty();
        return new ChatFileShare.Source(exported ? exportPath : vfsPath, !exported && storageFramework, null,
                                        mimeType);
    }

    private void failOpenAndFinish()
    {
        AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
        finish();
    }

    private void showImage(final String vfsPath, final String exportPath, final boolean storageFramework)
    {
        photoView.setVisibility(View.VISIBLE);
        playerView.setVisibility(View.GONE);
        photoView.setImageResource(R.drawable.round_loading_animation);

        if (storageFramework)
        {
            if (vfsPath == null || vfsPath.isEmpty())
            {
                failOpenAndFinish();
                return;
            }

            GlideApp.
                    with(this).
                    load(Uri.parse(vfsPath)).
                    diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                    placeholder(R.drawable.round_loading_animation).
                    into(photoView);
            return;
        }

        if ((exportPath != null) && (!exportPath.isEmpty()))
        {
            if (!HelperFiletransfer.isMediaFileReadyForPlayback(exportPath))
            {
                failOpenAndFinish();
                return;
            }

            GlideApp.
                    with(this).
                    load(new java.io.File(exportPath)).
                    diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                    placeholder(R.drawable.round_loading_animation).
                    into(photoView);
            return;
        }

        if (vfsPath == null || vfsPath.isEmpty())
        {
            failOpenAndFinish();
            return;
        }

        if (!HelperFiletransfer.isIocipherVirtualPath(vfsPath))
        {
            final java.io.File direct = new java.io.File(vfsPath);
            if (!direct.isFile() || direct.length() <= 0L)
            {
                failOpenAndFinish();
                return;
            }

            GlideApp.
                    with(this).
                    load(direct).
                    diskCacheStrategy(DiskCacheStrategy.RESOURCE).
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
                            failOpenAndFinish();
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

        if (VFS_ENCRYPT)
        {
            try
            {
                final info.guardianproject.iocipher.File vfsFile =
                        new info.guardianproject.iocipher.File(vfsPath);
                GlideApp.
                        with(this).
                        load(vfsFile).
                        diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                        apply(new RequestOptions()).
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
                                failOpenAndFinish();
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
            }
            catch (Exception e)
            {
                Log.i(TAG, "showImage:EE:" + e.getMessage());
                failOpenAndFinish();
            }
            return;
        }

        final java.io.File direct = new java.io.File(vfsPath);
        if (!direct.exists() || direct.length() <= 0L)
        {
            failOpenAndFinish();
            return;
        }

        GlideApp.
                with(this).
                load(direct).
                diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                placeholder(R.drawable.round_loading_animation).
                into(photoView);
    }

    /**
     * KHANDAQ (owner, 30.11): the video's bar steps 5 s for TalkBack and the arrow keys, as a voice note's knob does
     * (Media3 stepped a twentieth of the length), and hears the finger for the rule of MediaSeek.Scrub. The bar is the
     * controller's own and outlives the player, which is rebuilt on every start: it is set up once.
     */
    private void bindTimeBar()
    {
        final View bar = playerView.findViewById(R.id.exo_progress);
        if (bar instanceof TimeBar)
        {
            ((TimeBar) bar).setKeyTimeIncrement(MediaSeek.STEP_MS);
            ((TimeBar) bar).addListener(scrubListener);
        }
    }

    /** Whether the video plays or goes on as soon as it can: a seek or a wait for data is not a pause. */
    private boolean videoPlays()
    {
        return (exoPlayer != null) && exoPlayer.getPlayWhenReady()
               && (exoPlayer.getPlaybackState() != Player.STATE_ENDED);
    }

    @OptIn(markerClass = UnstableApi.class)
    private void showVideo(final String vfsPath, final String exportPath, final boolean storageFramework,
                           final String mimeType)
    {
        if (!HelperFiletransfer.isMediaFileReadyToView(vfsPath, storageFramework, exportPath))
        {
            AirComposerNotice.sayOnReturn(getString(R.string.chat_media_still_downloading), false);
            finish();
            return;
        }

        photoView.setVisibility(View.GONE);
        playerView.setVisibility(View.VISIBLE);
        loadingView.setVisibility(View.VISIBLE);

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    final Uri playbackUri = ChatMediaHelper.resolvePlaybackUri(MediaViewerActivity.this, vfsPath,
                                                                               exportPath, storageFramework, mimeType);
                    mainHandler.post(new Runnable()
                    {
                        @Override
                        public void run()
                        {
                            startVideoPlayback(playbackUri, mimeType);
                        }
                    });
                }
                catch (Exception e)
                {
                    Log.i(TAG, "showVideo:resolvePlaybackUri:EE:" + e.getMessage());
                    mainHandler.post(new Runnable()
                    {
                        @Override
                        public void run()
                        {
                            loadingView.setVisibility(View.GONE);
                            AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                            finish();
                        }
                    });
                }
            }
        }.start();
    }

    @OptIn(markerClass = UnstableApi.class)
    private void startVideoPlayback(Uri playbackUri, String mimeType)
    {
        loadingView.setVisibility(View.GONE);
        currentPlaybackUri = playbackUri;
        currentMimeType = mimeType;

        if (isFinishing() || (!activityStarted))
        {
            // Activity went to background while the URI was being resolved:
            // onStart will build the player with the stored URI.
            return;
        }

        if (exoPlayer != null)
        {
            return;
        }

        final DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(this);
        exoPlayer = new ExoPlayer.Builder(this).
                setMediaSourceFactory(new DefaultMediaSourceFactory(dataSourceFactory)).
                build();
        // KHANDAQ (owner, 30.11): no bar before the video is ready: Media3 writes its unknown length as "00:00".
        // Until then the player shows that it waits (show_buffering="always").
        playerView.setUseController(false);
        scrub.drop();
        playerView.setPlayer(exoPlayer);
        timeControls();

        final MediaItem.Builder itemBuilder = new MediaItem.Builder().setUri(playbackUri);
        if ((mimeType != null) && (!mimeType.isEmpty()) && (!"application/octet-stream".equals(mimeType)))
        {
            itemBuilder.setMimeType(mimeType);
        }

        exoPlayer.setMediaItem(itemBuilder.build());
        if (resumePositionMs > 0L)
        {
            exoPlayer.seekTo(resumePositionMs);
        }
        exoPlayer.setPlayWhenReady(resumePlayWhenReady);
        exoPlayer.prepare();
        exoPlayer.addListener(new Player.Listener()
        {
            @Override
            public void onPlaybackStateChanged(int playbackState)
            {
                if ((playbackState == Player.STATE_READY) && !playerView.getUseController())
                {
                    playerView.setUseController(true);
                    playerView.showController();
                }
                if (playbackState == Player.STATE_ENDED)
                {
                    exoPlayer.seekTo(0);
                    exoPlayer.setPlayWhenReady(false);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error)
            {
                Log.i(TAG, "onPlayerError:" + error.getMessage());
                AirComposerNotice.sayOnReturn(getString(R.string.chat_opening_file_failed), true);
                finish();
            }
        });
    }

    /**
     * KHANDAQ (accessibility A-15, WCAG 2.2.1): how long the video's controls stay when nobody touches them. While
     * TalkBack is on they do not hide by themselves, since its swipes go through them one at a time (a double tap on
     * the video hides and shows them, as before); otherwise Media3's 5 s, or the longer time someone asked the system
     * for (AirTimeout.controlsMs).
     */
    @OptIn(markerClass = UnstableApi.class)
    private void timeControls()
    {
        if (playerView != null)
        {
            playerView.setControllerShowTimeoutMs(
                    (int) AirTimeout.controlsMs(this, PlayerControlView.DEFAULT_SHOW_TIMEOUT_MS));
        }
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        activityStarted = true;
        final AccessibilityManager accessibility = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (accessibility != null)
        {
            accessibility.addTouchExplorationStateChangeListener(readerSwitched);
        }
        if ((exoPlayer == null) && (currentPlaybackUri != null))
        {
            startVideoPlayback(currentPlaybackUri, currentMimeType);
        }
    }

    @Override
    protected void onStop()
    {
        activityStarted = false;
        final AccessibilityManager accessibility = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (accessibility != null)
        {
            accessibility.removeTouchExplorationStateChangeListener(readerSwitched);
        }
        if (exoPlayer != null)
        {
            resumePositionMs = exoPlayer.getCurrentPosition();
            // Come back paused after screen-off/background, like Telegram.
            resumePlayWhenReady = false;
            releasePlayer();
        }
        super.onStop();
    }

    private void releasePlayer()
    {
        if (exoPlayer != null)
        {
            playerView.setPlayer(null);
            exoPlayer.release();
            exoPlayer = null;
        }
    }

    @Override
    protected void onDestroy()
    {
        AutoDeleteOpen.viewerCloses(this);
        // KHANDAQ (APP-13 level 2): its page of an album goes too, which would keep this screen till the app ends.
        MediaAlbumViewer.detach(this);
        releasePlayer();
        super.onDestroy();
    }
}
