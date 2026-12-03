// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

extension String {
    /// "05:42", "01:02:03": a length the app writes (a video, the time left), in the digits of the app's language
    /// (UX-1, CNT-10).
    init(timeInterval: TimeInterval) {
        var timeInterval = timeInterval

        let hours = Int(timeInterval / 3600)
        timeInterval -= TimeInterval(hours * 3600)

        let minutes = Int(timeInterval / 60)
        timeInterval -= TimeInterval(minutes * 60)

        let seconds = Int(timeInterval)

        if hours > 0 {
            self = AppDigits.local(String(format: "%02d:%02d:%02d", hours, minutes, seconds))
        }
        else {
            self = AppDigits.local(String(format: "%02d:%02d", minutes, seconds))
        }
    }

    /// Our words, in the app's language. KHANDAQ (UX-1, CNT-10): their numbers, and the digits they hold, are written
    /// in the digits of that language (AppDigits.format); what comes in as text stays as it is.
    init(localized: String, _ arguments: CVarArg...) {
        let format = NSLocalizedString(localized, tableName: nil, bundle: Bundle.main, value: "", comment: "")
        self = AppDigits.format(format, locale: String.pluralLocale(for: format), arguments: arguments)
    }

    init(localized: String, comment: String, _ arguments: CVarArg...) {
        let format = NSLocalizedString(localized, tableName: nil, bundle: Bundle.main, value: "", comment: comment)
        self = AppDigits.format(format, locale: String.pluralLocale(for: format), arguments: arguments)
    }

    /// Our words with a number that is a name or a code, not a count: it stays in 0 to 9 in every language ("Peer 3",
    /// the placeholder of a field that takes a number).
    init(localizedKeepingDigits localized: String, _ arguments: CVarArg...) {
        let format = NSLocalizedString(localized, tableName: nil, bundle: Bundle.main, value: "", comment: "")
        self.init(format: format, locale: String.pluralLocale(for: format), arguments: arguments)
    }

    /// A format from Localizable.stringsdict ("%#@members@", or "%1$#@members@" when it has several
    /// numbers) picks its plural form by the locale it is formatted with; without one Foundation uses
    /// the process language, which an in-app language switch does not change, so Russian got the
    /// English rule. Every other string formats without a locale, as before.
    private static func pluralLocale(for format: String) -> Locale? {
        return format.contains("#@") ? AppLanguage.locale : nil
    }

    func substringToByteLength(_ length: Int, encoding: String.Encoding) -> String {
        guard length > 0 else {
            return ""
        }

        var substring = self as NSString

        while substring.lengthOfBytes(using: encoding.rawValue) > length {
            let newLength = substring.length - 1

            guard newLength > 0 else {
                return ""
            }

            substring = substring.substring(to: newLength) as NSString
        }

        return substring as String
    }

    func stringSizeWithFont(_ font: UIFont) -> CGSize {
        return stringSizeWithFont(font, constrainedToSize:CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude))
    }

    func stringSizeWithFont(_ font: UIFont, constrainedToSize size: CGSize) -> CGSize {
        let boundingRect = (self as NSString).boundingRect(
            with: size,
            options: .usesLineFragmentOrigin,
            attributes: [NSAttributedStringKey.font : font],
            context: nil)

        return CGSize(width: ceil(boundingRect.size.width), height: ceil(boundingRect.size.height))
    }
}
