package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;
import android.text.TextUtils;

import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.WakeAddress;

import java.util.regex.Pattern;

/**
 * Strict push URL / FCM token validation (security audit fix).
 */
public final class PushUrlValidator
{
    /** Raw FCM registration token (not a full URL). */
    private static final Pattern FCM_RAW_TOKEN = Pattern.compile("^[A-Za-z0-9_\\-:.]{20,4096}$");

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md A3, 15.12.2026): the keys of the two old switches of the relays of others,
     * ntfy and UnifiedPush ("allow_push_server_ntfy") and Mozilla ("allow_push_server_sunup").
     */
    static final String[] OLD_THIRD_PARTY_SWITCHES = {"allow_push_server_ntfy", "allow_push_server_sunup"};

    private PushUrlValidator()
    {
    }

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md A3, 15.12.2026): wakes go to our relay only, so the old switches of the relays of
     * others turn nothing on; a value an older version or a restore left is removed.
     */
    static void forgetOldThirdPartySwitches(final SharedPreferences settings)
    {
        if (settings == null)
        {
            return;
        }
        SharedPreferences.Editor editor = null;
        for (final String key : OLD_THIRD_PARTY_SWITCHES)
        {
            if (settings.contains(key))
            {
                editor = (editor == null) ? settings.edit() : editor;
                editor.remove(key);
            }
        }
        if (editor != null)
        {
            editor.apply();
        }
    }

    static boolean isAllowedOwnNotificationToken(final String token)
    {
        if (TextUtils.isEmpty(token) || token.length() < 10)
        {
            return false;
        }

        if (token.startsWith("https://"))
        {
            return isAllowedPushUrl(token);
        }

        return FCM_RAW_TOKEN.matcher(token).matches();
    }

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md A1 to A6, 15.12.2026): an address of our relay as the contract reads it
     * (WakeAddress), and nothing else. The relays of others this took before, tox.zoff.xyz and toxcon2020.zoff.cc
     * always and ntfy, UnifiedPush and Mozilla behind two settings, are refused whatever a contact's packet 181, a
     * stored address or an old setting says: a wake there gave this phone's address and the moment it writes to a
     * server Khandaq does not run. The audit's A33 rule (no userinfo, backslash or space, which two parsers can read
     * as two hosts) is A2 there.
     */
    static boolean isAllowedPushUrl(final String pushUrl)
    {
        return WakeAddress.of(pushUrl) != null;
    }

    static String normalizeOwnToken(final String token)
    {
        if (token == null)
        {
            return null;
        }

        String t = token.trim();
        if (t.endsWith("?up=1"))
        {
            t = t.substring(0, t.length() - "?up=1".length());
        }

        if (t.startsWith("https://"))
        {
            return isAllowedOwnNotificationToken(t) ? t : null;
        }

        if (FCM_RAW_TOKEN.matcher(t).matches())
        {
            return t;
        }

        return null;
    }

    static String toPushUrl(final String token)
    {
        if (token == null)
        {
            return null;
        }

        if (token.startsWith("https://"))
        {
            return isAllowedPushUrl(token) ? token : null;
        }

        if (FCM_RAW_TOKEN.matcher(token).matches())
        {
            return KhandaqPush.FCM_PUSH_URL_PREFIX + token;
        }

        return null;
    }
}
