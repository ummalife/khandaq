/*
    Copyright © 2013 by Maxim Biro <nurupo.contributions@gmail.com>
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "settings.h"
#include "emojishown.h"
#include "src/core/core.h"
#include "src/core/corefile.h"
#include "src/model/air/airautodelete.h"
#include "src/model/air/airexchange.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airplaybackspeed.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airtypescale.h"
#include "src/nexus.h"
#include "src/persistence/locktries.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilelocker.h"
#include "src/persistence/settingsserializer.h"
#include "src/persistence/globalsettingsupgrader.h"
#include "src/persistence/personalsettingsupgrader.h"
#include "src/persistence/smileypack.h"
#include "src/persistence/spaces.h"
#include "src/platform/interfacescale.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#ifdef QTOX_PLATFORM_EXT
#include "src/platform/autorun.h"
#endif
#include "src/ipc.h"

#include "util/compatiblerecursivemutex.h"

#include <QApplication>
#include <QCryptographicHash>
#include <QDebug>
#include <QDir>
#include <QErrorMessage>
#include <QFile>
#include <QFont>
#include <QFontInfo>
#include <QJsonObject>
#include <QList>
#include <QLocale>
#include <QMutexLocker>
#include <QNetworkProxy>
#include <QSet>
#include <QStandardPaths>
#include <QStyleFactory>
#include <QThread>
#include <QtCore/QCommandLineParser>

/**
 * @var QHash<QString, QByteArray> Settings::widgetSettings
 * @brief Assume all widgets have unique names
 * @warning Don't use it to save every single thing you want to save, use it
 * for some general purpose widgets, such as MainWindows or Splitters,
 * which have widget->saveX() and widget->loadX() methods.
 */

const QString Settings::globalSettingsFile = "khandaq.ini";
CompatibleRecursiveMutex Settings::bigLock;
QThread* Settings::settingsThread{nullptr};
static constexpr int GLOBAL_SETTINGS_VERSION = 1;
/** Set once the rule of Air::attachmentRuleAtUpdate was applied (0.2.57). */
static const char autoDownloadAppliedKey[] = "autoDownloadDefaultV0257Applied";
/**
 * "Open the window on a new message" (Settings, Notifications). Until 0.2.79 it was kept as
 * showWindow, on for everyone who had not turned it off: every message then brought a window
 * hidden in the tray up, in front of the work at hand (inbox #30). Under this key it starts off
 * for everyone, and the switch turns it on again. A Khandaq before 0.2.79 reads its own key and,
 * finding none, opens the window as it did.
 */
static const char openWindowOnMessageKey[] = "openWindowOnMessage";
static constexpr int PERSONAL_SETTINGS_VERSION = 1;

namespace {
Settings::ThemeMode themeModeFromValue(int value)
{
    switch (value) {
    case static_cast<int>(Settings::ThemeMode::Light):
        return Settings::ThemeMode::Light;
    case static_cast<int>(Settings::ThemeMode::Dark):
        return Settings::ThemeMode::Dark;
    default:
        return Settings::ThemeMode::System;
    }
}

/** The old theme list (Style) put its five dark variants at indexes 5 to 9. */
bool isDarkLegacyThemeColor(int themeColor)
{
    return themeColor >= 5 && themeColor <= 9;
}

/** The mode khandaq.ini held for every profile before the appearance moved into each one. */
Settings::ThemeMode legacyThemeModeOf(const QVariant& stored, int themeColor)
{
    if (stored.isValid()) {
        return themeModeFromValue(stored.toInt());
    }
    // Before the theme mode existed, one list held the light and the dark themes. A dark one
    // chosen by hand stays dark; everything else follows the system.
    return isDarkLegacyThemeColor(themeColor) ? Settings::ThemeMode::Dark
                                              : Settings::ThemeMode::System;
}

Settings::ThemeMode themeModeOf(AppearanceDocument::Mode mode)
{
    switch (mode) {
    case AppearanceDocument::Mode::Light:
        return Settings::ThemeMode::Light;
    case AppearanceDocument::Mode::Dark:
        return Settings::ThemeMode::Dark;
    case AppearanceDocument::Mode::System:
        break;
    }
    return Settings::ThemeMode::System;
}

AppearanceDocument::Mode documentModeOf(Settings::ThemeMode mode)
{
    switch (mode) {
    case Settings::ThemeMode::Light:
        return AppearanceDocument::Mode::Light;
    case Settings::ThemeMode::Dark:
        return AppearanceDocument::Mode::Dark;
    case Settings::ThemeMode::System:
        break;
    }
    return AppearanceDocument::Mode::System;
}

// KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): K of a friend's previews as kept (64 hex), and their group hashes (32 hex
// each, comma-joined); anything else reads as none.
constexpr int pushPreviewKeyBytes = 32;
constexpr int groupHashBytes = 16;
constexpr int groupHashesMost = 64;

QByteArray pushPreviewKeyOf(const QString& text)
{
    const QByteArray key = QByteArray::fromHex(text.toLatin1());
    return key.size() == pushPreviewKeyBytes && text.size() == 2 * pushPreviewKeyBytes ? key : QByteArray();
}

QVector<QByteArray> groupHashesOf(const QString& text)
{
    QVector<QByteArray> hashes;
    // split() and skipping empty parts rather than Qt::SkipEmptyParts, which Qt 5.12 lacks.
    for (const QString& part : text.split(QLatin1Char(','))) {
        if (part.isEmpty()) {
            continue;
        }
        const QByteArray hash = QByteArray::fromHex(part.toLatin1());
        if (part.size() != 2 * groupHashBytes || hash.size() != groupHashBytes) {
            return QVector<QByteArray>();
        }
        if (!hashes.contains(hash) && hashes.size() < groupHashesMost) {
            hashes.append(hash);
        }
    }
    return hashes;
}

QString groupHashesText(const QVector<QByteArray>& hashes)
{
    QStringList parts;
    for (const QByteArray& hash : hashes) {
        parts.append(QString::fromLatin1(hash.toHex()));
    }
    return parts.join(QLatin1Char(','));
}
} // namespace

Settings::Settings(IMessageBoxManager& messageBoxManager_)
    : loaded(false)
    , useCustomDhtList{false}
    , currentProfileId(0)
    , messageBoxManager{messageBoxManager_}
{
    settingsThread = new QThread();
    settingsThread->setObjectName("qTox Settings");
    settingsThread->start(QThread::LowPriority);
    qRegisterMetaType<const ToxEncrypt*>("const ToxEncrypt*");
    moveToThread(settingsThread);
    loadGlobal();
}

Settings::~Settings()
{
    sync();
    settingsThread->exit(0);
    settingsThread->wait();
    delete settingsThread;
}

void Settings::reloadGlobal()
{
    {
        QMutexLocker locker{&bigLock};
        loaded = false;
        currentProfile.clear();
        currentProfileId = 0;
    }
    loadGlobal();
}

void Settings::loadGlobal()
{
    QMutexLocker locker{&bigLock};

    if (loaded)
        return;

    createSettingsDir();

    QDir dir(paths.getSettingsDirPath());
    QString filePath = dir.filePath(globalSettingsFile);

    // If no settings file exist -- use the default one
    bool defaultSettings = false;
    if (!QFile(filePath).exists()) {
        qDebug() << "No settings file found, using defaults";
        filePath = ":/conf/" + globalSettingsFile;
        defaultSettings = true;
    }

    qDebug() << "Loading settings from " + filePath;

    QSettings s(filePath, QSettings::IniFormat);
    s.setIniCodec("UTF-8");

    s.beginGroup("Version");
    {
        const auto defaultVersion = defaultSettings ? GLOBAL_SETTINGS_VERSION : 0;
        globalSettingsVersion = s.value("settingsVersion", defaultVersion).toInt();
    }
    s.endGroup();

    auto upgradeSuccess = GlobalSettingsUpgrader::doUpgrade(*this, globalSettingsVersion, GLOBAL_SETTINGS_VERSION);
    if (!upgradeSuccess) {
        messageBoxManager.showError(tr("Failed to load global settings"),
            tr("Unable to upgrade settings from version %1 to version %2. Cannot start Khandaq.")
            .arg(globalSettingsVersion)
            .arg(GLOBAL_SETTINGS_VERSION));
        std::terminate();
        return;
    }
    globalSettingsVersion = GLOBAL_SETTINGS_VERSION;

    s.beginGroup("Login");
    {
        autoLogin = s.value("autoLogin", false).toBool();
        loggedOut = s.value("loggedOut", false).toBool();
    }
    s.endGroup();

    s.beginGroup("General");
    {
        // KHANDAQ (task 19C, SET-07): a new install follows the system's language; an older one
        // keeps the language it holds.
        translation = s.value("translation", QString()).toString();
        showSystemTray = s.value("showSystemTray", true).toBool();
        autostartInTray = s.value("autostartInTray", false).toBool();
        closeToTray = s.value("closeToTray", false).toBool();
        lockErase = s.value("lockErase", false).toBool();
        if (currentProfile.isEmpty()) {
            currentProfile = s.value("currentProfile", "").toString();
            currentProfileId = makeProfileId(currentProfile);
        }
        autoAwayTime = s.value("autoAwayTime", 10).toInt();
        checkUpdates = s.value("checkUpdates", true).toBool();
        updateLastCheck = s.value("updateLastCheck", 0).toLongLong();
        updateHighestSeenLegacy = s.value("updateHighestSeen", QString()).toString();
        updateManifestSerial = s.value("updateManifestSerial", 0).toLongLong();
        // note: notifySound and busySound UI elements are now under UI settings
        // page, but kept under General in settings file to be backwards compatible
        notifySound = s.value("notifySound", true).toBool();
        notifyHide = s.value("notifyHide", false).toBool();
        busySound = s.value("busySound", false).toBool();
        inChatSounds = s.value("inChatSounds", true).toBool();
        soundSet = s.value("soundSet", QString::fromLatin1(Air::Sounds::defaultSet)).toString();
        autoSaveEnabled = s.value("autoSaveEnabled", Air::autoSaveDefault).toBool();
        globalAutoAcceptDir = s.value("globalAutoAcceptDir",
                                      QStandardPaths::writableLocation(QStandardPaths::DownloadLocation))
                                  .toString();
        autoAcceptMaxSize = static_cast<size_t>(
            s.value("autoAcceptMaxSize", Air::smallAttachmentDefault).toLongLong());
        // KHANDAQ (0.2.57): files download by themselves by default now, and an installation that
        // ran before gets that once (Air::attachmentRuleAtUpdate). saveGlobal writes the mark, so
        // what the person chooses after this start is kept.
        if (!s.value(autoDownloadAppliedKey, false).toBool()) {
            const Air::AttachmentRule rule = Air::attachmentRuleAtUpdate(
                autoSaveEnabled, static_cast<qint64>(autoAcceptMaxSize));
            autoSaveEnabled = rule.autoSave;
            autoAcceptMaxSize = static_cast<size_t>(rule.maxSize);
        }
        stylePreference = static_cast<StyleType>(s.value("stylePreference", 1).toInt());
    }
    s.endGroup();

    // KHANDAQ (0.2.66): the highest version a verified manifest has shown, for each platform.
    s.beginGroup("UpdateHighestSeen");
    {
        updateHighestSeen.clear();
        for (const QString& platform : s.childKeys()) {
            updateHighestSeen.insert(platform, s.value(platform).toString());
        }
    }
    s.endGroup();

    // KHANDAQ (task 15): what the update of every platform keeps.
    s.beginGroup("Update");
    {
        updateState.clear();
        for (const QString& key : s.childKeys()) {
            updateState.insert(key, s.value(key).toString());
        }
    }
    s.endGroup();

    s.beginGroup("Advanced");
    {
        paths.setPortable(s.value("makeToxPortable", false).toBool());
        enableIPv6 = s.value("enableIPv6", true).toBool();
        forceTCP = s.value("forceTCP", false).toBool();
        enableLanDiscovery = s.value("enableLanDiscovery", true).toBool();
    }
    s.endGroup();

    s.beginGroup("Widgets");
    {
        QList<QString> objectNames = s.childKeys();
        for (const QString& name : objectNames)
            widgetSettings[name] = s.value(name).toByteArray();
    }
    s.endGroup();

    s.beginGroup("GUI");
    {
        showWindow = s.value(openWindowOnMessageKey, false).toBool();
        notify = s.value("notify", true).toBool();
        desktopNotify = s.value("desktopNotify", true).toBool();
        // KHANDAQ (GRP-08, 10.12.2026): the computer's, from before each profile kept its own.
        legacyGroupAlwaysNotify = s.value("groupAlwaysNotify");
        groupAlwaysNotify = legacyGroupAlwaysNotify.isValid() ? legacyGroupAlwaysNotify.toBool() : true;
        groupchatPosition = s.value("groupchatPosition", true).toBool();
        separateWindow = s.value("separateWindow", false).toBool();
        dontGroupWindows = s.value("dontGroupWindows", false).toBool();
        showIdenticons = s.value("showIdenticons", true).toBool();

        const QString DEFAULT_SMILEYS = ":/smileys/emojione/emoticons.xml";
        smileyPack = s.value("smileyPack", DEFAULT_SMILEYS).toString();
        if (!QFile::exists(smileyPack)) {
            smileyPack = DEFAULT_SMILEYS;
        }

        emojiFontPointSize = s.value("emojiFontPointSize", 24).toInt();
        firstColumnHandlePos = s.value("firstColumnHandlePos", 50).toInt();
        secondColumnHandlePosFromRight = s.value("secondColumnHandlePosFromRight", 50).toInt();
        timestampFormat = s.value("timestampFormat", "hh:mm:ss").toString();
        dateFormat = s.value("dateFormat", "yyyy-MM-dd").toString();
        minimizeOnClose = s.value("minimizeOnClose", false).toBool();
        minimizeToTray = s.value("minimizeToTray", false).toBool();
        lightTrayIcon = s.value("lightTrayIcon", false).toBool();
        useEmoticons = s.value("useEmoticons", true).toBool();
        hideLivingEmoji = s.value("hideLivingEmoji", false).toBool();
        // KHANDAQ (task 27): whatever draws without Settings of its own reads it there.
        EmojiShown::setHidesLivingBeings(hideLivingEmoji);
        showGroupJoinLeaveMessages = s.value("showGroupJoinLeaveMessages", false).toBool();
        spellCheckingEnabled = s.value("spellCheckingEnabled", true).toBool();
        themeColor = s.value("themeColor", 0).toInt();
        // KHANDAQ (task 16): the mode belongs to each profile (loadPersonal). Until one opens, the
        // app follows the system; the mode of before stays here for the profiles that take it
        // when they first open.
        legacyThemeMode = s.value("themeMode");
        themeMode = ThemeMode::System;
        style = s.value("style", "").toString();
        if (style == "") // Default to Fusion if available, otherwise no style
        {
            if (QStyleFactory::keys().contains("Fusion"))
                style = "Fusion";
            else
                style = "None";
        }
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): Colored names in groups, on by default, as
        // every client draws the names of a group. The old "nameColors" is not read: nothing drew from
        // it since the redesign, and nearly every file holds the false written by default.
        nameColors = s.value("coloredNamesInGroups", true).toBool();
        // KHANDAQ (K5, X-2): a whole number until 0.2.109, a decimal since (87.5 is XS); both read as they were kept.
        bool number = false;
        const double storedScale = s.value("interfaceScale", 100).toDouble(&number);
        interfaceScale = number ? InterfaceScale::normalized(storedScale) : 100;
        voiceSpeed = Air::PlaybackSpeed::valid(
            s.value("voiceSpeed", Air::PlaybackSpeed::normal).toInt());
        recordsCircles = s.value("recordsCircles", false).toBool();
        recordSwitchSaid = s.value("recordSwitchSaid", false).toBool();
    }
    s.endGroup();

    s.beginGroup("Chat");
    {
        // KHANDAQ (task 16): the message font of before belongs to each profile too, as the mode;
        // a profile turns it into its message size (stage 4, loadPersonal).
        legacyChatMessageFont = s.value("chatMessageFont");
    }
    s.endGroup();

    s.beginGroup("State");
    {
        windowGeometry = s.value("windowGeometry", QByteArray()).toByteArray();
        windowState = s.value("windowState", QByteArray()).toByteArray();
        splitterState = s.value("splitterState", QByteArray()).toByteArray();
        dialogGeometry = s.value("dialogGeometry", QByteArray()).toByteArray();
        dialogSplitterState = s.value("dialogSplitterState", QByteArray()).toByteArray();
        dialogSettingsGeometry = s.value("dialogSettingsGeometry", QByteArray()).toByteArray();
    }
    s.endGroup();

    s.beginGroup("Audio");
    {
        inDev = s.value("inDev", "").toString();
        audioInDevEnabled = s.value("audioInDevEnabled", true).toBool();
        outDev = s.value("outDev", "").toString();
        audioOutDevEnabled = s.value("audioOutDevEnabled", true).toBool();
        audioInGainDecibel = s.value("inGain", 0).toReal();
        audioThreshold = s.value("audioThreshold", 0).toReal();
        outVolume = s.value("outVolume", 100).toInt();
        enableTestSound = s.value("enableTestSound", true).toBool();
        audioBitrate = Settings::audioQualityOf(s.value("audioBitrate", 64).toInt());
        echoCancellation = s.value("echoCancellation", true).toBool();
        noiseReduction = s.value("noiseReduction", true).toBool();
        autoMicLevel = s.value("autoMicLevel", true).toBool();
    }
    s.endGroup();

    s.beginGroup("Video");
    {
        videoDev = s.value("videoDev", "").toString();
        camVideoRes = s.value("camVideoRes", QRect()).toRect();
        screenRegion = s.value("screenRegion", QRect()).toRect();
        screenGrabbed = s.value("screenGrabbed", false).toBool();
        camVideoFPS = static_cast<quint16>(s.value("camVideoFPS", 0).toUInt());
        // KHANDAQ (task 55): Camera quality, HD for a key this version does not know.
        cameraQuality = Air::CameraQuality::fromKey(s.value("cameraQuality", QString()).toString());
        // KHANDAQ (CALL-04, 13.12.2026): the small window of a call.
        callOnTop = s.value("callOnTop", true).toBool();
        callWindowScreen = s.value("callWindowScreen", QString()).toString();
        callWindowPlaces.clear();
        const int places = s.beginReadArray("callWindowPlaces");
        for (int i = 0; i < places; ++i) {
            s.setArrayIndex(i);
            const QString screen = s.value("screen").toString();
            if (!screen.isEmpty()) {
                callWindowPlaces.insert(screen, QPoint(s.value("x").toInt(), s.value("y").toInt()));
            }
        }
        s.endArray();
    }
    s.endGroup();

    loaded = true;
}

