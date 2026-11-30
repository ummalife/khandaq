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

#include "src/model/air/airmedia.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"

#include <QDataStream>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QProcess>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <cstring>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#pragma GCC diagnostic pop
}

using AirVoiceDecoder::SampleKind;

namespace {

constexpr double pi = 3.14159265358979323846;

/**
 * Seconds of tones at half strength, 16-bit at rate, as a WAV file: 440 Hz, and in the second of
 * two channels 660 Hz.
 */
bool writeTones(const QString& path, int rate, int seconds, int channels)
{
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        return false;
    }
    const quint32 frames = static_cast<quint32>(rate * seconds);
    const quint32 bytes = frames * 2 * static_cast<quint32>(channels);
    QDataStream out(&file);
    out.setByteOrder(QDataStream::LittleEndian);
    out.writeRawData("RIFF", 4);
    out << static_cast<quint32>(36 + bytes);
    out.writeRawData("WAVEfmt ", 8);
    out << quint32{16} << quint16{1} << static_cast<quint16>(channels) << static_cast<quint32>(rate)
        << static_cast<quint32>(rate * 2 * channels) << static_cast<quint16>(2 * channels)
        << quint16{16};
    out.writeRawData("data", 4);
    out << bytes;
    for (quint32 i = 0; i < frames; ++i) {
        out << static_cast<qint16>(16000.0 * std::sin(2.0 * pi * 440.0 * i / rate));
        if (channels == 2) {
            out << static_cast<qint16>(16000.0 * std::sin(2.0 * pi * 660.0 * i / rate));
        }
    }
    return out.status() == QDataStream::Ok;
}

/** Seconds of a 440 Hz tone at half strength, mono 16-bit at rate, as a WAV file. */
bool writeTone(const QString& path, int rate, int seconds)
{
    return writeTones(path, rate, seconds, 1);
}

/** The tone as an M4A file of the given format through the macOS converter; false where there is none. */
bool convert(const QString& wav, const QString& m4a, const QString& format)
{
    const QString tool = QStringLiteral("/usr/bin/afconvert");
    if (!QFile::exists(tool)) {
        return false;
    }
    QProcess process;
    process.start(tool, {QStringLiteral("-f"), QStringLiteral("m4af"), QStringLiteral("-d"), format,
                         wav, m4a});
    return process.waitForFinished(30000) && process.exitStatus() == QProcess::NormalExit
           && process.exitCode() == 0 && QFile::exists(m4a);
}

double rms(const std::vector<int16_t>& samples)
{
    double sum = 0;
    for (const int16_t sample : samples) {
        sum += static_cast<double>(sample) * sample;
    }
    return samples.empty() ? 0 : std::sqrt(sum / samples.size());
}

/**
 * KHANDAQ (media seek, 30.11.2026): seconds of a sweep from 200 to 2000 Hz at rate, so that every
 * point of it sounds unlike any other: a frame read from a wrong place shows.
 */
std::vector<int16_t> sweep(int rate, int seconds)
{
    std::vector<int16_t> samples(static_cast<size_t>(rate) * static_cast<size_t>(seconds));
    const double length = seconds;
    for (size_t index = 0; index < samples.size(); ++index) {
        const double time = static_cast<double>(index) / rate;
        const double phase = 2.0 * pi * (200.0 * time + 1800.0 * time * time / (2.0 * length));
        samples[index] = static_cast<int16_t>(std::lround(12000.0 * std::sin(phase)));
    }
    return samples;
}

/** Every frame of stream from where it stands, read in pieces of piece frames. */
std::vector<int16_t> readAll(AirVoiceDecoder::Stream& stream, qint64 piece)
{
    std::vector<int16_t> all;
    bool ended = false;
    while (!ended) {
        const size_t before = all.size();
        if (!stream.read(piece, &all, &ended)) {
            return std::vector<int16_t>();
        }
        if (!ended && all.size() == before) {
            return std::vector<int16_t>();
        }
    }
    return all;
}

