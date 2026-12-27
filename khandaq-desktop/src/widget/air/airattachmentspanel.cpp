/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "airattachmentspanel.h"

#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/ichatlog.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QBoxLayout>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QKeyEvent>
#include <QLabel>
#include <QPainter>
#include <QPointer>
#include <QScrollArea>
#include <QScrollBar>
#include <QStyle>
#include <QTextDocument>
#include <QUrl>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <tuple>
#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {

const AirStyle& air()
{
    return AirStyle::instance();
}

/** The tabs in their order, as on iOS: Files, Audio, Voice. */
constexpr Air::AttachmentKind tabKinds[] = {Air::AttachmentKind::File, Air::AttachmentKind::Audio,
                                            Air::AttachmentKind::Voice};

int tabOf(Air::AttachmentKind kind)
{
    for (int index = 0; index < 3; ++index) {
        if (tabKinds[index] == kind) {
            return index;
        }
    }
    return 0;
}

/** What is known of the file of a row: whether it is on this computer. */
enum class Presence
{
    /** Not read yet: the row offers what a file that is here offers. */
    Unknown,
    Here,
    /** Theirs and not whole yet: no path. */
    NotDownloaded,
    /** Moved or deleted from where it was kept. */
    Gone,
};

Presence presenceOf(const QString& path, bool onDisk)
{
    if (path.isEmpty()) {
        return Presence::NotDownloaded;
    }
    return onDisk ? Presence::Here : Presence::Gone;
}

QString noteOf(Presence presence)
{
    switch (presence) {
    case Presence::NotDownloaded:
        return AirStrings::text(Text::AttachmentsNotDownloaded);
    case Presence::Gone:
        return AirStrings::text(Text::AttachmentsGone);
    case Presence::Unknown:
    case Presence::Here:
        break;
    }
    return QString();
}

/** The name of a file as its entry in the transcript shows and says it (NAMES.md §8). */
QString shownName(const Air::Attachment& file)
{
    return Names::sanitizeDisplayText(file.name);
}

/** Whether an audio file plays in its row, as in its entry (FileTransferWidget playsHere). */
bool playsInRow(const Air::Attachment& file)
{
    switch (Air::attachmentKind(file.name)) {
    case Air::AttachmentKind::Voice:
        return true;
    case Air::AttachmentKind::Audio:
        return AirVoiceDecoder::canReadAudioFile(file.name);
    case Air::AttachmentKind::File:
        break;
    }
    return false;
}

bool sameFile(const Air::Attachment& one, const Air::Attachment& other)
{
    return one.order == other.order && one.timeMs == other.timeMs && one.name == other.name
           && one.size == other.size && one.path == other.path && one.ours == other.ours;
}

/** Opens the folder that holds path, as the entry of the file in the transcript does. */
void showInFolder(const QString& path)
{
    QDesktopServices::openUrl(QUrl::fromLocalFile(QFileInfo(path).dir().path()));
}

/** The folder button of a row: "Show in folder", said with the name of the file. */
AirButton* folderButton(const QString& name, QWidget* parent)
{
    auto* const button = new AirButton(AirButton::Kind::Quiet, parent);
    button->setObjectName(QStringLiteral("attachmentFolder"));
    button->setText(AirStrings::text(Text::FileShowInFolder));
    button->setAccessibleName(
        AirStrings::text(Text::AttachmentShowInFolder).arg(Names::isolate(name)));
    return button;
}

