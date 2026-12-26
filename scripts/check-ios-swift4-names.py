#!/usr/bin/env python3
"""KHANDAQ gate: the Swift of the iOS app takes the names of Swift 4, the mode it builds in.

Every target of khandaq-ios/Antidote.xcodeproj (the app, its two extensions, its unit tests and its UI tests) builds
with SWIFT_VERSION = 4.0. Swift 4.2 renamed many names of the SDK: notifications, keys and constants of UIKit became
members of a type, strings of AVFoundation and Core Animation became types with cases, some methods lost or took a
label. In Swift 4 such a new name is an error ("'bringSubviewToFront' has been renamed to
'bringSubview(toFront:)'"), and nothing but Xcode said so: two such lines of APP-13 passed every other check and
stopped the build of the app (26.12.2026). This gate finds them by text, on any system, in every Swift file of
khandaq-ios:
  1. a name of NAMES, each with the name Swift 4 gives it ("UIApplication.didBecomeActiveNotification" is
     ".UIApplicationDidBecomeActive", "UIAccessibility.isVoiceOverRunning" is "UIAccessibilityIsVoiceOverRunning()");
  2. a form of FORMS: a method renamed (bringSubviewToFront, addChild, pngData), a label added
     (CMTimeMake(value:)), accessibilityTraits used as a set (in Swift 4 it is a number), a case of one of those
     strings written after a dot where the name is a constant in Swift 4 (fillMode = .forwards);
and says for each what Swift 4 writes and where the code here writes it so. A name the SDK took after Swift 4.2
(UIAccessibility.isVideoAutoplayEnabled) has no other name and is left; so is a type with a new name
(NSAttributedString.Key), which Swift 4 takes as well. A comment and the words of a string literal never count; an
interpolation does. The gate fails too when a target builds in another version: the names it finds are then the
ones to write there, and which file builds in which mode is not known to it. What CocoaPods and Xcode leave under
khandaq-ios (SKIPPED: Pods, build, DerivedData, .build) is not the app's Swift and is left.

    python3 -I scripts/check-ios-swift4-names.py --check      check khandaq-ios
    python3 -I scripts/check-ios-swift4-names.py --self-test  the rules and the reading of code on made-up lines
    python3 -I scripts/check-ios-swift4-names.py --list       each name and form, what Swift 4 writes and where

Standard library only.
"""
import os
import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IOS = ROOT / "khandaq-ios"
PROJECT = IOS / "Antidote.xcodeproj" / "project.pbxproj"
# The Swift of khandaq-ios is more than this many files: a gate that finds fewer reads the wrong folder.
LEAST_FILES = 500
# Folders whose Swift is not the app's: what CocoaPods, Xcode and the package manager of Swift put under khandaq-ios,
# at any depth (git ignores them). The pods (SnapKit, SDCAlertView, Yaml) build in their own mode.
SKIPPED = {"Pods", "build", "DerivedData", ".build"}
SWIFT_4 = {"4", "4.0"}
VERSION = re.compile(r'\bSWIFT_VERSION = "?([^";]+)"?;')

# What the reading of code stops at: a comment, a literal (plain, multi-line or raw), a parenthesis.
CODE_STOP = re.compile(r'//|/\*|#*"|[()]')
COMMENT_STOP = re.compile(r"/\*|\*/")

