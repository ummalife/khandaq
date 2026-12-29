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

#include "avform.h"

#include <cassert>

#include <QDebug>
#include <QScreen>
#include <QShowEvent>
#include <QSignalBlocker>

#include "audio/audio.h"
#include "audio/iaudiosettings.h"
#include "audio/iaudiosource.h"
#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/video/callvideomode.h"
#include "src/video/cameradevice.h"
#include "src/video/camerasource.h"
#include "src/video/ivideosettings.h"
#include "src/video/videosurface.h"
#include "src/widget/tool/recursivesignalblocker.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/screenshotgrabber.h"
#include "src/widget/translator.h"

#ifndef ALC_ALL_DEVICES_SPECIFIER
#define ALC_ALL_DEVICES_SPECIFIER ALC_DEVICE_SPECIFIER
#endif

AVForm::AVForm(IAudioControl& audio_, CoreAV* coreAV_, CameraSource& camera_,
               IAudioSettings* audioSettings_, IVideoSettings* videoSettings_,
               Style& style)
    : GenericForm(QPixmap(":/img/settings/av.png"), style)
    , audio(audio_)
    , coreAV{coreAV_}
    , audioSettings{audioSettings_}
    , videoSettings{videoSettings_}
    , camVideoSurface(nullptr)
    , camera(camera_)
{
    setupUi(this);

    // block all child signals during initialization
    const RecursiveSignalBlocker signalBlocker(this);

    cbEnableTestSound->setChecked(audioSettings_->getEnableTestSound());
    // KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls, on unless turned off.
    cbEchoCancellation->setChecked(audioSettings_->getEchoCancellation());
    // KHANDAQ (calls, CALL-05): each its own row now; they went with the echo canceller.
    cbNoiseReduction->setChecked(audioSettings_->getNoiseReduction());
    cbAutoMicLevel->setChecked(audioSettings_->getAutoMicLevel());
    cbEnableTestSound->setToolTip(tr("Play a test sound while changing the output volume."));
    cbEnableMicTest->setToolTip(
        tr("Listen to your microphone while adjusting gain. Use headphones to avoid echo."));

    connect(rescanButton, &QPushButton::clicked, this, &AVForm::rescanDevices);

    playbackSlider->setTracking(false);
    playbackSlider->setMaximum(totalSliderSteps);
    playbackSlider->setValue(getStepsFromValue(audioSettings_->getOutVolume(),
                                               audioSettings_->getOutVolumeMin(),
                                               audioSettings_->getOutVolumeMax()));
    playbackSlider->installEventFilter(this);

    // KHANDAQ (task 25, batch 0): each level a value of its own, its sign kept to it in a language
    // written right to left (AirStrings::decibelText).
    microphoneSlider->setToolTip(
        tr("Use slider to set the gain of your input device ranging from %1 to %2.")
            .arg(AirStrings::decibelText(audio_.minInputGain()),
                 AirStrings::decibelText(audio_.maxInputGain())));
    microphoneSlider->setMaximum(totalSliderSteps);
    microphoneSlider->setTickPosition(QSlider::TicksBothSides);
    static const int numTicks = 4;
    microphoneSlider->setTickInterval(totalSliderSteps / numTicks);
    microphoneSlider->setTracking(false);
    microphoneSlider->installEventFilter(this);
    microphoneSlider->setValue(
        getStepsFromValue(audioSettings_->getAudioInGainDecibel(),
            audio_.minInputGain(),
            audio_.maxInputGain()));

    audioThresholdSlider->setToolTip(tr("Use slider to set the activation volume for your"
                                        " input device."));
    audioThresholdSlider->setMaximum(totalSliderSteps);
    audioThresholdSlider->setValue(getStepsFromValue(audioSettings_->getAudioThreshold(),
                                                     audio_.minInputThreshold(),
                                                     audio_.maxInputThreshold()));
    audioThresholdSlider->setTracking(false);
    audioThresholdSlider->installEventFilter(this);

    volumeDisplay->setMaximum(totalSliderSteps);

    fillAudioQualityComboBox();

    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality, HD or Full HD, in
    // place of Camera resolution, with its line under it; the list of the screens keeps its row,
    // for a screen alone. Full HD stands off until the devices are known (showEvent).
    cameraQualityInForce = videoSettings_->getCameraQuality();
    cameraQualitySegment = new AirSegment(videoGroup);
    cameraQualitySegment->setObjectName(QStringLiteral("cameraQualitySegment"));
    cameraQualitySegment->setChoices(2, [this](int index) { chooseCameraQuality(index); });
    nameCameraQualities();
    gridLayout_2->addWidget(cameraQualitySegment, 2, 1, Qt::AlignLeading);
    setTabOrder(videoModescomboBox, cameraQualitySegment->choice(0));
    setTabOrder(cameraQualitySegment->choice(0), cameraQualitySegment->choice(1));
    setTabOrder(cameraQualitySegment->choice(1), rescanButton);
    videoModescomboBox->hide();
    showCameraQuality(false);

    eventsInit();

    for (QScreen* qScreen : QGuiApplication::screens()) {
        connect(qScreen, &QScreen::geometryChanged, this, &AVForm::rescanDevices);
    }
    auto* qGUIApp = qobject_cast<QGuiApplication *>(qApp);
    assert (qGUIApp);
    connect(qGUIApp, &QGuiApplication::screenAdded, this, &AVForm::trackNewScreenGeometry);
    connect(qGUIApp, &QGuiApplication::screenAdded, this, &AVForm::rescanDevices);
    connect(qGUIApp, &QGuiApplication::screenRemoved, this, &AVForm::rescanDevices);
    Translator::registerHandler(std::bind(&AVForm::retranslateUi, this), this);
}

