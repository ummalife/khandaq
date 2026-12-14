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

/*
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the button at the end of the field records
 * what it shows, a voice note or a video message, as on the phones and in Telegram: a click of the
 * mouse switches it, held it records and let go it sends, slid up it goes on hands-free, slid to
 * the start edge it is cancelled; a key or a screen reader starts it hands-free at once. A circle
 * recorded hands-free is stopped and shown before it goes, with Send and Delete.
 */

#include "genericchatform.h"

#include "src/chatlog/chatwidget.h"
#include "src/model/air/aircircleencoder.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airvideomessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/spaces.h"
#include "src/platform/mediaaccess.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/aircirclerecorder.h"
#include "src/widget/air/aircirclerecording.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airvoicerecorder.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFutureWatcher>
#include <QPointer>
#include <QRandomGenerator>
#include <QStandardPaths>
#include <QtConcurrent/QtConcurrentRun>

#include <memory>
#include <tuple>

using Words = AirStrings::Text;
namespace VideoMessage = Air::VideoMessage;

namespace {
QByteArray randomBytes(int count)
{
    QByteArray bytes(count, '\0');
    for (int i = 0; i < count; ++i) {
        bytes[i] = static_cast<char>(QRandomGenerator::global()->bounded(256));
    }
    return bytes;
}

/** What a circle's write hands back: its file and its tag, or why there is none. */
struct CircleWritten
{
    AirCircleEncoder::Outcome outcome = AirCircleEncoder::Outcome::Failed;
    QByteArray tag;
};
} // namespace