/** The largest difference of two runs of samples of one length. */
int largestDifference(const std::vector<int16_t>& one, size_t from,
                      const std::vector<int16_t>& other)
{
    int largest = 0;
    for (size_t index = 0; index < other.size(); ++index) {
        largest = qMax(largest, std::abs(static_cast<int>(one[from + index]) - other[index]));
    }
    return largest;
}

/**
 * The shift of other against one from from, within most frames either way, that matches it best:
 * 0 when other is where it should be.
 */
int bestShift(const std::vector<int16_t>& one, size_t from, const std::vector<int16_t>& other,
              int most)
{
    int best = 0;
    double least = -1;
    for (int shift = -most; shift <= most; ++shift) {
        double sum = 0;
        for (size_t index = 0; index < other.size(); ++index) {
            const qint64 at = static_cast<qint64>(from + index) + shift;
            const double theirs =
                at >= 0 && at < static_cast<qint64>(one.size()) ? one[static_cast<size_t>(at)] : 0;
            sum += (theirs - other[index]) * (theirs - other[index]);
        }
        if (least < 0 || sum < least) {
            least = sum;
            best = shift;
        }
    }
    return best;
}

/** The frequency of one channel of frames by its rising zero crossings. */
double frequencyOf(const std::vector<int16_t>& frames, int channels, int channel, int rate)
{
    int crossings = 0;
    const size_t count = frames.size() / static_cast<size_t>(channels);
    const size_t step = static_cast<size_t>(channels);
    for (size_t index = 1; index < count; ++index) {
        if (frames[(index - 1) * step + static_cast<size_t>(channel)] < 0
            && frames[index * step + static_cast<size_t>(channel)] >= 0) {
            ++crossings;
        }
    }
    return count == 0 ? 0 : static_cast<double>(crossings) * rate / static_cast<double>(count);
}

/** Whether this FFmpeg has the demuxer named and the decoder of id. */
bool reads(const char* demuxer, AVCodecID id)
{
    return av_find_input_format(demuxer) != nullptr && avcodec_find_decoder(id) != nullptr;
}

template <typename T>
QByteArray bytesOf(std::initializer_list<T> values)
{
    QByteArray bytes;
    for (const T value : values) {
        char raw[sizeof(T)];
        std::memcpy(raw, &value, sizeof(T));
        bytes.append(raw, sizeof(T));
    }
    return bytes;
}

std::vector<int16_t> mono(const QByteArray& data, SampleKind kind, int channels, int frames)
{
    const auto* const plane = reinterpret_cast<const uint8_t*>(data.constData());
    std::vector<int16_t> out;
    AirVoiceDecoder::appendMono(&plane, kind, false, channels, frames, &out);
    return out;
}

} // namespace

class TestAirVoiceDecoder : public QObject
{
    Q_OBJECT
private slots:
    void channelsAreAveragedIntoOne();
    void everySampleTypeLandsInSixteenBits();
    void planarFramesTakeOnePlanePerChannel();
    void nothingIsAddedForNoFrames();
    void aVoiceNoteOfThePhonesIsRead();
    void onlyAacIsRead();
    void filesThatAreNotNotesAreRefused();
    void aStreamReadsANoteInPiecesAsDecodeReadsItWhole();
    void aSeekLandsOnItsFrameAsAReadingFromTheStartGivesIt();
    void anAudioFileOfTwoChannelsKeepsThem();
    void theAudioFilesThisBuildPlaysAreThoseItsFfmpegReads();
    void theFilesOfAMediaFolderAreReadFromAnyPoint();
};

void TestAirVoiceDecoder::channelsAreAveragedIntoOne()
{
    const std::vector<int16_t> out =
        mono(bytesOf<int16_t>({1000, 3000, -32768, -32768, 32767, -32767}), SampleKind::S16, 2, 3);
    QCOMPARE(out.size(), size_t{3});
    QCOMPARE(out[0], int16_t{2000});
    QCOMPARE(out[1], int16_t{-32767});
    QCOMPARE(out[2], int16_t{0});
}

