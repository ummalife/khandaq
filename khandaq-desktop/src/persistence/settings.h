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

#pragma once

#include "audio/iaudiosettings.h"
#include "src/core/icoresettings.h"
#include "src/core/toxencrypt.h"
#include "src/core/toxfile.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/paths.h"
#include "src/persistence/wallpaperphotos.h"
#include "src/persistence/ifriendsettings.h"
#include "src/persistence/igroupsettings.h"
#include "src/persistence/inotificationsettings.h"
#include "src/persistence/iupdatesettings.h"
#include "src/persistence/ismileysettings.h"
#include "src/video/ivideosettings.h"

#include "util/compatiblerecursivemutex.h"

#include <QDateTime>
#include <QFlags>
#include <QFont>
#include <QHash>
#include <QMap>
#include <QMutex>
#include <QNetworkProxy>
#include <QObject>
#include <QPixmap>

class Profile;
class QCommandLineParser;
class IMessageBoxManager;

namespace Db {
enum class syncType;
}

class Settings : public QObject,
                 public ICoreSettings,
                 public IFriendSettings,
                 public IGroupSettings,
                 public IAudioSettings,
                 public IVideoSettings,
                 public INotificationSettings,
                 public ISmileySettings,
                 public IUpdateSettings
{
    Q_OBJECT

    Q_ENUMS(StyleType)

    // general
    Q_PROPERTY(bool compactLayout READ getCompactLayout WRITE setCompactLayout NOTIFY compactLayoutChanged FINAL)
    Q_PROPERTY(bool autorun READ getAutorun WRITE setAutorun NOTIFY autorunChanged FINAL)

    // GUI
    Q_PROPERTY(bool separateWindow READ getSeparateWindow WRITE setSeparateWindow NOTIFY
                   separateWindowChanged FINAL)
    Q_PROPERTY(QString smileyPack READ getSmileyPack WRITE setSmileyPack NOTIFY smileyPackChanged FINAL)
    Q_PROPERTY(int emojiFontPointSize READ getEmojiFontPointSize WRITE setEmojiFontPointSize NOTIFY
                   emojiFontPointSizeChanged FINAL)
    Q_PROPERTY(bool minimizeOnClose READ getMinimizeOnClose WRITE setMinimizeOnClose NOTIFY
                   minimizeOnCloseChanged FINAL)
    Q_PROPERTY(QByteArray windowGeometry READ getWindowGeometry WRITE setWindowGeometry NOTIFY
                   windowGeometryChanged FINAL)
    Q_PROPERTY(QByteArray windowState READ getWindowState WRITE setWindowState NOTIFY windowStateChanged FINAL)
    Q_PROPERTY(QByteArray splitterState READ getSplitterState WRITE setSplitterState NOTIFY
                   splitterStateChanged FINAL)
    Q_PROPERTY(QByteArray dialogGeometry READ getDialogGeometry WRITE setDialogGeometry NOTIFY
                   dialogGeometryChanged FINAL)
    Q_PROPERTY(QByteArray dialogSplitterState READ getDialogSplitterState WRITE
                   setDialogSplitterState NOTIFY dialogSplitterStateChanged FINAL)
    Q_PROPERTY(QByteArray dialogSettingsGeometry READ getDialogSettingsGeometry WRITE
                   setDialogSettingsGeometry NOTIFY dialogSettingsGeometryChanged FINAL)
    Q_PROPERTY(QString style READ getStyle WRITE setStyle NOTIFY styleChanged FINAL)
    Q_PROPERTY(bool showSystemTray READ getShowSystemTray WRITE setShowSystemTray NOTIFY
                   showSystemTrayChanged FINAL)
    Q_PROPERTY(bool showIdenticons READ getShowIdenticons WRITE setShowIdenticons NOTIFY
                   showIdenticonsChanged FINAL)

    // ChatView
    Q_PROPERTY(bool groupchatPosition READ getGroupchatPosition WRITE setGroupchatPosition NOTIFY
                   groupchatPositionChanged FINAL)
    Q_PROPERTY(StyleType stylePreference READ getStylePreference WRITE setStylePreference NOTIFY
                   stylePreferenceChanged FINAL)
    Q_PROPERTY(QString timestampFormat READ getTimestampFormat WRITE setTimestampFormat NOTIFY
                   timestampFormatChanged FINAL)
    Q_PROPERTY(QString dateFormat READ getDateFormat WRITE setDateFormat NOTIFY dateFormatChanged FINAL)
    Q_PROPERTY(bool spellCheckingEnabled READ getSpellCheckingEnabled WRITE setSpellCheckingEnabled
                   NOTIFY spellCheckingEnabledChanged FINAL)
    // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4): Double-click reaction, of the profile.
    Q_PROPERTY(QString doubleTapReaction READ getDoubleTapReaction WRITE setDoubleTapReaction NOTIFY
                   doubleTapReactionChanged FINAL)

    // Privacy
    Q_PROPERTY(bool typingNotification READ getTypingNotification WRITE setTypingNotification NOTIFY
                   typingNotificationChanged FINAL)
    Q_PROPERTY(bool sendReadReceipts READ getSendReadReceipts WRITE setSendReadReceipts NOTIFY
                   sendReadReceiptsChanged FINAL)
    Q_PROPERTY(QStringList hiddenMembers READ getHiddenMembers WRITE setHiddenMembers NOTIFY
                   hiddenMembersChanged FINAL)

    // Audio
    Q_PROPERTY(QString inDev READ getInDev WRITE setInDev NOTIFY inDevChanged FINAL)
    Q_PROPERTY(bool audioInDevEnabled READ getAudioInDevEnabled WRITE setAudioInDevEnabled NOTIFY
                   audioInDevEnabledChanged FINAL)
    Q_PROPERTY(qreal audioInGainDecibel READ getAudioInGainDecibel WRITE setAudioInGainDecibel
                   NOTIFY audioInGainDecibelChanged FINAL)
    Q_PROPERTY(qreal audioThreshold READ getAudioThreshold WRITE setAudioThreshold NOTIFY
                   audioThresholdChanged FINAL)
    Q_PROPERTY(QString outDev READ getOutDev WRITE setOutDev NOTIFY outDevChanged FINAL)
    Q_PROPERTY(bool audioOutDevEnabled READ getAudioOutDevEnabled WRITE setAudioOutDevEnabled NOTIFY
                   audioOutDevEnabledChanged FINAL)
    Q_PROPERTY(int outVolume READ getOutVolume WRITE setOutVolume NOTIFY outVolumeChanged FINAL)
    Q_PROPERTY(int audioBitrate READ getAudioBitrate WRITE setAudioBitrate NOTIFY audioBitrateChanged FINAL)

    // Video
    Q_PROPERTY(QString videoDev READ getVideoDev WRITE setVideoDev NOTIFY videoDevChanged FINAL)
    Q_PROPERTY(QRect camVideoRes READ getCamVideoRes WRITE setCamVideoRes NOTIFY camVideoResChanged FINAL)
    Q_PROPERTY(QRect screenRegion READ getScreenRegion WRITE setScreenRegion NOTIFY screenRegionChanged FINAL)
    Q_PROPERTY(bool screenGrabbed READ getScreenGrabbed WRITE setScreenGrabbed NOTIFY screenGrabbedChanged FINAL)
    Q_PROPERTY(float camVideoFPS READ getCamVideoFPS WRITE setCamVideoFPS NOTIFY camVideoFPSChanged FINAL)

public:
    enum class StyleType
    {
        NONE = 0,
        WITH_CHARS = 1,
        WITHOUT_CHARS = 2
    };

    /** The colour theme: follow the system, or always light, or always dark. */
    enum class ThemeMode
    {
        System = 0,
        Light = 1,
        Dark = 2
    };

    enum class FriendListSortingMode
    {
        Name,
        Activity,
    };

public:
    explicit Settings(IMessageBoxManager& messageBoxManager);
    ~Settings();
    Settings(Settings& settings) = delete;
    Settings& operator=(const Settings&) = delete;

    Paths& getPaths();
    void createSettingsDir();
    void createPersonal(const QString& basename) const;

    void savePersonal();

    void loadGlobal();
    /**
     * KHANDAQ (task 18, D10): the global settings read again, as at a first start when their file is gone (an erase
     * finished): the profile in force too.
     */
    void reloadGlobal();
    void loadPersonal(const Profile& profile, bool newProfile);
    void unloadPersonal(const Profile& profile);

    void resetToDefault();

    struct Request
    {
        QString address;
        QString message;
        bool read;
    };

public slots:
    void saveGlobal() override;
    void sync();
    void setAutoLogin(bool state);
    void updateProfileData(Profile* profile, const QCommandLineParser* parser, bool newProfile);

signals:
    // General
    void autorunChanged(bool enabled);
    void autoSaveEnabledChanged(bool enabled);
    void autostartInTrayChanged(bool enabled);
    void closeToTrayChanged(bool enabled);
    void lightTrayIconChanged(bool enabled);
    /** KHANDAQ (CALL-04, 13.12.2026): Keep the call on top. */
    void callOnTopChanged(bool enabled);
    void minimizeToTrayChanged(bool enabled);
    void notifyChanged(bool enabled);
    void desktopNotifyChanged(bool enabled);
    void showWindowChanged(bool enabled);
    void makeToxPortableChanged(bool enabled);
    void busySoundChanged(bool enabled);
    void notifySoundChanged(bool enabled);
    void inChatSoundsChanged(bool enabled);
    void soundSetChanged(const QString& set);
    void notifyLevelChanged(int level);
    void groupAlwaysNotifyChanged(bool enabled);
    void translationChanged(const QString& translation);
    void currentProfileIdChanged(quint32 id);
    void enableLoggingChanged(bool enabled);
    void autoAwayTimeChanged(int minutes);
    void globalAutoAcceptDirChanged(const QString& path);
    void autoAcceptMaxSizeChanged(size_t size);
    void checkUpdatesChanged(bool enabled);
    void widgetDataChanged(const QString& key);

    // GUI
    void autoLoginChanged(bool enabled);
    void nameColorsChanged(bool enabled);
    void separateWindowChanged(bool enabled);
    void showSystemTrayChanged(bool enabled);
    bool minimizeOnCloseChanged(bool enabled);
    void windowGeometryChanged(const QByteArray& rect);
    void windowStateChanged(const QByteArray& state);
    void splitterStateChanged(const QByteArray& state);
    void dialogGeometryChanged(const QByteArray& rect);
    void dialogSplitterStateChanged(const QByteArray& state);
    void dialogSettingsGeometryChanged(const QByteArray& rect);
    void styleChanged(const QString& style);
    void themeColorChanged(int color);
    void themeModeChanged(int mode);
    void interfaceScaleChanged(double percent);
    void favoriteChatsChanged(const QStringList& chatIds);
    /** KHANDAQ (wave 1, 30.11.2026): the chats the person pinned, or the pin of Saved Messages. */
    void pinnedChatsChanged();
    void compactLayoutChanged(bool enabled);
    void sortingModeChanged(FriendListSortingMode mode);
    void showIdenticonsChanged(bool enabled);

    // ChatView
    void useEmoticonsChanged(bool enabled);
    /** KHANDAQ (task 19C, SET-03): Hide emoji of living beings was switched. */
    void hideLivingEmojiChanged(bool enabled);
    void emojiFontPointSizeChanged(int size);
    void dontGroupWindowsChanged(bool enabled);
    void groupchatPositionChanged(bool enabled);
    /** KHANDAQ (task 16, stage 4): the message size, Heavier or the line spacing changed. */
    void messageTextChanged();
    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme or black of the profile changed; from part 3
     * the person's colours too, while they are drawn.
     */
    void appearancePaletteChanged();
    /**
     * KHANDAQ (task 16, stage 3): the wallpaper of every chat or of a single chat changed: Apply, Reset for this
     * chat, a chat that went, Restore, another profile.
     */
    void chatWallpaperChanged();
    void stylePreferenceChanged(StyleType type);
    void timestampFormatChanged(const QString& format);
    void dateFormatChanged(const QString& format);
    void spellCheckingEnabledChanged(bool enabled);
    /** KHANDAQ (MSG-45): Double-click reaction keeps another choice (getDoubleTapReaction). */
    void doubleTapReactionChanged(const QString& kept);

    // Privacy
    void typingNotificationChanged(bool enabled);
    void sendReadReceiptsChanged(bool enabled);
    /** KHANDAQ (task 31): the default timer of auto-delete changed, in seconds (0 for off). */
    void autoDeleteDefaultChanged(qint64 seconds);
    /** KHANDAQ (task 18, D11): Block screenshots was turned on or off. */
    void blockScreenshotsChanged(bool enabled);
    /** KHANDAQ (task 18, D3): the auto-lock interval of the profile changed. */
    void lockIntervalChanged(int seconds);
    /** KHANDAQ (task 18, D3): erasing after ten wrong tries was turned on or off. */
    void lockEraseChanged(bool enabled);
    void dbSyncTypeChanged(Db::syncType type);

public:
    bool applyCommandLineOptions(const QCommandLineParser& parser);
    static bool verifyProxySettings(const QCommandLineParser& parser);

    bool getMakeToxPortable() const;
    void setMakeToxPortable(bool newValue);

    bool getAutorun() const;
    void setAutorun(bool newValue);

    bool getAutostartInTray() const;
    void setAutostartInTray(bool newValue);

    bool getCloseToTray() const;
    void setCloseToTray(bool newValue);

    bool getMinimizeToTray() const;
    void setMinimizeToTray(bool newValue);

    bool getLightTrayIcon() const;
    void setLightTrayIcon(bool newValue);

    QString getStyle() const;
    void setStyle(const QString& newStyle);

    bool getShowSystemTray() const;
    void setShowSystemTray(bool newValue);

    bool getUseEmoticons() const;
    void setUseEmoticons(bool newValue);
    /**
     * KHANDAQ (task 19C, SET-03): Settings, Chats, Hide emoji of living beings, as on the phones:
     * the picker offers none of the two groups the Android picker drops, and the quick reactions
     * no faces. Off at first.
     */
    bool getHideLivingEmoji() const override;
    void setHideLivingEmoji(bool newValue);

    QString getCurrentProfile() const;
    uint32_t getCurrentProfileId() const;
    void setCurrentProfile(const QString& profile);

    /**
     * The language the interface speaks (KHANDAQ, task 19C, SET-07): the one chosen, or, for Match
     * system and a language no longer offered, the system's (Air::languageInEffect).
     */
    QString getTranslation() const;
    /** The choice as stored: a language, or empty for Match system, the default. */
    QString getTranslationChoice() const;
    void setTranslation(const QString& newValue);

    void setAutoSaveEnabled(bool newValue);
    bool getAutoSaveEnabled() const;

    // ICoreSettings
    bool getEnableIPv6() const override;
    void setEnableIPv6(bool enabled) override;

    bool getForceTCP() const override;
    void setForceTCP(bool enabled) override;

    bool getEnableLanDiscovery() const override;
    void setEnableLanDiscovery(bool enabled) override;

    QString getProxyAddr() const override;
    void setProxyAddr(const QString& address) override;

    ICoreSettings::ProxyType getProxyType() const override;
    void setProxyType(ICoreSettings::ProxyType newValue) override;

    quint16 getProxyPort() const override;
    void setProxyPort(quint16 port) override;

    QNetworkProxy getProxy() const override;

    SIGNAL_IMPL(Settings, enableIPv6Changed, bool enabled)
    SIGNAL_IMPL(Settings, forceTCPChanged, bool enabled)
    SIGNAL_IMPL(Settings, enableLanDiscoveryChanged, bool enabled)
    SIGNAL_IMPL(Settings, proxyTypeChanged, ICoreSettings::ProxyType type)
    SIGNAL_IMPL(Settings, proxyAddressChanged, const QString& address)
    SIGNAL_IMPL(Settings, proxyPortChanged, quint16 port)

    bool getEnableLogging() const;
    void setEnableLogging(bool newValue);

    Db::syncType getDbSyncType() const;
    void setDbSyncType(Db::syncType newValue);

    int getAutoAwayTime() const;
    void setAutoAwayTime(int newValue);

    bool getCheckUpdates() const override;
    void setCheckUpdates(bool newValue);
    qint64 getUpdateLastCheck() const override;
    void setUpdateLastCheck(qint64 secondsSinceEpoch) override;
    QString getUpdateHighestSeen(const QString& platform) const override;
    void setUpdateHighestSeen(const QString& platform, const QString& version) override;
    qint64 getUpdateManifestSerial() const override;
    void setUpdateManifestSerial(qint64 serial) override;
    QString getUpdateState(const QString& key) const override;
    void setUpdateState(const QString& key, const QString& value) override;

    bool getNotify() const override;
    void setNotify(bool newValue) override;

    bool getShowWindow() const override;
    void setShowWindow(bool newValue) override;

    bool getDesktopNotify() const override;
    void setDesktopNotify(bool enabled) override;

    bool getNotifySound() const override;
    void setNotifySound(bool newValue) override;

    Air::Notify::Level getNotifyLevel() const override;
    void setNotifyLevel(Air::Notify::Level level) override;
    bool getNotifyNameless() const override;

    bool getBusySound() const override;
    void setBusySound(bool newValue) override;

    /**
     * KHANDAQ (sounds, 29.11.2026): Sounds in chat, on by default: message_in and message_out of
     * docs/SOUNDS.md, under Sound in Settings, Notifications.
     */
    bool getInChatSounds() const;
    void setInChatSounds(bool newValue);
    /**
     * KHANDAQ (sounds v2, 30.11.2026): Sound set in Settings, Sounds, per device under soundSet
     * (group General): a set id as stored, drops by default. An id this version does not know is
     * kept and plays as drops (Air::Sounds::knownSet).
     */
    QString getSoundSet() const override;
    void setSoundSet(const QString& newValue);

    bool getGroupAlwaysNotify() const override;
    void setGroupAlwaysNotify(bool newValue) override;

    QString getInDev() const override;
    void setInDev(const QString& deviceSpecifier) override;

    bool getAudioInDevEnabled() const override;
    void setAudioInDevEnabled(bool enabled) override;

    QString getOutDev() const override;
    void setOutDev(const QString& deviceSpecifier) override;

    bool getAudioOutDevEnabled() const override;
    void setAudioOutDevEnabled(bool enabled) override;

    qreal getAudioInGainDecibel() const override;
    void setAudioInGainDecibel(qreal dB) override;

    qreal getAudioThreshold() const override;
    void setAudioThreshold(qreal percent) override;

    int getOutVolume() const override;
    int getOutVolumeMin() const override
    {
        return 0;
    }
    int getOutVolumeMax() const override
    {
        return 100;
    }
    void setOutVolume(int volume) override;

    int getAudioBitrate() const override;
    void setAudioBitrate(int bitrate) override;
    static int audioQualityOf(int bitrate);

    bool getEnableTestSound() const override;
    void setEnableTestSound(bool newValue) override;

    bool getEchoCancellation() const override;
    void setEchoCancellation(bool enabled) override;
    bool getNoiseReduction() const override;
    void setNoiseReduction(bool enabled) override;
    bool getAutoMicLevel() const override;
    void setAutoMicLevel(bool enabled) override;

    SIGNAL_IMPL(Settings, inDevChanged, const QString& device)
    SIGNAL_IMPL(Settings, audioInDevEnabledChanged, bool enabled)

    SIGNAL_IMPL(Settings, outDevChanged, const QString& device)
    SIGNAL_IMPL(Settings, audioOutDevEnabledChanged, bool enabled)

    SIGNAL_IMPL(Settings, audioInGainDecibelChanged, qreal dB)
    SIGNAL_IMPL(Settings, audioThresholdChanged, qreal percent)
    SIGNAL_IMPL(Settings, outVolumeChanged, int volume)
    SIGNAL_IMPL(Settings, audioBitrateChanged, int bitrate)
    SIGNAL_IMPL(Settings, enableTestSoundChanged, bool newValue)
    SIGNAL_IMPL(Settings, echoCancellationChanged, bool enabled)
    SIGNAL_IMPL(Settings, noiseReductionChanged, bool enabled)
    SIGNAL_IMPL(Settings, autoMicLevelChanged, bool enabled)

    QString getVideoDev() const override;
    void setVideoDev(const QString& deviceSpecifier) override;

    QRect getScreenRegion() const override;
    void setScreenRegion(const QRect& value) override;

    bool getScreenGrabbed() const override;
    void setScreenGrabbed(bool value) override;

    QRect getCamVideoRes() const override;
    void setCamVideoRes(QRect newValue) override;

    float getCamVideoFPS() const override;
    void setCamVideoFPS(float newValue) override;

    Air::CameraQuality::Choice getCameraQuality() const override;
    void setCameraQuality(Air::CameraQuality::Choice quality) override;

    /**
     * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md sections 1.2 and 3), in khandaq.ini: Keep
     * the call on top, and where the small window of a call was let go on each screen
     * (Air::CallOnTop::screenKey; from the top left of the screen) and on which screen last.
     */
    bool getCallOnTop() const;
    void setCallOnTop(bool enabled);
    QHash<QString, QPoint> getCallWindowPlaces() const;
    QString getCallWindowScreen() const;
    void setCallWindowPlace(const QString& screen, const QPoint& at);

    SIGNAL_IMPL(Settings, videoDevChanged, const QString& device)
    SIGNAL_IMPL(Settings, screenRegionChanged, const QRect& region)
    SIGNAL_IMPL(Settings, screenGrabbedChanged, bool enabled)
    SIGNAL_IMPL(Settings, camVideoResChanged, const QRect& region)
    SIGNAL_IMPL(Settings, camVideoFPSChanged, unsigned short fps)

    bool isAnimationEnabled() const;
    void setAnimationEnabled(bool newValue);

    QString getSmileyPack() const override;
    void setSmileyPack(const QString& value);
    SIGNAL_IMPL(Settings, smileyPackChanged, const QString& name);

    int getThemeColor() const;
    void setThemeColor(int value);

    ThemeMode getThemeMode() const;
    void setThemeMode(ThemeMode mode);

    /**
     * KHANDAQ (0.2.60): the size of the interface in percent, global because it is read before any
     * profile, and in force from the next start of Khandaq. KHANDAQ (K5, X-2): a preset, XS to XL
     * (87.5 to 125), or an exact size in steps of 5 from 85 to 200 (InterfaceScale::normalized);
     * the whole numbers kept before 0.2.109 read as they were.
     */
    double getInterfaceScale() const;
    void setInterfaceScale(double percent);

    /**
     * KHANDAQ (media speed, 30.11.2026): the speed voice notes and audio files play at, in percent
     * (Air::PlaybackSpeed), global as on iOS: one choice of the app for every note after it.
     */
    int getVoiceSpeed() const;
    void setVoiceSpeed(int percent);

    /**
     * KHANDAQ (task 26): what the button at the end of the message field records, a video message
     * (true) or a voice note; a click switches it, and the choice stays on this computer.
     */
    bool getRecordsCircles() const;
    void setRecordsCircles(bool circles);
    /** KHANDAQ (task 26): the note of what a click and a hold do was shown, once, at a switch. */
    bool getRecordSwitchSaid() const;
    void setRecordSwitchSaid(bool said);

    /** Chats starred for the Favorites filter, by Air entry id ("f:" + key, "c:" + group id). */
    QStringList getFavoriteChats() const;
    bool isFavoriteChat(const QString& chatId) const;
    void setFavoriteChat(const QString& chatId, bool favorite);

    /**
     * KHANDAQ (wave 1, 30.11.2026): the chats the person pinned at the top of the list, by the
     * same Air entry ids as the favorites, the one pinned last first (Air::pinChat). Saved
     * Messages is never among them: it is pinned unless getSavedUnpinned says otherwise.
     */
    QStringList getPinnedChats() const;
    void setPinnedChats(const QStringList& chatIds);
    /** KHANDAQ (wave 1, 30.11.2026): the person unpinned Saved Messages; it stands last then. */
    bool getSavedUnpinned() const;
    void setSavedUnpinned(bool unpinned);
    /**
     * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md section 4): what Settings > Chats >
     * Double-click reaction keeps for this profile, on this device: an emoji, "off"
     * (Air::QuickReaction::off), or nothing, a thumbs up; Air::QuickReaction::value says what a
     * double click puts. Each space keeps its own; a backup of the profile does not carry it.
     */
    QString getDoubleTapReaction() const;
    void setDoubleTapReaction(const QString& kept);

    /**
     * What the conversation screens remember about contacts on this device (Air::LocalStore): the
     * hours they were seen online, "mute" and "key verified". Kept with the profile, so it is
     * encrypted together with it.
     */
    QByteArray getAirLocalStore() const;
    void setAirLocalStore(const QByteArray& data);

    /**
     * QA live F11: the chat ids of the groups whose leave is not done and saved yet (Core), so that
     * a leave that the app closing or a crash cut short is finished at the next start.
     */
    QString getPendingGroupLeaves() const;
    void setPendingGroupLeaves(const QString& stored);
    /**
     * 0.2.56: the chat ids of the groups joined by their ID that toxcore has not synced yet
     * (Core), which it does not save: they are joined again at the next start.
     */
    QString getUnsyncedGroupJoins() const;
    void setUnsyncedGroupJoins(const QString& stored);
    /**
     * KHANDAQ (parity GRP-05): the passwords of those joins (Air::GroupPasswords), in a key of
     * their own: a build from before the passwords still reads the joins.
     */
    QString getUnsyncedGroupPasswords() const;
    void setUnsyncedGroupPasswords(const QString& stored);
    /**
     * KHANDAQ (GRP-10, 12.12.2026): those of the joins that wait for an invitation after Enter
     * password, with the contact their line names (Air::WaitingGroupJoins), in a key of their own.
     */
    QString getWaitingGroupJoins() const;
    void setWaitingGroupJoins(const QString& stored);
    /**
     * KHANDAQ (beta feedback 2026-11-22): the groups with a name of our own (Core), which a rename
     * of the profile leaves as they are and a join gives back to them (Air::GroupSelfNames).
     */
    QString getGroupSelfNames() const;
    void setGroupSelfNames(const QString& stored);

    StyleType getStylePreference() const;
    void setStylePreference(StyleType newValue);

    bool isCurstomEmojiFont() const;
    void setCurstomEmojiFont(bool value);

    int getEmojiFontPointSize() const override;
    void setEmojiFontPointSize(int value);

    QString getContactNote(const ToxPk& id) const override;
    void setContactNote(const ToxPk& id, const QString& note) override;

    QString getAutoAcceptDir(const ToxPk& id) const override;
    void setAutoAcceptDir(const ToxPk& id, const QString& dir) override;

    AutoAcceptCallFlags getAutoAcceptCall(const ToxPk& id) const override;
    void setAutoAcceptCall(const ToxPk& id, AutoAcceptCallFlags accept) override;

    QString getGlobalAutoAcceptDir() const;
    void setGlobalAutoAcceptDir(const QString& newValue);

    size_t getMaxAutoAcceptSize() const;
    void setMaxAutoAcceptSize(size_t size);

    bool getAutoGroupInvite(const ToxPk& id) const override;
    void setAutoGroupInvite(const ToxPk& id, bool accept) override;

    // ChatView
    /**
     * KHANDAQ (task 16, stage 4): the text settings of the open profile, `type` of its appearance
     * document (design/DESIGN.md, "Font settings"); before a profile opens, the defaults.
     */
    AppearanceDocument::Text getMessageText() const;
    void setMessageText(const AppearanceDocument::Text& text);
    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme of the open profile, `theme` of its
     * appearance document (design/DESIGN.md, "Themes on the clients"): an authored theme or
     * "custom"; before a profile opens, Air.
     */
    QString getAppearanceTheme() const;
    void setAppearanceTheme(const QString& theme);
    /** The authored theme drawn: the theme, or the base of the person's colours. */
    QString getAppearanceBase() const;
    /** Black background in the dark theme, `black` of the document. */
    bool getBlackBackground() const;
    void setBlackBackground(bool black);
    /**
     * KHANDAQ (task 16, stage 2b, part 3): the person's colours as stored, `custom` of the
     * document, whatever the theme; drawn while the theme is "custom".
     */
    AppearanceDocument::Colours getAppearanceColours() const;
    /** Apply in Your colours: the theme becomes "custom" with these colours. */
    void applyAppearanceColours(const AppearanceDocument::Colours& colours);
    /**
     * KHANDAQ (task 16, stage 3): the wallpaper of every chat, `background` of the document, as
     * read; before a profile opens, none.
     */
    Air::Wallpaper::Entry getChatWallpaper() const;
    /** Apply in Chat wallpaper: `background` with the fields of its kind, the keys not known here kept. */
    void setChatWallpaper(const Air::Wallpaper::Entry& wallpaper);
    /**
     * KHANDAQ (task 16, stage 3, part 2): the wallpaper under a chat (derive.resolve_background): its own entry in
     * `chats`, else the wallpaper of every chat. chatKey is the person's public key or the group's chat id; none for
     * a chat that has no Wallpaper (Saved Messages).
     */
    Air::Wallpaper::Resolved getChatWallpaperOf(const QString& chatKey) const;
    /** Apply on a chat's screen: its entry under the key in upper case (derive.write_chat_background). */
    void setChatWallpaperOf(const QString& chatKey, const Air::Wallpaper::Entry& wallpaper);
    /**
     * Reset for this chat, and a chat that goes (a contact removed, a group left or deleted): every spelling of its
     * key leaves `chats` (derive.reset_chat_background).
     */
    void resetChatWallpaperOf(const QString& chatKey);
    /** The document as stored, for the tests of what Apply writes. */
    QByteArray getAppearanceDocument() const;
    /**
     * Restore default appearance: the document becomes a new profile's, with the keys a newer
     * version wrote kept; the mode follows the system, the chat list is compact. The interface
     * size stays: it is the computer's.
     */
    void restoreDefaultAppearance();
    /**
     * KHANDAQ (task 16, stage 3, part 3): Your photo (design/DESIGN.md, "Your photo"). The profile opens with the
     * folder of its photos (WallpaperPhotos::folderOf) and the name of its .tox file, which the folder's owner file
     * names; the sweep runs then, as it runs after every write of a wallpaper.
     */
    void openWallpaperPhotos(const QString& folder, const QString& toxFile);
    /** The profile open was renamed: the owner file of its folder names its new .tox file. */
    void renameWallpaperPhotos(const QString& toxFile);
    /** The folder of the profile's photos; empty before a profile opens. */
    QString getWallpaperPhotoFolder() const;
    /** The file of a photo's id in that folder; empty when there is no folder or the id is not one. */
    QString getWallpaperPhotoPath(const QString& id) const;
    /** Whether the file of a photo's id is in the folder. */
    bool hasWallpaperPhoto(const QString& id) const;
    /**
     * What the wallpaper of every chat draws (derive.drawn_background): getChatWallpaper, with a photo whose file is
     * not in the folder drawn as none; the entry stays as written.
     */
    Air::Wallpaper::Entry getDrawnChatWallpaper() const;
    /** What a conversation draws (derive.drawn_background): getChatWallpaperOf, a photo without its file as none. */
    Air::Wallpaper::Resolved getDrawnChatWallpaperOf(const QString& chatKey) const;
    /**
     * Apply of a new photo: its file written (<id>.jpg.part, then renamed), then the wallpaper written for every
     * chat (chatKey empty) or for one, while the folder is held, then the save and the sweep. False, with nothing
     * written, when the file could not be.
     */
    bool setChatWallpaperPhoto(const QString& chatKey, const Air::Wallpaper::Entry& wallpaper,
                               const QByteArray& jpeg);
    /**
     * KHANDAQ (task 16, stage 5): the document of the open profile as it is saved, the mode and the density in force
     * written into it: what Export appearance takes its look from (Air::Exchange::lookOf).
     */
    QJsonObject getAppearanceForExport() const;
    /**
     * Apply of an imported look (AppearanceDocument::applyLook), the mode and the density in force following it. A
     * photo that travelled is written the stage 3 way: its file jpeg under photoId (<id>.jpg.part, then renamed),
     * then the document while the folder is held, then the save and the sweep, which removes the photo it replaced.
     * False, with nothing written, when the photo has no id or no file, or its file could not be written.
     */
    bool applyAppearanceLook(const QJsonObject& look, const QString& photoId, const QJsonArray& samples,
                             const QByteArray& jpeg);

    const QString& getTimestampFormat() const;
    void setTimestampFormat(const QString& format);

    const QString& getDateFormat() const;
    void setDateFormat(const QString& format);

    bool getMinimizeOnClose() const;
    void setMinimizeOnClose(bool newValue);

    bool getSpellCheckingEnabled() const;
    void setSpellCheckingEnabled(bool newValue);

    // Privacy
    bool getTypingNotification() const;
    void setTypingNotification(bool enabled);
    /**
     * KHANDAQ (beta ideas 2026-11-20): whether the read receipts of conversations between two
     * people go to the other person (Air::SeenReceipts). On unless the person turns them off.
     */
    bool getSendReadReceipts() const;
    void setSendReadReceipts(bool enabled);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10): the default timer of auto-delete for the
     * chats that begin, in seconds; 0, off, by default. Kept with the profile; a period the
     * contract does not take reads as off.
     */
    qint64 getAutoDeleteDefault() const;
    void setAutoDeleteDefault(qint64 seconds);

    /**
     * KHANDAQ (task 18, D11; docs/DESIGN-spaces.md 9.7, F17): whether this profile's windows are kept
     * out of screenshots and screen recordings, where the system lets an app ask for it. Off unless the
     * person turns it on.
     */
    bool getBlockScreenshots() const;
    void setBlockScreenshots(bool enabled);

    /**
     * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.1): the auto-lock interval of this profile in seconds, one of
     * LockTries::autolockIntervals(); 1 minute until the person picks another. Another value is not taken.
     */
    int getLockInterval() const;
    void setLockInterval(int seconds);
    /**
     * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 6, 13.1): erase everything after ten wrong tries in a row. One
     * setting for the computer, kept in khandaq.ini; off unless the person turns it on.
     */
    bool getLockErase() const;
    void setLockErase(bool enabled);

    QStringList getHiddenMembers() const override;
    /** KHANDAQ (GRP-09): kept as Air::hiddenKeys cleans them. */
    void setHiddenMembers(const QStringList& keys) override;
    SIGNAL_IMPL(Settings, hiddenMembersChanged, QStringList const& keys)

    bool getShowGroupJoinLeaveMessages() const override;
    void setShowGroupJoinLeaveMessages(bool newValue) override;
    SIGNAL_IMPL(Settings, showGroupJoinLeaveMessagesChanged, bool show)

    // State
    QByteArray getWindowGeometry() const;
    void setWindowGeometry(const QByteArray& value);

    QByteArray getWindowState() const;
    void setWindowState(const QByteArray& value);

    QByteArray getSplitterState() const;
    void setSplitterState(const QByteArray& value);

    QByteArray getDialogGeometry() const;
    void setDialogGeometry(const QByteArray& value);

    QByteArray getDialogSplitterState() const;
    void setDialogSplitterState(const QByteArray& value);

    QByteArray getDialogSettingsGeometry() const;
    void setDialogSettingsGeometry(const QByteArray& value);

    void updateFriendAddress(const QString& newAddr);

    QString getFriendAlias(const ToxPk& id) const override;
    void setFriendAlias(const ToxPk& id, const QString& alias) override;

    int getFriendCircleID(const ToxPk& id) const override;
    void setFriendCircleID(const ToxPk& id, int circleID) override;

    QDateTime getFriendActivity(const ToxPk& id) const override;
    void setFriendActivity(const ToxPk& id, const QDateTime& activity) override;

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md section 2): the address of the contact's phone as their packet 181
     * gave it, when it came (ms since 1970) and whether the relay no longer knows it. Kept in the
     * profile's file, so encrypted exactly when the profile is; gone with the contact; never in a
     * backup (PROFILE-BACKUP.md B5).
     */
    struct WakeAddress
    {
        QString url;
        qint64 receivedMs = 0;
        bool dead = false;
    };
    WakeAddress getFriendWakeAddress(const ToxPk& id) const;
    /**
     * The contact sent url now. True when the profile's file has to be written for it: the address
     * changed, it was dead, or the time kept is a day old; a contact who sends the same address
     * again and again writes nothing.
     */
    bool setFriendWakeAddress(const ToxPk& id, const QString& url, qint64 nowMs);
    /** The relay does not know the address: true when that is new. */
    bool setFriendWakeAddressDead(const ToxPk& id);
    /** The address goes (too old to name a route the relay keeps): true when there was one. */
    bool dropFriendWakeAddress(const ToxPk& id);

    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): what the contact's phone gave the previews of its wakes: K of their
     * packet 190/01 (32 bytes, empty for none), and the hashes of their 190/02 (their place in groups) and 190/03 (the
     * groups that may wake them), 16 bytes each. Kept in the profile's file beside their address, so encrypted exactly
     * when the profile is; gone with the contact; never in a backup; never logged. The setters say whether the file has
     * to be written for it (something changed).
     */
    QByteArray getFriendPushPreviewKey(const ToxPk& id) const;
    bool setFriendPushPreviewKey(const ToxPk& id, const QByteArray& key);
    QVector<QByteArray> getFriendGroupPresence(const ToxPk& id) const;
    bool setFriendGroupPresence(const ToxPk& id, const QVector<QByteArray>& hashes);
    QVector<QByteArray> getFriendGroupWake(const ToxPk& id) const;
    bool setFriendGroupWake(const ToxPk& id, const QVector<QByteArray>& hashes);

    void saveFriendSettings(const ToxPk& id) override;
    void removeFriendSettings(const ToxPk& id) override;

    SIGNAL_IMPL(Settings, autoAcceptCallChanged, const ToxPk& id,
                IFriendSettings::AutoAcceptCallFlags accept)
    SIGNAL_IMPL(Settings, autoGroupInviteChanged, const ToxPk& id, bool accept)
    SIGNAL_IMPL(Settings, autoAcceptDirChanged, const ToxPk& id, const QString& dir)
    SIGNAL_IMPL(Settings, contactNoteChanged, const ToxPk& id, const QString& note)

    bool getCompactLayout() const;
    void setCompactLayout(bool value);

    FriendListSortingMode getFriendSortingMode() const;
    void setFriendSortingMode(FriendListSortingMode mode);

    bool getSeparateWindow() const;
    void setSeparateWindow(bool value);

    bool getDontGroupWindows() const;
    void setDontGroupWindows(bool value);

    bool getGroupchatPosition() const;
    void setGroupchatPosition(bool value);

    bool getShowIdenticons() const;
    void setShowIdenticons(bool value);

    bool getAutoLogin() const;
    bool getLoggedOut() const;
    void setLoggedOut(bool state);
    void setEnableGroupChatsColor(bool state);
    bool getEnableGroupChatsColor() const;

    int getCircleCount() const;
    int removeCircle(int id);
    QString getCircleName(int id) const;
    void setCircleName(int id, const QString& name);
    bool getCircleExpanded(int id) const;
    void setCircleExpanded(int id, bool expanded);

    bool addFriendRequest(const QString& friendAddress, const QString& message);
    unsigned int getUnreadFriendRequests() const;
    Request getFriendRequest(int index) const;
    int getFriendRequestSize() const;
    void clearUnreadFriendRequests();
    void removeFriendRequest(int index);
    void readFriendRequest(int index);

    QByteArray getWidgetData(const QString& uniqueName) const;
    void setWidgetData(const QString& uniqueName, const QByteArray& data);

    // Wrappers around getWidgetData() and setWidgetData()
    // Assume widget has a unique objectName set
    template <class T>
    void restoreGeometryState(T* widget) const
    {
        widget->restoreGeometry(getWidgetData(widget->objectName() + "Geometry"));
        widget->restoreState(getWidgetData(widget->objectName() + "State"));
    }
    template <class T>
    void saveGeometryState(const T* widget)
    {
        setWidgetData(widget->objectName() + "Geometry", widget->saveGeometry());
        setWidgetData(widget->objectName() + "State", widget->saveState());
    }

    static uint32_t makeProfileId(const QString& profile);
    /**
     * KHANDAQ (PRF-02): the version of the personal settings this build writes, which a restore of a backup writes
     * its profile's file at (src/persistence/profilebackuprestore.cpp), so nothing upgrades it when it opens.
     */
    static int writtenPersonalVersion();

