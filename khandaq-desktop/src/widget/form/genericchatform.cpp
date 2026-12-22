/*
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

#include "genericchatform.h"

#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/content/text.h"
#include "src/chatlog/content/timestamp.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/notes.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/spaces.h"
#include "src/persistence/smileypack.h"
#include "src/platform/mediaaccess.h"
#include "src/widget/air/aircameracapture.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/aircirclerecording.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airphotoeditor.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airvoicerecorder.h"
#include "src/widget/air/airwallpaperpage.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentdialog.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/contentlayout.h"
#include "src/widget/emoticonswidget.h"
#include "src/widget/form/chatform.h"
#include "src/widget/form/loadhistorydialog.h"
#include "src/widget/imagepreviewwidget.h"
#include "src/widget/maskablepixmapwidget.h"
#include "src/widget/searchform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/flyoutoverlaywidget.h"
#include "src/widget/translator.h"
#include "src/widget/widget.h"

#include <QBuffer>
#include <QClipboard>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QFutureWatcher>
#include <QGraphicsProxyWidget>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QPainter>
#include <QPointer>
#include <QRegularExpression>
#include <QStringBuilder>
#include <QTextCursor>
#include <QTextDocument>
#include <QTimer>
#include <QtConcurrent/QtConcurrentRun>
#include <QtGlobal>

#include <algorithm>
#include <memory>

#ifdef SPELL_CHECKING
#include <KF5/SonnetUi/sonnet/spellcheckdecorator.h>
#endif

/**
 * @class GenericChatForm
 * @brief Parent class for all chatforms. It's provide the minimum required UI
 * elements and methods to work with chat messages.
 */

namespace {
const QSize FILE_FLYOUT_SIZE{24, 24};

/** KHANDAQ (MED-25): the words of Send as files for count files: "Send as a file" for one. */
QString sendAsFilesWords(int count)
{
    return AirStrings::text(count == 1 ? AirStrings::Text::MediaSendAsFile : AirStrings::Text::FilesSendAsFiles);
}

/** KHANDAQ (MED-25): what a send of photos and videos goes on with, once they are prepared. */
using PreparedThen = std::function<void(const QStringList& going, const QStringList& refused)>;

/**
 * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): each photo and video among paths prepared off the main thread
 * (Air::MediaClean::prepare) into folder, then then on the main thread while form is there: going holds, in the order
 * of paths, each clean copy (or a file the send refuses anyway, as it is) and every other file as it is; refused the
 * photos and videos that could not be cleaned. Without a photo or a video, then at once with paths.
 */
void prepareMedia(QObject* form, const QString& folder, const QStringList& paths, PreparedThen then)
{
    QStringList media;
    for (const QString& path : paths) {
        if (Air::MediaClean::isMediaName(QFileInfo(path).fileName())) {
            media.append(path);
        }
    }
    if (media.isEmpty()) {
        then(paths, QStringList());
        return;
    }
    using Done = QHash<QString, Air::MediaClean::Prepared>;
    auto* const preparing = new QFutureWatcher<Done>(form);
    QObject::connect(preparing, &QFutureWatcher<Done>::finished, form, [preparing, paths, then] {
        const Done done = preparing->result();
        preparing->deleteLater();
        QStringList going;
        QStringList refused;
        for (const QString& path : paths) {
            if (!done.contains(path)) {
                going.append(path);
                continue;
            }
            const Air::MediaClean::Prepared prepared = done.value(path);
            if (prepared.outcome == Air::MediaClean::Prepared::Outcome::Refused) {
                refused.append(path);
            } else {
                going.append(prepared.path);
            }
        }
        then(going, refused);
    });
    // On the threads of the files of the user, off the global pool, as their pictures are read.
    preparing->setFuture(QtConcurrent::run(&Air::fileReads(), [media, folder]() {
        Done done;
        for (const QString& path : media) {
            if (!done.contains(path)) {
                done.insert(path, Air::MediaClean::prepare(path, folder));
            }
        }
        return done;
    }));
}

QString formatQuoteForSend(const QString& quote)
{
    QString formatted = quote;
    formatted.insert(0, QStringLiteral("> "));
    formatted.replace(QRegExp(QStringLiteral("\r\n|[\r\n\u2028\u2029]")), QStringLiteral("\n> "));
    if (!formatted.endsWith(QLatin1Char('\n'))) {
        formatted.append(QLatin1Char('\n'));
    }
    return formatted;
}

/**
 * The words of the field as Send hands them over: after the lines of a quote, or after the header
 * of a reply (KHANDAQ 0.2.58). A /me action takes no reply: the header would stand in the line of
 * the action on every reader, so the reply waits for the next message. KHANDAQ (26.11.2026): the
 * block of mentions goes right after the header of a reply, and first of all before the lines of a
 * quote, where every reader looks for it.
 */
QString withQuote(const ChatQuotePreview& preview, const QString& words, bool isAction,
                  const QString& mentions)
{
    if (!preview.hasQuote()) {
        return mentions + words;
    }
    if (preview.isReply()) {
        return isAction ? words : Air::replyHead(preview.reply()) + mentions + words;
    }
    return mentions + formatQuoteForSend(preview.quoteText()) + words;
}

/**
 * The field lies inside the composer's frame: no frame or fill of its own, 8 px above the text
 * and 4 px at its sides (kq-compose textarea; one pixel less below, so one line is as high as
 * "Send").
 */
const QString MESSAGE_EDIT_STYLE = QStringLiteral(
    "QTextEdit { background: transparent; border: none; padding: 8px 4px 7px 4px; }");

ChatWidget::Kind chatWidgetKind(const Chat* chat)
{
    if (qobject_cast<const Friend*>(chat)) {
        return ChatWidget::Kind::Person;
    }
    if (qobject_cast<const NotesChat*>(chat)) {
        return ChatWidget::Kind::Notes;
    }
    return ChatWidget::Kind::Group;
}

} // namespace

QString GenericChatForm::ownReactionOn(const ChatLogItem& item)
{
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return item.getContentAsMessage().marks.emojiOf(Air::ownReactionActor());
    case ChatLogItem::ContentType::fileTransfer:
        return item.getContentAsFile().marks.emojiOf(Air::ownReactionActor());
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return QString();
}

std::function<QIcon(const QString&)> GenericChatForm::reactionPictures() const
{
    if (!settings.getUseEmoticons()) {
        return {};
    }
    const SmileyPack* const pack = &smileyPack;
    return [pack](const QString& emoji) { return pack->pictureOf(emoji); };
}

QStringList GenericChatForm::everyReaction() const
{
    const bool hideLiving = settings.getHideLivingEmoji();
    QStringList emoji;
    for (const QStringList& set : smileyPack.getEmoticons()) {
        if (!SmileyPack::isOfferedInPicker(set, hideLiving)) {
            continue;
        }
        // The emoji of the set, not one of its shortcodes or smileys (":)"), which a pack may list
        // first.
        for (const QString& item : set) {
            if (EmojiRules::unitsOf(item) == QStringList{item}) {
                emoji.append(item);
                break;
            }
        }
    }
    return emoji;
}

/**
 * @brief Searches for name (possibly alias) of someone with specified public key among all of your
 * friends or groups you are participated
 * @param pk Searched public key
 * @return Name or alias of someone with such public key, or public key string representation if no
 * one was found
 */
QString GenericChatForm::resolveToxPk(const ToxPk& pk)
{
    Friend* f = friendList.findFriend(pk);
    if (f) {
        return f->getDisplayedName();
    }

    for (Group* it : groupList.getAllGroups()) {
        QString res = it->resolveToxPk(pk);
        if (!res.isEmpty()) {
            return res;
        }
    }

    return pk.toString();
}

namespace
{
const QString STYLE_PATH = QStringLiteral("chatForm/buttons.css");
}

namespace
{

template <class T, class Fun>
QPushButton* createButton(const QString& name, T* self, Fun onClickSlot,
    Settings& settings, Style& style)
{
    QPushButton* btn = new QPushButton();
    // Fix for incorrect layouts on OS X as per
    // https://bugreports.qt-project.org/browse/QTBUG-14591
    btn->setAttribute(Qt::WA_LayoutUsesWidgetRect);
    btn->setObjectName(name);
    btn->setProperty("state", "green");
    btn->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    QObject::connect(btn, &QPushButton::clicked, self, onClickSlot);
    return btn;
}

} // namespace

