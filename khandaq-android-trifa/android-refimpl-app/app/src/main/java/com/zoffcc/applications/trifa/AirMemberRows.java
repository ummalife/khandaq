package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * KHANDAQ (redesign v2, C06; W4): the members of a group on their plate, the kit's .km-person: the tile of a row, the
 * name, the presence under it, the role at the end and the chevron on a member who opens something. KHANDAQ (PRS-01,
 * docs/DESIGN-online-badge.md sections 3 and 4): the online dot stands on the tile. The members are read every few
 * seconds while they show, so each row is kept by the member's key and drawn again only when what it says changed: one
 * member coming online changes one row, and only that row moves, to its place in the order of the list.
 */
final class AirMemberRows
{
    /** One member as the last read found them. */
    static final class Line
    {
        final AirGroupModel.Member member;
        /** KHANDAQ (inbox #81): the photo of the contact of ours behind the member; null for their initials. */
        @Nullable
        final ChatBubbleUiHelper.AvatarMeta photo;
        /** The online dot on the tile; never on yours. */
        final boolean dot;
        /** A tap opens the member's actions. Yours only says who you are. */
        final boolean opens;

        Line(final AirGroupModel.Member member, @Nullable final ChatBubbleUiHelper.AvatarMeta photo,
             final AirModel.NetworkState ownNode, final boolean inTox)
        {
            this.member = member;
            this.photo = photo;
            dot = AirPresence.dot(member.self ? AirPresence.Tile.OWN : AirPresence.Tile.MEMBER, member.online,
                                  AirConversationModel.nodeOnline(ownNode), member.approximate);
            opens = inTox && !member.self && !member.publicKey.isEmpty();
        }
    }

    final LinearLayout plate;
    private final Context context;
    private final Consumer<AirGroupModel.Member> open;
    private final Map<String, Row> rows = new HashMap<>();

    /** {@code open}: a tap or a long press on a member who {@link Line#opens}. */
    AirMemberRows(final Context context, final Consumer<AirGroupModel.Member> open)
    {
        this.context = context;
        this.open = open;
        plate = AirScreenKit.plate(context);
    }

    /** The members now, in this order. Returns how many rows were drawn. */
    int show(final List<Line> lines, final long nowMs)
    {
        final Map<String, Row> before = new HashMap<>(rows);
        rows.clear();
        final List<View> order = new ArrayList<>();
        for (final Line line : lines)
        {
            final String key = line.member.publicKey;
            if (!rows.containsKey(key))
            {
                final Row stood = before.get(key);
                final Row row = stood != null ? stood : new Row();
                rows.put(key, row);
                order.add(row.view);
            }
        }
        // In their places first: a row taken out of the plate would end the fade of its dot.
        arrange(plate, order);
        int drawn = 0;
        for (final Line line : lines)
        {
            drawn += rows.get(line.member.publicKey).show(line, nowMs) ? 1 : 0;
        }
        return drawn;
    }

    /** {@code order} as the children of {@code plate}, each view taken out only if its place is another one. */
    static void arrange(final LinearLayout plate, final List<View> order)
    {
        final Set<View> stay = new HashSet<>(order);
        for (int i = plate.getChildCount() - 1; i >= 0; i--)
        {
            if (!stay.contains(plate.getChildAt(i)))
            {
                plate.removeViewAt(i);
            }
        }
        for (int i = 0; i < order.size(); i++)
        {
            final View view = order.get(i);
            if (plate.getChildAt(i) == view)
            {
                continue;
            }
            if (plate.getChildAt(i + 1) == view)
            {
                // The one here goes further down, and is put there in its turn: those under it need not move.
                plate.removeViewAt(i);
                continue;
            }
            if (view.getParent() == plate)
            {
                plate.removeView(view);
            }
            plate.addView(view, i, AirScreenKit.matchWidth());
        }
    }

