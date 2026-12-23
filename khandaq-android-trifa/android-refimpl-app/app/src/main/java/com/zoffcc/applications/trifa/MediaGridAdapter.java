package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * KHANDAQ (Figma attachments 2031:13703): grid of recent device media in the attach bottom sheet.
 * Tap a thumbnail body = quick single send (onPick). Tap the corner circle (or any thumbnail once a
 * selection exists) = toggle multi-select; the sheet shows a "Send (N)" button to send them all.
 * <p>
 * KHANDAQ (accessibility A-08, 23.12.2026): TalkBack hears each cell by its kind and its place in the row ("Photo, 3 of
 * 60"), whether it is chosen, and what a double tap does: Send while nothing is chosen, then Select or Deselect. The
 * action Select starts a choice without sending; the corner circle is for a finger alone. A cell chosen or no longer
 * chosen keeps its view, and so TalkBack's focus.
 */
class MediaGridAdapter extends RecyclerView.Adapter<MediaGridAdapter.VH>
{
    /** The bind that shows only what is chosen: the cells keep their views (accessibility A-08). */
    private static final Object PAYLOAD_CHOICE = new Object();

    interface OnPick
    {
        void onPick(Uri uri);
    }

    interface OnSelectionChanged
    {
        void onSelectionChanged(List<Uri> selected);
    }

    private final List<Uri> items;
    private final OnPick pickCallback;
    private final OnSelectionChanged selectionCallback;
    private final LinkedHashSet<Uri> selected = new LinkedHashSet<>();

    // KHANDAQ (perf): these three icon-font drawables have fixed content — build once and reuse across
    // all grid cells instead of allocating a fresh IconicsDrawable (+ color lookup) on every bind.
    private IconicsDrawable videoBadgeIcon;
    private IconicsDrawable selectCheckedIcon;
    private IconicsDrawable selectUncheckedIcon;

    /** KHANDAQ (redesign v2, C05): the kit's media gap between the thumbnails, put on the list this grid fills. */
    private MediaGridGaps gaps;

    MediaGridAdapter(final List<Uri> items, final OnPick pickCallback, final OnSelectionChanged selectionCallback)
    {
        this.items = items;
        this.pickCallback = pickCallback;
        this.selectionCallback = selectionCallback;
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull final RecyclerView list)
    {
        super.onAttachedToRecyclerView(list);
        if (gaps == null)
        {
            gaps = new MediaGridGaps(list.getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap));
        }
        list.removeItemDecoration(gaps);
        list.addItemDecoration(gaps);
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull final RecyclerView list)
    {
        if (gaps != null)
        {
            list.removeItemDecoration(gaps);
        }
        super.onDetachedFromRecyclerView(list);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType)
    {
        final View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_media_grid, parent, false);
        final VH vh = new VH(v);
        // KHANDAQ (perf): attach the two click listeners once per ViewHolder here instead of allocating
        // fresh lambdas on every bind; resolve the row lazily via the binding adapter position.
        vh.select.setOnClickListener(view ->
        {
            final int pos = vh.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION)
            {
                toggle(view.getContext(), items.get(pos));
            }
        });
        vh.itemView.setOnClickListener(view ->
        {
            final int pos = vh.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION)
            {
                return;
            }
            final Uri uri = items.get(pos);
            if (!selected.isEmpty())
            {
                toggle(view.getContext(), uri);
            }
            else if (pickCallback != null && uri != null)
            {
                pickCallback.onPick(uri);
            }
        });
        return vh;
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position)
    {
        final Uri uri = items.get(position);
        if (videoBadgeIcon == null)
        {
            final Context ctx = h.itemView.getContext().getApplicationContext();
            // KHANDAQ (task 16, APP-01): the chosen mark in the accent of the palette in force, read in the sheet's
            // own (the activity's) context; the application's holds no palette.
            final int accent = AirUi.color(h.itemView.getContext(), R.color.kq_accent);
            videoBadgeIcon = new IconicsDrawable(ctx).icon(GoogleMaterial.Icon.gmd_videocam)
                    .color(Color.WHITE).sizeDp(16);
            selectCheckedIcon = new IconicsDrawable(ctx).icon(GoogleMaterial.Icon.gmd_check_circle)
                    .color(accent).sizeDp(24);
            selectUncheckedIcon = new IconicsDrawable(ctx).icon(GoogleMaterial.Icon.gmd_radio_button_unchecked)
                    .color(Color.WHITE).sizeDp(24);
        }
        try
        {
            GlideApp.with(h.thumb.getContext())
                    .load(uri)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .into(h.thumb);
        }
        catch (Exception ignored)
        {
        }

        final boolean isVideo = (uri != null) && uri.toString().contains("/video");
        if (isVideo)
        {
            h.videoBadge.setImageDrawable(videoBadgeIcon);
            h.videoBadge.setVisibility(View.VISIBLE);
        }
        else
        {
            h.videoBadge.setVisibility(View.GONE);
        }
        final Context context = h.itemView.getContext();
        h.itemView.setContentDescription(cellWords(
                context.getString(isVideo ? R.string.media_label_video : R.string.media_label_photo),
                context.getString(R.string.album_grid_place, position + 1, getItemCount()), SpokenJoin.of(context)));
        showChoice(h, uri);
    }

    @Override
    public void onBindViewHolder(@NonNull final VH h, final int position, @NonNull final List<Object> payloads)
    {
        if (payloads.contains(PAYLOAD_CHOICE) && (position < getItemCount()))
        {
            showChoice(h, items.get(position));
            return;
        }
        super.onBindViewHolder(h, position, payloads);
    }

    /** What TalkBack hears of a cell: its kind, then its place in the row ("Photo, 3 of 60"; accessibility A-08). */
    static String cellWords(final String kind, final String place, final SpokenJoin join)
    {
        return kind + join.parts + place;
    }

    /**
     * The words of a double tap on a cell: Send while nothing is chosen, as a tap sends the cell at once, then Select
     * for a cell not chosen and Deselect for one chosen (accessibility A-08).
     */
    static int clickWords(final boolean choosing, final boolean isSelected)
    {
        if (!choosing)
        {
            return R.string.air_compose_send;
        }
        return isSelected ? R.string.album_deselect : R.string.album_select;
    }

    /**
     * Whether the cell is chosen, by its mark, its picture and its state, and what a double tap does on it: Send while
     * nothing is chosen (a tap sends at once), then Select or Deselect, with the action Select while nothing is.
     */
    private void showChoice(final VH h, final Uri uri)
    {
        final boolean isSelected = selected.contains(uri);
        h.select.setImageDrawable(isSelected ? selectCheckedIcon : selectUncheckedIcon);
        h.thumb.setAlpha(isSelected ? 0.6f : 1f);
        h.itemView.setSelected(isSelected);
        final Context context = h.itemView.getContext();
        final boolean choosing = !selected.isEmpty();
        ViewCompat.replaceAccessibilityAction(h.itemView, AccessibilityActionCompat.ACTION_CLICK,
                                              context.getString(clickWords(choosing, isSelected)), null);
        final Object was = h.itemView.getTag(R.id.media_grid_select);
        if (was instanceof Integer)
        {
            ViewCompat.removeAccessibilityAction(h.itemView, (Integer) was);
            h.itemView.setTag(R.id.media_grid_select, null);
        }
        if (!choosing)
        {
            h.itemView.setTag(R.id.media_grid_select, ViewCompat.addAccessibilityAction(
                    h.itemView, context.getString(R.string.album_select), (view, arguments) -> {
                        final int pos = h.getBindingAdapterPosition();
                        if (pos == RecyclerView.NO_POSITION)
                        {
                            return false;
                        }
                        toggle(view.getContext(), items.get(pos));
                        return true;
                    }));
        }
    }

    private void toggle(final Context context, final Uri uri)
    {
        if (uri == null)
        {
            return;
        }
        if (selected.contains(uri))
        {
            selected.remove(uri);
        }
        else if (selected.size() >= MediaAlbum.MAX_COUNT)
        {
            // KHANDAQ (owner task 4): one send takes up to 20 photos and videos (DESIGN-media-albums.md 1.1).
            android.widget.Toast.makeText(context, R.string.album_too_many, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        else
        {
            selected.add(uri);
        }
        // Accessibility A-08: every cell shows the choice, and what a double tap does now, in the view it has.
        notifyItemRangeChanged(0, getItemCount(), PAYLOAD_CHOICE);
        if (selectionCallback != null)
        {
            selectionCallback.onSelectionChanged(new ArrayList<>(selected));
        }
    }

    @Override
    public int getItemCount()
    {
        return items != null ? items.size() : 0;
    }

    static class VH extends RecyclerView.ViewHolder
    {
        final ImageView thumb;
        final ImageView videoBadge;
        final ImageView select;

        VH(@NonNull View itemView)
        {
            super(itemView);
            thumb = itemView.findViewById(R.id.media_grid_thumb);
            videoBadge = itemView.findViewById(R.id.media_grid_video_badge);
            select = itemView.findViewById(R.id.media_grid_select);
        }
    }
}