GenericChatForm::GenericChatForm(const Core& core_, const Chat* chat, IChatLog& chatLog_,
                                 IMessageDispatcher& messageDispatcher_, DocumentCache& documentCache,
                                 SmileyPack& smileyPack_, Settings& settings_, Style& style_,
                                 IMessageBoxManager& messageBoxManager, FriendList& friendList_,
                                 GroupList& groupList_, QWidget* parent_)
    : QWidget(parent_, Qt::Window)
    , core{core_}
    , audioInputFlag(false)
    , audioOutputFlag(false)
    , chatLog(chatLog_)
    , messageDispatcher(messageDispatcher_)
    , smileyPack{smileyPack_}
    , settings{settings_}
    , style{style_}
    , friendList{friendList_}
    , groupList{groupList_}
{
    curRow = 0;
    headWidget = new ChatFormHeader(settings, style);
    searchForm = new SearchForm(settings, style);
    dateInfo = new AirDayPlate(this);
    chatWidget = new ChatWidget(chatLog_, core, documentCache, smileyPack, settings, style,
                                messageBoxManager, this, chatWidgetKind(chat));
    searchForm->hide();
    dateInfo->setVisible(false);
    // KHANDAQ (task 16, stage 3): the plate of the day stands on the wallpaper of the log under it.
    chatWidget->setWallpaperPlate(dateInfo);
    dateInfo->setGround([this](QPainter& painter, const QRect& rect) {
        chatWidget->paintWallpaper(painter, dateInfo, rect);
    });
    // KHANDAQ (task 16, stage 3, part 2): a person and a group have a wallpaper of their own, under their key;
    // Saved Messages has none and draws the wallpaper of every chat.
    if (chat && chatWidgetKind(chat) != ChatWidget::Kind::Notes) {
        wallpaperChat = chat;
        wallpaperChatKey = chat->getPersistentId().toString();
        chatWidget->setWallpaperChat(wallpaperChatKey);
    }

    // settings
    connect(&settings, &Settings::emojiFontPointSizeChanged, chatWidget, &ChatWidget::forceRelayout);
    connect(&settings, &Settings::messageTextChanged, this, &GenericChatForm::onMessageTextChanged);
    // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): a new choice of Text formatting draws every
    // message on the screen again at once (ChatMessage::updateMessage), the captions of albums too.
    connect(&settings, &Settings::stylePreferenceChanged, this,
            [this] { chatWidget->refreshNamedParts(); });

    quotePreview = new ChatQuotePreview(this);
    msgEdit = new ChatTextEdit();
#ifdef SPELL_CHECKING
    if (settings.getSpellCheckingEnabled()) {
        decorator = new Sonnet::SpellCheckDecorator(msgEdit);
    }
#endif

    sendButton = createButton("sendButton", this, &GenericChatForm::sendComposed, settings, style);
    emoteButton = createButton("emoteButton", this, &GenericChatForm::onEmoteButtonClicked, settings, style);

    fileButton = createButton("fileButton", this, &GenericChatForm::onAttachClicked, settings, style);
    screenshotButton = createButton("screenshotButton", this, &GenericChatForm::onScreenshotClicked, settings, style);

    // TODO: Make updateCallButtons (see ChatForm) abstract
    //       and call here to set tooltips.

    fileFlyout = new FlyoutOverlayWidget;
    QHBoxLayout* fileLayout = new QHBoxLayout(fileFlyout);
    fileLayout->addWidget(screenshotButton);
    fileLayout->setContentsMargins(0, 0, 0, 0);
    fileLayout->setSpacing(0);
    fileLayout->setMargin(0);

    msgEdit->setFrameStyle(QFrame::NoFrame);

    // The conversation stands on the surface of the column it is shown in.
    setAutoFillBackground(true);

    bodySplitter = new QSplitter(Qt::Vertical, this);
    QWidget* contentWidget = new QWidget(this);
    bodySplitter->addWidget(contentWidget);

    QVBoxLayout* mainLayout = new QVBoxLayout();
    mainLayout->addWidget(bodySplitter);
    mainLayout->setMargin(0);

    setLayout(mainLayout);

    // kq-composer: the paperclip, the field, the emoji and "Send" in one frame. The old buttons stay
    // hidden and do what the composer asks of them, so their connections hold.
    composer = new AirComposer(msgEdit, contentWidget);
    // KHANDAQ (0.2.60): the emoji came back (users could not send any from the computer); a build
    // without a set has nothing to offer.
    composer->setEmojiVisible(!smileyPack.getEmoticons().empty());
    connect(composer, &AirComposer::emojiRequested, this, &GenericChatForm::showEmoticons);
    // KHANDAQ (0.2.60): voice notes from the computer too; a build whose FFmpeg cannot write them
    // offers no microphone.
    composer->setVoiceVisible(AirVoiceEncoder::canEncode());
    // KHANDAQ (task 26): the button records what it shows: genericchatformrecord.cpp.
    setUpRecording();
    {
        // One recorder for the app: every form listens and takes what is about its own note.
        AirVoiceRecorder* const recorder = &AirVoiceRecorder::instance();
        // KHANDAQ (beta feedback 2026-11-22): the bar says what the recorder did, which is nothing
        // without a microphone open for the note.
        const auto showPause = [this, recorder] {
            composer->setRecordingPaused(recorder->isPaused(), recorder->canPause());
        };
        connect(composer, &AirComposer::voicePauseRequested, this,
                [this, recorder, showPause](bool paused) {
                    if (recorder->isRecordingFor(this)) {
                        recorder->setPaused(paused);
                        showPause();
                    }
                });
        connect(recorder, &AirVoiceRecorder::elapsedChanged, this, [this, recorder](qint64 ms) {
            if (recorder->isRecordingFor(this)) {
                composer->setRecordingTime(ms, static_cast<double>(ms)
                                                   / AirVoiceRecorder::longestMs);
            }
        });
        connect(recorder, &AirVoiceRecorder::limitReached, this, [this, recorder, showPause] {
            if (recorder->isRecordingFor(this)) {
                composer->setRecordingTime(AirVoiceRecorder::longestMs, 1.0);
                showPause();
                recordingHeld = false;
                sendVoiceNote(true);
                if (recorder->isRecordingFor(this)) {
                    // It waits for Send (a person gone offline): no longer held.
                    composer->setRecordingStage(AirComposer::RecordingStage::Locked);
                }
            }
        });
        connect(recorder, &AirVoiceRecorder::lost, this, [this, recorder, showPause] {
            if (recorder->isRecordingFor(this)) {
                showPause();
                AirToast::post(this, AirStrings::text(AirStrings::Text::VoiceNoMicrophone));
            }
        });
        connect(recorder, &AirVoiceRecorder::ended, this, [this, recorder] {
            if (!recorder->isRecordingFor(this) && !circleRecording) {
                recordingHeld = false;
                composer->setRecording(false);
            }
        });
    }
    composer->addAbove(quotePreview);
    for (QPushButton* button : {emoteButton, fileButton, sendButton}) {
        button->setParent(contentWidget);
        button->hide();
    }
    connect(composer, &AirComposer::sendRequested, sendButton, &QPushButton::click);
    connect(composer, &AirComposer::attachRequested, this, [this](const QPoint& globalPos) {
        // KHANDAQ (parity MED-23, X-1, docs/MESSAGE-MENU.md 4): the items of every client, in
        // their order and words; a computer takes no picture and sends no place yet (MED-07,
        // MED-08). A group's limit, when the group form gave one, stands over them.
        Air::AttachFacts facts;
        facts.group = !attachLimit.isEmpty();
        // KHANDAQ (parity MED-07): Camera too, first; with no camera it says so when chosen.
        facts.camera = true;
        const Air::AttachMenu items = Air::attachItems(facts);
        QMenu attachMenu(this);
        if (items.groupLimit) {
            attachMenu.addAction(attachLimit)->setEnabled(false);
            attachMenu.addSeparator();
        }
        QAction* fileAction = nullptr;
        QAction* screenshotAction = nullptr;
        QAction* cameraAction = nullptr;
        for (const Air::AttachItem item : items.items) {
            switch (item) {
            case Air::AttachItem::File:
                fileAction = attachMenu.addAction(AirStrings::text(AirStrings::Text::AttachFile));
                fileAction->setEnabled(fileButton->isEnabled());
                break;
            case Air::AttachItem::Screenshot:
                screenshotAction =
                    attachMenu.addAction(AirStrings::text(AirStrings::Text::AttachScreenshot));
                screenshotAction->setEnabled(screenshotButton->isEnabled());
                break;
            case Air::AttachItem::Camera:
                cameraAction = attachMenu.addAction(AirStrings::text(AirStrings::Text::AttachCamera));
                cameraAction->setObjectName(QStringLiteral("attachCamera"));
                cameraAction->setEnabled(fileButton->isEnabled());
                break;
            case Air::AttachItem::Gallery:
            case Air::AttachItem::Video:
            case Air::AttachItem::Location:
                break;
            }
        }
        QAction* const chosen = attachMenu.exec(globalPos);
        if (chosen && chosen == cameraAction) {
            openCamera();
        } else if (chosen && chosen == fileAction) {
            fileButton->click();
        } else if (chosen && chosen == screenshotAction) {
            screenshotButton->click();
        }
    });
    connect(headWidget, &ChatFormHeader::searchRequested, this, &GenericChatForm::searchFormShow);

    // The log, the tray and the composer keep their own margins; the column has none.
    contentLayout = new QVBoxLayout(contentWidget);
    contentLayout->setContentsMargins(0, 0, 0, 0);
    contentLayout->setSpacing(0);
    contentLayout->addWidget(searchForm);
    contentLayout->addWidget(dateInfo);
    contentLayout->addWidget(chatWidget);
    contentLayout->addWidget(composer);

    // A pasted picture or a screenshot waits here, right over the field (takePastedImages).
    // KHANDAQ (0.2.60): in line with the field, as far from the edge as the composer keeps it; it
    // stood against the edge of the column. Hidden, its row takes no room.
    imagePreview = new ImagePreviewButton(this);
    imagePreview->setFixedSize(100, 100);
    imagePreview->setFlat(true);
    imagePreview->setStyleSheet("QPushButton { border: 0px }");
    imagePreview->hide();
    auto* const cancelPreview = new QPushButton(imagePreview);
    cancelPreview->setFixedSize(20, 20);
    cancelPreview->move(QPoint(80, 0));
    cancelPreview->setIcon(QIcon(style.getImagePath("rejectCall/rejectCall.svg", settings)));
    cancelPreview->setFlat(true);
    connect(cancelPreview, &QPushButton::pressed, this, &GenericChatForm::cancelImagePreview);
    auto* const previewRow = new QHBoxLayout();
    previewRow->setContentsMargins(AirTokens::Space::s16, AirTokens::Space::s8,
                                   AirTokens::Space::s16, 0);
    previewRow->addWidget(imagePreview);
    previewRow->addStretch(1);
    contentLayout->insertLayout(contentLayout->indexOf(composer), previewRow);

    // KHANDAQ (0.2.58): Reply first, on the message or the file the menu is opened on.
    replyAction = menu.addAction(QString());
    connect(replyAction, &QAction::triggered, this, &GenericChatForm::replyToMenuEntry);
    // KHANDAQ (0.2.63): then React, with the emoji the phones offer, on that entry too.
    reactMenu = menu.addMenu(QString());
    for (const QString& emoji : Air::quickReactions()) {
        QAction* const reaction = reactMenu->addAction(emoji);
        reaction->setCheckable(true);
        reaction->setData(emoji);
        connect(reaction, &QAction::triggered, this, [this, emoji] { reactTo(menuEntry, emoji); });
    }
    // KHANDAQ (28.11.2026): then Edit, on a text of ours that may still change.
    editEntryAction = menu.addAction(QString());
    connect(editEntryAction, &QAction::triggered, this, [this] { startEdit(menuEntry); });
    quoteAction = menu.addAction(QIcon(), QString(), this, SLOT(quoteSelectedText()),
                                 QKeySequence(Qt::ALT + Qt::Key_Q));
    addAction(quoteAction);
    menu.addSeparator();

    goToCurrentDateAction = menu.addAction(QIcon(), QString(), this, SLOT(goToCurrentDate()),
                                  QKeySequence(Qt::CTRL + Qt::Key_G));
    addAction(goToCurrentDateAction);

    menu.addSeparator();

    searchAction = menu.addAction(QIcon(), QString(), this, SLOT(searchFormShow()),
                                  QKeySequence(Qt::CTRL + Qt::Key_F));
    addAction(searchAction);

    menu.addSeparator();

    menu.addActions(chatWidget->actions());
    menu.addSeparator();

    clearAction = menu.addAction(QIcon::fromTheme("edit-clear"), QString(),
                                 this, SLOT(clearChatArea()),
                                 QKeySequence(Qt::CTRL + Qt::SHIFT + Qt::Key_L));
    addAction(clearAction);

    copyLinkAction = menu.addAction(QIcon(), QString(), this, SLOT(copyLink()));
    menu.addSeparator();

    loadHistoryAction = menu.addAction(QIcon(), QString(), this, SLOT(onLoadHistory()));
    exportChatAction =
        menu.addAction(QIcon::fromTheme("document-save"), QString(), this, SLOT(onExportChat()));

    connect(chatWidget, &ChatWidget::customContextMenuRequested, this,
            &GenericChatForm::onChatContextMenuRequested);
    connect(chatWidget, &ChatWidget::firstVisibleLineChanged, this, &GenericChatForm::updateShowDateInfo);

    connect(searchForm, &SearchForm::searchInBegin, chatWidget, &ChatWidget::startSearch);
    connect(searchForm, &SearchForm::searchUp, chatWidget, &ChatWidget::onSearchUp);
    connect(searchForm, &SearchForm::searchDown, chatWidget, &ChatWidget::onSearchDown);
    // KHANDAQ (inbox #114): the search ends as its bar closes, not as the window comes back with
    // it open.
    connect(searchForm, &SearchForm::visibleChanged, chatWidget, [this] {
        if (searchForm->isHidden()) {
            chatWidget->removeSearchPhrase();
        }
    });
    connect(chatWidget, &ChatWidget::messageNotFoundShow, searchForm, &SearchForm::showMessageNotFound);
    // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the counter, Nothing found, the steps.
    connect(chatWidget, &ChatWidget::searchStepsChanged, searchForm,
            [this] { searchForm->showSteps(chatWidget->searchSteps()); });

    // KHANDAQ (01.12.2026, inbox #104): one who writes is at work in the chat.
    connect(msgEdit, &ChatTextEdit::textChanged, chatWidget, &ChatWidget::noteTouch);
    // KHANDAQ (inbox #44): Enter sends as Send does, the picture that waits over the field first,
    // then the words (sendComposed).
    connect(msgEdit, &ChatTextEdit::enterPressed, this, &GenericChatForm::sendComposed);
    connect(msgEdit, &ChatTextEdit::pasteFiles, this, &GenericChatForm::onPasteFiles);
    connect(msgEdit, &ChatTextEdit::escapePressed, this, [this]() {
        // An edit ends first, and gives back the quote or the reply that waited before it, and the
        // picture.
        if (editing) {
            endEdit();
            return;
        }
        if (quotePreview->hasQuote()) {
            quotePreview->clearQuote();
        }
        cancelImagePreview();
    });
    // The cross of the bar, or a quote or a reply taking its place, ends an edit.
    connect(quotePreview, &ChatQuotePreview::changed, this, [this] {
        if (editing && !quotePreview->isEdit()) {
            endEdit();
        }
    });

    connect(&style, &Style::themeReload, this, &GenericChatForm::reloadTheme);

    reloadTheme();

    fileFlyout->setFixedSize(FILE_FLYOUT_SIZE);
    fileFlyout->setParent(this);
    fileButton->installEventFilter(this);
    fileFlyout->installEventFilter(this);

    retranslateUi();
    Translator::registerHandler(std::bind(&GenericChatForm::retranslateUi, this), this);

    // update header on name/title change
    // KHANDAQ (names, 30.11.2026): the name as the chat shows it; a group tells its title.
    connect(chat, &Chat::displayedNameChanged, this,
            [this, chat] { setName(chat->getDisplayedName()); });

    // KHANDAQ (wave 1, 30.11.2026): the menu of a message, the pinned message and the choice of
    // messages (genericchatformmenu.cpp).
    setUpMessageMenu();
}