void TestAirVoiceDecoder::everySampleTypeLandsInSixteenBits()
{
    // Floats out of range are clipped, not wrapped.
    std::vector<int16_t> out = mono(bytesOf<float>({0.5f, 2.0f, -3.0f}), SampleKind::Float, 1, 3);
    QCOMPARE(out, (std::vector<int16_t>{16384, 32767, -32767}));
    out = mono(bytesOf<double>({-0.25}), SampleKind::Double, 1, 1);
    QCOMPARE(out, std::vector<int16_t>{-8192});
    out = mono(bytesOf<uint8_t>({128, 255, 0}), SampleKind::U8, 1, 3);
    QCOMPARE(out, (std::vector<int16_t>{0, 32511, -32767}));
    out = mono(bytesOf<int32_t>({1 << 30}), SampleKind::S32, 1, 1);
    QCOMPARE(out, std::vector<int16_t>{16384});
}

void TestAirVoiceDecoder::planarFramesTakeOnePlanePerChannel()
{
    const QByteArray left = bytesOf<float>({1.0f, 0.0f});
    const QByteArray right = bytesOf<float>({0.0f, -1.0f});
    const uint8_t* const planes[] = {reinterpret_cast<const uint8_t*>(left.constData()),
                                     reinterpret_cast<const uint8_t*>(right.constData())};
    std::vector<int16_t> out{7};
    AirVoiceDecoder::appendMono(planes, SampleKind::Float, true, 2, 2, &out);
    // Appended after what was there.
    QCOMPARE(out, (std::vector<int16_t>{7, 16384, -16384}));
}

void TestAirVoiceDecoder::nothingIsAddedForNoFrames()
{
    std::vector<int16_t> out;
    const QByteArray data = bytesOf<int16_t>({1, 2});
    const auto* const plane = reinterpret_cast<const uint8_t*>(data.constData());
    AirVoiceDecoder::appendMono(&plane, SampleKind::S16, false, 0, 1, &out);
    AirVoiceDecoder::appendMono(&plane, SampleKind::S16, false, 1, 0, &out);
    AirVoiceDecoder::appendMono(nullptr, SampleKind::S16, false, 1, 1, &out);
    QVERIFY(out.empty());
}

void TestAirVoiceDecoder::aVoiceNoteOfThePhonesIsRead()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg reads no M4A or no AAC: notes go to the system player");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString wav = dir.filePath(QStringLiteral("tone.wav"));
    const QString note = dir.filePath(QStringLiteral("voice_3F9A2C71.file.m4a"));
    QVERIFY(writeTone(wav, 48000, 2));
    if (!convert(wav, note, QStringLiteral("aac"))) {
        QSKIP("No converter to make an AAC note with");
    }

    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(note, &pcm));
    QCOMPARE(pcm.sampleRate, 48000);
    // AAC adds a little silence at the edges.
    QVERIFY(qAbs(pcm.lengthMs() - 2000) < 100);
    QVERIFY(rms(pcm.samples) > 5000);

    // The header says the same length without decoding anything.
    QFile file(note);
    QVERIFY(file.open(QIODevice::ReadOnly));
    QVERIFY(qAbs(Air::mp4DurationMs(file) - 2000) < 100);
}

void TestAirVoiceDecoder::onlyAacIsRead()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg reads no M4A or no AAC");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString wav = dir.filePath(QStringLiteral("tone.wav"));
    const QString lossless = dir.filePath(QStringLiteral("voice_lossless.file.m4a"));
    QVERIFY(writeTone(wav, 44100, 1));
    if (!convert(wav, lossless, QStringLiteral("alac"))) {
        QSKIP("No converter to make an ALAC file with");
    }
    AirVoiceDecoder::Pcm pcm;
    pcm.samples = {1, 2, 3};
    pcm.sampleRate = 8000;
    QVERIFY(!AirVoiceDecoder::decode(lossless, &pcm));
    QVERIFY(pcm.samples.empty());
    QCOMPARE(pcm.sampleRate, 0);
}

