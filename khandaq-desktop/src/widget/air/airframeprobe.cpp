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

#include "airframeprobe.h"

#ifdef KHANDAQ_SCREENSHOT_HOOK

#include <QDebug>
#include <QElapsedTimer>
#include <QFile>
#include <QGuiApplication>
#include <QScreen>
#include <QStringList>
#include <QSysInfo>
#include <QThread>
#include <QTimer>
#include <QVariantAnimation>
#include <QWidget>
#include <QWindow>
#include <QtGlobal>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <memory>
#include <tuple>

#ifdef Q_OS_WIN
#include <windows.h>
#include <dwmapi.h>
#include <dxgi.h>
#endif

namespace AirFrameProbe {

namespace {

/** How many ticks of each source are sampled. */
constexpr int timerTicks = 120;
/** A faster screen the precise timer is sampled for as well: how it would step at 144 Hz. */
constexpr double fastScreenHz = 144.0;
#ifdef Q_OS_WIN
constexpr int flushes = 60;
constexpr int blanks = 120;
/** How long the sources of the screen's frames may take before the report goes without them. */
constexpr int sourcesWaitMs = 8000;
#endif

double quantile(QVector<double> sorted, double share)
{
    if (sorted.isEmpty()) {
        return 0.0;
    }
    std::sort(sorted.begin(), sorted.end());
    const int at = qBound(0, static_cast<int>(std::lround(share * (sorted.size() - 1))),
                          sorted.size() - 1);
    return sorted.at(at);
}

/** The times of a series in microseconds from its first, for counting them again elsewhere. */
QString timesText(const QVector<qint64>& stepNs)
{
    QStringList times;
    times.reserve(stepNs.size());
    for (const qint64 at : stepNs) {
        times << QString::number((at - stepNs.first()) / 1000);
    }
    return times.join(QLatin1Char(' '));
}

QString stepsText(const Steps& steps)
{
    const double perSecond = steps.seconds > 0.0 ? 1.0 / steps.seconds : 0.0;
    return QStringLiteral("%1 steps in %2 s; gap ms min %3 median %4 p95 %5 max %6; "
                          "missed frames %7 (%8 a second), doubled steps %9 (%10 a second)")
        .arg(steps.steps)
        .arg(steps.seconds, 0, 'f', 3)
        .arg(steps.minMs, 0, 'f', 2)
        .arg(steps.medianMs, 0, 'f', 2)
        .arg(steps.p95Ms, 0, 'f', 2)
        .arg(steps.maxMs, 0, 'f', 2)
        .arg(steps.missedFrames)
        .arg(steps.missedFrames * perSecond, 0, 'f', 2)
        .arg(steps.doubledSteps)
        .arg(steps.doubledSteps * perSecond, 0, 'f', 2);
}

/** What the sources of the screen's frames said, filled in their own thread. */
struct Sources
{
    QStringList lines;
    QVector<qint64> flushNs;
    QVector<qint64> blankNs;
    double dwmPeriodMs = 0.0;
};

#ifdef Q_OS_WIN
/** A function of a system DLL, resolved as the probe runs: nothing more is linked. */
template <typename Function>
Function resolve(const wchar_t* dll, const char* name)
{
    const HMODULE module = LoadLibraryW(dll);
    if (module == nullptr) {
        return nullptr;
    }
    // Through void (*)(), which GCC's -Wcast-function-type takes for the type of any function.
    return reinterpret_cast<Function>(reinterpret_cast<void (*)()>(GetProcAddress(module, name)));
}

qint64 qpcNs()
{
    static const qint64 frequency = [] {
        LARGE_INTEGER value;
        QueryPerformanceFrequency(&value);
        return static_cast<qint64>(value.QuadPart);
    }();
    LARGE_INTEGER now;
    QueryPerformanceCounter(&now);
    const qint64 ticks = static_cast<qint64>(now.QuadPart);
    return ticks / frequency * 1000000000LL + ticks % frequency * 1000000000LL / frequency;
}

QString hresultText(HRESULT result)
{
    return QStringLiteral("0x%1").arg(static_cast<quint32>(result), 8, 16, QLatin1Char('0'));
}

void sampleDwm(Sources& found)
{
    using IsComposition = HRESULT(WINAPI*)(BOOL*);
    using Timing = HRESULT(WINAPI*)(HWND, DWM_TIMING_INFO*);
    using Flush = HRESULT(WINAPI*)();
    const auto isComposition = resolve<IsComposition>(L"dwmapi.dll", "DwmIsCompositionEnabled");
    const auto timing = resolve<Timing>(L"dwmapi.dll", "DwmGetCompositionTimingInfo");
    const auto flush = resolve<Flush>(L"dwmapi.dll", "DwmFlush");
    if (isComposition == nullptr || timing == nullptr || flush == nullptr) {
        found.lines << QStringLiteral("dwm: dwmapi.dll or its functions not found");
        return;
    }
    BOOL enabled = FALSE;
    const HRESULT composed = isComposition(&enabled);
    found.lines << QStringLiteral("dwm composition: %1 (%2)")
                       .arg(enabled ? QStringLiteral("on") : QStringLiteral("off"),
                            hresultText(composed));
    DWM_TIMING_INFO info;
    ZeroMemory(&info, sizeof(info));
    info.cbSize = sizeof(info);
    const HRESULT timed = timing(nullptr, &info);
    if (SUCCEEDED(timed)) {
        LARGE_INTEGER frequency;
        QueryPerformanceFrequency(&frequency);
        found.dwmPeriodMs = static_cast<double>(info.qpcRefreshPeriod) * 1000.0
                            / static_cast<double>(frequency.QuadPart);
        found.lines << QStringLiteral("dwm timing: rate %1/%2, period %3 ms")
                           .arg(info.rateRefresh.uiNumerator)
                           .arg(info.rateRefresh.uiDenominator)
                           .arg(found.dwmPeriodMs, 0, 'f', 3);
    } else {
        found.lines << QStringLiteral("dwm timing: %1").arg(hresultText(timed));
    }
    for (int each = 0; each < flushes; ++each) {
        const HRESULT flushed = flush();
        if (FAILED(flushed)) {
            found.lines << QStringLiteral("dwm flush %1: %2").arg(each).arg(hresultText(flushed));
            return;
        }
        found.flushNs.append(qpcNs());
    }
}

void sampleDxgi(Sources& found)
{
    using Create = HRESULT(WINAPI*)(REFIID, void**);
    const auto create = resolve<Create>(L"dxgi.dll", "CreateDXGIFactory1");
    if (create == nullptr) {
        found.lines << QStringLiteral("dxgi: dxgi.dll or CreateDXGIFactory1 not found");
        return;
    }
    IDXGIFactory1* factory = nullptr;
    const HRESULT made = create(__uuidof(IDXGIFactory1), reinterpret_cast<void**>(&factory));
    if (FAILED(made) || factory == nullptr) {
        found.lines << QStringLiteral("dxgi factory: %1").arg(hresultText(made));
        return;
    }
    IDXGIOutput* chosen = nullptr;
    for (UINT a = 0;; ++a) {
        // Any error ends the list as its end does, said unless it is the end: in session 0 there
        // may be no adapter with a screen at all.
        IDXGIAdapter1* adapter = nullptr;
        const HRESULT gotAdapter = factory->EnumAdapters1(a, &adapter);
        if (FAILED(gotAdapter) || adapter == nullptr) {
            if (gotAdapter != DXGI_ERROR_NOT_FOUND) {
                found.lines << QStringLiteral("dxgi adapter %1: %2").arg(a).arg(
                    hresultText(gotAdapter));
            }
            break;
        }
        DXGI_ADAPTER_DESC1 adapterDesc;
        ZeroMemory(&adapterDesc, sizeof(adapterDesc));
        adapter->GetDesc1(&adapterDesc);
        found.lines << QStringLiteral("dxgi adapter %1: %2").arg(a).arg(
            QString::fromWCharArray(adapterDesc.Description));
        UINT outputs = 0;
        for (UINT o = 0;; ++o) {
            IDXGIOutput* output = nullptr;
            const HRESULT gotOutput = adapter->EnumOutputs(o, &output);
            if (FAILED(gotOutput) || output == nullptr) {
                if (gotOutput != DXGI_ERROR_NOT_FOUND) {
                    found.lines << QStringLiteral("dxgi output %1.%2: %3")
                                       .arg(a)
                                       .arg(o)
                                       .arg(hresultText(gotOutput));
                }
                break;
            }
            ++outputs;
            DXGI_OUTPUT_DESC outputDesc;
            ZeroMemory(&outputDesc, sizeof(outputDesc));
            output->GetDesc(&outputDesc);
            found.lines << QStringLiteral("dxgi output %1.%2: %3, on the desktop %4")
                               .arg(a)
                               .arg(o)
                               .arg(QString::fromWCharArray(outputDesc.DeviceName))
                               .arg(outputDesc.AttachedToDesktop ? QStringLiteral("yes")
                                                                 : QStringLiteral("no"));
            if (chosen == nullptr && outputDesc.AttachedToDesktop) {
                chosen = output;
            } else {
                output->Release();
            }
        }
        if (outputs == 0) {
            found.lines << QStringLiteral("dxgi adapter %1: no outputs").arg(a);
        }
        adapter->Release();
    }
    factory->Release();
    if (chosen == nullptr) {
        found.lines << QStringLiteral("dxgi: no output on the desktop to wait for");
        return;
    }
    for (int each = 0; each < blanks; ++each) {
        const HRESULT waited = chosen->WaitForVBlank();
        if (FAILED(waited)) {
            found.lines << QStringLiteral("dxgi wait %1: %2").arg(each).arg(hresultText(waited));
            break;
        }
        found.blankNs.append(qpcNs());
    }
    chosen->Release();
}
#endif

/** Everything the probe keeps until it writes its report. */
struct Probe
{
    QString path;
    int ms = 0;
    int runs = 0;
    double periodMs = 0.0;
    QStringList lines;
    QElapsedTimer clock;
    QVector<qint64> animationNs;
    double animationSeconds = 0.0;
    QVector<qint64> timerNs;
    /** The periods the precise timer is sampled at: the screen's, then a fast screen's. */
    QVector<double> timerPeriodsMs;
    std::shared_ptr<Sources> sources;
    std::shared_ptr<std::atomic<bool>> sourcesDone;
};

void write(const std::shared_ptr<Probe>& probe)
{
    QFile out(probe->path);
    if (!out.open(QIODevice::WriteOnly | QIODevice::Truncate | QIODevice::Text)
        || out.write((probe->lines.join(QLatin1Char('\n')) + QLatin1Char('\n')).toUtf8()) < 0) {
        qWarning() << "Walk frame probe not saved:" << probe->path;
        return;
    }
    qDebug() << "Walk frame probe:" << probe->path;
}

#ifdef Q_OS_WIN
void finishSources(const std::shared_ptr<Probe>& probe, QThread* thread, bool came)
{
    if (came) {
        thread->wait();
        thread->deleteLater();
        const Sources& found = *probe->sources;
        probe->lines << found.lines;
        const double period = found.dwmPeriodMs > 0.0 ? found.dwmPeriodMs : probe->periodMs;
        if (!found.flushNs.isEmpty()) {
            probe->lines << QStringLiteral("dwm flush: ")
                                + stepsText(measure(found.flushNs, period))
                         << QStringLiteral("dwm flush us: ") + timesText(found.flushNs);
        }
        if (!found.blankNs.isEmpty()) {
            probe->lines << QStringLiteral("dxgi vblank: ")
                                + stepsText(measure(found.blankNs, period))
                         << QStringLiteral("dxgi vblank us: ") + timesText(found.blankNs);
        }
    } else {
        // A wait for the screen that never returns stays behind, never deleted while it runs; the
        // walk quits the app.
        probe->lines << QStringLiteral("sources: no answer within %1 ms").arg(sourcesWaitMs);
    }
    write(probe);
}
#endif

void sampleSources(const std::shared_ptr<Probe>& probe, QObject* owner)
{
#ifdef Q_OS_WIN
    probe->sources = std::make_shared<Sources>();
    probe->sourcesDone = std::make_shared<std::atomic<bool>>(false);
    const std::shared_ptr<Sources> found = probe->sources;
    const std::shared_ptr<std::atomic<bool>> done = probe->sourcesDone;
    // What is known so far is kept, should a source of the screen take the app down with it.
    write(probe);
    QThread* const thread = QThread::create([found, done] {
        sampleDwm(*found);
        sampleDxgi(*found);
        done->store(true);
    });
    thread->start();
    auto* const poll = new QTimer(owner);
    auto waited = std::make_shared<QElapsedTimer>();
    waited->start();
    QObject::connect(poll, &QTimer::timeout, owner, [probe, thread, poll, waited] {
        const bool came = probe->sourcesDone->load();
        if (!came && waited->elapsed() < sourcesWaitMs) {
            return;
        }
        poll->stop();
        poll->deleteLater();
        finishSources(probe, thread, came);
    });
    poll->start(50);
#else
    std::ignore = owner;
    probe->lines << QStringLiteral(
        "sources: none on this platform without another library (no DWM, no DXGI)");
    write(probe);
#endif
}

/**
 * A precise timer that keeps to a period however long each wait was, as a driver of the app would
 * step animations without frames of the screen: at each period of timerPeriodsMs in turn.
 */
void sampleTimer(const std::shared_ptr<Probe>& probe, QObject* owner, int which)
{
    if (which >= probe->timerPeriodsMs.size()) {
        sampleSources(probe, owner);
        return;
    }
    const double periodMs = probe->timerPeriodsMs.at(which);
    probe->timerNs.clear();
    auto* const timer = new QTimer(owner);
    timer->setSingleShot(true);
    timer->setTimerType(Qt::PreciseTimer);
    const qint64 start = probe->clock.nsecsElapsed();
    QObject::connect(timer, &QTimer::timeout, owner, [probe, owner, timer, start, periodMs, which] {
        probe->timerNs.append(probe->clock.nsecsElapsed());
        if (probe->timerNs.size() >= timerTicks) {
            timer->deleteLater();
            probe->lines << QStringLiteral("precise timer at %1 ms: ").arg(periodMs, 0, 'f', 3)
                                + stepsText(measure(probe->timerNs, periodMs))
                         << QStringLiteral("precise timer at %1 ms us: ").arg(periodMs, 0, 'f', 3)
                                + timesText(probe->timerNs);
            sampleTimer(probe, owner, which + 1);
            return;
        }
        const double next = static_cast<double>(start)
                            + probe->timerNs.size() * periodMs * 1000000.0;
        const qint64 waitNs = static_cast<qint64>(next) - probe->clock.nsecsElapsed();
        const long waitMs = std::lround(static_cast<double>(waitNs) / 1000000.0);
        timer->start(static_cast<int>(qMax(0L, waitMs)));
    });
    timer->start(0);
}

void runAnimation(const std::shared_ptr<Probe>& probe, QObject* owner, int left)
{
    if (left == 0) {
        Steps all = measure(probe->animationNs, probe->periodMs);
        all.seconds = probe->animationSeconds;
        probe->lines << QStringLiteral("animations (Qt's own stepping): ") + stepsText(all)
                     << QStringLiteral("animations us: ") + timesText(probe->animationNs);
        sampleTimer(probe, owner, 0);
        return;
    }
    auto* const animation = new QVariantAnimation(owner);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    animation->setDuration(probe->ms);
    auto runNs = std::make_shared<QVector<qint64>>();
    QObject::connect(animation, &QVariantAnimation::valueChanged, owner,
                     [probe, runNs] { runNs->append(probe->clock.nsecsElapsed()); });
    QObject::connect(animation, &QVariantAnimation::finished, owner,
                     [probe, owner, left, animation, runNs] {
                         animation->deleteLater();
                         const Steps one = measure(*runNs, probe->periodMs);
                         probe->lines << QStringLiteral("run %1: ").arg(probe->runs - left + 1)
                                             + stepsText(one);
                         // The gaps of each run, not the pause between runs.
                         if (!probe->animationNs.isEmpty() && !runNs->isEmpty()) {
                             const qint64 period =
                                 static_cast<qint64>(probe->periodMs * 1000000.0);
                             const qint64 shift =
                                 runNs->first() - probe->animationNs.last() - period;
                             for (qint64& each : *runNs) {
                                 each -= shift;
                             }
                         }
                         probe->animationNs << *runNs;
                         probe->animationSeconds += one.seconds;
                         QTimer::singleShot(200, owner, [probe, owner, left] {
                             runAnimation(probe, owner, left - 1);
                         });
                     });
    animation->start();
}

} // namespace

Steps measure(const QVector<qint64>& stepNs, double periodMs)
{
    Steps steps;
    steps.steps = stepNs.size();
    if (stepNs.size() < 2) {
        return steps;
    }
    QVector<double> gaps;
    gaps.reserve(stepNs.size() - 1);
    for (int at = 1; at < stepNs.size(); ++at) {
        gaps.append(static_cast<double>(stepNs.at(at) - stepNs.at(at - 1)) / 1000000.0);
    }
    const qint64 first = stepNs.first();
    steps.seconds = static_cast<double>(stepNs.last() - first) / 1000000000.0;
    steps.minMs = *std::min_element(gaps.cbegin(), gaps.cend());
    steps.maxMs = *std::max_element(gaps.cbegin(), gaps.cend());
    steps.medianMs = quantile(gaps, 0.5);
    steps.p95Ms = quantile(gaps, 0.95);
    if (periodMs <= 0.0) {
        return steps;
    }
    // The frames of the screen from the first step on, a period each: the step each falls in.
    const auto frameOf = [first, periodMs](qint64 at) {
        return static_cast<int>(
            std::floor(static_cast<double>(at - first) / 1000000.0 / periodMs + 1e-9));
    };
    QVector<int> inFrame(frameOf(stepNs.last()) + 1, 0);
    for (const qint64 at : stepNs) {
        ++inFrame[frameOf(at)];
    }
    for (const int count : inFrame) {
        steps.missedFrames += count == 0 ? 1 : 0;
        steps.doubledSteps += qMax(0, count - 1);
    }
    return steps;
}

void run(QWidget* window, const QString& path, int ms, int runs)
{
    auto probe = std::make_shared<Probe>();
    probe->path = path;
    probe->ms = qMax(100, ms);
    probe->runs = qMax(1, runs);
    probe->clock.start();
    const QWindow* const handle = window->windowHandle();
    const QScreen* const screen = handle != nullptr && handle->screen() != nullptr
                                      ? handle->screen()
                                      : QGuiApplication::primaryScreen();
    const double rate = screen != nullptr ? screen->refreshRate() : 0.0;
    // An unknown rate is taken for 60 Hz, as Qt takes it.
    probe->periodMs = 1000.0 / (rate > 1.0 ? rate : 60.0);
    probe->timerPeriodsMs = {probe->periodMs, 1000.0 / fastScreenHz};
    probe->lines << QStringLiteral("system: %1, Qt %2, platform %3")
                        .arg(QSysInfo::prettyProductName(), QString::fromLatin1(qVersion()),
                             QGuiApplication::platformName())
                 << QStringLiteral("screen: %1, %2 Hz, period %3 ms")
                        .arg(screen != nullptr ? screen->name() : QStringLiteral("none"))
                        .arg(rate, 0, 'f', 2)
                        .arg(probe->periodMs, 0, 'f', 3)
                 << QStringLiteral("animation: %1 ms, %2 runs").arg(probe->ms).arg(probe->runs);
    runAnimation(probe, window, probe->runs);
}

} // namespace AirFrameProbe

#endif
