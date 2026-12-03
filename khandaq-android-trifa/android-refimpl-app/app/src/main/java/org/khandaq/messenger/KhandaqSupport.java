package org.khandaq.messenger;

public final class KhandaqSupport
{
    private KhandaqSupport()
    {
    }

    // KHANDAQ (task 19C, G-20): one address of support on every client and the site; it answers.
    public static final String SUPPORT_EMAIL = "support@khandaq.org";
    public static final String WEBSITE_URL = "https://khandaq.org";
    // KHANDAQ (task 19C, G-20): Settings > Help > FAQ opens the questions of the site, as on iOS and the desktop.
    public static final String FAQ_URL = "https://khandaq.org/#questions";
    public static final String LICENSES_URL = "https://khandaq.org/legal/third-party";
    public static final String TOX_INFO_URL = "https://tox.chat";
    // KHANDAQ (18.08): owner/developer credit target, kept next to the other outbound links
    // so every external address the About page opens stays in one place.
    public static final String DEVELOPER_URL = "https://1sa.me/";
}