# The names Swift 4.2 gave, by families: the owner (empty for a case written after a dot), the end every member
# takes in Swift 4.2, its members, and the name in Swift 4, where {M} is the member with a capital first letter; a
# member written member=NAME is named NAME in Swift 4.
FAMILIES = (
    ("UIApplication", "Notification",
     "didBecomeActive willResignActive didEnterBackground willEnterForeground didFinishLaunching willTerminate "
     "didReceiveMemoryWarning significantTimeChange backgroundRefreshStatusDidChange "
     "protectedDataWillBecomeUnavailable protectedDataDidBecomeAvailable userDidTakeScreenshot "
     "willChangeStatusBarOrientation didChangeStatusBarOrientation willChangeStatusBarFrame didChangeStatusBarFrame",
     ".UIApplication{M}"),
    ("UIResponder", "Notification",
     "keyboardWillShow keyboardDidShow keyboardWillHide keyboardDidHide keyboardWillChangeFrame keyboardDidChangeFrame",
     ".UI{M}"),
    ("UIWindow", "Notification", "didBecomeVisible didBecomeHidden didBecomeKey didResignKey", ".UIWindow{M}"),
    ("UIDevice", "Notification", "orientationDidChange batteryStateDidChange batteryLevelDidChange "
     "proximityStateDidChange", ".UIDevice{M}"),
    ("UIScreen", "Notification", "didConnect didDisconnect modeDidChange brightnessDidChange capturedDidChange",
     ".UIScreen{M}"),
    ("UITextField", "Notification", "textDidBeginEditing textDidEndEditing textDidChange", ".UITextField{M}"),
    ("UITextView", "Notification", "textDidBeginEditing textDidEndEditing textDidChange", ".UITextView{M}"),
    ("UIContentSizeCategory", "Notification", "didChange", ".UIContentSizeCategory{M}"),
    ("UIPasteboard", "Notification", "changed removed", ".UIPasteboard{M}"),
    ("UIMenuController", "Notification", "willShowMenu didShowMenu willHideMenu didHideMenu menuFrameDidChange",
     ".UIMenuController{M}"),
    ("UITableView", "Notification", "selectionDidChange", ".UITableView{M}"),
    ("UIViewController", "Notification", "showDetailTargetDidChange", ".UIViewController{M}"),
    ("UIAccessibility", "Notification",
     "voiceOverStatusDidChange monoAudioStatusDidChange closedCaptioningStatusDidChange invertColorsStatusDidChange "
     "guidedAccessStatusDidChange boldTextStatusDidChange grayscaleStatusDidChange reduceTransparencyStatusDidChange "
     "reduceMotionStatusDidChange darkerSystemColorsStatusDidChange switchControlStatusDidChange "
     "speakSelectionStatusDidChange speakScreenStatusDidChange shakeToUndoDidChange assistiveTouchStatusDidChange "
     "hearingDevicePairedEarDidChange elementFocused announcementDidFinish", ".UIAccessibility{M}"),
    ("AVAudioSession", "Notification",
     "interruption routeChange mediaServicesWereLost mediaServicesWereReset silenceSecondaryAudioHint",
     ".AVAudioSession{M}"),
    ("AVPlayerItem", "Notification",
     "didPlayToEndTime failedToPlayToEndTime playbackStalled timeJumped newAccessLogEntry newErrorLogEntry",
     ".AVPlayerItem{M}"),
    ("AVCaptureSession", "Notification", "runtimeError didStartRunning didStopRunning wasInterrupted "
     "interruptionEnded", ".AVCaptureSession{M}"),
    ("AVCaptureDevice", "Notification", "wasConnected wasDisconnected subjectAreaDidChange", ".AVCaptureDevice{M}"),
    ("UIResponder", "UserInfoKey", "keyboardFrameBegin keyboardFrameEnd keyboardAnimationDuration "
     "keyboardAnimationCurve keyboardIsLocal", "UI{M}UserInfoKey"),
    ("UIContentSizeCategory", "", "newValueUserInfoKey=UIContentSizeCategoryNewValueKey", ""),
    ("UIAccessibility", "UserInfoKey",
     "announcementStringValue=UIAccessibilityAnnouncementKeyStringValue "
     "announcementWasSuccessful=UIAccessibilityAnnouncementKeyWasSuccessful "
     "focusedElement=UIAccessibilityFocusedElementKey unfocusedElement=UIAccessibilityUnfocusedElementKey "
     "assistiveTechnology=UIAccessibilityAssistiveTechnologyKey", ""),
    ("UIAccessibility", "",
     "isVoiceOverRunning isSwitchControlRunning isAssistiveTouchRunning isMonoAudioEnabled isClosedCaptioningEnabled "
     "isInvertColorsEnabled isGuidedAccessEnabled isBoldTextEnabled isGrayscaleEnabled isReduceTransparencyEnabled "
     "isReduceMotionEnabled isSpeakSelectionEnabled isSpeakScreenEnabled isShakeToUndoEnabled hearingDevicePairedEar "
     "isDarkerSystemColorsEnabled=UIAccessibilityDarkerSystemColorsEnabled()", "UIAccessibility{M}()"),
    ("UIAccessibility", "",
     "post=UIAccessibilityPostNotification(_:_:) focusedElement=UIAccessibilityFocusedElement(_:) "
     "convertToScreenCoordinates=UIAccessibilityConvertFrameToScreenCoordinates(_:_:) "
     "zoomFocusChanged=UIAccessibilityZoomFocusChanged(_:_:_:) "
     "registerGestureConflictWithZoom=UIAccessibilityRegisterGestureConflictWithZoom() "
     "requestGuidedAccessSession=UIAccessibilityRequestGuidedAccessSession(_:_:)", ""),
    ("UIAccessibility.Notification", "", "announcement=UIAccessibilityAnnouncementNotification", ""),
    ("", "", "screenChanged layoutChanged pageScrolled pauseAssistiveTechnology resumeAssistiveTechnology",
     "UIAccessibility{M}Notification"),
    ("", "", "notificationVoiceOver=UIAccessibilityNotificationVoiceOverIdentifier "
     "notificationSwitchControl=UIAccessibilityNotificationSwitchControlIdentifier", ""),
    ("UIAccessibilityTraits", "",
     "none button link header searchField image selected playsSound keyboardKey staticText summaryElement notEnabled "
     "updatesFrequently startsMediaSession adjustable allowsDirectInteraction causesPageTurn tabBar",
     "UIAccessibilityTrait{M}"),
    ("", "",
     "accessibilitySpeechPunctuation=UIAccessibilitySpeechAttributePunctuation "
     "accessibilitySpeechLanguage=UIAccessibilitySpeechAttributeLanguage "
     "accessibilitySpeechPitch=UIAccessibilitySpeechAttributePitch "
     "accessibilitySpeechQueueAnnouncement=UIAccessibilitySpeechAttributeQueueAnnouncement "
     "accessibilitySpeechIPANotation=UIAccessibilitySpeechAttributeIPANotation "
     "accessibilityTextHeadingLevel=UIAccessibilityTextAttributeHeadingLevel "
     "accessibilityTextCustom=UIAccessibilityTextAttributeCustom", ""),
    ("UIView", "", "layoutFittingCompressedSize=UILayoutFittingCompressedSize "
     "layoutFittingExpandedSize=UILayoutFittingExpandedSize noIntrinsicMetric=UIViewNoIntrinsicMetric", ""),
    ("UITableView", "", "automaticDimension=UITableViewAutomaticDimension indexSearch=UITableViewIndexSearch", ""),
    ("UICollectionViewFlowLayout", "", "automaticSize=UICollectionViewFlowLayoutAutomaticSize", ""),
    ("UICollectionView", "", "elementKindSectionHeader=UICollectionElementKindSectionHeader "
     "elementKindSectionFooter=UICollectionElementKindSectionFooter", ""),
    ("UIApplication", "", "openSettingsURLString backgroundFetchIntervalMinimum backgroundFetchIntervalNever",
     "UIApplication{M}"),
    ("UIBackgroundTaskIdentifier", "", "invalid=UIBackgroundTaskInvalid", ""),
    ("UIWindow.Level", "", "normal alert statusBar", "UIWindowLevel{M}"),
    ("UIScrollView.DecelerationRate", "", "normal fast", "UIScrollViewDecelerationRate{M}"),
    ("NSUnderlineStyle", "", "single thick double", "NSUnderlineStyle.style{M}"),
    ("CMTime", "", "zero invalid indefinite positiveInfinity negativeInfinity", "kCMTime{M}"),
    ("CMTimeRange", "", "zero invalid", "kCMTimeRange{M}"),
    ("CAMediaTimingFunctionName", "", "linear easeIn easeOut easeInEaseOut default", "kCAMediaTimingFunction{M}"),
    ("CAMediaTimingFillMode", "", "forwards backwards both removed", "kCAFillMode{M}"),
    ("CAShapeLayerLineCap", "", "butt round square", "kCALineCap{M}"),
    ("CAShapeLayerLineJoin", "", "miter round bevel", "kCALineJoin{M}"),
    ("CAShapeLayerFillRule", "", "nonZero evenOdd", "kCAFillRule{M}"),
    ("CALayerContentsGravity", "", "center top bottom left right topLeft topRight bottomLeft bottomRight resize "
     "resizeAspect resizeAspectFill", "kCAGravity{M}"),
    ("CALayerContentsFilter", "", "nearest linear trilinear", "kCAFilter{M}"),
    ("CAGradientLayerType", "", "axial radial", "kCAGradientLayer{M}"),
    ("CATransitionType", "", "fade moveIn push reveal", "kCATransition{M}"),
    ("CATransitionSubtype", "", "fromRight fromLeft fromTop fromBottom", "kCATransition{M}"),
    ("CAAnimationCalculationMode", "", "linear discrete paced cubic cubicPaced", "kCAAnimation{M}"),
    ("AVAudioSession.Category", "", "ambient soloAmbient playback record playAndRecord multiRoute",
     "AVAudioSessionCategory{M}"),
    ("AVAudioSession.Mode", "", "default voiceChat gameChat videoRecording measurement moviePlayback videoChat "
     "spokenAudio", "AVAudioSessionMode{M}"),
    ("AVAudioSession.Port", "", "lineIn builtInMic headsetMic lineOut headphones bluetoothA2DP builtInReceiver "
     "builtInSpeaker carAudio airPlay bluetoothLE bluetoothHFP HDMI usbAudio=AVAudioSessionPortUSBAudio",
     "AVAudioSessionPort{M}"),
    ("UIImagePickerController.InfoKey", "", "mediaType originalImage editedImage cropRect mediaURL referenceURL "
     "mediaMetadata livePhoto imageURL phAsset=UIImagePickerControllerPHAsset", "UIImagePickerController{M}"),
    ("RunLoop.Mode", "", "common=RunLoopMode.commonModes default=RunLoopMode.defaultRunLoopMode "
     "tracking=RunLoopMode.UITrackingRunLoopMode", ""),
)

