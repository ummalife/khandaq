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

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/chatlog/airbubble.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airplaybackspeed.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/model/air/airvoiceseek.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "test/widget/openfiles.h"

#include <QAccessible>
#include <QApplication>
#include <QElapsedTimer>
#include <QGraphicsProxyWidget>
#include <QGraphicsScene>
#include <QGraphicsView>
#include <QImage>
#include <QLabel>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <limits>
#include <memory>
#include <set>
#include <vector>

using AirTokens::Color;

/** An output that takes the sound and plays none of it: the tests use no speaker. */
class SilentSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    SilentSink()
    {
        ++alive;
    }
    ~SilentSink() override
    {
        --alive;
    }

    void playAudioBuffer(const int16_t* data, int samples, unsigned channels, int) const override
    {
        // KHANDAQ (media speed, 30.11.2026): what one channel would have sounded, to be checked.
        if (data && samples > 0 && channels == 1) {
            if (heardFromMs < 0 && !heardOf.isEmpty()) {
                heardFromMs = AirVoicePlayer::instance().positionMs(heardOf);
            }
            heard.insert(heard.end(), data, data + samples);
        }
    }
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    SIGNAL_IMPL(SilentSink, finishedPlaying, void)
    SIGNAL_IMPL(SilentSink, invalidated, void)

    /** How many there are: the player holds one while a note plays, none once it is silenced. */
    static int alive;
    /** The sound handed to any of them, one channel, in its order. */
    static std::vector<int16_t> heard;

    /**
     * KHANDAQ (media speed, 02.12.2026): forgets what was heard and waits for the next sound of
     * the note at path, to tell where it starts from.
     */
    static void listenTo(const QString& path)
    {
        heard.clear();
        heardOf = path;
        heardFromMs = -1;
    }
    static QString heardOf;
    /**
     * Where the note stood as the first sound after listenTo was handed: the place that sound
     * plays from, read the moment it is handed and not later by the clock; -1 before.
     */
    static qint64 heardFromMs;
};

int SilentSink::alive = 0;
std::vector<int16_t> SilentSink::heard;
QString SilentSink::heardOf;
qint64 SilentSink::heardFromMs = -1;

class SilentAudio : public IAudioControl
{
public:
    ~SilentAudio() override;