AVForm::~AVForm()
{
    killVideoSurface();
    Translator::unregister(this);
}

void AVForm::hideEvent(QHideEvent* event)
{
    cbEnableMicTest->setChecked(false);
    setMicTestEnabled(false);
    audioSink.reset();
    audioSrc.reset();

    if (camVideoSurface) {
        camVideoSurface->setSource(nullptr);
        killVideoSurface();
    }
    videoDeviceList.clear();

    GenericForm::hideEvent(event);
}

void AVForm::showEvent(QShowEvent* event)
{
    getAudioOutDevices();
    getAudioInDevices();
    createVideoSurface();
    getVideoDevices();

    if (audioSrc == nullptr) {
        audioSrc = audio.makeSource();
        connect(audioSrc.get(), &IAudioSource::volumeAvailable, this, &AVForm::setVolume);
    }

    if (audioSink == nullptr) {
        audioSink = audio.makeSink();
    }

    if (cbEnableMicTest->isChecked()) {
        setMicTestEnabled(true);
    }

    GenericForm::showEvent(event);
}

void AVForm::open(const QString& devName, const VideoMode& mode)
{
    QRect rect = mode.toRect();
    videoSettings->setCamVideoRes(rect);
    videoSettings->setCamVideoFPS(static_cast<float>(mode.FPS));
    camera.setupDevice(devName, mode);
}

void AVForm::trackNewScreenGeometry(QScreen* qScreen) {
    connect(qScreen, &QScreen::geometryChanged, this, &AVForm::rescanDevices);
}

void AVForm::rescanDevices()
{
    getAudioInDevices();
    getAudioOutDevices();
    getVideoDevices();
}

void AVForm::setVolume(qreal value)
{
    volumeDisplay->setValue(getStepsFromValue(value, audio.minOutputVolume(), audio.maxOutputVolume()));
}

void AVForm::on_videoModescomboBox_currentIndexChanged(int index)
{
    assert(0 <= index && index < videoModes.size());
    int devIndex = videoDevCombobox->currentIndex();
    assert(0 <= devIndex && devIndex < videoDeviceList.size());

    QString devName = videoDeviceList[devIndex].first;
    VideoMode newMode = videoModes[index];

    if (CameraDevice::isScreen(devName) && newMode == VideoMode()) {
        if (videoSettings->getScreenGrabbed()) {
            VideoMode screenMode(videoSettings->getScreenRegion());
            screenMode.FPS = 24.0f;
            open(devName, screenMode);
            return;
        }

        auto onGrabbed = [devName, this](QRect region) {
            VideoMode mode(region);
            mode.FPS = 24.0f;
            mode.width = mode.width / 2 * 2;
            mode.height = mode.height / 2 * 2;

            // Needed, if the virtual screen origin is the top left corner of the primary screen
            QRect screen = QApplication::primaryScreen()->virtualGeometry();
            mode.x += screen.x();
            mode.y += screen.y();

            videoSettings->setScreenRegion(mode.toRect());
            videoSettings->setScreenGrabbed(true);

            open(devName, mode);
        };

        // note: grabber is self-managed and will destroy itself when done
        ScreenshotGrabber* screenshotGrabber = new ScreenshotGrabber;

        connect(screenshotGrabber, &ScreenshotGrabber::regionChosen, this, onGrabbed,
                Qt::QueuedConnection);
        screenshotGrabber->showGrabber();
        return;
    }

    videoSettings->setScreenGrabbed(false);
    open(devName, newMode);
}