# The forms of Swift 4.2 that are no name of their own: what it is, the form, what Swift 4 writes, and how to find
# where the code writes that.
_AV_MODES = "voiceChat|gameChat|videoRecording|measurement|moviePlayback|videoChat|spokenAudio"
_AV_PORTS = ("lineIn|builtInMic|headsetMic|lineOut|headphones|bluetoothA2DP|builtInReceiver|builtInSpeaker|carAudio"
             "|airPlay|bluetoothLE|bluetoothHFP|HDMI|usbAudio")
_CA_STRINGS = ("fillMode|lineCap|lineJoin|fillRule|contentsGravity|calculationMode|magnificationFilter"
               "|minificationFilter")
_PICKED = "mediaType|originalImage|editedImage|cropRect|mediaURL|referenceURL|mediaMetadata|livePhoto|phAsset|imageURL"
FORMS = (
    ("bringSubviewToFront(_:)", r"bringSubviewToFront\(", "bringSubview(toFront:)", r"bringSubview\(toFront:"),
    ("sendSubviewToBack(_:)", r"sendSubviewToBack\(", "sendSubview(toBack:)", r"sendSubview\(toBack:"),
    ("addChild(_:)", r"addChild\(\s*[\w.!?]+\s*\)", "addChildViewController(_:)", r"addChildViewController\("),
    ("removeFromParent()", r"removeFromParent\(\)", "removeFromParentViewController()",
     r"removeFromParentViewController\(\)"),
    ("didMove(toParent:) and willMove(toParent:)", r"(?:did|will)Move\(toParent\b",
     "didMove(toParentViewController:) and willMove(toParentViewController:)",
     r"(?:did|will)Move\(toParentViewController\b"),
    (".pngData()", r"\.pngData\(\)", "UIImagePNGRepresentation(_:)", r"UIImagePNGRepresentation\("),
    (".jpegData(compressionQuality:)", r"\.jpegData\(compressionQuality:", "UIImageJPEGRepresentation(_:_:)",
     r"UIImageJPEGRepresentation\("),
    (".inset(by:)", r"\.inset\(by:", "UIEdgeInsetsInsetRect(_:_:)", r"UIEdgeInsetsInsetRect\("),
    ("CMTimeMake(value:timescale:)", r"CMTimeMake\(\s*value:", "CMTimeMake(_:_:)", r"CMTimeMake\((?!\s*value:)"),
    ("CMTimeMakeWithSeconds(_:preferredTimescale:)", r"CMTimeMakeWithSeconds\([^\n]*\bpreferredTimescale:",
     "CMTimeMakeWithSeconds(_:_:)", r"CMTimeMakeWithSeconds\((?![^\n]*\bpreferredTimescale:)"),
    ("CMTimeRangeMake(start:duration:)", r"CMTimeRangeMake\(\s*start:", "CMTimeRangeMake(_:_:)",
     r"CMTimeRangeMake\((?!\s*start:)"),
    ("accessibilityTraits as a set",
     r"accessibilityTraits\s*(?:\.\s*(?:contains|insert|remove|formUnion|formIntersection|formSymmetricDifference"
     r"|subtract|union|intersection|symmetricDifference|update|isSuperset|isSubset|isDisjoint|isEmpty|rawValue)\b"
     r"|(?:=|==|!=|\+=|-=)\s*\[|(?:=|==|!=)\s*\.[a-z])",
     "a number: = UIAccessibilityTraitButton | UIAccessibilityTraitSelected to set, |= to add, &= ~ to take away, "
     "& UIAccessibilityTraitSelected != 0 to ask", r"accessibilityTraits\s*\|=\s*UIAccessibilityTrait"),
    ("windowLevel = .statusBar", r"windowLevel\s*(?:=|==|!=|<=|>=|<|>)\s*\.(?:normal|alert|statusBar)\b",
     "UIWindowLevelNormal, UIWindowLevelAlert, UIWindowLevelStatusBar", r"UIWindowLevel(?:Normal|Alert|StatusBar)\b"),
    ("decelerationRate = .fast", r"decelerationRate\s*=\s*\.(?:normal|fast)\b",
     "UIScrollViewDecelerationRateNormal, UIScrollViewDecelerationRateFast",
     r"UIScrollViewDecelerationRate(?:Normal|Fast)\b"),
    ("forMode: .common", r"forMode:\s*\.(?:common|default|tracking)\b",
     "forMode: .commonModes, .defaultRunLoopMode, .UITrackingRunLoopMode",
     r"forMode:\s*\.(?:commonModes|defaultRunLoopMode|UITrackingRunLoopMode)\b"),
    ("run(mode: .default)", r"run\(mode:\s*\.(?:default|common|tracking)\b",
     "run(mode: RunLoopMode.defaultRunLoopMode, before:)", r"run\(mode:\s*RunLoopMode\.\w+"),
    ("setCategory(.playAndRecord)", r"setCategory\(\s*\.(?:ambient|soloAmbient|playback|record|playAndRecord"
     r"|multiRoute)\b", "setCategory(AVAudioSessionCategoryPlayAndRecord) and its kin",
     r"setCategory\(\s*AVAudioSessionCategory\w+"),
    ("setMode(.default)", r"setMode\(\s*\.(?:default|" + _AV_MODES + r")\b",
     "setMode(AVAudioSessionModeDefault) and its kin", r"setMode\(\s*AVAudioSessionMode\w+"),
    ("mode: .voiceChat", r"mode:\s*\.(?:" + _AV_MODES + r")\b", "mode: AVAudioSessionModeVoiceChat and its kin",
     r"mode:\s*AVAudioSessionMode\w+"),
    ("portType == .builtInSpeaker", r"portType\s*(?:==|!=)\s*\.(?:" + _AV_PORTS + r")\b",
     "portType == AVAudioSessionPortBuiltInSpeaker and its kin", r"portType\s*(?:==|!=)\s*AVAudioSessionPort\w+"),
    ("CAMediaTimingFunction(name: .easeOut)",
     r"CAMediaTimingFunction\(\s*name:\s*\.(?:linear|easeIn|easeOut|easeInEaseOut|default)\b",
     "CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut) and its kin",
     r"CAMediaTimingFunction\(\s*name:\s*kCAMediaTimingFunction\w+"),
    ("a layer's string set after a dot", r"(?:" + _CA_STRINGS + r")\s*=\s*\.[a-z]\w*",
     "its constant: kCAFillModeForwards, kCALineCapRound, kCAGravityResizeAspectFill and their kin",
     r"(?:" + _CA_STRINGS + r")\s*=\s*kCA\w+"),
    ("a gradient's type or a transition's subtype set after a dot",
     r"\.(?:type\s*=\s*\.(?:axial|radial)|subtype\s*=\s*\.from(?:Right|Left|Top|Bottom))\b",
     "kCAGradientLayerAxial, kCAGradientLayerRadial, kCATransitionFromRight and their kin",
     r"\.(?:sub)?type\s*=\s*kCA\w+"),
    ("info[.originalImage]", r"\[\s*\.(?:" + _PICKED + r")\s*\]",
     "info[UIImagePickerControllerOriginalImage] and its kin", r"\[\s*UIImagePickerController[A-Z]\w*\s*\]"),
)