void Settings::updateProfileData(Profile* profile, const QCommandLineParser* parser, bool newProfile)
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker{&bigLock};

        if (profile == nullptr) {
            qWarning() << QString("Could not load new settings (profile change to nullptr)");
            return;
        }
        // KHANDAQ (task 18, D7; DESIGN-spaces.md 3.3): a space is never the profile a start opens.
        if (!Spaces::isSpaceName(profile->getName())) {
            setCurrentProfile(profile->getName());
            saveGlobal();
        }
        loadPersonal(*profile, newProfile);
        if (parser) {
            applyCommandLineOptions(*parser);
        }
    }
    // KHANDAQ (task 16): the profile's appearance takes over before the main window is made;
    // told outside the lock, as AirStyle repaints the start window into it.
    announceAppearance(before);
}

/**
 * Verifies that commandline proxy settings are at least reasonable. Does not verify provided IP
 * or hostname addresses are valid. Code duplication with Settings::applyCommandLineOptions, which
 * also verifies arguments, should be removed in a future refactor.
 * @param parser QCommandLineParser instance
 */
bool Settings::verifyProxySettings(const QCommandLineParser& parser)
{
    QString IPv6SettingString = parser.value("I").toLower();
    QString LANSettingString = parser.value("L").toLower();
    QString UDPSettingString = parser.value("U").toLower();
    QString proxySettingString = parser.value("proxy").toLower();
    QStringList proxySettingStrings = proxySettingString.split(":");

    const QString SOCKS5 = QStringLiteral("socks5");
    const QString HTTP = QStringLiteral("http");
    const QString NONE = QStringLiteral("none");
    const QString ON = QStringLiteral("on");
    const QString OFF = QStringLiteral("off");

    // Check for incompatible settings
    bool activeProxyType = false;

    if (parser.isSet("P")) {
        activeProxyType = proxySettingStrings[0] == SOCKS5 || proxySettingStrings[0] == HTTP;
    }

    if (parser.isSet("I")) {
        if (!(IPv6SettingString == ON || IPv6SettingString == OFF)) {
            qCritical() << "Unable to parse IPv6 setting.";
            return false;
        }
    }

    if (parser.isSet("U")) {
        if (!(UDPSettingString == ON || UDPSettingString == OFF)) {
            qCritical() << "Unable to parse UDP setting.";
            return false;
        }
    }

    if (parser.isSet("L")) {
        if (!(LANSettingString == ON || LANSettingString == OFF)) {
            qCritical() << "Unable to parse LAN setting.";
            return false;
        }
    }
    if (activeProxyType && UDPSettingString == ON) {
        qCritical() << "Cannot set UDP on with proxy.";
        return false;
    }

    if (activeProxyType && LANSettingString == ON) {
        qCritical() << "Cannot use LAN discovery with proxy.";
        return false;
    }

    if (LANSettingString == ON && UDPSettingString == OFF) {
        qCritical() << "Incompatible UDP/LAN settings.";
        return false;
    }

    if (parser.isSet("P")) {
        if (proxySettingStrings[0] == NONE) {
            // slightly lazy check here, accepting 'NONE[:.*]' is fine since no other
            // arguments will be investigated when proxy settings are applied.
            return true;
        }
        // Since the first argument isn't 'none', verify format of remaining arguments
        if (proxySettingStrings.size() != 3) {
            qCritical() << "Invalid number of proxy arguments.";
            return false;
        }

        if (!(proxySettingStrings[0] == SOCKS5 || proxySettingStrings[0] == HTTP)) {
            qCritical() << "Unable to parse proxy type.";
            return false;
        }

        // TODO(Kriby): Sanity check IPv4/IPv6 addresses/hostnames?

        int portNumber = proxySettingStrings[2].toInt();
        if (!(portNumber > 0 && portNumber < 65536)) {
            // KHANDAQ (NET-02): it was said and taken anyway, and a port 0 stored this way sent Tox past the proxy.
            qCritical() << "Invalid port number range.";
            return false;
        }
        // KHANDAQ (NET-02, docs/NETWORK.md rule 47): an address no proxy can be at is refused here too.
        if (ToxOptions::proxyFault(proxySettingStrings[1], static_cast<quint16>(portNumber))
            != ToxOptions::ProxyFault::None) {
            qCritical() << "Invalid proxy address.";
            return false;
        }
    }
    return true;
}

/**
 * Applies command line options on top of loaded settings. Fails without changes if attempting to
 * apply contradicting settings.
 * @param parser QCommandLineParser instance
 * @return Success indicator (success = true)
 */
bool Settings::applyCommandLineOptions(const QCommandLineParser& parser)
{
    if (!verifyProxySettings(parser)) {
        return false;
    }

    QString IPv6Setting = parser.value("I").toUpper();
    QString LANSetting = parser.value("L").toUpper();
    QString UDPSetting = parser.value("U").toUpper();
    QString proxySettingString = parser.value("proxy").toUpper();
    QStringList proxySettings = proxySettingString.split(":");

    const QString SOCKS5 = QStringLiteral("SOCKS5");
    const QString HTTP = QStringLiteral("HTTP");
    const QString NONE = QStringLiteral("NONE");
    const QString ON = QStringLiteral("ON");
    const QString OFF = QStringLiteral("OFF");


    if (parser.isSet("I")) {
        enableIPv6 = IPv6Setting == ON;
        qDebug() << QString("Setting IPv6 %1.").arg(IPv6Setting);
    }

    if (parser.isSet("P")) {
        qDebug() << QString("Setting proxy type to %1.").arg(proxySettings[0]);

        quint16 portNumber = 0;
        QString address = "";

        if (proxySettings[0] == NONE) {
            proxyType = ICoreSettings::ProxyType::ptNone;
        } else {
            if (proxySettings[0] == SOCKS5) {
                proxyType = ICoreSettings::ProxyType::ptSOCKS5;
            } else if (proxySettings[0] == HTTP) {
                proxyType = ICoreSettings::ProxyType::ptHTTP;
            } else {
                qCritical() << "Failed to set valid proxy type";
                assert(false); // verifyProxySettings should've made this impossible
            }

            forceTCP = true;
            enableLanDiscovery = false;

            address = proxySettings[1];
            portNumber = static_cast<quint16>(proxySettings[2].toInt());
        }


        proxyAddr = address;
        qDebug() << QString("Setting proxy address to %1.").arg(address);
        proxyPort = portNumber;
        qDebug() << QString("Setting port number to %1.").arg(portNumber);
    }

    if (parser.isSet("U")) {
        bool shouldForceTCP = UDPSetting == OFF;
        if (!shouldForceTCP && proxyType != ICoreSettings::ProxyType::ptNone) {
            qDebug() << "Cannot use UDP with proxy; disable proxy explicitly with '-P none'.";
        } else {
            forceTCP = shouldForceTCP;
            qDebug() << QString("Setting UDP %1.").arg(UDPSetting);
        }

        // LANSetting == ON is caught by verifyProxySettings, the OFF check removes needless debug
        if (shouldForceTCP && !(LANSetting == OFF) && enableLanDiscovery) {
            qDebug() << "Cannot perform LAN discovery without UDP; disabling LAN discovery.";
            enableLanDiscovery = false;
        }
    }

    if (parser.isSet("L")) {
        bool shouldEnableLAN = LANSetting == ON;

        if (shouldEnableLAN && proxyType != ICoreSettings::ProxyType::ptNone) {
            qDebug()
                << "Cannot use LAN discovery with proxy; disable proxy explicitly with '-P none'.";
        } else if (shouldEnableLAN && forceTCP) {
            qDebug() << "Cannot use LAN discovery without UDP; enable UDP explicitly with '-U on'.";
        } else {
            enableLanDiscovery = shouldEnableLAN;
            qDebug() << QString("Setting LAN Discovery %1.").arg(LANSetting);
        }
    }
    return true;
}

void Settings::loadPersonal(const Profile& profile, bool newProfile)
{
    QMutexLocker locker{&bigLock};

    loadedProfile = &profile;
    loadPersonal(profile.getName(), profile.getPasskey(), newProfile);
}