GenericChatForm::~GenericChatForm()
{
    Translator::unregister(this);
    delete searchForm;
}

void GenericChatForm::adjustFileMenuPosition()
{
    QPoint pos = fileButton->mapTo(bodySplitter, QPoint());
    QSize size = fileFlyout->size();
    fileFlyout->move(pos.x() - size.width(), pos.y());
}

void GenericChatForm::showFileMenu()
{
    if (!fileFlyout->isShown() && !fileFlyout->isBeingShown()) {
        adjustFileMenuPosition();
    }

    fileFlyout->animateShow();
}

void GenericChatForm::hideFileMenu()
{
    if (fileFlyout->isShown() || fileFlyout->isBeingShown())
        fileFlyout->animateHide();
}

QDateTime GenericChatForm::getLatestTime() const
{
    if (chatLog.getFirstIdx() == chatLog.getNextIdx())
        return QDateTime();

    const auto shouldUseTimestamp = [this] (ChatLogIdx idx) {
        if (chatLog.at(idx).getContentType() != ChatLogItem::ContentType::systemMessage) {
            return true;
        }

        const auto& message = chatLog.at(idx).getContentAsSystemMessage();
        switch (message.messageType) {
            case SystemMessageType::incomingCall:
            case SystemMessageType::outgoingCall:
            case SystemMessageType::callEnd:
            case SystemMessageType::unexpectedCallEnd:
                return true;
            case SystemMessageType::cleared:
            case SystemMessageType::titleChanged:
            case SystemMessageType::peerStateChange:
            case SystemMessageType::peerNameChanged:
            case SystemMessageType::userLeftGroup:
            case SystemMessageType::userJoinedGroup:
            case SystemMessageType::fileSendFailed:
            case SystemMessageType::messageSendFailed:
            case SystemMessageType::selfJoinedGroup:
            case SystemMessageType::selfLeftGroup:
            // KHANDAQ (task 31): a change of auto-delete does not move the conversation.
            case SystemMessageType::autoDeleteChanged:
            // KHANDAQ (task 46, GRP-31): nor does a member list hidden or shown.
            case SystemMessageType::memberListChanged:
                return false;
        }

        qWarning("Unexpected system message type %d", static_cast<int>(message.messageType));
        return false;
    };

    ChatLogIdx idx = chatLog.getNextIdx();
    while (idx > chatLog.getFirstIdx()) {
        idx = idx - 1;
        // KHANDAQ (inbox #61): an entry its author deleted, or a message taken back, keeps its
        // index but no longer moves the conversation, as the list leaves it out too. Asked after
        // shouldUseTimestamp, which loads the entry: one the history keeps erased is left out as
        // it loads (ChatHistory::loadHistoryIntoSessionChatLog).
        if (shouldUseTimestamp(idx) && !chatLog.isCancelled(idx)) {
            return chatLog.at(idx).getTimestamp();
        }
    }

    return QDateTime();
}

void GenericChatForm::reloadTheme()
{
    // No sheet for the whole form: it painted every child, the tray and the composer included,
    // with the old theme's ground. The form fills itself with the column's surface instead, and
    // the quote above the composer paints itself from the tokens.
    msgEdit->setStyleSheet(MESSAGE_EDIT_STYLE);
    msgEdit->setFont(ChatMessage::bodyFont(settings));

    emoteButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    fileButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    screenshotButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    sendButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
}

void GenericChatForm::setName(const QString& newName)
{
    headWidget->setName(newName);
}

void GenericChatForm::show(ContentLayout* contentLayout_)
{
    // KHANDAQ (inbox #110): a chat that opens shows its latest pin on the bar.
    pins.showLatest();
    showPinned();

    contentLayout_->mainHead->layout()->addWidget(headWidget);
    headWidget->show();
    contentLayout_->setFlush(true);

#if QT_VERSION < QT_VERSION_CHECK(5, 12, 4) && QT_VERSION > QT_VERSION_CHECK(5, 11, 0)
    // HACK: switching order happens to avoid a Qt bug causing segfault, present between these versions.
    // this could cause flickering if our form is shown before added to the layout
    // https://github.com/qTox/qTox/issues/5570
    QWidget::show();
    contentLayout->mainContent->layout()->addWidget(this);
#else
    contentLayout_->mainContent->layout()->addWidget(this);
    QWidget::show();
#endif
}

void GenericChatForm::markUnread(int count, const QDateTime& since)
{
    chatWidget->markUnread(count, since);
}

void GenericChatForm::setBadges(ChatBadgeBook* book, const QString& chatKey)
{
    chatWidget->setBadges(book, chatKey);
}

bool GenericChatForm::showFirstBadge()
{
    return chatWidget->showFirstBadge();
}

void GenericChatForm::setAttachLimit(const QString& words)
{
    attachLimit = words;
    composer->setAttachNote(words);
}

void GenericChatForm::showEvent(QShowEvent* event)
{
    std::ignore = event;
    // KHANDAQ (task 26): the button shows what this computer records now, switched in any chat.
    showRecordKind();
    msgEdit->setFocus();
}

bool GenericChatForm::event(QEvent* e)
{
    // If the user accidentally starts typing outside of the msgEdit, focus it automatically
    if (e->type() == QEvent::KeyPress) {
        QKeyEvent* ke = static_cast<QKeyEvent*>(e);
        if ((ke->modifiers() == Qt::NoModifier || ke->modifiers() == Qt::ShiftModifier)
                && !ke->text().isEmpty()) {
            if (searchForm->isHidden()) {
                msgEdit->sendKeyEvent(ke);
                msgEdit->setFocus();
            } else {
                searchForm->insertEditor(ke->text());
                searchForm->setFocusEditor();
            }
        }
    }
    return QWidget::event(e);
}

void GenericChatForm::onChatContextMenuRequested(QPoint pos)
{
    QWidget* sender = static_cast<QWidget*>(QObject::sender());
    pos = sender->mapToGlobal(pos);

    // If we right-clicked on a link, give the option to copy it
    ChatLineContent* const clickedContent = chatWidget->getContentFromGlobalPos(pos);
    const QPointF scenePos = chatWidget->mapToScene(chatWidget->mapFromGlobal(pos));
    QString linkTarget;
    if (Text* const clickedText = qobject_cast<Text*>(clickedContent)) {
        linkTarget = clickedText->getLinkAt(scenePos);
    } else if (auto* const proxy = qobject_cast<ChatLineContentProxy*>(clickedContent)) {
        // KHANDAQ (MSG-17, 13.12.2026): a link of an album's caption too, so that Copy Link copies
        // the link pressed (docs/LINKS.md section 16); before, the album's menu copied its first.
        if (const auto* const grid = qobject_cast<const AirAlbumGrid*>(proxy->getWidget())) {
            const QGraphicsProxyWidget* const holder = grid->graphicsProxyWidget();
            const QPointF at =
                holder ? holder->mapFromScene(scenePos) : proxy->mapFromScene(scenePos);
            linkTarget = grid->linkAt(at.toPoint());
        }
    }
    const bool clickedOnLink = !linkTarget.isEmpty();
    if (clickedOnLink) {
        copyLinkAction->setData(linkTarget);
    }
    copyLinkAction->setVisible(clickedOnLink);
    ChatLogIdx entry{0};
    const bool onEntry = chatWidget->entryAtGlobalPos(pos, entry);
    // KHANDAQ (wave 1, 30.11.2026): a message or a file opens its own menu, as in Telegram; the
    // menu of the chat stays for the rest of the transcript.
    if (onEntry && opensMessageMenu(entry)) {
        showMessageMenu(entry, pos, clickedOnLink ? copyLinkAction->data().toString() : QString());
        return;
    }
    menuEntry = entry;
    replyAction->setVisible(onEntry && (canReplyTo(entry) || repliesElsewhere(entry)));
    const bool reacts = onEntry && canReactTo(entry);
    reactMenu->menuAction()->setVisible(reacts);
    editEntryAction->setVisible(onEntry && canEdit(entry));
    if (reacts) {
        // Ours is checked: choosing it again takes it back.
        const QString own = ownReactionOn(chatLog.at(entry));
        // KHANDAQ (task 19C, SET-03; task 27): what the rules offer, no faces while living beings
        // are hidden (Air::quickReactions).
        const bool hideLiving = settings.getHideLivingEmoji();
        for (QAction* const reaction : reactMenu->actions()) {
            reaction->setChecked(reaction->data().toString() == own);
            reaction->setVisible(EmojiRules::offered(reaction->data().toString(), hideLiving));
        }
    }
    prepareChatMenu(pos);

    menu.exec(pos);
}