def _names(families):
    """Each name of Swift 4.2 in `families` with its name in Swift 4."""
    names = {}
    for owner, end, members, swift4 in families:
        for member in members.split():
            member, _, given = member.partition("=")
            name = (owner + "." if owner else ".") + member + end
            names[name] = given or swift4.replace("{M}", member[0].upper() + member[1:])
    return names


NAMES = _names(FAMILIES)


def _name_regex(names):
    """One pattern for all of `names`, the members of an owner together; None when there is none."""
    owners = {}
    for name in names:
        owner, _, member = name.rpartition(".")
        owners.setdefault(owner, []).append(member)
    if not owners:
        return None
    groups = [re.escape(owner) + r"\.(?:" + "|".join(re.escape(m) for m in sorted(members, key=len, reverse=True))
              + ")" for owner, members in owners.items()]
    return re.compile("(?:" + "|".join(sorted(groups, key=len, reverse=True)) + r")(?!\w)")


NAME_RE = _name_regex(NAMES)
FORM_RES = [(name, re.compile(form), swift4, re.compile(where)) for name, form, swift4, where in FORMS]


def code_only(text):
    """`text` with its comments and the words of its string literals turned to spaces, its new lines kept: what is
    left is the code, an interpolation included."""
    spans = []
    _code(text, 0, spans, nested=False)
    pieces, at = [], 0
    for start, end in spans:
        pieces.append(text[at:start])
        pieces.append(re.sub(r"[^\n]", " ", text[start:end]))
        at = end
    pieces.append(text[at:])
    return "".join(pieces)


def _code(text, i, spans, nested):
    """Reads code from `i` to its end or, `nested`, to the parenthesis that ends an interpolation; the offset after."""
    depth = 0
    while True:
        found = CODE_STOP.search(text, i)
        if not found:
            return len(text)
        token, i = found.group(0), found.start()
        if token == "//":
            end = text.find("\n", i)
            end = len(text) if end < 0 else end
            spans.append((i, end))
            i = end
        elif token == "/*":
            end = _comment_end(text, i)
            spans.append((i, end))
            i = end
        elif token.endswith('"'):
            i = _literal(text, i, spans)
        elif not nested:
            i += 1
        elif token == "(":
            depth += 1
            i += 1
        elif depth == 0:
            return i + 1
        else:
            depth -= 1
            i += 1


def _comment_end(text, i):
    """The offset after the block comment at `i`, the comments inside it included."""
    depth = 0
    for found in COMMENT_STOP.finditer(text, i):
        depth += 1 if found.group(0) == "/*" else -1
        if depth == 0:
            return found.end()
    return len(text)


def _literal(text, i, spans):
    """Reads the literal at `i`, plain, multi-line or raw (#"...", where only \\#( interpolates), its words into
    `spans`; the offset after it. A plain literal left open ends with its line."""
    hashes = 0
    while text[i] == "#":
        hashes += 1
        i += 1
    multi = text.startswith('"""', i)
    i += 3 if multi else 1
    escape = "\\" + "#" * hashes
    close = ('"""' if multi else '"') + "#" * hashes
    stop = re.compile(re.escape(escape) + "|" + re.escape(close) + ("" if multi else "|\n"))
    words = i
    while True:
        found = stop.search(text, i)
        if not found:
            spans.append((words, len(text)))
            return len(text)
        token, at = found.group(0), found.start()
        if token == escape:
            if text.startswith("(", found.end()):
                spans.append((words, at))
                i = _code(text, found.end() + 1, spans, nested=True)
                words = i
            else:
                i = found.end() + 1
            continue
        spans.append((words, at))
        return at if token == "\n" else found.end()


def mode_problem(project):
    """None when every SWIFT_VERSION of the project file `project` is 4.0, else why the gate cannot hold."""
    versions = [version.strip() for version in VERSION.findall(project)]
    if not versions:
        return "no SWIFT_VERSION in the project: the mode the app builds in is not known"
    other = [version for version in versions if version not in SWIFT_4]
    if other:
        return (f"SWIFT_VERSION {', '.join(sorted(set(other)))} in the project ({len(other)} of {len(versions)}): "
                "the names this gate finds are the ones to write in Swift 4.2 and later, and which file builds in "
                "which mode is not known to it; bring it along with that change")
    return None


def _key(swift4):
    """The name `swift4` of Swift 4 as the code writes it: no dot before it, nothing a call takes after it."""
    return re.match(r"\.?([A-Za-z_][\w.]*)", swift4).group(1)


def _keys(keys):
    """One pattern for the names of Swift 4 `keys` as the code writes them."""
    return re.compile("(?:" + "|".join(re.escape(key) for key in sorted(keys, key=len, reverse=True)) + r")(?!\w)")


def _after_word(code, match):
    """Whether `match` begins inside a word, as `ThebringSubviewToFront(` would."""
    start = match.start()
    return match.group(0)[0].isalnum() and start > 0 and (code[start - 1].isalnum() or code[start - 1] == "_")