void Settings::loadPersonal(QString profileName, const ToxEncrypt* passkey, bool newProfile)
{
    QMutexLocker locker{&bigLock};

    QDir dir(paths.getSettingsDirPath());
    QString filePath = dir.filePath(globalSettingsFile);

    // load from a profile specific friend data list if possible
    QString tmp = dir.filePath(profileName + ".ini");
    // KHANDAQ (task 18, D7): a space reads only its own file, never the global one, which the main space writes.
    const bool space = Spaces::isSpaceName(profileName);
    if (space || QFile(tmp).exists()) { // otherwise, filePath remains the global file
        filePath = tmp;
    }

    qDebug() << "Loading personal settings from" << filePath;

    SettingsSerializer ps(filePath, passkey);
    ps.load();
    friendLst.clear();

    ps.beginGroup("Version");
    {
        const auto defaultVersion = newProfile ? PERSONAL_SETTINGS_VERSION : 0;
        personalSettingsVersion = ps.value("settingsVersion", defaultVersion).toInt();
    }
    ps.endGroup();

    auto upgradeSuccess = PersonalSettingsUpgrader::doUpgrade(ps, personalSettingsVersion, PERSONAL_SETTINGS_VERSION);
    if (!upgradeSuccess) {
        messageBoxManager.showError(tr("Failed to load personal settings"),
            tr("Unable to upgrade settings from version %1 to version %2. Cannot start Khandaq.")
            .arg(personalSettingsVersion)
            .arg(PERSONAL_SETTINGS_VERSION));
        std::terminate();
        return;
    }
    personalSettingsVersion = PERSONAL_SETTINGS_VERSION;

    ps.beginGroup("Privacy");
    {
        typingNotification = ps.value("typingNotification", true).toBool();
        sendReadReceipts = ps.value("sendReadReceipts", true).toBool();
        const qint64 autoDelete = ps.value("autoDeleteDefault", 0).toLongLong();
        autoDeleteDefault = Air::AutoDelete::validPeriod(autoDelete) ? autoDelete : 0;
        // KHANDAQ (task 18, D7; DESIGN-spaces.md 9.7, F17): on in a new second space, off in the main one.
        blockScreenshots = ps.value("blockScreenshots", space).toBool();
        const int interval = ps.value("lockInterval", 60).toInt();
        lockInterval = LockTries::autolockIntervals().contains(interval) ? interval : 60;
        enableLogging = ps.value("enableLogging", true).toBool();
        // KHANDAQ (GRP-09, 10.12.2026): the members hidden here; the keys of blackList, which
        // dropped what they sent, stay hidden (docs/DESIGN-group-mentions-hidden.md 3.1).
        const QVariant hidden = ps.value("hiddenMembers");
        hiddenMembers = Air::hiddenKeys(
            (hidden.isValid() ? hidden : ps.value("blackList")).toString().split('\n'));
    }
    ps.endGroup();

    // KHANDAQ (task 18, D6; DESIGN-spaces.md 9.2): a profile without a level takes the one Hide message text maps
    // to, and with it on, the system notification stays without the name until a level is picked.
    ps.beginGroup("Notifications");
    {
        const QVariant stored = ps.value("notifyLevel");
        if (stored.isValid()) {
            notifyLevel = Air::Notify::levelOf(stored.toInt());
            notifyNameless = ps.value("notifyNameless", false).toBool();
        } else if (space) {
            // KHANDAQ (task 18, D7; DESIGN-spaces.md 9.2, F9): a second space starts at Off.
            notifyLevel = Air::Notify::Level::Off;
            notifyNameless = false;
        } else {
            notifyLevel = Air::Notify::levelOfHide(notifyHide);
            notifyNameless = notifyHide;
        }
        // KHANDAQ (GRP-08, 10.12.2026): Only when someone mentions you is the profile's; one
        // without it takes what khandaq.ini held for every profile, a new one starts with it off.
        const QVariant mentionsOnly = ps.value("groupMentionsOnly");
        if (mentionsOnly.isValid()) {
            groupAlwaysNotify = !mentionsOnly.toBool();
        } else {
            groupAlwaysNotify = newProfile || !legacyGroupAlwaysNotify.isValid()
                                || legacyGroupAlwaysNotify.toBool();
        }
    }
    ps.endGroup();

    ps.beginGroup("Friends");
    {
        int size = ps.beginReadArray("Friend");
        friendLst.reserve(size);
        for (int i = 0; i < size; i++) {
            ps.setArrayIndex(i);
            friendProp fp{ps.value("addr").toString()};
            fp.alias = ps.value("alias").toString();
            fp.note = ps.value("note").toString();
            fp.autoAcceptDir = ps.value("autoAcceptDir").toString();

            if (fp.autoAcceptDir == "")
                fp.autoAcceptDir = ps.value("autoAccept").toString();

            fp.autoAcceptCall =
                Settings::AutoAcceptCallFlags(QFlag(ps.value("autoAcceptCall", 0).toInt()));
            fp.autoGroupInvite = ps.value("autoGroupInvite").toBool();
            fp.circleID = ps.value("circle", -1).toInt();

            if (getEnableLogging())
                fp.activity = ps.value("activity", QDateTime()).toDateTime();
            fp.wakeAddress = ps.value("wakeAddress").toString();
            fp.wakeAddressMs = ps.value("wakeAddressMs", 0).toLongLong();
            fp.wakeAddressDead = ps.value("wakeAddressDead", false).toBool();
            fp.pushPreviewKey = pushPreviewKeyOf(ps.value("pushPreviewKey").toString());
            fp.groupPresence = groupHashesOf(ps.value("groupPresence").toString());
            fp.groupWake = groupHashesOf(ps.value("groupWake").toString());
            friendLst.insert(ToxPk(fp.addr).getByteArray(), fp);
        }
        ps.endArray();
    }
    ps.endGroup();

    ps.beginGroup("Requests");
    {
        int size = ps.beginReadArray("Request");
        friendRequests.clear();
        friendRequests.reserve(size);
        for (int i = 0; i < size; i++) {
            ps.setArrayIndex(i);
            Request request;
            request.address = ps.value("addr").toString();
            request.message = ps.value("message").toString();
            request.read = ps.value("read").toBool();
            friendRequests.push_back(request);
        }
        ps.endArray();
    }
    ps.endGroup();

    bool compactBefore = true;
    ps.beginGroup("GUI");
    {
        compactBefore = ps.value("compactLayout", true).toBool();
        // split() and removeAll() rather than Qt::SkipEmptyParts, which Qt 5.12 lacks.
        favoriteChats = ps.value("favoriteChats", QString()).toString().split('\n');
        favoriteChats.removeAll(QString());
        pinnedChats = ps.value("pinnedChats", QString()).toString().split('\n');
        pinnedChats.removeAll(QString());
        savedUnpinned = ps.value("savedUnpinned", false).toBool();
        doubleTapReaction = ps.value("doubleTapReaction", QString()).toString();
        airLocalStore = ps.value("airLocalStore", QString()).toString().toUtf8();
        sortingMode = static_cast<FriendListSortingMode>(
            ps.value("friendSortingMethod", static_cast<int>(FriendListSortingMode::Name)).toInt());
    }
    ps.endGroup();

    // KHANDAQ (task 16): the appearance of the profile (design/DESIGN.md, "One appearance
    // document"). One that holds none yet shows what it showed before: the mode and the message
    // font of khandaq.ini and the density of its own list; a new one the defaults.
    ps.beginGroup("Appearance");
    {
        AppearanceDocument stored;
        const bool kept = stored.read(ps.value("document").toString().toUtf8());
        appearance = stored;
        // KHANDAQ (task 16, stage 4): a message font chosen before stage 4, kept beside the
        // document or in khandaq.ini, becomes the message size nearest to its pixels; its family
        // is dropped (design/DESIGN.md, "Migration").
        QVariant chosenFont;
        if (kept) {
            themeMode = themeModeOf(appearance.mode());
            chosenFont = ps.value("messageFont");
        } else if (newProfile) {
            themeMode = ThemeMode::System;
        } else {
            themeMode = legacyThemeModeOf(legacyThemeMode, themeColor);
            chosenFont = legacyChatMessageFont;
        }
        if (!appearance.hasMessageSize()) {
            const double size = messageSizeOfChosenFont(chosenFont);
            if (size != AppearanceDocument::Text().messageSize) {
                AppearanceDocument::Text text = appearance.text();
                text.messageSize = size;
                appearance.setText(text);
            }
        }
        const auto densityBefore = compactBefore ? AppearanceDocument::Density::Compact
                                                 : AppearanceDocument::Density::Regular;
        compactLayout = appearance.density(densityBefore) == AppearanceDocument::Density::Compact;
    }
    ps.endGroup();

    ps.beginGroup("Groups");
    {
        pendingGroupLeaves = ps.value("pendingLeaves", QString()).toString();
        unsyncedGroupJoins = ps.value("unsyncedJoins", QString()).toString();
        unsyncedGroupPasswords = ps.value("unsyncedPasswords", QString()).toString();
        waitingGroupJoins = ps.value("waitingJoins", QString()).toString();
        groupSelfNames = ps.value("selfNames", QString()).toString();
    }
    ps.endGroup();

    ps.beginGroup("Proxy");
    {
        proxyType = static_cast<ProxyType>(ps.value("proxyType", 0 /* ProxyType::None */).toInt());
        proxyType = fixInvalidProxyType(proxyType);
        proxyAddr = ps.value("proxyAddr", proxyAddr).toString();
        proxyPort = static_cast<quint16>(ps.value("proxyPort", proxyPort).toUInt());
    }
    ps.endGroup();

    ps.beginGroup("Circles");
    {
        int size = ps.beginReadArray("Circle");
        circleLst.clear();
        circleLst.reserve(size);
        for (int i = 0; i < size; i++) {
            ps.setArrayIndex(i);
            circleProp cp;
            cp.name = ps.value("name").toString();
            cp.expanded = ps.value("expanded", true).toBool();
            circleLst.push_back(cp);
        }
        ps.endArray();
    }
    ps.endGroup();
}

/**
 * @brief Forgets the profile whose personal settings were loaded, as it goes away.
 *
 * KHANDAQ (redesign E17): after Log out or deleting the profile the login screen has no profile, and
 * quitting from it saved the personal settings of the deleted one through a dangling pointer, which
 * crashed on exit. With none loaded, savePersonal() saves nothing until the next login loads one.
 */
void Settings::unloadPersonal(const Profile& profile)
{
    {
        QMutexLocker locker{&bigLock};
        if (loadedProfile != &profile) {
            return;
        }
        loadedProfile = nullptr;
    }
    // KHANDAQ (task 16, stage 3, part 3): no folder of photos until the next profile opens.
    wallpaperPhotos.close();
    leaveProfileAppearance();
}

/**
 * @brief KHANDAQ (task 16): the start window and the choice of a profile follow the system in the
 * app's font, whatever the profile that closed chose (design/DESIGN.md, "Before a profile is
 * open"). The profile's own values are saved before it closes.
 */
void Settings::leaveProfileAppearance()
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker{&bigLock};
        themeMode = ThemeMode::System;
        appearance = AppearanceDocument();
    }
    announceAppearance(before);
}

Settings::AppearanceInForce Settings::appearanceInForce() const
{
    QMutexLocker locker{&bigLock};
    const bool custom = appearance.themeChoice() == QLatin1String("custom");
    return AppearanceInForce{themeMode,
                             appearance.text(),
                             compactLayout,
                             appearance.theme(false).base,
                             appearance.black(),
                             custom,
                             custom ? appearance.colours() : AppearanceDocument::Colours(),
                             appearance.background(),
                             appearance.chatBackgrounds()};
}

void Settings::announceAppearance(const AppearanceInForce& before)
{
    const AppearanceInForce now = appearanceInForce();
    if (now.mode != before.mode) {
        emit themeModeChanged(static_cast<int>(now.mode));
    }
    if (now.text != before.text) {
        emit messageTextChanged();
    }
    if (now.compact != before.compact) {
        emit compactLayoutChanged(now.compact);
    }
    if (now.base != before.base || now.black != before.black || now.custom != before.custom
        || now.colours != before.colours) {
        emit appearancePaletteChanged();
    }
    if (now.wallpaper != before.wallpaper || now.chatWallpapers != before.chatWallpapers) {
        emit chatWallpaperChanged();
    }
}

void Settings::resetToDefault()
{
    // To stop saving
    loaded = false;

    // Remove file with profile settings
    QDir dir(paths.getSettingsDirPath());
    QString localPath = dir.filePath(loadedProfile->getName() + ".ini");
    QFile local(localPath);
    if (local.exists())
        local.remove();
}

/**
 * @brief Asynchronous, saves the global settings.
 */
