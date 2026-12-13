#!/usr/bin/env python3
"""KHANDAQ gate: the desktop shows every name as text, cleaned, and sends only names the rules take.

docs/NAMES.md §12.4. A name is chosen by whoever sends it, and the desktop is Qt: a QLabel left on
Qt::AutoText, a raw setToolTip() or a template with an unescaped value draws "<img src=file:...>"
as a picture and "<a>" as a link (audit D-1); a raw name read in the UI shows bidi overrides,
invisible characters and markup the cleaning took out everywhere else (§5); QString::fromUtf8() on
a QByteArray stops at the first zero byte, so the name the UI shows is not the name the key has
(§11); and an own name the rules refuse must never reach toxcore (§3.3). Tests hold each of these
today; this gate holds them for code written tomorrow, without a build.

What it asserts, each over the desktop tree (khandaq-desktop/):
  raw-read     UI code (src/widget, src/chatlog, src/platform) reads a raw name field
               (Core::getFriendUsername/getGroupPeerName/getPeerName/getUsername/getGroupSelfName,
               Friend::rawNameForStorage, Group::getSelfName) only in a statement that cleans it
               (Names::..., FriendList::decideNickname) or at a reviewed site listed below,
               each reviewed piece standing at one site only;
  tooltip      every setToolTip() there takes words of the app, Qt::convertFromPlainText() or an
               escaped value, or is a reviewed site;
  rich-text    every rich text there (setTextFormat(Qt::RichText / Qt::AutoText), setHtml,
               insertHtml) is a reviewed site, and the ones that put a name into markup escape it;
  plain-label  CroppingLabel, every QLabel factory of the UI and every form label a name is set on
               are plain text; message boxes are plain text;
  notification the Linux notification body is escaped;
  wire         ToxString::getQString keeps every byte, and the names toxcore hands over are read
               with it, never with getMessageText (which stops at a zero byte, as message text);
  own-name     Core::setUsername, Core::setGroupSelfName and Friend::setAlias check the name with
               Names::validateOwnName before anything is set, and so do the fields that save one;
  display      names are isolated with FSI/PDI, a contact goes by the name this device gives them
               first, the members of a group are told apart by key, never by name, and the name
               in a Khandaq link is cleaned by the rules (docs/LINKS.md §8);
  bytes        nothing cuts UTF-8 bytes with QByteArray::left/truncate/chop: Names::utf8Prefix;
  mentions     a mention stands out, or marks a message as ours, only through Air::knownMentions;
  copies       the class table and the vectors built into the desktop are byte for byte the ones
               in tools/names.

    scripts/check-names-desktop.py
    scripts/check-names-desktop.py --self-test    # every check must catch the mutant made for it
"""
from __future__ import annotations

import re
import sys
from collections.abc import Callable
from pathlib import Path
from typing import Optional

ROOT = Path(__file__).resolve().parent.parent
DESKTOP = "khandaq-desktop"
UI_DIRS = ("src/widget", "src/chatlog", "src/platform")

Read = Callable[[str], Optional[str]]

# ---- raw-read ------------------------------------------------------------------------------------

RAW_READ = re.compile(
    r"\b(getFriendUsername|getGroupPeerName|getPeerName|getUsername|getGroupSelfName|"
    r"rawNameForStorage|getSelfName)\s*\(")
CLEANER = re.compile(r"\bNames::\w+\s*\(|\bdecideNickname\s*\(|\bownNameBroken\s*\(")