def _line(code, offset):
    return code.count("\n", 0, offset) + 1


def findings(code):
    """Each name and form of Swift 4.2 in `code`, read by code_only already: its line, what it is, the text found,
    what Swift 4 writes, and how to find where the code writes that."""
    found = []
    if NAME_RE:
        for match in NAME_RE.finditer(code):
            if not _after_word(code, match):
                name = match.group(0)
                found.append((_line(code, match.start()), name, name, NAMES[name], _keys([_key(NAMES[name])])))
    for name, form, swift4, where in FORM_RES:
        for match in form.finditer(code):
            if not _after_word(code, match):
                found.append((_line(code, match.start()), name, match.group(0), swift4, where))
    return sorted(found, key=lambda hit: (hit[0], hit[1]))


def _first(codes, where):
    """Where the code first writes what `where` finds, as file:line; None when nowhere."""
    for path, code in codes:
        for match in where.finditer(code):
            if not _after_word(code, match):
                return f"{path.relative_to(ROOT).as_posix()}:{_line(code, match.start())}"
    return None


def swift_files(root):
    """Every Swift file under `root`, in order, but those in a folder of SKIPPED, at any depth."""
    paths = []
    for folder, folders, files in os.walk(root):
        folders[:] = [name for name in folders if name not in SKIPPED]
        paths += [Path(folder) / name for name in files if name.endswith(".swift")]
    return sorted(paths)


def _read():
    return [(path, code_only(path.read_text(encoding="utf-8"))) for path in swift_files(IOS)]


def check():
    failures = []
    if PROJECT.is_file():
        problem = mode_problem(PROJECT.read_text(encoding="utf-8"))
        if problem:
            failures.append(problem)
    else:
        failures.append(f"{PROJECT.relative_to(ROOT).as_posix()} is not there: the mode the app builds in is not known")
    codes = _read()
    if len(codes) < LEAST_FILES:
        failures.append(f"{IOS.relative_to(ROOT).as_posix()}: {len(codes)} Swift files, fewer than {LEAST_FILES}")
    places = {}
    for path, code in codes:
        for line, _, text, swift4, where in findings(code):
            if where.pattern not in places:
                places[where.pattern] = _first(codes, where)
            place = places[where.pattern]
            failures.append(f"{path.relative_to(ROOT).as_posix()}:{line}: {text.strip()} is Swift 4.2; this app "
                            f"builds in Swift 4, which writes {swift4}" + (f", as {place} does" if place else ""))
    if failures:
        print("check-ios-swift4-names: FAILED")
        for failure in failures:
            print("  - " + failure)
        return 1
    print(f"check-ios-swift4-names: ok ({len(codes)} files, {len(NAMES)} names and {len(FORMS)} forms of Swift 4.2)")
    return 0


def listing():
    codes = _read()
    seen = {}

    def saw(what, path, code, offset):
        first, count = seen.get(what, (f"{path.relative_to(ROOT).as_posix()}:{_line(code, offset)}", 0))
        seen[what] = (first, count + 1)

    keys = _keys({_key(swift4) for swift4 in NAMES.values()}) if NAMES else None
    for path, code in codes:
        for match in keys.finditer(code) if keys else ():
            if not _after_word(code, match):
                saw(match.group(0), path, code, match.start())
        for name, _, _, where in FORM_RES:
            for match in where.finditer(code):
                if not _after_word(code, match):
                    saw(name, path, code, match.start())
    print(f"check-ios-swift4-names: {len(NAMES)} names and {len(FORMS)} forms of Swift 4.2, what Swift 4 writes, "
          "and where khandaq-ios writes it so")
    rows = [(name, swift4, _key(swift4)) for name, swift4 in NAMES.items()]
    rows += [(name, swift4, name) for name, _, swift4, _ in FORM_RES]
    for name, swift4, what in rows:
        place = f" ({seen[what][1]} times; {seen[what][0]})" if what in seen else ""
        print(f"  {name} -> {swift4}{place}")
    return 0