void Settings::saveGlobal()
{
    // KHANDAQ (task 18, D7; DESIGN-spaces.md 3.3, 13): the global settings are the main space's to write; while a
    // second space is live they stay as the main space left them.
    if (Spaces::live())
        return;
    if (QThread::currentThread() != settingsThread)
        return (void)QMetaObject::invokeMethod(this, "saveGlobal");

    QMutexLocker locker{&bigLock};
    if (!loaded)
        return;

    QString path = paths.getSettingsDirPath() + globalSettingsFile;
    qDebug() << "Saving global settings at " + path;

    QSettings s(path, QSettings::IniFormat);
    s.setIniCodec("UTF-8");

    s.clear();

    s.beginGroup("Login");
    {
        s.setValue("autoLogin", autoLogin);
        s.setValue("loggedOut", loggedOut);
    }
    s.endGroup();

    s.beginGroup("General");
    {
        s.setValue("translation", translation);
        s.setValue("showSystemTray", showSystemTray);
        s.setValue("autostartInTray", autostartInTray);
        s.setValue("closeToTray", closeToTray);
        s.setValue("lockErase", lockErase);
        s.setValue("currentProfile", currentProfile);
        s.setValue("autoAwayTime", autoAwayTime);
        s.setValue("checkUpdates", checkUpdates);
        s.setValue("updateLastCheck", updateLastCheck);
        if (!updateHighestSeenLegacy.isEmpty()) {
            s.setValue("updateHighestSeen", updateHighestSeenLegacy);
        }
        s.setValue("updateManifestSerial", updateManifestSerial);
        s.setValue("notifySound", notifySound);
        s.setValue("notifyHide", notifyHide);
        s.setValue("busySound", busySound);
        s.setValue("inChatSounds", inChatSounds);
        s.setValue("soundSet", soundSet);
        s.setValue("autoSaveEnabled", autoSaveEnabled);
        s.setValue("autoAcceptMaxSize", static_cast<qlonglong>(autoAcceptMaxSize));
        s.setValue(autoDownloadAppliedKey, true);
        s.setValue("globalAutoAcceptDir", globalAutoAcceptDir);
        s.setValue("stylePreference", static_cast<int>(stylePreference));
    }
    s.endGroup();

    s.beginGroup("UpdateHighestSeen");
    {
        for (auto seen = updateHighestSeen.constBegin(); seen != updateHighestSeen.constEnd(); ++seen) {
            s.setValue(seen.key(), seen.value());
        }
    }
    s.endGroup();

    s.beginGroup("Update");
    {
        for (auto kept = updateState.constBegin(); kept != updateState.constEnd(); ++kept) {
            s.setValue(kept.key(), kept.value());
        }
    }
    s.endGroup();

    s.beginGroup("Advanced");
    {
        s.setValue("makeToxPortable", paths.isPortable());
        s.setValue("enableIPv6", enableIPv6);
        s.setValue("forceTCP", forceTCP);
        s.setValue("enableLanDiscovery", enableLanDiscovery);
        s.setValue("dbSyncType", static_cast<int>(dbSyncType));
    }
    s.endGroup();

    s.beginGroup("Widgets");
    {
        const QList<QString> widgetNames = widgetSettings.keys();
        for (const QString& name : widgetNames)
            s.setValue(name, widgetSettings.value(name));
    }
    s.endGroup();

    s.beginGroup("GUI");
    {
        s.setValue(openWindowOnMessageKey, showWindow);
        s.setValue("notify", notify);
        s.setValue("desktopNotify", desktopNotify);
        // KHANDAQ (GRP-08, 10.12.2026): as it was read, for the profiles that take it when they
        // first open (loadPersonal).
        if (legacyGroupAlwaysNotify.isValid()) {
            s.setValue("groupAlwaysNotify", legacyGroupAlwaysNotify);
        }
        s.setValue("separateWindow", separateWindow);
        s.setValue("dontGroupWindows", dontGroupWindows);
        s.setValue("groupchatPosition", groupchatPosition);
        s.setValue("showIdenticons", showIdenticons);

        s.setValue("smileyPack", smileyPack);
        s.setValue("emojiFontPointSize", emojiFontPointSize);
        s.setValue("firstColumnHandlePos", firstColumnHandlePos);
        s.setValue("secondColumnHandlePosFromRight", secondColumnHandlePosFromRight);
        s.setValue("timestampFormat", timestampFormat);
        s.setValue("dateFormat", dateFormat);
        s.setValue("minimizeOnClose", minimizeOnClose);
        s.setValue("minimizeToTray", minimizeToTray);
        s.setValue("lightTrayIcon", lightTrayIcon);
        s.setValue("useEmoticons", useEmoticons);
        s.setValue("hideLivingEmoji", hideLivingEmoji);
        s.setValue("themeColor", themeColor);
        // KHANDAQ (task 16): as it was read, for the profiles that have not opened since.
        if (legacyThemeMode.isValid()) {
            s.setValue("themeMode", legacyThemeMode);
        }
        s.setValue("interfaceScale", interfaceScale);
        s.setValue("voiceSpeed", voiceSpeed);
        s.setValue("recordsCircles", recordsCircles);
        s.setValue("recordSwitchSaid", recordSwitchSaid);
        s.setValue("style", style);
        s.setValue("coloredNamesInGroups", nameColors);
        s.setValue("showGroupJoinLeaveMessages", showGroupJoinLeaveMessages);
        s.setValue("spellCheckingEnabled", spellCheckingEnabled);
    }
    s.endGroup();

    s.beginGroup("Chat");
    {
        if (legacyChatMessageFont.isValid()) {
            s.setValue("chatMessageFont", legacyChatMessageFont);
        }
    }
    s.endGroup();

    s.beginGroup("State");
    {
        s.setValue("windowGeometry", windowGeometry);
        s.setValue("windowState", windowState);
        s.setValue("splitterState", splitterState);
        s.setValue("dialogGeometry", dialogGeometry);
        s.setValue("dialogSplitterState", dialogSplitterState);
        s.setValue("dialogSettingsGeometry", dialogSettingsGeometry);
    }
    s.endGroup();

    s.beginGroup("Audio");
    {
        s.setValue("inDev", inDev);
        s.setValue("audioInDevEnabled", audioInDevEnabled);
        s.setValue("outDev", outDev);
        s.setValue("audioOutDevEnabled", audioOutDevEnabled);
        s.setValue("inGain", audioInGainDecibel);
        s.setValue("audioThreshold", audioThreshold);
        s.setValue("outVolume", outVolume);
        s.setValue("enableTestSound", enableTestSound);
        s.setValue("audioBitrate", audioBitrate);
        s.setValue("echoCancellation", echoCancellation);
        s.setValue("noiseReduction", noiseReduction);
        s.setValue("autoMicLevel", autoMicLevel);
    }
    s.endGroup();

    s.beginGroup("Video");
    {
        s.setValue("videoDev", videoDev);
        s.setValue("camVideoRes", camVideoRes);
        s.setValue("camVideoFPS", camVideoFPS);
        s.setValue("cameraQuality", Air::CameraQuality::key(cameraQuality));
        s.setValue("screenRegion", screenRegion);
        s.setValue("screenGrabbed", screenGrabbed);
        s.setValue("callOnTop", callOnTop);
        s.setValue("callWindowScreen", callWindowScreen);
        // In the order of the screens' names, so that the file does not change with the hash.
        QStringList screens = callWindowPlaces.keys();
        screens.sort();
        s.beginWriteArray("callWindowPlaces", screens.size());
        for (int i = 0; i < screens.size(); ++i) {
            s.setArrayIndex(i);
            const QPoint at = callWindowPlaces.value(screens.at(i));
            s.setValue("screen", screens.at(i));
            s.setValue("x", at.x());
            s.setValue("y", at.y());
        }
        s.endArray();
    }
    s.endGroup();

    s.beginGroup("Version");
    {
        s.setValue("settingsVersion", globalSettingsVersion);
    }
    s.endGroup();
}

/**
 * @brief Asynchronous, saves the profile.
 */
void Settings::savePersonal()
{
    if (!loadedProfile) {
        qDebug() << "Could not save personal settings because there is no active profile";
        return;
    }
    // KHANDAQ (task 18, X3): the save runs later, on the settings thread, and the profile can change its key before
    // it does. The queued call holds the key it was given, which lives until that save is done.
    const QString profileName = loadedProfile->getName();
    const std::shared_ptr<const ToxEncrypt> passkey = loadedProfile->getSharedPasskey();
    QMetaObject::invokeMethod(this, [this, profileName, passkey] { savePersonal(profileName, passkey.get()); });
}

void Settings::savePersonal(QString profileName, const ToxEncrypt* passkey)
{
    QMutexLocker locker{&bigLock};
    if (!loaded)
        return;

    QString path = paths.getSettingsDirPath() + profileName + ".ini";

    qDebug() << "Saving personal settings at " << path;

    SettingsSerializer ps(path, passkey);
    ps.beginGroup("Friends");
    {
        ps.beginWriteArray("Friend", friendLst.size());
        int index = 0;
        for (auto& frnd : friendLst) {
            ps.setArrayIndex(index);
            ps.setValue("addr", frnd.addr);
            ps.setValue("alias", frnd.alias);
            ps.setValue("note", frnd.note);
            ps.setValue("autoAcceptDir", frnd.autoAcceptDir);
            ps.setValue("autoAcceptCall", static_cast<int>(frnd.autoAcceptCall));
            ps.setValue("autoGroupInvite", frnd.autoGroupInvite);
            ps.setValue("circle", frnd.circleID);

            if (getEnableLogging())
                ps.setValue("activity", frnd.activity);
            if (!frnd.wakeAddress.isEmpty()) {
                ps.setValue("wakeAddress", frnd.wakeAddress);
                ps.setValue("wakeAddressMs", frnd.wakeAddressMs);
                ps.setValue("wakeAddressDead", frnd.wakeAddressDead);
            }
            if (!frnd.pushPreviewKey.isEmpty()) {
                ps.setValue("pushPreviewKey", QString::fromLatin1(frnd.pushPreviewKey.toHex()));
            }
            if (!frnd.groupPresence.isEmpty()) {
                ps.setValue("groupPresence", groupHashesText(frnd.groupPresence));
            }
            if (!frnd.groupWake.isEmpty()) {
                ps.setValue("groupWake", groupHashesText(frnd.groupWake));
            }

            ++index;
        }
        ps.endArray();
    }
    ps.endGroup();

    ps.beginGroup("Requests");
    {
        ps.beginWriteArray("Request", friendRequests.size());
        int index = 0;
        for (auto& request : friendRequests) {
            ps.setArrayIndex(index);
            ps.setValue("addr", request.address);
            ps.setValue("message", request.message);
            ps.setValue("read", request.read);

            ++index;
        }
        ps.endArray();
    }
    ps.endGroup();

    // KHANDAQ (task 16): the appearance of the profile, its document. The message font kept
    // beside it before stage 4 is its message size now (loadPersonal); the file is written anew,
    // so the old key goes.
    ps.beginGroup("Appearance");
    {
        appearance.setMode(documentModeOf(themeMode));
        appearance.setDensity(compactLayout ? AppearanceDocument::Density::Compact
                                            : AppearanceDocument::Density::Regular);
        ps.setValue("document", QString::fromUtf8(appearance.toJson()));
    }
    ps.endGroup();

    ps.beginGroup("GUI");
    {
        ps.setValue("favoriteChats", favoriteChats.join('\n'));
        ps.setValue("pinnedChats", pinnedChats.join('\n'));
        ps.setValue("savedUnpinned", savedUnpinned);
        ps.setValue("doubleTapReaction", doubleTapReaction);
        ps.setValue("airLocalStore", QString::fromUtf8(airLocalStore));
        ps.setValue("friendSortingMethod", static_cast<int>(sortingMode));
    }
    ps.endGroup();

    ps.beginGroup("Groups");
    {
        ps.setValue("pendingLeaves", pendingGroupLeaves);
        ps.setValue("unsyncedJoins", unsyncedGroupJoins);
        ps.setValue("unsyncedPasswords", unsyncedGroupPasswords);
        ps.setValue("waitingJoins", waitingGroupJoins);
        ps.setValue("selfNames", groupSelfNames);
    }
    ps.endGroup();

    ps.beginGroup("Proxy");
    {
        ps.setValue("proxyType", static_cast<int>(proxyType));
        ps.setValue("proxyAddr", proxyAddr);
        ps.setValue("proxyPort", proxyPort);
    }
    ps.endGroup();

    ps.beginGroup("Circles");
    {
        ps.beginWriteArray("Circle", circleLst.size());
        int index = 0;
        for (auto& circle : circleLst) {
            ps.setArrayIndex(index);
            ps.setValue("name", circle.name);
            ps.setValue("expanded", circle.expanded);
            ++index;
        }
        ps.endArray();
    }
    ps.endGroup();

    ps.beginGroup("Privacy");
    {
        ps.setValue("typingNotification", typingNotification);
        ps.setValue("sendReadReceipts", sendReadReceipts);
        ps.setValue("autoDeleteDefault", autoDeleteDefault);
        ps.setValue("blockScreenshots", blockScreenshots);
        ps.setValue("lockInterval", lockInterval);
        ps.setValue("enableLogging", enableLogging);
        ps.setValue("hiddenMembers", hiddenMembers.join('\n'));
    }
    ps.endGroup();

    ps.beginGroup("Notifications");
    {
        ps.setValue("notifyLevel", static_cast<int>(notifyLevel));
        ps.setValue("notifyNameless", notifyNameless);
        ps.setValue("groupMentionsOnly", !groupAlwaysNotify);
    }
    ps.endGroup();

    ps.beginGroup("Version");
    {
        ps.setValue("settingsVersion", personalSettingsVersion);
    }
    ps.endGroup();
    ps.save();
}

int Settings::writtenPersonalVersion()
{
    return PERSONAL_SETTINGS_VERSION;
}

uint32_t Settings::makeProfileId(const QString& profile)
{
    QByteArray data = QCryptographicHash::hash(profile.toUtf8(), QCryptographicHash::Md5);
    const uint32_t* dwords = reinterpret_cast<const uint32_t*>(data.constData());
    return dwords[0] ^ dwords[1] ^ dwords[2] ^ dwords[3];
}

Paths& Settings::getPaths()
{
    return paths;
}

bool Settings::getEnableTestSound() const
{
    QMutexLocker locker{&bigLock};
    return enableTestSound;
}

void Settings::setEnableTestSound(bool newValue)
{
    if (setVal(enableTestSound, newValue)) {
        emit enableTestSoundChanged(newValue);
    }
}

bool Settings::getEchoCancellation() const
{
    QMutexLocker locker{&bigLock};
    return echoCancellation;
}

void Settings::setEchoCancellation(bool enabled)
{
    if (setVal(echoCancellation, enabled)) {
        emit echoCancellationChanged(enabled);
    }
}