# A raw name read in UI code that does not clean it in the same statement, each reviewed: what it
# does with the raw name. (file under khandaq-desktop/, a piece of the statement) -> why.
RAW_READS_REVIEWED = {
    ("src/widget/air/airyou.cpp", "return which == Field::Name ? profileInfo.getUsername()"):
        "the field of our name holds the saved name as it is, to be edited (§3.5)",
    ("src/widget/air/airyou.cpp",
     "Links::buildLink(QLatin1String(Links::personKind), id, profileInfo.getUsername())"):
        "the hint of our link: Links::buildLink takes it as Names::sanitizeIncomingName leaves it "
        "(Links::nameHint, docs/LINKS.md §8), checked by the display check",
    ("src/widget/form/chatform.cpp", "author.name = core.getUsername()"):
        "the header of a reply we send names us by our saved name, as packets do (§3.5, §9)",
    ("src/widget/form/groupchatform.cpp",
     "const QString name = core.getGroupPeerName(groupNumber, static_cast<int>(peerId))"):
        "cleaned in the next statements: decideNickname / displayName / sanitizeIncomingName",
    ("src/widget/form/groupchatform.cpp",
     "const QString ownName = name.isEmpty() && member.isSelf ? core.getUsername() : name"):
        "cleaned in the next statements: displayName / sanitizeIncomingName",
    ("src/widget/form/groupchatform.cpp", "info.selfName = core.getGroupSelfName(groupNumber)"):
        "the field of our name in the group holds the saved name, to be edited (§3.5)",
    ("src/widget/form/groupchatform.cpp", "info.selfName = core.getUsername()"):
        "the field of our name in the group holds the saved name, to be edited (§3.5)",
    ("src/widget/form/groupchatform.cpp", "group->setSelfName(core.getGroupSelfName(groupNumber))"):
        "kept raw in the model; read cleaned (GroupMessageDispatcher) or only compared (tab completion)",
    ("src/widget/form/groupchatform.cpp", "author.name = self.handleName.isEmpty() ? core.getUsername()"):
        "the header of a reply we send names us by our saved name in the group (§3.5, §9)",
    ("src/widget/form/tabcompleter.cpp", "const QString ownNick = group->getSelfName()"):
        "only compared: tab completion leaves our own name out",
    ("src/widget/widget.cpp", "QString Widget::getUsername()"):
        "the accessor itself",
    ("src/widget/widget.cpp", "return core->getUsername()"):
        "Widget::getUsername, the saved name for whoever saves or sends it",
    ("src/widget/widget.cpp", "const QString username = core->getFriendUsername(friendId)"):
        "handed to the model (onFriendUsernameChanged), which keeps it raw and shows it cleaned",
    ("src/widget/widget.cpp", "g->updateUsername(friendPk, f->rawNameForStorage())"):
        "kept raw in the group's model, which shows it cleaned (Group::shownNames)",
    ("src/widget/widget.cpp", "const QString name = core->getGroupSelfName(static_cast<int>(number))"):
        "our saved name in a new group, kept raw in the model (Group::setSelfName)",
    ("src/widget/widget.cpp", "return name.isEmpty() ? core->getUsername() : name"):
        "our saved name in a new group, kept raw in the model (Group::setSelfName)",
    ("src/widget/widget.cpp",
     "Group* newgroup = groupList->addGroup(*core, groupnumber, groupId, groupName, enabled, left ? "
     "core->getUsername() : selfNameIn(groupnumber),"):
        "our saved name in a group we left (GRP-19), kept raw in the model as in a new group (Group::setSelfName)",
    ("src/widget/widget.cpp", "setUsername(core->getUsername())"):
        "Widget::setUsername cleans it for every place it shows it (§7)",
    ("src/widget/widget.cpp", "if (core->getGroupPeerName(number, static_cast<int>(peerId)) == rest)"):
        "only compared, in a command of the screenshot walk (KHANDAQ_SCREENSHOT_HOOK)",
}

# ---- tooltip -------------------------------------------------------------------------------------

TOOLTIP_SAFE = re.compile(
    r"^\s*(AirStrings::text\(|tr\(|QObject::tr\(|QString\(\)|QStringLiteral\(\"|\"|"
    r"Qt::convertFromPlainText\(|\{\}|QCoreApplication::translate\()")