void GenericChatForm::prepareChatMenu(QPoint globalPos)
{
    std::ignore = globalPos;
}

void GenericChatForm::onPasteFiles(const QStringList& paths)
{
    std::ignore = paths;
}

QString GenericChatForm::sendNameOf(const QString& path) const
{
    const auto named = forwardNames.constFind(path);
    return named != forwardNames.cend() ? named.value() : QFileInfo(path).fileName();
}

void GenericChatForm::sendPreparedFiles(const QStringList& paths)
{
    std::ignore = paths;
}

void GenericChatForm::sendFilesFrom(const QStringList& paths, const QString& caption, bool asAlbum)
{
    sendPreparedAlbum(paths, caption, asAlbum);
}

void GenericChatForm::sendForwardedWithLine(const QStringList& paths, const QString& line,
                                            bool asAlbum)
{
    sendPreparedAlbum(paths, line, asAlbum);
}

void GenericChatForm::sendPreparedAlbum(const QStringList& paths, const QString& caption,
                                        bool asAlbum)
{
    std::ignore = asAlbum;
    sendPreparedFiles(paths);
    if (!caption.trimmed().isEmpty()) {
        messageDispatcher.sendMessage(false, caption.trimmed());
    }
}

QString GenericChatForm::voiceRefusal() const
{
    return QString();
}

void GenericChatForm::startVoiceNote(bool locked)
{
    AirVoiceRecorder& recorder = AirVoiceRecorder::instance();
    if (recorder.isRecordingFor(this)) {
        return;
    }
    const QString refusal = voiceRefusal();
    if (!refusal.isEmpty()) {
        AirToast::post(this, refusal);
        return;
    }
    const QPointer<GenericChatForm> self(this);
    // KHANDAQ (task 26): a hold records only while it is on. The system's question comes while the
    // button is held and its answer after it was let go: the next hold records.
    const bool asks =
        MediaAccess::state(MediaAccess::Device::Microphone) != MediaAccess::State::Granted;
    MediaAccess::ask(MediaAccess::Device::Microphone, this, [self, locked, asks](bool granted) {
        GenericChatForm* const form = self.data();
        if (!form) {
            return;
        }
        if (!granted) {
            form->explainVoiceMicrophone();
            return;
        }
        if (asks && !locked) {
            return;
        }
        AirVoiceRecorder& voice = AirVoiceRecorder::instance();
        // A note of another window (a chat of its own) gives way to this one, and a note that plays
        // stops: the microphone would hear it, as in a call. KHANDAQ (MED-19, as iOS's
        // PlayNext.recordingStarts): so does a circle that plays with sound, paused where it
        // stands.
        voice.cancel();
        AirVoicePlayer::instance().stop();
        AirCirclePlayer::instance().pauseSound();
        if (!voice.start(form)) {
            AirToast::post(form, AirStrings::text(AirStrings::Text::VoiceNoMicrophone));
            return;
        }
        AirToast::dismiss(form);
        form->recordingHeld = !locked;
        form->composer->setRecordingStage(locked ? AirComposer::RecordingStage::Locked
                                                 : AirComposer::RecordingStage::Held);
    });
}

void GenericChatForm::sendVoiceNote(bool atLimit)
{
    AirVoiceRecorder& recorder = AirVoiceRecorder::instance();
    if (!recorder.isRecordingFor(this) || !canSendRecordingNow()) {
        // It cannot go now: it waits with Send, as a message does. KHANDAQ (MED-19, 14.12.2026):
        // a group where nobody would get it yet takes it into its queue (canSendRecordingNow).
        return;
    }
    const QString refusal = voiceRefusal();
    if (!refusal.isEmpty()) {
        // The person went offline while the note was recorded: it waits for them or the cross.
        AirToast::post(this, refusal);
        return;
    }
    if (recorder.elapsedMs() < AirVoiceRecorder::shortestMs) {
        recorder.cancel();
        AirToast::post(this, AirStrings::text(AirStrings::Text::VoiceTooShort));
        return;
    }
    // KHANDAQ (task 18, D9): in the second space, its own folder.
    const QString folder = Air::voiceNoteFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
    if (!QDir().mkpath(folder)) {
        recorder.cancel();
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                          AirStrings::text(AirStrings::Text::VoiceNotSaved));
        return;
    }
    const QString path = QDir(folder).filePath(AirVoiceEncoder::newNoteName());
    AirVoiceDecoder::Pcm pcm = recorder.finish();
    // Minutes of sound take a moment to write: off the main thread, the field free meanwhile.
    const auto samples = std::make_shared<std::vector<int16_t>>();
    samples->swap(pcm.samples);
    const int sampleRate = pcm.sampleRate;
    auto* const writing = new QFutureWatcher<bool>(this);
    connect(writing, &QFutureWatcher<bool>::finished, this, [this, writing, path, atLimit] {
        const bool written = writing->result();
        writing->deleteLater();
        if (!written) {
            AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                              AirStrings::text(AirStrings::Text::VoiceNotSaved));
            return;
        }
        sendPreparedFiles(QStringList{path});
        if (atLimit) {
            AirToast::post(this, AirStrings::text(AirStrings::Text::VoiceLimitSent));
        }
    });
    writing->setFuture(QtConcurrent::run([samples, sampleRate, path]() {
        return AirVoiceEncoder::encode(*samples, sampleRate, path);
    }));
}

void GenericChatForm::cancelVoiceNote()
{
    AirVoiceRecorder& recorder = AirVoiceRecorder::instance();
    if (recorder.isRecordingFor(this)) {
        recorder.cancel();
    } else {
        composer->setRecording(false);
    }
}

void GenericChatForm::explainVoiceMicrophone()
{
    AirDialog::confirm(this, AirStrings::text(AirStrings::Text::CallMicTitle),
                       AirStrings::text(AirStrings::Text::VoiceMicMessage),
                       AirStrings::text(AirStrings::Text::CallOpenSettings), AirDialog::Verb::Ink,
                       [] { MediaAccess::openSettings(MediaAccess::Device::Microphone); });
}

void GenericChatForm::takePastedImages()
{
    connect(msgEdit, &ChatTextEdit::pasteImage, this, &GenericChatForm::previewImage);
    // Enter and Send send it before the words (sendComposed); Esc puts it away after the quote,
    // where the field's keys are read (GenericChatForm::GenericChatForm).
}

void GenericChatForm::sendComposed()
{
    // One call for both: the picture went when Send was pressed and the words when it was
    // clicked, and the words could not know which file they followed. An edit keeps the picture
    // waiting behind it (sendImageFromPreview) and saves the field alone.
    captionFile.clear();
    captionPath.clear();
    // KHANDAQ (sounds, 29.11.2026): and one send, which says so once (personSent).
    sending = true;
    sendSaid = false;
    sendImageFromPreview();
    onSendTriggered();
    sending = false;
    captionFile.clear();
    captionPath.clear();
}

void GenericChatForm::countFilesOffer(QWidget* dialog)
{
    ++filesOffered;
    toSendShownChanged();
    connect(dialog, &QObject::destroyed, &toSendWatch, [this] {
        --filesOffered;
        toSendShownChanged();
    });
}

void GenericChatForm::previewImage(const QPixmap& pixmap)
{
    // A picture pasted puts away a file of the camera that waited: it is the app's own, removed.
    if (!imagePreviewFile.isEmpty()) {
        QFile::remove(imagePreviewFile);
        imagePreviewFile.clear();
    }
    imagePreviewSource = pixmap;
    imagePreview->setIconFromPixmap(pixmap);
    // KHANDAQ (28.11.2026, review): one pasted while an edit is open waits behind it, as one
    // pasted before it (startEdit).
    if (editing) {
        pictureBehindEdit = true;
        return;
    }
    imagePreview->show();
}

void GenericChatForm::openCamera()
{
    // KHANDAQ (task 18, D9): written in the second space's own folder there, as a screenshot is.
    AirCameraShot::setMediaRoot(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
    const QPointer<GenericChatForm> self(this);
    AirCameraShot::open(this, [self](const AirCameraShot::Shot& shot) {
        if (GenericChatForm* const form = self.data()) {
            form->previewShot(shot.path, shot.picture);
        }
    });
}

void GenericChatForm::previewShot(const QString& path, const QImage& picture)
{
    // One waits at a time: what waited is put away (previewImage).
    previewImage(QPixmap::fromImage(picture.scaled(QSize(200, 200), Qt::KeepAspectRatio, Qt::SmoothTransformation)));
    imagePreviewFile = path;
}

void GenericChatForm::cancelImagePreview()
{
    // A file of the camera put away is removed: nothing else has it.
    if (!imagePreviewFile.isEmpty()) {
        QFile::remove(imagePreviewFile);
        imagePreviewFile.clear();
    }
    imagePreviewSource = QPixmap();
    pictureBehindEdit = false;
    imagePreview->hide();
}

void GenericChatForm::sendImageFromPreview()
{
    // KHANDAQ (28.11.2026, review): Save of an edit saves the edit alone; the picture waits.
    if (editing || !imagePreview->isVisible()) {
        return;
    }

    // KHANDAQ (parity MED-07): a file of the camera goes as it was written, a JPEG or an MP4 of the app's own.
    if (!imagePreviewFile.isEmpty()) {
        const QString shot = imagePreviewFile;
        imagePreviewFile.clear();
        cancelImagePreview();
        captionPath = shot;
        sendPreparedFiles({shot});
        return;
    }

    // KHANDAQ (task 18, D9): in the second space, its own folder.
    const QString mediaRoot = Spaces::mediaRoot(settings.getPaths().getAppDataDirPath());

    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md sections 4 and 7): a pasted picture or a picture of the screen is
    // media: what Qt writes of its text goes, and it is named photo_ and eight random hex digits, not by the time.
    QByteArray png;
    QBuffer buffer(&png);
    const QString filepath = buffer.open(QIODevice::WriteOnly) && imagePreviewSource.save(&buffer, "PNG")
                                 ? Air::MediaClean::writeCleaned(mediaRoot + QStringLiteral("images"), png)
                                 : QString();
    if (filepath.isEmpty()) {
        // The operation as the title, over the window (E21).
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                          AirStrings::text(AirStrings::Text::ScreenshotNotSaved));
        return;
    }
    cancelImagePreview();
    // KHANDAQ (MED-07): the words of this Send are its caption, after its entry.
    captionPath = filepath;
    // KHANDAQ (0.2.60): the same way as a chosen file, with its checks and their words (the picture
    // went past them before, straight to the core).
    sendPreparedFiles({filepath});
}

void GenericChatForm::offerSharedFiles(const QStringList& paths)
{
    offerFiles(paths);
}