int AVForm::searchPreferredIndex()
{
    QRect prefRes = videoSettings->getCamVideoRes();
    float prefFPS = videoSettings->getCamVideoFPS();

    for (int i = 0; i < videoModes.size(); ++i) {
        VideoMode mode = videoModes[i];
        if (mode.width == prefRes.width() && mode.height == prefRes.height()
            && (qAbs(mode.FPS - prefFPS) < 0.0001f)) {
            return i;
        }
    }

    return -1;
}

void AVForm::fillScreenModesComboBox()
{
    bool previouslyBlocked = videoModescomboBox->blockSignals(true);
    videoModescomboBox->clear();

    for (int i = 0; i < videoModes.size(); ++i) {
        VideoMode mode = videoModes[i];
        std::string pixelFormat = CameraDevice::getPixelFormatString(mode.pixel_format).toStdString();
        qDebug("%dx%d+%d,%d FPS: %f, pixel format: %s\n", mode.width, mode.height, mode.x, mode.y,
               static_cast<double>(mode.FPS), pixelFormat.c_str());

        QString name;
        if (mode.width && mode.height) {
            name = tr("Screen %1 (%2 fps)").arg(i + 1).arg(static_cast<int>(mode.FPS));
        } else {
            name = tr("Select region");
        }

        videoModescomboBox->addItem(name);
    }

    videoModescomboBox->blockSignals(previouslyBlocked);
}

void AVForm::fillAudioQualityComboBox()
{
    const bool previouslyBlocked = audioQualityComboBox->blockSignals(true);

    // KHANDAQ (calls, CALL-05): the list of every client (docs/DESIGN-call-quality.md, AU5); Very
    // low (8 kbit/s, narrowband) went, and a rate saved at it reads as Low (Settings::audioQualityOf).
    // KHANDAQ (K5, X-2): the phones' words, High, Medium and Low; the rates are in DESIGN-call-quality.md.
    audioQualityComboBox->addItem(QString(), 64);
    audioQualityComboBox->addItem(QString(), 32);
    audioQualityComboBox->addItem(QString(), 16);
    nameAudioQualities();

    const int currentBitrate = audioSettings->getAudioBitrate();
    const int index = audioQualityComboBox->findData(currentBitrate);

    audioQualityComboBox->setCurrentIndex(index);
    audioQualityComboBox->blockSignals(previouslyBlocked);
}

void AVForm::updateVideoModes(int curIndex)
{
    if (curIndex < 0 || curIndex >= videoDeviceList.size()) {
        qWarning() << "Invalid index:" << curIndex;
        return;
    }
    QString devName = videoDeviceList[curIndex].first;
    QVector<VideoMode> allVideoModes = CameraDevice::getVideoModes(devName);

    qDebug("available Modes:");
    bool isScreen = CameraDevice::isScreen(devName);
    videoModescomboBox->setVisible(isScreen);
    if (isScreen) {
        // Add extra video mode to region selection
        allVideoModes.push_back(VideoMode());
        videoModes = allVideoModes;
        fillScreenModesComboBox();
        // KHANDAQ (task 55): a screen of 1080 lines goes in Full HD (Air::CameraQuality::acting).
        showCameraQuality(true);
    } else {
        // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a camera opens at the size of
        // Camera quality in force (CallVideoMode::preferred), which takes the place of the modes
        // the list offered; nothing is saved but the quality. A camera that lists no modes, and
        // no device, are left as they are.
        videoModes = allVideoModes;
        const QSignalBlocker blocker(videoModescomboBox);
        videoModescomboBox->clear();
        showCameraQuality(CallVideoMode::givesFullHd(videoModes));
        if (!videoModes.isEmpty()) {
            camera.setupDevice(devName, CallVideoMode::preferred(videoModes, cameraQualityInForce));
        }
        return;
    }

    int preferedIndex = searchPreferredIndex();
    if (preferedIndex != -1) {
        videoSettings->setScreenGrabbed(false);
        videoModescomboBox->blockSignals(true);
        videoModescomboBox->setCurrentIndex(preferedIndex);
        videoModescomboBox->blockSignals(false);
        open(devName, videoModes[preferedIndex]);
        return;
    }

    QRect rect = videoSettings->getScreenRegion();
    VideoMode mode(rect);
    mode.FPS = 24.0f;

    videoSettings->setScreenGrabbed(true);
    videoModescomboBox->setCurrentIndex(videoModes.size() - 1);
    open(devName, mode);
}