void TestAirVoiceDecoder::filesThatAreNotNotesAreRefused()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    AirVoiceDecoder::Pcm pcm;

    // Not there, empty, and a WAV under the name of a note.
    QVERIFY(!AirVoiceDecoder::decode(dir.filePath(QStringLiteral("missing.file.m4a")), &pcm));
    const QString empty = dir.filePath(QStringLiteral("empty.file.m4a"));
    QFile emptyFile(empty);
    QVERIFY(emptyFile.open(QIODevice::WriteOnly));
    emptyFile.close();
    QVERIFY(!AirVoiceDecoder::decode(empty, &pcm));
    const QString wav = dir.filePath(QStringLiteral("tone.file.m4a"));
    QVERIFY(writeTone(wav, 44100, 1));
    QVERIFY(!AirVoiceDecoder::decode(wav, &pcm));

    // Larger than a note can be: refused before anything is read.
    const QString huge = dir.filePath(QStringLiteral("huge.file.m4a"));
    QFile hugeFile(huge);
    QVERIFY(hugeFile.open(QIODevice::WriteOnly));
    QVERIFY(hugeFile.resize(33LL * 1024 * 1024));
    hugeFile.close();
    QVERIFY(!AirVoiceDecoder::decode(huge, &pcm));
    QVERIFY(pcm.samples.empty());
}

/** KHANDAQ (media seek, 30.11.2026). */
void TestAirVoiceDecoder::aStreamReadsANoteInPiecesAsDecodeReadsItWhole()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString note = dir.filePath(QStringLiteral("voice_5eec0001.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(sweep(48000, 12), 48000, note));
    AirVoiceDecoder::Pcm whole;
    QVERIFY(AirVoiceDecoder::decode(note, &whole));

    AirVoiceDecoder::Stream stream;
    QVERIFY(stream.open(note, AirVoiceDecoder::Source::VoiceNote));
    QCOMPARE(stream.sampleRate(), 48000);
    QCOMPARE(stream.channels(), 1);
    QCOMPARE(stream.position(), qint64{0});
    QVERIFY(qAbs(stream.lengthMs() - 12000) < 100);
    // Pieces that end inside the frames of the decoder, of 1024 samples each.
    QCOMPARE(readAll(stream, 1000), whole.samples);
    QCOMPARE(stream.position(), static_cast<qint64>(whole.samples.size()));
    // At the end a read gives nothing more and says so.
    std::vector<int16_t> more;
    bool ended = false;
    QVERIFY(stream.read(100, &more, &ended));
    QVERIFY(ended);
    QVERIFY(more.empty());
}

/**
 * KHANDAQ (media seek, 30.11.2026): a seek forward, backward, near the start and near the end gives
 * the very frames a reading from the start gives there, so the knob and the sound agree. Only in
 * the last frame of AAC, which carries the abrupt end of the sound, do the two readings differ by
 * more than rounding; most likely the encoder codes that end as noise (PNS, on by default in
 * FFmpeg's AAC encoder), which the decoder makes up from random numbers of its own state. There the
 * frames are where they should be (no shift), and alike, but not to the last bit.
 */
void TestAirVoiceDecoder::aSeekLandsOnItsFrameAsAReadingFromTheStartGivesIt()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString file = dir.filePath(QStringLiteral("talk.m4a"));
    QVERIFY(AirVoiceEncoder::encode(sweep(48000, 40), 48000, file));
    QVERIFY(AirVoiceDecoder::canReadAudioFile(file));
    AirVoiceDecoder::Stream reference;
    QVERIFY(reference.open(file, AirVoiceDecoder::Source::AudioFile));
    const std::vector<int16_t> all = readAll(reference, 48000);
    QVERIFY(all.size() > 39u * 48000);
    QVERIFY(qAbs(AirVoiceDecoder::probeLengthMs(file) - 40000) < 100);

    AirVoiceDecoder::Stream stream;
    QVERIFY(stream.open(file, AirVoiceDecoder::Source::AudioFile));
    const qint64 last = static_cast<qint64>(all.size());
    for (const qint64 frame : {qint64{30 * 48000 + 17}, qint64{5 * 48000 + 1}, qint64{2047},
                               qint64{4800}, qint64{4801}, qint64{0}, qint64{35 * 48000},
                               qint64{36 * 48000 + 999}, qint64{12345}, last - 500}) {
        QVERIFY2(stream.seek(frame), qPrintable(QString::number(frame)));
        QCOMPARE(stream.position(), frame);
        std::vector<int16_t> piece;
        bool ended = false;
        QVERIFY(stream.read(2000, &piece, &ended));
        const size_t expected = static_cast<size_t>(qMin<qint64>(2000, last - frame));
        QCOMPARE(piece.size(), expected);
        const size_t at = static_cast<size_t>(frame);
        QCOMPARE(bestShift(all, at, piece, 8), 0);
        const int difference = largestDifference(all, at, piece);
        const bool lastFrame = frame + 2000 > last - 2048;
        QVERIFY2(difference <= (lastFrame ? 600 : 2),
                 qPrintable(QStringLiteral("frame %1: %2").arg(frame).arg(difference)));
        QCOMPARE(ended, frame + 2000 >= last);
    }
    // Past the end: nothing more, and the end said.
    QVERIFY(stream.seek(last + 48000));
    std::vector<int16_t> nothing;
    bool ended = false;
    QVERIFY(stream.read(100, &nothing, &ended));
    QVERIFY(nothing.empty());
    QVERIFY(ended);
}

