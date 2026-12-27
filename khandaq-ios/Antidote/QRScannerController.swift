// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import SnapKit
import UIKit

/// The camera that reads a QR code. KHANDAQ (redesign v2, C08 scanQR): the camera inside the kit's dark plate with its
/// corners rounded, four light corner marks as its frame, Scan QR in the bar with Cancel, the iOS way out of a modal.
/// Without the camera the plate gives way to the kit's empty state: the camera's glyph, why, and Settings. It hands
/// back what every code of a picture says, a code without text as an empty one (parity CNT-03); what they give is
/// read by its caller (AirQrCodes).
class QRScannerController: UIViewController {
    var didScanStringsBlock: (([String]) -> Void)?
    var cancelBlock: (() -> Void)?

    fileprivate let theme: Theme

    fileprivate var previewLayer: AVCaptureVideoPreviewLayer?
    fileprivate var captureSession: AVCaptureSession?

    fileprivate var aimView: QRScannerAimView!
    fileprivate var deniedContainerView: UIView?
    /// The dark plate the camera is shown in.
    let plate = UIView()
    /// KHANDAQ (redesign v2, C08 scanQR; Android e6855ad36, main 17.12): the page's words under the plate, as Android has
    /// them (qr_scan_hint); they go with the plate when the camera is not allowed.
    let hintLabel = AirKit.label(.body, color: KQColor.ink2, lines: 0)

    var pauseScanning: Bool = false {
        didSet {
            guard let captureSession = captureSession else {
                return
            }

            pauseScanning ? captureSession.stopRunning() : captureSession.startRunning()
        }
    }

    init(theme: Theme) {
        self.theme = theme

        super.init(nibName: nil, bundle: nil)

        title = String(localized: "air_nc_scan")
        createBarButtonItems()

        NotificationCenter.default.addObserver(
                self,
                selector: #selector(QRScannerController.applicationDidEnterBackground),
                name: NSNotification.Name.UIApplicationDidEnterBackground,
                object: nil)

        NotificationCenter.default.addObserver(
                self,
                selector: #selector(QRScannerController.applicationWillEnterForeground),
                name: NSNotification.Name.UIApplicationWillEnterForeground,
                object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.bg)

        createViewsAndLayers()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)

        updateCameraAccessState()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)

        captureSession?.stopRunning()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()

        previewLayer?.frame = plate.bounds
    }
}

// MARK: Actions
extension QRScannerController {
    @objc func cancelButtonPressed() {
        cancelBlock?()
    }

    @objc func openSettingsButtonPressed() {
        guard let url = URL(string: UIApplicationOpenSettingsURLString) else {
            return
        }
        UIApplication.shared.open(url)
    }
}

// MARK: Notifications
extension QRScannerController {
    @objc func applicationDidEnterBackground() {
        captureSession?.stopRunning()
    }

    @objc func applicationWillEnterForeground() {
        updateCameraAccessState()
    }
}

extension QRScannerController: AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(_ captureOutput: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard let previewLayer = previewLayer else {
            return
        }

        // KHANDAQ (audit): transformedMetadataObject(for:) returns nil when the code's geometry can't be
        // transformed — the old `as!` crashed on that. compactMap drops those safely.
        let readableObjects = metadataObjects.compactMap {
            previewLayer.transformedMetadataObject(for: $0) as? AVMetadataMachineReadableCodeObject
        }

        guard !readableObjects.isEmpty else {
            return
        }

        let strings = readableObjects.map {
            $0.stringValue ?? ""
        }

        didScanStringsBlock?(strings)
    }
}