# The lines the gate must find, each with what it finds there, and the same line as Swift 4 writes it, where it
# must find nothing.
PROBES = (
    ("host.bringSubviewToFront(overlay)", ["bringSubviewToFront(_:)"], "host.bringSubview(toFront: overlay)"),
    ("view.sendSubviewToBack(shade)", ["sendSubviewToBack(_:)"], "view.sendSubview(toBack: shade)"),
    ("addChild(sheet)", ["addChild(_:)"], "addChildViewController(sheet)"),
    ("sheet.didMove(toParent: self)", ["didMove(toParent:) and willMove(toParent:)"],
     "sheet.didMove(toParentViewController: self)"),
    ("override func willMove(toParent parent: UIViewController?) {", ["didMove(toParent:) and willMove(toParent:)"],
     "override func willMove(toParentViewController parent: UIViewController?) {"),
    ("child.removeFromParent()", ["removeFromParent()"], "child.removeFromParentViewController()"),
    ("let data = image.pngData()", [".pngData()"], "let data = UIImagePNGRepresentation(image)"),
    ("let data = image.jpegData(compressionQuality: 0.8)", [".jpegData(compressionQuality:)"],
     "let data = UIImageJPEGRepresentation(image, 0.8)"),
    ("let inner = bounds.inset(by: insets)", [".inset(by:)"], "let inner = UIEdgeInsetsInsetRect(bounds, insets)"),
    ("UIAccessibility.post(notification: .screenChanged, argument: title)", [".screenChanged", "UIAccessibility.post"],
     "UIAccessibilityPostNotification(UIAccessibilityScreenChangedNotification, title)"),
    ("UIAccessibility.post(notification: UIAccessibility.Notification.announcement, argument: text)",
     ["UIAccessibility.Notification.announcement", "UIAccessibility.post"],
     "UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, text)"),
    ("if UIAccessibility.isVoiceOverRunning {", ["UIAccessibility.isVoiceOverRunning"],
     "if UIAccessibilityIsVoiceOverRunning() {"),
    ("guard !UIAccessibility.isReduceMotionEnabled else { return }", ["UIAccessibility.isReduceMotionEnabled"],
     "guard !UIAccessibilityIsReduceMotionEnabled() else { return }"),
    ("let darker = UIAccessibility.isDarkerSystemColorsEnabled", ["UIAccessibility.isDarkerSystemColorsEnabled"],
     "let darker = UIAccessibilityDarkerSystemColorsEnabled()"),
    ("let focused = UIAccessibility.focusedElement(using: .notificationVoiceOver)",
     [".notificationVoiceOver", "UIAccessibility.focusedElement"],
     "let focused = UIAccessibilityFocusedElement(UIAccessibilityNotificationVoiceOverIdentifier)"),
    ("center.addObserver(self, selector: #selector(changed), "
     "name: UIAccessibility.voiceOverStatusDidChangeNotification, object: nil)",
     ["UIAccessibility.voiceOverStatusDidChangeNotification"],
     "center.addObserver(self, selector: #selector(changed), name: .UIAccessibilityVoiceOverStatusDidChange, "
     "object: nil)"),
    ("let said = note.userInfo?[UIAccessibility.announcementStringValueUserInfoKey] as? String",
     ["UIAccessibility.announcementStringValueUserInfoKey"],
     "let said = note.userInfo?[UIAccessibilityAnnouncementKeyStringValue] as? String"),
    ("row.accessibilityTraits = UIAccessibilityTraits.button", ["UIAccessibilityTraits.button"],
     "row.accessibilityTraits = UIAccessibilityTraitButton"),
    ("button.accessibilityTraits = .button", ["accessibilityTraits as a set"],
     "button.accessibilityTraits = UIAccessibilityTraitButton"),
    ("label.accessibilityTraits = [.header, .staticText]", ["accessibilityTraits as a set"],
     "label.accessibilityTraits = UIAccessibilityTraitHeader | UIAccessibilityTraitStaticText"),
    ("chip.accessibilityTraits.insert(.selected)", ["accessibilityTraits as a set"],
     "chip.accessibilityTraits |= UIAccessibilityTraitSelected"),
    ("chip.accessibilityTraits.remove(.selected)", ["accessibilityTraits as a set"],
     "chip.accessibilityTraits &= ~UIAccessibilityTraitSelected"),
    ("XCTAssertTrue(chip.accessibilityTraits.contains(.selected))", ["accessibilityTraits as a set"],
     "XCTAssertTrue(chip.accessibilityTraits & UIAccessibilityTraitSelected != 0)"),
    ("let spoken = [NSAttributedString.Key.accessibilitySpeechLanguage: \"ar\"]", [".accessibilitySpeechLanguage"],
     "let spoken = [NSAttributedStringKey(rawValue: UIAccessibilitySpeechAttributeLanguage): \"ar\"]"),
    ("let queued = [.accessibilitySpeechQueueAnnouncement: true] as [NSAttributedString.Key: Any]",
     [".accessibilitySpeechQueueAnnouncement"],
     "let queued = [NSAttributedStringKey(rawValue: UIAccessibilitySpeechAttributeQueueAnnouncement): true]"),
    ("name: UIApplication.didBecomeActiveNotification, object: nil)", ["UIApplication.didBecomeActiveNotification"],
     "name: .UIApplicationDidBecomeActive, object: nil)"),
    ("name: UIResponder.keyboardWillShowNotification, object: nil)", ["UIResponder.keyboardWillShowNotification"],
     "name: NSNotification.Name.UIKeyboardWillShow, object: nil)"),
    ("let end = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect",
     ["UIResponder.keyboardFrameEndUserInfoKey"], "let end = note.userInfo?[UIKeyboardFrameEndUserInfoKey] as? CGRect"),
    ("name: UIContentSizeCategory.didChangeNotification, object: nil)", ["UIContentSizeCategory.didChangeNotification"],
     "name: .UIContentSizeCategoryDidChange, object: nil)"),
    ("name: UITextField.textDidChangeNotification, object: field)", ["UITextField.textDidChangeNotification"],
     "name: .UITextFieldTextDidChange, object: field)"),
    ("name: AVAudioSession.interruptionNotification, object: nil)", ["AVAudioSession.interruptionNotification"],
     "name: .AVAudioSessionInterruption, object: nil)"),
    ("name: AVPlayerItem.didPlayToEndTimeNotification, object: item)", ["AVPlayerItem.didPlayToEndTimeNotification"],
     "name: .AVPlayerItemDidPlayToEndTime, object: item)"),
    ("name: AVCaptureSession.runtimeErrorNotification, object: session)", ["AVCaptureSession.runtimeErrorNotification"],
     "name: .AVCaptureSessionRuntimeError, object: session)"),
    ("tableView.rowHeight = UITableView.automaticDimension", ["UITableView.automaticDimension"],
     "tableView.rowHeight = UITableViewAutomaticDimension"),
    ("let size = cell.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)",
     ["UIView.layoutFittingCompressedSize"], "let size = cell.systemLayoutSizeFitting(UILayoutFittingCompressedSize)"),
    ("let settings = URL(string: UIApplication.openSettingsURLString)", ["UIApplication.openSettingsURLString"],
     "let settings = URL(string: UIApplicationOpenSettingsURLString)"),
    ("window.windowLevel = UIWindow.Level.alert + 1", ["UIWindow.Level.alert"],
     "window.windowLevel = UIWindowLevelAlert + 1"),
    ("window.windowLevel = .statusBar", ["windowLevel = .statusBar"], "window.windowLevel = UIWindowLevelStatusBar"),
    ("scroll.decelerationRate = .fast", ["decelerationRate = .fast"],
     "scroll.decelerationRate = UIScrollViewDecelerationRateFast"),
    ("RunLoop.main.add(timer, forMode: .common)", ["forMode: .common"],
     "RunLoop.main.add(timer, forMode: .commonModes)"),
    ("link.add(to: .main, forMode: RunLoop.Mode.common)", ["RunLoop.Mode.common"],
     "link.add(to: .main, forMode: RunLoopMode.commonModes)"),
    ("_ = RunLoop.main.run(mode: .default, before: Date())", ["run(mode: .default)"],
     "_ = RunLoop.main.run(mode: RunLoopMode.defaultRunLoopMode, before: Date())"),
    ("try session.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])",
     ["mode: .voiceChat", "setCategory(.playAndRecord)"],
     "try session.setCategory(AVAudioSessionCategoryPlayAndRecord, mode: AVAudioSessionModeVoiceChat, options: "
     "[.allowBluetooth])"),
    ("try session.setMode(.default)", ["setMode(.default)"], "try session.setMode(AVAudioSessionModeDefault)"),
    ("let category = AVAudioSession.Category.playback", ["AVAudioSession.Category.playback"],
     "let category = AVAudioSessionCategoryPlayback"),
    ("return outputs.contains { $0.portType == .builtInSpeaker }", ["portType == .builtInSpeaker"],
     "return outputs.contains { $0.portType == AVAudioSessionPortBuiltInSpeaker }"),
    ("shake.timingFunction = CAMediaTimingFunction(name: .easeOut)", ["CAMediaTimingFunction(name: .easeOut)"],
     "shake.timingFunction = CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut)"),
    ("shake.timingFunction = CAMediaTimingFunction(name: CAMediaTimingFunctionName.easeOut)",
     ["CAMediaTimingFunctionName.easeOut"],
     "shake.timingFunction = CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut)"),
    ("animation.fillMode = .backwards", ["a layer's string set after a dot"],
     "animation.fillMode = kCAFillModeBackwards"),
    ("ring.lineCap = .round", ["a layer's string set after a dot"], "ring.lineCap = kCALineCapRound"),
    ("layer.contentsGravity = .resizeAspectFill", ["a layer's string set after a dot"],
     "layer.contentsGravity = kCAGravityResizeAspectFill"),
    ("layer.type = .radial", ["a gradient's type or a transition's subtype set after a dot"],
     "layer.type = kCAGradientLayerRadial"),
    ("writer.endSession(atSourceTime: CMTime.zero)", ["CMTime.zero"], "writer.endSession(atSourceTime: kCMTimeZero)"),
    ("let at = CMTimeMake(value: 2, timescale: 10)", ["CMTimeMake(value:timescale:)"], "let at = CMTimeMake(2, 10)"),
    ("let at = CMTimeMakeWithSeconds(seconds, preferredTimescale: 600)",
     ["CMTimeMakeWithSeconds(_:preferredTimescale:)"],
     "let at = CMTimeMakeWithSeconds(seconds, 600)"),
    ("let range = CMTimeRangeMake(start: start, duration: length)", ["CMTimeRangeMake(start:duration:)"],
     "let range = CMTimeRangeMake(start, length)"),
    ("attributes[.underlineStyle] = NSUnderlineStyle.single.rawValue", ["NSUnderlineStyle.single"],
     "attributes[.underlineStyle] = NSUnderlineStyle.styleSingle.rawValue"),
    ("guard let image = info[.originalImage] as? UIImage else { return }", ["info[.originalImage]"],
     "guard let image = info[UIImagePickerControllerOriginalImage] as? UIImage else { return }"),
    ("let image = info[UIImagePickerController.InfoKey.editedImage] as? UIImage",
     ["UIImagePickerController.InfoKey.editedImage"],
     "let image = info[UIImagePickerControllerEditedImage] as? UIImage"),
    ("var task = UIBackgroundTaskIdentifier.invalid", ["UIBackgroundTaskIdentifier.invalid"],
     "var task = UIBackgroundTaskInvalid"),
    ("forSupplementaryViewOfKind: UICollectionView.elementKindSectionHeader, withReuseIdentifier: id)",
     ["UICollectionView.elementKindSectionHeader"],
     "forSupplementaryViewOfKind: UICollectionElementKindSectionHeader, withReuseIdentifier: id)"),
    ("let label = \"\\(view.bringSubviewToFront(badge))\"", ["bringSubviewToFront(_:)"],
     "let label = \"\\(view.bringSubview(toFront: badge))\""),
)