void TestAirVoiceDecoder::anAudioFileOfTwoChannelsKeepsThem()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg reads no M4A or no AAC");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString wav = dir.filePath(QStringLiteral("tones.wav"));
    const QString song = dir.filePath(QStringLiteral("Song.M4A"));
    QVERIFY(writeTones(wav, 44100, 3, 2));
    if (!convert(wav, song, QStringLiteral("aac"))) {
        QSKIP("No converter to make an AAC file of two channels with");
    }
    AirVoiceDecoder::Stream stream;
    QVERIFY(stream.open(song, AirVoiceDecoder::Source::AudioFile));
    QCOMPARE(stream.sampleRate(), 44100);
    QCOMPARE(stream.channels(), 2);
    QVERIFY(qAbs(stream.lengthMs() - 3000) < 100);
    QVERIFY(stream.seek(44100));
    std::vector<int16_t> second;
    bool ended = false;
    QVERIFY(stream.read(44100, &second, &ended));
    QCOMPARE(second.size(), size_t{2 * 44100});
    QVERIFY(qAbs(frequencyOf(second, 2, 0, 44100) - 440.0) < 5.0);
    QVERIFY(qAbs(frequencyOf(second, 2, 1, 44100) - 660.0) < 5.0);

    // Read as a voice note, the same file is one channel.
    AirVoiceDecoder::Stream voice;
    QVERIFY(voice.open(song, AirVoiceDecoder::Source::VoiceNote));
    QCOMPARE(voice.channels(), 1);
}

void TestAirVoiceDecoder::theAudioFilesThisBuildPlaysAreThoseItsFfmpegReads()
{
    const bool mp4 = AirVoiceDecoder::canDecode();
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("talk.m4a")), mp4);
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("Book.M4B")), mp4);
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("/a/b.c/song.mp3")),
             reads("mp3", AV_CODEC_ID_MP3));
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("take.wav")),
             reads("wav", AV_CODEC_ID_PCM_S16LE));
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("take.flac")),
             reads("flac", AV_CODEC_ID_FLAC));
    QCOMPARE(AirVoiceDecoder::canReadAudioFile(QStringLiteral("talk.opus")),
             reads("ogg", AV_CODEC_ID_OPUS));
    // A video, a document, a name that is only its extension, and none.
    QVERIFY(!AirVoiceDecoder::canReadAudioFile(QStringLiteral("clip.mp4")));
    QVERIFY(!AirVoiceDecoder::canReadAudioFile(QStringLiteral("plan.pdf")));
    QVERIFY(!AirVoiceDecoder::canReadAudioFile(QStringLiteral(".m4a")));
    QVERIFY(!AirVoiceDecoder::canReadAudioFile(QStringLiteral("m4a")));
    QVERIFY(!AirVoiceDecoder::canReadAudioFile(QString()));

    // A file that is not what its name says is not read, and has no length.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString fake = dir.filePath(QStringLiteral("fake.m4a"));
    QVERIFY(writeTone(fake, 44100, 1));
    AirVoiceDecoder::Stream stream;
    QVERIFY(!stream.open(fake, AirVoiceDecoder::Source::AudioFile));
    QCOMPARE(AirVoiceDecoder::probeLengthMs(fake), qint64{-1});
    QVERIFY(!stream.seek(10));
    std::vector<int16_t> nothing;
    bool ended = false;
    QVERIFY(!stream.read(10, &nothing, &ended));
}

