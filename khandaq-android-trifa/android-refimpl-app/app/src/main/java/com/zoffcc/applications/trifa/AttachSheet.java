package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (tester 23.11): the attach sheet of a chat or a group opens whole. As a plain BottomSheetDialog it opened at
 * its peek height, and on a short phone or with large text the foot of the sheet stayed below the screen until the
 * sheet was dragged up. Dragging it down still closes it.
 */
final class AttachSheet
{
    /** KHANDAQ (redesign v2, C04; W2): the cells of the row of recent media across, as the kit's .mm-grid. */
    static final int RECENT_ACROSS = 3;

    private AttachSheet()
    {
    }

    /**
     * KHANDAQ (tester 26.11): the attach sheet takes the theme of the create sheet, whose sheet container is
     * transparent. On the default bottom sheet theme the container under bottomsheet_attach is square and filled,
     * and in the dark theme it showed white behind the sheet's rounded top corners.
     */
    static BottomSheetDialog create(final Context context)
    {
        final Activity screen = AirSheet.activityOf(context);
        final BottomSheetDialog sheet = new BottomSheetDialog(context, R.style.ThemeOverlay_KQ_Air_Sheet)
        {
            /**
             * KHANDAQ (task 38): it goes with its chat as an AirSheet goes with its screen. A chat made again with the
             * sheet up (at another font size, theme or language) left it up, and Android logged WindowLeaked.
             */
            private final AirSheet.ClosesWithScreen withScreen = new AirSheet.ClosesWithScreen(this, screen);

            // KHANDAQ (task 38): Esc of a hardware keyboard closes it as Back does (AirSheet.escapeIsBack).
            @Override
            public boolean onKeyUp(final int keyCode, @NonNull final KeyEvent event)
            {
                return AirSheet.escapeIsBack(this, keyCode, event) || super.onKeyUp(keyCode, event);
            }

            @Override
            protected void onStart()
            {
                super.onStart();
                withScreen.follow(true);
            }

            @Override
            protected void onStop()
            {
                withScreen.follow(false);
                super.onStop();
            }
        };
        // KHANDAQ (task 18, A12b): Block screenshots covers the sheet as the screen under it.
        ScreenshotGuard.mark(sheet);
        return sheet;
    }

    /**
     * KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): the items of the sheet are Gallery, Camera, Video, File and
     * Location, in this order (bottomsheet_attach.xml); Camera and Video only where the device has a camera, as the
     * system's camera takes one kind at a time (ACTION_IMAGE_CAPTURE, ACTION_VIDEO_CAPTURE).
     */
    static void showCameraWhereThereIsOne(final Context context, final View content)
    {
        final int shown = hasCamera(context) ? View.VISIBLE : View.GONE;
        content.findViewById(R.id.attach_chip_camera).setVisibility(shown);
        content.findViewById(R.id.attach_chip_video).setVisibility(shown);
    }

    /**
     * KHANDAQ (redesign v2, C04, the kit's attachments): the options' glyphs, the kit's (images, camera, video,
     * file-text, map-pin), in the action colour on their round plate of the tint (bg_attach_chip_circle); the close at
     * the end of the title puts the sheet away, as a drag down does. What each option does is the screen's.
     */
    static void styleOptions(final Context context, final View content, final BottomSheetDialog sheet)
    {
        // The count of what is chosen, a live region of the sheet, tells nothing under a lock (SEC-01,
        // docs/DESIGN-spaces.md 7.1).
        final View count = content.findViewById(R.id.attach_selected_count);
        if (count != null)
        {
            SpokenOnce.quietUnderLock(count);
        }
        final ColorStateList accent = ColorStateList.valueOf(AirUi.color(context, R.color.kq_accent));
        final int[][] glyphs = {{R.id.attach_chip_gallery_icon, R.drawable.kq_ic_images},
                                {R.id.attach_chip_camera_icon, R.drawable.kq_ic_camera},
                                {R.id.attach_chip_video_icon, R.drawable.kq_ic_video},
                                {R.id.attach_chip_file_icon, R.drawable.kq_ic_file_text},
                                {R.id.attach_chip_location_icon, R.drawable.kq_ic_map_pin}};
        for (final int[] glyph : glyphs)
        {
            final ImageView icon = content.findViewById(glyph[0]);
            if (icon != null)
            {
                icon.setImageResource(glyph[1]);
                ImageViewCompat.setImageTintList(icon, accent);
            }
        }
        final View close = content.findViewById(R.id.attach_sheet_close);
        if (close != null)
        {
            close.setOnClickListener(v -> sheet.dismiss());
        }
    }