bool Settings::getNoiseReduction() const
{
    QMutexLocker locker{&bigLock};
    return noiseReduction;
}

void Settings::setNoiseReduction(bool enabled)
{
    if (setVal(noiseReduction, enabled)) {
        emit noiseReductionChanged(enabled);
    }
}

bool Settings::getAutoMicLevel() const
{
    QMutexLocker locker{&bigLock};
    return autoMicLevel;
}

void Settings::setAutoMicLevel(bool enabled)
{
    if (setVal(autoMicLevel, enabled)) {
        emit autoMicLevelChanged(enabled);
    }
}

bool Settings::getEnableIPv6() const
{
    QMutexLocker locker{&bigLock};
    return enableIPv6;
}

void Settings::setEnableIPv6(bool enabled)
{
    if (setVal(enableIPv6, enabled)) {
        emit enableIPv6Changed(enabled);
    }
}

bool Settings::getMakeToxPortable() const
{
    QMutexLocker locker{&bigLock};
    return paths.isPortable();
}

void Settings::setMakeToxPortable(bool newValue)
{
    bool changed = false;
    {
        QMutexLocker locker{&bigLock};
        auto const oldSettingsPath = paths.getSettingsDirPath() + globalSettingsFile;
        changed = paths.setPortable(newValue);
        if (changed) {
            QFile(oldSettingsPath).remove();
            saveGlobal();
            emit makeToxPortableChanged(newValue);
        }
    }
}

bool Settings::getAutorun() const
{
    QMutexLocker locker{&bigLock};

#ifdef QTOX_PLATFORM_EXT
    return Platform::getAutorun(*this);
#else
    return false;
#endif
}

void Settings::setAutorun(bool newValue)
{
#ifdef QTOX_PLATFORM_EXT
    bool autorun = Platform::getAutorun(*this);

    if (newValue != autorun) {
        Platform::setAutorun(*this, newValue);
        emit autorunChanged(autorun);
    }
#else
    std::ignore = newValue;
#endif
}

bool Settings::getAutostartInTray() const
{
    QMutexLocker locker{&bigLock};
    return autostartInTray;
}

QString Settings::getStyle() const
{
    QMutexLocker locker{&bigLock};
    return style;
}

void Settings::setStyle(const QString& newStyle)
{
    if (setVal(style, newStyle)) {
        emit styleChanged(style);
    }
}

bool Settings::getShowSystemTray() const
{
    QMutexLocker locker{&bigLock};
    return showSystemTray;
}

void Settings::setShowSystemTray(bool newValue)
{
    if (setVal(showSystemTray, newValue)) {
        emit showSystemTrayChanged(newValue);
    }
}

void Settings::setUseEmoticons(bool newValue)
{
    if (setVal(useEmoticons, newValue)) {
        emit useEmoticonsChanged(newValue);
    }
}

bool Settings::getUseEmoticons() const
{
    QMutexLocker locker{&bigLock};
    return useEmoticons;
}

void Settings::setHideLivingEmoji(bool newValue)
{
    EmojiShown::setHidesLivingBeings(newValue);
    if (setVal(hideLivingEmoji, newValue)) {
        emit hideLivingEmojiChanged(newValue);
    }
}

bool Settings::getHideLivingEmoji() const
{
    QMutexLocker locker{&bigLock};
    return hideLivingEmoji;
}

void Settings::setAutoSaveEnabled(bool newValue)
{
    if (setVal(autoSaveEnabled, newValue)) {
        emit autoSaveEnabledChanged(newValue);
    }
}

bool Settings::getAutoSaveEnabled() const
{
    QMutexLocker locker{&bigLock};
    return autoSaveEnabled;
}

void Settings::setAutostartInTray(bool newValue)
{
    if (setVal(autostartInTray, newValue)) {
        emit autostartInTrayChanged(newValue);
    }
}

bool Settings::getCloseToTray() const
{
    QMutexLocker locker{&bigLock};
    return closeToTray;
}

void Settings::setCloseToTray(bool newValue)
{
    if (setVal(closeToTray, newValue)) {
        emit closeToTrayChanged(newValue);
    }
}

bool Settings::getMinimizeToTray() const
{
    QMutexLocker locker{&bigLock};
    return minimizeToTray;
}

void Settings::setMinimizeToTray(bool newValue)
{
    if (setVal(minimizeToTray, newValue)) {
        emit minimizeToTrayChanged(newValue);
    }
}

bool Settings::getLightTrayIcon() const
{
    QMutexLocker locker{&bigLock};
    return lightTrayIcon;
}

void Settings::setLightTrayIcon(bool newValue)
{
    if (setVal(lightTrayIcon, newValue)) {
        emit lightTrayIconChanged(newValue);
    }
}

bool Settings::getShowGroupJoinLeaveMessages() const
{
    QMutexLocker locker{&bigLock};
    return showGroupJoinLeaveMessages;
}

void Settings::setShowGroupJoinLeaveMessages(bool newValue)
{
    if (setVal(showGroupJoinLeaveMessages, newValue)) {
        emit showGroupJoinLeaveMessagesChanged(newValue);
    }
}

bool Settings::getSpellCheckingEnabled() const
{
    const QMutexLocker locker{&bigLock};
    return spellCheckingEnabled;
}

void Settings::setSpellCheckingEnabled(bool newValue)
{
    if (setVal(spellCheckingEnabled, newValue)) {
        emit spellCheckingEnabledChanged(newValue);
    }
}

bool Settings::getNotifySound() const
{
    QMutexLocker locker{&bigLock};
    return notifySound;
}

void Settings::setNotifySound(bool newValue)
{
    if (setVal(notifySound, newValue)) {
        emit notifySoundChanged(newValue);
    }
}

Air::Notify::Level Settings::getNotifyLevel() const
{
    QMutexLocker locker{&bigLock};
    return notifyLevel;
}

void Settings::setNotifyLevel(Air::Notify::Level level)
{
    bool changed = false;
    {
        QMutexLocker locker{&bigLock};
        changed = notifyLevel != level || notifyNameless;
        notifyLevel = level;
        notifyNameless = false;
    }
    if (changed) {
        emit notifyLevelChanged(static_cast<int>(level));
    }
}

bool Settings::getNotifyNameless() const
{
    QMutexLocker locker{&bigLock};
    return notifyNameless;
}

bool Settings::getBusySound() const
{
    QMutexLocker locker{&bigLock};
    return busySound;
}

void Settings::setBusySound(bool newValue)
{
    if (setVal(busySound, newValue)) {
        emit busySoundChanged(newValue);
    }
}

bool Settings::getInChatSounds() const
{
    QMutexLocker locker{&bigLock};
    return inChatSounds;
}

void Settings::setInChatSounds(bool newValue)
{
    if (setVal(inChatSounds, newValue)) {
        emit inChatSoundsChanged(newValue);
    }
}

QString Settings::getSoundSet() const
{
    QMutexLocker locker{&bigLock};
    return soundSet;
}

void Settings::setSoundSet(const QString& newValue)
{
    if (setVal(soundSet, newValue)) {
        emit soundSetChanged(newValue);
    }
}

bool Settings::getGroupAlwaysNotify() const
{
    QMutexLocker locker{&bigLock};
    return groupAlwaysNotify;
}

void Settings::setGroupAlwaysNotify(bool newValue)
{
    if (setVal(groupAlwaysNotify, newValue)) {
        emit groupAlwaysNotifyChanged(newValue);
    }
}

QString Settings::getTranslation() const
{
    QMutexLocker locker{&bigLock};
    return Air::languageInEffect(translation, QLocale::system().uiLanguages());
}

QString Settings::getTranslationChoice() const
{
    QMutexLocker locker{&bigLock};
    return translation;
}

void Settings::setTranslation(const QString& newValue)
{
    if (setVal(translation, newValue)) {
        emit translationChanged(newValue);
    }
}

bool Settings::getForceTCP() const
{
    QMutexLocker locker{&bigLock};
    return forceTCP;
}

void Settings::setForceTCP(bool enabled)
{
    if (setVal(forceTCP, enabled)) {
        emit forceTCPChanged(enabled);
    }
}

bool Settings::getEnableLanDiscovery() const
{
    QMutexLocker locker{&bigLock};
    return enableLanDiscovery;
}

void Settings::setEnableLanDiscovery(bool enabled)
{
    if (setVal(enableLanDiscovery, enabled)) {
        emit enableLanDiscoveryChanged(enabled);
    }
}

QNetworkProxy Settings::getProxy() const
{
    QMutexLocker locker{&bigLock};

    QNetworkProxy proxy;
    switch (Settings::getProxyType()) {
    case ProxyType::ptNone:
        proxy.setType(QNetworkProxy::NoProxy);
        break;
    case ProxyType::ptSOCKS5:
        proxy.setType(QNetworkProxy::Socks5Proxy);
        break;
    case ProxyType::ptHTTP:
        proxy.setType(QNetworkProxy::HttpProxy);
        break;
    default:
        proxy.setType(QNetworkProxy::NoProxy);
        qWarning() << "Invalid proxy type, setting to NoProxy";
        break;
    }

    proxy.setHostName(Settings::getProxyAddr());
    proxy.setPort(Settings::getProxyPort());
    return proxy;
}

Settings::ProxyType Settings::getProxyType() const
{
    QMutexLocker locker{&bigLock};
    return proxyType;
}

void Settings::setProxyType(ProxyType newValue)
{
    if (setVal(proxyType, newValue)) {
        emit proxyTypeChanged(newValue);
    }
}

QString Settings::getProxyAddr() const
{
    QMutexLocker locker{&bigLock};
    return proxyAddr;
}

void Settings::setProxyAddr(const QString& address)
{
    if (setVal(proxyAddr, address)) {
        emit proxyAddressChanged(address);
    }
}

quint16 Settings::getProxyPort() const
{
    QMutexLocker locker{&bigLock};
    return proxyPort;
}

void Settings::setProxyPort(quint16 port)
{
    if (setVal(proxyPort, port)) {
        emit proxyPortChanged(port);
    }
}

QString Settings::getCurrentProfile() const
{
    QMutexLocker locker{&bigLock};
    return currentProfile;
}

uint32_t Settings::getCurrentProfileId() const
{
    QMutexLocker locker{&bigLock};
    return currentProfileId;
}

void Settings::setCurrentProfile(const QString& profile)
{
    bool updated = false;
    uint32_t newProfileId = 0;
    {
        QMutexLocker locker{&bigLock};

        if (profile != currentProfile) {
            currentProfile = profile;
            currentProfileId = makeProfileId(currentProfile);
            newProfileId = currentProfileId;
            updated = true;
        }
    }
    if (updated) {
        emit currentProfileIdChanged(newProfileId);
    }
}

bool Settings::getEnableLogging() const
{
    QMutexLocker locker{&bigLock};
    return enableLogging;
}

void Settings::setEnableLogging(bool newValue)
{
    if (setVal(enableLogging, newValue)) {
        emit enableLoggingChanged(newValue);
    }
}

int Settings::getAutoAwayTime() const
{
    QMutexLocker locker{&bigLock};
    return autoAwayTime;
}

/**
 * @brief Sets how long the user may stay idle, before online status is set to "away".
 * @param[in] newValue  the user idle duration in minutes
 * @note Values < 0 default to 10 minutes.
 */
void Settings::setAutoAwayTime(int newValue)
{
    if (newValue < 0) {
        newValue = 10;
    }

    if (setVal(autoAwayTime, newValue)) {
        emit autoAwayTimeChanged(newValue);
    }
}

QString Settings::getAutoAcceptDir(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};

    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->autoAcceptDir;

    return QString();
}

void Settings::setAutoAcceptDir(const ToxPk& id, const QString& dir)
{
    bool updated = false;
    {
        QMutexLocker locker{&bigLock};

        auto& frnd = getOrInsertFriendPropRef(id);

        if (frnd.autoAcceptDir != dir) {
            frnd.autoAcceptDir = dir;
            updated = true;
        }
    }
    if (updated) {
        emit autoAcceptDirChanged(id, dir);
    }
}

Settings::AutoAcceptCallFlags Settings::getAutoAcceptCall(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};

    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->autoAcceptCall;

    return Settings::AutoAcceptCallFlags();
}

void Settings::setAutoAcceptCall(const ToxPk& id, AutoAcceptCallFlags accept)
{
    bool updated = false;
    {
        QMutexLocker locker{&bigLock};

        auto& frnd = getOrInsertFriendPropRef(id);

        if (frnd.autoAcceptCall != accept) {
            frnd.autoAcceptCall = accept;
            updated = true;
        }
    }
    if (updated) {
        emit autoAcceptCallChanged(id, accept);
    }
}

bool Settings::getAutoGroupInvite(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};

    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end()) {
        return it->autoGroupInvite;
    }

    return false;
}

void Settings::setAutoGroupInvite(const ToxPk& id, bool accept)
{
    bool updated = false;
    {
        QMutexLocker locker{&bigLock};

        auto& frnd = getOrInsertFriendPropRef(id);

        if (frnd.autoGroupInvite != accept) {
            frnd.autoGroupInvite = accept;
            updated = true;
        }
    }

    if (updated) {
        emit autoGroupInviteChanged(id, accept);
    }
}

QString Settings::getContactNote(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};

    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->note;

    return QString();
}

void Settings::setContactNote(const ToxPk& id, const QString& note)
{
    bool updated = false;
    {
        QMutexLocker locker{&bigLock};

        auto& frnd = getOrInsertFriendPropRef(id);

        if (frnd.note != note) {
            frnd.note = note;
            updated = true;
        }
    }
    if (updated) {
        emit contactNoteChanged(id, note);
    }
}