# A setToolTip() whose words are not plainly the app's, each reviewed. (file, argument) -> why.
TOOLTIPS_REVIEWED = {
    ("src/widget/air/aircirclerecording.cpp", "name"): "AirStrings (CircleSwitchCamera)",
    ("src/widget/air/aircomposer.cpp", "unavailable"): "AirStrings",
    ("src/widget/air/aircomposer.cpp",
     "attachNote.isEmpty() ? attachName : attachName + QLatin1Char('\\n') + attachNote"):
        "AirStrings: the name of the button and the limit of a file",
    ("src/widget/air/aircomposer.cpp", "emojiName"): "AirStrings",
    ("src/widget/air/aircomposer.cpp",
     "circleOffered ? voiceName + QLatin1Char('\\n') + AirStrings::text(Text::RecordButtonHint) : voiceName"):
        "AirStrings: the name of the button and what a click and a hold do",
    ("src/widget/air/aircomposer.cpp", "stopName"): "AirStrings",
    ("src/widget/air/aircomposer.cpp", "cancelName"): "AirStrings",
    ("src/widget/air/aircomposer.cpp", "pauseName"): "AirStrings",
    ("src/widget/air/airmediaparts.cpp", "action"): "AirStrings",
    ("src/widget/air/airphotoeditor.cpp", "name"): "AirStrings: the words of a colour (colourWords)",
    ("src/widget/air/airsettingspage.cpp", "fact.value"): "a version or a commit of this build",
    ("src/widget/air/airstartparts.cpp", "words"): "AirStrings",
    ("src/widget/air/airvideocontrols.cpp", "more->text()"): "AirStrings (VideoMore), set just before",
    ("src/widget/air/airvideocontrols.cpp", "volume->accessibleName()"):
        "AirStrings (VideoVolume), set just before",
    ("src/widget/air/airvideocontrols.cpp", "play->text()"):
        "AirStrings (VideoPlay or VideoPause), set just before",
    ("src/widget/air/airvideocontrols.cpp", "sound->text()"):
        "AirStrings (VideoMute or VideoUnmute), set just before",
    ("src/widget/air/airwidgets.cpp", "accessibleHint"): "AirStrings (AirBand: CommandKeyHint)",
    ("src/widget/air/airyou.cpp", "QDir::toNativeSeparators(profileInfo.getProfileFolder())"):
        "the folder of this profile on this computer",
    ("src/widget/chatformheader.cpp", "text"): "setToolTipAndName: AirStrings at every caller",
    ("src/widget/chatformheader.cpp",
     "dossierEnabled ? AirStrings::text(dossierOpen ? Text::DossierCloseHint : openHint) : QString()"):
        "AirStrings; the hints carry no digits since task 19A (#691)",
    ("src/widget/emoticonswidget.cpp", "set.join(\" \")"): "the codes of an emoticon of the pack",
    ("src/widget/form/addfriendform.cpp",
     "isValidOrEmpty ? QString() : AirStrings::text(AirStrings::Text::NcVerdictBad)"): "AirStrings",
    ("src/widget/form/groupchatform.cpp", "limit"): "AirStrings::groupFileLimitText",
    ("src/widget/imagepreviewwidget.cpp", "getToolTipDisplayingImage(image)"):
        "a picture of ours, as a data: URI the code builds",
    ("src/widget/loginscreen.cpp", "hint"): "AirStrings",
    ("src/widget/loginscreen.cpp", "words(Text::StartBack)"): "AirStrings",
    ("src/widget/tool/chatquotepreview.cpp", "cancel"): "AirStrings",
    ("src/widget/widget.cpp",
     "shown.isEmpty() ? QString() : Qt::convertFromPlainText(shown, Qt::WhiteSpaceNormal)"):
        "our own name cleaned, through Qt::convertFromPlainText; none for no name",
    ("src/chatlog/chatbadgejump.cpp", "words"): "AirStrings: NextMention / NextReaction and a count",
    ("src/chatlog/chatwidget.cpp", "name"): "AirStrings: ReplyTrailBack / ReplyTrailLatest",
    ("src/chatlog/content/text.cpp", "extractImgTooltip(cursorFromPos(event->scenePos(), false))"):
        "the code of an emoticon in a message, from the message HTML the chat log builds escaped",
}

# ---- rich-text -----------------------------------------------------------------------------------

RICH = re.compile(r"setTextFormat\(\s*Qt::(RichText|AutoText)\s*\)|\bsetHtml\s*\(|\binsertHtml\s*\(")

# Every rich text in UI code, reviewed. (file, the line as it stands, stripped) -> why.
RICH_REVIEWED = {
    ("src/widget/form/addfriendform.cpp", "toxIdLabel.setTextFormat(Qt::RichText);"):
        "the words of the app (AirStrings NcIdLabel)",
    ("src/widget/tool/removechatdialog.cpp", "ui.label->setTextFormat(Qt::RichText);"):
        "the group in bold: its name escaped (ESCAPED_IN_MARKUP)",
    ("src/widget/air/airtray.cpp", "textLabel->setTextFormat(Qt::RichText);"):
        "a message as SmileyPack::plainTextAsRichText makes it: escaped",
    ("src/widget/tool/screenshotgrabber.cpp", "helperTooltip->setHtml("): "tr() words of the app",
    ("src/widget/tool/chattextedit.cpp", "document.setHtml(html);"):
        "parsed only, to see whether pasted HTML is pictures: never shown",
    ("src/chatlog/content/text.cpp", "doc->setHtml(text);"):
        "a message as the chat log builds it, its text escaped",
    ("src/chatlog/content/airalbumgrid.cpp",
     "document->setHtml(QStringLiteral(\"<p>\") + TextFormatter::wordsHtml(shown, anchors, {})"):
        "the caption of an album as a text of the log: TextFormatter::wordsHtml escapes its words and links "
        "(test_airentrylayout aNameInTheCaptionOfAnAlbumIsTextNotMarkup)",
}

# Names put into markup: each of these must stay in its file. file -> pieces.
ESCAPED_IN_MARKUP = {
    "src/widget/tool/removechatdialog.cpp": (
        "QString name = Names::isolate(contact.getDisplayedName()).toHtmlEscaped();",
    ),
}

# ---- plain-label ---------------------------------------------------------------------------------

LABEL_FACTORY = re.compile(r"^QLabel\*\s+(?:\w+::)?(\w+)\s*\([^)]*\)\s*\n?\{", re.M)
NAME_ARG = re.compile(
    r"getDisplayedName\(|getName\(|getUserName\(|getNameWithoutSuffix\(|decideNickname\(|"
    r"Names::\w+\(|\b\w*[a-z]Name\b|\bname\b|\.name\b|getStatusMessage\(")