# Lines with no name of Swift 4.2 in their code: names the SDK took after it, with one name; types Swift 4 takes by
# their new names; look-alikes; comments and the words of literals.
CLEAN = (
    ("a setting that came after Swift 4.2", "if UIAccessibility.isVideoAutoplayEnabled { play() }"),
    ("its notification", "name: UIAccessibility.videoAutoplayStatusDidChangeNotification, object: nil)"),
    ("more settings after it", "let plain = UIAccessibility.shouldDifferentiateWithoutColor || "
     "UIAccessibility.buttonShapesEnabled || UIAccessibility.prefersCrossFadeTransitions"),
    ("a key after it", "NSAttributedStringKey.accessibilitySpeechAnnouncementPriority: UIAccessibilityPriority.low,"),
    ("a key after it, after a dot",
     "let spelled = [.accessibilitySpeechSpellOut: true] as [NSAttributedString.Key: Any]"),
    ("a constant after it", "let url = URL(string: UIApplication.openNotificationSettingsURLString)"),
    ("a scene after it", "name: UIScene.didActivateNotification, object: nil)"),
    ("the traits as a type", "var traits: UIAccessibilityTraits = UIAccessibilityTraitNone"),
    ("types Swift 4 takes by their new names",
     "let attributes: [NSAttributedString.Key: Any] = [.foregroundColor: ink]; if pan.state == .began { begin() }"),
    ("a gesture's state by its type", "guard recognizer.state == UIGestureRecognizer.State.ended else { return }"),
    ("the session's options by their type", "let options: AVAudioSession.CategoryOptions = [.mixWithOthers]"),
    ("the inset of a rectangle by numbers", "let inner = bounds.insetBy(dx: 4, dy: 4)"),
    ("a time of seconds", "let at = CMTime(seconds: 1, preferredTimescale: 600)"),
    ("a case of our own", "case .invalid: return .invalid(\"empty\")"),
    ("a mode of our own", "let fit = AirCallStage.contentRect(frame: frame, in: stage, mode: .fit)"),
    ("a set mode of our own", "setMode(glyph: \"reply\", title: title, spoken: title, inTransit: false)"),
    ("a method of our own named so", "func addChild(_ node: Node) { nodes.append(node) }"),
    ("a child of a progress", "progress.addChild(loading, withPendingUnitCount: 1)"),
    ("more children", "parent.addChildren(nodes); let all = controller.childViewControllers"),
    ("a selector of the Swift 4 name", "let cut = #selector(UIViewController.removeFromParentViewController)"),
    ("the traits as numbers", "if accessibilityTraits & UIAccessibilityTraitSelected != 0 { "
     "accessibilityTraits |= UIAccessibilityTraitHeader }"),
    ("the traits of the super class", "return super.accessibilityTraits | UIAccessibilityTraitHeader"),
    ("in a line comment", "// UIAccessibility.post(notification: .screenChanged, argument: nil) is Swift 4.2"),
    ("in a comment of documents", "/// Swift 4.2 writes UIApplication.didBecomeActiveNotification and .pngData()"),
    ("in a block comment", "/* view.bringSubviewToFront(x) /* nested */ addChild(y) */ let a = 1"),
    ("in a literal", "let hint = \"bringSubviewToFront(x) and UIAccessibility.isVoiceOverRunning\""),
    ("in a raw literal", "let hint = #\"\\(view.bringSubviewToFront(x)) \"quoted\" .pngData()\"#"),
    ("after an address in a literal", "let site = \"https://khandaq.org\"; view.bringSubview(toFront: badge)"),
    ("in a literal of many lines", "let text = \"\"\"\n    UIApplication.didBecomeActiveNotification\n    \"\"\"\n"),
    ("inside a longer word", "let x = TheUIAccessibility.post; let y = MybringSubviewToFront(z)"),
    ("a longer name", "let x = UIAccessibility.isVoiceOverRunningNow; let y = CMTime.zeroish"),
)