    void setOutputVolume(qreal) override {}
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return true;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>(new SilentSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new SilentSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
};

SilentAudio::~SilentAudio() = default;

namespace {

/** The half of the knob held that the track of the knob keeps off each edge of the wave. */
constexpr qreal knobInset = Air::VoiceSeek::heldKnobPx / 2.0;

/** Puts the player back as the other tests find it: nothing plays, through no output, at 1x. */
struct PlayerReset
{
    ~PlayerReset()
    {
        AirVoicePlayer::instance().stop();
        AirVoicePlayer::instance().setAudio(nullptr);
        AirVoicePlayer::instance().setSpeed(Air::PlaybackSpeed::normal);
    }
};

/**
 * KHANDAQ (27.12.2026): while it lives every read of a sound waits microseconds after each packet
 * (AirVoiceDecoder::setPacketLingerForTest); none once it goes.
 */
struct PacketLinger
{
    explicit PacketLinger(int microseconds)
    {
        AirVoiceDecoder::setPacketLingerForTest(microseconds);
    }
    ~PacketLinger()
    {
        AirVoiceDecoder::setPacketLingerForTest(0);
    }
};

AirVoiceWave* waveOf(AirVoiceNote& note)
{
    return note.findChild<AirVoiceWave*>();
}

/** The first point from the left of the wave with at least share of the note before it. */
QPoint pointAt(const AirVoiceWave& wave, double share)
{
    const qreal track = wave.width() - 2 * knobInset;
    return QPoint(static_cast<int>(std::ceil(knobInset + share * track)), wave.height() / 2);
}

/** A press, a move with the left button held, or its release, at the point of widget. */
void sendMouse(QWidget* widget, QEvent::Type type, const QPoint& at)
{
    const Qt::MouseButton button = type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
    const Qt::MouseButtons buttons =
        type == QEvent::MouseButtonRelease ? Qt::MouseButtons() : Qt::MouseButtons(Qt::LeftButton);
    QMouseEvent event(type, at, widget->mapToGlobal(at), button, buttons, Qt::NoModifier);
    QApplication::sendEvent(widget, &event);
}

/** The wave drawn on its own, without a window behind it. */
QImage drawnWave(AirVoiceWave& wave)
{
    QImage image(wave.size(), QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    wave.render(&image, QPoint(), QRegion(), QWidget::DrawChildren);
    return image;
}

/** The contrast of two colours as WCAG 2 counts it, from 1 to 21. */
double contrast(QRgb first, QRgb second)
{
    const auto luminance = [](QRgb colour) -> double {
        const auto linear = [](int channel) -> double {
            const double value = channel / 255.0;
            return value <= 0.03928 ? value / 12.92 : std::pow((value + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * linear(qRed(colour)) + 0.7152 * linear(qGreen(colour))
               + 0.0722 * linear(qBlue(colour));
    };
    const double one = luminance(first);
    const double other = luminance(second);
    return (qMax(one, other) + 0.05) / (qMin(one, other) + 0.05);
}

AirButton* buttonOf(QWidget* parent, const char* name)
{
    return parent->findChild<AirButton*>(QLatin1String(name));
}

AirPlayButton* playButtonOf(AirVoiceNote& note)
{
    return note.findChild<AirPlayButton*>(QStringLiteral("voiceListen"));
}

/** The button drawn on its own, without a window behind it. */
QImage drawn(AirPlayButton& button)
{
    button.resize(button.sizeHint());
    QImage image(button.size(), QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    button.render(&image, QPoint(), QRegion(), QWidget::DrawChildren);
    return image;
}

bool isColour(const QImage& image, int x, int y, Color colour)
{
    return QColor(image.pixel(x, y)).rgb() == AirStyle::instance().color(colour).rgb();
}

/** The buttons of the band that would show with it, by their object names. */
QStringList shownButtons(AirCallBand& band)
{
    QStringList names;
    for (AirButton* const button : band.findChildren<AirButton*>()) {
        if (button->isVisibleTo(&band)) {
            names.append(button->objectName());
        }
    }
    names.sort();
    return names;
}

/** Seconds of a tone, one channel at 48 kHz. */
std::vector<int16_t> toneOf(int seconds)
{
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> samples(static_cast<size_t>(48000 * seconds));
    for (size_t index = 0; index < samples.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        samples[index] = static_cast<int16_t>(8000.0 * std::sin(phase));
    }
    return samples;
}

/**
 * KHANDAQ (13.12.2026): the time, on since, at which the file at path is no more open, polled
 * every 5 ms; past twice limitMs it is given up, and that time is said.
 */
qint64 letGoOf(const QString& path, const QElapsedTimer& since, qint64 limitMs)
{
    while (openHere(path) && since.elapsed() < 2 * limitMs) {
        QTest::qWait(5);
    }
    return since.elapsed();
}

/** KHANDAQ (media speed, 30.11.2026): seconds of a tone that rises 40 Hz a second from 200 Hz. */
std::vector<int16_t> chirpOf(int seconds)
{
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> samples(static_cast<size_t>(48000 * seconds));
    for (size_t index = 0; index < samples.size(); ++index) {
        const double time = static_cast<double>(index) / 48000.0;
        const double phase = 2.0 * pi * (200.0 * time + 20.0 * time * time);
        samples[index] = static_cast<int16_t>(8000.0 * std::sin(phase));
    }
    return samples;
}

/**
 * KHANDAQ (media speed, 02.12.2026): how late a test reads what a press did, on purpose: a busy
 * machine reads that late, and what is checked may not depend on it.
 */
constexpr int lateMs = 300;

/** The pitch of the chirp at ms of it. */
double chirpHertzAt(qint64 ms)
{
    return 200.0 + 40.0 * static_cast<double>(ms) / 1000.0;
}

/** The frequency of a tenth of a second of sound at 48 kHz from from, by its rising crossings. */
double hertzOf(const std::vector<int16_t>& sound, size_t from)
{
    const size_t count = 4800;
    int crossings = 0;
    for (size_t index = from + 1; index < from + count && index < sound.size(); ++index) {
        if (sound[index - 1] < 0 && sound[index] >= 0) {
            ++crossings;
        }
    }
    return crossings * 48000.0 / static_cast<double>(count);
}

AirButton* speedButtonOf(AirVoiceNote& note)
{
    return note.findChild<AirButton*>(QStringLiteral("voiceSpeed"));
}

QStringList shownTexts(QWidget& widget)
{
    QStringList texts;
    for (QLabel* const label : widget.findChildren<QLabel*>()) {
        if (label->isVisibleTo(&widget) && !label->text().isEmpty()) {
            texts.append(label->text());
        }
    }
    return texts;
}

} // namespace

class TestAirMediaParts : public QObject
{
    Q_OBJECT
private slots:
    void theBarStaysBetweenEmptyAndFull();
    void aClickOnTheWaveMovesTheNoteFromTheStartEdge();
    void theKnobStandsWhereTheNoteIsInTheColourOfThePartPlayed();
    void theKnobStandsOutOnEveryGroundOfANoteInBothThemes();
    void draggingTheKnobShowsItsTimeAndAPausedNoteStaysThere();
    void theArrowsMoveTheNoteByFiveSeconds();
    void aNoteThatIsNotHereDoesNotMove();
    void aScreenReaderHearsWhereTheKnobStandsOfTheLength();
    void inATranscriptTheWaveTakesThePointer();
    void theKnobGoesWithTheSoundAndANoteThatPlaysPlaysOnFromTheKnob();
    void theSpeedGoesOnFromWhereTheNoteIsAndTheNoteMovesAtIt();
    void aNoteThatStopsLetsGoOfItsFileAndPlaysAgain();
    void aLongNoteLetGoWhileItIsReadWaitsForNoneOfIt();
    void anAudioFilePlaysInItsEntryFromAnyPoint();
    void anAudioFileSaysItsNameAndWhereItIsOfItsLength();
    void aNoteThatIsNotHereShowsItsSizeAndWaits();
    void aNoteThatCanBeFetchedIsAskedForByListen();
    void aNoteThatIsHereShowsItsLength();
    void thePlayButtonIsADiscWithATriangleOrTwoBars();
    void inABubbleANoteAndABarTakeItsInks();
    void eachPhaseOfACallHasItsOwnButtons();
    void theBandSaysTheStateInWords();
    void theButtonsOfTheBandAskForTheirActions();
};

void TestAirMediaParts::theBarStaysBetweenEmptyAndFull()
{
    AirProgressBar bar;
    bar.setProgress(0.4);
    QCOMPARE(bar.progress(), 0.4);
    bar.setProgress(1.7);
    QCOMPARE(bar.progress(), 1.0);
    bar.setProgress(-1);
    QCOMPARE(bar.progress(), 0.0);
    bar.setProgress(std::numeric_limits<double>::quiet_NaN());
    QCOMPARE(bar.progress(), 0.0);
}

void TestAirMediaParts::aClickOnTheWaveMovesTheNoteFromTheStartEdge()
{
    // KHANDAQ (voice knob, 29.11.2026): the track of the knob, 200 px, keeps 9 px off each edge.
    AirVoiceWave wave;
    wave.resize(218, 28);
    QSignalSpy seeks(&wave, &AirVoiceWave::seekRequested);
    QTest::mouseClick(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(59, 14));
    QCOMPARE(seeks.count(), 1);
    QCOMPARE(seeks.takeFirst().at(0).toDouble(), 0.25);
    QCOMPARE(wave.played(), 0.25);

    // In Arabic the note starts at the right edge.
    wave.setLayoutDirection(Qt::RightToLeft);
    QTest::mouseClick(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(59, 14));
    QCOMPARE(seeks.takeFirst().at(0).toDouble(), 0.75);

    // While the pointer holds the wave, the player does not move it.
    QTest::mousePress(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(109, 14));
    wave.setPlayed(0.9);
    QCOMPARE(wave.played(), 0.5);
    QTest::mouseRelease(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(109, 14));
    // The sound moves once, where the drag ends.
    QCOMPARE(seeks.count(), 1);
    QCOMPARE(seeks.takeFirst().at(0).toDouble(), 0.5);
    wave.setPlayed(0.9);
    QCOMPARE(wave.played(), 0.9);

    // A wave that waits takes no clicks.
    wave.setEnabled(false);
    QTest::mouseClick(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(10, 14));
    QCOMPARE(seeks.count(), 0);
}

/** KHANDAQ (voice knob, 29.11.2026): the owner's "a round thing on the line, as in WhatsApp". */
void TestAirMediaParts::theKnobStandsWhereTheNoteIsInTheColourOfThePartPlayed()
{
    // The track of 200 px keeps 9 px off each edge; the bars are 2.59 px wide, 2 px apart.
    AirVoiceWave wave;
    wave.resize(218, 28);
    QCOMPARE(wave.knobDiameter(), 12);

    // Not heard yet: the knob, in ink, stands at the start, and no bar is played.
    QImage image = drawnWave(wave);
    QVERIFY(isColour(image, 4, 14, Color::Ink));
    QCOMPARE(qAlpha(image.pixel(1, 14)), 0);
    QVERIFY(isColour(image, 55, 14, Color::LineStrong));

    // Held, it is 18 px across.
    QTest::mousePress(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(9, 14));
    QCOMPARE(wave.knobDiameter(), 18);
    QVERIFY(isColour(drawnWave(wave), 1, 14, Color::Ink));
    QTest::mouseRelease(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(9, 14));
    QCOMPARE(wave.knobDiameter(), 12);
    QCOMPARE(qAlpha(drawnWave(wave).pixel(1, 14)), 0);

    // Half way: the bars before it are played, those after it not; the knob fills the gap between
    // the two bars under it, 12 px high.
    wave.setPlayed(0.5);
    image = drawnWave(wave);
    QVERIFY(isColour(image, 55, 14, Color::Ink));
    QVERIFY(isColour(image, 147, 14, Color::LineStrong));
    QVERIFY(isColour(image, 108, 14, Color::Ink));
    QVERIFY(isColour(image, 108, 9, Color::Ink));
    QCOMPARE(qAlpha(image.pixel(108, 6)), 0);
    QCOMPARE(qAlpha(image.pixel(108, 3)), 0);
    QTest::mousePress(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(109, 14));
    QVERIFY(isColour(drawnWave(wave), 108, 6, Color::Ink));
    QTest::mouseRelease(&wave, Qt::LeftButton, Qt::NoModifier, QPoint(109, 14));

    // At the end, inside the wave still.
    wave.setPlayed(1);
    image = drawnWave(wave);
    QVERIFY(isColour(image, 213, 14, Color::Ink));
    QCOMPARE(qAlpha(image.pixel(4, 14)), 0);

    // In Arabic the start is the right edge, and the bars are played from it.
    wave.setLayoutDirection(Qt::RightToLeft);
    wave.setPlayed(0);
    image = drawnWave(wave);
    QVERIFY(isColour(image, 213, 14, Color::Ink));
    QCOMPARE(qAlpha(image.pixel(4, 14)), 0);
    wave.setPlayed(0.5);
    image = drawnWave(wave);
    QVERIFY(isColour(image, 161, 14, Color::Ink));
    QVERIFY(isColour(image, 69, 14, Color::LineStrong));

    // A note that waits has a grey knob, as its bars.
    wave.setLayoutDirection(Qt::LeftToRight);
    wave.setPlayed(0);
    wave.setEnabled(false);
    QVERIFY(isColour(drawnWave(wave), 4, 14, Color::Ink3));
}

void TestAirMediaParts::theKnobStandsOutOnEveryGroundOfANoteInBothThemes()
{
    // The knob is ink: on the transcript (surface), a private part, a selected line and the other
    // grounds of the app, at least the 3:1 of WCAG for what is not text, light and dark.
    const QVector<Color> grounds{Color::Surface,     Color::Bg,       Color::Raised,
                                 Color::PrivateSoft, Color::Selected, Color::Sunken};
    const int ink = static_cast<int>(Color::Ink);
    for (const Color ground : grounds) {
        const int under = static_cast<int>(ground);
        QVERIFY2(contrast(AirTokens::lightColors[ink], AirTokens::lightColors[under]) >= 3.0,
                 qPrintable(QStringLiteral("light %1").arg(under)));
        QVERIFY2(contrast(AirTokens::darkColors[ink], AirTokens::darkColors[under]) >= 3.0,
                 qPrintable(QStringLiteral("dark %1").arg(under)));
    }
    // KHANDAQ (#102): in a bubble it is the ink of that, on its fill at rest and selected.
    for (const AirBubble::Fill fill : {AirBubble::Fill::Own, AirBubble::Fill::Other,
                                       AirBubble::Fill::Mention, AirBubble::Fill::Private}) {
        const AirBubble::Inks inks = AirBubble::inksOf(fill);
        const int knob = static_cast<int>(inks.ink);
        for (const Color ground : {inks.fill, inks.selected}) {
            const int under = static_cast<int>(ground);
            QVERIFY2(contrast(AirTokens::lightColors[knob], AirTokens::lightColors[under]) >= 3.0,
                     qPrintable(QStringLiteral("light bubble %1").arg(under)));
            QVERIFY2(contrast(AirTokens::darkColors[knob], AirTokens::darkColors[under]) >= 3.0,
                     qPrintable(QStringLiteral("dark bubble %1").arg(under)));
        }
    }
}

void TestAirMediaParts::draggingTheKnobShowsItsTimeAndAPausedNoteStaysThere()
{
    PlayerReset reset;
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    const QString path = QStringLiteral("/nowhere/voice_knob1.file.m4a");
    AirVoiceNote note;
    note.setNote(path, 40000, true, QStringLiteral("38 KB"));
    note.resize(400, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    QVERIFY(wave);
    QVERIFY(wave->width() > 100);
    QCOMPARE(wave->played(), 0.0);
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:40")));

    // The press takes the knob there and the time says where it is of the length: 0.31 of 40 s
    // is 0:12. KHANDAQ (media seek, 30.11.2026): "0:12 / 0:40", as the owner asked.
    sendMouse(wave, QEvent::MouseButtonPress, pointAt(*wave, 0.31));
    QVERIFY(note.isSeeking());
    QCOMPARE(wave->knobDiameter(), 18);
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:12 / 0:40")));
    // The arrows leave a knob the pointer holds.
    QTest::keyClick(wave, Qt::Key_Right);
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:12 / 0:40")));
    QCOMPARE(player.positionMs(path), qint64{0});
    // It follows the pointer; the note does not move before the knob is let go.
    sendMouse(wave, QEvent::MouseMove, pointAt(*wave, 0.5));
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:20 / 0:40")));
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), qint64{0});

    // Let go: the note did not play, so it stands there, paused, and the time says where.
    sendMouse(wave, QEvent::MouseButtonRelease, pointAt(*wave, 0.5));
    QVERIFY(!note.isSeeking());
    QCOMPARE(wave->knobDiameter(), 12);
    QVERIFY(!player.isPlaying(path));
    const qint64 position = Air::VoiceSeek::positionAt(wave->played(), 40000);
    QVERIFY(position >= 20000 && position < 21000);
    QCOMPARE(player.positionMs(path), position);
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:20 / 0:40")));
    // Begun, it shows its speed beside the time.
    AirButton* const speed = speedButtonOf(note);
    QVERIFY(speed && speed->isVisibleTo(&note));
    QCOMPARE(speed->text(), QStringLiteral("1x"));

    // A click jumps there, and the note stays paused.
    QTest::mouseClick(wave, Qt::LeftButton, Qt::NoModifier, pointAt(*wave, 0.75));
    QVERIFY(!player.isPlaying(path));
    QVERIFY(player.positionMs(path) >= 30000 && player.positionMs(path) < 31000);
    QCOMPARE(wave->played(), Air::VoiceSeek::shareOf(player.positionMs(path), 40000));
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:30 / 0:40")));
    // Back at its start it says its length again, and the speed goes until it starts.
    AirVoicePlayer::instance().stop();
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:40")));
    QVERIFY(!speed->isVisibleTo(&note));
}

void TestAirMediaParts::theArrowsMoveTheNoteByFiveSeconds()
{
    PlayerReset reset;
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    const QString path = QStringLiteral("/nowhere/voice_knob2.file.m4a");
    AirVoiceNote note;
    note.setNote(path, 40000, true, QStringLiteral("38 KB"));
    note.resize(400, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(wave && listen);
    // Tab brings the focus to it; a click leaves the focus where it was, as on the play button.
    QCOMPARE(wave->focusPolicy(), Qt::TabFocus);

    QTest::keyClick(wave, Qt::Key_Right);
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), qint64{5000});
    QCOMPARE(wave->played(), 0.125);
    QTest::keyClick(wave, Qt::Key_Right);
    QCOMPARE(player.positionMs(path), qint64{10000});
    QTest::keyClick(wave, Qt::Key_Left);
    QCOMPARE(player.positionMs(path), qint64{5000});
    QTest::keyClick(wave, Qt::Key_Left);
    QTest::keyClick(wave, Qt::Key_Left);
    QCOMPARE(player.positionMs(path), qint64{0});

    // The arrows of the keypad, and those of a Mac, carry its modifier; with another one an arrow
    // is not for the note, nor are Up and Down.
    QTest::keyClick(wave, Qt::Key_Right, Qt::KeypadModifier);
    QCOMPARE(player.positionMs(path), qint64{5000});
    QTest::keyClick(wave, Qt::Key_Right, Qt::ShiftModifier);
    QTest::keyClick(wave, Qt::Key_Up);
    QTest::keyClick(wave, Qt::Key_Down);
    QCOMPARE(player.positionMs(path), qint64{5000});

    // With the focus on the play button they move the note as well, and on its speed.
    QTest::keyClick(listen, Qt::Key_Right);
    QCOMPARE(player.positionMs(path), qint64{10000});
    AirButton* const speed = speedButtonOf(note);
    QVERIFY(speed);
    QTest::keyClick(speed, Qt::Key_Left);
    QCOMPARE(player.positionMs(path), qint64{5000});
    QTest::keyClick(speed, Qt::Key_Right);
    QCOMPARE(player.positionMs(path), qint64{10000});

    // In Arabic the note runs leftwards, and Left moves it on.
    note.setLayoutDirection(Qt::RightToLeft);
    QTest::keyClick(wave, Qt::Key_Left);
    QCOMPARE(player.positionMs(path), qint64{15000});
    QTest::keyClick(listen, Qt::Key_Right);
    QCOMPARE(player.positionMs(path), qint64{10000});

    // Never past the end.
    note.setLayoutDirection(Qt::LeftToRight);
    for (int press = 0; press < 7; ++press) {
        QTest::keyClick(wave, Qt::Key_Right);
    }
    QCOMPARE(player.positionMs(path), qint64{40000});
    QCOMPARE(wave->played(), 1.0);

    // A note whose length is not known yet has no time to step through: the arrow is not taken.
    AirVoiceWave lone;
    lone.resize(218, 28);
    QSignalSpy seeks(&lone, &AirVoiceWave::seekRequested);
    QVERIFY(!lone.takeArrow(Qt::Key_Right, Qt::NoModifier));
    QCOMPARE(seeks.count(), 0);
    lone.setLength(40000);
    QVERIFY(lone.takeArrow(Qt::Key_Right, Qt::NoModifier));
    QCOMPARE(seeks.count(), 1);
    QCOMPARE(seeks.takeFirst().at(0).toDouble(), 0.125);
}

void TestAirMediaParts::aNoteThatIsNotHereDoesNotMove()
{
    PlayerReset reset;
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    const QString path = QStringLiteral("/nowhere/voice_knob3.file.m4a");
    AirVoiceNote note;
    note.setNote(path, 40000, true, QStringLiteral("38 KB"));
    note.resize(400, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    QVERIFY(wave);
    // A note that goes away under a drag lets the knob go.
    sendMouse(wave, QEvent::MouseButtonPress, pointAt(*wave, 0.5));
    QVERIFY(note.isSeeking());
    note.setNote(path, 40000, false, QStringLiteral("38 KB"));
    QVERIFY(!note.isSeeking());
    QCOMPARE(wave->knobDiameter(), 12);
    wave->setPlayed(0);
    QSignalSpy seeks(wave, &AirVoiceWave::seekRequested);
    // Over its wave the pointer is the plain one: there is nothing to move.
    QVERIFY(!wave->testAttribute(Qt::WA_SetCursor));
    QCOMPARE(wave->cursor().shape(), Qt::ArrowCursor);

    sendMouse(wave, QEvent::MouseButtonPress, pointAt(*wave, 0.5));
    QVERIFY(!note.isSeeking());
    sendMouse(wave, QEvent::MouseMove, pointAt(*wave, 0.7));
    sendMouse(wave, QEvent::MouseButtonRelease, pointAt(*wave, 0.7));
    QTest::keyClick(wave, Qt::Key_Right);
    QTest::keyClick(playButtonOf(note), Qt::Key_Right);
    QCOMPARE(seeks.count(), 0);
    QCOMPARE(wave->played(), 0.0);
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), qint64{0});

    // Once it is here, the pointer over the wave says it moves.
    note.setNote(path, 40000, true, QStringLiteral("38 KB"));
    QVERIFY(wave->testAttribute(Qt::WA_SetCursor));
    QCOMPARE(wave->cursor().shape(), Qt::PointingHandCursor);
}

void TestAirMediaParts::aScreenReaderHearsWhereTheKnobStandsOfTheLength()
{
    PlayerReset reset;
    const QString path = QStringLiteral("/nowhere/voice_knob4.file.m4a");
    AirVoiceNote note;
    note.setNote(path, 40000, true, QStringLiteral("38 KB"));
    note.resize(400, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    QVERIFY(wave);
    QAccessibleInterface* const spoken = QAccessible::queryAccessibleInterface(wave);
    QVERIFY(spoken);
    QCOMPARE(spoken->role(), QAccessible::Slider);
    QCOMPARE(spoken->text(QAccessible::Name), QStringLiteral("Voice message"));
    QCOMPARE(spoken->text(QAccessible::Value), QStringLiteral("0:00 of 0:40"));
    QAccessibleValueInterface* const value = spoken->valueInterface();
    QVERIFY(value);
    QCOMPARE(value->minimumValue().toInt(), 0);
    QCOMPARE(value->maximumValue().toInt(), 40);
    QCOMPARE(value->minimumStepSize().toInt(), 5);
    QCOMPARE(value->currentValue().toInt(), 0);

    // A screen reader moves the note as the arrows do.
    value->setCurrentValue(12);
    QCOMPARE(AirVoicePlayer::instance().positionMs(path), qint64{12000});
    QCOMPARE(value->currentValue().toInt(), 12);
    QCOMPARE(spoken->text(QAccessible::Value), QStringLiteral("0:12 of 0:40"));
    QTest::keyClick(wave, Qt::Key_Right);
    QCOMPARE(spoken->text(QAccessible::Value), QStringLiteral("0:17 of 0:40"));

    // While the length is not known there is nothing to say of where it stands.
    note.setNote(QStringLiteral("/nowhere/voice_knob5.file.m4a"), -1, true,
                 QStringLiteral("38 KB"));
    QCOMPARE(spoken->text(QAccessible::Value), QString());
}

/**
 * In the transcript a note sits in a graphics view, which hands the pointer to the wave: the
 * pointer of what moves shows over it, and the knob follows a drag to its release.
 */
void TestAirMediaParts::inATranscriptTheWaveTakesThePointer()
{
    PlayerReset reset;
    const QString path = QStringLiteral("/nowhere/voice_knob6.file.m4a");
    QGraphicsScene scene;
    QGraphicsView view(&scene);
    auto* const note = new AirVoiceNote;
    note->setNote(path, 40000, true, QStringLiteral("38 KB"));
    note->resize(400, 40);
    QGraphicsProxyWidget* const proxy = scene.addWidget(note);
    view.resize(480, 120);
    view.show();
    QVERIFY(QTest::qWaitForWindowExposed(&view));
    AirVoiceWave* const wave = waveOf(*note);
    QVERIFY(wave);
    const auto inView = [&](double share) -> QPoint {
        const QPoint inNote = wave->mapTo(note, pointAt(*wave, share));
        return view.mapFromScene(proxy->mapToScene(QPointF(inNote)));
    };

    QTest::mouseMove(view.viewport(), inView(0.5));
    QTRY_COMPARE(view.viewport()->cursor().shape(), Qt::PointingHandCursor);

    sendMouse(view.viewport(), QEvent::MouseButtonPress, inView(0.25));
    QVERIFY(note->isSeeking());
    sendMouse(view.viewport(), QEvent::MouseMove, inView(0.6));
    QVERIFY(note->isSeeking());
    QVERIFY(qAbs(wave->played() - 0.6) < 0.01);
    sendMouse(view.viewport(), QEvent::MouseButtonRelease, inView(0.6));
    QVERIFY(!note->isSeeking());
    QVERIFY(!AirVoicePlayer::instance().isPlaying(path));
    QCOMPARE(AirVoicePlayer::instance().positionMs(path),
             Air::VoiceSeek::positionAt(wave->played(), 40000));
}

/** Plays a note made here through an output that plays nothing; skipped where FFmpeg cannot. */
void TestAirMediaParts::theKnobGoesWithTheSoundAndANoteThatPlaysPlaysOnFromTheKnob()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("voice_6b0dadb1.file.m4a"));
    // Twelve seconds of a tone.
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> samples(48000 * 12);
    for (size_t index = 0; index < samples.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        samples[index] = static_cast<int16_t>(8000.0 * std::sin(phase));
    }
    QVERIFY(AirVoiceEncoder::encode(samples, 48000, path));
    // The player reads it as this does: a note it could not read would go to the system's player.
    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(path, &pcm));
    QVERIFY(pcm.lengthMs() > 11000);

    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);
    AirVoiceNote note;
    note.setNote(path, -1, true, QStringLiteral("94 KB"));
    note.resize(400, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(wave && listen);

    QTest::mouseClick(listen, Qt::LeftButton);
    QTRY_VERIFY(player.lengthMs(path) > 0);
    QVERIFY(player.isPlaying(path));
    const qint64 length = player.lengthMs(path);
    QCOMPARE(wave->length(), length);

    // The knob goes with the sound at every frame, not only at each tick of the player (200 ms).
    std::set<double> shares;
    for (int sample = 0; sample < 10; ++sample) {
        QTest::qWait(25);
        shares.insert(wave->played());
    }
    QVERIFY2(shares.size() >= 5, qPrintable(QString::number(shares.size())));

    // Held, the knob stays under the pointer while the sound goes on; let go, the note plays on
    // from there.
    sendMouse(wave, QEvent::MouseButtonPress, pointAt(*wave, 0.5));
    const double pressed = wave->played();
    QTest::qWait(80);
    QCOMPARE(wave->played(), pressed);
    QVERIFY(player.isPlaying(path));
    sendMouse(wave, QEvent::MouseButtonRelease, pointAt(*wave, 0.5));
    QVERIFY(player.isPlaying(path));
    const qint64 from = Air::VoiceSeek::positionAt(pressed, length);
    QVERIFY(player.positionMs(path) >= from && player.positionMs(path) < from + 1000);

    // An arrow moves it by 5 s, and it plays on.
    const qint64 before = player.positionMs(path);
    QTest::keyClick(wave, Qt::Key_Left);
    QVERIFY(player.isPlaying(path));
    QVERIFY(player.positionMs(path) <= before - 4000 && player.positionMs(path) > before - 6000);

    // Paused, a click leaves it paused where it was put, and Listen plays from there.
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(!player.isPlaying(path));
    QTest::mouseClick(wave, Qt::LeftButton, Qt::NoModifier, pointAt(*wave, 0.25));
    QVERIFY(!player.isPlaying(path));
    const qint64 placed = Air::VoiceSeek::positionAt(wave->played(), length);
    QCOMPARE(player.positionMs(path), placed);
    QTest::qWait(60);
    QCOMPARE(player.positionMs(path), placed);
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(player.isPlaying(path));
    QVERIFY(player.positionMs(path) >= placed && player.positionMs(path) < placed + 1000);

    // The player puts a note that plays where it is told, paused, with its output silenced.
    QCOMPARE(SilentSink::alive, 1);
    player.place(path, 2000);
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), qint64{2000});
    QCOMPARE(SilentSink::alive, 0);
    QCOMPARE(wave->played(), Air::VoiceSeek::shareOf(2000, length));
    // Never past either end of the note.
    player.place(path, length + 5000);
    QCOMPARE(player.positionMs(path), length);
    player.place(path, -300);
    QCOMPARE(player.positionMs(path), qint64{0});

    // A note put somewhere while it is read from the disk stays there, paused, once it is read.
    player.place(QStringLiteral("/nowhere/voice_other.file.m4a"), 0);
    player.seek(path, 0.9);
    QVERIFY(player.isPlaying(path));
    QCOMPARE(player.lengthMs(path), qint64{-1});
    player.place(path, 2000);
    QTRY_VERIFY(player.lengthMs(path) > 0);
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), qint64{2000});
    QCOMPARE(SilentSink::alive, 0);
}