/** One line of words, cut short in the middle when it is longer than its room. */
class TextLine : public QWidget
{
public:
    TextLine(TextRole role_, Color color_, bool ownWords_, QWidget* parent)
        : QWidget(parent)
        , role{role_}
        , color{color_}
        , ownWords{ownWords_}
    {
        setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    void setText(const QString& text)
    {
        words = text;
        update();
    }

    QString text() const
    {
        return words;
    }

    QSize sizeHint() const override
    {
        return QSize(QFontMetrics(air().font(role)).horizontalAdvance(words),
                     air().lineHeight(role));
    }

    QSize minimumSizeHint() const override
    {
        return QSize(0, air().lineHeight(role));
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setFont(air().font(role));
        painter.setPen(air().color(color));
        // A file name keeps its ending in view: "a long na...me.pdf".
        const QString shown = painter.fontMetrics().elidedText(words, Qt::ElideMiddle, width());
        const int flags = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        if (ownWords) {
            AirPaint::ownText(painter, rect(), flags, shown);
        } else {
            painter.drawText(rect(), flags, shown);
        }
    }

private:
    TextRole role;
    Color color;
    bool ownWords;
    QString words;
};

/** A row of Attachments, told what a read off the main thread found of its file. */
class RowLook
{
public:
    virtual ~RowLook() = default;
    virtual const Air::Attachment& file() const = 0;
    virtual void setLook(Presence presence, qint64 lengthMs) = 0;
};

/**
 * A file: its glyph, its name, its size and when it came, and what keeps it from opening; "Show in
 * folder" at its end edge. A click or Enter opens it.
 */
class FileRow : public QAbstractButton, public RowLook
{
public:
    FileRow(const Air::Attachment& file_, const QString& meta_, QWidget* parent)
        : QAbstractButton(parent)
        , attachment{file_}
        , name{shownName(file_)}
        , meta{meta_}
    {
        setObjectName(QStringLiteral("attachmentFile"));
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setAttribute(Qt::WA_Hover);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        // The name of a file may hold an "&": no shortcut is made of it.
        setShortcut(QKeySequence());
        folder = folderButton(name, this);
        connect(folder, &QAbstractButton::clicked, this, [this] { showInFolder(attachment.path); });
        AirPaint::followTheme(this);
        setLook(attachment.path.isEmpty() ? Presence::NotDownloaded : Presence::Unknown, -1);
    }

    const Air::Attachment& file() const override
    {
        return attachment;
    }

    void setLook(Presence presence_, qint64) override
    {
        presence = presence_;
        const bool openable = presence == Presence::Here || presence == Presence::Unknown;
        setEnabled(openable);
        folder->setVisible(openable);
        note = noteOf(presence);
        QString spoken = AirStrings::text(Text::FileNameAndSize).arg(Names::isolate(name), meta);
        if (!note.isEmpty()) {
            spoken = AirStrings::text(Text::FileNameAndSize).arg(spoken, note);
        }
        setAccessibleName(spoken);
        setToolTip(Qt::convertFromPlainText(name, Qt::WhiteSpaceNormal));
        updateGeometry();
        placeFolder();
        update();
    }

    Presence look() const
    {
        return presence;
    }

    QSize sizeHint() const override
    {
        int height = 2 * Space::s8 + air().lineHeight(TextRole::Body) + Space::s2
                     + air().lineHeight(TextRole::Caption);
        if (!note.isEmpty()) {
            height += Space::s2 + air().lineHeight(TextRole::Caption);
        }
        return QSize(Size::listColumn, std::max(height, Size::rowDesk));
    }

    QSize minimumSizeHint() const override
    {
        return QSize(0, sizeHint().height());
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box = QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5);
        if (isEnabled() && underMouse()) {
            AirPaint::box(painter, box, Radius::control, air().color(Color::Sunken), QColor());
        }
        const Qt::LayoutDirection direction = layoutDirection();
        const QRect inner = rect().adjusted(Space::s8, Space::s8, -Space::s8, -Space::s8);
        // The glyph at the start edge, level with the name.
        const int nameHeight = air().lineHeight(TextRole::Body);
        const QRect glyph = QStyle::visualRect(
            direction, rect(),
            QRect(inner.left(), inner.top() + (nameHeight - Size::icon) / 2, Size::icon,
                  Size::icon));
        painter.drawPixmap(glyph, air().icon(QStringLiteral("file"),
                                             air().color(isEnabled() ? Color::Ink2 : Color::Ink3),
                                             Size::icon, devicePixelRatioF()));
        // The words between the glyph and the folder button.
        const int start = inner.left() + Size::icon + Space::s12;
        const int end = folder->isVisible() ? width() - Space::s8 - folder->width() - Space::s12
                                            : inner.right() + 1;
        const int room = std::max(0, end - start);
        const int flags = static_cast<int>(
            QStyle::visualAlignment(direction, Qt::AlignLeft | Qt::AlignVCenter));
        int top = inner.top();
        const auto line = [&](TextRole role, Color color, const QString& words, bool own) {
            const int height = air().lineHeight(role);
            const QRect place =
                QStyle::visualRect(direction, rect(), QRect(start, top, room, height));
            painter.setFont(air().font(role));
            painter.setPen(air().color(color));
            const QString shown = painter.fontMetrics().elidedText(words, Qt::ElideMiddle, room);
            if (own) {
                AirPaint::ownText(painter, place, flags, shown);
            } else {
                painter.drawText(place, flags, shown);
            }
            top += height + Space::s2;
        };
        line(TextRole::Body, isEnabled() ? Color::Ink : Color::Ink2, name, true);
        line(TextRole::Caption, Color::Ink2, meta, false);
        if (!note.isEmpty()) {
            line(TextRole::Caption, Color::Ink2, note, false);
        }
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, Radius::control);
        }
    }

    void resizeEvent(QResizeEvent* event) override
    {
        QAbstractButton::resizeEvent(event);
        placeFolder();
    }

    void keyPressEvent(QKeyEvent* event) override
    {
        // Enter on Show in folder comes up through the row: the panel presses that button.
        if ((event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) && hasFocus()) {
            click();
            return;
        }
        QAbstractButton::keyPressEvent(event);
    }

    void changeEvent(QEvent* event) override
    {
        QAbstractButton::changeEvent(event);
        if (event->type() == QEvent::LayoutDirectionChange) {
            placeFolder();
        }
    }