void AVForm::on_videoDevCombobox_currentIndexChanged(int index)
{
    assert(0 <= index && index < videoDeviceList.size());

    videoSettings->setScreenGrabbed(false);
    QString dev = videoDeviceList[index].first;
    videoSettings->setVideoDev(dev);
    bool previouslyBlocked = videoModescomboBox->blockSignals(true);
    updateVideoModes(index);
    videoModescomboBox->blockSignals(previouslyBlocked);

    if (videoSettings->getScreenGrabbed()) {
        return;
    }

    // KHANDAQ (task 55): a screen at the mode of its list, a camera in Camera quality in force.
    VideoMode mode = VideoMode();
    if (CameraDevice::isScreen(dev)) {
        const int modeIndex = videoModescomboBox->currentIndex();
        if (0 <= modeIndex && modeIndex < videoModes.size()) {
            mode = videoModes[modeIndex];
        }
    } else {
        mode = CallVideoMode::preferred(videoModes, cameraQualityInForce);
    }

    camera.setupDevice(dev, mode);
    if (dev == "none" && coreAV) {
        coreAV->sendNoVideo();
    }
}

void AVForm::on_audioQualityComboBox_currentIndexChanged(int index)
{
    std::ignore = index;
    audioSettings->setAudioBitrate(audioQualityComboBox->currentData().toInt());
}

void AVForm::getVideoDevices()
{
    QString settingsInDev = videoSettings->getVideoDev();
    int videoDevIndex = 0;
    videoDeviceList = CameraDevice::getDeviceList();
    // prevent currentIndexChanged to be fired while adding items
    videoDevCombobox->blockSignals(true);
    videoDevCombobox->clear();
    for (QPair<QString, QString> device : videoDeviceList) {
        videoDevCombobox->addItem(device.second);
        if (device.first == settingsInDev)
            videoDevIndex = videoDevCombobox->count() - 1;
    }
    videoDevCombobox->setCurrentIndex(videoDevIndex);
    videoDevCombobox->blockSignals(false);
    updateVideoModes(videoDevIndex);
}

void AVForm::getAudioInDevices()
{
    QStringList deviceNames;
    deviceNames << tr("Disabled") << audio.inDeviceNames();

    inDevCombobox->blockSignals(true);
    inDevCombobox->clear();
    inDevCombobox->addItems(deviceNames);
    inDevCombobox->blockSignals(false);

    int idx = 0;
    bool enabled = audioSettings->getAudioInDevEnabled();
    if (enabled && deviceNames.size() > 1) {
        QString dev = audioSettings->getInDev();
        idx = qMax(deviceNames.indexOf(dev), 1);
    }
    inDevCombobox->setCurrentIndex(idx);
}

void AVForm::getAudioOutDevices()
{
    QStringList deviceNames;
    deviceNames << tr("Disabled") << audio.outDeviceNames();

    outDevCombobox->blockSignals(true);
    outDevCombobox->clear();
    outDevCombobox->addItems(deviceNames);
    outDevCombobox->blockSignals(false);

    int idx = 0;
    bool enabled = audioSettings->getAudioOutDevEnabled();
    if (enabled && deviceNames.size() > 1) {
        QString dev = audioSettings->getOutDev();
        idx = qMax(deviceNames.indexOf(dev), 1);
    }
    outDevCombobox->setCurrentIndex(idx);
}