def function_body(text: str, start: int) -> str:
    """The text of the braces that open at or after `start`."""
    open_at = text.find("{", start)
    if open_at < 0:
        return ""
    depth = 0
    for i in range(open_at, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return text[open_at:i + 1]
    return text[open_at:]


def call_argument(text: str, open_paren: int) -> str:
    """The argument of the call whose "(" is at open_paren - 1, on one line."""
    depth = 1
    i = open_paren
    while i < len(text) and depth:
        if text[i] == "(":
            depth += 1
        elif text[i] == ")":
            depth -= 1
        i += 1
    return " ".join(text[open_paren:i - 1].split())


def statement_at(text: str, pos: int) -> str:
    """The statement around pos, from the last ; { or } before it to the next ; or {, on one line."""
    start = max(text.rfind(";", 0, pos), text.rfind("{", 0, pos), text.rfind("}", 0, pos)) + 1
    ends = [i for i in (text.find(";", pos), text.find("{", pos)) if i >= 0]
    end = min(ends) if ends else len(text)
    lines = [line for line in text[start:end + 1].splitlines() if not line.strip().startswith("//")]
    return " ".join(" ".join(lines).split())


def line_of(text: str, pos: int) -> int:
    return text.count("\n", 0, pos) + 1


def ui_files() -> list[str]:
    files = []
    for folder in UI_DIRS:
        for path in sorted((ROOT / DESKTOP / folder).rglob("*.cpp")):
            files.append(path.relative_to(ROOT / DESKTOP).as_posix())
    return files


def read_from(root: Path) -> Read:
    def read(rel: str) -> Optional[str]:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def desktop(read: Read, rel: str) -> str:
    text = read(f"{DESKTOP}/{rel}")
    if text is None:
        raise FileNotFoundError(rel)
    return text


def check_raw_reads(read: Read, files: list[str]) -> list[str]:
    problems = []
    seen = set()
    for rel in files:
        text = desktop(read, rel)
        for match in RAW_READ.finditer(text):
            line_start = text.rfind("\n", 0, match.start()) + 1
            if text[line_start:match.start()].lstrip().startswith(("//", "*")):
                continue
            statement = statement_at(text, match.start())
            if CLEANER.search(statement):
                continue
            reviewed = [key for key in RAW_READS_REVIEWED if key[0] == rel and key[1] in statement]
            if reviewed:
                for key in reviewed:
                    if key in seen:
                        problems.append(
                            f"raw-read: {rel}:{line_of(text, match.start())}: the reviewed raw read "
                            f"`{key[1]}` stands at a second site: `{statement[:140]}`. A review covers "
                            f"one site: clean the name here or review this site on its own")
                seen.update(reviewed)
                continue
            problems.append(
                f"raw-read: {rel}:{line_of(text, match.start())}: a raw name ({match.group(1)}) is read "
                f"and not cleaned in the statement: `{statement[:140]}`. Show it through Names:: "
                f"(sanitizeIncomingName, displayName, keptCleanName, ...) or decideNickname, or, if "
                f"it is not shown, add the site to RAW_READS_REVIEWED with why")
    for key in sorted(set(RAW_READS_REVIEWED) - seen):
        problems.append(f"raw-read: {key[0]}: the reviewed raw read `{key[1]}` is gone: take it out "
                        f"of RAW_READS_REVIEWED")
    return problems


def check_tooltips(read: Read, files: list[str]) -> list[str]:
    problems = []
    seen = set()
    for rel in files:
        text = desktop(read, rel)
        for match in re.finditer(r"(?:\b|->|\.)setToolTip\(", text):
            argument = call_argument(text, match.end())
            if TOOLTIP_SAFE.match(argument) or "toHtmlEscaped()" in argument:
                continue
            key = (rel, argument)
            if key in TOOLTIPS_REVIEWED:
                seen.add(key)
                continue
            problems.append(
                f"tooltip: {rel}:{line_of(text, match.start())}: setToolTip({argument[:100]}): a tooltip "
                f"is rich text when its words look like it; a name goes through "
                f"Qt::convertFromPlainText(s, Qt::WhiteSpaceNormal) (NAMES.md §6.1), words of the app "
                f"go to TOOLTIPS_REVIEWED with why")
    for key in sorted(set(TOOLTIPS_REVIEWED) - seen):
        problems.append(f"tooltip: {key[0]}: the reviewed tooltip `{key[1]}` is gone: take it out of "
                        f"TOOLTIPS_REVIEWED")
    return problems


def check_rich_text(read: Read, files: list[str]) -> list[str]:
    problems = []
    seen = set()
    for rel in files:
        text = desktop(read, rel)
        for match in RICH.finditer(text):
            start = text.rfind("\n", 0, match.start()) + 1
            end = text.find("\n", match.end())
            line = text[start:end if end >= 0 else len(text)].strip()
            if line.startswith(("//", "*")):
                continue
            key = (rel, line)
            if key in RICH_REVIEWED:
                seen.add(key)
                continue
            problems.append(
                f"rich-text: {rel}:{line_of(text, match.start())}: `{line[:100]}`: rich text where a "
                f"name may go; names are plain text (NAMES.md §6.1), or escaped with toHtmlEscaped() "
                f"and the site added to RICH_REVIEWED with why")
    for key in sorted(set(RICH_REVIEWED) - seen):
        problems.append(f"rich-text: {key[0]}: the reviewed rich text `{key[1]}` is gone: take it out "
                        f"of RICH_REVIEWED")
    for rel, pieces in ESCAPED_IN_MARKUP.items():
        text = desktop(read, rel)
        for piece in pieces:
            if piece not in text:
                problems.append(f"rich-text: {rel}: `{piece}` is gone: a name in markup must be "
                                f"escaped (toHtmlEscaped) and isolated")
    return problems


def check_plain_labels(read: Read, files: list[str]) -> list[str]:
    problems = []
    cropping = desktop(read, "src/widget/tool/croppinglabel.cpp")
    constructor = re.search(r"CroppingLabel::CroppingLabel\(", cropping)
    if not constructor or "setTextFormat(Qt::PlainText);" not in function_body(cropping, constructor.end()):
        problems.append("plain-label: src/widget/tool/croppinglabel.cpp: CroppingLabel is no longer "
                        "plain text from its constructor: every name label of the lists, the heads "
                        "and the main window guesses markup again")
    boxes = desktop(read, "src/widget/tool/messageboxmanager.cpp")
    if boxes.count("setTextFormat(Qt::PlainText);") < 4:
        problems.append("plain-label: src/widget/tool/messageboxmanager.cpp: a message box is no longer "
                        "plain text (4 expected): the names in its words would be markup")
    for rel in files:
        text = desktop(read, rel)
        for match in LABEL_FACTORY.finditer(text):
            body = function_body(text, match.start())
            if "new QLabel" in body and "setTextFormat(Qt::PlainText)" not in body:
                problems.append(f"plain-label: {rel}:{line_of(text, match.start())}: the label factory "
                                f"{match.group(1)}() makes a QLabel without setTextFormat(Qt::PlainText)")
        # A name set on a label of a Designer form: the label must be plain.
        for match in re.finditer(r"\bui(?:->|\.)(\w+)->setText\(", text):
            argument = call_argument(text, match.end())
            if not NAME_ARG.search(argument):
                continue
            widget = match.group(1)
            if re.search(rf"\bui(?:->|\.){widget}->setTextFormat\(Qt::PlainText\)", text):
                continue
            # Markup of its own, said, with every name in it escaped (rich-text holds both).
            if rel in ESCAPED_IN_MARKUP and re.search(
                    rf"\bui(?:->|\.){widget}->setTextFormat\(Qt::RichText\)", text):
                continue
            if form_widget_is_plain(read, rel, widget):
                continue
            problems.append(f"plain-label: {rel}:{line_of(text, match.start())}: a name is set on the "
                            f"form label `{widget}`, which guesses markup: setTextFormat(Qt::PlainText)")
    return problems


def form_widget_is_plain(read: Read, rel: str, widget: str) -> bool:
    """Whether the widget of that name in the .ui forms is plain: not a QLabel, or a plain one."""
    forms = [f"{DESKTOP}/{Path(rel).with_suffix('.ui').as_posix()}", f"{DESKTOP}/src/mainwindow.ui"]
    for form in forms:
        text = read(form)
        if text is None:
            continue
        found = re.search(rf'<widget class="(\w+)" name="{widget}">', text)
        if not found:
            continue
        if found.group(1) != "QLabel":
            return True  # CroppingLabel is plain; buttons and fields do not read markup
        body = text[found.end():text.find("</widget>", found.end())]
        return "<enum>Qt::PlainText</enum>" in body
    return False


def check_notification(read: Read) -> list[str]:
    text = desktop(read, "src/platform/traynotify.cpp")
    problems = []
    body = re.search(r"QString TrayNotify::markupSafeBody\(const QString& body\)\s*\{\s*return ([^;]+);", text)
    if not body or body.group(1).strip() != "body.toHtmlEscaped()":
        problems.append("notification: src/platform/traynotify.cpp: markupSafeBody no longer escapes the "
                        "body: the Linux notification servers that read markup draw a name as markup (D-2)")
    if "markupSafeBody(notificationData.message)" not in text:
        problems.append("notification: src/platform/traynotify.cpp: the Linux body no longer goes through "
                        "markupSafeBody")
    return problems


# Core functions that read a name toxcore hands over: every byte, as getQString reads them.
NAME_READERS = ("Core::onFriendNameChange", "Core::onGroupPeerNameChange", "Core::getUsername",
                "Core::getGroupPeerName", "Core::getFriendUsername", "Core::getPeerName")


def check_wire(read: Read) -> list[str]:
    problems = []
    tox_string = desktop(read, "src/core/toxstring.cpp")
    getter = re.search(r"QString ToxString::getQString\(\) const", tox_string)
    if not getter or "QString::fromUtf8(string.constData(), string.size())" not in function_body(
            tox_string, getter.end()):
        problems.append("wire: src/core/toxstring.cpp: ToxString::getQString no longer reads every byte: "
                        "QString::fromUtf8(QByteArray) stops at a zero byte, and a name read so is "
                        "not the name the key has (NAMES.md §11)")
    core = desktop(read, "src/core/core.cpp")
    for name in NAME_READERS:
        found = re.search(rf"^\w[^\n]*\b{re.escape(name)}\(", core, re.M)
        if not found:
            problems.append(f"wire: src/core/core.cpp: {name} is gone: the name readers cannot be checked")
            continue
        body = function_body(core, found.end())
        if "getMessageText()" in body or "getQString()" not in body:
            problems.append(f"wire: src/core/core.cpp: {name} no longer reads the name with "
                            f"ToxString::getQString (getMessageText stops at a zero byte)")
    return problems


# (file, function) that set an own name: each checks it with Names::validateOwnName first.
OWN_NAME_SETTERS = (
    ("src/core/core.cpp", "void Core::setUsername(", "tox_self_set_name"),
    ("src/core/core.cpp", "bool Core::setGroupSelfName(", "tox_group_self_set_name"),
    ("src/model/friend.cpp", "bool Friend::setAlias(", "userAlias = "),
)
# (file, function, the check it must run) for the fields that save an own name.
OWN_NAME_FIELDS = (
    ("src/widget/air/airyou.cpp", "void AirYouPage::commit(", "nameCheck->now()"),
    ("src/widget/air/airgroupdossier.cpp", "void AirGroupDossier::commitSelfName(", "selfNameCheck->now()"),
    ("src/widget/loginscreen.cpp", "void LoginScreen::create(", "Names::validateOwnName("),
    ("src/widget/chatformheader.cpp", "void ChatFormHeader::checkRenameAsName(", "Names::validateOwnName("),
)


def check_own_name(read: Read) -> list[str]:
    problems = []
    for rel, signature, setter in OWN_NAME_SETTERS:
        text = desktop(read, rel)
        at = text.find(signature)
        if at < 0:
            problems.append(f"own-name: {rel}: {signature.strip('(')} is gone: the own name cannot be checked")
            continue
        body = function_body(text, at)
        check = body.find("Names::validateOwnName(")
        use = body.find(setter)
        if check < 0 or use < 0 or check > use:
            problems.append(f"own-name: {rel}: {signature.strip('(')} sets a name without "
                            f"Names::validateOwnName before it ({setter}): a name the rules refuse "
                            f"would reach every contact (NAMES.md §3.3)")
    for rel, signature, needed in OWN_NAME_FIELDS:
        text = desktop(read, rel)
        at = text.find(signature)
        if at < 0 or needed not in function_body(text, at):
            problems.append(f"own-name: {rel}: {signature.strip('(')} no longer checks the name "
                            f"({needed}) before it is saved")
    return problems


def check_display(read: Read) -> list[str]:
    problems = []
    rules = desktop(read, "src/model/names/namerules.h")
    if not re.search(r"firstStrongIsolate = 0x2068;", rules) or not re.search(
            r"popDirectionalIsolate = 0x2069;", rules):
        problems.append("display: src/model/names/namerules.h: Names::isolate no longer wraps a name in "
                        "U+2068 FSI ... U+2069 PDI (NAMES.md §6.2)")
    friend = desktop(read, "src/model/friend.cpp")
    at = friend.find("QString Friend::getNameWithoutSuffix() const")
    if at < 0 or "return alias.isEmpty() ? getUserName() : alias;" not in function_body(friend, at):
        problems.append("display: src/model/friend.cpp: Friend::getNameWithoutSuffix no longer puts the "
                        "name this device gives a contact first")
    group = desktop(read, "src/model/group.cpp")
    at = group.find("void Group::regeneratePeerList()")
    body = function_body(group, at) if at >= 0 else ""
    if "QMap<ToxPk, QString> rawNames;" not in body or "rawNames[pk] =" not in body:
        problems.append("display: src/model/group.cpp: Group::regeneratePeerList no longer keeps the "
                        "members by key: two members of one name would be one (audit D-3, §5.5)")
    rows = desktop(read, "src/model/air/airsystemrow.cpp")
    at = rows.find("QString systemRowNameText(const QString& name, const QString& key, Names::Role role)")
    body = function_body(rows, at) if at >= 0 else ""
    if "Names::cleanIncomingName(name)" not in body or "Names::keptName(name, key, role)" not in body:
        problems.append("display: src/model/air/airsystemrow.cpp: systemRowNameText no longer shows the "
                        "name of a member as the rules clean it, or by the fallback label of the key in "
                        "the row (§5.1, §5.2)")
    links = desktop(read, "src/model/links/links.cpp")
    for signature, needed in (("QString cleanPersonName(const QString& raw)", "Names::sanitizeIncomingName(raw)"),
                              ("QString cleanGroupName(const QString& raw)", "Names::sanitizeDisplayText(raw)"),
                              ("bool namesContractPorted()", "return true;")):
        at = links.find(signature)
        if at < 0 or needed not in function_body(links, at):
            problems.append(f"display: src/model/links/links.cpp: {signature.split('(')[0].split()[-1]} no "
                            f"longer does {needed}: the name of a Khandaq link is shown and put in a link "
                            f"as the name rules clean it (docs/LINKS.md §8, NAMES.md §5.1, §8)")
    card = desktop(read, "src/widget/air/airlinkcard.cpp")
    if "Names::isolate(name)" not in card:
        problems.append("display: src/widget/air/airlinkcard.cpp: the name on the card of a link is no "
                        "longer isolated (NAMES.md §6.2)")
    return problems


BYTE_CUT = re.compile(r"\.toUtf8\(\)\s*\.\s*(left|truncate|chop)\s*\(")


def check_bytes(read: Read) -> list[str]:
    problems = []
    for path in sorted((ROOT / DESKTOP / "src").rglob("*.cpp")):
        rel = path.relative_to(ROOT / DESKTOP).as_posix()
        text = desktop(read, rel)
        for match in BYTE_CUT.finditer(text):
            problems.append(f"bytes: {rel}:{line_of(text, match.start())}: UTF-8 cut with "
                            f"QByteArray::{match.group(1)}, inside a character: Names::utf8Prefix")
    return problems


def check_mentions(read: Read) -> list[str]:
    problems = []
    for rel, piece in (("src/chatlog/chatwidget.cpp", "look.mentions = Air::knownMentions("),
                       ("src/model/groupmessagedispatcher.cpp",
                        "Air::knownMentions(Air::readMentions(message.content), {us})")):
        if piece not in desktop(read, rel):
            problems.append(f"mentions: {rel}: `{piece}` is gone: a mention would stand out, or mark a "
                            f"message as ours, by any handle with any key (NAMES.md §4)")
    mention = desktop(read, "src/model/air/airmention.cpp")
    if "Names::incomingHandle(" not in mention or "isWholeKey(" not in mention:
        problems.append("mentions: src/model/air/airmention.cpp: a mention block is no longer read with "
                        "a whole key and Names::incomingHandle")
    return problems


COPIES = (
    (f"{DESKTOP}/res/names/name_char_classes.json", "tools/names/name_char_classes.json"),
    (f"{DESKTOP}/test/model/fixtures/names/name_vectors.json", "tools/names/name_vectors.json"),
)


def check_copies(read: Read) -> list[str]:
    problems = []
    for copy, source in COPIES:
        mine, theirs = read(copy), read(source)
        if mine is None or theirs is None:
            problems.append(f"copies: {copy} or {source} is missing")
        elif mine != theirs:
            problems.append(f"copies: {copy} is not byte for byte {source}: copy it again")
    return problems


def problems_of(read: Read) -> list[str]:
    files = ui_files()
    return (check_raw_reads(read, files) + check_tooltips(read, files) + check_rich_text(read, files)
            + check_plain_labels(read, files) + check_notification(read) + check_wire(read)
            + check_own_name(read) + check_display(read) + check_bytes(read) + check_mentions(read)
            + check_copies(read))


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems = problems_of(read)
    if problems:
        print("FAIL: check-names-desktop.py self-test: the files as they are do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str) -> Read:
        path = rel if rel.startswith("tools/") else f"{DESKTOP}/{rel}"
        original = read(path)
        if original is None or original.count(old) != 1:
            raise AssertionError(f"self-test: `{old.strip()}` is not once in {path}")
        changed = original.replace(old, new, 1)
        return lambda asked: changed if asked == path else read(asked)

    mutants = (
        ("the reply header shows the raw name of a contact",
         mutant("src/widget/form/chatform.cpp", "Names::cleanIncomingName(f->rawNameForStorage())",
                "f->rawNameForStorage()"), "raw-read:"),
        ("the tooltip of a chat's name is the raw name",
         mutant("src/widget/chatformheader.cpp",
                "nameLabel->setToolTip(Qt::convertFromPlainText(newName, Qt::WhiteSpaceNormal));",
                "nameLabel->setToolTip(newName);"), "tooltip:"),
        ("Leave group puts the group's name into markup unescaped",
         mutant("src/widget/tool/removechatdialog.cpp",
                "QString name = Names::isolate(contact.getDisplayedName()).toHtmlEscaped();",
                "QString name = Names::isolate(contact.getDisplayedName());"), "rich-text:"),
        ("a toast title becomes rich text",
         mutant("src/widget/air/airoverlay.cpp", "    titleLabel->setTextFormat(Qt::PlainText);\n",
                "    titleLabel->setTextFormat(Qt::RichText);\n"), "rich-text:"),
        ("CroppingLabel guesses markup again",
         mutant("src/widget/tool/croppinglabel.cpp", "    setTextFormat(Qt::PlainText);\n", ""),
         "plain-label:"),
        ("a label factory of the dossier guesses markup",
         mutant("src/widget/air/airdossier.cpp",
                "    auto* const label = new QLabel(parent);\n    label->setTextFormat(Qt::PlainText);\n",
                "    auto* const label = new QLabel(parent);\n"), "plain-label:"),
        ("the Linux notification body goes as it came",
         mutant("src/platform/traynotify.cpp", "    return body.toHtmlEscaped();\n", "    return body;\n"),
         "notification:"),
        ("NUL: a name stops at a zero byte",
         mutant("src/core/toxstring.cpp", "QString::fromUtf8(string.constData(), string.size())",
                "QString::fromUtf8(string)"), "wire:"),
        ("NUL: the name of a member is read as message text",
         mutant("src/core/core.cpp", "    return ToxString(nameBuf.data(), length).getQString();\n",
                "    return ToxString(nameBuf.data(), length).getMessageText();\n"), "wire:"),
        ("Core sets any name",
         mutant("src/core/core.cpp", "Names::Verdict verdict = Names::validateOwnName(username);",
                "Names::Verdict verdict{true, QString(), username, QVariantMap()};"), "own-name:"),
        ("an alias the rules refuse is kept",
         mutant("src/model/friend.cpp", "Names::Verdict verdict = Names::validateOwnName(typed);",
                "Names::Verdict verdict{true, QString(), typed, QVariantMap()};"), "own-name:"),
        ("FSI/PDI: a name is isolated with LRE",
         mutant("src/model/names/namerules.h", "firstStrongIsolate = 0x2068;", "firstStrongIsolate = 0x202A;"),
         "display:"),
        ("local name: a contact goes by the name they gave themselves",
         mutant("src/model/friend.cpp", "return alias.isEmpty() ? getUserName() : alias;",
                "return getUserName();"), "display:"),
        ("dedup by key: members are kept by name",
         mutant("src/model/group.cpp", "QMap<ToxPk, QString> rawNames;", "QMap<QString, ToxPk> rawNames;"),
         "display:"),
        ("a link's name is cleaned only of controls, not by the name rules",
         mutant("src/model/links/links.cpp", "    return Names::sanitizeIncomingName(raw);\n",
                "    return raw.simplified();\n"), "display:"),
        ("the card of our own link shows our saved name as it is",
         mutant("src/widget/widget.cpp",
                "lookup.ownName = [this] { return Names::sanitizeIncomingName(core->getUsername()); };",
                "lookup.ownName = [this] { return core->getUsername(); };"), "raw-read:"),
        ("a system row shows the name of a member as it came",
         mutant("src/model/air/airsystemrow.cpp", "    return Names::keptName(name, key, role);\n",
                "    return Names::sanitizeDisplayText(name);\n"), "display:"),
        ("a file name is cut inside a character",
         mutant("src/core/core.cpp", "Names::utf8Prefix(fileName, 254)", "fileName.toUtf8().left(254)"),
         "bytes:"),
        ("the transcript draws every mention as a link",
         mutant("src/chatlog/chatwidget.cpp", "look.mentions = Air::knownMentions(", "look.mentions = ("),
         "mentions:"),
        ("the vectors built into the desktop drift from tools/names",
         mutant("tools/names/name_vectors.json", "\"contract_version\"", "\"contract_version\" "),
         "copies:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")
    if failed:
        print("FAIL: check-names-desktop.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-names-desktop.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("FAIL: the desktop can show a name as markup, raw, or send a name the rules refuse:\n")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"ok: names on the desktop: {len(ui_files())} UI files read names cleaned and show them as "
          f"text; own names are checked before they go out")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-names-desktop.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