private:
    void placeFolder()
    {
        const QSize size = folder->sizeHint();
        folder->resize(size);
        const QRect logical(width() - Space::s8 - size.width(), (height() - size.height()) / 2,
                            size.width(), size.height());
        folder->setGeometry(QStyle::visualRect(layoutDirection(), rect(), logical));
    }

    Air::Attachment attachment;
    QString name;
    QString meta;
    QString note;
    Presence presence = Presence::Unknown;
    AirButton* folder = nullptr;
};

/**
 * An audio file or a voice message that plays here: the note of the transcript, from the one
 * player, the name of an audio file over it, and its size and when it came under it.
 */
class NoteRow : public QWidget, public RowLook
{
public:
    NoteRow(const Air::Attachment& file_, const QString& meta_, QWidget* parent)
        : QWidget(parent)
        , attachment{file_}
        , name{shownName(file_)}
        , meta{meta_}
        , voice{Air::attachmentKind(file_.name) == Air::AttachmentKind::Voice}
    {
        setObjectName(QStringLiteral("attachmentNote"));
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        auto* const column = new QVBoxLayout(this);
        column->setContentsMargins(Space::s8, Space::s6, Space::s8, Space::s6);
        column->setSpacing(Space::s2);
        if (!voice) {
            auto* const title = new TextLine(TextRole::Body, Color::Ink, true, this);
            title->setText(name);
            column->addWidget(title);
        }
        auto* const line = new QHBoxLayout();
        line->setSpacing(Space::s12);
        note = new AirVoiceNote(this);
        note->setTitle(voice ? QString() : name);
        line->addWidget(note, 1);
        folder = folderButton(voice ? AirStrings::text(Text::VoiceNote) : name, this);
        connect(folder, &QAbstractButton::clicked, this, [this] { showInFolder(attachment.path); });
        line->addWidget(folder, 0, Qt::AlignVCenter);
        column->addLayout(line);
        metaLine = new TextLine(TextRole::Caption, Color::Ink2, false, this);
        metaLine->setText(meta);
        column->addWidget(metaLine);
        noteLine = new TextLine(TextRole::Caption, Color::Ink2, false, this);
        column->addWidget(noteLine);
        setLook(attachment.path.isEmpty() ? Presence::NotDownloaded : Presence::Unknown, -1);
    }

    const Air::Attachment& file() const override
    {
        return attachment;
    }

    void setLook(Presence presence, qint64 lengthMs) override
    {
        const bool here = presence == Presence::Here || presence == Presence::Unknown;
        note->setNote(attachment.path, lengthMs, here,
                      AirStrings::byteSizeText(attachment.size, Translator::locale()));
        folder->setVisible(here);
        const QString why = noteOf(presence);
        noteLine->setText(why);
        noteLine->setVisible(!why.isEmpty());
        note->setAccessibleDescription(
            why.isEmpty() ? meta : AirStrings::text(Text::FileNameAndSize).arg(meta, why));
    }

    AirVoiceNote* voiceNote() const
    {
        return note;
    }

private:
    Air::Attachment attachment;
    QString name;
    QString meta;
    bool voice;
    AirVoiceNote* note = nullptr;
    AirButton* folder = nullptr;
    TextLine* metaLine = nullptr;
    TextLine* noteLine = nullptr;
};

/**
 * The row as what a read of its file is told: the build has no RTTI for a cross cast, and a
 * reference keeps GCC from seeing a null in the casts (-Werror=null-dereference on Windows).
 */