    /** The side of a square cell when a row {@code width} wide holds {@link #RECENT_ACROSS} of them {@code gap} apart. */
    static int cellSide(final int width, final int gap)
    {
        return Math.max(0, (width - (RECENT_ACROSS - 1) * gap) / RECENT_ACROSS);
    }

    /**
     * KHANDAQ (redesign v2, C04; W2): the recent media as the kit's row: {@link #RECENT_ACROSS} square cells across
     * (MediaGridGaps between them), one row in sight and the others under it, the row's outer corners rounded.
     */
    static GridLayoutManager recentRow(final Context context, final RecyclerView row)
    {
        final int gap = context.getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap);
        row.setClipToOutline(true);
        oneRowTall(row);
        return new GridLayoutManager(context, RECENT_ACROSS)
        {
            @Override
            public boolean checkLayoutParams(final RecyclerView.LayoutParams params)
            {
                // Each cell as tall as it is wide.
                final int side = cellSide(getWidth() - getPaddingLeft() - getPaddingRight(), gap);
                if (side > 0)
                {
                    params.height = side;
                }
                return super.checkLayoutParams(params);
            }
        };
    }

    /** Keeps {@code view} one cell tall for the width it is laid out in: the row, or the place it keeps while read. */
    static void oneRowTall(final View view)
    {
        final int gap = view.getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap);
        view.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            final int side = cellSide(right - left - v.getPaddingLeft() - v.getPaddingRight(), gap);
            final ViewGroup.LayoutParams params = v.getLayoutParams();
            if ((side > 0) && (params.height != side))
            {
                params.height = side;
                // Not within the layout that told it.
                v.post(() -> v.setLayoutParams(params));
            }
        });
    }

    /**
     * KHANDAQ (19.12.2026): keeps {@code view} at least one cell tall for the width it is laid out in, and taller where
     * its words need it: the tile "Show recent photos" is a square cell, and with large text it grows rather than
     * cutting its words.
     */
    static void atLeastOneRowTall(final View view)
    {
        final int gap = view.getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap);
        view.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            final int side = cellSide(right - left - v.getPaddingLeft() - v.getPaddingRight(), gap);
            if ((side > 0) && (v.getMinimumHeight() != side))
            {
                // Not within the layout that told it.
                v.post(() -> v.setMinimumHeight(side));
            }
        });
    }

    /**
     * KHANDAQ (redesign v2, C04; W2): what the title row says while photos are chosen: how many of the most an album
     * takes ("Chosen: 7 of 20") in the title's place, and "Send (7)" before the close, which keeps the chosen in its
     * tag; with none chosen, the title again. In reach over the row, and the sheet keeps its height (tester 23.11).
     */
    static void showChoice(final View content, final List<Uri> chosen)
    {
        final TextView title = content.findViewById(R.id.attach_sheet_title);
        final TextView count = content.findViewById(R.id.attach_selected_count);
        final TextView send = content.findViewById(R.id.attach_send_selected);
        final boolean some = (chosen != null) && !chosen.isEmpty();
        MediaSendPreviewHelper.showChosen(count, some ? chosen.size() : 0);
        if (title != null)
        {
            title.setVisibility(some ? View.GONE : View.VISIBLE);
        }
        if (send == null)
        {
            return;
        }
        if (some)
        {
            send.setText(content.getContext().getString(R.string.attach_send_selected, chosen.size()));
            send.setTag(new ArrayList<>(chosen));
            send.setVisibility(View.VISIBLE);
        }
        else
        {
            send.setVisibility(View.GONE);
            send.setTag(null);
        }
    }

    /**
     * KHANDAQ (19.12.2026): the row of recent media when the phone lets the app read its photos; else the tile "Show
     * recent photos" at the start of that row, which asks for them when tapped (RecentMediaAccess) and, once allowed,
     * gives way to the row at once. Nothing asks as the sheet opens; Gallery's own picker needs no permission.
     * {@code send} takes the photos and videos picked from the row.
     */
    static void offerRecent(final Activity activity, final BottomSheetDialog sheet, final View content,
                            final Consumer<List<Uri>> send)
    {
        final View offer = content.findViewById(R.id.attach_recent_offer);
        if (RecentMediaAccess.readable(activity))
        {
            offer.setVisibility(View.GONE);
            fillRecent(activity, sheet, content, send);
            return;
        }
        atLeastOneRowTall(offer);
        offer.setVisibility(View.VISIBLE);
        // Once: the answer to the question and the return from the phone's settings may both bring it.
        final Runnable reveal = () -> {
            if (sheet.isShowing() && (offer.getVisibility() == View.VISIBLE))
            {
                offer.setVisibility(View.GONE);
                fillRecent(activity, sheet, content, send);
            }
        };
        final View allow = content.findViewById(R.id.attach_recent_allow);
        allow.setContentDescription(activity.getString(R.string.air_attach_show_recent));
        AirUi.markAsButton(allow);
        allow.setOnClickListener(v -> RecentMediaAccess.tap(activity, reveal));
        // Back on the sheet from the app's page of the phone's settings with the photos allowed: the row, no new tap.
        offer.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
            if (hasFocus && RecentMediaAccess.readable(activity))
            {
                reveal.run();
            }
        });
    }

    /**
     * The recent media read off the main thread, a spinner in their place meanwhile (0.2.56: on a phone with a large
     * gallery the query held the sheet back), then the row: a tap sends one, the circle of a cell chooses it, and the
     * title row's Send sends the chosen. KHANDAQ (QA 20.12.2026): while Android 14 lets the app read only the photos
     * the person chose, the row starts with "Select more" (SelectMore), also when they chose none, which left no row
     * at all; after the answer the row is read again in its place, nothing chosen in it.
     */
    static void fillRecent(final Activity activity, final BottomSheetDialog sheet, final View content,
                           final Consumer<List<Uri>> send)
    {
        final RecyclerView grid = content.findViewById(R.id.attach_media_grid);
        final View sendSelected = content.findViewById(R.id.attach_send_selected);
        final View mediaLoading = content.findViewById(R.id.attach_media_loading);
        // The row read again after "Select more": the old one stays in sight until the new one replaces it.
        final boolean again = grid.getLayoutManager() != null;
        if (!again)
        {
            // KHANDAQ (redesign v2, W2): the place of the row, one cell tall.
            oneRowTall(mediaLoading);
            mediaLoading.setVisibility(View.VISIBLE);
        }
        final Context app = activity.getApplicationContext();
        new Thread(() -> {
            final ArrayList<Uri> recentMedia = MediaSendPreviewHelper.queryRecentMedia(app, 60);
            activity.runOnUiThread(() -> {
                mediaLoading.setVisibility(View.GONE);
                if (again)
                {
                    // A new row: nothing chosen in it.
                    showChoice(content, Collections.emptyList());
                }
                final boolean more = RecentMediaAccess.partial(activity);
                if ((recentMedia.isEmpty() && !more) || activity.isFinishing() || activity.isDestroyed())
                {
                    grid.setVisibility(View.GONE);
                    return;
                }
                if (!again)
                {
                    grid.setLayoutManager(recentRow(activity, grid));
                }
                final MediaGridAdapter media = new MediaGridAdapter(recentMedia, uri -> {
                    // A quick send of one (no choice made).
                    sheet.dismiss();
                    send.accept(Collections.singletonList(uri));
                }, chosen -> showChoice(content, chosen));
                if (more)
                {
                    final Runnable refill = () -> {
                        if (sheet.isShowing())
                        {
                            fillRecent(activity, sheet, content, send);
                        }
                    };
                    final SelectMore tile = new SelectMore(() -> RecentMediaAccess.selectMore(activity, refill));
                    grid.setAdapter(new ConcatAdapter(tile, media));
                }
                else
                {
                    grid.setAdapter(media);
                }
                sendSelected.setOnClickListener(v -> {
                    final Object tag = sendSelected.getTag();
                    if (tag instanceof List)
                    {
                        @SuppressWarnings("unchecked")
                        final List<Uri> chosen = (List<Uri>) tag;
                        if (!chosen.isEmpty())
                        {
                            sheet.dismiss();
                            send.accept(chosen);
                        }
                    }
                });
                grid.setVisibility(View.VISIBLE);
            });
        }, "attach-recent-media").start();
    }

    /**
     * KHANDAQ (QA 20.12.2026): the first cell of the row while Android 14 lets the app read only the photos the person
     * chose, "Select more" (item_media_more): a tap asks again (RecentMediaAccess.selectMore), and the system lets the
     * person choose more photos or let all be read. A cell as the others, its side set by the row (recentRow).
     */
    static final class SelectMore extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final Runnable tap;

        SelectMore(final Runnable tap)
        {
            this.tap = tap;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View tile = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_media_more, parent, false);
            AirUi.markAsButton(tile);
            tile.setOnClickListener(v -> tap.run());
            return new RecyclerView.ViewHolder(tile)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            // One cell that never changes.
        }

        @Override
        public int getItemCount()
        {
            return 1;
        }
    }

    static boolean hasCamera(final Context context)
    {
        try
        {
            return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);
        }
        catch (RuntimeException e)
        {
            // A package manager that cannot answer: the chips stay, as before.
            return true;
        }
    }

    static void showWhole(final BottomSheetDialog sheet)
    {
        final BottomSheetBehavior<FrameLayout> behavior = sheet.getBehavior();
        // Without the collapsed state a drag down goes from whole straight to closed.
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.show();
    }
}
