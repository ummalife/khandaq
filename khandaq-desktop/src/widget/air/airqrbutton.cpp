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

#include "airqrbutton.h"

#include "src/model/air/airfilesteps.h"
#include "src/platform/mediaaccess.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airqrcamera.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/tool/screenshotgrabber.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QClipboard>
#include <QDir>
#include <QFileDialog>
#include <QFutureWatcher>
#include <QMenu>
#include <QMimeData>
#include <QPixmap>
#include <QPointer>
#include <QTimer>
#include <QUrl>
#include <QtConcurrent/QtConcurrentRun>

using AirStrings::Text;
namespace Space = AirTokens::Space;

namespace {
/**
 * Where mime data holds the bytes of a picture in a format a picture file is opened in: by its
 * type, and the clipboard format PNG as Qt names it on Windows.
 */
const QStringList& pictureTypes()
{
    static const QStringList types{QStringLiteral("image/png"), QStringLiteral("image/jpeg"),
                                   QStringLiteral("image/bmp"), QStringLiteral("image/gif"),
                                   QStringLiteral("image/webp"),
                                   QStringLiteral("application/x-qt-windows-mime;value=\"PNG\"")};
    return types;
}
} // namespace

constexpr int AirQrButton::waitMs;

AirQrButton::AirQrButton(QWidget* parent, Air::QrDecode decode_, int longestMs)
    : AirButton(AirButton::Kind::Quiet, parent)
    , decode{std::move(decode_)}
    , limitMs{longestMs}
{
    setVisible(isAvailable());
    connect(this, &AirButton::clicked, this, &AirQrButton::openMenu);
    Translator::registerHandler(std::bind(&AirQrButton::retranslate, this), this);
    retranslate();
}

AirQrButton::~AirQrButton()
{
    Translator::unregister(this);
    cancel();
}

bool AirQrButton::isAvailable() const
{
    return static_cast<bool>(decode);
}

bool AirQrButton::seesScreen()
{
    return !QGuiApplication::platformName().startsWith(QLatin1String("wayland"));
}

QString AirQrButton::wordsFor(Air::QrOutcome::Kind kind)
{
    using Kind = Air::QrOutcome::Kind;
    switch (kind) {
    case Kind::Link:
    case Kind::Id:
    case Kind::Key:
    case Kind::Cancelled:
        return QString();
    case Kind::Damaged:
        return AirStrings::text(Text::LinkDamaged);
    case Kind::Update:
        return AirStrings::text(Text::LinkUpdate);
    case Kind::NotKhandaq:
        return AirStrings::text(Text::QrNoId);
    case Kind::NoCode:
        return AirStrings::text(Text::QrNone);
    case Kind::NoPicture:
        return AirStrings::text(Text::QrNoPicture);
    case Kind::Unreadable:
        return AirStrings::text(Text::QrUnreadable);
    case Kind::TooLarge:
        return AirStrings::text(Text::QrTooLarge);
    }
    return QString();
}

void AirQrButton::readFile(const QString& path)
{
    const Air::QrDecode decoder = decode;
    run([path, decoder](const std::atomic<bool>& cancelled) {
        Air::QrOutcome::Kind refused = Air::QrOutcome::Kind::Unreadable;
        const QImage picture = Air::loadQrPicture(path, &refused);
        return picture.isNull() ? Air::QrOutcome(refused)
                                : Air::readQr(picture, decoder, cancelled);
    });
}

void AirQrButton::readPicture(const QImage& picture)
{
    const Air::QrDecode decoder = decode;
    run([picture, decoder](const std::atomic<bool>& cancelled) {
        return Air::readQr(picture, decoder, cancelled);
    });
}

void AirQrButton::readData(const QMimeData* mime)
{
    if (mime) {
        // The file first: with it, a file manager may copy the icon of the file as the picture.
        const QList<QUrl> urls = mime->urls();
        if (urls.size() == 1 && urls.first().isLocalFile()) {
            readFile(urls.first().toLocalFile());
            return;
        }
        // Then the bytes of a picture: its size is read from them before it is decoded, and off
        // the main thread. The picture the system decodes is taken only where there are none.
        for (const QString& type : pictureTypes()) {
            const QByteArray bytes = mime->hasFormat(type) ? mime->data(type) : QByteArray();
            if (!bytes.isEmpty()) {
                readBytes(bytes);
                return;
            }
        }
        if (mime->hasImage()) {
            const QImage picture = qvariant_cast<QImage>(mime->imageData());
            if (!picture.isNull()) {
                readPicture(picture);
                return;
            }
        }
    }
    cancel();
    emit done(Air::QrOutcome(Air::QrOutcome::Kind::NoPicture));
}

void AirQrButton::cancel()
{
    if (reading) {
        *reading = true;
        reading.reset();
    }
}