RowLook& lookOf(QWidget& row)
{
    if (row.objectName() == QLatin1String("attachmentFile")) {
        return static_cast<FileRow&>(row);
    }
    return static_cast<NoteRow&>(row);
}

/** What the read of a row asks of its file. */
struct Probe
{
    QString path;
    Air::AttachmentKind kind = Air::AttachmentKind::File;
    bool plays = false;
};

} // namespace

constexpr int AirAttachmentsPanel::settleMs;
constexpr int AirAttachmentsPanel::tileGap;

AirAttachmentsPanel::AirAttachmentsPanel(QWidget* parent)
    : AirFoldPanel(parent)
    , list{[this](const Air::AttachmentPlace& place, int count, bool* failed) {
        return source ? source(place, count, failed) : QVector<Air::Attachment>();
    }}
{
    setObjectName(QStringLiteral("attachmentsPanel"));
    QWidget* const pageWidget = page();
    QVBoxLayout* const sections = pageLayout();
    sections->setSpacing(Space::s12);

    // The head: the title and the button that folds back to the dossier.
    auto* const head = new QHBoxLayout();
    head->setSpacing(Space::s8);
    title = new QLabel(pageWidget);
    title->setTextFormat(Qt::PlainText);
    head->addWidget(title, 1, Qt::AlignVCenter);
    closeButton = new AirIconButton(QStringLiteral("x"), pageWidget);
    closeButton->setObjectName(QStringLiteral("attachmentsClose"));
    head->addWidget(closeButton, 0, Qt::AlignVCenter);
    sections->addLayout(head);

    // Files, Audio, Voice.
    tabs = new AirSegment(pageWidget);
    tabs->setObjectName(QStringLiteral("attachmentsTabs"));
    tabs->setChoices(3, [this](int index) { showKind(tabKinds[index]); });
    sections->addWidget(tabs, 0, Qt::AlignLeading);

    empty = new QLabel(pageWidget);
    empty->setObjectName(QStringLiteral("attachmentsEmpty"));
    empty->setTextFormat(Qt::PlainText);
    empty->setAlignment(Qt::AlignCenter);
    empty->setContentsMargins(0, Space::s24, 0, Space::s24);
    sections->addWidget(empty);

    rowsHolder = new QWidget(pageWidget);
    rowsHolder->setObjectName(QStringLiteral("attachmentsRows"));
    rows = new QVBoxLayout(rowsHolder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(0);
    sections->addWidget(rowsHolder);
    sections->addStretch();

    connect(closeButton, &AirIconButton::clicked, this, &AirAttachmentsPanel::close);
    // The rows go on as the list is scrolled to its end, and while they do not fill the view.
    QScrollBar* const bar = pageScroller()->verticalScrollBar();
    connect(bar, &QScrollBar::valueChanged, this, &AirAttachmentsPanel::readOnIfShort);
    connect(bar, &QScrollBar::rangeChanged, this, &AirAttachmentsPanel::readOnIfShort);
    settle.setSingleShot(true);
    settle.setInterval(settleMs);
    connect(&settle, &QTimer::timeout, this, &AirAttachmentsPanel::takeNewest);
    connect(&looking, &QFutureWatcher<QVector<Look>>::finished, this,
            &AirAttachmentsPanel::onLooked);
    // The dossier it opens over folds it away with itself.
    if (auto* const dossier = qobject_cast<AirFoldPanel*>(parent)) {
        connect(dossier, &AirFoldPanel::openChanged, this, [this](bool open) {
            if (!open) {
                close();
            }
        });
    }

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirAttachmentsPanel::restyle);
    Translator::registerHandler(std::bind(&AirAttachmentsPanel::retranslate, this), this);
    restyle();
    retranslate();
}

AirAttachmentsPanel::~AirAttachmentsPanel()
{
    Translator::unregister(this);
}

void AirAttachmentsPanel::setSource(Air::AttachmentList::Read read, bool group)
{
    // KHANDAQ (MED-29, level 2): not yet.
    std::ignore = group;
    source = std::move(read);
}

void AirAttachmentsPanel::setEndOf(std::function<qint64(const QByteArray& fileId)> endOfFile)
{
    // KHANDAQ (MED-29, level 2): not yet.
    std::ignore = endOfFile;
}

void AirAttachmentsPanel::setCaptionOf(
    std::function<QString(const Air::Attachment& file)> captionOfFile)
{
    std::ignore = captionOfFile;
}