void GenericChatForm::offerFiles(const QStringList& paths)
{
    if (paths.isEmpty()) {
        return;
    }
    // KHANDAQ (30.11.2026): two or more photos and videos may go as one album.
    if (OutgoingAlbum::takes(paths)) {
        offerAlbum(paths);
        return;
    }
    const QPointer<GenericChatForm> self(this);
    // KHANDAQ (parity MED-02, 10.12.2026): a photo listed may be cropped and turned first; Send takes the files as
    // the list holds them then, an edited photo as its edit.
    auto* const edits = new AirPhotoEdits(photoEditsFolder());
    auto* const list = new OutgoingFileList(paths, nullptr, edits);
    edits->setParent(list);
    const QPointer<OutgoingFileList> listed(list);
    const QPointer<AirPhotoEdits> edited(edits);
    AirDialog* const dialog = AirDialog::confirm(
        this, AirStrings::text(AirStrings::Text::FilesSendTitle, paths.size()), QString(),
        AirStrings::text(AirStrings::Text::ComposeSend), AirDialog::Verb::Ink,
        [self, listed, edited, paths] {
            // The chat may have gone while the question was open: then nothing goes. Read once
            // into a plain pointer: GCC's -Wnull-dereference, an error in the Windows build,
            // cannot tell that a QPointer checked a line above is still set when read again.
            GenericChatForm* const form = self.data();
            OutgoingFileList* const what = listed.data();
            AirPhotoEdits* const photos = edited.data();
            if (form) {
                const QStringList going = what ? what->paths() : paths;
                // An edit is read for its clean copy after the dialog has gone (sendAsMedia): it stays.
                if (photos) {
                    photos->keep(going);
                }
                form->sendAsMedia(going);
            }
        });
    if (!dialog) {
        delete list;
        return;
    }
    countFilesOffer(dialog);
    dialog->setContent(list);
    dialog->setAccessibleDescription(list->spokenText());
    for (QWidget* const control : list->editControls()) {
        dialog->addFocusable(control);
    }
    connect(list, &OutgoingFileList::changed, dialog, [dialog, list] {
        dialog->setAccessibleDescription(list->spokenText());
        dialog->contentChanged();
    });
    // KHANDAQ (beta feedback 2026-11-22): more files join the list. Send checks each of them as it
    // checks any file chosen, and says why for each one it refuses.
    dialog->addChoice(AirStrings::text(AirStrings::Text::FilesAddMore), [self, listed, edited, paths] {
        GenericChatForm* const form = self.data();
        OutgoingFileList* const what = listed.data();
        AirPhotoEdits* const photos = edited.data();
        if (form) {
            const QStringList now = what ? what->paths() : paths;
            // An edited photo stays listed as its edit.
            if (photos) {
                photos->keep(now);
            }
            // The system dialog runs a loop of its own: it opens once this one has gone.
            QTimer::singleShot(0, form, [form, now] { form->addMoreFiles(now); });
        }
    });
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 11, D1): Send sends a photo or a video as one, clean; this sends
    // every file as it is, with what its camera wrote in it.
    if (std::any_of(paths.begin(), paths.end(), [](const QString& path) {
            return Air::MediaClean::isMediaName(QFileInfo(path).fileName());
        })) {
        dialog->addChoice(sendAsFilesWords(paths.size()), [self, listed, edited, paths] {
            GenericChatForm* const form = self.data();
            OutgoingFileList* const what = listed.data();
            AirPhotoEdits* const photos = edited.data();
            if (form) {
                // KHANDAQ (parity MED-02): an edited photo goes as its edit, which holds nothing of the photo's
                // metadata but its colour profile.
                const QStringList going = what ? what->paths() : paths;
                if (photos) {
                    photos->keep(going);
                }
                form->sendPreparedFiles(going);
            }
        });
    }
}

void GenericChatForm::offerAlbum(const QStringList& paths)
{
    const QPointer<GenericChatForm> self(this);
    // KHANDAQ (parity MED-02, 10.12.2026): a photo of the album may be cropped and turned first.
    auto* const edits = new AirPhotoEdits(photoEditsFolder());
    auto* const album = new OutgoingAlbum(paths, nullptr, edits);
    edits->setParent(album);
    const QPointer<OutgoingAlbum> chosen(album);
    const QPointer<AirPhotoEdits> edited(edits);
    AirDialog* const dialog = AirDialog::confirm(
        this, AirStrings::text(AirStrings::Text::FilesSendTitle, paths.size()), QString(),
        AirStrings::text(AirStrings::Text::ComposeSend), AirDialog::Verb::Ink, [self, chosen, edited] {
            // Read once into plain pointers, as offerFiles does (-Wnull-dereference).
            GenericChatForm* const form = self.data();
            OutgoingAlbum* const what = chosen.data();
            AirPhotoEdits* const photos = edited.data();
            if (form && what && what->sendable()) {
                // An edit is read for its clean copy after the dialog has gone (sendAlbumAsMedia): it stays.
                if (photos) {
                    photos->keep(what->paths());
                }
                form->sendAlbumAsMedia(what->paths(), what->caption(), what->asAlbum());
            }
        });
    if (!dialog) {
        delete album;
        return;
    }
    countFilesOffer(dialog);
    dialog->setContent(album);
    dialog->setAccessibleDescription(album->spokenText());
    for (QWidget* const control : album->editControls()) {
        dialog->addFocusable(control);
    }
    connect(album, &OutgoingAlbum::changed, dialog, [dialog, album] {
        dialog->setVerbEnabled(album->sendable());
        dialog->setTitle(AirStrings::text(AirStrings::Text::FilesSendTitle,
                                          static_cast<int>(album->paths().size())));
        dialog->setAccessibleDescription(album->spokenText());
        dialog->contentChanged();
    });
    // Removing the last one closes the dialog with nothing sent.
    connect(album, &OutgoingAlbum::emptied, dialog, &AirDialog::cancel, Qt::QueuedConnection);
    dialog->addChoice(AirStrings::text(AirStrings::Text::FilesAddMore), [self, chosen, edited] {
        GenericChatForm* const form = self.data();
        OutgoingAlbum* const what = chosen.data();
        AirPhotoEdits* const photos = edited.data();
        if (form && what) {
            const QStringList listed = what->paths();
            // An edited photo stays listed as its edit.
            if (photos) {
                photos->keep(listed);
            }
            QTimer::singleShot(0, form, [form, listed] { form->addMoreFiles(listed); });
        }
    });
    // KHANDAQ (MED-25, D1): every one as it is, with what its camera wrote in it; off while Send is.
    QWidget* const asFiles = dialog->addChoice(
        sendAsFilesWords(paths.size()), [self, chosen, edited] {
            GenericChatForm* const form = self.data();
            OutgoingAlbum* const what = chosen.data();
            AirPhotoEdits* const photos = edited.data();
            if (form && what && what->sendable()) {
                // KHANDAQ (parity MED-02): an edited photo goes as its edit.
                if (photos) {
                    photos->keep(what->paths());
                }
                form->sendPreparedAlbum(what->paths(), what->caption(), what->asAlbum());
            }
        });
    connect(album, &OutgoingAlbum::changed, asFiles, [asFiles, album] { asFiles->setEnabled(album->sendable()); });
}

void GenericChatForm::sendAsMedia(const QStringList& paths)
{
    const QPointer<GenericChatForm> self(this);
    prepareMedia(this, sentMediaFolder(), paths, [self](const QStringList& going, const QStringList& refused) {
        GenericChatForm* const form = self.data();
        if (!form) {
            return;
        }
        if (!going.isEmpty()) {
            form->sendPreparedFiles(going);
        }
        offerAsFiles(form, refused, [self, refused] {
            if (GenericChatForm* const again = self.data()) {
                again->sendPreparedFiles(refused);
            }
        });
    });
}

void GenericChatForm::sendAlbumAsMedia(const QStringList& paths, const QString& caption, bool asAlbum)
{
    const QPointer<GenericChatForm> self(this);
    prepareMedia(this, sentMediaFolder(), paths,
                 [self, caption, asAlbum](const QStringList& going, const QStringList& refused) {
                     GenericChatForm* const form = self.data();
                     if (!form) {
                         return;
                     }
                     if (!going.isEmpty()) {
                         form->sendPreparedAlbum(going, caption, asAlbum);
                     }
                     // When nothing went, the caption waits with the files for the answer.
                     const QString words = going.isEmpty() ? caption : QString();
                     offerAsFiles(form, refused, [self, refused, words, asAlbum] {
                         if (GenericChatForm* const again = self.data()) {
                             again->sendPreparedAlbum(refused, words, asAlbum);
                         }
                     });
                 });
}

QString GenericChatForm::sentMediaFolder() const
{
    // KHANDAQ (task 18, D9): in the second space, its own folder.
    return Air::MediaClean::sentFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
}

void GenericChatForm::offerAsFiles(QWidget* anchor, const QStringList& refused, std::function<void()> asFiles)
{
    if (refused.isEmpty()) {
        return;
    }
    QStringList lines;
    for (const QString& path : refused) {
        lines.append(AirStrings::text(AirStrings::Text::MediaNotCleaned)
                         .arg(Names::isolate(QFileInfo(path).fileName())));
    }
    AirDialog::confirm(anchor, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                       lines.join(QLatin1Char('\n')),
                       sendAsFilesWords(refused.size()),
                       AirDialog::Verb::Ink, std::move(asFiles));
}

QString GenericChatForm::photoEditsFolder() const
{
    // KHANDAQ (task 18, D9): in the second space, its own folder; beside the pictures pasted (sendImageFromPreview).
    return Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()) + QStringLiteral("images");
}

void GenericChatForm::addMoreFiles(const QStringList& listed)
{
    const QString folder =
        listed.isEmpty() ? QDir::homePath() : QFileInfo(listed.last()).absolutePath();
    const QStringList chosen =
        QFileDialog::getOpenFileNames(window(), tr("Send files"), folder, QString(), nullptr);
    onPasteFiles(Air::withMoreFiles(listed, chosen));
}

void GenericChatForm::putAddressesInField(const QStringList& addresses)
{
    if (addresses.isEmpty()) {
        return;
    }
    QString text = addresses.join(QLatin1Char(' '));
    // Apart from a word right before the cursor.
    const QChar before = msgEdit->document()->characterAt(msgEdit->textCursor().position() - 1);
    if (!before.isNull() && !before.isSpace()) {
        text.prepend(QLatin1Char(' '));
    }
    msgEdit->insertPlainText(text);
    msgEdit->setFocus(Qt::OtherFocusReason);
}

QString GenericChatForm::outgoingText() const
{
    // KHANDAQ (28.11.2026): an edit saves the markup of its text before the words of the field.
    if (editing) {
        const QString words = msgEdit->toPlainText();
        QString raw = words;
        std::ignore = checkEdit(editedIdx, words, &raw);
        return raw;
    }
    QString msg = msgEdit->toPlainText();
    const bool isAction = msg.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive);
    if (isAction) {
        msg.remove(0, ChatForm::ACTION_PREFIX.length());
    }
    return withQuote(*quotePreview, msg, isAction, isAction ? QString() : mentionBlockFor(msg));
}

QString GenericChatForm::draftText() const
{
    // Eight times the words a row shows: room for the runs of white space they shrink from.
    constexpr int startChars = Air::draftWordsLimit * 8;
    const QString start = msgEdit->textStart(startChars);
    if (start.size() < startChars) {
        return start;
    }
    // Words that reach as far as the row shows stay as they are whatever follows them, unless
    // they end in the first half of a pair of code units, which the rest of the field decides on.
    const QString words = Air::draftWords(start);
    if (words.size() >= Air::draftWordsLimit && !words.back().isHighSurrogate()) {
        return start;
    }
    return msgEdit->toPlainText();
}