QString Settings::getGlobalAutoAcceptDir() const
{
    QMutexLocker locker{&bigLock};
    return globalAutoAcceptDir;
}

void Settings::setGlobalAutoAcceptDir(const QString& newValue)
{
    if (setVal(globalAutoAcceptDir, newValue)) {
        emit globalAutoAcceptDirChanged(newValue);
    }
}

size_t Settings::getMaxAutoAcceptSize() const
{
    QMutexLocker locker{&bigLock};
    return autoAcceptMaxSize;
}

void Settings::setMaxAutoAcceptSize(size_t size)
{
    if (setVal(autoAcceptMaxSize, size)) {
        emit autoAcceptMaxSizeChanged(size);
    }
}

AppearanceDocument::Text Settings::getMessageText() const
{
    QMutexLocker locker(&bigLock);
    return appearance.text();
}

void Settings::setMessageText(const AppearanceDocument::Text& text)
{
    {
        QMutexLocker locker(&bigLock);
        if (appearance.text() == text) {
            return;
        }
        appearance.setText(text);
    }
    emit messageTextChanged();
}

QString Settings::getAppearanceTheme() const
{
    QMutexLocker locker(&bigLock);
    return appearance.themeChoice();
}

void Settings::setAppearanceTheme(const QString& theme)
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        appearance.setTheme(theme);
    }
    announceAppearance(before);
}

QString Settings::getAppearanceBase() const
{
    QMutexLocker locker(&bigLock);
    return appearance.theme(false).base;
}

bool Settings::getBlackBackground() const
{
    QMutexLocker locker(&bigLock);
    return appearance.black();
}

void Settings::setBlackBackground(bool black)
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        appearance.setBlack(black);
    }
    announceAppearance(before);
}

AppearanceDocument::Colours Settings::getAppearanceColours() const
{
    QMutexLocker locker(&bigLock);
    return appearance.colours();
}

void Settings::applyAppearanceColours(const AppearanceDocument::Colours& colours)
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        appearance.setColours(colours);
    }
    announceAppearance(before);
}

Air::Wallpaper::Entry Settings::getChatWallpaper() const
{
    QMutexLocker locker(&bigLock);
    return appearance.background();
}

void Settings::setChatWallpaper(const Air::Wallpaper::Entry& wallpaper)
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        appearance.setBackground(wallpaper);
    }
    announceAppearance(before);
    wallpapersWritten();
}

Air::Wallpaper::Resolved Settings::getChatWallpaperOf(const QString& chatKey) const
{
    QMutexLocker locker(&bigLock);
    return appearance.resolveBackground(chatKey);
}

void Settings::setChatWallpaperOf(const QString& chatKey, const Air::Wallpaper::Entry& wallpaper)
{
    if (chatKey.isEmpty()) {
        return;
    }
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        appearance.setChatBackground(chatKey, wallpaper);
    }
    announceAppearance(before);
    wallpapersWritten();
}

void Settings::resetChatWallpaperOf(const QString& chatKey)
{
    if (chatKey.isEmpty()) {
        return;
    }
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        if (!appearance.resetChatBackground(chatKey)) {
            return;
        }
    }
    announceAppearance(before);
    wallpapersWritten();
}

QByteArray Settings::getAppearanceDocument() const
{
    QMutexLocker locker(&bigLock);
    return appearance.toJson();
}

void Settings::restoreDefaultAppearance()
{
    const AppearanceInForce before = appearanceInForce();
    {
        QMutexLocker locker(&bigLock);
        // What a new profile starts with (loadPersonal): the system's mode, the compact list.
        appearance = appearance.restored();
        themeMode = ThemeMode::System;
        compactLayout = true;
    }
    announceAppearance(before);
    // Every photo goes with the backgrounds.
    wallpapersWritten();
}

void Settings::openWallpaperPhotos(const QString& folder, const QString& toxFile)
{
    wallpaperPhotos.open(folder, toxFile);
    // At each opening of the profile: a file no entry names, a partial write included, goes.
    sweepWallpaperPhotos();
}

void Settings::renameWallpaperPhotos(const QString& toxFile)
{
    wallpaperPhotos.rename(toxFile);
}

QString Settings::getWallpaperPhotoFolder() const
{
    return wallpaperPhotos.folder();
}

QString Settings::getWallpaperPhotoPath(const QString& id) const
{
    return wallpaperPhotos.pathOf(id);
}

bool Settings::hasWallpaperPhoto(const QString& id) const
{
    return wallpaperPhotos.has(id);
}

Air::Wallpaper::Entry Settings::getDrawnChatWallpaper() const
{
    QJsonObject document;
    {
        QMutexLocker locker(&bigLock);
        document = appearance.json();
    }
    // Not under bigLock: the folder is never taken after it.
    const Air::Wallpaper::Entry stored = Air::Wallpaper::read(document.value(QStringLiteral("background")));
    QSet<QString> present;
    if (stored.kind == Air::Wallpaper::Kind::Photo && wallpaperPhotos.has(stored.photo)) {
        present.insert(stored.photo);
    }
    return Air::Photo::drawn(document, QString(), present).entry;
}

Air::Wallpaper::Resolved Settings::getDrawnChatWallpaperOf(const QString& chatKey) const
{
    QJsonObject document;
    {
        QMutexLocker locker(&bigLock);
        document = appearance.json();
    }
    const Air::Wallpaper::Resolved stored = Air::Wallpaper::resolve(document, chatKey);
    QSet<QString> present;
    if (stored.entry.kind == Air::Wallpaper::Kind::Photo && wallpaperPhotos.has(stored.entry.photo)) {
        present.insert(stored.entry.photo);
    }
    return Air::Photo::drawn(document, chatKey, present);
}

bool Settings::setChatWallpaperPhoto(const QString& chatKey, const Air::Wallpaper::Entry& wallpaper,
                                     const QByteArray& jpeg)
{
    if (wallpaper.kind != Air::Wallpaper::Kind::Photo) {
        return false;
    }
    const AppearanceInForce before = appearanceInForce();
    // The file, then the document, while the folder is held: no sweep comes between them.
    const bool stored = wallpaperPhotos.store(wallpaper.photo, jpeg, [this, &chatKey, &wallpaper] {
        QMutexLocker locker(&bigLock);
        if (chatKey.isEmpty()) {
            appearance.setBackground(wallpaper);
        } else {
            appearance.setChatBackground(chatKey, wallpaper);
        }
    });
    if (!stored) {
        return false;
    }
    announceAppearance(before);
    wallpapersWritten();
    return true;
}

QJsonObject Settings::getAppearanceForExport() const
{
    QMutexLocker locker(&bigLock);
    // As savePersonal writes it: the mode and the density in force are kept beside the document until then.
    AppearanceDocument now = appearance;
    now.setMode(documentModeOf(themeMode));
    now.setDensity(compactLayout ? AppearanceDocument::Density::Compact : AppearanceDocument::Density::Regular);
    return now.json();
}

bool Settings::applyAppearanceLook(const QJsonObject& look, const QString& photoId, const QJsonArray& samples,
                                   const QByteArray& jpeg)
{
    const bool photo = Air::Exchange::photoTravelled(look);
    if (photo && (photoId.isEmpty() || jpeg.isEmpty())) {
        return false;
    }
    const AppearanceInForce before = appearanceInForce();
    bool applied = false;
    const auto write = [this, &look, &photoId, &samples, &applied] {
        QMutexLocker locker(&bigLock);
        AppearanceDocument next = appearance;
        next.setMode(documentModeOf(themeMode));
        next.setDensity(compactLayout ? AppearanceDocument::Density::Compact
                                      : AppearanceDocument::Density::Regular);
        if (!next.applyLook(look, photoId, samples)) {
            return;
        }
        appearance = next;
        themeMode = themeModeOf(appearance.mode());
        compactLayout = appearance.density(compactLayout ? AppearanceDocument::Density::Compact
                                                         : AppearanceDocument::Density::Regular)
                        == AppearanceDocument::Density::Compact;
        applied = true;
    };
    if (photo) {
        // The file, then the document, while the folder is held: no sweep comes between them.
        if (!wallpaperPhotos.store(photoId, jpeg, write)) {
            return false;
        }
    } else {
        write();
    }
    if (!applied) {
        return false;
    }
    announceAppearance(before);
    wallpapersWritten();
    return true;
}

void Settings::wallpapersWritten()
{
    savePersonal();
    // Queued after the save (savePersonal runs on this object's thread, in order), even when called on that thread.
    QMetaObject::invokeMethod(this, [this] { sweepWallpaperPhotos(); }, Qt::QueuedConnection);
}

void Settings::sweepWallpaperPhotos()
{
    wallpaperPhotos.sweep([this] {
        QMutexLocker locker(&bigLock);
        return appearance.json();
    });
}

/**
 * KHANDAQ (task 16, stage 4): the message size of a font chosen in the dialog of before: the
 * nearest to its pixels, against the body at M (14.5). None chosen, or the app's own, is M.
 */
double Settings::messageSizeOfChosenFont(const QVariant& chosen)
{
    if (!chosen.isValid() || !chosen.canConvert<QFont>()) {
        return AppearanceDocument::Text().messageSize;
    }
    const QFont font = chosen.value<QFont>();
    if (font == Style::getFont(Style::Font::Big)) {
        return AppearanceDocument::Text().messageSize;
    }
    const double pixels = font.pixelSize() > 0 ? font.pixelSize() : QFontInfo(font).pixelSize();
    if (pixels <= 0) {
        return AppearanceDocument::Text().messageSize;
    }
    const AirTokens::TypeStyle& body =
        AirTokens::desktopType[static_cast<int>(AirTokens::TextRole::Body)];
    return Air::TypeScale::fromPixelSize(pixels, body.pixelSize);
}

void Settings::setWidgetData(const QString& uniqueName, const QByteArray& data)
{
    bool updated = false;
    {
        QMutexLocker locker{&bigLock};

        if (!widgetSettings.contains(uniqueName) || widgetSettings[uniqueName] != data) {
            widgetSettings[uniqueName] = data;
            updated = true;
        }
    }
    if (updated) {
        emit widgetDataChanged(uniqueName);
    }
}

QByteArray Settings::getWidgetData(const QString& uniqueName) const
{
    QMutexLocker locker{&bigLock};
    return widgetSettings.value(uniqueName);
}

QString Settings::getSmileyPack() const
{
    QMutexLocker locker{&bigLock};
    return smileyPack;
}

void Settings::setSmileyPack(const QString& value)
{
    if (setVal(smileyPack, value)) {
        emit smileyPackChanged(value);
    }
}

int Settings::getEmojiFontPointSize() const
{
    QMutexLocker locker{&bigLock};
    return emojiFontPointSize;
}

void Settings::setEmojiFontPointSize(int value)
{
    if (setVal(emojiFontPointSize, value)) {
        emit emojiFontPointSizeChanged(value);
    }
}

const QString& Settings::getTimestampFormat() const
{
    QMutexLocker locker{&bigLock};
    return timestampFormat;
}

void Settings::setTimestampFormat(const QString& format)
{
    if (setVal(timestampFormat, format)) {
        emit timestampFormatChanged(format);
    }
}

const QString& Settings::getDateFormat() const
{
    QMutexLocker locker{&bigLock};
    return dateFormat;
}

void Settings::setDateFormat(const QString& format)
{
    if (setVal(dateFormat, format)) {
        emit dateFormatChanged(format);
    }
}

Settings::StyleType Settings::getStylePreference() const
{
    QMutexLocker locker{&bigLock};
    return stylePreference;
}

void Settings::setStylePreference(StyleType newValue)
{
    if (setVal(stylePreference, newValue)) {
        emit stylePreferenceChanged(newValue);
    }
}

QByteArray Settings::getWindowGeometry() const
{
    QMutexLocker locker{&bigLock};
    return windowGeometry;
}

void Settings::setWindowGeometry(const QByteArray& value)
{
    if (setVal(windowGeometry, value)) {
        emit windowGeometryChanged(value);
    }
}

QByteArray Settings::getWindowState() const
{
    QMutexLocker locker{&bigLock};
    return windowState;
}

void Settings::setWindowState(const QByteArray& value)
{
    if (setVal(windowState, value)) {
        emit windowStateChanged(value);
    }
}

bool Settings::getCheckUpdates() const
{
    QMutexLocker locker{&bigLock};
    return checkUpdates;
}

void Settings::setCheckUpdates(bool newValue)
{
    if (setVal(checkUpdates, newValue)) {
        emit checkUpdatesChanged(newValue);
    }
}

qint64 Settings::getUpdateLastCheck() const
{
    QMutexLocker locker{&bigLock};
    return updateLastCheck;
}

void Settings::setUpdateLastCheck(qint64 secondsSinceEpoch)
{
    setVal(updateLastCheck, secondsSinceEpoch);
}

QString Settings::getUpdateHighestSeen(const QString& platform) const
{
    QMutexLocker locker{&bigLock};
    return updateHighestSeen.value(platform, updateHighestSeenLegacy);
}

void Settings::setUpdateHighestSeen(const QString& platform, const QString& version)
{
    QMutexLocker locker{&bigLock};
    updateHighestSeen.insert(platform, version);
    updateHighestSeenLegacy.clear();
}

qint64 Settings::getUpdateManifestSerial() const
{
    QMutexLocker locker{&bigLock};
    return updateManifestSerial;
}

void Settings::setUpdateManifestSerial(qint64 serial)
{
    setVal(updateManifestSerial, serial);
}