void AVForm::on_inDevCombobox_currentIndexChanged(int deviceIndex)
{
    const bool inputEnabled = deviceIndex > 0;
    audioSettings->setAudioInDevEnabled(inputEnabled);

    QString deviceName{};
    if (inputEnabled) {
        deviceName = inDevCombobox->itemText(deviceIndex);
    }

    const QString oldName = audioSettings->getInDev();
    if (oldName != deviceName) {
        audioSettings->setInDev(deviceName);
        audio.reinitInput(deviceName);
        audioSrc = audio.makeSource();
        connect(audioSrc.get(), &IAudioSource::volumeAvailable, this, &AVForm::setVolume);
        if (cbEnableMicTest->isChecked()) {
            setMicTestEnabled(true);
        }
    }

    microphoneSlider->setEnabled(inputEnabled);
    cbEnableMicTest->setEnabled(inputEnabled);
    if (!inputEnabled) {
        volumeDisplay->setValue(volumeDisplay->minimum());
        cbEnableMicTest->setChecked(false);
        setMicTestEnabled(false);
    }
}

void AVForm::on_outDevCombobox_currentIndexChanged(int deviceIndex)
{
    const bool outputEnabled = deviceIndex > 0;
    audioSettings->setAudioOutDevEnabled(outputEnabled);

    QString deviceName{};
    if (outputEnabled) {
        deviceName = outDevCombobox->itemText(deviceIndex);
    }

    const QString oldName = audioSettings->getOutDev();

    if (oldName != deviceName) {
        audioSettings->setOutDev(deviceName);
        audio.reinitOutput(deviceName);
        audioSink = audio.makeSink();
        if (cbEnableMicTest->isChecked()) {
            setMicTestEnabled(true);
        }
    }

    playbackSlider->setEnabled(outputEnabled);
}

void AVForm::on_playbackSlider_valueChanged(int sliderSteps)
{
    const int settingsVolume = getValueFromSteps(sliderSteps, audioSettings->getOutVolumeMin(),
                                                 audioSettings->getOutVolumeMax());
    audioSettings->setOutVolume(settingsVolume);

    if (audio.isOutputReady()) {
        const qreal volume =
            getValueFromSteps(sliderSteps, audio.minOutputVolume(), audio.maxOutputVolume());
        audio.setOutputVolume(volume);

        if (cbEnableTestSound->isChecked() && audioSink) {
            audioSink->playMono16Sound(IAudioSink::Sound::Test, audioSettings->getSoundSet());
        }
    }
}

void AVForm::on_cbEnableTestSound_stateChanged()
{
    audioSettings->setEnableTestSound(cbEnableTestSound->isChecked());

    if (cbEnableTestSound->isChecked() && audio.isOutputReady() && audioSink) {
        // KHANDAQ (sounds v2, 30.11.2026): the notification of the chosen set (rule 15).
        audioSink->playMono16Sound(IAudioSink::Sound::Test, audioSettings->getSoundSet());
    }
}

void AVForm::on_cbEnableMicTest_stateChanged()
{
    setMicTestEnabled(cbEnableMicTest->isChecked());
}

void AVForm::on_cbEchoCancellation_stateChanged()
{
    audioSettings->setEchoCancellation(cbEchoCancellation->isChecked());
}

void AVForm::on_cbNoiseReduction_stateChanged()
{
    audioSettings->setNoiseReduction(cbNoiseReduction->isChecked());
}

void AVForm::on_cbAutoMicLevel_stateChanged()
{
    audioSettings->setAutoMicLevel(cbAutoMicLevel->isChecked());
}

void AVForm::setMicTestEnabled(bool enabled)
{
    if (micTestConnection) {
        disconnect(micTestConnection);
        micTestConnection = {};
    }

    if (!enabled || !audioSrc || !audioSink) {
        return;
    }

    micTestConnection = connect(
        audioSrc.get(), &IAudioSource::frameAvailable, this,
        [this](const int16_t* pcm, size_t samples, uint8_t channels, uint32_t rate) {
            if (cbEnableMicTest->isChecked() && audioSink) {
                audioSink->playAudioBuffer(pcm, static_cast<int>(samples), channels,
                                           static_cast<int>(rate));
            }
        },
        Qt::QueuedConnection);
}