QString GenericChatForm::mentionBlockFor(const QString& words) const
{
    std::ignore = words;
    return QString();
}

bool GenericChatForm::repliesElsewhere(ChatLogIdx idx) const
{
    std::ignore = idx;
    return false;
}

void GenericChatForm::replyElsewhere(ChatLogIdx idx)
{
    std::ignore = idx;
}

GenericChatForm::ReplyAuthor GenericChatForm::replyAuthorOf(const ChatLogItem& item) const
{
    ReplyAuthor author;
    author.key = item.getSender();
    author.self = item.getSender() == core.getSelfPublicKey();
    // KHANDAQ (names, 30.11.2026): never the fallback label, which is only shown (NAMES.md §5.2).
    author.name = author.self ? core.getUsername()
                              : Names::keptCleanName(item.getDisplayName(),
                                                     author.key.isEmpty() ? QString()
                                                                          : author.key.toString());
    return author;
}

Air::ForwardWhere GenericChatForm::forwardsFrom() const
{
    return Air::ForwardWhere::Person;
}

QString GenericChatForm::forwardGroupTitle() const
{
    return QString();
}

bool GenericChatForm::canReplyTo(ChatLogIdx idx) const
{
    // KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.4): a note of Saved Messages is answered too.
    if (composer->isReadOnly() || idx < chatLog.getFirstIdx()
        || idx >= chatLog.getNextIdx() || repliesElsewhere(idx)) {
        return false;
    }
    const ChatLogItem& item = chatLog.at(idx);
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return !Air::replyQuote(AirStrings::quotedWords(item.getContentAsMessage().message.content))
                    .isEmpty();
    case ChatLogItem::ContentType::fileTransfer:
        return !Air::replyQuote(AirStrings::quotedFileWords(item.getContentAsFile().file.fileName))
                    .isEmpty();
    case ChatLogItem::ContentType::systemMessage:
        // A line nobody wrote, a call among them, has nothing to answer.
        return false;
    }
    return false;
}

bool GenericChatForm::startReply(ChatLogIdx idx, const QString& words, const QString& wireWords)
{
    if (!canReplyTo(idx)) {
        return false;
    }
    const ChatLogItem& item = chatLog.at(idx);
    QString shown;
    QString carried;
    if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        // KHANDAQ (01.12.2026, inbox #109): a photo or a video with a caption by the caption, as
        // an album is. KHANDAQ (inbox #84): any other file as Android quotes it, a voice note as
        // "Voice message" and not by the name of its file; a file of no kind by its name.
        shown = chatWidget->captionWords(idx);
        carried = shown;
        if (Air::replyQuote(shown).isEmpty()) {
            const ToxFile& file = item.getContentAsFile().file;
            // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a video message as "Video
            // message", on the wire in the words of decision 5 as the other labels go.
            if (Air::fileKindOf(file.fileName, static_cast<qint64>(file.progress.getFileSize()),
                                file.resumeFileId)
                == Air::FileKind::Circle) {
                shown = AirStrings::text(AirStrings::Text::VideoMessage);
                carried = AirStrings::wireText(AirStrings::Text::VideoMessage);
            } else {
                shown = AirStrings::quotedFileWords(file.fileName);
                // KHANDAQ (task 25, batch 0, decision 5): the label goes in words every client reads.
                carried = AirStrings::wireQuotedFileWords(file.fileName);
            }
        }
    } else {
        // KHANDAQ (28.11.2026): a place is quoted by the words it came as, as the phones quote it;
        // the quote shows it by its name (AirStrings::shownWords). The id stays what it was.
        shown = AirStrings::quotedWords(item.getContentAsMessage().message.content);
        carried = shown;
    }

    ReplyAuthor author = replyAuthorOf(item);
    // KHANDAQ (K-01, 29.11.2026, inbox #72): a reply to an entry under "Author not confirmed"
    // names nobody, on the wire and over the field, as on the phones. KHANDAQ (02.12.2026, inbox
    // #115): neither by a key, and a word of ours in place of a name is none.
    if (item.isAuthorUnconfirmed()) {
        author = ReplyAuthor();
    }
    author.name = Air::carriedName(author.name);
    Air::ReplyMeta meta;
    meta.authorKey = author.key.isEmpty() ? QString() : author.key.toString();
    // KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment its bubble shows, when a
    // text of a person says it was sent, which the device of its author finds it by. KHANDAQ
    // (GRP-24): and when a file of a member says it was sent.
    meta.timeMs = (item.getContentType() == ChatLogItem::ContentType::message
                       ? shownTime(item.getContentAsMessage().message)
                   : item.getContentType() == ChatLogItem::ContentType::fileTransfer
                       ? shownTime(item.getContentAsFile())
                       : item.getTimestamp())
                      .toMSecsSinceEpoch();
    meta.authorName = author.name;
    const bool ownWords = words.trimmed().isEmpty();
    meta.words = ownWords ? carried : wireWords.isEmpty() ? words : wireWords;
    // The same entry gives the same id every time; the phones compare it with ids of their own only.
    // KHANDAQ (28.11.2026): the tap on the quote finds the entry by it here (ChatWidget).
    meta.localId = ChatWidget::replyLocalId(item);
    if (Air::replyQuote(meta.words).isEmpty()) {
        return false;
    }
    // The bar names the author as this device does, when the head names them.
    const QString name = author.name.isEmpty() || item.getDisplayName().trimmed().isEmpty()
                             ? author.name
                             : item.getDisplayName();
    quotePreview->setReply(meta, name, author.self, ownWords ? shown : words);
    return true;
}

void GenericChatForm::replyToMenuEntry()
{
    // KHANDAQ (26.11.2026): an entry that may not be quoted here is answered where it can be.
    if (repliesElsewhere(menuEntry)) {
        replyElsewhere(menuEntry);
        return;
    }
    if (startReply(menuEntry)) {
        msgEdit->setFocus();
    }
}

bool GenericChatForm::canReactTo(ChatLogIdx idx) const
{
    std::ignore = idx;
    return false;
}

void GenericChatForm::reactTo(ChatLogIdx idx, const QString& emoji)
{
    std::ignore = idx;
    std::ignore = emoji;
}

bool GenericChatForm::reactionAnchorOf(ChatLogIdx idx, Air::MessageEffect::Anchor* anchor,
                                       QByteArray* id) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx() || !chatLog.isShown(idx)) {
        return false;
    }
    const ChatLogItem& item = chatLog.at(idx);
    Air::MessageEffect::Anchor found = Air::MessageEffect::Anchor::Text;
    QByteArray foundId;
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        foundId = item.getContentAsMessage().message.wireId;
    } else if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        found = Air::MessageEffect::Anchor::File;
        foundId = item.getContentAsFile().file.resumeFileId;
    } else {
        return false;
    }
    // A group's text still on its way has the id 0, and the receivers drop a reaction to it.
    if (foundId.isEmpty() || foundId.count('\0') == foundId.size()) {
        return false;
    }
    *anchor = found;
    *id = foundId;
    return true;
}

bool GenericChatForm::canSendNow() const
{
    return true;
}

bool GenericChatForm::canSendRecordingNow() const
{
    return canSendNow();
}

void GenericChatForm::toSendShownChanged()
{
}

bool GenericChatForm::showsRecordingToSend() const
{
    return circleInPreview || AirVoiceRecorder::instance().isRecordingFor(this);
}

bool GenericChatForm::showsFilesToSend() const
{
    return filesOffered > 0;
}

bool GenericChatForm::canEdit(ChatLogIdx idx) const
{
    std::ignore = idx;
    return false;
}

Air::EditWay GenericChatForm::editWayOf(ChatLogIdx idx) const
{
    return canEdit(idx) ? Air::EditWay::Packet : Air::EditWay::None;
}

bool GenericChatForm::changeInPlace(ChatLogIdx idx, const QString& raw)
{
    std::ignore = idx;
    std::ignore = raw;
    return false;
}

Air::EditFacts GenericChatForm::editFactsOf(ChatLogIdx idx) const
{
    Air::EditFacts facts;
    const ChatLogItem& item = chatLog.at(idx);
    facts.ours = item.getSender() == core.getSelfPublicKey();
    const QString& raw = item.getContentAsMessage().message.content;
    Air::Location place;
    facts.kind = Air::messageLocation(raw, place) ? Air::EditFacts::Kind::Location
                                                  : Air::EditFacts::Kind::Text;
    const QString words = raw.mid(Air::editableWordsStart(raw));
    facts.wordsApart = !words.trimmed().isEmpty();
    // KHANDAQ (inbox #154): the words a forward carries under its line, as the log reads them.
    facts.forwarded = !Air::forwardHeaders(words).said.isEmpty();
    facts.groupPrivate = !chatLog.privateEntry(idx).isNull();
    facts.ageMs = QDateTime::currentMSecsSinceEpoch() - item.getTimestamp().toMSecsSinceEpoch();
    return facts;
}

QString GenericChatForm::editableWords(ChatLogIdx idx) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx() || !chatLog.isShown(idx)
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return QString();
    }
    const QString raw = chatLog.at(idx).getContentAsMessage().message.content;
    return raw.mid(Air::editableWordsStart(raw));
}

bool GenericChatForm::saveEdit(ChatLogIdx idx, const QString& words)
{
    QString raw;
    switch (checkEdit(idx, words, &raw)) {
    case Air::EditOutcome::Blank:
        return false;
    case Air::EditOutcome::Same:
        return true;
    case Air::EditOutcome::TooLong:
        AirToast::post(this, AirStrings::text(AirStrings::Text::EditTooLong));
        return false;
    case Air::EditOutcome::Save:
        break;
    }
    // KHANDAQ (parity MSG-03, X-9 3.2): the rule is asked again and its way now is taken: the
    // packet for a text that reached them meanwhile, the change in place for one that waits.
    switch (editWayOf(idx)) {
    case Air::EditWay::Packet:
    case Air::EditWay::Local:
        sendEdit(idx, raw);
        return true;
    case Air::EditWay::InPlace:
        if (changeInPlace(idx, raw)) {
            return true;
        }
        break;
    case Air::EditWay::None:
        break;
    }
    // KHANDAQ (28.11.2026, review): the entry may have stopped being ours to edit while the field
    // held it: its 48 hours passed, it left and waits for its receipt, or it was deleted. Nothing
    // goes and the edit ends; the field keeps the words, to send as a new message.
    AirToast::post(this, AirStrings::text(AirStrings::Text::EditFailed));
    endEditKeeping(words);
    return false;
}

void GenericChatForm::endEditKeeping(const QString& words)
{
    endEdit();
    const QString draft = msgEdit->toPlainText();
    msgEdit->setPlainText(draft.isEmpty() ? words : draft + QLatin1Char('\n') + words);
    msgEdit->moveCursor(QTextCursor::End);
}

