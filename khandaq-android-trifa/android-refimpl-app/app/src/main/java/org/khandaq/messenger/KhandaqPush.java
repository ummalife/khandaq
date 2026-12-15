package org.khandaq.messenger;

import org.khandaq.messenger.BuildConfig;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Khandaq 0.2.0 push relay constants (privacy-preserving wake URLs). */
public final class KhandaqPush {
    private KhandaqPush() {}

    public static final String RELAY_BASE = "https://push.khandaq.org";
    public static final String FCM_PUSH_URL_PREFIX = RELAY_BASE + "/toxfcm/fcm.php?id=";
    /**
     * KHANDAQ (task 18 R1; docs/PUSH_RELAY.md, Route ids): the path of a route address,
     * https://push.khandaq.org/wake?r=<route id>, in which a route id the relay maps to the device token takes the
     * token's place. This client wakes such an address from R1; it publishes one only from R2.
     */
    public static final String ROUTE_PATH = "/wake";
    public static final String ROUTE_URL_PREFIX = RELAY_BASE + ROUTE_PATH + "?r=";
    public static final String TOKEN_CHANGED_ACTION = "org.khandaq.messenger.TOKEN_CHANGED";
    /**
     * Heads-up channel for FCM wake notifications (created in MainApplication). KHANDAQ (sounds, 29.11): a new id for
     * the Khandaq notification sound; it is the manifest's default channel, which FCM takes for the old id the relay
     * names.
     */
    public static final String FCM_WAKE_CHANNEL_ID = "khandaq_fcm_wake_v2";
    /** The channel it replaced; its settings move to the new one, and it is deleted. */
    public static final String LEGACY_FCM_WAKE_CHANNEL_ID = "khandaq_fcm_wake";
    /** Full-screen incoming audio/video call alerts. */
    public static final String INCOMING_CALL_CHANNEL_ID = "khandaq_incoming_call";

    /**
     * How to emit one wake, decided from the recipient's push URL.
     *
     * KHANDAQ (re-audit 2026-08-22, K-03). The FCM registration token is a targeting secret — hold
     * it and you can push to that device — and it used to travel in the request URI, next to the
     * HMAC and its timestamp. nginx redacts the query string, but a URL leaks through more than one
     * log: client diagnostics, crash reporters, an intermediary proxy, a copied link, a screenshot.
     * A request BODY leaks through none of those by default.
     *
     * So the token, the sender and the capability go in a JSON body and the authentication in headers.
     *
     * KHANDAQ (NOT-03, docs/WAKE.md A3 and A7, 15.12.2026): and only to our own relay. An address of anyone else's
     * relay (tox.zoff.xyz, toxcon2020.zoff.cc, ntfy, UnifiedPush, Mozilla) gets no request at all: a wake there gave
     * this phone's address and the moment it writes to a server Khandaq does not run, with the token in the URL.
     */
    public static final class WakeRequest
    {
        /** Absolute URL to call. */
        public final String url;
        /** The JSON body. */
        public final String jsonBody;
        /** Bearer value for Authorization, or null when no secret is provisioned. */
        public final String auth;
        /** Value for X-Khandaq-Ts, or null. */
        public final String ts;

        WakeRequest(String url, String jsonBody, String auth, String ts)
        {
            this.url = url;
            this.jsonBody = jsonBody;
            this.auth = auth;
            this.ts = ts;
        }
    }

    /** KHANDAQ (task 18 R1): a route id is 128 bits, 32 lowercase hex characters. */
    public static boolean isRouteId(final String route)
    {
        if (route == null || route.length() != 32)
        {
            return false;
        }
        for (int i = 0; i < route.length(); i++)
        {
            final char c = route.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
            {
                return false;
            }
        }
        return true;
    }

    /**
     * KHANDAQ (task 18 R1): the route id of a route address of our relay (https://push.khandaq.org/wake?...r=), or ""
     * when the URL is no route address of the contract (docs/WAKE.md A1 to A6, WakeAddress).
     */
    public static String routeOf(final String pushUrl)
    {
        final WakeAddress address = WakeAddress.of(pushUrl);
        return (address != null && address.isRoute()) ? address.id : "";
    }

    /** KHANDAQ (task 18 R1): an address of our relay that names a route id (and no token). */
    public static boolean isOwnRelayRouteUrl(final String pushUrl)
    {
        return !routeOf(pushUrl).isEmpty();
    }

    public static WakeRequest buildWakeRequest(final String pushUrl, final String senderPubkeyHex)
    {
        return buildWakeRequest(pushUrl, senderPubkeyHex, null, null);
    }