QString Settings::getUpdateState(const QString& key) const
{
    QMutexLocker locker{&bigLock};
    return updateState.value(key);
}

void Settings::setUpdateState(const QString& key, const QString& value)
{
    QMutexLocker locker{&bigLock};
    updateState.insert(key, value);
}

bool Settings::getNotify() const
{
    QMutexLocker locker{&bigLock};
    return notify;
}

void Settings::setNotify(bool newValue)
{
    if (setVal(notify, newValue)) {
        emit notifyChanged(newValue);
    }
}

bool Settings::getShowWindow() const
{
    QMutexLocker locker{&bigLock};
    return showWindow;
}

void Settings::setShowWindow(bool newValue)
{
    if (setVal(showWindow, newValue)) {
        emit showWindowChanged(newValue);
    }
}

bool Settings::getDesktopNotify() const
{
    QMutexLocker locker{&bigLock};
    return desktopNotify;
}

void Settings::setDesktopNotify(bool enabled)
{
    if (setVal(desktopNotify, enabled)) {
        emit desktopNotifyChanged(enabled);
    }
}

QByteArray Settings::getSplitterState() const
{
    QMutexLocker locker{&bigLock};
    return splitterState;
}

void Settings::setSplitterState(const QByteArray& value)
{
    if (setVal(splitterState, value)) {
        emit splitterStateChanged(value);
    }
}

QByteArray Settings::getDialogGeometry() const
{
    QMutexLocker locker{&bigLock};
    return dialogGeometry;
}

void Settings::setDialogGeometry(const QByteArray& value)
{
    if (setVal(dialogGeometry, value)) {
        emit dialogGeometryChanged(value);
    }
}

QByteArray Settings::getDialogSplitterState() const
{
    QMutexLocker locker{&bigLock};
    return dialogSplitterState;
}

void Settings::setDialogSplitterState(const QByteArray& value)
{
    if (setVal(dialogSplitterState, value)) {
        emit dialogSplitterStateChanged(value);
    }
}

QByteArray Settings::getDialogSettingsGeometry() const
{
    QMutexLocker locker{&bigLock};
    return dialogSettingsGeometry;
}

void Settings::setDialogSettingsGeometry(const QByteArray& value)
{
    if (setVal(dialogSettingsGeometry, value)) {
        emit dialogSettingsGeometryChanged(value);
    }
}

bool Settings::getMinimizeOnClose() const
{
    QMutexLocker locker{&bigLock};
    return minimizeOnClose;
}

void Settings::setMinimizeOnClose(bool newValue)
{
    if (setVal(minimizeOnClose, newValue)) {
        emit minimizeOnCloseChanged(newValue);
    }
}

bool Settings::getTypingNotification() const
{
    QMutexLocker locker{&bigLock};
    return typingNotification;
}

void Settings::setTypingNotification(bool enabled)
{
    if (setVal(typingNotification, enabled)) {
        emit typingNotificationChanged(enabled);
    }
}

bool Settings::getSendReadReceipts() const
{
    QMutexLocker locker{&bigLock};
    return sendReadReceipts;
}

void Settings::setSendReadReceipts(bool enabled)
{
    if (setVal(sendReadReceipts, enabled)) {
        emit sendReadReceiptsChanged(enabled);
    }
}

qint64 Settings::getAutoDeleteDefault() const
{
    QMutexLocker locker{&bigLock};
    return autoDeleteDefault;
}

void Settings::setAutoDeleteDefault(qint64 seconds)
{
    const qint64 taken = Air::AutoDelete::validPeriod(seconds) ? seconds : 0;
    if (setVal(autoDeleteDefault, taken)) {
        emit autoDeleteDefaultChanged(taken);
    }
}

bool Settings::getBlockScreenshots() const
{
    QMutexLocker locker{&bigLock};
    return blockScreenshots;
}

void Settings::setBlockScreenshots(bool enabled)
{
    if (setVal(blockScreenshots, enabled)) {
        emit blockScreenshotsChanged(enabled);
    }
}

int Settings::getLockInterval() const
{
    QMutexLocker locker{&bigLock};
    return lockInterval;
}

void Settings::setLockInterval(int seconds)
{
    if (!LockTries::autolockIntervals().contains(seconds)) {
        return;
    }
    if (setVal(lockInterval, seconds)) {
        emit lockIntervalChanged(seconds);
    }
}

bool Settings::getLockErase() const
{
    QMutexLocker locker{&bigLock};
    return lockErase;
}

void Settings::setLockErase(bool enabled)
{
    if (setVal(lockErase, enabled)) {
        emit lockEraseChanged(enabled);
    }
}

QStringList Settings::getHiddenMembers() const
{
    QMutexLocker locker{&bigLock};
    return hiddenMembers;
}

void Settings::setHiddenMembers(const QStringList& keys)
{
    const QStringList kept = Air::hiddenKeys(keys);
    if (setVal(hiddenMembers, kept)) {
        emit hiddenMembersChanged(kept);
    }
}

QString Settings::getInDev() const
{
    QMutexLocker locker{&bigLock};
    return inDev;
}

void Settings::setInDev(const QString& deviceSpecifier)
{
    if (setVal(inDev, deviceSpecifier)) {
        emit inDevChanged(deviceSpecifier);
    }
}

bool Settings::getAudioInDevEnabled() const
{
    QMutexLocker locker(&bigLock);
    return audioInDevEnabled;
}

void Settings::setAudioInDevEnabled(bool enabled)
{
    if (setVal(audioInDevEnabled, enabled)) {
        emit audioInDevEnabledChanged(enabled);
    }
}

qreal Settings::getAudioInGainDecibel() const
{
    QMutexLocker locker{&bigLock};
    return audioInGainDecibel;
}

void Settings::setAudioInGainDecibel(qreal dB)
{
    if (setVal(audioInGainDecibel, dB)) {
        emit audioInGainDecibelChanged(audioInGainDecibel);
    }
}

qreal Settings::getAudioThreshold() const
{
    QMutexLocker locker{&bigLock};
    return audioThreshold;
}

void Settings::setAudioThreshold(qreal percent)
{
    if (setVal(audioThreshold, percent)) {
        emit audioThresholdChanged(percent);
    }
}

QString Settings::getVideoDev() const
{
    QMutexLocker locker{&bigLock};
    return videoDev;
}

void Settings::setVideoDev(const QString& deviceSpecifier)
{
    if (setVal(videoDev, deviceSpecifier)) {
        emit videoDevChanged(deviceSpecifier);
    }
}

QString Settings::getOutDev() const
{
    QMutexLocker locker{&bigLock};
    return outDev;
}

void Settings::setOutDev(const QString& deviceSpecifier)
{
    if (setVal(outDev, deviceSpecifier)) {
        emit outDevChanged(deviceSpecifier);
    }
}

bool Settings::getAudioOutDevEnabled() const
{
    QMutexLocker locker(&bigLock);
    return audioOutDevEnabled;
}

void Settings::setAudioOutDevEnabled(bool enabled)
{
    if (setVal(audioOutDevEnabled, enabled)) {
        emit audioOutDevEnabledChanged(enabled);
    }
}

int Settings::getOutVolume() const
{
    QMutexLocker locker{&bigLock};
    return outVolume;
}

void Settings::setOutVolume(int volume)
{
    if (setVal(outVolume, volume)) {
        emit outVolumeChanged(volume);
    }
}

int Settings::getAudioBitrate() const
{
    const QMutexLocker locker{&bigLock};
    return audioBitrate;
}

void Settings::setAudioBitrate(int bitrate)
{
    const int quality = audioQualityOf(bitrate);
    if (setVal(audioBitrate, quality)) {
        emit audioBitrateChanged(quality);
    }
}

/**
 * KHANDAQ (calls, CALL-05): the audio quality of calls is High 64, Medium 32 or Low 16 kbit/s on
 * every client (docs/DESIGN-call-quality.md, AU5); a rate saved before, as Very low 8, is the
 * nearest of them.
 */
int Settings::audioQualityOf(int bitrate)
{
    if (bitrate >= 48) {
        return 64;
    }
    return bitrate >= 24 ? 32 : 16;
}

QRect Settings::getScreenRegion() const
{
    QMutexLocker locker(&bigLock);
    return screenRegion;
}

void Settings::setScreenRegion(const QRect& value)
{
    if (setVal(screenRegion, value)) {
        emit screenRegionChanged(value);
    }
}

bool Settings::getScreenGrabbed() const
{
    QMutexLocker locker(&bigLock);
    return screenGrabbed;
}

void Settings::setScreenGrabbed(bool value)
{
    if (setVal(screenGrabbed, value)) {
        emit screenGrabbedChanged(value);
    }
}

QRect Settings::getCamVideoRes() const
{
    QMutexLocker locker{&bigLock};
    return camVideoRes;
}

void Settings::setCamVideoRes(QRect newValue)
{
    if (setVal(camVideoRes, newValue)) {
        emit camVideoResChanged(newValue);
    }
}

float Settings::getCamVideoFPS() const
{
    QMutexLocker locker{&bigLock};
    return camVideoFPS;
}

void Settings::setCamVideoFPS(float newValue)
{
    if (setVal(camVideoFPS, newValue)) {
        emit camVideoFPSChanged(newValue);
    }
}

Air::CameraQuality::Choice Settings::getCameraQuality() const
{
    QMutexLocker locker{&bigLock};
    return cameraQuality;
}

void Settings::setCameraQuality(Air::CameraQuality::Choice quality)
{
    setVal(cameraQuality, quality);
}

bool Settings::getCallOnTop() const
{
    QMutexLocker locker{&bigLock};
    return callOnTop;
}

void Settings::setCallOnTop(bool enabled)
{
    if (setVal(callOnTop, enabled)) {
        emit callOnTopChanged(enabled);
    }
}

QHash<QString, QPoint> Settings::getCallWindowPlaces() const
{
    QMutexLocker locker{&bigLock};
    return callWindowPlaces;
}

QString Settings::getCallWindowScreen() const
{
    QMutexLocker locker{&bigLock};
    return callWindowScreen;
}

void Settings::setCallWindowPlace(const QString& screen, const QPoint& at)
{
    QMutexLocker locker{&bigLock};
    if (screen.isEmpty()) {
        return;
    }
    callWindowPlaces.insert(screen, at);
    callWindowScreen = screen;
}

void Settings::updateFriendAddress(const QString& newAddr)
{
    QMutexLocker locker{&bigLock};
    auto key = ToxPk(newAddr);
    auto& frnd = getOrInsertFriendPropRef(key);
    frnd.addr = newAddr;
}

QString Settings::getFriendAlias(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->alias;

    return QString();
}

void Settings::setFriendAlias(const ToxPk& id, const QString& alias)
{
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    frnd.alias = alias;
}

int Settings::getFriendCircleID(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->circleID;

    return -1;
}

void Settings::setFriendCircleID(const ToxPk& id, int circleID)
{
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    frnd.circleID = circleID;
}

QDateTime Settings::getFriendActivity(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end())
        return it->activity;

    return QDateTime();
}

void Settings::setFriendActivity(const ToxPk& id, const QDateTime& activity)
{
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    frnd.activity = activity;
}

Settings::WakeAddress Settings::getFriendWakeAddress(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    WakeAddress address;
    const auto it = friendLst.find(id.getByteArray());
    if (it != friendLst.end()) {
        address.url = it->wakeAddress;
        address.receivedMs = it->wakeAddressMs;
        address.dead = it->wakeAddressDead;
    }
    return address;
}

bool Settings::setFriendWakeAddress(const ToxPk& id, const QString& url, qint64 nowMs)
{
    constexpr qint64 dayMs = 24LL * 60 * 60 * 1000;
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    const bool write = frnd.wakeAddress != url || frnd.wakeAddressDead || nowMs - frnd.wakeAddressMs >= dayMs
                       || nowMs < frnd.wakeAddressMs;
    frnd.wakeAddress = url;
    frnd.wakeAddressDead = false;
    if (write) {
        frnd.wakeAddressMs = nowMs;
    }
    return write;
}

bool Settings::setFriendWakeAddressDead(const ToxPk& id)
{
    QMutexLocker locker{&bigLock};
    const auto it = friendLst.find(id.getByteArray());
    if (it == friendLst.end() || it->wakeAddress.isEmpty() || it->wakeAddressDead) {
        return false;
    }
    it->wakeAddressDead = true;
    return true;
}

bool Settings::dropFriendWakeAddress(const ToxPk& id)
{
    QMutexLocker locker{&bigLock};
    const auto it = friendLst.find(id.getByteArray());
    if (it == friendLst.end() || it->wakeAddress.isEmpty()) {
        return false;
    }
    it->wakeAddress.clear();
    it->wakeAddressMs = 0;
    it->wakeAddressDead = false;
    return true;
}

QByteArray Settings::getFriendPushPreviewKey(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    const auto it = friendLst.find(id.getByteArray());
    return it == friendLst.end() ? QByteArray() : it->pushPreviewKey;
}

bool Settings::setFriendPushPreviewKey(const ToxPk& id, const QByteArray& key)
{
    QMutexLocker locker{&bigLock};
    if (key.size() != pushPreviewKeyBytes) {
        return false;
    }
    auto& frnd = getOrInsertFriendPropRef(id);
    if (frnd.pushPreviewKey == key) {
        return false;
    }
    frnd.pushPreviewKey = key;
    return true;
}

QVector<QByteArray> Settings::getFriendGroupPresence(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    const auto it = friendLst.find(id.getByteArray());
    return it == friendLst.end() ? QVector<QByteArray>() : it->groupPresence;
}