void GenericChatForm::autoDeleteGone(ChatLogIdx idx)
{
    if (editing && editedIdx == idx) {
        endEditKeeping(msgEdit->toPlainText());
    }
    // A reply that waited behind that edit came back with it: it goes too when it answers the entry.
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx() || !quotePreview->hasQuote()
        || !quotePreview->isReply()) {
        return;
    }
    if (quotePreview->reply().localId == ChatWidget::replyLocalId(chatLog.at(idx))) {
        quotePreview->clearQuote();
    }
}

void GenericChatForm::sendEdit(ChatLogIdx idx, const QString& raw)
{
    std::ignore = idx;
    std::ignore = raw;
}

Air::EditWay GenericChatForm::editWayOfText(ChatLogIdx idx, Air::EditFacts::Chat chat,
                                            Air::EditFacts::State state, int idBytes) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx() || !chatLog.isShown(idx)) {
        return Air::EditWay::None;
    }
    const ChatLogItem& item = chatLog.at(idx);
    if (item.getContentType() != ChatLogItem::ContentType::message
        || item.getSender() != core.getSelfPublicKey()) {
        return Air::EditWay::None;
    }
    Air::EditFacts facts = editFactsOf(idx);
    facts.chat = chat;
    facts.state = state;
    const Air::EditWay way = Air::editWay(facts);
    // The packet names the text by the id the others know it by: a group's text on its way has
    // the id 0.
    const QByteArray& id = item.getContentAsMessage().message.wireId;
    if (way == Air::EditWay::Packet && (id.size() != idBytes || id.count('\0') == id.size())) {
        return Air::EditWay::None;
    }
    return way;
}

Air::EditOutcome GenericChatForm::checkEdit(ChatLogIdx idx, const QString& words,
                                            QString* raw) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return Air::EditOutcome::Same;
    }
    const QString& before = chatLog.at(idx).getContentAsMessage().message.content;
    const Air::EditOutcome outcome = Air::editedText(before, words, Air::editTextLimitBytes, raw);
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): the field drops the emoji the rules remove
    // (ChatTextEdit::keepTypedEmoji), so words left as they were are the old ones without them, as
    // on iOS and Android: an edit that only lost them is no edit.
    if (outcome != Air::EditOutcome::Blank
        && words == EmojiRules::typed(before.mid(Air::editableWordsStart(before)))) {
        return Air::EditOutcome::Same;
    }
    return outcome;
}

void GenericChatForm::startEdit(ChatLogIdx idx)
{
    const QString words = editableWords(idx);
    if (words.isEmpty()) {
        return;
    }
    if (!editing) {
        fieldBeforeEdit = msgEdit->toPlainText();
        replyBeforeEdit = quotePreview->hasQuote() && quotePreview->isReply();
        quoteBeforeEdit = quotePreview->hasQuote() && !replyBeforeEdit ? quotePreview->quoteText()
                                                                       : QString();
        if (replyBeforeEdit) {
            replyMetaBeforeEdit = quotePreview->reply();
            replyShownBeforeEdit = quotePreview->quoteText();
            replyNameBeforeEdit = quotePreview->replyAuthorName();
            replySelfBeforeEdit = quotePreview->repliesToSelf();
        }
        // KHANDAQ (28.11.2026, review): a pasted picture waits behind the edit, out of sight:
        // Enter, Save and Esc are the edit's, and the picture is back once it ends.
        pictureBehindEdit = !imagePreview->isHidden();
        imagePreview->hide();
    }
    editing = true;
    editedIdx = idx;
    editingCaption = false;
    // The bar shows the words as they were, without the quote or the mentions before them.
    const QString raw = chatLog.at(idx).getContentAsMessage().message.content;
    quotePreview->setEdit(raw.mid(Air::editableWordsStart(raw)));
    composer->setSaving(true);
    msgEdit->setPlainText(words);
    msgEdit->moveCursor(QTextCursor::End);
    msgEdit->setFocus(Qt::OtherFocusReason);
}

void GenericChatForm::startCaptionEdit(ChatLogIdx captionIdx)
{
    startEdit(captionIdx);
    editingCaption = editing && editedIdx == captionIdx;
}

void GenericChatForm::endEdit()
{
    if (!editing) {
        return;
    }
    editing = false;
    editingCaption = false;
    composer->setSaving(false);
    if (quotePreview->isEdit()) {
        quotePreview->clearQuote();
    }
    // The quote or the reply that waited before the edit comes back, unless a new one has taken
    // the bar.
    if (!quotePreview->hasQuote()) {
        if (replyBeforeEdit) {
            quotePreview->setReply(replyMetaBeforeEdit, replyNameBeforeEdit, replySelfBeforeEdit,
                                   replyShownBeforeEdit);
        } else if (!quoteBeforeEdit.isEmpty()) {
            quotePreview->setQuoteText(quoteBeforeEdit);
        }
    }
    quoteBeforeEdit.clear();
    replyBeforeEdit = false;
    replyMetaBeforeEdit = Air::ReplyMeta{};
    replyShownBeforeEdit.clear();
    replyNameBeforeEdit.clear();
    replySelfBeforeEdit = false;
    msgEdit->setPlainText(fieldBeforeEdit);
    msgEdit->moveCursor(QTextCursor::End);
    fieldBeforeEdit.clear();
    if (pictureBehindEdit) {
        pictureBehindEdit = false;
        imagePreview->show();
    }
}

bool GenericChatForm::isEditing() const
{
    return editing;
}

ChatLogIdx GenericChatForm::editedEntry() const
{
    return editedIdx;
}

QString GenericChatForm::fileReplyHeader() const
{
    // KHANDAQ (inbox #122): a forward is no answer to what the person is replying to here: the
    // reply stays over the field for their own words.
    if (forwarding || !quotePreview->hasQuote() || !quotePreview->isReply()) {
        return QString();
    }
    return Air::replyHead(quotePreview->reply());
}

void GenericChatForm::fileReplySent()
{
    if (quotePreview->hasQuote() && quotePreview->isReply()) {
        quotePreview->clearQuote();
    }
}

void GenericChatForm::personSent()
{
    // KHANDAQ (inbox #122): a forward plays the sound once, for every chat it went to (Widget).
    if (forwarding) {
        forwardWent = true;
        return;
    }
    // KHANDAQ (sounds, 29.11.2026): the picture of a Send and its words, its caption, are one send
    // (docs/SOUNDS.md, rule 2).
    if (sending && sendSaid) {
        return;
    }
    sendSaid = true;
    emit sentByPerson();
}

void GenericChatForm::onSendTriggered()
{
    // KHANDAQ (parity MSG-03, X-9 3.1): a text that never left changes where it waits, whether or
    // not anything may go now.
    if (!canSendNow() && !(editing && editWayOf(editedIdx) == Air::EditWay::InPlace)) {
        return;
    }
    // KHANDAQ (28.11.2026): the words of the field change the entry being edited.
    if (editing) {
        // KHANDAQ (task 24): a caption saved empty goes, as Delete takes a text of ours, if it is
        // still ours to change.
        if (editingCaption && msgEdit->toPlainText().trimmed().isEmpty()) {
            const ChatLogIdx caption = editedIdx;
            // KHANDAQ (task 27): a caption of removed emoji alone came into the field empty (the
            // field drops them): saved so, it is unchanged, never deleted for everyone, as on iOS
            // and Android.
            if (EmojiRules::isBlank(EmojiRules::typed(editableWords(caption)))) {
                endEdit();
                return;
            }
            const bool allowed = editsFromMenu(caption);
            endEdit();
            if (!allowed) {
                AirToast::post(this, AirStrings::text(AirStrings::Text::EditFailed));
                return;
            }
            deleteEntries({caption}, true);
            return;
        }
        if (saveEdit(editedIdx, msgEdit->toPlainText())) {
            endEdit();
        }
        return;
    }

    auto msg = msgEdit->toPlainText();

    bool isAction = msg.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive);
    if (isAction) {
        msg.remove(0, ChatForm::ACTION_PREFIX.length());
    }

    // KHANDAQ (0.2.58): a reply needs words of its own; its header alone sends nothing. An action
    // goes without it and leaves the reply waiting (withQuote).
    const bool replying = quotePreview->hasQuote() && quotePreview->isReply();
    if (replying && msg.trimmed().isEmpty()) {
        return;
    }
    // KHANDAQ (28.11.2026): words sent with a picture that waits over the field are its caption:
    // the reply goes with the picture (sendImageFromPreview, fileReplyHeader), and the words go
    // plain, so that the quote is not drawn twice.
    const bool captioned = replying && imagePreview->isVisible();
    const bool keepsQuote = replying && (isAction || captioned);
    const QString mentions = isAction ? QString() : mentionBlockFor(msg);
    msg = captioned ? mentions + msg : withQuote(*quotePreview, msg, isAction, mentions);

    if (msg.trimmed().isEmpty()) {
        return;
    }

    msgEdit->setLastMessage(msgEdit->toPlainText());
    msgEdit->clear();
    if (!keepsQuote) {
        quotePreview->clearQuote();
    }

    // KHANDAQ (inbox #44, #47): the words of a Send whose picture goes later are its caption, and
    // wait for its offer.
    if (!captionFile.isEmpty()) {
        messageDispatcher.sendCaption(isAction, msg, captionFile);
    } else if (!captionPath.isEmpty()) {
        // KHANDAQ (MED-07): to a person and into Saved Messages, after the picture's entry.
        sendWordsAfterFile(isAction, msg, captionPath);
    } else {
        messageDispatcher.sendMessage(isAction, msg);
    }
    personSent();
}

void GenericChatForm::sendWordsAfterFile(bool isAction, const QString& words, const QString& path)
{
    std::ignore = path;
    messageDispatcher.sendMessage(isAction, words);
}


void GenericChatForm::onEmoteButtonClicked()
{
    QWidget* sender = qobject_cast<QWidget*>(QObject::sender());
    if (sender) {
        showEmoticons(sender->mapToGlobal(QPoint()));
    }
}

void GenericChatForm::showEmoticons(const QPoint& anchor)
{
    // don't show the smiley selection widget if there are no smileys available
    if (smileyPack.getEmoticons().empty())
        return;

    EmoticonsWidget widget(smileyPack, settings, style);
    connect(&widget, SIGNAL(insertEmoticon(QString)), this, SLOT(onEmoteInsertRequested(QString)));
    widget.installEventFilter(this);

    // Centred over the anchor, 10 px above it; QMenu keeps it on the screen.
    const QPoint pos =
        -QPoint(widget.sizeHint().width() / 2, widget.sizeHint().height()) - QPoint(0, 10);
    widget.exec(anchor + pos);
}

void GenericChatForm::onEmoteInsertRequested(QString str)
{
    // insert the emoticon
    QWidget* sender = qobject_cast<QWidget*>(QObject::sender());
    if (sender)
        msgEdit->insertPlainText(str);

    msgEdit->setFocus(); // refocus so that we can continue typing
}

void GenericChatForm::onCopyLogClicked()
{
    chatWidget->copySelectedText();
}

void GenericChatForm::focusInput()
{
    msgEdit->setFocus();
}