    private final class Row
    {
        private final LinearLayout view = new LinearLayout(context);
        private final AirTileView tile = new AirTileView(context);
        // Redesign v2: the name of a person in a row at 500 (person-name), the kit's .km-name.
        private final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_BodyMedium,
                                                        R.color.kq_ink);
        // Redesign v2 (the kit's km-person): the second line says the presence only; the role stands at the row's end.
        private final TextView presence = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption,
                                                            R.color.kq_ink_3);
        // The kit's km-role: 13 at 500 in the second ink, at most 40% of the row.
        private final TextView role = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_CaptionMedium,
                                                        R.color.kq_ink_2);
        // KHANDAQ (redesign v2, W4): the kit's chevron at the end of a member who opens something.
        private final View chevron = AirScreenKit.rowChevron(context);
        /** What the row and its tile show, so a read that changed nothing of the member draws nothing. */
        private String says = null;
        private String face = null;

        Row()
        {
            final Resources res = context.getResources();
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setBackgroundResource(R.drawable.air_bg_row);
            // KHANDAQ (redesign v2, C06): the kit's member row (.km-person), 14 at the sides around a tile of 44.
            final int side = res.getDimensionPixelSize(R.dimen.kq_space_14);
            final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_10);
            view.setPaddingRelative(side, vertical, side, vertical);
            view.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android)
                                  + res.getDimensionPixelSize(R.dimen.kq_space_8));

            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
            view.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

            final LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(name, AirScreenKit.matchWidth());
            presence.setFontFeatureSettings("tnum");
            presence.setMaxLines(2);
            presence.setEllipsize(TextUtils.TruncateAt.END);
            final LinearLayout.LayoutParams presenceParams = AirScreenKit.matchWidth();
            presenceParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
            texts.addView(presence, presenceParams);
            final LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            textsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
            view.addView(texts, textsParams);

            role.setMaxLines(2);
            role.setEllipsize(TextUtils.TruncateAt.END);
            role.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
            role.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            role.setMaxWidth(res.getDisplayMetrics().widthPixels * 2 / 5);
            final LinearLayout.LayoutParams roleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            roleParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
            view.addView(role, roleParams);
            view.addView(chevron);
            view.setFocusable(true);
        }

        /** Draws the member if the row says something else now; false when it does not. */
        boolean show(final Line line, final long nowMs)
        {
            final AirGroupModel.Member member = line.member;
            // TalkBack hears the role and the presence, "online" while the dot shows; the row draws them apart.
            final String status = AirGroupPanel.statusLine(context, member, nowMs);
            final String faceNow = member.name + '\n' + member.self + '\n'
                                   + ChatBubbleUiHelper.AvatarMeta.identity(line.photo);
            final String next = faceNow + '\n' + status + '\n' + line.dot + '\n' + line.opens;
            if (next.equals(says))
            {
                return false;
            }
            final boolean stood = says != null;
            says = next;
            if (!faceNow.equals(face))
            {
                // Not for a change of presence: the photo is not loaded again under the dot.
                face = faceNow;
                tile.bind(member.self ? AirTileView.Kind.ME : AirTileView.Kind.PERSON, member.name,
                          AirModel.Tone.index(member.toneKey()));
                ChatBubbleUiHelper.show_member_photo(tile, line.photo);
            }
            tile.setPresence(line.dot, AirAdapter.rowGround(context, false), stood);
            final String title = member.self
                                 ? context.getString(R.string.air_group_member_you_format, NameRules.isolate(member.name))
                                 : member.name;
            name.setText(title);
            presence.setText(AirGroupPanel.presenceLine(context, member, nowMs));
            presence.setTextColor(AirUi.color(context, member.showsOnline() ? R.color.kq_live : R.color.kq_ink_3));
            // None when toxcore did not say.
            final String roleName = AirGroupModel.isKnownRole(member.role)
                                    ? AirGroupPanel.roleName(context, member.role) : "";
            role.setText(roleName);
            role.setVisibility(roleName.isEmpty() ? View.GONE : View.VISIBLE);
            chevron.setVisibility(line.opens ? View.VISIBLE : View.GONE);
            // KHANDAQ (UX-1): anyone's name isolated in the words said of them, as your own is (docs/NAMES.md §6.2).
            view.setContentDescription((member.self ? title : NameRules.isolate(member.name))
                                       + SpokenJoin.of(context).parts + status);
            view.setOnClickListener(line.opens ? v -> open.accept(member) : null);
            view.setOnLongClickListener(line.opens ? v -> {
                open.accept(member);
                return true;
            } : null);
            view.setClickable(line.opens);
            view.setLongClickable(line.opens);
            ViewCompat.setAccessibilityDelegate(view, line.opens ? new Opens() : null);
            return true;
        }
    }

    /** A member who opens something is a button, with the hint of what it opens. */
    private final class Opens extends AccessibilityDelegateCompat
    {
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                      @NonNull final AccessibilityNodeInfoCompat info)
        {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
            info.setHintText(context.getString(R.string.air_group_member_hint));
        }
    }
}
