// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

class FriendListCell: BaseCell {
    struct Constants {
        // KHANDAQ design (Figma contact cell 191:1270): compact 48pt row — 40pt avatar, 16pt side
        // margin, 8pt gap, name + status tight.
        static let AvatarSize = 40.0
        static let AvatarLeftOffset = 16.0
        static let AvatarRightOffset = 8.0

        static let TopLabelHeight = 20.0
        static let MinimumBottomLabelHeight = 18.0

        static let VerticalOffset = 5.0
        static let RightOffset = -16.0
    }

    fileprivate var avatarView: ImageViewWithStatus!
    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3): the online dot of the chat list, of a photo of 40.
    fileprivate(set) var onlineDot: AirOnlineDot!
    fileprivate var topLabel: UILabel!
    fileprivate var bottomLabel: UILabel!
    fileprivate var arrowImageView: UIImageView!

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let friendModel = model as? FriendListCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }

        separatorInset.left = CGFloat(Constants.AvatarLeftOffset + Constants.AvatarSize + Constants.AvatarRightOffset)

        avatarView.imageView.image = friendModel.avatar
        avatarView.userStatusView.isHidden = true
        onlineDot.show(friendModel.presenceIsOnline, animated: false)

        topLabel.text = friendModel.topText
        topLabel.textColor = theme.colorForType(.NormalText)

        bottomLabel.text = friendModel.bottomText
        bottomLabel.textColor = friendModel.presenceIsOnline
            ? theme.colorForType(.OnlineStatus)
            : theme.colorForType(.FriendCellStatus)
        bottomLabel.numberOfLines = friendModel.multilineBottomtext ? 0 : 1

        // KHANDAQ design (Figma): contact rows have no trailing chevron — avatar + name + status only.
        arrowImageView.isHidden = true

        accessibilityLabel = friendModel.accessibilityLabel
        accessibilityValue = friendModel.accessibilityValue
    }

    override func createViews() {
        super.createViews()

        avatarView = ImageViewWithStatus()
        contentView.addSubview(avatarView)

        onlineDot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: CGFloat(Constants.AvatarSize)))
        contentView.addSubview(onlineDot)

        topLabel = UILabel()
        // KHANDAQ design (Figma): contact name is regular weight (the chat list uses semibold).
        topLabel.font = KQFont.font(.body)
        contentView.addSubview(topLabel)

        bottomLabel = UILabel()
        bottomLabel.font = KQFont.font(.label, weight: 400)
        contentView.addSubview(bottomLabel)

        let image = UIImage(named: "right-arrow")!.flippedToCorrectLayout()
        arrowImageView = UIImageView(image: image)
        arrowImageView.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        contentView.addSubview(arrowImageView)
    }

    override func installConstraints() {
        super.installConstraints()

        avatarView.snp.makeConstraints {
            $0.leading.equalTo(contentView).offset(Constants.AvatarLeftOffset)
            $0.centerY.equalTo(contentView)
            $0.size.equalTo(Constants.AvatarSize)
        }

        // The photo is round here: the dot stands on its edge.
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(avatarView).offset(KQStroke.hairline)
        }

        topLabel.snp.makeConstraints {
            $0.leading.equalTo(avatarView.snp.trailing).offset(Constants.AvatarRightOffset)
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
            $0.top.equalTo(contentView).offset(Constants.VerticalOffset)
            // At least: a taller face (Arabic, the person's text size) makes the row taller.
            $0.height.greaterThanOrEqualTo(Constants.TopLabelHeight)
        }

        bottomLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(topLabel)
            $0.top.equalTo(topLabel.snp.bottom)
            $0.bottom.equalTo(contentView).offset(-Constants.VerticalOffset)
            $0.height.greaterThanOrEqualTo(Constants.MinimumBottomLabelHeight)
        }

        arrowImageView.snp.makeConstraints {
            $0.centerY.equalTo(contentView)
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
        }
    }
}

// Accessibility
extension FriendListCell {
    override var isAccessibilityElement: Bool {
        get {
            return true
        }
        set {}
    }

    // Label and value are set in setupWithTheme:model: method
    // var accessibilityLabel: String?
    // var accessibilityValue: String?

    override var accessibilityTraits: UIAccessibilityTraits {
        get {
            return UIAccessibilityTraitButton
        }
        set {}
    }
}