void AirAttachmentsPanel::setPreviewFiles(std::function<bool(const QByteArray& fileId)> previewFile)
{
    std::ignore = previewFile;
}

void AirAttachmentsPanel::setPictureReader(PictureReader reader)
{
    std::ignore = reader;
}

void AirAttachmentsPanel::follow(const IChatLog& log, bool byTime_)
{
    byTime = byTime_;
    const QPointer<const IChatLog> followed(&log);
    setSource([followed, byTime_](const Air::AttachmentPlace& place, int count, bool*) {
        // Read once: GCC sees QPointer read twice as a possible null (-Werror=null-dereference).
        const IChatLog* const read = followed.data();
        return read ? read->attachments(place, count, byTime_) : QVector<Air::Attachment>();
    });
    connect(&log, &IChatLog::itemUpdated, this, &AirAttachmentsPanel::filesChanged);
    // Every entry went, or a member was hidden or shown again (GRP-09): the tab is read again
    // from the newest.
    const auto readAgain = [this] {
        if (isOpen()) {
            showKind(shownKind);
        }
    };
    connect(&log, &IChatLog::cleared, this, readAgain);
    connect(&log, &IChatLog::shownChanged, this, readAgain);
}

void AirAttachmentsPanel::openOnFiles()
{
    showKind(Air::AttachmentKind::File);
    open();
    // A screen reader says where the focus lands: "Files", chosen.
    if (QAbstractButton* const first = tabs->choice(0)) {
        first->setFocus(Qt::OtherFocusReason);
    }
}

void AirAttachmentsPanel::openOnMedia()
{
    // KHANDAQ (MED-29, level 2): no Photos and videos yet.
    openOnFiles();
}

Air::AttachmentKind AirAttachmentsPanel::kind() const
{
    return shownKind;
}

Air::ChatGallery::Tab AirAttachmentsPanel::tab() const
{
    return shownKind == Air::AttachmentKind::Voice ? Air::ChatGallery::Tab::Voice
                                                   : Air::ChatGallery::Tab::Files;
}

void AirAttachmentsPanel::showTab(Air::ChatGallery::Tab wanted)
{
    showKind(wanted == Air::ChatGallery::Tab::Voice ? Air::AttachmentKind::Voice
                                                    : Air::AttachmentKind::File);
}

void AirAttachmentsPanel::showKind(Air::AttachmentKind kind)
{
    shownKind = kind;
    tabs->setCurrent(tabOf(kind));
    settle.stop();
    list.reload();
    list.loadMore(kind, Air::AttachmentList::pageSize);
    clearRows();
    takeFromList();
    pageScroller()->verticalScrollBar()->setValue(0);
}

void AirAttachmentsPanel::filesChanged()
{
    // At most one read in a while, also under a stream of changes, such as a file that moves.
    if (isOpen() && !settle.isActive()) {
        settle.start();
    }
}

void AirAttachmentsPanel::arrange(int width)
{
    tabs->fitInto(width - 2 * Space::s16);
}

void AirAttachmentsPanel::aboutToFold()
{
    settle.stop();
}

void AirAttachmentsPanel::keyPressEvent(QKeyEvent* event)
{
    // Enter presses the button with the focus: a tab, Show in folder, Listen.
    if (event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) {
        auto* const button = qobject_cast<QAbstractButton*>(QApplication::focusWidget());
        if (button && isAncestorOf(button) && button->isEnabled()) {
            button->click();
            return;
        }
    }
    AirFoldPanel::keyPressEvent(event);
}

void AirAttachmentsPanel::retranslate()
{
    title->setText(AirStrings::text(Text::AttachmentsTitle));
    setAccessibleName(title->text());
    closeButton->setToolTip(AirStrings::text(Text::Close));
    closeButton->setAccessibleName(AirStrings::text(Text::Close));
    tabs->setTexts({AirStrings::text(Text::AttachmentsFiles),
                    AirStrings::text(Text::AttachmentsAudio),
                    AirStrings::text(Text::AttachmentsVoice)});
    tabs->setAccessibleName(title->text());
    empty->setText(AirStrings::text(Text::AttachmentsEmpty));
    // The rows say their sizes, dates and states in the new language.
    if (!shown.isEmpty()) {
        const QVector<Air::Attachment> files = shown;
        clearRows();
        for (const Air::Attachment& file : files) {
            insertRow(rowWidgets.size(), file);
        }
        rowsChanged();
    }
}