/**
 * KHANDAQ (media speed, 30.11.2026): a press on the speed goes 1x, 1.25x, 1.5x, 2x and back; the
 * note goes on from where it is, with no jump and no start again, and moves at the speed.
 */
void TestAirMediaParts::theSpeedGoesOnFromWhereTheNoteIsAndTheNoteMovesAtIt()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("voice_5beed001.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(chirpOf(20), 48000, path));

    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);
    QSignalSpy kept(&player, &AirVoicePlayer::speedChanged);
    AirVoiceNote note;
    note.setNote(path, -1, true, QStringLiteral("160 KB"));
    note.resize(480, 40);
    note.show();
    AirPlayButton* const listen = playButtonOf(note);
    AirButton* const speed = speedButtonOf(note);
    QVERIFY(listen && speed);
    // Before it starts there is no speed to change.
    QVERIFY(!speed->isVisibleTo(&note));
    QCOMPARE(speed->toolTip(), QStringLiteral("Playback speed"));
    QCOMPARE(speed->accessibleName(), QStringLiteral("Playback speed"));

    QTest::mouseClick(listen, Qt::LeftButton);
    QTRY_VERIFY(player.lengthMs(path) > 0);
    QVERIFY(player.isPlaying(path));
    QVERIFY(speed->isVisibleTo(&note));
    QCOMPARE(speed->text(), QStringLiteral("1x"));
    // The button keeps the width of its widest words: a press does not move the wave.
    const int width = speed->minimumWidth();
    QVERIFY(width >= speed->sizeHint().width());

    player.place(path, 6000);
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(player.isPlaying(path));
    // It has played a while at 1x before the first press: a new speed counted from its start
    // would jump.
    QTest::qWait(800);
    const QStringList expected{QStringLiteral("1.25x"), QStringLiteral("1.5x"),
                               QStringLiteral("2x"), QStringLiteral("1x")};
    const QList<int> percents{125, 150, 200, 100};
    int was = 100;
    for (int press = 0; press < expected.size(); ++press) {
        // Started before the first reading and read after the last: it spans all the note moved.
        QElapsedTimer during;
        during.start();
        const qint64 before = player.positionMs(path);
        QTest::mouseClick(speed, Qt::LeftButton);
        const qint64 after = player.positionMs(path);
        // While the press is handled the note plays on, at most at the faster of the two speeds:
        // under Wine and a busy machine that is a tenth of a second and more.
        const qint64 played = during.elapsed() * qMax(was, percents.at(press)) / 100 + 20;
        was = percents.at(press);
        QCOMPARE(player.speed(), percents.at(press));
        QCOMPARE(speed->text(), expected.at(press));
        QCOMPARE(speed->minimumWidth(), width);
        QVERIFY(player.isPlaying(path));
        // No jump and no start again: it goes on where it was.
        QVERIFY2(after >= before && after <= before + played,
                 qPrintable(QStringLiteral("%1 then %2, at most %3 on")
                                .arg(before)
                                .arg(after)
                                .arg(played)));
        QCOMPARE(kept.count(), press + 1);
        QCOMPARE(kept.at(press).at(0).toInt(), percents.at(press));
    }

    // At 2x the note moves twice as fast as the clock, and so does its sound, at its pitch: what
    // the output is handed a second after the press is the chirp two seconds on, not one, and not
    // an octave up.
    QTest::mouseClick(speed, Qt::LeftButton);
    QTest::mouseClick(speed, Qt::LeftButton);
    const qint64 pressedAt = player.positionMs(path);
    SilentSink::listenTo(path);
    QTest::mouseClick(speed, Qt::LeftButton);
    QCOMPARE(player.speed(), 200);
    // KHANDAQ (media speed, 02.12.2026): the sound handed from the press on is counted from where
    // the note stood as it was handed, not from where the clock has taken it by the time this is
    // read. Read late on purpose, as a busy machine would: nothing below may depend on when.
    QTest::qSleep(lateMs);
    const qint64 from = SilentSink::heardFromMs;
    QVERIFY2(from >= pressedAt,
             qPrintable(QStringLiteral("%1, pressed at %2").arg(from).arg(pressedAt)));
    QVERIFY(SilentSink::heard.size() >= 2 * 48000);
    for (const qint64 outMs : {qint64{250}, qint64{750}, qint64{1250}, qint64{1700}}) {
        const size_t at = static_cast<size_t>((outMs - 50) * 48);
        const double sounded = hertzOf(SilentSink::heard, at);
        const double chirp = chirpHertzAt(from + 2 * outMs);
        QVERIFY2(qAbs(sounded - chirp) <= 15.0,
                 qPrintable(QStringLiteral("%1 ms out: %2 Hz, the chirp at 2x %3 Hz")
                                .arg(outMs)
                                .arg(sounded)
                                .arg(chirp)));
    }
    // How far it moves between two readings, against a clock started before the first and read
    // after the last (at most) and one started after the first and read before the last (at
    // least): however late either reading is, the note moved between the two.
    QElapsedTimer outer;
    outer.start();
    const qint64 start = player.positionMs(path);
    QElapsedTimer inner;
    inner.start();
    QTest::qWait(300);
    const qint64 least = inner.elapsed();
    const qint64 moved = player.positionMs(path) - start;
    const qint64 most = outer.elapsed();
    QVERIFY2(moved >= least * 2 - 120 && moved <= most * 2 + 20,
             qPrintable(QStringLiteral("%1 ms in %2 to %3 ms").arg(moved).arg(least).arg(most)));

    // Paused, a change of speed leaves it paused where it is, and it plays on at it.
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(!player.isPlaying(path));
    const qint64 paused = player.positionMs(path);
    QTest::mouseClick(speed, Qt::LeftButton);
    QCOMPARE(player.speed(), 100);
    QVERIFY(!player.isPlaying(path));
    QCOMPARE(player.positionMs(path), paused);
    // The speed is the app's: a note that starts next starts at it.
    player.setSpeed(125);
    QCOMPARE(speed->text(), QStringLiteral("1.25x"));
    SilentSink::listenTo(path);
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(player.isPlaying(path));
    // It plays on from where it was paused: its first sound is handed from there. Read late on
    // purpose, as above.
    QTest::qSleep(lateMs);
    const qint64 resumed = SilentSink::heardFromMs;
    QVERIFY2(resumed >= paused && resumed < paused + 100,
             qPrintable(QStringLiteral("%1, paused at %2").arg(resumed).arg(paused)));
    // A value that is no speed is the normal one.
    player.setSpeed(175);
    QCOMPARE(player.speed(), 100);
}

