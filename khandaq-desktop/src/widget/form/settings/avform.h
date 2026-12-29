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

#pragma once

#include <QList>
#include <QObject>
#include <QString>

#include "genericsettings.h"
#include "ui_avform.h"
#include "src/model/air/aircameraquality.h"
#include "src/video/videomode.h"

#include <memory>

#include <QMetaObject>

class AirSegment;
class IAudioControl;
class IAudioSettings;
class IAudioSink;
class IAudioSource;
class CameraSource;
class CoreAV;
class IVideoSettings;
class VideoSurface;
class Style;
class AVForm : public GenericForm, private Ui::AVForm
{
    Q_OBJECT
public:
    AVForm(IAudioControl& audio_, CoreAV* coreAV_, CameraSource& camera_,
           IAudioSettings* audioSettings_, IVideoSettings* videoSettings_, Style& style);
    ~AVForm() override;

private:
    void getAudioInDevices();
    void getAudioOutDevices();
    void getVideoDevices();

    void fillScreenModesComboBox();
    void fillAudioQualityComboBox();
    /** KHANDAQ (K5, X-2): High, Medium and Low in the language of the interface. */
    void nameAudioQualities();
    int searchPreferredIndex();
    /** KHANDAQ (task 55): HD and Full HD in the language of the interface. */
    void nameCameraQualities();
    /**
     * KHANDAQ (task 55): Camera quality as chosen, with Full HD off where the camera of calls
     * cannot give it (available).
     */
    void showCameraQuality(bool available);
    /** KHANDAQ (task 55): the choice of Camera quality at index, 0 for HD and 1 for Full HD. */
    void chooseCameraQuality(int index);
    /** KHANDAQ (task 55): the camera set up again in Camera quality as chosen. */
    void takeCameraQuality();

    void createVideoSurface();
    void killVideoSurface();

    void retranslateUi();
    void setMicTestEnabled(bool enabled);

private slots:
    // audio
    void on_inDevCombobox_currentIndexChanged(int deviceIndex);
    void on_outDevCombobox_currentIndexChanged(int deviceIndex);
    void on_playbackSlider_valueChanged(int sliderSteps);
    void on_cbEnableTestSound_stateChanged();
    void on_cbEnableMicTest_stateChanged();
    void on_cbEchoCancellation_stateChanged();
    void on_cbNoiseReduction_stateChanged();
    void on_cbAutoMicLevel_stateChanged();
    void on_microphoneSlider_valueChanged(int sliderSteps);
    void on_audioThresholdSlider_valueChanged(int sliderSteps);
    void on_audioQualityComboBox_currentIndexChanged(int index);

    // camera
    void on_videoDevCombobox_currentIndexChanged(int index);
    void on_videoModescomboBox_currentIndexChanged(int index);

    void rescanDevices();
    void setVolume(qreal value);

protected:
    void updateVideoModes(int curIndex);

private:
    void hideEvent(QHideEvent* event) final;
    void showEvent(QShowEvent* event) final;
    void open(const QString& devName, const VideoMode& mode);
    int getStepsFromValue(qreal val, qreal valMin, qreal valMax);
    qreal getValueFromSteps(int steps, qreal valMin, qreal valMax);
    void trackNewScreenGeometry(QScreen* qScreen);

private:
    IAudioControl& audio;
    CoreAV* coreAV;
    IAudioSettings* audioSettings;
    IVideoSettings* videoSettings;

    bool subscribedToAudioIn;
    std::unique_ptr<IAudioSink> audioSink;
    std::unique_ptr<IAudioSource> audioSrc;
    VideoSurface* camVideoSurface;
    CameraSource& camera;
    QVector<QPair<QString, QString>> videoDeviceList;
    QVector<VideoMode> videoModes;
    /** KHANDAQ (task 55): Camera quality, made in code; the list of the screens keeps its row. */
    AirSegment* cameraQualitySegment = nullptr;
    /**
     * KHANDAQ (task 55): the quality the camera of calls is set up in; one chosen in a call takes
     * its place once no call is left (qualityAfterCalls).
     */
    Air::CameraQuality::Choice cameraQualityInForce = Air::CameraQuality::Choice::Hd;
    QMetaObject::Connection qualityAfterCalls;
    uint alSource;
    const uint totalSliderSteps = 100; // arbitrary number of steps to give slider a good "feel"
    QMetaObject::Connection micTestConnection;
};