private:
    struct friendProp;
    friendProp& getOrInsertFriendPropRef(const ToxPk& id);
    static ICoreSettings::ProxyType fixInvalidProxyType(ICoreSettings::ProxyType proxyType);

    template <typename T>
    bool setVal(T& savedVal, T newVal);

    /** KHANDAQ (task 16): the appearance in force, to tell what follows it what changed. */
    struct AppearanceInForce
    {
        ThemeMode mode;
        AppearanceDocument::Text text;
        bool compact;
        /** The authored theme drawn and black (task 16, stage 2b, part 2). */
        QString base;
        bool black;
        /** The person's colours, and whether they are drawn (part 3). */
        bool custom;
        AppearanceDocument::Colours colours;
        /** The wallpaper of every chat (stage 3), and those of single chats as stored (part 2). */
        Air::Wallpaper::Entry wallpaper;
        QJsonValue chatWallpapers;
    };
    AppearanceInForce appearanceInForce() const;
    void announceAppearance(const AppearanceInForce& before);
    static double messageSizeOfChosenFont(const QVariant& chosen);

private slots:
    void savePersonal(QString profileName, const ToxEncrypt* passkey);
    void loadPersonal(QString profileName, const ToxEncrypt* passkey, bool newProfile);
    void leaveProfileAppearance();
    /**
     * KHANDAQ (task 16, stage 3, part 3): after every write of a wallpaper (Apply, Reset for this chat, a chat that
     * goes, Restore default appearance): the profile is saved, then the sweep runs on the thread of the settings after
     * that save, so a file goes only once the document that no longer names it is written.
     */
    void wallpapersWritten();
    /** The sweep of the folder of the profile's photos, against the document as it is now. */
    void sweepWallpaperPhotos();