void GenericChatForm::sendCircle(const QString& path, const QByteArray& tag)
{
    std::ignore = path;
    std::ignore = tag;
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void GenericChatForm::sendCircleForShots(const QString& source, qint64 durationMs)
{
    QByteArray random(24, Qt::Uninitialized);
    for (char& byte : random) {
        byte = static_cast<char>(QRandomGenerator::global()->bounded(256));
    }
    const QString name = Air::VideoMessage::fileName(random.left(4));
    const QString copy =
        QDir(QStandardPaths::writableLocation(QStandardPaths::TempLocation)).filePath(name);
    QFile::remove(copy);
    if (!QFile::copy(source, copy)) {
        qWarning() << "No circle to send from" << source;
        return;
    }
    sendCircle(copy, Air::VideoMessage::writeTag(durationMs, 480, random.mid(4, 20)));
}

void GenericChatForm::showCirclePreviewForShots(const QString& source, qint64 durationMs)
{
    QByteArray random(24, Qt::Uninitialized);
    for (char& byte : random) {
        byte = static_cast<char>(QRandomGenerator::global()->bounded(256));
    }
    const QString name = Air::VideoMessage::fileName(random.left(4));
    const QString copy =
        QDir(QStandardPaths::writableLocation(QStandardPaths::TempLocation)).filePath(name);
    QFile::remove(copy);
    if (!QFile::copy(source, copy)) {
        qWarning() << "No circle to show from" << source;
        return;
    }
    dropCirclePreview();
    ++circleWrites;
    circlePreviewPath = copy;
    circlePreviewTag = Air::VideoMessage::writeTag(durationMs, 480, random.mid(4, 20));
    circleInPreview = true;
    composer->setRecordKind(AirComposer::RecordKind::Circle);
    composer->setRecordingStage(AirComposer::RecordingStage::Preview);
    composer->setRecordingTime(durationMs, 1.0);
    // The overlay as finishCircle leaves it once the file is written (startRecording made it).
    circleRecording = new AirCircleRecording(chatWidget);
    circleRecording->setLocked(true);
    circleRecording->setLayoutDirection(layoutDirection());
    circleRecording->setPreview(copy);
    circleRecording->setStage(AirCircleRecording::Stage::Preview);
    circleRecording->show();
}
#endif

bool GenericChatForm::offersCircles() const
{
    return false;
}

void GenericChatForm::setUpRecording()
{
    connect(composer, &AirComposer::voiceRequested, this, [this] { startRecording(true); });
    connect(composer, &AirComposer::recordHoldStarted, this, [this] { startRecording(false); });
    connect(composer, &AirComposer::recordHoldLocked, this, &GenericChatForm::lockRecording);
    connect(composer, &AirComposer::recordHoldReleased, this, &GenericChatForm::releaseRecording);
    connect(composer, &AirComposer::recordSwitchRequested, this,
            &GenericChatForm::switchRecordKind);
    connect(composer, &AirComposer::voiceCancelRequested, this, &GenericChatForm::cancelRecording);
    // KHANDAQ (MED-19, 14.12.2026): a recording shows or went (toSendShownChanged).
    connect(composer, &AirComposer::recordingStageChanged, &toSendWatch,
            [this] { toSendShownChanged(); });
    connect(composer, &AirComposer::voiceSendRequested, this, [this] {
        if (circleInPreview) {
            sendCirclePreview();
        } else {
            sendVoiceNote(false);
        }
    });
    connect(composer, &AirComposer::circleStopRequested, this, [this] { finishCircle(true); });

    AirCircleRecorder* const recorder = &AirCircleRecorder::instance();
    connect(recorder, &AirCircleRecorder::pictureChanged, this, [this, recorder] {
        if (recorder->isRecordingFor(this) && circleRecording) {
            circleRecording->setPicture(recorder->picture());
        }
    });
    connect(recorder, &AirCircleRecorder::started, this, [this, recorder] {
        if (recorder->isRecordingFor(this) && circleRecording) {
            circleRecording->setCanSwitchCamera(recorder->canSwitchCamera());
        }
    });
    connect(recorder, &AirCircleRecorder::elapsedChanged, this, [this, recorder](qint64 ms) {
        if (recorder->isRecordingFor(this)) {
            const double share = static_cast<double>(ms) / VideoMessage::maxMs;
            composer->setRecordingTime(ms, share);
            if (circleRecording) {
                circleRecording->setProgress(share);
            }
        }
    });
    // At the minute, or when the microphone went away: a held circle goes at once, a locked one
    // shows itself first.
    const auto ended = [this, recorder] {
        if (recorder->isRecordingFor(this)) {
            finishCircle(!recordingHeld || !canSendRecordingNow() || !voiceRefusal().isEmpty());
        }
    };
    connect(recorder, &AirCircleRecorder::limitReached, this, ended);
    connect(recorder, &AirCircleRecorder::lost, this, ended);
    // The camera gave no picture (none there, held by another app, or failing): the live circle
    // closed with the recording's end before this comes, so whose it was is the recorder's word,
    // and the form whose recording it was says why (section 1).
    connect(recorder, &AirCircleRecorder::failed, this, [this](QObject* owner) {
        if (owner == this && !circleInPreview) {
            closeCircleRecording();
            AirToast::post(this, AirStrings::text(Words::CircleFailed));
        }
    });
    connect(recorder, &AirCircleRecorder::ended, this, [this, recorder] {
        // Cancelled from elsewhere (another window started one, the form went): nothing shows.
        if (!recorder->isRecordingFor(this) && circleRecording && !circleInPreview) {
            closeCircleRecording();
        }
    });
    showRecordKind();
}

void GenericChatForm::showRecordKind()
{
    composer->setCircleOffered(offersCircles() && AirCircleEncoder::canEncode());
    if (!composer->isRecording()) {
        composer->setRecordKind(settings.getRecordsCircles() ? AirComposer::RecordKind::Circle
                                                             : AirComposer::RecordKind::Voice);
    }
}

void GenericChatForm::switchRecordKind()
{
    if (composer->isRecording()) {
        return;
    }
    if (!composer->isCircleOffered()) {
        return;
    }
    const bool circles = composer->recordKind() == AirComposer::RecordKind::Voice;
    settings.setRecordsCircles(circles);
    composer->setRecordKind(circles ? AirComposer::RecordKind::Circle
                                    : AirComposer::RecordKind::Voice,
                            true);
    // A click used to record a voice note here: the first switch says what a click and a hold do
    // now, once (docs/VIDEO-MESSAGES.md section 1).
    if (!settings.getRecordSwitchSaid()) {
        settings.setRecordSwitchSaid(true);
        AirToast::post(this, AirStrings::text(Words::RecordButtonHint));
    }
}

void GenericChatForm::startRecording(bool locked)
{
    if (composer->isRecording()) {
        return;
    }
    if (composer->recordKind() == AirComposer::RecordKind::Circle && composer->isCircleOffered()) {
        startCircle(locked);
    } else {
        startVoiceNote(locked);
    }
}

void GenericChatForm::lockRecording()
{
    if (!recordingHeld) {
        return;
    }
    recordingHeld = false;
    composer->setRecordingStage(AirComposer::RecordingStage::Locked);
    if (circleRecording) {
        circleRecording->setLocked(true);
        circleRecording->setCanSwitchCamera(AirCircleRecorder::instance().canSwitchCamera());
    }
}

void GenericChatForm::releaseRecording()
{
    if (!recordingHeld) {
        // Let go after a question of the system, or of nothing being recorded.
        if (composer->recordingStage() == AirComposer::RecordingStage::Held) {
            composer->setRecordingStage(AirComposer::RecordingStage::None);
        }
        return;
    }
    AirVoiceRecorder& voice = AirVoiceRecorder::instance();
    if (voice.isRecordingFor(this)) {
        recordingHeld = false;
        if (voice.elapsedMs() < AirVoiceRecorder::shortestMs) {
            voice.cancel();
            AirToast::post(this, AirStrings::text(Words::RecordHoldTooShort));
            return;
        }
        sendVoiceNote(false);
        if (voice.isRecordingFor(this)) {
            // It waits (a person gone offline): Send or the cross, as a note recorded hands-free.
            // KHANDAQ (MED-19, 14.12.2026): into a group where nobody would get it yet it goes, to
            // wait in the group's queue (canSendRecordingNow).
            composer->setRecordingStage(AirComposer::RecordingStage::Locked);
        }
        return;
    }
    if (AirCircleRecorder::instance().isRecordingFor(this)) {
        // Sent at once; or, where it cannot go now (a person gone offline), shown with Send, which
        // waits, as a voice note waits. KHANDAQ (MED-19, 13.12.2026): into a group where nobody
        // would get it yet it goes, to wait in the group's queue (canSendRecordingNow).
        finishCircle(!canSendRecordingNow() || !voiceRefusal().isEmpty());
        return;
    }
    recordingHeld = false;
    composer->setRecordingStage(AirComposer::RecordingStage::None);
}

void GenericChatForm::cancelRecording()
{
    recordingHeld = false;
    AirCircleRecorder& recorder = AirCircleRecorder::instance();
    if (recorder.isRecordingFor(this)) {
        recorder.cancel();
        closeCircleRecording();
        return;
    }
    if (circleInPreview || circleRecording) {
        dropCirclePreview();
        return;
    }
    if (AirVoiceRecorder::instance().isRecordingFor(this)
        || composer->recordingStage() != AirComposer::RecordingStage::None) {
        cancelVoiceNote();
    }
}

void GenericChatForm::startCircle(bool locked)
{
    AirCircleRecorder& recorder = AirCircleRecorder::instance();
    if (recorder.isRecordingFor(this) || circleRecording) {
        return;
    }
    const QString refusal = voiceRefusal();
    if (!refusal.isEmpty()) {
        AirToast::post(this, refusal);
        return;
    }
    // Both the camera and the microphone (section 1): the camera asked first, then the microphone.
    // The answers come after a hold was let go, so the next hold records; a key that asked
    // records once both are given.
    using MediaAccess::Device;
    using MediaAccess::State;
    const State camera = MediaAccess::state(Device::Camera);
    const State microphone = MediaAccess::state(Device::Microphone);
    if (camera == State::Denied || microphone == State::Denied) {
        explainCircleAccess();
        return;
    }
    if (camera != State::Granted || microphone != State::Granted) {
        const QPointer<GenericChatForm> self(this);
        const auto askMicrophone = [self, locked] {
            MediaAccess::ask(Device::Microphone, self.data(), [self, locked](bool granted) {
                GenericChatForm* const form = self.data();
                if (!form) {
                    return;
                }
                if (!granted) {
                    form->explainCircleAccess();
                } else if (locked) {
                    form->startCircle(true);
                }
            });
        };
        MediaAccess::ask(Device::Camera, this, [self, askMicrophone](bool granted) {
            GenericChatForm* const form = self.data();
            if (!form) {
                return;
            }
            if (!granted) {
                form->explainCircleAccess();
                return;
            }
            askMicrophone();
        });
        return;
    }

    // A note of another window gives way, and what plays stops: the microphone would hear it.
    AirVoiceRecorder::instance().cancel();
    AirVoicePlayer::instance().stop();
    AirCirclePlayer::instance().stopAll();
    if (!recorder.start(this)) {
        AirToast::post(this, AirStrings::text(Words::CircleFailed));
        return;
    }
    AirToast::dismiss(this);
    recordingHeld = !locked;
    circleRecording = new AirCircleRecording(chatWidget);
    circleRecording->setLocked(locked);
    circleRecording->setLayoutDirection(layoutDirection());
    connect(circleRecording.data(), &AirCircleRecording::switchCameraRequested, this,
            [] { AirCircleRecorder::instance().switchCamera(); });
    circleRecording->show();
    composer->setRecordingStage(locked ? AirComposer::RecordingStage::Locked
                                       : AirComposer::RecordingStage::Held);
}

void GenericChatForm::finishCircle(bool toPreview)
{
    AirCircleRecorder& recorder = AirCircleRecorder::instance();
    if (!recorder.isRecordingFor(this)) {
        return;
    }
    const bool wasHeld = recordingHeld;
    recordingHeld = false;
    const quint64 write = ++circleWrites;
    if (toPreview) {
        // Shown before it goes: the last picture stays while the file is written.
        circleInPreview = true;
        composer->setRecordingStage(AirComposer::RecordingStage::Preview);
    } else {
        composer->setRecordingStage(AirComposer::RecordingStage::None);
        closeCircleRecording();
    }
    // KHANDAQ (task 18, D9): in the second space, its own folder.
    const QString folder = Air::videoMessageFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
    const QPointer<GenericChatForm> self(this);
    recorder.finish([self, toPreview, wasHeld, write, folder](AirCircleRecorder::Recorded taken) {
        GenericChatForm* const form = self.data();
        if (!form || form->circleWrites != write) {
            return;
        }
        if (taken.durationMs < VideoMessage::minMs) {
            // Under a second nothing is sent (section 1).
            form->dropCirclePreview();
            if (wasHeld) {
                AirToast::post(form, AirStrings::text(Words::RecordHoldTooShort));
            }
            return;
        }
        if (!taken.fine || !QDir().mkpath(folder)) {
            form->dropCirclePreview();
            AirToast::post(form, AirStrings::text(Words::CircleFailed));
            return;
        }
        const QString path = QDir(folder).filePath(VideoMessage::fileName(randomBytes(4)));
        auto recorded = std::make_shared<AirCircleRecorder::Recorded>(std::move(taken));
        auto* const writing = new QFutureWatcher<CircleWritten>(form);
        QObject::connect(writing, &QFutureWatcher<CircleWritten>::finished, form,
                         [self, writing, path, toPreview, write] {
                             const CircleWritten written = writing->result();
                             writing->deleteLater();
                             GenericChatForm* const owner = self.data();
                             if (!owner || owner->circleWrites != write) {
                                 QFile::remove(path);
                                 return;
                             }
                             if (written.outcome != AirCircleEncoder::Outcome::Written) {
                                 owner->dropCirclePreview();
                                 AirToast::post(owner, AirStrings::text(Words::CircleFailed));
                                 return;
                             }
                             if (!toPreview) {
                                 owner->sendCircle(path, written.tag);
                                 return;
                             }
                             owner->circlePreviewPath = path;
                             owner->circlePreviewTag = written.tag;
                             owner->composer->setRecordingTime(
                                 VideoMessage::readTag(written.tag).durationMs, 1.0);
                             if (owner->circleRecording) {
                                 owner->circleRecording->setPreview(path);
                                 owner->circleRecording->setStage(AirCircleRecording::Stage::Preview);
                             }
                         });
        writing->setFuture(QtConcurrent::run([recorded, path]() {
            CircleWritten written;
            written.outcome = AirCircleEncoder::write(recorded->video, recorded->samples,
                                                      recorded->sampleRate, path);
            // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 8): a circle is media and is cleaned as any; the
            // encoder writes no place, no device and no date, so this changes nothing unless the encoder does.
            if (written.outcome == AirCircleEncoder::Outcome::Written && !Air::MediaClean::cleanFile(path)) {
                QFile::remove(path);
                written.outcome = AirCircleEncoder::Outcome::Failed;
            }
            if (written.outcome == AirCircleEncoder::Outcome::Written) {
                // The tag says the length the file says, so the tail of a group's BEGIN made
                // from the file (Air::BeginTail::ofFile) says the same (docs/LARGE-FILES.md 11.3).
                const qint64 length = Air::videoLengthMs(path);
                written.tag =
                    VideoMessage::writeTag(length, VideoMessage::sidePx,
                                           randomBytes(VideoMessage::randomBytes));
                if (written.tag.isEmpty()) {
                    QFile::remove(path);
                    written.outcome = AirCircleEncoder::Outcome::Failed;
                }
            }
            return written;
        }));
    });
}

void GenericChatForm::sendCirclePreview()
{
    if (!circleInPreview || circlePreviewPath.isEmpty()) {
        // Still being written: Send waits for it.
        return;
    }
    if (!canSendRecordingNow()) {
        // It cannot go now: it waits with Send, as a message does. KHANDAQ (MED-19, 13.12.2026):
        // a group where nobody would get it yet takes it into its queue (canSendRecordingNow).
        return;
    }
    const QString refusal = voiceRefusal();
    if (!refusal.isEmpty()) {
        AirToast::post(this, refusal);
        return;
    }
    const QString path = circlePreviewPath;
    const QByteArray tag = circlePreviewTag;
    circlePreviewPath.clear();
    circlePreviewTag.clear();
    circleInPreview = false;
    composer->setRecordingStage(AirComposer::RecordingStage::None);
    closeCircleRecording();
    sendCircle(path, tag);
}

void GenericChatForm::dropCirclePreview()
{
    ++circleWrites;
    if (!circlePreviewPath.isEmpty()) {
        // Nothing of a circle stays but what was sent (section 6). KHANDAQ (13.12.2026): the
        // player lets go of the file first; Windows removes no file that is open, and the preview
        // stayed. A read it cancelled may hold it a moment yet: the removal is tried again, off
        // this thread.
        AirCirclePlayer::instance().release(circlePreviewPath);
        const QString warning =
            QStringLiteral("dropCirclePreview: could not delete the preview of a circle");
        Air::removeHeldFile(circlePreviewPath, warning);
    }
    circlePreviewPath.clear();
    circlePreviewTag.clear();
    circleInPreview = false;
    closeCircleRecording();
    if (!AirVoiceRecorder::instance().isRecordingFor(this)) {
        composer->setRecordingStage(AirComposer::RecordingStage::None);
    }
}

void GenericChatForm::closeCircleRecording()
{
    if (circleRecording) {
        // Its preview stops now, not when the widget goes.
        circleRecording->setPreview(QString());
        circleRecording->hide();
        circleRecording->deleteLater();
        circleRecording = nullptr;
    }
    if (!circleInPreview && !AirVoiceRecorder::instance().isRecordingFor(this)
        && !AirCircleRecorder::instance().isRecordingFor(this)) {
        composer->setRecordingStage(AirComposer::RecordingStage::None);
    }
}

void GenericChatForm::explainCircleAccess()
{
    AirDialog::confirm(this, AirStrings::text(Words::VideoMessage),
                       AirStrings::text(Words::CircleAccess),
                       AirStrings::text(Words::CallOpenSettings), AirDialog::Verb::Ink, [] {
                           using MediaAccess::Device;
                           using MediaAccess::State;
                           MediaAccess::openSettings(
                               MediaAccess::state(Device::Camera) == State::Denied
                                   ? Device::Camera
                                   : Device::Microphone);
                       });
}
