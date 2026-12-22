package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import java.util.Objects;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, E4): the profile card at the top of the Settings tab (layout air_profile_card): your tile and
 * name open My profile, the state of your node under the name opens the Network screen, the QR code shows your link.
 * Since the kit's top bar took the top of Chats, this is where your name and the state of your node stand on the
 * phone; the band at the top of Chats still opens the Network screen while the node is not online.
 */
final class AirProfileCard
{
    interface Actions
    {
        void openProfile();

        void openNetwork();

        void showQr();
    }

    private final View root;
    private final View owner;
    private final AirTileView tile;
    private final TextView name;
    private final View netDot;
    private final TextView netText;
    private final View qr;
    private final Interpolator easeOut;

    private String boundName;
    private ProfileTabAvatarHelper.OwnPhoto boundPhoto;
    private AirModel.NetworkState boundNetwork;
    private Boolean boundQr;

    private AirProfileCard(final View root)
    {
        this.root = root;
        owner = root.findViewById(R.id.air_profile_owner);
        tile = root.findViewById(R.id.air_profile_tile);
        name = root.findViewById(R.id.air_profile_name);
        netDot = root.findViewById(R.id.air_profile_net_dot);
        netText = root.findViewById(R.id.air_profile_net_text);
        qr = root.findViewById(R.id.air_profile_qr);
        easeOut = AnimationUtils.loadInterpolator(root.getContext(), R.interpolator.kq_ease_out);
    }

    static AirProfileCard inflate(final LayoutInflater inflater, final ViewGroup parent, final Actions actions)
    {
        final AirProfileCard card = new AirProfileCard(inflater.inflate(R.layout.air_profile_card, parent, false));
        final Context context = parent.getContext();
        AirUi.markAsButton(card.owner);
        ViewCompat.replaceAccessibilityAction(card.owner,
                                              AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                              context.getString(R.string.air_you_hint), null);
        card.owner.setOnClickListener(v -> actions.openProfile());
        // KHANDAQ (redesign v2, C11, W1): a tap anywhere on the card but its QR code opens My profile, as the kit's;
        // the state of our node opens the Network screen as an action of TalkBack, and from the Network row.
        card.root.setOnClickListener(v -> actions.openProfile());
        // TalkBack has the card's name and QR code, not the card again around them.
        card.root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ViewCompat.addAccessibilityAction(card.owner, context.getString(R.string.air_settings_network),
                                          (view, arguments) -> {
                                              actions.openNetwork();
                                              return true;
                                          });
        card.qr.setOnClickListener(v -> actions.showQr());
        return card;
    }

    View view()
    {
        return root;
    }

    /**
     * Shows your name ({@code ownName}, empty for none), photo and node; {@code qrReady} while your ID is there to
     * show. Only what changed is touched; the words of the node cross-fade when {@code animated}.
     */
    void bind(final String ownName, @Nullable final ProfileTabAvatarHelper.OwnPhoto photo,
              final AirModel.NetworkState network, final boolean qrReady, final boolean animated)
    {
        final Context context = root.getContext();
        final String shownName = ownName == null || ownName.isEmpty() ? context.getString(R.string.air_you) : ownName;
        final boolean nameChanged = !shownName.equals(boundName);
        final boolean photoChanged = !Objects.equals(photo, boundPhoto);
        if (nameChanged || photoChanged)
        {
            name.setText(shownName);
            tile.bind(AirTileView.Kind.ME, shownName, 0);
            if (photo != null)
            {
                tile.showPhoto(true);
                if (photoChanged)
                {
                    ProfileTabAvatarHelper.loadOwnPhotoInto(tile.photoView(), context, photo);
                }
            }
            else if (boundPhoto != null)
            {
                ProfileTabAvatarHelper.loadOwnPhotoInto(tile.photoView(), context, null);
            }
            boundName = shownName;
            boundPhoto = photo;
        }
        final boolean networkChanged = network != boundNetwork;
        if (networkChanged)
        {
            bindNetwork(context, network, animated && boundNetwork != null);
            boundNetwork = network;
        }
        if (nameChanged || networkChanged)
        {
            final String comma = SpokenJoin.of(context).parts;
            owner.setContentDescription(context.getString(R.string.air_you) + comma + shownName + comma
                                        + stateWords(context, network));
        }
        if (boundQr == null || boundQr != qrReady)
        {
            // Before Tox is up (or while logging out) there is no ID to show yet.
            qr.setEnabled(qrReady);
            boundQr = qrReady;
        }
    }

    /**
     * KHANDAQ (redesign v2, C11, W1): the state of our node as the kit's card says it: Online, whether direct or
     * through a relay (the Network screen tells which); every other state in the words of the line of Chats.
     */
    static String stateWords(final Context context, final AirModel.NetworkState network)
    {
        if (network == AirModel.NetworkState.DIRECT || network == AirModel.NetworkState.RELAY)
        {
            return context.getString(R.string.air_you_presence_online);
        }
        return AirUi.networkText(context, network);
    }

    private void bindNetwork(final Context context, final AirModel.NetworkState network, final boolean animated)
    {
        final String words = stateWords(context, network);
        final int dotColor;
        final int textColor;
        switch (network)
        {
            case DIRECT:
            case RELAY:
                // KHANDAQ (QA 18.12.2026): the kit's .id-online, the words in the colour of their dot.
                dotColor = R.color.kq_live;
                textColor = R.color.kq_live;
                break;
            case OFFLINE:
                dotColor = R.color.kq_danger;
                textColor = R.color.kq_danger;
                break;
            case CONNECTING:
            default:
                dotColor = R.color.kq_ink_3;
                textColor = R.color.kq_ink_2;
                break;
        }
        ViewCompat.setBackgroundTintList(netDot, ColorStateList.valueOf(AirUi.color(context, dotColor)));
        netText.animate().cancel();
        if (animated && !AirUi.reducedMotion() && netText.isLaidOut())
        {
            // The words change with a cross-fade; the dot just takes its new colour.
            final long half = AirUi.duration(context, R.integer.kq_dur_state) / 2;
            netText.animate().alpha(0f).setDuration(half).setInterpolator(easeOut).withEndAction(() -> {
                netText.setText(words);
                netText.setTextColor(AirUi.color(context, textColor));
                netText.animate().alpha(1f).setDuration(half).setInterpolator(easeOut).start();
            }).start();
        }
        else
        {
            netText.setAlpha(1f);
            netText.setText(words);
            netText.setTextColor(AirUi.color(context, textColor));
        }
    }
}