private:
    bool loaded;

    bool useCustomDhtList;
    int dhtServerId;
    bool dontShowDhtDialog;

    bool autoLogin;
    bool loggedOut = false;
    bool compactLayout;
    FriendListSortingMode sortingMode;
    bool groupchatPosition;
    bool separateWindow;
    bool dontGroupWindows;
    bool showIdenticons;
    bool enableIPv6;
    QString translation;
    bool autostartInTray;
    bool closeToTray;
    bool minimizeToTray;
    bool lightTrayIcon;
    bool useEmoticons;
    bool hideLivingEmoji = false;
    bool checkUpdates;
    qint64 updateLastCheck = 0;
    /** By the platform key of the manifest. */
    QMap<QString, QString> updateHighestSeen;
    /** General/updateHighestSeen, the one version 0.2.65 builds before the review kept for every
     * platform: it goes to the first platform a check concludes for. */
    QString updateHighestSeenLegacy;
    qint64 updateManifestSerial = 0;
    /** KHANDAQ (task 15): the group Update, by key (IUpdateSettings::getUpdateState). */
    QMap<QString, QString> updateState;
    bool notify;
    bool desktopNotify;
    bool showWindow;
    bool notifySound;
    /**
     * Hide message text, of the builds before the notification levels: still read, so that a profile without a level
     * gets the one it maps to (DESIGN-spaces.md 9.2), and still written, for an older build started after this one.
     */
    bool notifyHide;
    /** KHANDAQ (task 18, D6): per profile, as the rest of a space's settings (DESIGN-spaces.md 13). */
    Air::Notify::Level notifyLevel = Air::Notify::Level::Normal;
    bool notifyNameless = false;
    bool busySound;
    bool inChatSounds;
    QString soundSet;
    /**
     * KHANDAQ (GRP-08, 10.12.2026): of the open profile (Notifications/groupMentionsOnly, kept
     * the other way round); until one is open, and for a profile that has none yet, what
     * khandaq.ini held for every profile before (legacyGroupAlwaysNotify, written back as it was
     * read).
     */
    bool groupAlwaysNotify;
    QVariant legacyGroupAlwaysNotify;
    /** KHANDAQ (X-6): Colored names in groups, GUI/coloredNamesInGroups (getEnableGroupChatsColor). */
    bool nameColors;

    bool forceTCP;
    bool enableLanDiscovery;

    ICoreSettings::ProxyType proxyType;
    QString proxyAddr;
    quint16 proxyPort;

    QString currentProfile;
    uint32_t currentProfileId;

    bool enableLogging;

    int autoAwayTime;

    QHash<QString, QByteArray> widgetSettings;
    QHash<QString, QString> autoAccept;
    bool autoSaveEnabled;
    QString globalAutoAcceptDir;
    size_t autoAcceptMaxSize;

    QList<Request> friendRequests;

    // GUI
    QString smileyPack;
    int emojiFontPointSize;
    bool minimizeOnClose;
    QByteArray windowGeometry;
    QByteArray windowState;
    QByteArray splitterState;
    QByteArray dialogGeometry;
    QByteArray dialogSplitterState;
    QByteArray dialogSettingsGeometry;
    QString style;
    bool showSystemTray;

    // ChatView
    StyleType stylePreference;
    int firstColumnHandlePos;
    int secondColumnHandlePosFromRight;
    QString timestampFormat;
    QString dateFormat;
    bool showGroupJoinLeaveMessages;
    bool spellCheckingEnabled;

    // Privacy
    bool typingNotification;
    bool sendReadReceipts = true;
    qint64 autoDeleteDefault = 0;
    bool blockScreenshots = false;
    int lockInterval = 60;
    bool lockErase = false;
    Db::syncType dbSyncType;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): Privacy/hiddenMembers of the profile. Before, the same keys
     * were Privacy/blackList, which dropped what they sent; a profile without the new list takes
     * them from there once.
     */
    QStringList hiddenMembers;

    // Audio
    QString inDev;
    bool audioInDevEnabled;
    qreal audioInGainDecibel;
    qreal audioThreshold;
    QString outDev;
    bool audioOutDevEnabled;
    int outVolume;
    int audioBitrate;
    bool enableTestSound;
    // KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls.
    bool echoCancellation = true;
    // KHANDAQ (calls, CALL-05): the noise reduction and the automatic microphone level of calls.
    bool noiseReduction = true;
    bool autoMicLevel = true;

    // Video
    QString videoDev;
    QRect camVideoRes;
    QRect screenRegion;
    bool screenGrabbed;
    float camVideoFPS;
    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Settings > Calls > Camera quality.
    Air::CameraQuality::Choice cameraQuality = Air::CameraQuality::Choice::Hd;
    // KHANDAQ (CALL-04, 13.12.2026)
    bool callOnTop = true;
    QHash<QString, QPoint> callWindowPlaces;
    QString callWindowScreen;

    struct friendProp
    {
        friendProp() = delete;
        friendProp(QString addr_)
            : addr(addr_)
        {}
        QString alias = "";
        QString addr = "";
        QString autoAcceptDir = "";
        QString note = "";
        int circleID = -1;
        QDateTime activity = QDateTime();
        // KHANDAQ (NOT-03): the address of their phone (getFriendWakeAddress).
        QString wakeAddress;
        qint64 wakeAddressMs = 0;
        bool wakeAddressDead = false;
        // KHANDAQ (NOT-03): what their phone gave the previews of its wakes (getFriendPushPreviewKey).
        QByteArray pushPreviewKey;
        QVector<QByteArray> groupPresence;
        QVector<QByteArray> groupWake;
        AutoAcceptCallFlags autoAcceptCall;
        bool autoGroupInvite = false;
    };

    struct circleProp
    {
        QString name;
        bool expanded;
    };

    QHash<QByteArray, friendProp> friendLst;

    QVector<circleProp> circleLst;

    int themeColor;
    ThemeMode themeMode = ThemeMode::System;
    // KHANDAQ (task 16): the appearance of the open profile as its document; and the mode and
    // the message font khandaq.ini held for every profile before, written back as they were read
    // for the profiles that take them when they first open.
    AppearanceDocument appearance;
    // KHANDAQ (task 16, stage 3, part 3): the folder of the open profile's photos. It is held before bigLock, never
    // after: the sweep and a photo's write take it, then the document.
    WallpaperPhotos wallpaperPhotos;
    QVariant legacyThemeMode;
    QVariant legacyChatMessageFont;
    double interfaceScale = 100;
    int voiceSpeed = 100;
    bool recordsCircles = false;
    bool recordSwitchSaid = false;
    QStringList favoriteChats;
    QStringList pinnedChats;
    bool savedUnpinned = false;
    QString doubleTapReaction;
    QByteArray airLocalStore;
    QString pendingGroupLeaves;
    QString unsyncedGroupJoins;
    QString unsyncedGroupPasswords;
    QString waitingGroupJoins;
    QString groupSelfNames;

    static CompatibleRecursiveMutex bigLock;
    static const QString globalSettingsFile;
    static QThread* settingsThread;
    Paths paths;
    int globalSettingsVersion = 0;
    int personalSettingsVersion = 0;
    IMessageBoxManager& messageBoxManager;
    const Profile* loadedProfile = nullptr;
};