# The reading of code: a made-up source, and whether the word MARK in it is code.
READINGS = (
    ("code", "let MARK = 1\n", True),
    ("a line comment", "let a = 1 // MARK\n", False),
    ("a block comment", "/* MARK */ let a = 1\n", False),
    ("a block comment in a block comment", "/* a /* b */ MARK */ let a = 1\n", False),
    ("code after a block comment", "/* a /* b */ c */ MARK()\n", True),
    ("code on the line after a line comment", "// a\nMARK()\n", True),
    ("a literal", "let a = \"MARK\"\n", False),
    ("an escaped quote in a literal", "let a = \"x \\\" MARK\"\n", False),
    ("code after an escaped quote", "let a = \"x \\\"\" + MARK\n", True),
    ("code after an escaped backslash", "let a = \"x \\\\\" + MARK\n", True),
    ("an interpolation", "let a = \"x \\(MARK) y\"\n", True),
    ("a literal in an interpolation", "let a = \"x \\(f(\"MARK\")) y\"\n", False),
    ("code after a literal in an interpolation", "let a = \"x \\(f(\"y\") + MARK) z\"\n", True),
    ("a literal of many lines", "let a = \"\"\"\n  \"MARK\n  \"\"\"\n", False),
    ("code after a literal of many lines", "let a = \"\"\"\n  b\n  \"\"\"\nMARK()\n", True),
    ("a raw literal", "let a = #\"\\(MARK)\"#\n", False),
    ("a quote in a raw literal", "let a = #\"say \"hi\" MARK\"#\n", False),
    ("an interpolation of a raw literal", "let a = #\"x \\#(MARK) y\"#\n", True),
    ("a line comment in a literal", "let a = \"https://x\" + MARK\n", True),
    ("a literal left open", "let a = \"open\nMARK()\n", True),
    ("a comment left open", "/* open\nMARK()\n", False),
)

# Project files: a made-up one, and whether the gate can hold on it.
PROJECTS = (
    ("every target in Swift 4", "\t\t\t\tSWIFT_VERSION = 4.0;\n\t\t\t\tSWIFT_VERSION = 4.0;\n", True),
    ("a version in quotes", '\t\t\t\tSWIFT_VERSION = "4.0";\n', True),
    ("a target in Swift 5", "\t\t\t\tSWIFT_VERSION = 4.0;\n\t\t\t\tSWIFT_VERSION = 5.0;\n", False),
    ("every target in Swift 4.2", "\t\t\t\tSWIFT_VERSION = 4.2;\n", False),
    ("no version", "\t\t\t\tPRODUCT_NAME = Khandaq;\n", False),
)

# A made-up khandaq-ios: each file and whether the gate reads it. A folder of SKIPPED is left wherever it is; a file
# or a folder of another name is read.
TREE = (
    ("Antidote/ChatController.swift", True),
    ("Antidote/build.swift", True),
    ("Antidote/Builds/Old.swift", True),
    ("AntidoteTests/PodsTests.swift", True),
    ("Pods/SnapKit/Sources/Constraint.swift", False),
    ("Antidote/Pods/Local.swift", False),
    ("build/Release-iphoneos/Generated.swift", False),
    ("DerivedData/Antidote/Build/Intermediates/Generated.swift", False),
    (".build/checkouts/Yaml/Yaml.swift", False),
    ("Antidote/Notes.txt", False),
)


def _tree_problems():
    """What the reading of folders gets wrong on TREE, made on disk for the while."""
    with tempfile.TemporaryDirectory() as made:
        root = Path(made)
        for name, _ in TREE:
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            (root / name).write_text("let a = 1\n", encoding="utf-8")
        read = {path.relative_to(root).as_posix() for path in swift_files(root)}
    return [f"folders: {name} should {'' if wanted else 'not '}be read" for name, wanted in TREE
            if (name in read) != wanted]


def _names_found(line):
    return sorted(name for _, name, _, _, _ in findings(code_only(line)))


def self_test():
    problems = []
    for what, source, is_code in READINGS:
        if ("MARK" in code_only(source)) != is_code:
            problems.append(f"reading {what}: MARK should {'' if is_code else 'not '}be code in {source!r}")
    for what, project, holds in PROJECTS:
        if (mode_problem(project) is None) != holds:
            problems.append(f"project, {what}: the gate should {'' if holds else 'not '}hold")
    problems += _tree_problems()
    for line, expected, swift4 in PROBES:
        hits = findings(code_only(line))
        got = sorted(name for _, name, _, _, _ in hits)
        if got != sorted(expected):
            problems.append(f"{line!r}: expected {sorted(expected)}, found {got}")
        for _, name, _, said, where in hits:
            if name in NAMES and not where.search(swift4):
                problems.append(f"{line!r}: {name} is said to be {said} in Swift 4, not in {swift4!r}")
        got = _names_found(swift4)
        if got:
            problems.append(f"{swift4!r}, as Swift 4 writes it: found {got}")
    for what, line in CLEAN:
        got = _names_found(line)
        if got:
            problems.append(f"{what}, {line!r}: found {got}")
    for name, swift4 in NAMES.items():
        got = _names_found(f"x = {name}")
        if got != [name]:
            problems.append(f"the name {name}: expected [{name!r}], found {got}")
        got = _names_found(f"x = {swift4}")
        if got:
            problems.append(f"{swift4}, the name of {name} in Swift 4: found {got}")
    for name, _, _, where in FORM_RES:
        mine = [swift4 for line, expected, swift4 in PROBES if name in expected]
        if not mine:
            problems.append(f"the form {name}: no line of PROBES has it")
        elif not any(where.search(swift4) for swift4 in mine):
            problems.append(f"the form {name}: what it says Swift 4 writes is in none of its lines of Swift 4")
    if problems:
        print("check-ios-swift4-names: self-test FAILED")
        for problem in problems:
            print("  - " + problem)
        return 1
    print(f"check-ios-swift4-names: self-test ok ({len(PROBES)} lines with their Swift 4, {len(CLEAN)} clean, "
          f"{len(NAMES)} names both ways, {len(READINGS)} readings, {len(PROJECTS)} project files, "
          f"{len(TREE)} files of folders)")
    return 0


def main():
    if "--self-test" in sys.argv[1:]:
        return self_test()
    if "--list" in sys.argv[1:]:
        return listing()
    return check()


if __name__ == "__main__":
    sys.exit(main())
