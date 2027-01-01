package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DimenRes;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (inbox #172, 21.12.2026; design/DESIGN.md, "Who reacted"): in a group, the faces of the members who gave a
 * reaction, on its chip after the emoji in place of the count, while three at most gave it. The kit's faces
 * (AirTileView, drawn as the rule of the tiles has them; your photo where you set one, task 60; the photo of the
 * contact behind a member where there is one) as high as a small icon, so the chip stays as high as it was; each
 * one after the first 4 under the one before it, with a ring of the chip's own ground cut around the one on top;
 * you first, then the others in the order they reacted. Four or more members: the chip keeps its count and shows no
 * faces. A person's chat never shows faces (ChatReactionsUiHelper.bind_reactions_row without a group).
 */
final class AirReactionFaces extends ViewGroup
{
    /** The most faces a chip shows; a chip given by more members shows its count. */
    static final int MOST = 3;

    private final int side;
    /** How far each face stands after the one before it: its side less the 4 they share. */
    private final int step;
    private final float ring;
    private final float cornerRatio;
    private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF hole = new RectF();

    AirReactionFaces(final Context context)
    {
        this(context, R.dimen.kq_size_icon_small);
    }

    /** KHANDAQ (MSG-46): faces {@code sideRes} square, as the line of reactions at the bottom of a menu draws them. */
    AirReactionFaces(final Context context, @DimenRes final int sideRes)
    {
        super(context);
        final Resources res = context.getResources();
        side = res.getDimensionPixelSize(sideRes);
        step = side - res.getDimensionPixelSize(R.dimen.kq_space_4);
        ring = res.getDimension(R.dimen.kq_stroke_strong);
        cornerRatio = ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    /** Whether a chip given by {@code count} members shows their faces: in a group ({@code groupId}), three at most. */
    static boolean shows(@Nullable final String groupId, final int count)
    {
        return groupId != null && !groupId.isEmpty() && count >= 1 && count <= MOST;
    }

    /**
     * The members whose faces a chip shows, out of those who gave it ({@code actors}, in the order they reacted, ours as
     * HelperMessageReaction.OWN_MARKER): you first, then the others in their order, three at most.
     */
    static List<String> facesOf(final List<String> actors)
    {
        final List<String> faces = new ArrayList<>();
        if (actors.contains(HelperMessageReaction.OWN_MARKER))
        {
            faces.add(HelperMessageReaction.OWN_MARKER);
        }
        for (final String actor : actors)
        {
            if (faces.size() >= MOST)
            {
                break;
            }
            if (actor != null && !actor.isEmpty() && !faces.contains(actor))
            {
                faces.add(actor);
            }
        }
        return faces;
    }

    /**
     * What TalkBack hears for a chip with faces: its emoji and who gave it, in the order of the faces ({@code names},
     * "You" for ours), as one sentence of the chip, by the separator of the language ({@code join}).
     */
    static String spoken(final String emoji, final List<String> names, final SpokenJoin join)
    {
        final StringBuilder sentence = new StringBuilder(emoji);
        for (final String name : names)
        {
            sentence.append(join.parts).append(AirTranscript.spokenName(name));
        }
        return sentence.toString();
    }

    /**
     * The chip of a group's reaction that shows faces: {@code words}, the chip as AirTranscript.styleReactionChip
     * dressed it with the emoji alone, and the faces of {@code faces} ({@link #facesOf}) after it; TalkBack hears the
     * emoji and the names ({@link #spoken}).
     */
    static LinearLayout chip(final TextView words, final String groupId, final String emoji, final List<String> faces)
    {
        final AirReactionFaces row = new AirReactionFaces(words.getContext());
        final List<String> names = row.show(groupId, faces);
        final LinearLayout chip = hold(words, row);
        chip.setContentDescription(spoken(emoji, names, SpokenJoin.of(words.getContext())));
        return chip;
    }

    /**
     * The chip that holds {@code words} and {@code faces}, 4 apart: the ground, the padding and the mark of ours move
     * from the words to it, so that AirReactionsLayout grounds it as any chip; it stays as high as a chip of words
     * alone, the faces (16) being lower than the line of the words (kq_line_caption).
     */
    static LinearLayout hold(final TextView words, final View faces)
    {
        final Context context = words.getContext();
        final LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        // The words drop the ground first: a drawable has one view to draw it at a time.
        final Drawable ground = words.getBackground();
        words.setBackground(null);
        chip.setBackground(ground);
        chip.setPaddingRelative(words.getPaddingStart(), words.getPaddingTop(), words.getPaddingEnd(),
                                words.getPaddingBottom());
        words.setPaddingRelative(0, 0, 0, 0);
        chip.setTag(R.id.air_reaction_own, words.getTag(R.id.air_reaction_own));
        words.setTag(R.id.air_reaction_own, null);
        words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.addView(words, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        final LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                                                                           LayoutParams.WRAP_CONTENT);
        at.setMarginStart(context.getResources().getDimensionPixelSize(R.dimen.kq_space_4));
        chip.addView(faces, at);
        return chip;
    }

    /** The faces of {@code faces} in a group, in their order; returns their names as TalkBack says them. */
    List<String> show(final String groupId, final List<String> faces)
    {
        removeAllViews();
        final List<String> names = new ArrayList<>();
        final Context context = getContext();
        for (final String key : faces)
        {
            final AirTileView tile = new AirTileView(context);
            if (HelperMessageReaction.OWN_MARKER.equals(key))
            {
                tile.bind(AirTileView.Kind.ME, AirReactionWho.ownName(), 0);
                // KHANDAQ (task 60): your photo over your tile where you set one.
                ChatBubbleUiHelper.show_own_photo(tile);
                names.add(context.getString(R.string.air_you));
            }
            else
            {
                final String name = AirReactionWho.memberName(groupId, key);
                tile.bind(AirTileView.Kind.PERSON, name, AirModel.Tone.index(key));
                ChatBubbleUiHelper.show_member_photo(tile, AirMemberContacts.photoOf(groupId, key));
                names.add(name);
            }
            addView(tile, new LayoutParams(side, side));
        }
        return names;
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int count = getChildCount();
        final int exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        for (int i = 0; i < count; i++)
        {
            getChildAt(i).measure(exact, exact);
        }
        setMeasuredDimension(count == 0 ? 0 : side + (count - 1) * step, count == 0 ? 0 : side);
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        final int width = r - l;
        for (int i = 0; i < getChildCount(); i++)
        {
            final int start = i * step;
            final int left = rtl ? width - start - side : start;
            getChildAt(i).layout(left, 0, left + side, side);
        }
    }

    /**
     * The first face on top: the faces are drawn from the last to the first, each one over the one after it with the
     * ring around it cut out of what is drawn already, so the chip's ground shows through it whatever its colour.
     */
    @Override
    protected void dispatchDraw(final Canvas canvas)
    {
        final int count = getChildCount();
        if (count < 2)
        {
            super.dispatchDraw(canvas);
            return;
        }
        final int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        final long time = getDrawingTime();
        final float radius = side * cornerRatio + ring;
        for (int i = count - 1; i >= 0; i--)
        {
            final View face = getChildAt(i);
            if (i < count - 1)
            {
                hole.set(face.getLeft() - ring, face.getTop() - ring, face.getRight() + ring, face.getBottom() + ring);
                canvas.drawRoundRect(hole, radius, radius, cut);
            }
            drawChild(canvas, face, time);
        }
        canvas.restoreToCount(layer);
    }
}