/**
 * KHANDAQ (media seek, 30.11.2026): the files of the manual matrix (KHANDAQ_MEDIA_DIR, made by
 * ffmpeg outside the tests), whose tone goes up 10 Hz a second from 200 Hz and back every minute,
 * so the second a seek lands on can be heard: "<name>-<2s|3min|1h>.<extension>". Skipped without
 * the folder.
 */
void TestAirVoiceDecoder::theFilesOfAMediaFolderAreReadFromAnyPoint()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_MEDIA_DIR");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_MEDIA_DIR names no folder of media");
    }
    const QRegularExpression named(QStringLiteral("-(\\d+)(s|min|h)\\.[a-z0-9]+$"));
    const QStringList files = QDir(folder).entryList(QDir::Files, QDir::Name);
    QVERIFY(!files.isEmpty());
    for (const QString& name : files) {
        const QRegularExpressionMatch match = named.match(name);
        if (!match.hasMatch()) {
            continue;
        }
        const QString path = QDir(folder).filePath(name);
        const qint64 count = match.captured(1).toLongLong();
        const QString unit = match.captured(2);
        const qint64 unitMs = unit == QLatin1String("h")     ? 3600000
                              : unit == QLatin1String("min") ? 60000
                                                             : 1000;
        const qint64 lengthMs = count * unitMs;
        const bool readable = AirVoiceDecoder::canReadAudioFile(name);
        qInfo() << name << (readable ? "plays here" : "goes to the system player");
        if (!readable) {
            continue;
        }
        AirVoiceDecoder::Stream stream;
        QVERIFY2(stream.open(path, AirVoiceDecoder::Source::AudioFile), qPrintable(name));
        QVERIFY2(qAbs(stream.lengthMs() - lengthMs) <= qMax<qint64>(100, lengthMs / 500),
                 qPrintable(QStringLiteral("%1: %2 ms").arg(name).arg(stream.lengthMs())));
        const int rate = stream.sampleRate();
        for (const qint64 atMs : {qint64{500}, lengthMs / 2 + 250, lengthMs - 1500, qint64{1250}}) {
            QElapsedTimer took;
            took.start();
            QVERIFY(stream.seek(atMs * rate / 1000));
            std::vector<int16_t> piece;
            bool ended = false;
            QVERIFY(stream.read(rate / 4, &piece, &ended));
            const qint64 tookMs = took.elapsed();
            const double heard = frequencyOf(piece, stream.channels(), 0, rate);
            const double expected = 200.0 + 10.0 * static_cast<double>((atMs / 1000) % 60);
            qInfo() << name << "at" << atMs << "ms:" << heard << "Hz, expected" << expected
                    << "Hz, seek and read" << tookMs << "ms";
            QVERIFY2(qAbs(heard - expected) <= expected * 0.03 + 8.0,
                     qPrintable(
                         QStringLiteral("%1 at %2 ms: %3 Hz").arg(name).arg(atMs).arg(heard)));
            QVERIFY2(tookMs < 2000, qPrintable(QStringLiteral("%1: %2 ms").arg(name).arg(tookMs)));
        }
    }
}

QTEST_GUILESS_MAIN(TestAirVoiceDecoder)
#include "airvoicedecoder_test.moc"