void AVForm::on_microphoneSlider_valueChanged(int sliderSteps)
{
    const qreal dB = getValueFromSteps(sliderSteps, audio.minInputGain(), audio.maxInputGain());
    audioSettings->setAudioInGainDecibel(dB);
    audio.setInputGain(dB);
}

void AVForm::on_audioThresholdSlider_valueChanged(int sliderSteps)
{
    const qreal normThreshold =
        getValueFromSteps(sliderSteps, audio.minInputThreshold(), audio.maxInputThreshold());
    audioSettings->setAudioThreshold(normThreshold);
    audio.setInputThreshold(normThreshold);
}
void AVForm::createVideoSurface()
{
    if (camVideoSurface)
        return;

    camVideoSurface = new VideoSurface(QPixmap(), CamFrame);
    camVideoSurface->setObjectName(QStringLiteral("CamVideoSurface"));
    camVideoSurface->setMinimumSize(QSize(160, 120));
    camVideoSurface->setSource(&camera);
    gridLayout->addWidget(camVideoSurface, 0, 0, 1, 1);
}

void AVForm::killVideoSurface()
{
    if (!camVideoSurface)
        return;

    QLayoutItem* child;
    while ((child = gridLayout->takeAt(0)) != nullptr)
        delete child;

    camVideoSurface->close();
    delete camVideoSurface;
    camVideoSurface = nullptr;
}

void AVForm::nameAudioQualities()
{
    // KHANDAQ (K5, X-2): the names follow the language of the interface; they kept the one the form was made in.
    const QString names[] = {tr("High"), tr("Medium"), tr("Low")};
    for (int index = 0; index < audioQualityComboBox->count() && index < 3; ++index) {
        audioQualityComboBox->setItemText(index, names[index]);
    }
}

void AVForm::nameCameraQualities()
{
    // KHANDAQ (task 55): the names follow the language of the interface, as Audio quality's do.
    cameraQualitySegment->setTexts({tr("HD"), tr("Full HD")});
}

void AVForm::showCameraQuality(bool available)
{
    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): where the camera of calls cannot
    // give Full HD, Full HD stands off and takes neither a click nor an arrow (AirSegment), and the
    // line under the row says so; a Full HD kept shows as HD, as it acts, and stays kept until HD
    // is taken.
    const bool fullHd = videoSettings->getCameraQuality() == Air::CameraQuality::Choice::FullHd;
    cameraQualitySegment->choice(1)->setEnabled(available);
    cameraQualitySegment->setCurrent(fullHd && available ? 1 : 0);
    cameraQualityOffNote->setVisible(!available);
}

void AVForm::chooseCameraQuality(int index)
{
    using Air::CameraQuality::Choice;
    videoSettings->setCameraQuality(index == 1 ? Choice::FullHd : Choice::Hd);
    // KHANDAQ (task 55): nothing changes in a call going on, neither its camera nor its ceiling
    // nor the top of its ladder ("Applies from the next call"); once no call is left, the camera
    // takes the quality chosen. Out of a call it takes it now, the picture here with it.
    if (coreAV && coreAV->anyFriendCall()) {
        if (!qualityAfterCalls) {
            qualityAfterCalls = connect(
                coreAV, &CoreAV::avEnd, this,
                [this] {
                    if (coreAV->anyFriendCall()) {
                        return;
                    }
                    disconnect(qualityAfterCalls);
                    qualityAfterCalls = QMetaObject::Connection();
                    takeCameraQuality();
                },
                Qt::QueuedConnection);
        }
        return;
    }
    takeCameraQuality();
}

void AVForm::takeCameraQuality()
{
    cameraQualityInForce = videoSettings->getCameraQuality();
    camera.setupQuality();
}

void AVForm::retranslateUi()
{
    Ui::AVForm::retranslateUi(this);
    nameAudioQualities();
    nameCameraQualities();
}

int AVForm::getStepsFromValue(qreal val, qreal valMin, qreal valMax)
{
    const float norm = (val - valMin) / (valMax - valMin);
    return norm * totalSliderSteps;
}

qreal AVForm::getValueFromSteps(int steps, qreal valMin, qreal valMax)
{
    return (static_cast<qreal>(steps) / totalSliderSteps) * (valMax - valMin) + valMin;
}
