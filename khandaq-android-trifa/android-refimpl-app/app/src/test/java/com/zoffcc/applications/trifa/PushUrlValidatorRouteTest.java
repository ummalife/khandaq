package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18 R1; docs/PUSH_RELAY.md, Route ids): the validator every wake to a contact goes through
 * (HelperRelay.is_valid_pushurl_for_friend_with_whitelist) accepts a route address, so that once phones publish route
 * ids (R2) this build still wakes them, and keeps refusing anything else on our relay's host. It parses with
 * android.net.Uri, hence Robolectric.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushUrlValidatorRouteTest
{
    private static final String ROUTE = "0123456789abcdef0123456789abcdef";
    private static final String CAP = "3q2-796tvu_erb7v3q2-796tvu_erb7v3q2-796tvu8";
    private static final String ADDRESS = "https://push.khandaq.org/wake?r=" + ROUTE;

    @Test
    public void aRouteAddressIsAccepted()
    {
        assertTrue(PushUrlValidator.isAllowedPushUrl(ADDRESS));
        assertTrue("with the contact's capability, as a token address has it",
                   PushUrlValidator.isAllowedPushUrl(ADDRESS + "&cap=" + CAP));
    }

    @Test
    public void aTokenAddressIsStillAccepted()
    {
        assertTrue(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/toxfcm/fcm.php?id=fcm-token-value-12&type=1"));
    }

    @Test
    public void noRelayOfOthersIsAnAddress()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md A3, 15.12.2026): taken before, tox.zoff.xyz and toxcon2020.zoff.cc always, the
        // others behind two settings.
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://tox.zoff.xyz/toxfcm/fcm.php?id=fcm-token-value-12"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://toxcon2020.zoff.cc/toxfcm/fcm.php?id=fcm-token-value-12"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://ntfy.sh/khandaq"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://gotify1.unifiedpush.org/UP?token=fcm-token-value-12"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://updates.push.services.mozilla.com/wpush/v2/abcdef"));
    }

    @Test
    public void nothingElseOnOurHostIsARoute()
    {
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/wake"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/wake?r="));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/wake?r=" + ROUTE.toUpperCase()));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/wake?r=" + ROUTE.substring(2)));
        assertFalse(PushUrlValidator.isAllowedPushUrl(ADDRESS + "&r=" + ROUTE));
        assertFalse(PushUrlValidator.isAllowedPushUrl(ADDRESS + "&id=fcm-token-value-12"));
        assertFalse("the token is not taken at the route's path",
                    PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/wake?id=fcm-token-value-12"));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://push.khandaq.org/route?r=" + ROUTE));
        assertFalse("the legacy relay has no routes", PushUrlValidator.isAllowedPushUrl("https://tox.zoff.xyz/wake?r=" + ROUTE));
        assertFalse(PushUrlValidator.isAllowedPushUrl("http://push.khandaq.org/wake?r=" + ROUTE));
        assertFalse(PushUrlValidator.isAllowedPushUrl("https://x@push.khandaq.org/wake?r=" + ROUTE));
        assertFalse(PushUrlValidator.isAllowedPushUrl(ADDRESS + " "));
    }
}
