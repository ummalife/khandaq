package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.khandaq.messenger.R;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;

public final class HelperLocationMessage
{
    private static final String TAG_MAP = "khandaq_location_map";
    private static final Pattern KHANDAQ_LOCATION = Pattern.compile(
            "khandaq-location:([-\\d.]+),([-\\d.]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEGACY_LOCATION = Pattern.compile(
            "my\\s+Location:\\s*([-\\d.]+)\\s*,\\s*([-\\d.]+)", Pattern.CASE_INSENSITIVE);

    private HelperLocationMessage()
    {
    }

    /** KHANDAQ (#T2): build the wire text for a location message, parity with iOS
     *  ("khandaq-location:LAT,LON", 5 decimals, '.'-separated so parsing is locale-independent). */
    public static String encode(final double latitude, final double longitude)
    {
        return String.format(Locale.US, "khandaq-location:%.5f,%.5f", latitude, longitude);
    }

    /**
     * KHANDAQ (owner, 28.11): what a place sent as a message is called in the list of chats, in a notification and in
     * the quote of a reply to it, where its wire text "khandaq-location:…" showed as it is (iOS: LocationMessage.title).
     */
    static String title(final Context context)
    {
        return context.getString(R.string.chat_location_title);
    }

    /** The coordinates as every client shows them: five decimals, a point for the decimal mark in any language. */
    static String coordinatesText(final double latitude, final double longitude)
    {
        return String.format(Locale.ROOT, "%.5f, %.5f", latitude, longitude);
    }

    /** A place in one line: "Location · 41.00824, 28.97836" (iOS: LocationMessage.caption). */
    static String caption(final String title, final double latitude, final double longitude)
    {
        return title + " \u00B7 " + coordinatesText(latitude, longitude);
    }

    /**
     * The quote of a reply to a place, its caption; any other text as it is. Only the screen: the header that travels
     * keeps the wire text, so each reader names the place in its own language.
     */
    static String quoteText(final Context context, final String shown)
    {
        final double[] place = parse(shown);
        return place == null ? shown : caption(title(context), place[0], place[1]);
    }

    /** The line of a list or a notification: the title for a place, any other text as it is. */
    static String previewText(final Context context, final String text)
    {
        return parse(text) == null ? text : title(context);
    }

    public static double[] parse(String text)
    {
        if (text == null)
        {
            return null;
        }

        Matcher matcher = KHANDAQ_LOCATION.matcher(text.trim());
        if (matcher.find())
        {
            return parsePair(matcher.group(1), matcher.group(2));
        }

        matcher = LEGACY_LOCATION.matcher(text);
        if (matcher.find())
        {
            return parsePair(matcher.group(1), matcher.group(2));
        }

        return null;
    }

    private static double[] parsePair(String latString, String lonString)
    {
        try
        {
            return new double[]{Double.parseDouble(latString), Double.parseDouble(lonString)};
        }
        catch (NumberFormatException ignored)
        {
            return null;
        }
    }

    public static boolean bind(View itemView, TextView textView, String rawText)
    {
        return bind(itemView, textView, rawText, true);
    }

    /**
     * KHANDAQ (owner, 30.11.2026): no map on a row whose text is never a place (a group's service line, NAMES.md 6),
     * also when the row showed one before it was used again; its text is not read.
     */
    public static void hide(View itemView)
    {
        hideMap(itemView, findBubbleContainer(itemView));
    }

    public static boolean bind(View itemView, TextView textView, String rawText, boolean autoLoadMap)
    {
        final double[] coordinates = parse(rawText);
        final ViewGroup bubbleContainer = findBubbleContainer(itemView);

        if (coordinates == null)
        {
            hideMap(itemView, bubbleContainer);
            return false;
        }

        textView.setText(String.format(Locale.US, "%.5f, %.5f", coordinates[0], coordinates[1]));

        if (bubbleContainer == null)
        {
            return true;
        }

        final ImageView mapView = ensureMapView(itemView, bubbleContainer);
        mapView.setVisibility(View.VISIBLE);
        final String cacheKey = String.format(Locale.US, "%.5f,%.5f", coordinates[0], coordinates[1]);
        // KHANDAQ (MSG-45): the map opens on a tap, which waits for a double tap where the line takes one.
        AirQuickReaction.mark(mapView, QuickReaction.Part.LOCATION);
        mapView.setOnClickListener(v -> {
            if (mapView.getDrawable() == null)
            {
                mapView.setTag(org.khandaq.messenger.R.id.khandaq_map_cache_key, cacheKey);
                LocationMapSnapshot.loadInto(mapView, coordinates[0], coordinates[1]);
            }
            openMaps(v.getContext(), coordinates[0], coordinates[1]);
        });

        if (autoLoadMap)
        {
            mapView.setTag(org.khandaq.messenger.R.id.khandaq_map_cache_key, cacheKey);
            LocationMapSnapshot.loadInto(mapView, coordinates[0], coordinates[1]);
        }
        else
        {
            mapView.setImageDrawable(null);
        }

        return true;
    }

