package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.github.chrisbanes.photoview.PhotoView;
import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiPopup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.IntentCompat;
import androidx.core.os.BundleCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

public class MediaSendPreviewActivity extends KqActivity
{
    private static final String TAG = "trifa.MediaSendPrev";

    /** KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): drawn in the dark side of the theme in force. */
    @Override
    protected boolean drawnDark()
    {
        return true;
    }
    /** KHANDAQ (Khandaq Testers 8265): the chat's media picker, opened by the tile that adds more. */
    private static final int REQUEST_ADD_MORE = 8011;
    /** KHANDAQ (Khandaq Testers 8264): Draw and write (PhotoMarkupActivity), the second edit of a photo. */
    private static final int REQUEST_MARKUP = 8012;
    private static final int EDIT_CROP = 1;
    private static final int EDIT_MARKUP = 2;
    private static final String STATE_URIS = "media_send_preview_uris";

    private ArrayList<Uri> uris;
    private EmojiEditText captionField;
    /** KHANDAQ (GRP-38): the members listed after "@" in the caption of a send to a group; null for a person. */
    private GroupMentionInputController captionMentions;
    private EmojiPopup emojiPopup;
    private TextView counterView;
    /**
     * KHANDAQ (accessibility A, docs/SPOKEN.md): the counter's plate says a failed edit once, as it shows it, and the
     * new place of the item on screen moved by Move earlier or Move later (sayMoved).
     */
    private SpokenOnce counterSpoken;
    /**
     * Accessibility A-14 (WCAG 2.5.7): Move earlier and Move later at the sides of the strip, which move the item on
     * screen one place, as a drag moves its thumbnail.
     */
    private ImageButton earlierButton;
    private ImageButton laterButton;
    private ViewPager2 pager;
    private RecyclerView thumbs;
    private ThumbnailAdapter thumbAdapter;
    // KHANDAQ (#7): crop/rotate editor before send.
    private PreviewAdapter previewAdapter;
    private ImageButton editButton;
    private int editingPosition = -1;
    // KHANDAQ (owner task 4): the album made here (DESIGN-media-albums.md 1.1).
    private ImageButton sendButton;
    /** KHANDAQ (redesign v2, C05 preview): Group, a check row (it was a switch); its state and handler as before. */
    private CompoundButton groupSwitch;
    private View albumBar;
    private TextView albumLine;
    /** KHANDAQ (task 14): "Chosen: 7 of 20", over the strip. */
    private TextView chosenCount;
    private TextView captionError;
    /** Accessibility A-13: the words under the caption, said once as they come (docs/SPOKEN.md section 5). */
    private SpokenOnce captionErrorSpoken;
    /** Counts the album lines asked for: a size read late for an older line is not shown. */
    private int albumLineAsked = 0;
    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): whether the caption goes in the fields of the first
     * BEGIN of the last item, roomItem, and of which version (weighCaptionRoom); the topic of the send, none for
     * General (MediaSendPreviewHelper.EXTRA_TOPIC).
     */
    private boolean captionInFields = false;
    private Uri roomItem = null;
    private byte roomVersion = NgcGroupFileTransfer.VERSION_V1;
    private String sendTopic = null;
    /** KHANDAQ (task 35a): no player is open over this screen (softInputStateBeforePlayer). */
    static final int NO_PLAYER = -1;
    /**
     * KHANDAQ (task 35a): the state of the soft input the window had before a video of this screen went to the player,
     * given back once the window has the focus again; NO_PLAYER while no player is open over it.
     */
    private int softInputStateBeforePlayer = NO_PLAYER;
    /**
     * KHANDAQ (0.2.56): Back closes the open emoji panel first; on only while it is open, as Android 16 no
     * longer calls onBackPressed for an app that targets it. Back that leaves sends nothing: the result
     * stays RESULT_CANCELED, which only the send button changes.
     */
    private final OnBackPressedCallback emojiBackCallback = new OnBackPressedCallback(false)
    {
        @Override
        public void handleOnBackPressed()
        {
            if (emojiPopup != null && emojiPopup.isShowing())
            {
                emojiPopup.dismiss();
                return;
            }
            setEnabled(false);
            getOnBackPressedDispatcher().onBackPressed();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(this, emojiBackCallback);
        setContentView(R.layout.activity_media_send_preview);
        ViewUtil.applyImeBottomInsets(this); // KHANDAQ (#1): keep the caption field above the keyboard on edge-to-edge

        // KHANDAQ (Khandaq Testers 8265): what was added or cropped here outlives the activity being made anew,
        // as it may be behind the picker.
        final ArrayList<Uri> restored = (savedInstanceState == null) ? null
                : BundleCompat.getParcelableArrayList(savedInstanceState, STATE_URIS, Uri.class);
        uris = ((restored != null) && !restored.isEmpty()) ? restored
                : getIntent().getParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST);
        if (uris == null || uris.isEmpty())
        {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }

        MediaSendPreviewHelper.persistUriPermissions(this, uris);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the room of its caption is that of its topic.
        sendTopic = getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_TOPIC);

        captionField = findViewById(R.id.media_preview_caption);
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the caption takes no removed emoji, as the field of a chat.
        captionField.setFilters(new android.text.InputFilter[]{new KhandaqEmojiShown.FieldFilter()});
        bindCaptionMentions();
        counterView = findViewById(R.id.media_preview_counter);
        counterSpoken = new SpokenOnce(counterView);
        earlierButton = findViewById(R.id.media_preview_earlier);
        laterButton = findViewById(R.id.media_preview_later);
        earlierButton.setOnClickListener(v -> moveShown(-1));
        laterButton.setOnClickListener(v -> moveShown(1));
        pager = findViewById(R.id.media_preview_pager);
        thumbs = findViewById(R.id.media_preview_thumbs);

        previewAdapter = new PreviewAdapter(this, uris);
        pager.setAdapter(previewAdapter);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback()
        {
            @Override
            public void onPageSelected(int position)
            {
                updateCounter(position);
                updateEditButtonVisibility(position);
                if (thumbAdapter != null)
                {
                    thumbAdapter.setSelected(position);
                }
            }
        });

        // KHANDAQ (redesign v2, C05 preview; DECISIONS-W1): the kit's "1 / N" in the top bar, for one item too.
        counterView.setVisibility(View.VISIBLE);
        updateCounter(0);

        // KHANDAQ (Khandaq Testers 8265): the strip shows for one item too, as it ends in the tile that adds more.
        thumbs.setVisibility(View.VISIBLE);
        thumbs.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        thumbAdapter = new ThumbnailAdapter(this, uris, position -> pager.setCurrentItem(position, true),
                                            this::openAddMore, this::moveByAction);
        thumbAdapter.setAddShown(addMoreRoom() > 0);
        thumbs.setAdapter(thumbAdapter);

        final ImageButton backButton = findViewById(R.id.media_preview_close);
        sendButton = findViewById(R.id.media_preview_send);
        final ImageView emojiButton = findViewById(R.id.media_preview_emoji);

        // KHANDAQ (#7): crop/rotate the current photo before sending.
        editButton = findViewById(R.id.media_preview_edit);
        editButton.setOnClickListener(v -> showEditMenu(v, pager.getCurrentItem()));
        updateEditButtonVisibility(0);

        final View.OnClickListener cancelListener = v ->
        {
            setResult(Activity.RESULT_CANCELED);
            finish();
        };

        backButton.setOnClickListener(cancelListener);

        final View.OnClickListener sendListener = v ->
        {
            final Intent result = new Intent();
            result.putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, uris);
            // KHANDAQ (Khandaq Testers 8265): the chat reads what was added here once this screen is gone.
            MediaSendPreviewHelper.grantContentUriReadPermissions(result, this, uris);
            final String caption = captionField.getText() == null ? "" : captionField.getText().toString().trim();
            if (!captionAllowed())
            {
                return;
            }
            if (!caption.isEmpty())
            {
                result.putExtra(MediaSendPreviewHelper.EXTRA_CAPTION, caption);
            }
            // KHANDAQ (owner task 4): "Group" on sends two to twenty as one album; off, each as a file of its own.
            result.putExtra(MediaSendPreviewHelper.EXTRA_GROUPED, groupSwitch.isChecked());
            // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): what was picked with File and not edited here goes as
            // a file; a crop or a drawing is a picture made anew, and goes as media.
            final ArrayList<Uri> asFiles = asFilesOf(uris, getIntent().getParcelableArrayListExtra(
                    MediaSendPreviewHelper.EXTRA_AS_FILES));
            if (!asFiles.isEmpty())
            {
                result.putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_AS_FILES, asFiles);
            }
            setResult(Activity.RESULT_OK, result);
            finish();
        };
        sendButton.setOnClickListener(sendListener);

        // KHANDAQ (owner task 4): the item on screen is removed, a thumbnail dragged to its place, "Group" sends the
        // items as one album; the line over Send says what goes, and a caption past an album's limit keeps Send off.
        groupSwitch = findViewById(R.id.media_preview_group);
        albumBar = findViewById(R.id.media_preview_album_bar);
        albumLine = findViewById(R.id.media_preview_album_line);
        chosenCount = findViewById(R.id.media_preview_chosen);
        captionError = findViewById(R.id.media_preview_caption_error);
        captionErrorSpoken = new SpokenOnce(captionError);
        // Accessibility A-13: while the caption does not fit, the field reads the words under it as its error.
        ViewCompat.setAccessibilityDelegate(captionField, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                          @NonNull final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                captionErrorOf(info, (captionError.getVisibility() == View.VISIBLE) ? captionError.getText() : null);
            }
        });
        findViewById(R.id.media_preview_remove).setOnClickListener(v -> removeAt(pager.getCurrentItem()));
        groupSwitch.setOnCheckedChangeListener((button, on) -> refreshAlbumBar());
        new ItemTouchHelper(new ThumbMover()).attachToRecyclerView(thumbs);
        captionField.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence text, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence text, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable text)
            {
                refreshCaptionLimit();
            }
        });
        refreshAlbumBar();

        emojiPopup = EmojiPopup.Builder.fromRootView(findViewById(R.id.media_preview_root)).
                setOnEmojiPopupShownListener(() -> {
                    // KHANDAQ (redesign v2, C05 preview): the composer's glyphs, in the button's tint.
                    emojiButton.setImageDrawable(AirChatPanel.emojiGlyph(this, true));
                    emojiBackCallback.setEnabled(true);
                }).
                setOnEmojiPopupDismissListener(() -> {
                    emojiButton.setImageDrawable(AirChatPanel.emojiGlyph(this, false));
                    emojiBackCallback.setEnabled(false);
                }).
                setBackgroundColor(getResources().getColor(R.color.md_grey_800)).
                build(captionField);

        emojiButton.setOnClickListener(v ->
        {
            captionField.requestFocus();
            emojiPopup.toggle();
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        if (uris != null)
        {
            outState.putParcelableArrayList(STATE_URIS, uris);
        }
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): the caption of a send to a group lists the
     * members after "@" as the field of the chat does (GroupMentionInputController), above the row of the caption;
     * the group read off the main thread (AirGroupPanel.read): its members online, and those who may be named while
     * its list is hidden from us. Send gives the caption the block of those it names
     * (MediaSendPreviewHelper.groupCaptionAtSend). A send to a person lists nobody.
     */
    private void bindCaptionMentions()
    {
        final String group = getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_GROUP_ID);
        if ((group == null) || !MediaSendPreviewHelper.TARGET_GROUP.equals(getIntent().getStringExtra(
                MediaSendPreviewHelper.EXTRA_TARGET)))
        {
            return;
        }
        captionMentions = new GroupMentionInputController();
        captionMentions.bind(this, captionField, findViewById(R.id.media_preview_caption_row), () -> group);
        new Thread(() -> {
            try
            {
                final AirGroupPanel.Snapshot snapshot = AirGroupPanel.read(group);
                runOnUiThread(() -> {
                    if (!isFinishing())
                    {
                        captionMentions.showGroup(snapshot);
                    }
                });
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "caption mentions: the group could not be read: " + e.getClass().getSimpleName());
            }
        }, "caption-mentions").start();
    }

    /** KHANDAQ (GRP-38): the list of the members after "@" goes with the screen. */
    @Override
    protected void onPause()
    {
        super.onPause();
        if (captionMentions != null)
        {
            captionMentions.dismiss();
        }
    }

    /** KHANDAQ (Khandaq Testers 8265): how many more items this send takes. */
    private int addMoreRoom()
    {
        return MediaSendPreviewHelper.addMoreRoom((uris == null) ? 0 : uris.size(),
                                                  MediaSendPreviewHelper.sendItemLimit());
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the tile at the end of the strip opens the chat's own media picker, for as
     * many more items as the send takes.
     */
    private void openAddMore()
    {
        final int room = addMoreRoom();
        if (room <= 0)
        {
            thumbAdapter.setAddShown(false);
            return;
        }
        if (emojiPopup != null && emojiPopup.isShowing())
        {
            emojiPopup.dismiss();
        }
        try
        {
            startActivityForResult(MediaSendPreviewHelper.buildMediaPickerIntent(this, room), REQUEST_ADD_MORE);
        }
        catch (Exception e)
        {
            Log.i(TAG, "openAddMore:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 35a, 22.12.2026): a video of this screen plays in the player of a chat's videos
     * (MediaViewerActivity, opened by ChatMediaHelper.openVideoViewer as for a message), with no message behind it: no
     * sender, no date, no Save. This screen stays under it as it was left, so Back finds the caption, the items, Group
     * and the place in the strip as they were.
     */
    static void playVideo(final Context context, final Uri uri)
    {
        // A picked item is a content Uri, which the player reads as a chat's file of the storage framework; a file of
        // the app's own goes by its path.
        final boolean content = ContentResolver.SCHEME_CONTENT.equals(uri.getScheme());
        String mimeType = null;
        try
        {
            mimeType = context.getContentResolver().getType(uri);
        }
        catch (Exception e)
        {
            Log.i(TAG, "playVideo:type:EE:" + e.getMessage());
        }
        ChatMediaHelper.openVideoViewer(context, content ? uri.toString() : uri.getPath(), -1L, false, content, null,
                                        mimeType, "", 0L);
    }

    /**
     * KHANDAQ (task 35a, 22.12.2026): a video of this screen plays, and the screen has the keyboard back as it was: put
     * away if it was, up again if the caption was being written. Left to itself, the window showed the keyboard again
     * on the caption, which keeps the focus under the player (seen on Android 13 after Back from the player, the
     * keyboard put away before Play).
     */
    void play(final Uri uri)
    {
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(getWindow().getDecorView());
        final boolean keyboardUp = (insets != null) && insets.isVisible(WindowInsetsCompat.Type.ime());
        softInputStateBeforePlayer = keyboardForPlayer(getWindow(), keyboardUp, softInputStateBeforePlayer);
        playVideo(this, uri);
    }

    /**
     * KHANDAQ (task 35a): what the window asks of the keyboard when it has the focus back from the player: always
     * hidden, or always shown on the caption, which has the focus. Only the state changes; how the window makes room
     * for the keyboard stays.
     *
     * @return the state of the soft input the window had before the player, to give back (keyboardBack); the one
     * given, if a player was asked for already
     */
    static int keyboardForPlayer(final Window window, final boolean keyboardUp, final int stateBefore)
    {
        final WindowManager.LayoutParams attributes = window.getAttributes();
        final int before = (stateBefore != NO_PLAYER) ? stateBefore
                                                      : (attributes.softInputMode
                                                         & WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE);
        attributes.softInputMode = (attributes.softInputMode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                                   | (keyboardUp ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                                                 : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setAttributes(attributes);
        return before;
    }

    /**
     * KHANDAQ (task 35a): the window's own state of the soft input back, once it had the focus back with the keyboard
     * as it was. Not marked as a window gone forward into: it was gone back to, though the attributes it was made with
     * keep the mark of its start.
     */
    static void keyboardBack(final Window window, final int stateBefore)
    {
        final WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.softInputMode = (attributes.softInputMode
                                    & ~(WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
                                        | WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION))
                                   | stateBefore;
        window.setAttributes(attributes);
    }

    @Override
    public void onWindowFocusChanged(final boolean hasFocus)
    {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && (softInputStateBeforePlayer != NO_PLAYER))
        {
            // The input method has the focus gained right after this call, with the state asked for the return from
            // the player; the window's own comes back after that.
            final int before = softInputStateBeforePlayer;
            softInputStateBeforePlayer = NO_PLAYER;
            new Handler(Looper.getMainLooper()).post(() -> keyboardBack(getWindow(), before));
        }
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the items picked go after those already here, and the first of them shows.
     * What is no photo or video, is here already, or is past the limit of a send is left out; the size of the
     * files is checked when they are sent, as for the first pick.
     */
    private void addPicked(final Intent data)
    {
        final List<Uri> picked = MediaSendPreviewHelper.collectUris(data);
        if (picked.isEmpty() || (uris == null))
        {
            return;
        }
        MediaSendPreviewHelper.persistUriPermissions(this, picked);
        final List<Uri> media = new ArrayList<>(picked.size());
        for (final Uri uri : picked)
        {
            if (MediaSendPreviewHelper.isPreviewableMedia(this, uri))
            {
                media.add(uri);
            }
        }
        final List<Uri> added = MediaSendPreviewHelper.itemsToAdd(uris, media, addMoreRoom(), Uri::toString);
        if (added.isEmpty())
        {
            return;
        }
        final int first = uris.size();
        uris.addAll(added);
        previewAdapter.notifyItemRangeInserted(first, added.size());
        thumbAdapter.notifyItemRangeInserted(first, added.size());
        placesChanged();
        thumbAdapter.setAddShown(addMoreRoom() > 0);
        counterView.setVisibility(View.VISIBLE);
        pager.setCurrentItem(first, true);
        updateCounter(first);
        thumbs.scrollToPosition(first);
        refreshAlbumBar();
    }

    // ---- the album (owner task 4) ----

    /** Whether the items go as one album: 2 to 20 of them, with "Group" on. */
    private boolean sendsAlbum()
    {
        final int n = (uris == null) ? 0 : uris.size();
        return (groupSwitch != null) && groupSwitch.isChecked() && (n >= MediaAlbum.MIN_COUNT)
               && (n <= MediaAlbum.MAX_COUNT);
    }

    /**
     * An album's caption is at most 1334 bytes (DESIGN-media-albums.md 6); any other caption goes as a text does.
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): one that goes in the fields of a BEGIN
     * (weighCaptionRoom), within their room.
     */
    private boolean captionAllowed()
    {
        final String caption = (captionField == null || captionField.getText() == null)
                               ? "" : captionField.getText().toString().trim();
        if (captionInFields && !GroupCaptionFields.captionHasRoom(caption, sendTopic, roomVersion))
        {
            return false;
        }
        return !sendsAlbum() || MediaAlbum.captionFits(caption);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): with the switch on, whether the caption of a send
     * to a group goes in the fields of the first BEGIN of the last item, where rule 7 decides
     * (GroupFileHolderServe.weighs), and the version of that BEGIN (GroupCaptionFields.previewVersion). Read off the
     * main thread once for each item that comes last, the rule taken and a tail of v1 until then; the limit is shown
     * again as they come.
     */
    private void weighCaptionRoom()
    {
        final String group = getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_GROUP_ID);
        if (!GroupCaptionFields.sendOn || (group == null) || (uris == null) || uris.isEmpty()
            || !MediaSendPreviewHelper.TARGET_GROUP.equals(
                getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_TARGET)))
        {
            captionInFields = false;
            return;
        }
        final Uri last = uris.get(uris.size() - 1);
        if (last.equals(roomItem))
        {
            return;
        }
        roomItem = last;
        captionInFields = true;
        roomVersion = NgcGroupFileTransfer.VERSION_V1;
        final Context app = getApplicationContext();
        new Thread(() -> {
            final boolean weighs = GroupFileHolderServe.weighs(HelperGroup.tox_group_by_groupid__wrapper(group),
                                                               group);
            final long bytes = HelperFiletransfer.resolve_uri_file_size(app, last);
            final byte version = GroupCaptionFields.previewVersion(last.toString(), bytes);
            runOnUiThread(() -> {
                if (last.equals(roomItem) && !isFinishing())
                {
                    captionInFields = weighs;
                    roomVersion = version;
                    refreshCaptionLimit();
                }
            });
        }, "caption-room").start();
    }

    private void refreshCaptionLimit()
    {
        if ((sendButton == null) || (captionError == null))
        {
            return;
        }
        weighCaptionRoom();
        final boolean allowed = captionAllowed();
        showCaptionLimit(captionError, captionErrorSpoken, allowed);
        sendButton.setEnabled(allowed);
        sendButton.setAlpha(allowed ? 1f : 0.4f);
    }

    /**
     * Accessibility A-13: the words under the field of the caption, {@code error}, as the caption fits an album
     * ({@code allowed}) or not: said once as they come, by the line that shows them, not again at each key while they
     * stay, and ended as they go. APP-13 a3a: the line is held from before it comes into sight (SpokenOnce.hold), as
     * the plate of the counter is for a failed edit. Told, its coming goes out at once from the line when nothing was
     * told for 100 ms, at a key typed or pasted, and a screen reader reads it a moment later from the line as it is
     * then: a live region described as the words, which would be said twice.
     */
    static void showCaptionLimit(final TextView error, final SpokenOnce spoken, final boolean allowed)
    {
        // Accessibility A-13: the words are said once as they come, not again at each key while they stay.
        final boolean comes = !allowed && (error.getVisibility() != View.VISIBLE);
        if (comes)
        {
            spoken.hold();
        }
        error.setVisibility(allowed ? View.GONE : View.VISIBLE);
        if (comes)
        {
            spoken.say(error.getText());
        }
        else if (allowed)
        {
            spoken.end();
        }
    }

    /**
     * The caption's error for a screen reader (accessibility A-13): the words under the field while the caption does
     * not fit an album, none while it does. TalkBack says them as the field's error each time it comes to the field.
     */
    static void captionErrorOf(@NonNull final AccessibilityNodeInfoCompat info, @Nullable final CharSequence error)
    {
        info.setContentInvalid(error != null);
        info.setError(error);
    }

    /** The line over Send: "Album: 5 photos, 12.4 MB" (the size once read), or why more than 20 go one by one. */
    private void refreshAlbumBar()
    {
        if ((albumBar == null) || (uris == null))
        {
            return;
        }
        final int n = uris.size();
        final int asked = ++albumLineAsked;
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): over the strip, which shows for one item too.
        MediaSendPreviewHelper.showChosen(chosenCount, n);
        if (n > MediaAlbum.MAX_COUNT)
        {
            albumBar.setVisibility(View.VISIBLE);
            groupSwitch.setVisibility(View.GONE);
            albumLine.setText(R.string.album_too_many);
        }
        else if (n >= MediaAlbum.MIN_COUNT)
        {
            albumBar.setVisibility(View.VISIBLE);
            groupSwitch.setVisibility(View.VISIBLE);
            final List<Uri> items = new ArrayList<>(uris);
            final boolean grouped = groupSwitch.isChecked();
            final Context app = getApplicationContext();
            final MediaAlbum.Words words = MediaAlbumUi.words(this);
            new Thread(() -> {
                int videos = 0;
                long bytes = 0L;
                for (final Uri uri : items)
                {
                    videos += MediaSendPreviewHelper.isVideoUri(app, uri) ? 1 : 0;
                    bytes += Math.max(0L, HelperFiletransfer.resolve_uri_file_size(app, uri));
                }
                final String holds = grouped ? MediaAlbum.albumText(items.size(), videos, words)
                                             : MediaAlbum.holdsText(items.size(), videos, words);
                final String line = (bytes > 0L) ? getString(R.string.album_and_size, holds,
                                                             AirByteSize.text(app, bytes)) : holds;
                runOnUiThread(() -> {
                    if ((asked == albumLineAsked) && !isFinishing())
                    {
                        albumLine.setText(line);
                    }
                });
            }, "album-preview-line").start();
        }
        else
        {
            albumBar.setVisibility(View.GONE);
        }
        refreshCaptionLimit();
    }

    /** The item at {@code position} goes out of what is sent; with the last one the preview closes, sending nothing. */
    private void removeAt(final int position)
    {
        if ((uris == null) || (position < 0) || (position >= uris.size()))
        {
            return;
        }
        uris.remove(position);
        if (uris.isEmpty())
        {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }
        previewAdapter.notifyItemRemoved(position);
        thumbAdapter.notifyItemRemoved(position);
        placesChanged();
        thumbAdapter.setAddShown(addMoreRoom() > 0);
        final int shown = Math.min(position, uris.size() - 1);
        thumbAdapter.setSelected(shown);
        pager.setCurrentItem(shown, false);
        counterView.setVisibility(View.VISIBLE);
        updateCounter(shown);
        updateEditButtonVisibility(shown);
        refreshAlbumBar();
    }

    /** A thumbnail held down is dragged along the strip to its new place; the tile that adds more stays last. */
    private final class ThumbMover extends ItemTouchHelper.SimpleCallback
    {
        /** Where the item on screen stands while a thumbnail is dragged; -1 while none is. */
        private int dragShown = -1;

        ThumbMover()
        {
            super(ItemTouchHelper.START | ItemTouchHelper.END, 0);
        }

        @Override
        public void onSelectedChanged(final RecyclerView.ViewHolder holder, final int actionState)
        {
            super.onSelectedChanged(holder, actionState);
            if ((actionState == ItemTouchHelper.ACTION_STATE_DRAG) && (dragShown < 0))
            {
                dragShown = pager.getCurrentItem();
            }
        }

        @Override
        public void clearView(@NonNull final RecyclerView list, @NonNull final RecyclerView.ViewHolder holder)
        {
            super.clearView(list, holder);
            if (dragShown < 0)
            {
                return;
            }
            // The pager and the strip follow once the thumbnail is let go: a rebind during the drag would drop it.
            final int shown = Math.min(dragShown, uris.size() - 1);
            dragShown = -1;
            pager.setCurrentItem(shown, false);
            thumbAdapter.selected = shown;
            thumbAdapter.notifyItemRangeChanged(0, uris.size());
            updateCounter(shown);
            updateEditButtonVisibility(shown);
        }

        @Override
        public int getMovementFlags(@NonNull final RecyclerView list, @NonNull final RecyclerView.ViewHolder holder)
        {
            return (holder instanceof ThumbnailAdapter.Holder) ? super.getMovementFlags(list, holder) : 0;
        }

        @Override
        public boolean onMove(@NonNull final RecyclerView list, @NonNull final RecyclerView.ViewHolder from,
                              @NonNull final RecyclerView.ViewHolder to)
        {
            final int a = from.getBindingAdapterPosition();
            final int b = to.getBindingAdapterPosition();
            if (!moveItem(a, b))
            {
                return false;
            }
            if (dragShown >= 0)
            {
                dragShown = movedIndex(dragShown, a, b);
            }
            return true;
        }

        @Override
        public void onSwiped(@NonNull final RecyclerView.ViewHolder holder, final int direction)
        {
        }
    }

    /**
     * The item at {@code from} put at {@code to}, in what goes, the strip and the pager: a step of a drag
     * (ThumbMover.onMove) and a move of a thumbnail's action alike. False for a place out of the items, or the same.
     */
    private boolean moveItem(final int from, final int to)
    {
        if ((from < 0) || (to < 0) || (from >= uris.size()) || (to >= uris.size()) || (from == to))
        {
            return false;
        }
        uris.add(to, uris.remove(from));
        thumbAdapter.notifyItemMoved(from, to);
        previewAdapter.notifyItemMoved(from, to);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the caption goes with the last item.
        refreshCaptionLimit();
        return true;
    }

    /**
     * Accessibility A-14 (WCAG 2.5.7, 2.1.1): a thumbnail moved one place by its action, Move earlier or Move later, as
     * a drag moves it. The item on screen stays on screen, every thumbnail says its new place, each in the view it
     * has, and the thumbnail moved takes TalkBack's focus again where it held it, to say its words at its new place
     * (docs/SPOKEN.md section 4, the third way).
     */
    private boolean moveByAction(final int from, final int to, final View thumb)
    {
        final int shown = movedIndex(pager.getCurrentItem(), from, to);
        // TalkBack's focus on the thumbnail, as a screen reader reads it (AirFocusKeep reads it so too).
        final boolean spoken = thumb.createAccessibilityNodeInfo().isAccessibilityFocused();
        if (!moveItem(from, to))
        {
            return false;
        }
        placesChanged();
        pager.setCurrentItem(shown, false);
        if (spoken)
        {
            // Once its words are bound at its new place: the layout of the strip comes first.
            thumbs.post(() -> sayAgain(thumb));
        }
        return true;
    }

    /**
     * Accessibility A-14: every thumbnail tells its place and its moves again, in the view it has, once items moved,
     * came or went; no picture is loaded again.
     */
    private void placesChanged()
    {
        thumbAdapter.notifyItemRangeChanged(0, uris.size(), ThumbnailAdapter.PAYLOAD_PLACE);
    }

    /** Whether the item at {@code position} moves {@code step} places and stays among the {@code count} that go. */
    static boolean movable(final int position, final int step, final int count)
    {
        return (position >= 0) && (position < count) && (position + step >= 0) && (position + step < count);
    }

    /**
     * Accessibility A-14 (WCAG 2.5.7, 2.1.1): the item on screen moved one place by Move earlier or Move later at the
     * sides of the strip, by the code a drag moves it with (moveItem): for a finger that does not drag, a switch and a
     * keyboard. It stays on screen; "n / N", the strip's ring and the buttons follow it (updateCounter), the strip
     * shows its thumbnail, and every thumbnail says its new place. The focus on the button, TalkBack's or a
     * keyboard's, stays there (showMoves); with TalkBack on, the counter says the new place once (sayMoved).
     */
    private void moveShown(final int step)
    {
        final int from = pager.getCurrentItem();
        final int to = from + step;
        if (!movable(from, step, uris.size()) || !moveItem(from, to))
        {
            return;
        }
        placesChanged();
        pager.setCurrentItem(to, false);
        thumbs.scrollToPosition(to);
        sayMoved(this, counterSpoken, to, uris.size());
    }

    /**
     * Accessibility A-14 (WCAG 2.5.7): Move earlier and Move later for the item at {@code position} of the
     * {@code count} that go. None for one item; each off at its end, in its place, and dimmed as the system draws a
     * disabled button, which tells the end, as the viewer's Previous and Next do. A keyboard's focus on the one that
     * goes off goes to the other one first: a control that goes off loses a keyboard's focus, which the system gives
     * to the first control of the screen. TalkBack's focus stays on it, and TalkBack says it is off.
     */
    static void showMoves(final View earlier, final View later, final int position, final int count)
    {
        final boolean earlierOn = movable(position, -1, count);
        final boolean laterOn = movable(position, 1, count);
        if (earlier.isFocused() && !earlierOn && laterOn)
        {
            later.requestFocus();
        }
        else if (later.isFocused() && !laterOn && earlierOn)
        {
            earlier.requestFocus();
        }
        showMove(earlier, count > 1, earlierOn);
        showMove(later, count > 1, laterOn);
    }

    private static void showMove(final View button, final boolean shown, final boolean on)
    {
        button.setVisibility(shown ? View.VISIBLE : View.GONE);
        button.setEnabled(on);
        button.setAlpha(on ? 1f : AirChatPanel.DISABLED_ALPHA);
    }

    /**
     * Accessibility A-14 (WCAG 2.5.7): with TalkBack on, the counter says the new place of the item on screen once,
     * "3 of 5", in the words a thumbnail of the strip says its place with; it shows "3 / 5". Nothing for a finger or
     * a switch: the counter and the strip show it (docs/SPOKEN.md section 5).
     */
    static void sayMoved(final Context context, final SpokenOnce counter, final int position, final int count)
    {
        if (AirStepKit.exploringByTouch(context))
        {
            counter.say(context.getString(R.string.album_strip_place, position + 1, count));
        }
    }

    /** TalkBack's focus taken off {@code thumb} and given again: a screen reader says its words as they are now. */
    private static void sayAgain(final View thumb)
    {
        if (!thumb.isAttachedToWindow())
        {
            return;
        }
        thumb.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null);
        thumb.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    /** Where the item at {@code index} stands once the item at {@code from} moved to {@code to}. */
    static int movedIndex(final int index, final int from, final int to)
    {
        if (index == from)
        {
            return to;
        }
        if ((from < index) && (index <= to))
        {
            return index - 1;
        }
        if ((to <= index) && (index < from))
        {
            return index + 1;
        }
        return index;
    }

    // KHANDAQ (#7): show the edit (crop/rotate) button only for image pages, never for video.
    private void updateEditButtonVisibility(final int position)
    {
        if (editButton == null || uris == null || position < 0 || position >= uris.size())
        {
            return;
        }
        final boolean isVideo = MediaSendPreviewHelper.isVideoUri(this, uris.get(position));
        editButton.setVisibility(isVideo ? View.GONE : View.VISIBLE);
    }

    /** KHANDAQ (Khandaq Testers 8264): the edit button asks which edit, as on iOS: crop it, or draw on it. */
    private void showEditMenu(final View anchor, final int position)
    {
        // A menu over a media screen is in the app's theme (design/DESIGN.md).
        final Context themed = AirUi.appThemed(this);
        final PopupMenu menu = new PopupMenu(themed, anchor);
        menu.getMenu().add(0, EDIT_CROP, 0, R.string.media_send_edit_crop);
        menu.getMenu().add(0, EDIT_MARKUP, 1, R.string.media_send_edit_markup);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == EDIT_MARKUP)
            {
                launchMarkupEditor(position);
            }
            else
            {
                launchCropEditor(position);
            }
            return true;
        });
        menu.show();
    }

    /**
     * KHANDAQ (Khandaq Testers 8264): draw and write on the current photo. What is drawn comes back as a new
     * JPEG in the cache, as a crop does, and takes the page's place; the photo picked is never written.
     */
    private void launchMarkupEditor(final int position)
    {
        if (uris == null || position < 0 || position >= uris.size())
        {
            return;
        }
        final Uri source = uris.get(position);
        if (MediaSendPreviewHelper.isVideoUri(this, source))
        {
            return;
        }
        try
        {
            editingPosition = position;
            final java.io.File dest = new java.io.File(getCacheDir(),
                    "edit_markup_" + position + "_" + System.nanoTime() + ".jpg");
            final Intent markup = new Intent(this, PhotoMarkupActivity.class);
            markup.setData(source);
            markup.putExtra(PhotoMarkupActivity.EXTRA_OUTPUT_PATH, dest.getAbsolutePath());
            startActivityForResult(markup, REQUEST_MARKUP);
        }
        catch (Exception e)
        {
            editingPosition = -1;
            Log.i(TAG, "launchMarkupEditor:EE:" + e.getClass().getSimpleName());
            sayEditFailed();
        }
    }

    // KHANDAQ (#7): open uCrop (free crop + rotate/scale gestures) on the current photo; the result
    // returns to onActivityResult as UCrop.REQUEST_CROP and replaces that page's uri in place.
    private void launchCropEditor(final int position)
    {
        if (uris == null || position < 0 || position >= uris.size())
        {
            return;
        }
        final Uri source = uris.get(position);
        if (MediaSendPreviewHelper.isVideoUri(this, source))
        {
            return;
        }
        try
        {
            editingPosition = position;
            final Uri dest = Uri.fromFile(new java.io.File(getCacheDir(),
                    "edit_crop_" + position + "_" + System.nanoTime() + ".jpg"));
            final com.yalantis.ucrop.UCrop.Options options = new com.yalantis.ucrop.UCrop.Options();
            options.setToolbarColor(getResources().getColor(R.color.colorPrimaryDark));
            options.setStatusBarColor(getResources().getColor(R.color.colorPrimaryDark));
            options.setActiveControlsWidgetColor(AirUi.cropActiveControls(this));
            // The title, X and check of its bar in the ink of media screens, not uCrop's black (CropBarInkTest).
            options.setToolbarWidgetColor(AirUi.color(this, R.color.kq_fixed_white));
            options.setFreeStyleCropEnabled(true); // any aspect ratio; rotate/scale gestures on by default
            options.setCompressionFormat(Bitmap.CompressFormat.JPEG);
            options.setCompressionQuality(90);
            final Intent crop = com.yalantis.ucrop.UCrop.of(source, dest)
                    .withMaxResultSize(2560, 2560)
                    .withOptions(options)
                    .getIntent(this);
            // Clear of the system bars, which uCrop's own screen is not on Android 15 and later.
            crop.setClass(this, PhotoCropActivity.class);
            startActivityForResult(crop, com.yalantis.ucrop.UCrop.REQUEST_CROP);
        }
        catch (Exception e)
        {
            editingPosition = -1;
            e.printStackTrace();
            // The editor did not open: said as a failed edit, where the edit button is.
            sayEditFailed();
        }
    }

    /**
     * E21: an edit that failed is said at the top bar, next to the edit button, on the counter's plate,
     * instead of in a toast; the counter comes back after the notice, as long as the words under a field
     * stay (accessibility A-05: or the longer time someone asked the system for).
     */
    private void sayEditFailed()
    {
        if (counterView == null || isFinishing())
        {
            return;
        }
        counterView.removeCallbacks(restoreCounter);
        final String words = getString(R.string.media_send_edit_failed);
        // APP-13 a1: the plate's change to the words is held back until it says them (as AirUi.sayOnLine), else its
        // text goes out to a screen reader too, a moment before the words: two changes, the words said twice.
        counterSpoken.hold();
        counterView.setText(words);
        counterView.setVisibility(View.VISIBLE);
        // Said by the plate that shows the words, once: the counter that comes back after them is not said.
        counterSpoken.say(words);
        counterView.postDelayed(restoreCounter, AirComposerNotice.stayMs(this, false));
    }

    private final Runnable restoreCounter = () -> {
        if (counterView == null || pager == null)
        {
            return;
        }
        if (uris != null && !uris.isEmpty())
        {
            updateCounter(pager.getCurrentItem());
        }
        else
        {
            counterView.setVisibility(View.GONE);
        }
    };

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ADD_MORE)
        {
            if (resultCode == Activity.RESULT_OK)
            {
                addPicked(data);
            }
            return;
        }
        if (requestCode == REQUEST_MARKUP)
        {
            final int pos = editingPosition;
            editingPosition = -1;
            if (resultCode == Activity.RESULT_OK)
            {
                replaceEdited(pos, (data == null) ? null
                        : IntentCompat.getParcelableExtra(data, PhotoMarkupActivity.EXTRA_OUTPUT_URI, Uri.class));
            }
            else if (data != null && data.getBooleanExtra(PhotoMarkupActivity.EXTRA_FAILED, false))
            {
                sayEditFailed();
            }
            return;
        }
        if (requestCode != com.yalantis.ucrop.UCrop.REQUEST_CROP)
        {
            return;
        }
        final int pos = editingPosition;
        editingPosition = -1;
        if (resultCode == Activity.RESULT_OK)
        {
            final Uri cropped = (data == null) ? null : com.yalantis.ucrop.UCrop.getOutput(data);
            replaceEdited(pos, cropped);
        }
        else if (data != null && com.yalantis.ucrop.UCrop.getError(data) != null)
        {
            sayEditFailed();
        }
    }

    /**
     * KHANDAQ (MED-25): the items of {@code uris} that were picked with File ({@code pickedAsFiles}) and are still
     * there: an edited page holds the edit's copy instead, and one added from the gallery was never among them.
     */
    static ArrayList<Uri> asFilesOf(final List<Uri> uris, @Nullable final List<Uri> pickedAsFiles)
    {
        final ArrayList<Uri> out = new ArrayList<>();
        if ((uris == null) || (pickedAsFiles == null))
        {
            return out;
        }
        for (final Uri uri : uris)
        {
            if ((uri != null) && pickedAsFiles.contains(uri))
            {
                out.add(uri);
            }
        }
        return out;
    }

    /** The page edited takes the edit's copy in place, the crop's or the drawing's. */
    private void replaceEdited(final int pos, final Uri edited)
    {
        if (edited != null && pos >= 0 && pos < uris.size())
        {
            uris.set(pos, edited);
            if (previewAdapter != null)
            {
                previewAdapter.notifyItemChanged(pos);
            }
            if (thumbAdapter != null)
            {
                thumbAdapter.notifyItemChanged(pos);
            }
            refreshAlbumBar();
        }
    }

    private void updateCounter(final int position)
    {
        counterView.setText(getString(R.string.media_send_counter_format, position + 1, uris.size()));
        // Accessibility A-14 (WCAG 2.5.7): the buttons at the sides of the strip follow the item on screen too.
        showMoves(earlierButton, laterButton, position, uris.size());
    }

    private interface ThumbClickListener
    {
        void onThumbClick(int position);
    }

    /** Accessibility A-14: the item at {@code from} moved to {@code to} by the action of its thumbnail. */
    private interface ThumbMoveListener
    {
        boolean onThumbMove(int from, int to, View thumb);
    }

    private static final class ThumbnailAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private static final int TYPE_THUMB = 0;
        /** KHANDAQ (Khandaq Testers 8265): the tile at the end, which adds more items. */
        private static final int TYPE_ADD = 1;
        /** The bind that only shows a length read late, without loading the picture again. */
        private static final Object PAYLOAD_LENGTH = new Object();
        /** Accessibility A-14: the bind of a place changed, the one on screen too: the views and focus stay. */
        static final Object PAYLOAD_PLACE = new Object();
        /** KHANDAQ (redesign v2, C05 preview): reads the lengths of the strip's videos, one at a time. */
        private static final ExecutorService LENGTHS = Executors.newSingleThreadExecutor(work -> {
            final Thread thread = new Thread(work, "media-send-length");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });

        private final Context context;
        /** The length of each video of the strip by its Uri, -1 where it could not be read; read once. */
        private final Map<String, Long> lengths = new ConcurrentHashMap<>();
        private final Set<String> reading = ConcurrentHashMap.newKeySet();
        private final List<Uri> items;
        private final ThumbClickListener listener;
        private final Runnable onAdd;
        private final ThumbMoveListener mover;
        private int selected;
        private boolean addShown;

        ThumbnailAdapter(final Context context, final List<Uri> items, final ThumbClickListener listener,
                         final Runnable onAdd, final ThumbMoveListener mover)
        {
            this.context = context;
            this.items = items;
            this.listener = listener;
            this.onAdd = onAdd;
            this.mover = mover;
        }

        /** The tile that adds more, after the items; gone once the send takes no more. */
        void setAddShown(final boolean shown)
        {
            if (shown == addShown)
            {
                return;
            }
            addShown = shown;
            if (shown)
            {
                notifyItemInserted(items.size());
            }
            else
            {
                notifyItemRemoved(items.size());
            }
        }

        @Override
        public int getItemViewType(final int position)
        {
            return (position >= items.size()) ? TYPE_ADD : TYPE_THUMB;
        }

        void setSelected(final int position)
        {
            final int prev = selected;
            selected = position;
            // Accessibility A-14: the ring and the state of the two, in the views they have.
            notifyItemChanged(prev, PAYLOAD_PLACE);
            notifyItemChanged(selected, PAYLOAD_PLACE);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType)
        {
            if (viewType == TYPE_ADD)
            {
                final View tile = LayoutInflater.from(parent.getContext()).inflate(
                        R.layout.item_media_send_preview_add, parent, false);
                tile.setOnClickListener(v ->
                {
                    if (onAdd != null)
                    {
                        onAdd.run();
                    }
                });
                return new AddHolder(tile);
            }
            final View view = LayoutInflater.from(parent.getContext()).inflate(
                    R.layout.item_media_send_preview_thumb, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder, int position)
        {
            if (!(viewHolder instanceof Holder))
            {
                return;
            }
            final Holder holder = (Holder) viewHolder;
            final Uri uri = items.get(position);
            final boolean isVideo = MediaSendPreviewHelper.isVideoUri(context, uri);
            holder.length.setVisibility(isVideo ? View.VISIBLE : View.GONE);
            showPlace(holder, position, isVideo);

            GlideApp.with(context).
                    load(uri).
                    diskCacheStrategy(DiskCacheStrategy.NONE).
                    skipMemoryCache(true).
                    centerCrop().
                    into(holder.image);

            holder.itemView.setOnClickListener(v ->
            {
                final int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION && listener != null)
                {
                    listener.onThumbClick(pos);
                }
            });
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder viewHolder, final int position,
                                     @NonNull final List<Object> payloads)
        {
            if ((payloads.contains(PAYLOAD_LENGTH) || payloads.contains(PAYLOAD_PLACE))
                && (viewHolder instanceof Holder) && (position < items.size()))
            {
                showPlace((Holder) viewHolder, position,
                          MediaSendPreviewHelper.isVideoUri(context, items.get(position)));
                return;
            }
            super.onBindViewHolder(viewHolder, position, payloads);
        }

        /**
         * The ring of the one on screen, a video's length, and the words of the thumbnail at {@code position}: the
         * bind but the picture, which a length read late and a place changed take too.
         */
        private void showPlace(final Holder holder, final int position, final boolean isVideo)
        {
            holder.selectedOverlay.setVisibility(position == selected ? View.VISIBLE : View.GONE);
            if (isVideo)
            {
                showLength(holder, position);
            }
            else
            {
                describe(holder, position, context.getString(R.string.media_label_photo));
            }
        }

        /**
         * Accessibility A-14: what TalkBack hears of a thumbnail, its kind, a video's length once read, then its
         * place in the strip ("Photo, 2 of 5", "Video, 0:12, 2 of 5"); the one on screen is selected. Move earlier
         * and Move later move it, but past an end of the strip; a drag is for a finger.
         */
        private void describe(final Holder holder, final int position, final String kind)
        {
            final View view = holder.itemView;
            view.setContentDescription(MediaGridAdapter.cellWords(
                    kind, context.getString(R.string.album_strip_place, position + 1, items.size()),
                    SpokenJoin.of(context)));
            view.setSelected(position == selected);
            for (final int key : new int[]{R.id.media_preview_move_earlier, R.id.media_preview_move_later})
            {
                final Object was = view.getTag(key);
                if (was instanceof Integer)
                {
                    ViewCompat.removeAccessibilityAction(view, (Integer) was);
                    view.setTag(key, null);
                }
            }
            if (mover == null)
            {
                return;
            }
            if (movable(position, -1, items.size()))
            {
                view.setTag(R.id.media_preview_move_earlier, ViewCompat.addAccessibilityAction(
                        view, context.getString(R.string.album_move_earlier), (moved, arguments) -> move(holder, -1)));
            }
            if (movable(position, 1, items.size()))
            {
                view.setTag(R.id.media_preview_move_later, ViewCompat.addAccessibilityAction(
                        view, context.getString(R.string.album_move_later), (moved, arguments) -> move(holder, 1)));
            }
        }

        private boolean move(final Holder holder, final int step)
        {
            final int from = holder.getBindingAdapterPosition();
            return (from != RecyclerView.NO_POSITION) && movable(from, step, items.size())
                   && mover.onThumbMove(from, from + step, holder.itemView);
        }

        /**
         * KHANDAQ (redesign v2, C05 preview): a video's length on its plate, as an album's cell shows it; the play
         * glyph alone until it is read, off the main thread, once per item, and where the length does not fit the
         * tile (large text). TalkBack hears "Video", its length once known, then its place.
         */
        private void showLength(final Holder holder, final int position)
        {
            final Uri uri = items.get(position);
            final String key = uri.toString();
            final Long known = lengths.get(key);
            final String label = (known == null) ? null : MediaAlbum.videoLength(known);
            final TextView plate = holder.length;
            final int gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_2);
            final boolean shown = (label != null) && lengthFits(plate, label, gap, holder.itemView);
            plate.setText(shown ? label : null);
            // The glyph alone sits in the middle of its plate: no gap after it.
            plate.setCompoundDrawablePadding(shown ? gap : 0);
            describe(holder, position, MediaAlbumPlates.spoken(context.getString(R.string.media_label_video), label,
                                                               SpokenJoin.of(context)));
            if ((known != null) || !reading.add(key))
            {
                return;
            }
            final Context app = context.getApplicationContext();
            LENGTHS.execute(() -> {
                lengths.put(key, lengthOf(app, uri));
                if (!(context instanceof Activity))
                {
                    return;
                }
                final Activity activity = (Activity) context;
                activity.runOnUiThread(() -> {
                    final int at = items.indexOf(uri);
                    if (!activity.isFinishing() && (at >= 0))
                    {
                        notifyItemChanged(at, PAYLOAD_LENGTH);
                    }
                });
            });
        }

        /** Whether {@code label} with the play glyph fits on the plate inside the tile, as now measured. */
        private static boolean lengthFits(final TextView plate, final String label, final int gap, final View tile)
        {
            final Drawable glyph = plate.getCompoundDrawablesRelative()[0];
            final ViewGroup.LayoutParams at = plate.getLayoutParams();
            final int margins = (at instanceof ViewGroup.MarginLayoutParams)
                                ? ((ViewGroup.MarginLayoutParams) at).getMarginStart()
                                  + ((ViewGroup.MarginLayoutParams) at).getMarginEnd() : 0;
            final ViewGroup.LayoutParams tileAt = tile.getLayoutParams();
            final int tileWidth = (tileAt != null && tileAt.width > 0) ? tileAt.width : tile.getWidth();
            return MediaSendPreviewHelper.lengthPlateFits(plate.getPaint().measureText(label),
                                                          (glyph == null) ? 0 : glyph.getIntrinsicWidth(), gap,
                                                          plate.getPaddingStart() + plate.getPaddingEnd(), margins,
                                                          tileWidth);
        }

        /** The length of the video at {@code uri} in milliseconds, -1 when it cannot be read; reads the file. */
        private static long lengthOf(final Context context, final Uri uri)
        {
            final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try
            {
                retriever.setDataSource(context, uri);
                final String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                return (duration == null) ? -1L : Long.parseLong(duration.trim());
            }
            catch (Exception e)
            {
                Log.i(TAG, "length:EE:" + e.getClass().getSimpleName());
                return -1L;
            }
            finally
            {
                try
                {
                    retriever.release();
                }
                catch (Exception ignored)
                {
                }
            }
        }

        @Override
        public int getItemCount()
        {
            return items.size() + (addShown ? 1 : 0);
        }

        static final class AddHolder extends RecyclerView.ViewHolder
        {
            AddHolder(final View itemView)
            {
                super(itemView);
            }
        }

        static final class Holder extends RecyclerView.ViewHolder
        {
            final ImageView image;
            final View selectedOverlay;
            /** KHANDAQ (redesign v2, C05 preview): a video's length on its plate, in place of a play glyph. */
            final TextView length;

            Holder(final View itemView)
            {
                super(itemView);
                image = itemView.findViewById(R.id.media_preview_thumb_image);
                selectedOverlay = itemView.findViewById(R.id.media_preview_thumb_selected);
                length = itemView.findViewById(R.id.media_preview_thumb_length);
                // The tile's rounded corners clip its picture and its ring (air_bg_media_thumb).
                itemView.setClipToOutline(true);
            }
        }
    }

    private static final class PreviewAdapter extends RecyclerView.Adapter<PreviewAdapter.Holder>
    {
        private final MediaSendPreviewActivity context;
        private final List<Uri> items;

        PreviewAdapter(final MediaSendPreviewActivity context, final List<Uri> items)
        {
            this.context = context;
            this.items = items;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType)
        {
            final View view = LayoutInflater.from(parent.getContext()).inflate(
                    R.layout.item_media_send_preview_page, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position)
        {
            final Uri uri = items.get(position);
            final boolean isVideo = MediaSendPreviewHelper.isVideoUri(context, uri);

            holder.photoView.setVisibility(View.GONE);
            holder.videoFrame.setVisibility(View.GONE);
            holder.videoIcon.setVisibility(View.GONE);

            if (isVideo)
            {
                holder.videoFrame.setVisibility(View.VISIBLE);
                holder.videoIcon.setVisibility(View.VISIBLE);
                holder.videoFrame.setImageResource(R.drawable.round_loading_animation);
                bindVideoFrame(context, uri, holder.videoFrame);
                // KHANDAQ (task 35a): a touch on the frame or on its Play plays the video, the keyboard kept as it is.
                final View.OnClickListener play = v -> context.play(uri);
                holder.videoFrame.setOnClickListener(play);
                holder.videoIcon.setOnClickListener(play);
            }
            else
            {
                holder.photoView.setVisibility(View.VISIBLE);
                GlideApp.with(context).
                        load(uri).
                        diskCacheStrategy(DiskCacheStrategy.NONE).
                        skipMemoryCache(true).
                        into(holder.photoView);
            }
        }

        @Override
        public int getItemCount()
        {
            return items.size();
        }

        static void bindVideoFrame(final Context context, final Uri uri, final ImageView target)
        {
            new Thread()
            {
                @Override
                public void run()
                {
                    Bitmap frame = null;
                    MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                    try
                    {
                        retriever.setDataSource(context, uri);
                        frame = retriever.getFrameAtTime(0);
                    }
                    catch (Exception ignored)
                    {
                    }
                    finally
                    {
                        try
                        {
                            retriever.release();
                        }
                        catch (Exception ignored)
                        {
                        }
                    }

                    final Bitmap frameFinal = frame;
                    if (!(context instanceof Activity))
                    {
                        return;
                    }

                    ((Activity) context).runOnUiThread(() ->
                    {
                        if (frameFinal != null)
                        {
                            target.setImageBitmap(frameFinal);
                        }
                        else
                        {
                            // KHANDAQ (0.2.56): no frame came; the loading spinner goes, or it would say it still comes.
                            target.setImageDrawable(null);
                            target.setBackgroundColor(Color.DKGRAY);
                        }
                    });
                }
            }.start();
        }

        static final class Holder extends RecyclerView.ViewHolder
        {
            final PhotoView photoView;
            final ImageView videoFrame;
            final ImageView videoIcon;

            Holder(final View itemView)
            {
                super(itemView);
                photoView = itemView.findViewById(R.id.media_preview_photo);
                videoFrame = itemView.findViewById(R.id.media_preview_video_frame);
                videoIcon = itemView.findViewById(R.id.media_preview_video_icon);
                // TalkBack reads "Play video, button"; the frame around it is the same touch for the eye only.
                AirUi.markAsButton(videoIcon);
            }
        }
    }
}
