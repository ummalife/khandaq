package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

import java.util.Set;

/**
 * KHANDAQ (redesign v2, C06; New group): a contact to invite: the tile of a row, the name, the presence or what the
 * invitation waits for under it, and the round mark to choose them. KHANDAQ (PRS-01, docs/DESIGN-online-badge.md
 * sections 3 and 4): the online dot on the tile, and "online" in live; the row follows the contact's presence in its
 * place while the screen shows, and is drawn again only when that changed. KHANDAQ (PRS-02): somebody whose presence
 * shows approximately has no dot and the approximate words, with nothing said of what the invitation waits for.
 */
final class AirInviteRow
{
    final LinearLayout view;
    final AirTileView tile;
    private final Context context;
    private final AirGroupModel.InviteCandidate candidate;
    private final TextView note;
    /** What the row says, null before it is drawn: the kind of its note, the approximate words, and the dot. */
    private AirGroupModel.InviteNote drawn = null;
    private AirPresence.Word word = null;
    private boolean online = false;

    /** {@code chosen}: the keys of the contacts chosen on the screen; a tap changes it and then runs {@code changed}. */
    AirInviteRow(final Context context, final AirGroupModel.InviteCandidate candidate, final Set<String> chosen,
                 final Runnable changed)
    {
        this.context = context;
        this.candidate = candidate;
        final Resources res = context.getResources();
        final boolean enabled = candidate.canInvite();
        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_10);
        view.setPaddingRelative(side, vertical, side, vertical);
        view.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android));

        tile = new AirTileView(context);
        tile.bind(AirTileView.Kind.PERSON, candidate.name, AirModel.Tone.index(candidate.publicKey));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Redesign v2: the tile of a row, 44 (tile-row), as the kit's contact to invite.
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        view.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body,
                                                enabled ? R.color.kq_ink : R.color.kq_ink_3);
        name.setText(candidate.name);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name, AirScreenKit.matchWidth());
        note = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        final LinearLayout.LayoutParams noteParams = AirScreenKit.matchWidth();
        noteParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        texts.addView(note, noteParams);
        final LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        textsParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_12));
        view.addView(texts, textsParams);

        // One who cannot be invited is read, not offered: the note says why.
        view.setFocusable(true);
        if (enabled)
        {
            final FrameLayout mark = new FrameLayout(context);
            final ImageView check = new ImageView(context);
            check.setImageResource(R.drawable.kq_ic_check);
            ImageViewCompat.setImageTintList(check, ColorStateList.valueOf(AirUi.color(context, R.color.kq_on_ink)));
            final int checkSize = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
            mark.addView(check, new FrameLayout.LayoutParams(checkSize, checkSize, Gravity.CENTER));
            final int markSize = res.getDimensionPixelSize(R.dimen.kq_size_icon);
            view.addView(mark, new LinearLayout.LayoutParams(markSize, markSize));
            applyMark(mark, chosen.contains(candidate.publicKey));

            view.setClickable(true);
            view.setOnClickListener(v -> {
                if (!chosen.remove(candidate.publicKey))
                {
                    chosen.add(candidate.publicKey);
                }
                applyMark(mark, chosen.contains(candidate.publicKey));
                changed.run();
                // KHANDAQ (GRP-01): a row tapped where the bar or the header cuts it comes whole into sight.
                v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), true);
            });
            ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                              @NonNull final AccessibilityNodeInfoCompat info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(CheckBox.class.getName());
                    info.setCheckable(true);
                    info.setChecked(chosen.contains(candidate.publicKey));
                }
            });
        }
    }

    /** The presence known now. True when it changed what the row says, and the row was drawn. */
    boolean show(final AirContactReach reach)
    {
        final AirModel.Reach now = reach.now(candidate.publicKey, candidate.reach);
        final AirGroupModel.InviteNote kind = AirGroupModel.InviteNote.of(candidate.withReach(now));
        final boolean dot = now.showsOnline();
        if (drawn == kind && word == now.word() && online == dot)
        {
            return false;
        }
        // The first time the dot is there at once; on a row that stood already it comes and goes with its fade.
        tile.setPresence(dot, AirAdapter.rowGround(context, false), drawn != null);
        drawn = kind;
        word = now.word();
        online = dot;
        final String words = noteText(kind);
        // Empty for somebody approximate while our own node is not online: the row keeps its height.
        note.setText(words);
        note.setTextColor(AirUi.color(context, kind == AirGroupModel.InviteNote.NONE ? R.color.kq_live
                                                                                      : R.color.kq_ink_3));
        final String comma = SpokenJoin.of(context).parts;
        String spoken = words.isEmpty() ? candidate.name : candidate.name + comma + words;
        if (dot && kind != AirGroupModel.InviteNote.NONE)
        {
            spoken += comma + context.getString(R.string.air_reach_live);
        }
        view.setContentDescription(spoken);
        return true;
    }

    /** Under the name: why they are not offered, that the invitation waits for them, "online", or approximately. */
    private String noteText(final AirGroupModel.InviteNote kind)
    {
        switch (kind)
        {
            case ALREADY_MEMBER:
                return context.getString(R.string.air_invite_already_member);
            case WHEN_ONLINE:
                return context.getString(R.string.air_invite_when_online);
            case APPROXIMATE:
                return word == null ? "" : context.getString(word.text);
            case NONE:
            default:
                return context.getString(R.string.air_reach_live);
        }
    }

    /** The round mark of a contact: an outline, or filled in ink with the check while chosen. */
    private void applyMark(final FrameLayout mark, final boolean isChosen)
    {
        final GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_strong),
                       AirUi.color(context, isChosen ? R.color.kq_ink : R.color.kq_line_strong));
        ring.setColor(isChosen ? AirUi.color(context, R.color.kq_ink) : Color.TRANSPARENT);
        mark.setBackground(ring);
        mark.getChildAt(0).setVisibility(isChosen ? View.VISIBLE : View.INVISIBLE);
    }
}