private extension QRScannerController {
    func updateCameraAccessState() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            hideCameraDeniedUI()
            configureCaptureSessionIfNeeded()
            if !pauseScanning {
                captureSession?.startRunning()
            }
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    self?.updateCameraAccessState()
                }
            }
        case .denied, .restricted:
            showCameraDeniedUI()
        @unknown default:
            showCameraDeniedUI()
        }
    }

    func configureCaptureSessionIfNeeded() {
        guard captureSession == nil else {
            return
        }

        let session = AVCaptureSession()
        let input = captureSessionInput()
        let output = AVCaptureMetadataOutput()

        if let input = input, session.canAddInput(input) {
            session.addInput(input)
        } else {
            showCameraDeniedUI()
            return
        }

        if session.canAddOutput(output) {
            session.addOutput(output)

            output.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)

            if output.availableMetadataObjectTypes.contains(AVMetadataObject.ObjectType.qr) {
                output.metadataObjectTypes = [AVMetadataObject.ObjectType.qr]
            }
        }

        captureSession = session

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = AVLayerVideoGravity.resizeAspectFill
        plate.layer.insertSublayer(layer, at: 0)
        previewLayer = layer
        previewLayer?.frame = plate.bounds
    }

    func captureSessionInput() -> AVCaptureDeviceInput? {
        guard let device = AVCaptureDevice.default(for: AVMediaType.video) else {
            return nil
        }

        if device.isAutoFocusRangeRestrictionSupported {
            do {
                try device.lockForConfiguration()
                device.autoFocusRangeRestriction = .near
                device.unlockForConfiguration()
            }
            catch {
                // nop
            }
        }

        return try? AVCaptureDeviceInput(device: device)
    }

    func showCameraDeniedUI() {
        captureSession?.stopRunning()
        previewLayer?.removeFromSuperlayer()
        previewLayer = nil
        captureSession = nil

        plate.isHidden = true
        hintLabel.isHidden = true

        if deniedContainerView == nil {
            // The kit's empty state: the camera's glyph, why there is no camera, and the way to allow it.
            let hero = AirHeroView(top: AirHeroTile(icon: "camera-off"), title: nil,
                                   message: String(localized: "camera_access_denied_message"))
            let button = AirButton(style: .normal, title: String(localized: "open_settings"), icon: "settings")
            button.accessibilityIdentifier = "air.scanner.settings"
            button.addTarget(self, action: #selector(QRScannerController.openSettingsButtonPressed), for: .touchUpInside)
            let container = AirKit.column([hero, button], spacing: KQSpace.x14)
            container.accessibilityIdentifier = "air.scanner.denied"
            view.addSubview(container)
            container.snp.makeConstraints {
                $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x14)
                $0.centerX.equalToSuperview()
                $0.leading.greaterThanOrEqualTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
                $0.trailing.lessThanOrEqualTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
                $0.width.equalTo(KQSize.textMeasure).priority(.medium)
            }
            button.snp.makeConstraints {
                $0.height.greaterThanOrEqualTo(AirButton.height)
            }
            deniedContainerView = container
        }

        deniedContainerView?.isHidden = false
    }

    func hideCameraDeniedUI() {
        deniedContainerView?.isHidden = true
        plate.isHidden = false
        hintLabel.isHidden = false
    }

    func createBarButtonItems() {
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain, target: self, action: #selector(QRScannerController.cancelButtonPressed))
    }

    func createViewsAndLayers() {
        plate.backgroundColor = KQColor.lockTop
        plate.layer.cornerRadius = KQRadius.sheetPhone
        plate.layer.cornerCurve = .continuous
        plate.clipsToBounds = true
        plate.accessibilityIdentifier = "air.scanner.plate"
        view.addSubview(plate)
        plate.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x14)
            $0.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.width.equalTo(KQSize.qrMax).priority(.medium)
            $0.height.equalTo(plate.snp.width)
        }
        hintLabel.text = String(localized: "qr_scan_hint")
        hintLabel.textAlignment = .center
        hintLabel.accessibilityIdentifier = "air.scanner.hint"
        view.addSubview(hintLabel)
        hintLabel.snp.makeConstraints {
            $0.top.equalTo(plate.snp.bottom).offset(KQSpace.x16)
            $0.leading.trailing.equalTo(plate)
            $0.bottom.lessThanOrEqualTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        // The frame of the code stands still in the middle of the plate.
        aimView = QRScannerAimView(theme: theme)
        plate.addSubview(aimView)
        aimView.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x32)
        }
    }
}