/**
 * KHANDAQ (13.12.2026): a note that stops lets go of its file, and plays again from its start, from
 * where it is placed or from a seek; one released lets go of it when release returns. The player
 * kept the stream of the last note, and the result of its last read kept it too, open until another
 * note was chosen: Windows removes no file that is open, and a saved note just heard stayed.
 */
void TestAirMediaParts::aNoteThatStopsLetsGoOfItsFileAndPlaysAgain()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("voice_5c0ffee1.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(toneOf(8), 48000, path));
    // A read under way ends before a file is let go: slow where the decoder is emulated (wine).
    constexpr int letGoMs = 20000;
    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);

    player.toggle(path);
    QTRY_VERIFY_WITH_TIMEOUT(player.lengthMs(path) > 0, letGoMs);
    QVERIFY(player.isPlaying(path));
    // While it plays its file is open, which the check sees.
    QVERIFY(openHere(path));
    player.stop();
    QVERIFY(!player.isPlaying(path));
    QTRY_VERIFY_WITH_TIMEOUT(!openHere(path), letGoMs);

    // Played again, from its start.
    player.toggle(path);
    QTRY_VERIFY_WITH_TIMEOUT(player.lengthMs(path) > 0, letGoMs);
    QVERIFY(player.isPlaying(path));
    QTRY_VERIFY(player.positionMs(path) > 0);
    QVERIFY(player.positionMs(path) < 3000);
    player.stop();
    QTRY_VERIFY_WITH_TIMEOUT(!openHere(path), letGoMs);

    // Placed after a stop, it plays from there.
    player.place(path, 4000);
    QCOMPARE(player.positionMs(path), qint64{4000});
    player.toggle(path);
    QTRY_VERIFY_WITH_TIMEOUT(player.lengthMs(path) > 0, letGoMs);
    QVERIFY(player.isPlaying(path));
    QVERIFY(player.positionMs(path) >= 4000);
    player.stop();

    // A seek after a stop plays from its share.
    player.seek(path, 0.75);
    QTRY_VERIFY_WITH_TIMEOUT(player.lengthMs(path) > 0, letGoMs);
    QVERIFY(player.isPlaying(path));
    QVERIFY2(player.positionMs(path) >= 5500, qPrintable(QString::number(player.positionMs(path))));
    player.stop();
    QTRY_VERIFY_WITH_TIMEOUT(!openHere(path), letGoMs);

    QVERIFY(QFile::remove(path));

    // Stopped while its read is under way: let go as that read ends. KHANDAQ (13.12.2026): a note
    // of two minutes, whose read lasts, and the read seen to hold the file before the stop: right
    // after a play it may not have opened it yet, and "let go" was seen before it held it (the
    // Linux image under load).
    const QString longer = dir.filePath(QStringLiteral("voice_5c0ffee2.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(toneOf(120), 48000, longer));
    for (int round = 0; round < 5; ++round) {
        const QString said = QStringLiteral("round %1").arg(round);
        player.toggle(longer);
        QTRY_VERIFY2_WITH_TIMEOUT(openHere(longer), qPrintable(said), letGoMs);
        player.stop();
        QTRY_VERIFY2_WITH_TIMEOUT(!openHere(longer), qPrintable(said), letGoMs);
    }

    // Released after a play, while its read is under way: when release returns nothing holds the
    // file.
    for (int round = 0; round < 5; ++round) {
        const QString said = QStringLiteral("round %1").arg(round);
        player.toggle(longer);
        QVERIFY(player.isPlaying(longer));
        QTRY_VERIFY2_WITH_TIMEOUT(openHere(longer), qPrintable(said), letGoMs);
        player.release(longer);
        QVERIFY(!player.isPlaying(longer));
        // KHANDAQ (13.12.2026): the read is cancelled and waited for a moment; one that runs longer
        // (an emulated machine under load) lets go of the file as it ends.
        QTRY_VERIFY2_WITH_TIMEOUT(!openHere(longer), qPrintable(said), letGoMs);
    }
    QVERIFY(QFile::remove(longer));
}

/**
 * KHANDAQ (13.12.2026): a long note let go while it is read waits for none of it. A voice note is
 * read whole; release() waited for that read, about a second for a note of 15 minutes, and a note
 * deleted hung the window as long. The read is cancelled at its next packet now, and release()
 * waits for its end a few milliseconds at most. A stop cancels it too.
 * KHANDAQ (27.12.2026): the case needs its fourteen minutes to take over 150 ms to read whole, and
 * a fast computer comes near that (the ten minutes of a circle took 123 to 149 ms on one). 20
 * microseconds after each packet (the fourteen minutes are 39,375 packets of 1,024 samples) make
 * the read last over three quarters of a second at any speed. A cancel still ends it at its next
 * packet, and here only that check ends it: the note's own read is the one to open its file.
 */
void TestAirMediaParts::aLongNoteLetGoWhileItIsReadWaitsForNoneOfIt()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    const PacketLinger linger(20);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("voice_1009ab1e.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(toneOf(14 * 60), 48000, path));
    // Read whole, it takes longer than a deletion may: the case would show no wait otherwise.
    QElapsedTimer whole;
    whole.start();
    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(path, &pcm));
    const qint64 wholeMs = whole.elapsed();
    QVERIFY2(wholeMs > 150, qPrintable(QString::number(wholeMs)));
    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);

    // 100 ms at most, or a thirtieth of the whole read where it takes longer than 3 s (a machine
    // emulated and loaded, whose threads may not run for a while): never the whole of it.
    const qint64 boundMs = qMax<qint64>(100, wholeMs / 30);
    for (int round = 0; round < 3; ++round) {
        player.toggle(path);
        QVERIFY(player.isPlaying(path));
        // Its read is under way: it holds the file (right after the play it may not yet).
        QTRY_VERIFY_WITH_TIMEOUT(openHere(path), 20000);
        QElapsedTimer released;
        released.start();
        player.release(path);
        const qint64 tookMs = released.elapsed();
        const qint64 letGoMs = letGoOf(path, released, wholeMs);
        QVERIFY2(tookMs <= boundMs && letGoMs <= boundMs,
                 qPrintable(QStringLiteral("round %1: release %2 ms, let go at %3 ms, of %4")
                                .arg(round)
                                .arg(tookMs)
                                .arg(letGoMs)
                                .arg(wholeMs)));
    }

    // Stopped while it is read: let go as soon as the read stops, not once the whole note is read.
    player.toggle(path);
    QTRY_VERIFY_WITH_TIMEOUT(openHere(path), 20000);
    QElapsedTimer stopped;
    stopped.start();
    player.stop();
    const qint64 letGoMs = letGoOf(path, stopped, wholeMs);
    QVERIFY2(letGoMs <= boundMs,
             qPrintable(QStringLiteral("%1 ms of %2").arg(letGoMs).arg(wholeMs)));
    QVERIFY(QFile::remove(path));
}