void AirAttachmentsPanel::restyle()
{
    title->setFont(air().font(TextRole::Heading));
    AirPaint::textColor(title, air().color(Color::Ink));
    empty->setFont(air().font(TextRole::Body));
    AirPaint::textColor(empty, air().color(Color::Ink2));
}

void AirAttachmentsPanel::clearRows()
{
    for (QWidget* const row : rowWidgets) {
        rows->removeWidget(row);
        row->hide();
        row->deleteLater();
    }
    rowWidgets.clear();
    shown.clear();
    shownOrders.clear();
    taken = 0;
}

void AirAttachmentsPanel::insertRow(int at, const Air::Attachment& file)
{
    // KHANDAQ (parity MSG-31): the time as a bubble writes it, on the system's clock. KHANDAQ
    // (GRP-24): of a file of a member, when it says it was sent.
    const qint64 shownMs = file.shownMs > 0 ? file.shownMs : file.timeMs;
    const QString meta = AirStrings::attachmentMetaText(file.size, shownMs,
                                                        QDateTime::currentDateTime(),
                                                        Translator::locale());
    QWidget* row = nullptr;
    if (playsInRow(file)) {
        row = new NoteRow(file, meta, rowsHolder);
    } else {
        auto* const fileRow = new FileRow(file, meta, rowsHolder);
        connect(fileRow, &QAbstractButton::clicked, this, [this, fileRow] { openFile(fileRow); });
        row = fileRow;
    }
    rows->insertWidget(at, row);
    rowWidgets.insert(at, row);
    shown.insert(at, file);
    shownOrders.insert(file.order);
    row->show();
}

void AirAttachmentsPanel::openFile(QWidget* row)
{
    auto* const fileRow = static_cast<FileRow*>(row);
    const QString path = fileRow->file().path;
    if (fileRow->look() == Presence::Unknown) {
        // Clicked before the read of the rows came: this one file is asked now.
        fileRow->setLook(presenceOf(path, QFileInfo(path).isFile()), -1);
    }
    if (fileRow->look() == Presence::Here) {
        emit fileOpenRequested(path);
    }
}

void AirAttachmentsPanel::takeFromList()
{
    const QVector<Air::Attachment>& read = list.of(shownKind);
    for (; taken < read.size(); ++taken) {
        // A file that came while the panel was open stands already where it belongs.
        if (!shownOrders.contains(read.at(taken).order)) {
            insertRow(rowWidgets.size(), read.at(taken));
        }
    }
    rowsChanged();
    // Read on while the rows do not fill the view, once it has laid them out.
    QTimer::singleShot(0, this, &AirAttachmentsPanel::readOnIfShort);
}

void AirAttachmentsPanel::rowsChanged()
{
    empty->setVisible(shown.isEmpty());
    rowsHolder->setVisible(!shown.isEmpty());
    // Tab reaches the rows where they stand, after the tabs.
    AirFocus::inPlace(rowsHolder);
    lookOn();
}

void AirAttachmentsPanel::readOnIfShort()
{
    if (!isOpen() || readingOn || list.atEnd()) {
        return;
    }
    // Every row is a desktop row high at least: so many fill the view whether or not the view has
    // laid them out yet. Then the list reads on only once it is scrolled to its end.
    const bool filled =
        static_cast<qint64>(shown.size()) * Size::rowDesk >= pageScroller()->viewport()->height();
    const QScrollBar* const bar = pageScroller()->verticalScrollBar();
    const bool atEnd = bar->maximum() > 0 && bar->value() >= bar->maximum() - 2 * Size::rowDesk;
    if (filled && !atEnd) {
        return;
    }
    readingOn = true;
    list.loadMore(shownKind, Air::AttachmentList::pageSize);
    readingOn = false;
    takeFromList();
}

