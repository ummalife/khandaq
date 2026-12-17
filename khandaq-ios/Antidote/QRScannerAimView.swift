// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (redesign v2, C08 scanQR): the frame of the code on the camera's plate: four light corner marks with
/// rounded corners and ends, white on the dark plate in both themes. Silent for VoiceOver: the screen's title says it.
class QRScannerAimView: UIView {
    static let markLength: CGFloat = KQSpace.x32 + KQSpace.x4
    static let markRadius: CGFloat = KQSpace.x16
    static let lineWidth: CGFloat = KQSpace.x4

    fileprivate let marksLayer = CAShapeLayer()

    init(theme: Theme) {
        super.init(frame: CGRect.zero)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        accessibilityIdentifier = "air.scanner.frame"
        marksLayer.strokeColor = KQColor.fixedWhite.cgColor
        marksLayer.fillColor = UIColor.clear.cgColor
        marksLayer.lineWidth = QRScannerAimView.lineWidth
        marksLayer.lineCap = kCALineCapRound
        layer.addSublayer(marksLayer)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        marksLayer.frame = bounds
        marksLayer.path = QRScannerAimView.marks(in: bounds.insetBy(dx: QRScannerAimView.lineWidth / 2,
                                                                     dy: QRScannerAimView.lineWidth / 2)).cgPath
    }

    /// The four corners of `rect`, each an arc with a stroke along both of its sides.
    static func marks(in rect: CGRect) -> UIBezierPath {
        let path = UIBezierPath()
        guard rect.width > 2 * markLength, rect.height > 2 * markLength else {
            return path
        }
        let radius = markRadius
        let length = markLength
        // Top left, top right, bottom right, bottom left: from the end on one side round the corner to the other.
        path.move(to: CGPoint(x: rect.minX, y: rect.minY + length))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + radius))
        path.addArc(withCenter: CGPoint(x: rect.minX + radius, y: rect.minY + radius), radius: radius,
                    startAngle: .pi, endAngle: 1.5 * .pi, clockwise: true)
        path.addLine(to: CGPoint(x: rect.minX + length, y: rect.minY))

        path.move(to: CGPoint(x: rect.maxX - length, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - radius, y: rect.minY))
        path.addArc(withCenter: CGPoint(x: rect.maxX - radius, y: rect.minY + radius), radius: radius,
                    startAngle: 1.5 * .pi, endAngle: 0, clockwise: true)
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY + length))

        path.move(to: CGPoint(x: rect.maxX, y: rect.maxY - length))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY - radius))
        path.addArc(withCenter: CGPoint(x: rect.maxX - radius, y: rect.maxY - radius), radius: radius,
                    startAngle: 0, endAngle: 0.5 * .pi, clockwise: true)
        path.addLine(to: CGPoint(x: rect.maxX - length, y: rect.maxY))

        path.move(to: CGPoint(x: rect.minX + length, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX + radius, y: rect.maxY))
        path.addArc(withCenter: CGPoint(x: rect.minX + radius, y: rect.maxY - radius), radius: radius,
                    startAngle: 0.5 * .pi, endAngle: .pi, clockwise: true)
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY - length))
        return path
    }
}