void GenericChatForm::onMessageTextChanged()
{
    // KHANDAQ (task 16, stage 4): the log in the new size, weight and spacing; the message editor
    // in the same type as the log.
    const QFont font = ChatMessage::bodyFont(settings);
    chatWidget->fontChanged(font);
    chatWidget->forceRelayout();
    msgEdit->setFont(font);
}

void GenericChatForm::setColorizedNames(bool enable)
{
    chatWidget->setColorizedNames(enable);
}

void GenericChatForm::addSystemInfoMessage(const QDateTime& datetime, SystemMessageType messageType,
                                           SystemMessage::Args messageArgs)
{
    SystemMessage systemMessage;
    systemMessage.messageType = messageType;
    systemMessage.timestamp = datetime;
    systemMessage.args = std::move(messageArgs);
    chatLog.addSystemMessage(systemMessage);
}

QDateTime GenericChatForm::getTime(const ChatLine::Ptr &chatLine) const
{
    if (chatLine) {
        Timestamp* const timestamp = qobject_cast<Timestamp*>(chatLine->getContent(2));

        if (timestamp) {
            return timestamp->getTime();
        } else {
            return QDateTime();
        }
    }

    return QDateTime();
}


void GenericChatForm::clearChatArea()
{
    clearChatArea(/* confirm = */ true, /* inform = */ true);
}

void GenericChatForm::clearChatArea(bool confirm, bool inform)
{
    if (confirm) {
        // Asked over the window, the consequence in one sentence and the verb on the button (E21).
        using AirStrings::Text;
        QPointer<GenericChatForm> form(this);
        AirDialog::confirm(this, AirStrings::text(Text::ClearScreenTitle),
                           AirStrings::text(Text::ClearScreenMessage),
                           AirStrings::text(Text::ClearScreenAction), AirDialog::Verb::Ink,
                           [form, inform] {
                               if (form) {
                                   form->clearChatArea(false, inform);
                               }
                           });
        return;
    }

    chatWidget->clear();

    if (inform)
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::cleared, {});
}

void GenericChatForm::onSelectAllClicked()
{
    chatWidget->selectAll();
}

void GenericChatForm::hideEvent(QHideEvent* event)
{
    hideFileMenu();
    // A note is recorded for the chat on the screen: another chat opened cancels it. A window
    // minimized (a hide of the system) does not. KHANDAQ (task 26): a circle neither, and one shown
    // before it goes is dropped.
    if (!event->spontaneous()) {
        if (AirVoiceRecorder::instance().isRecordingFor(this)) {
            AirVoiceRecorder::instance().cancel();
        }
        cancelRecording();
    }
    QWidget::hideEvent(event);
}

void GenericChatForm::resizeEvent(QResizeEvent* event)
{
    adjustFileMenuPosition();
    QWidget::resizeEvent(event);
    if (wallpaper) {
        wallpaper->setGeometry(rect());
    }
}

void GenericChatForm::openWallpaper(std::function<void()> back)
{
    if (!wallpaperChat || wallpaperChatKey.isEmpty()) {
        return;
    }
    if (!wallpaper) {
        wallpaper = new AirWallpaperPage(settings, this);
        wallpaper->setObjectName(QStringLiteral("chatWallpaper"));
        wallpaper->setMargins(QMargins(AirTokens::Space::s32, AirTokens::Space::s24,
                                       AirTokens::Space::s32, AirTokens::Space::s48));
        wallpaper->hide();
        connect(wallpaper, &AirWallpaperPage::backRequested, this, &GenericChatForm::closeWallpaper);
        wallpaperCovered.reset(new AirCoveredFocus());
    }
    wallpaperBack = std::move(back);
    wallpaper->setChat(wallpaperChatKey, wallpaperChat->getDisplayedName());
    wallpaper->setGeometry(rect());
    // Once while it is open: the conversation of a form not shown just now counts as covered still.
    if (wallpaper->isHidden()) {
        wallpaperCovered->cover(this, wallpaper);
    }
    wallpaper->show();
    wallpaper->raise();
}

void GenericChatForm::closeWallpaper()
{
    if (!wallpaper) {
        return;
    }
    // Hidden, the page puts back what it opened with: nothing is written.
    wallpaper->hide();
    wallpaperCovered->uncover();
    const std::function<void()> back = std::move(wallpaperBack);
    wallpaperBack = std::function<void()>();
    if (back) {
        back();
    } else {
        msgEdit->setFocus();
    }
}

AirWallpaperPage* GenericChatForm::wallpaperPage() const
{
    return wallpaper;
}

QString GenericChatForm::wallpaperKey() const
{
    return wallpaperChatKey;
}

bool GenericChatForm::eventFilter(QObject* object, QEvent* event)
{
    EmoticonsWidget* ev = qobject_cast<EmoticonsWidget*>(object);
    if (ev && event->type() == QEvent::KeyPress) {
        QKeyEvent* key = static_cast<QKeyEvent*>(event);
        msgEdit->sendKeyEvent(key);
        msgEdit->setFocus();
        return false;
    }

    if (object != fileButton && object != fileFlyout)
        return false;

    auto wObject = qobject_cast<QWidget*>(object);
    if (!wObject || !wObject->isEnabled())
        return false;

    switch (event->type()) {
    case QEvent::Enter:
        showFileMenu();
        break;

    case QEvent::Leave: {
        QPoint flyPos = fileFlyout->mapToGlobal(QPoint());
        QSize flySize = fileFlyout->size();

        QPoint filePos = fileButton->mapToGlobal(QPoint());
        QSize fileSize = fileButton->size();

        QRect region = QRect(flyPos, flySize).united(QRect(filePos, fileSize));

        if (!region.contains(QCursor::pos()))
            hideFileMenu();

        break;
    }

    case QEvent::MouseButtonPress:
        hideFileMenu();
        break;

    default:
        break;
    }

    return false;
}

void GenericChatForm::quoteSelectedText()
{
    const QString selectedText = chatWidget->getSelectedText();

    if (selectedText.isEmpty()) {
        return;
    }

    // KHANDAQ (0.2.58): words chosen in one message answer it, with those words as its quote; a
    // choice across several entries, or where a reply cannot go, stays a quote of the old kind.
    ChatLogIdx idx{0};
    const bool oneEntry = chatWidget->selectedEntry(idx);
    // KHANDAQ (26.11.2026): words of an entry that may not be quoted here (a private message of a
    // group) are answered where they can be, and a choice across one quotes nothing.
    if (oneEntry && repliesElsewhere(idx)) {
        replyElsewhere(idx);
        return;
    }
    // KHANDAQ (30.11.2026, inbox #72): the entries the transcript shows between the ends of the
    // choice: a row a member of a group relays stands at its time, not at its index.
    std::vector<ChatLogIdx> chosen;
    if (!oneEntry && chatWidget->selectedEntries(&chosen)) {
        for (const ChatLogIdx i : chosen) {
            if (repliesElsewhere(i)) {
                return;
            }
        }
    }
    if (!oneEntry || !startReply(idx, selectedText)) {
        quotePreview->setQuoteText(selectedText);
    }
    msgEdit->setFocus();
}

/**
 * @brief Callback of GenericChatForm::copyLinkAction
 */
void GenericChatForm::copyLink()
{
    QString linkText = copyLinkAction->data().toString();
    QApplication::clipboard()->setText(linkText);
}

void GenericChatForm::searchFormShow()
{
    if (searchForm->isHidden()) {
        // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 5): the desktop's own options are off
        // at the start of a search.
        searchForm->turnOptionsOff();
        searchForm->show();
        searchForm->setFocusEditor();
    }
}

void GenericChatForm::onLoadHistory()
{
    LoadHistoryDialog dlg(&chatLog);
    if (dlg.exec()) {
        chatWidget->jumpToDate(dlg.getFromDate().date());
    }
}

void GenericChatForm::onExportChat()
{
    QString path = QFileDialog::getSaveFileName(Q_NULLPTR, tr("Save chat log"));
    if (path.isEmpty()) {
        return;
    }

    QFile file(path);
    if (!file.open(QIODevice::WriteOnly | QIODevice::Text)) {
        return;
    }

    QString buffer;
    for (auto i = chatLog.getFirstIdx(); i < chatLog.getNextIdx(); ++i) {
        // A message cancelled here or deleted by its author is gone for the saved log too.
        if (chatLog.isCancelled(i)) {
            continue;
        }
        const auto& item = chatLog.at(i);
        if (item.getContentType() != ChatLogItem::ContentType::message) {
            continue;
        }

        QString timestamp = item.getTimestamp().time().toString("hh:mm:ss");
        QString datestamp = item.getTimestamp().date().toString("yyyy-MM-dd");
        // KHANDAQ (K-01, 29.11.2026, inbox #72): as the transcript names it.
        QString author = item.isAuthorUnconfirmed()
                             ? AirStrings::text(AirStrings::Text::AuthorUnconfirmed)
                             : item.getDisplayName();

        // The words the transcript shows: no markup of a reply, a place with its coordinates.
        buffer =
            buffer
            % QString{datestamp % '\t' % timestamp % '\t' % author % '\t'
                      % AirStrings::transcriptWords(item.getContentAsMessage().message.content)
                      % '\n'};
    }
    file.write(buffer.toUtf8());
    file.close();
}

void GenericChatForm::goToCurrentDate()
{
    chatWidget->jumpToIdx(chatLog.getNextIdx());
}

void GenericChatForm::updateShowDateInfo(const ChatLine::Ptr& prevLine, const ChatLine::Ptr& topLine)
{
    // If the dateInfo is visible we need to pretend the top line is the one
    // covered by the date to prevent oscillations
    const auto effectiveTopLine = (dateInfo->isVisible() && prevLine)
        ? prevLine : topLine;

    const auto date = getTime(effectiveTopLine);

    if (date.isValid() && date.date() != QDate::currentDate()) {
        dateInfo->setText(date.toString(settings.getDateFormat()));
        dateInfo->setVisible(true);
    } else {
        dateInfo->setVisible(false);
    }
}

void GenericChatForm::retranslateUi()
{
    msgEdit->setPlaceholderText(AirStrings::text(AirStrings::Text::ComposePlaceholder));
    // A screen reader names the field as the placeholder does, which goes once text is typed.
    msgEdit->setAccessibleName(AirStrings::text(AirStrings::Text::ComposePlaceholder));
    //: The paper clip's menu: opens the system dialog, where one file or several are chosen
    fileButton->setToolTip(tr("Send files"));
    screenshotButton->setToolTip(tr("Send a screenshot"));
    clearAction->setText(tr("Clear displayed messages"));
    replyAction->setText(AirStrings::text(AirStrings::Text::MessageReply));
    reactMenu->setTitle(AirStrings::text(AirStrings::Text::MessageReact));
    editEntryAction->setText(AirStrings::text(AirStrings::Text::NoteEdit));
    quoteAction->setText(tr("Quote selected text"));
    copyLinkAction->setText(tr("Copy link address"));
    searchAction->setText(tr("Search in text"));
    goToCurrentDateAction->setText(tr("Go to current date"));
    loadHistoryAction->setText(tr("Load chat history..."));
    exportChatAction->setText(tr("Export to file"));
}