/**
 * KHANDAQ (media seek, 30.11.2026): an audio file plays from the player of voice notes, a piece at
 * a time: a seek past what is read waits there (the pointer busy), with the knob where it was put,
 * and plays from there once the piece is read.
 */
void TestAirMediaParts::anAudioFilePlaysInItsEntryFromAnyPoint()
{
    if (!AirVoiceEncoder::canEncode()
        || !AirVoiceDecoder::canReadAudioFile(QStringLiteral("a.m4a"))) {
        QSKIP("This FFmpeg cannot write or read an M4A file: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("Lecture.m4a"));
    QVERIFY(AirVoiceEncoder::encode(toneOf(60), 48000, path));
    const qint64 probed = AirVoiceDecoder::probeLengthMs(path);
    QVERIFY(qAbs(probed - 60000) < 100);

    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);
    AirVoiceNote note;
    note.setTitle(QStringLiteral("Lecture.m4a"));
    note.setNote(path, probed, true, QStringLiteral("480 KB"));
    note.resize(480, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(wave && listen);
    const QString lengthText = AirStrings::durationText(probed / 1000);
    QVERIFY(shownTexts(note).contains(lengthText));

    // Not started yet, a click prepares it where it was put, paused.
    QTest::mouseClick(wave, Qt::LeftButton, Qt::NoModifier, pointAt(*wave, 0.5));
    QVERIFY(!player.isPlaying(path));
    const qint64 placed = player.positionMs(path);
    QVERIFY(placed >= 30000 && placed < 31000);
    QVERIFY(shownTexts(note).contains(
        QStringLiteral("%1 / %2").arg(AirStrings::durationText(placed / 1000), lengthText)));

    // Listen reads the piece from there and plays it.
    QTest::mouseClick(listen, Qt::LeftButton);
    QVERIFY(player.isPlaying(path));
    QTRY_VERIFY(!player.isWaiting(path));
    QVERIFY(player.positionMs(path) >= placed && player.positionMs(path) < placed + 1000);
    QCOMPARE(SilentSink::alive, 1);
    QCOMPARE(wave->cursor().shape(), Qt::PointingHandCursor);

    // Back to its start, which this piece does not hold: it waits there, and the knob does not
    // jump back to where it was.
    const qint64 start = std::llround(0.05 * static_cast<double>(player.lengthMs(path)));
    QVERIFY(qAbs(start - 3000) <= 5);
    player.seek(path, 0.05);
    QVERIFY(player.isWaiting(path));
    QCOMPARE(wave->cursor().shape(), Qt::BusyCursor);
    QCOMPARE(SilentSink::alive, 0);
    QCOMPARE(player.positionMs(path), start);
    QCOMPARE(wave->played(), Air::VoiceSeek::shareOf(start, player.lengthMs(path)));
    QTRY_VERIFY(!player.isWaiting(path));
    QVERIFY(player.isPlaying(path));
    QVERIFY(player.positionMs(path) >= start && player.positionMs(path) < start + 1000);
    QCOMPARE(wave->cursor().shape(), Qt::PointingHandCursor);

    // Near its end, and it plays to its end and goes back to its start.
    player.seek(path, 0.99);
    QTRY_VERIFY(!player.isWaiting(path));
    QTRY_VERIFY_WITH_TIMEOUT(!player.isPlaying(path), 5000);
    QCOMPARE(player.positionMs(path), qint64{0});
    QVERIFY(qAbs(player.lengthMs(path) - 60000) < 100);
    QVERIFY(shownTexts(note).contains(AirStrings::durationText(player.lengthMs(path) / 1000)));
}

/** KHANDAQ (media seek, 30.11.2026): an audio file is said by its name, not as a voice message. */
void TestAirMediaParts::anAudioFileSaysItsNameAndWhereItIsOfItsLength()
{
    PlayerReset reset;
    AirVoiceNote note;
    note.setTitle(QStringLiteral("talk.m4a"));
    note.setNote(QStringLiteral("/nowhere/talk.m4a"), 195000, true, QStringLiteral("3 MB"));
    note.resize(480, 40);
    note.show();
    AirVoiceWave* const wave = waveOf(note);
    QVERIFY(wave);
    QVERIFY(shownTexts(note).contains(QStringLiteral("3:15")));
    QCOMPARE(note.spokenText(), QStringLiteral("talk.m4a, 3:15"));
    QAccessibleInterface* const spoken = QAccessible::queryAccessibleInterface(wave);
    QVERIFY(spoken);
    QCOMPARE(spoken->text(QAccessible::Name), QStringLiteral("talk.m4a"));

    AirVoicePlayer::instance().place(QStringLiteral("/nowhere/talk.m4a"), 42000);
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:42 / 3:15")));
    QCOMPARE(note.spokenText(), QStringLiteral("talk.m4a, 0:42 / 3:15"));
    // The time keeps the width of its widest, so the wave does not move as it plays.
    QLabel* const time = note.findChild<QLabel*>();
    QVERIFY(time);
    const int widest = time->fontMetrics().horizontalAdvance(QStringLiteral("3:15 / 3:15"));
    QVERIFY(time->minimumWidth() >= widest);

    // A file here whose length is not known yet says so, not 0:00; one not here, its size.
    note.setNote(QStringLiteral("/nowhere/other.m4a"), -1, true, QStringLiteral("3 MB"));
    QVERIFY(shownTexts(note).contains(QStringLiteral("--:--")));
    QVERIFY(!shownTexts(note).contains(QStringLiteral("0:00")));
    note.setNote(QStringLiteral("/nowhere/other.m4a"), -1, false, QStringLiteral("3 MB"));
    QVERIFY(shownTexts(note).contains(QStringLiteral("3 MB")));

    // Without a title it is a voice message again.
    note.setTitle(QString());
    QCOMPARE(spoken->text(QAccessible::Name), QStringLiteral("Voice message"));
}

void TestAirMediaParts::aNoteThatIsNotHereShowsItsSizeAndWaits()
{
    AirVoiceNote note;
    note.setNote(QStringLiteral("/nowhere/voice_1.file.m4a"), -1, false, QStringLiteral("38 KB"));
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(listen);
    QVERIFY(!listen->isEnabled());
    QVERIFY(shownTexts(note).contains(QStringLiteral("38 KB")));
    QCOMPARE(note.spokenText(), QStringLiteral("Voice message, 38 KB"));
}

/** QA live 2026-11-14: Listen on a note that waits for Accept asks for it, with no question where. */
void TestAirMediaParts::aNoteThatCanBeFetchedIsAskedForByListen()
{
    AirVoiceNote note;
    QSignalSpy asked(&note, &AirVoiceNote::listenRequested);
    note.setNote(QString(), -1, false, QStringLiteral("38 KB"), true);
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(listen);
    QVERIFY(listen->isEnabled());
    QCOMPARE(listen->text(), QStringLiteral("Listen"));
    QVERIFY(shownTexts(note).contains(QStringLiteral("38 KB")));
    QTest::mouseClick(listen, Qt::LeftButton);
    QCOMPARE(asked.count(), 1);

    // On its way (accepted, not here yet): the button waits again, and a click asks for nothing.
    note.setNote(QString(), -1, false, QStringLiteral("38 KB"), false);
    QVERIFY(!listen->isEnabled());
    QTest::mouseClick(listen, Qt::LeftButton);
    QCOMPARE(asked.count(), 1);

    // Here: Listen plays it, and asks for nothing.
    note.setNote(QStringLiteral("/nowhere/voice_3.file.m4a"), 42500, true, QStringLiteral("38 KB"), true);
    QVERIFY(listen->isEnabled());
    QCOMPARE(note.spokenText(), QStringLiteral("Voice message, 0:42"));
}

void TestAirMediaParts::aNoteThatIsHereShowsItsLength()
{
    AirVoiceNote note;
    note.setNote(QStringLiteral("/nowhere/voice_2.file.m4a"), 42500, true, QStringLiteral("38 KB"));
    AirPlayButton* const listen = playButtonOf(note);
    QVERIFY(listen);
    QVERIFY(listen->isEnabled());
    QCOMPARE(listen->text(), QStringLiteral("Listen"));
    // QA live 2026-11-14: a play button as in Telegram. The word is not drawn: it is what a screen
    // reader says, and the tooltip.
    QVERIFY(!listen->isPlaying());
    QCOMPARE(listen->toolTip(), QStringLiteral("Listen"));
    QCOMPARE(listen->sizeHint(), QSize(36, 36));
    QVERIFY(shownTexts(note).contains(QStringLiteral("0:42")));
    QCOMPARE(note.spokenText(), QStringLiteral("Voice message, 0:42"));
}

void TestAirMediaParts::thePlayButtonIsADiscWithATriangleOrTwoBars()
{
    AirPlayButton button;
    const QImage play = drawn(button);
    // Outside the disc nothing is drawn; inside it, ink; the triangle in the middle, on-ink.
    QCOMPARE(qAlpha(play.pixel(1, 1)), 0);
    QVERIFY(isColour(play, 18, 5, Color::Ink));
    QVERIFY(isColour(play, 19, 18, Color::OnInk));

    button.setPlaying(true);
    QVERIFY(button.isPlaying());
    const QImage pause = drawn(button);
    // Two bars with ink between them where the triangle was.
    QVERIFY(isColour(pause, 18, 18, Color::Ink));
    QVERIFY(isColour(pause, 14, 18, Color::OnInk));
    QVERIFY(isColour(pause, 22, 18, Color::OnInk));

    // A button that waits is grey: no ink disc.
    button.setPlaying(false);
    button.setEnabled(false);
    QVERIFY(isColour(drawn(button), 18, 5, Color::Sunken));
}

void TestAirMediaParts::inABubbleANoteAndABarTakeItsInks()
{
    // KHANDAQ (01.12.2026, #102): the button is a plate of the bubble with its glyph in the ink,
    // in the meta while it waits; the wave is played in the ink, the rest of it in the meta.
    for (const AirBubble::Fill fill : {AirBubble::Fill::Own, AirBubble::Fill::Other}) {
        const AirBubble::Inks inks = AirBubble::inksOf(fill);
        AirPlayButton button;
        button.setInks(inks.plate, inks.ink, inks.meta);
        const QImage play = drawn(button);
        QCOMPARE(qAlpha(play.pixel(1, 1)), 0);
        QVERIFY(isColour(play, 18, 5, inks.plate));
        QVERIFY(isColour(play, 19, 18, inks.ink));
        button.setEnabled(false);
        const QImage waits = drawn(button);
        QVERIFY(isColour(waits, 18, 5, inks.plate));
        QVERIFY(isColour(waits, 19, 18, inks.meta));

        AirVoiceWave wave;
        wave.resize(218, 28);
        wave.setInks(inks.ink, inks.meta);
        // The knob stands at the start edge, 9 px in.
        QVERIFY(isColour(drawnWave(wave), 9, 14, inks.ink));
        wave.setEnabled(false);
        QVERIFY(isColour(drawnWave(wave), 9, 14, inks.meta));

        AirProgressBar bar;
        bar.resize(100, AirTokens::Size::bar);
        bar.setInks(inks.plate, inks.ink);
        bar.setProgress(0.5);
        QImage line(bar.size(), QImage::Format_ARGB32_Premultiplied);
        line.fill(Qt::transparent);
        bar.render(&line, QPoint(), QRegion(), QWidget::DrawChildren);
        QVERIFY(isColour(line, 25, 3, inks.ink));
        QVERIFY(isColour(line, 75, 3, inks.plate));
    }
}

void TestAirMediaParts::eachPhaseOfACallHasItsOwnButtons()
{
    QWidget parent;
    AirCallBand band(&parent);
    parent.show();
    QVERIFY(band.isHidden());

    band.setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Yusuf"));
    QVERIFY(!band.isHidden());
    QCOMPARE(shownButtons(band),
             (QStringList{QStringLiteral("callAnswer"), QStringLiteral("callDecline")}));
    band.setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Yusuf"), true);
    QCOMPARE(shownButtons(band),
             (QStringList{QStringLiteral("callAnswer"), QStringLiteral("callAnswerVideo"),
                          QStringLiteral("callDecline")}));
    band.setPhase(AirCallBand::Phase::Outgoing, QStringLiteral("Yusuf"));
    QCOMPARE(shownButtons(band), QStringList{QStringLiteral("callEnd")});
    band.setPhase(AirCallBand::Phase::Active, QStringLiteral("Yusuf"));
    QCOMPARE(shownButtons(band),
             (QStringList{QStringLiteral("callEnd"), QStringLiteral("callMicrophone"),
                          QStringLiteral("callSound")}));
    band.setPhase(AirCallBand::Phase::Waiting, QStringLiteral("Yusuf"));
    QCOMPARE(shownButtons(band), QStringList{QStringLiteral("callWaitCancel")});
    band.setPhase(AirCallBand::Phase::None);
    QVERIFY(band.isHidden());
}

void TestAirMediaParts::theBandSaysTheStateInWords()
{
    QWidget parent;
    AirCallBand band(&parent);
    parent.show();
    band.setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Yusuf"));
    QCOMPARE(band.accessibleName(), QStringLiteral("Incoming call"));
    band.setPhase(AirCallBand::Phase::Outgoing, QStringLiteral("Yusuf"));
    QCOMPARE(band.accessibleName(), QStringLiteral("Calling"));

    band.setPhase(AirCallBand::Phase::Active, QStringLiteral("Yusuf"));
    QCOMPARE(band.accessibleName(), QStringLiteral("Call, 0:00"));
    band.setSeconds(252);
    QCOMPARE(band.accessibleName(), QStringLiteral("Call, 4:12"));
    // The switches say what a click does.
    QCOMPARE(buttonOf(&band, "callMicrophone")->text(), QStringLiteral("Mute the microphone"));
    band.setMuted(true, false);
    QCOMPARE(buttonOf(&band, "callMicrophone")->text(), QStringLiteral("Unmute the microphone"));
    QCOMPARE(buttonOf(&band, "callSound")->text(), QStringLiteral("Mute the sound"));
    band.setMuted(true, true);
    QCOMPARE(buttonOf(&band, "callSound")->text(), QStringLiteral("Unmute the sound"));

    // Waiting names the person and says what will happen.
    band.setPhase(AirCallBand::Phase::Waiting, QStringLiteral("Yusuf"));
    QCOMPARE(band.accessibleName(),
             QStringLiteral("Waiting for \u2068Yusuf\u2069 to come online"));
    QVERIFY(shownTexts(band).contains(
        QStringLiteral("The call starts on its own once they are online.")));
    // A new call starts its time from nothing.
    band.setPhase(AirCallBand::Phase::Active, QStringLiteral("Yusuf"));
    QCOMPARE(band.accessibleName(), QStringLiteral("Call, 0:00"));
}

void TestAirMediaParts::theButtonsOfTheBandAskForTheirActions()
{
    QWidget parent;
    AirCallBand band(&parent);
    parent.show();
    QSignalSpy answers(&band, &AirCallBand::answerRequested);
    QSignalSpy declines(&band, &AirCallBand::declineRequested);
    QSignalSpy ends(&band, &AirCallBand::endRequested);
    QSignalSpy microphone(&band, &AirCallBand::microphoneToggled);
    QSignalSpy sound(&band, &AirCallBand::soundToggled);
    QSignalSpy cancels(&band, &AirCallBand::waitCancelled);

    band.setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Yusuf"), true);
    buttonOf(&band, "callAnswer")->click();
    buttonOf(&band, "callAnswerVideo")->click();
    buttonOf(&band, "callDecline")->click();
    QCOMPARE(answers.count(), 2);
    QCOMPARE(answers.at(0).at(0).toBool(), false);
    QCOMPARE(answers.at(1).at(0).toBool(), true);
    QCOMPARE(declines.count(), 1);

    band.setPhase(AirCallBand::Phase::Active, QStringLiteral("Yusuf"));
    buttonOf(&band, "callMicrophone")->click();
    buttonOf(&band, "callSound")->click();
    buttonOf(&band, "callEnd")->click();
    QCOMPARE(microphone.count(), 1);
    QCOMPARE(sound.count(), 1);
    QCOMPARE(ends.count(), 1);

    band.setPhase(AirCallBand::Phase::Waiting, QStringLiteral("Yusuf"));
    buttonOf(&band, "callWaitCancel")->click();
    QCOMPARE(cancels.count(), 1);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirMediaParts test;
    return QTest::qExec(&test, argc, argv);
}

#include "airmediaparts_test.moc"