bool Settings::setFriendGroupPresence(const ToxPk& id, const QVector<QByteArray>& hashes)
{
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    if (frnd.groupPresence == hashes) {
        return false;
    }
    frnd.groupPresence = hashes;
    return true;
}

QVector<QByteArray> Settings::getFriendGroupWake(const ToxPk& id) const
{
    QMutexLocker locker{&bigLock};
    const auto it = friendLst.find(id.getByteArray());
    return it == friendLst.end() ? QVector<QByteArray>() : it->groupWake;
}

bool Settings::setFriendGroupWake(const ToxPk& id, const QVector<QByteArray>& hashes)
{
    QMutexLocker locker{&bigLock};
    auto& frnd = getOrInsertFriendPropRef(id);
    if (frnd.groupWake == hashes) {
        return false;
    }
    frnd.groupWake = hashes;
    return true;
}

void Settings::saveFriendSettings(const ToxPk& id)
{
    std::ignore = id;
    savePersonal();
}

void Settings::removeFriendSettings(const ToxPk& id)
{
    {
        QMutexLocker locker{&bigLock};
        friendLst.remove(id.getByteArray());
    }
    // KHANDAQ (task 16, stage 3, part 2): the chat's wallpaper goes with the contact.
    resetChatWallpaperOf(id.toString());
}

bool Settings::getCompactLayout() const
{
    QMutexLocker locker{&bigLock};
    return compactLayout;
}

void Settings::setCompactLayout(bool value)
{
    if (setVal(compactLayout, value)) {
        emit compactLayoutChanged(value);
    }
}

Settings::FriendListSortingMode Settings::getFriendSortingMode() const
{
    QMutexLocker locker{&bigLock};
    return sortingMode;
}

void Settings::setFriendSortingMode(FriendListSortingMode mode)
{
    if (setVal(sortingMode, mode)) {
        emit sortingModeChanged(mode);
    }
}

bool Settings::getSeparateWindow() const
{
    QMutexLocker locker{&bigLock};
    return separateWindow;
}

void Settings::setSeparateWindow(bool value)
{
    if (setVal(separateWindow, value)) {
        emit separateWindowChanged(value);
    }
}

bool Settings::getDontGroupWindows() const
{
    QMutexLocker locker{&bigLock};
    return dontGroupWindows;
}

void Settings::setDontGroupWindows(bool value)
{
    if (setVal(dontGroupWindows, value)) {
        emit dontGroupWindowsChanged(value);
    }
}

bool Settings::getGroupchatPosition() const
{
    QMutexLocker locker{&bigLock};
    return groupchatPosition;
}

void Settings::setGroupchatPosition(bool value)
{
    if (setVal(groupchatPosition, value)) {
        emit groupchatPositionChanged(value);
    }
}

bool Settings::getShowIdenticons() const
{
    const QMutexLocker locker{&bigLock};
    return showIdenticons;
}

void Settings::setShowIdenticons(bool value)
{
    if (setVal(showIdenticons, value)) {
        emit showIdenticonsChanged(value);
    }
}

int Settings::getCircleCount() const
{
    QMutexLocker locker{&bigLock};
    return circleLst.size();
}

QString Settings::getCircleName(int id) const
{
    QMutexLocker locker{&bigLock};
    return circleLst[id].name;
}

void Settings::setCircleName(int id, const QString& name)
{
    QMutexLocker locker{&bigLock};
    circleLst[id].name = name;
    savePersonal();
}

bool Settings::getCircleExpanded(int id) const
{
    QMutexLocker locker{&bigLock};
    return circleLst[id].expanded;
}

void Settings::setCircleExpanded(int id, bool expanded)
{
    QMutexLocker locker{&bigLock};
    circleLst[id].expanded = expanded;
}

bool Settings::addFriendRequest(const QString& friendAddress, const QString& message)
{
    QMutexLocker locker{&bigLock};

    for (auto queued : friendRequests) {
        if (queued.address == friendAddress) {
            queued.message = message;
            queued.read = false;
            return false;
        }
    }

    Request request;
    request.address = friendAddress;
    request.message = message;
    request.read = false;

    friendRequests.push_back(request);
    return true;
}

unsigned int Settings::getUnreadFriendRequests() const
{
    QMutexLocker locker{&bigLock};
    unsigned int unreadFriendRequests = 0;
    for (auto request : friendRequests)
        if (!request.read)
            ++unreadFriendRequests;

    return unreadFriendRequests;
}

Settings::Request Settings::getFriendRequest(int index) const
{
    QMutexLocker locker{&bigLock};
    return friendRequests.at(index);
}

int Settings::getFriendRequestSize() const
{
    QMutexLocker locker{&bigLock};
    return friendRequests.size();
}

void Settings::clearUnreadFriendRequests()
{
    QMutexLocker locker{&bigLock};

    for (auto& request : friendRequests)
        request.read = true;
}

void Settings::removeFriendRequest(int index)
{
    QMutexLocker locker{&bigLock};
    friendRequests.removeAt(index);
}

void Settings::readFriendRequest(int index)
{
    QMutexLocker locker{&bigLock};
    friendRequests[index].read = true;
}

int Settings::removeCircle(int id)
{
    // Replace index with last one and remove last one instead.
    // This gives you contiguous ids all the time.
    circleLst[id] = circleLst.last();
    circleLst.pop_back();
    savePersonal();
    return circleLst.count();
}

int Settings::getThemeColor() const
{
    QMutexLocker locker{&bigLock};
    return themeColor;
}

void Settings::setThemeColor(int value)
{
    if (setVal(themeColor, value)) {
        emit themeColorChanged(value);
    }
}

Settings::ThemeMode Settings::getThemeMode() const
{
    QMutexLocker locker{&bigLock};
    return themeMode;
}

void Settings::setThemeMode(ThemeMode mode)
{
    if (setVal(themeMode, mode)) {
        emit themeModeChanged(static_cast<int>(mode));
    }
}

double Settings::getInterfaceScale() const
{
    QMutexLocker locker{&bigLock};
    return interfaceScale;
}

void Settings::setInterfaceScale(double percent)
{
    const double size = InterfaceScale::normalized(percent);
    if (setVal(interfaceScale, size)) {
        emit interfaceScaleChanged(size);
    }
}

int Settings::getVoiceSpeed() const
{
    QMutexLocker locker{&bigLock};
    return voiceSpeed;
}

void Settings::setVoiceSpeed(int percent)
{
    setVal(voiceSpeed, Air::PlaybackSpeed::valid(percent));
}

bool Settings::getRecordsCircles() const
{
    QMutexLocker locker{&bigLock};
    return recordsCircles;
}

void Settings::setRecordsCircles(bool circles)
{
    setVal(recordsCircles, circles);
}

bool Settings::getRecordSwitchSaid() const
{
    QMutexLocker locker{&bigLock};
    return recordSwitchSaid;
}

void Settings::setRecordSwitchSaid(bool said)
{
    setVal(recordSwitchSaid, said);
}

QStringList Settings::getFavoriteChats() const
{
    QMutexLocker locker{&bigLock};
    return favoriteChats;
}

bool Settings::isFavoriteChat(const QString& chatId) const
{
    QMutexLocker locker{&bigLock};
    return favoriteChats.contains(chatId);
}

void Settings::setFavoriteChat(const QString& chatId, bool favorite)
{
    QStringList next = getFavoriteChats();
    if (favorite == next.contains(chatId)) {
        return;
    }
    if (favorite) {
        next.append(chatId);
    } else {
        next.removeAll(chatId);
    }
    if (setVal(favoriteChats, next)) {
        emit favoriteChatsChanged(next);
    }
}

QStringList Settings::getPinnedChats() const
{
    QMutexLocker locker{&bigLock};
    return pinnedChats;
}

void Settings::setPinnedChats(const QStringList& chatIds)
{
    if (setVal(pinnedChats, chatIds)) {
        emit pinnedChatsChanged();
    }
}

bool Settings::getSavedUnpinned() const
{
    QMutexLocker locker{&bigLock};
    return savedUnpinned;
}

void Settings::setSavedUnpinned(bool unpinned)
{
    if (setVal(savedUnpinned, unpinned)) {
        emit pinnedChatsChanged();
    }
}

QString Settings::getDoubleTapReaction() const
{
    QMutexLocker locker{&bigLock};
    return doubleTapReaction;
}

void Settings::setDoubleTapReaction(const QString& kept)
{
    if (setVal(doubleTapReaction, kept)) {
        emit doubleTapReactionChanged(kept);
    }
}

QByteArray Settings::getAirLocalStore() const
{
    QMutexLocker locker{&bigLock};
    return airLocalStore;
}

void Settings::setAirLocalStore(const QByteArray& data)
{
    setVal(airLocalStore, data);
}

QString Settings::getPendingGroupLeaves() const
{
    QMutexLocker locker{&bigLock};
    return pendingGroupLeaves;
}

void Settings::setPendingGroupLeaves(const QString& stored)
{
    setVal(pendingGroupLeaves, stored);
}

QString Settings::getUnsyncedGroupJoins() const
{
    QMutexLocker locker{&bigLock};
    return unsyncedGroupJoins;
}

void Settings::setUnsyncedGroupJoins(const QString& stored)
{
    setVal(unsyncedGroupJoins, stored);
}

QString Settings::getUnsyncedGroupPasswords() const
{
    QMutexLocker locker{&bigLock};
    return unsyncedGroupPasswords;
}

void Settings::setUnsyncedGroupPasswords(const QString& stored)
{
    setVal(unsyncedGroupPasswords, stored);
}

QString Settings::getWaitingGroupJoins() const
{
    QMutexLocker locker{&bigLock};
    return waitingGroupJoins;
}

void Settings::setWaitingGroupJoins(const QString& stored)
{
    setVal(waitingGroupJoins, stored);
}

QString Settings::getGroupSelfNames() const
{
    QMutexLocker locker{&bigLock};
    return groupSelfNames;
}

void Settings::setGroupSelfNames(const QString& stored)
{
    setVal(groupSelfNames, stored);
}

bool Settings::getAutoLogin() const
{
    QMutexLocker locker{&bigLock};
    return autoLogin;
}

void Settings::setAutoLogin(bool state)
{
    if (setVal(autoLogin, state)) {
        emit autoLoginChanged(state);
    }
}

/**
 * @brief Whether the last session ended with Log out: the next starts then open the login screen
 * instead of logging in automatically, until a login there (khandaq-ios behaves the same).
 */
bool Settings::getLoggedOut() const
{
    QMutexLocker locker{&bigLock};
    return loggedOut;
}

void Settings::setLoggedOut(bool state)
{
    setVal(loggedOut, state);
}

void Settings::setEnableGroupChatsColor(bool state)
{
    if (setVal(nameColors, state)) {
        emit nameColorsChanged(state);
    }
}

bool Settings::getEnableGroupChatsColor() const
{
    return nameColors;
}

/**
 * @brief Write a default personal .ini settings file for a profile.
 * @param basename Filename without extension to save settings.
 *
 * @note If basename is "profile", settings will be saved in profile.ini
 */
void Settings::createPersonal(const QString& basename) const
{
    // KHANDAQ (task 18, D7): a space has no plain file of settings: its own, encrypted, comes with its first save.
    if (Spaces::isSpaceName(basename)) {
        return;
    }
    QMutexLocker locker{&bigLock};

    QString path = paths.getSettingsDirPath() + QDir::separator() + basename + ".ini";
    qDebug() << "Creating new profile settings in " << path;

    QSettings ps(path, QSettings::IniFormat);
    ps.setIniCodec("UTF-8");
    ps.beginGroup("Friends");
    ps.beginWriteArray("Friend", 0);
    ps.endArray();
    ps.endGroup();

    ps.beginGroup("Privacy");
    ps.endGroup();
}

/**
 * @brief Creates a path to the settings dir, if it doesn't already exist
 */
void Settings::createSettingsDir()
{
    QMutexLocker locker{&bigLock};

    QString dir = paths.getSettingsDirPath();
    QDir directory(dir);
    if (!directory.exists() && !directory.mkpath(directory.absolutePath()))
        qCritical() << "Error while creating directory " << dir;
}

/**
 * @brief Waits for all asynchronous operations to complete
 */
void Settings::sync()
{
    if (QThread::currentThread() != settingsThread) {
        QMetaObject::invokeMethod(this, "sync", Qt::BlockingQueuedConnection);
        return;
    }

    QMutexLocker locker{&bigLock};
    qApp->processEvents();
}

Settings::friendProp& Settings::getOrInsertFriendPropRef(const ToxPk& id)
{
    // No mutex lock, this is a private fn that should only be called by other
    // public functions that already locked the mutex
    auto it = friendLst.find(id.getByteArray());
    if (it == friendLst.end()) {
        it = friendLst.insert(id.getByteArray(), friendProp{id.toString()});
    }

    return *it;
}

ICoreSettings::ProxyType Settings::fixInvalidProxyType(ICoreSettings::ProxyType proxyType)
{
    // Repair uninitialized enum that was saved to settings due to bug (https://github.com/qTox/qTox/issues/5311)
    switch (proxyType) {
    case ICoreSettings::ProxyType::ptNone:
    case ICoreSettings::ProxyType::ptSOCKS5:
    case ICoreSettings::ProxyType::ptHTTP:
        return proxyType;
    default:
        qWarning() << "Repairing invalid ProxyType, UDP will be enabled";
        return ICoreSettings::ProxyType::ptNone;
    }
}

template <typename T>
bool Settings::setVal(T& savedVal, T newVal) {
    QMutexLocker locker{&bigLock};
    if (savedVal != newVal) {
        savedVal = newVal;
        return true;
    }
    return false;
}