    private static ViewGroup findBubbleContainer(View itemView)
    {
        ViewGroup bubbleContainer = itemView.findViewById(org.khandaq.messenger.R.id.m_container);
        if (bubbleContainer != null)
        {
            return bubbleContainer;
        }

        return itemView.findViewById(org.khandaq.messenger.R.id.text_block_group);
    }

    private static boolean isIncomingBubble(ViewGroup bubbleContainer)
    {
        return bubbleContainer.getId() == org.khandaq.messenger.R.id.m_container;
    }

    private static ViewGroup mapHost(View itemView, ViewGroup bubbleContainer)
    {
        if (isIncomingBubble(bubbleContainer))
        {
            return itemView.findViewById(org.khandaq.messenger.R.id.layout_message_container);
        }

        return bubbleContainer;
    }

    /** Whether {@code child} of a message is its map, which fills the bubble from edge to edge (#102). */
    static boolean isMap(final View child)
    {
        return child instanceof ImageView && TAG_MAP.equals(child.getTag());
    }

    private static ImageView findMapView(ViewGroup host)
    {
        if (host == null)
        {
            return null;
        }

        for (int i = 0; i < host.getChildCount(); i++)
        {
            final View child = host.getChildAt(i);
            if (isMap(child))
            {
                return (ImageView) child;
            }
        }

        return null;
    }

    private static ImageView ensureMapView(View itemView, ViewGroup bubbleContainer)
    {
        final ViewGroup host = mapHost(itemView, bubbleContainer);
        ImageView mapView = findMapView(host);

        if (mapView != null)
        {
            return mapView;
        }

        final Context context = bubbleContainer.getContext();
        mapView = new ImageView(context);
        mapView.setTag(TAG_MAP);
        mapView.setAdjustViewBounds(true);
        mapView.setScaleType(ImageView.ScaleType.CENTER_CROP);

        final int mapHeight = (int) dp2px(140);
        final ViewGroup.LayoutParams mapParams;

        if (isIncomingBubble(bubbleContainer))
        {
            final LinearLayout.LayoutParams incomingParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, mapHeight);
            incomingParams.leftMargin = (int) dp2px(65);
            incomingParams.rightMargin = (int) dp2px(20);
            incomingParams.bottomMargin = (int) dp2px(4);
            mapParams = incomingParams;

            final View layout2 = itemView.findViewById(org.khandaq.messenger.R.id.layout2);
            final int insertIndex = layout2 != null ? host.indexOfChild(layout2) : host.getChildCount();
            host.addView(mapView, insertIndex, mapParams);
        }
        else if (bubbleContainer instanceof LinearLayout)
        {
            final LinearLayout outgoingBubble = (LinearLayout) bubbleContainer;
            outgoingBubble.setOrientation(LinearLayout.VERTICAL);
            mapParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, mapHeight);
            ((LinearLayout.LayoutParams) mapParams).bottomMargin = (int) dp2px(4);
            // KHANDAQ (01.12.2026, #102): the name, the forwarded line and the quote of a message stand over its picture.
            final View quote = outgoingBubble.findViewById(org.khandaq.messenger.R.id.chat_reply_quote_block);
            outgoingBubble.addView(mapView, outgoingBubble.indexOfChild(quote) + 1, mapParams);
        }
        else
        {
            mapParams = new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, mapHeight);
            bubbleContainer.addView(mapView, 0, mapParams);
        }

        return mapView;
    }

    private static void hideMap(View itemView, ViewGroup bubbleContainer)
    {
        final ViewGroup incomingHost = itemView.findViewById(org.khandaq.messenger.R.id.layout_message_container);
        hideMapInHost(incomingHost);

        if (bubbleContainer != null && !isIncomingBubble(bubbleContainer))
        {
            hideMapInHost(bubbleContainer);
        }
    }

    private static void hideMapInHost(ViewGroup host)
    {
        if (host == null)
        {
            return;
        }

        final ImageView mapView = findMapView(host);
        if (mapView != null)
        {
            // Keep the identity tag (TAG_MAP) so findMapView can re-locate and re-use this
            // hidden ImageView on the next location bind — otherwise every hide/show cycle
            // leaks a fresh ImageView. Only clear the cache-key slot + drawable so an in-flight
            // tile load can't surface stale map art on a recycled text bubble.
            mapView.setVisibility(View.GONE);
            mapView.setImageDrawable(null);
            mapView.setTag(org.khandaq.messenger.R.id.khandaq_map_cache_key, null);
        }
    }

    public static void openMaps(Context context, double latitude, double longitude)
    {
        final Uri geoUri = Uri.parse(String.format(Locale.US, "geo:%f,%f?q=%f,%f",
                                                   latitude, longitude, latitude, longitude));
        final Intent intent = new Intent(Intent.ACTION_VIEW, geoUri);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        try
        {
            context.startActivity(intent);
        }
        catch (Exception ignored)
        {
            final Uri webUri = Uri.parse(String.format(Locale.US,
                                                       "https://www.openstreetmap.org/?mlat=%f&mlon=%f#map=15/%f/%f",
                                                       latitude, longitude, latitude, longitude));
            context.startActivity(new Intent(Intent.ACTION_VIEW, webUri));
        }
    }
}