void AirAttachmentsPanel::takeNewest()
{
    if (!isOpen() || !source) {
        return;
    }
    // A file that came, or one that changed (it came whole, it went), is among the newest.
    const QVector<Air::Attachment> newest =
        source(Air::AttachmentPlace(), Air::AttachmentList::pageSize, nullptr);
    bool changed = false;
    QSet<qint64> newestOrders;
    for (const Air::Attachment& file : newest) {
        newestOrders.insert(file.order);
        if (Air::attachmentKind(file.name) != shownKind) {
            continue;
        }
        if (shownOrders.contains(file.order)) {
            const int at = static_cast<int>(
                std::find_if(shown.cbegin(), shown.cend(),
                             [&file](const Air::Attachment& one) {
                                 return one.order == file.order;
                             })
                - shown.cbegin());
            if (at < shown.size() && !sameFile(shown.at(at), file)) {
                const bool hadFocus = removeRow(at);
                insertRow(at, file);
                if (hadFocus) {
                    rowWidgets.at(at)->setFocus(Qt::OtherFocusReason);
                }
                changed = true;
            }
            continue;
        }
        // Where the transcript stands it: before the first shown that came before it.
        int at = 0;
        while (at < shown.size()
               && !Air::standsBefore(shown.at(at), Air::AttachmentPlace(file), byTime)) {
            ++at;
        }
        insertRow(at, file);
        changed = true;
    }
    // A file deleted from the conversation goes, as far as the newest reach: all of them when the
    // read gave less than it asked for.
    const bool whole = newest.size() < Air::AttachmentList::pageSize;
    for (int at = shown.size() - 1; at >= 0; --at) {
        const Air::Attachment& one = shown.at(at);
        if (newestOrders.contains(one.order)
            || (!whole && Air::standsBefore(one, Air::AttachmentPlace(newest.last()), byTime))) {
            continue;
        }
        if (removeRow(at)) {
            // The focus stays in the list: on the row that takes its place, or the one before.
            QWidget* const next = rowWidgets.value(at, rowWidgets.value(at - 1));
            QWidget* const target = next ? next : tabs->choice(tabs->current());
            if (target) {
                target->setFocus(Qt::OtherFocusReason);
            }
        }
        changed = true;
    }
    if (changed) {
        rowsChanged();
    }
}

bool AirAttachmentsPanel::removeRow(int at)
{
    QWidget* const old = rowWidgets.at(at);
    const bool hadFocus = old->hasFocus() || old->isAncestorOf(QApplication::focusWidget());
    rows->removeWidget(old);
    old->hide();
    old->deleteLater();
    rowWidgets.remove(at);
    shownOrders.remove(shown.at(at).order);
    shown.remove(at);
    return hadFocus;
}

void AirAttachmentsPanel::lookOn()
{
    if (looking.isRunning()) {
        // The rows made meanwhile are read once this read ends (onLooked).
        return;
    }
    QVector<Probe> probes;
    lookTargets.clear();
    for (QWidget* const row : rowWidgets) {
        if (row->property("looked").toBool()) {
            continue;
        }
        row->setProperty("looked", true);
        const Air::Attachment& file = lookOf(*row).file();
        if (file.path.isEmpty()) {
            continue;
        }
        Probe probe;
        probe.path = file.path;
        probe.kind = Air::attachmentKind(file.name);
        probe.plays = playsInRow(file);
        probes.append(probe);
        lookTargets.append(row);
    }
    if (probes.isEmpty()) {
        return;
    }
    // KHANDAQ (0.2.91): a file the system holds back holds its read, so it is read off the main
    // thread, on the pool of the reads of files (Air::fileReads).
    looking.setFuture(QtConcurrent::run(&Air::fileReads(), [probes]() {
        QVector<Look> looks;
        looks.reserve(probes.size());
        for (const Probe& probe : probes) {
            Look look;
            look.onDisk = QFileInfo(probe.path).isFile();
            if (look.onDisk && probe.plays) {
                if (probe.kind == Air::AttachmentKind::Voice) {
                    QFile file(probe.path);
                    look.lengthMs = file.open(QIODevice::ReadOnly) ? Air::mp4DurationMs(file) : -1;
                } else {
                    look.lengthMs = AirVoiceDecoder::probeLengthMs(probe.path);
                }
            }
            looks.append(look);
        }
        return looks;
    }));
}

void AirAttachmentsPanel::onLooked()
{
    const QFuture<QVector<Look>> read = looking.future();
    if (read.isFinished() && read.resultCount() > 0) {
        const QVector<Look> looks = read.result();
        for (int index = 0; index < looks.size() && index < lookTargets.size(); ++index) {
            QWidget* const row = lookTargets.at(index);
            if (!row) {
                continue;
            }
            RowLook& look = lookOf(*row);
            look.setLook(presenceOf(look.file().path, looks.at(index).onDisk),
                         looks.at(index).lengthMs);
        }
    }
    lookTargets.clear();
    lookOn();
}