    /**
     * KHANDAQ (0.2.64): the same wake, carrying a push preview (docs/PUSH_PREVIEWS.md, "The wake request").
     * "preview" and "pid" go into the body together or not at all, only to our own relay, and only with a sender
     * of 64 hex, since the recipient derives its key from it. Neither is signed: the pre-image stays
     * id + "\n" + from + "\n" + ts, and a preview someone changed on the way fails authentication on the
     * recipient's device. A preview or pid that is not what the relay accepts is left out, so that the request
     * goes as the ordinary wake it was before.
     */
    public static WakeRequest buildWakeRequest(final String pushUrl, final String senderPubkeyHex,
                                               final String preview, final String pid)
    {
        return buildWakeRequest(pushUrl, senderPubkeyHex, preview, pid, 0);
    }

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md section 4 and W10): and last, for a call's wake, how long the push services keep
     * it ({@code ttlSeconds}, 0 for none): ,"ttl":3600, with a preview or without one. It is not signed either.
     */
    public static WakeRequest buildWakeRequest(final String pushUrl, final String senderPubkeyHex,
                                               final String preview, final String pid, final int ttlSeconds)
    {
        // KHANDAQ (NOT-03, docs/WAKE.md A1 to A7): only an address of the contract is woken, and the request is built
        // from what it keeps, its kind, its id and its capability, never from the URL as it came. Anything else, a
        // relay of others included, gets no request (null).
        final WakeAddress address = WakeAddress.of(pushUrl);
        if (address == null)
        {
            return null;
        }
        // KHANDAQ (task 18 R1): a route address goes as a token address does, with the route id in the body
        // ("r") where the token was ("token"), and signed in the token's place. The route id is not a token, and
        // it is no less a way to reach the device, so it leaves the URL the same way.
        final boolean route = address.isRoute();
        final String id = address.id;
        final String from = (senderPubkeyHex == null) ? "" : senderPubkeyHex;
        // The capability the RECIPIENT minted for us and published inside its wake URL. We carry it
        // across verbatim; we never mint or guess one for somebody else's device.
        final String cap = address.cap;

        final StringBuilder body = new StringBuilder(128);
        body.append(route ? "{\"r\":" : "{\"token\":").append(jsonString(id));
        body.append(",\"sender\":").append(jsonString(from));
        if (!cap.isEmpty())
        {
            body.append(",\"cap\":").append(jsonString(cap));
        }
        if (isPreviewSender(from) && isPreview(preview) && isPreviewId(pid))
        {
            body.append(",\"preview\":").append(jsonString(preview));
            body.append(",\"pid\":").append(jsonString(pid));
        }
        if (ttlSeconds > 0)
        {
            body.append(",\"ttl\":").append(ttlSeconds);
        }
        body.append('}');

        String auth = null;
        String ts = null;
        final String secret = BuildConfig.PUSH_RELAY_AUTH_SECRET;
        if (secret != null && !secret.isEmpty())
        {
            ts = Long.toString(System.currentTimeMillis() / 1000L);
            // Byte-for-byte the pre-image the legacy path signs: id + "\n" + from + "\n" + ts.
            // Moving the request shape must not move the signature, or a client that switches
            // endpoints looks to the relay like a client with the wrong secret. For a route address id is the
            // route id, which the relay checks the signature over before it looks the token up.
            final String mac = hmacSha256Hex(secret, id + "\n" + from + "\n" + ts);
            if (!mac.isEmpty())
            {
                auth = "Bearer " + mac;
            }
            else
            {
                ts = null;
            }
        }
        return new WakeRequest(RELAY_BASE + "/wake", body.toString(), auth, ts);
    }

    /** Minimal JSON string escaping. The values here are base64url/hex, but assuming that is how a
     *  quote ends up unescaped in a body the relay then fails to parse. */
    public static String jsonString(final String s)
    {
        final StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            switch (c)
            {
                case '"':  out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20)
                    {
                        out.append(String.format("\\u%04x", (int) c));
                    }
                    else
                    {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }

    /** KHANDAQ (0.2.64): what the relay keeps as a preview: 24 to 1400 characters of [A-Za-z0-9_-]. */
    public static boolean isPreview(final String preview)
    {
        if (preview == null || preview.length() < 24 || preview.length() > 1400)
        {
            return false;
        }
        for (int i = 0; i < preview.length(); i++)
        {
            final char c = preview.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_'))
            {
                return false;
            }
        }
        return true;
    }

    /** KHANDAQ (0.2.64): what the relay keeps as a pid: ^[0-9a-f]{32}$. */
    public static boolean isPreviewId(final String pid)
    {
        if (pid == null || pid.length() != 32)
        {
            return false;
        }
        for (int i = 0; i < pid.length(); i++)
        {
            final char c = pid.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
            {
                return false;
            }
        }
        return true;
    }

    /** KHANDAQ (0.2.64): a sender a recipient can derive a preview key from: a public key of 64 hex. */
    private static boolean isPreviewSender(final String sender)
    {
        if (sender == null || sender.length() != 64)
        {
            return false;
        }
        for (int i = 0; i < sender.length(); i++)
        {
            if (Character.digit(sender.charAt(i), 16) < 0)
            {
                return false;
            }
        }
        return true;
    }

    private static String hmacSha256Hex(final String secret, final String message)
    {
        try
        {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            final byte[] raw = mac.doFinal(message.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(raw.length * 2);
            for (byte b : raw)
            {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        }
        catch (Exception ignored)
        {
            return "";
        }
    }
}