bool AirQrButton::isReading() const
{
    return reading != nullptr;
}

void AirQrButton::openMenu()
{
    QMenu menu(this);
    // KHANDAQ (parity CNT-03, wave 3): the camera of calls first, as on the phones; on a computer
    // with none it says so.
    QAction* const camera = menu.addAction(AirStrings::text(Text::QrFromCamera));
    QAction* const file = menu.addAction(AirStrings::text(Text::QrFromPicture));
    QAction* const clipboard = menu.addAction(AirStrings::text(Text::QrFromClipboard));
    QAction* const screen =
        seesScreen() ? menu.addAction(AirStrings::text(Text::QrFromScreen)) : nullptr;
    const QPoint start =
        layoutDirection() == Qt::RightToLeft ? rect().bottomRight() : rect().bottomLeft();
    // The menu runs its own loop.
    const QPointer<AirQrButton> self(this);
    QAction* const chosen = menu.exec(mapToGlobal(start + QPoint(0, Space::s4)));
    if (!self || !chosen) {
        return;
    }
    if (chosen == camera) {
        readCamera();
    } else if (chosen == file) {
        chooseFile();
    } else if (chosen == clipboard) {
        readData(QApplication::clipboard()->mimeData());
    } else if (chosen == screen) {
        grabScreen();
    }
}

void AirQrButton::readCamera()
{
    cancel();
    const QPointer<AirQrButton> self(this);
    AirQrCamera::open(this, decode, [self](const Air::QrOutcome& outcome) {
        if (self) {
            emit self->done(outcome);
        }
    });
}

void AirQrButton::chooseFile()
{
    const QPointer<AirQrButton> self(this);
    const QString path =
        QFileDialog::getOpenFileName(window(), AirStrings::text(Text::QrFromPicture),
                                     QDir::homePath(),
                                     AirStrings::text(Text::YouPhotoFilter)
                                         .arg(QStringLiteral(
                                             "*.png *.jpg *.jpeg *.bmp *.gif *.webp")));
    if (self && !path.isEmpty()) {
        readFile(path);
    }
}

void AirQrButton::readBytes(const QByteArray& bytes)
{
    const Air::QrDecode decoder = decode;
    run([bytes, decoder](const std::atomic<bool>& cancelled) {
        Air::QrOutcome::Kind refused = Air::QrOutcome::Kind::Unreadable;
        const QImage picture = Air::loadQrBytes(bytes, &refused);
        return picture.isNull() ? Air::QrOutcome(refused)
                                : Air::readQr(picture, decoder, cancelled);
    });
}

void AirQrButton::grabScreen()
{
    // KHANDAQ (parity CNT-03): where the system asks whether a program may record the screen
    // (macOS), it is asked first; a refusal says how to allow it, as the camera's does.
    using MediaAccess::Device;
    MediaAccess::ask(Device::Screen, this, [this](bool granted) {
        if (!granted) {
            AirDialog::confirm(this, AirStrings::text(Text::QrScreenDeniedTitle),
                               AirStrings::text(Text::QrScreenDenied),
                               AirStrings::text(Text::CallOpenSettings), AirDialog::Verb::Ink,
                               [] { MediaAccess::openSettings(Device::Screen); });
            return;
        }
        auto* const grabber = new ScreenshotGrabber(ScreenshotGrabber::Purpose::QrCode);
        connect(grabber, &ScreenshotGrabber::screenshotTaken, this,
                [this](const QPixmap& picture) { readPicture(picture.toImage()); });
        grabber->showGrabber();
    });
}

void AirQrButton::retranslate()
{
    setText(AirStrings::text(Text::QrRead));
    updateGeometry();
}

void AirQrButton::run(std::function<Air::QrOutcome(const std::atomic<bool>& cancelled)> work)
{
    cancel();
    if (!isAvailable()) {
        return;
    }
    const auto flag = std::make_shared<std::atomic<bool>>(false);
    reading = flag;
    emit started();
    // As its files are read (Air::fileReads): a picture the system holds back holds no window.
    auto* const watcher = new QFutureWatcher<Air::QrOutcome>(this);
    connect(watcher, &QFutureWatcher<Air::QrOutcome>::finished, this, [this, watcher, flag] {
        watcher->deleteLater();
        if (*flag || reading != flag) {
            return;
        }
        reading.reset();
        emit done(watcher->result());
    });
    watcher->setFuture(
        QtConcurrent::run(&Air::fileReads(), [work, flag]() { return work(*flag); }));
    QTimer::singleShot(limitMs, this, [this, flag] {
        if (reading != flag) {
            return;
        }
        cancel();
        emit done(Air::QrOutcome(Air::QrOutcome::Kind::Unreadable));
    });
}
