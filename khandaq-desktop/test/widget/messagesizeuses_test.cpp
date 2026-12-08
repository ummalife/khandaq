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

// KHANDAQ (task 16, design/DESIGN.md "Typography"): the words around message text are uses of the message size
// (tokens.json "use-role"): the author's name in a group, the name and the words of a quote, the line of a forward
// and the time of an entry follow the message size and Heavier as message text does, by the rules of
// derive.TypeScale (tools/appearance/theme_vectors.json "type"), and a new size reaches the entries already on
// screen. What the test expects is read from the contract, what it checks is what the entry draws.

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airtypescale.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFontMetricsF>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QScreen>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextDocument>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <cmath>
#include <memory>
#include <set>

#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

namespace {
/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

QJsonObject jsonOf(const char* path)
{
    QFile file(QString::fromUtf8(path));
    return file.open(QIODevice::ReadOnly) ? QJsonDocument::fromJson(file.readAll()).object()
                                          : QJsonObject();
}

const QJsonObject& tokens()
{
    static const QJsonObject read = jsonOf(KHANDAQ_DESIGN_TOKENS);
    return read;
}

/** A CSS weight as Qt 5 has it. */
int qtWeight(int css)
{
    switch (css) {
    case 400:
        return QFont::Normal;
    case 500:
        return QFont::Medium;
    case 600:
        return QFont::DemiBold;
    default:
        return QFont::Bold;
    }
}

/** A use of tokens.json "use-role", as the contract gives it: its role, its weight and what scales it. */
struct Use
{
    QString role;
    int weight = 0;
    bool message = false;
};

Use useOf(const QString& name)
{
    const QJsonObject spec =
        tokens().value(QStringLiteral("use-role")).toObject().value(name).toObject();
    Use use;
    use.role = spec.value(QStringLiteral("role")).toString();
    use.weight = spec.value(QStringLiteral("weight")).toInt();
    use.message = spec.value(QStringLiteral("scales")).toString() == QLatin1String("message");
    return use;
}

AirTokens::TextRole roleOf(const QString& name)
{
    return name == QLatin1String("label")     ? AirTokens::TextRole::Label
           : name == QLatin1String("caption") ? AirTokens::TextRole::Caption
           : name == QLatin1String("heading") ? AirTokens::TextRole::Heading
           : name == QLatin1String("display") ? AirTokens::TextRole::Display
                                              : AirTokens::TextRole::Body;
}

/** The desktop's pixels and line of a role (tokens.json font.role, "desk"). */
QPair<double, double> deskOf(const QString& role)
{
    const QJsonArray desk = tokens()
                                .value(QStringLiteral("font"))
                                .toObject()
                                .value(QStringLiteral("role"))
                                .toObject()
                                .value(role)
                                .toObject()
                                .value(QStringLiteral("desk"))
                                .toArray();
    return {desk.at(0).toDouble(), desk.at(1).toDouble()};
}

/** A weight with Heavier on (tokens.json type-scale "heavier"); one not in the table stays. */
int heavierOf(int css)
{
    const QJsonObject table = tokens()
                                  .value(QStringLiteral("type-scale"))
                                  .toObject()
                                  .value(QStringLiteral("heavier"))
                                  .toObject();
    return table.value(QString::number(css)).toInt(css);
}

/** The pixels of a use at a message size, at 100 % of the interface: its role, scaled when the message size scales it. */
double pixelsOf(const Use& use, double factor)
{
    const double base = deskOf(use.role).first;
    return use.message ? Air::TypeScale::messagePx(base, factor, 1.0) : base;
}

/** The font a use is drawn in: Plex at its role, its pixels and its weight (one step heavier with Heavier). */
QFont fontOf(const Use& use, double factor, bool heavier)
{
    QFont font = AirStyle::instance().font(roleOf(use.role));
    const QScreen* const screen = QGuiApplication::primaryScreen();
    const qreal dpi = screen ? screen->logicalDotsPerInchY() : 96.0;
    font.setPointSizeF(pixelsOf(use, factor) * 72.0 / dpi);
    font.setWeight(qtWeight(use.message && heavier ? heavierOf(use.weight) : use.weight));
    return font;
}

/** The line of a use: its role's line grown with its pixels, at Normal (the line spacing is message text's). */
int lineOf(const Use& use, double factor)
{
    const QPair<double, double> desk = deskOf(use.role);
    return qRound(Air::TypeScale::linePx(desk.second, desk.first, pixelsOf(use, factor),
                                         Air::TypeScale::Spacing::Normal));
}

/** The factors of the message size the vectors hold, each once. */
std::set<double> vectorFactors()
{
    std::set<double> factors;
    const QJsonArray sizes = jsonOf(KHANDAQ_THEME_VECTORS)
                                 .value(QStringLiteral("type"))
                                 .toObject()
                                 .value(QStringLiteral("message_size"))
                                 .toArray();
    for (const QJsonValue& value : sizes) {
        factors.insert(value.toObject().value(QStringLiteral("factor")).toDouble());
    }
    return factors;
}

bool near(qreal a, qreal b)
{
    return std::abs(a - b) < 0.01;
}

/** The first part of line of the type Part. */
template <typename Part>
Part* partOf(const ChatLine& line)
{
    for (int column = 0; line.getContent(column); ++column) {
        if (auto* const part = qobject_cast<Part*>(line.getContent(column))) {
            return part;
        }
    }
    return nullptr;
}

/** Whether line shows a part of the type Part that takes room. */
template <typename Part>
bool shows(const ChatLine& line)
{
    const Part* const part = partOf<Part>(line);
    return part != nullptr && !part->boundingRect().isEmpty();
}

const ToxPk amina(QByteArray(32, '\x33'));
const QString aminaName = QStringLiteral("Amina");
const QString bilalName = QStringLiteral("Bilal Rahman");
const QString askedWords = QStringLiteral("When do we meet");
const QString plainWords = QStringLiteral("See you at five");
const QString replyWords = QStringLiteral("At the gate, after the prayer");
const QString forwardWords = QStringLiteral("The bus leaves at half past six");

Air::ReplyMeta askedMeta()
{
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = aminaName;
    meta.words = askedWords;
    return meta;
}

QString forwardHeader()
{
    return Air::forwardMark() + QStringLiteral("Forwarded from ") + bilalName + QLatin1Char('\n');
}

Message textAt(const QString& content, const QDateTime& when)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = when;
    return message;
}
} // namespace

class TestMessageSizeUses : public QObject
{
    Q_OBJECT
public:
    explicit TestMessageSizeUses(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanup();
    void cleanupTestCase();

    void theWordsAroundMessageTextAreUsesOfTheMessageSize();
    void anEntryDrawsItsNameQuoteForwardAndTimeAtTheMessageSize();
    void aNewSizeReachesTheEntriesOnScreen();
    void screenshots();

private:
    /**
     * The parts of an entry drawn as the contract says for a message size: the name, the quote, the line of a
     * forward and the time; the reason of the first that is not, or empty.
     */
    QString drawnAt(const ChatLine& entry, double factor, bool heavier) const;
    void setSize(double factor, bool heavier);
    /** A group of its own, a log and the form that shows it, with three entries of Amina and one of ours. */
    bool openGroup();
    /** The line of the log whose words start so, once the log shows it. */
    ChatLine::Ptr lineSaying(const QString& words) const;

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    FriendList friendList;
    GroupList groupList;
    int groupNumber = -1;
    std::unique_ptr<Group> group;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<GroupChatForm> form;
    ChatWidget* view = nullptr;
};

void TestMessageSizeUses::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY2(!tokens().isEmpty(), "no design/system/tokens.json at " KHANDAQ_DESIGN_TOKENS);
    QVERIFY2(vectorFactors().size() >= 10, "no type vectors at " KHANDAQ_THEME_VECTORS);
    Q_INIT_RESOURCE(translations);
    settings.reset(new Settings(messages));
    // The test draws emoji with the font, as the pack is not loaded here.
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (core) {
        groupNumber =
            core->createGroup(QStringLiteral("Reading circle"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    }
}

void TestMessageSizeUses::cleanup()
{
    if (settings) {
        settings->setMessageText(AppearanceDocument::Text());
    }
    view = nullptr;
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
}

void TestMessageSizeUses::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestMessageSizeUses::setSize(double factor, bool heavier)
{
    AppearanceDocument::Text text = settings->getMessageText();
    text.messageSize = factor;
    text.heavier = heavier;
    settings->setMessageText(text);
}

QString TestMessageSizeUses::drawnAt(const ChatLine& entry, double factor, bool heavier) const
{
    const QString heavy = heavier ? QStringLiteral(", Heavier") : QString();
    const QString at = QStringLiteral(" at %1%2").arg(factor).arg(heavy);
    // The author's name over the words, on one line.
    const Use author = useOf(QStringLiteral("author-name"));
    auto* const name = qobject_cast<AirAuthorName*>(entry.getContent(0));
    if (!name) {
        return QStringLiteral("no name");
    }
    const QFontMetricsF nameType(fontOf(author, factor, heavier));
    if (!near(name->getAscent(), nameType.ascent())
        || !near(name->boundingRect().height(), lineOf(author, factor))
        || !near(name->measureWithin(1000).width,
                 std::ceil(nameType.horizontalAdvance(name->getText())))) {
        return QStringLiteral("the name is %1 px high, ascent %2 (%3 and %4 asked)")
                   .arg(name->boundingRect().height())
                   .arg(name->getAscent())
                   .arg(lineOf(author, factor))
                   .arg(nameType.ascent())
               + at;
    }
    // The time, with nothing before it.
    const Use meta = useOf(QStringLiteral("message-meta"));
    const auto* const time = qobject_cast<const AirLabel*>(entry.getContent(2));
    if (!time) {
        return QStringLiteral("no time");
    }
    const QFontMetricsF timeType(fontOf(meta, factor, heavier));
    if (!near(time->getAscent(), timeType.ascent())
        || !near(time->boundingRect().height(), lineOf(meta, factor))
        || !near(time->naturalWidth(), timeType.horizontalAdvance(time->getText()))) {
        return QStringLiteral("the time is %1 px wide and %2 high (%3 and %4 asked)")
                   .arg(time->naturalWidth())
                   .arg(time->boundingRect().height())
                   .arg(timeType.horizontalAdvance(time->getText()))
                   .arg(lineOf(meta, factor))
               + at;
    }
    // The quote: its name on a line, its words on another, the plate as wide as the wider of them.
    const auto* const quote = partOf<AirQuote>(entry);
    if (quote && !quote->boundingRect().isEmpty()) {
        const Use quoteName = useOf(QStringLiteral("quote-name"));
        const Use quoteText = useOf(QStringLiteral("quote-text"));
        const QFontMetricsF nameOfQuote(fontOf(quoteName, factor, heavier));
        const QFontMetricsF wordsOfQuote(fontOf(quoteText, factor, heavier));
        const qreal height = AirTokens::Space::s4 + lineOf(quoteName, factor) + AirTokens::Space::s2
                             + lineOf(quoteText, factor) + AirTokens::Space::s4;
        const QString quotedName = AirStrings::quotedName(quote->quotedAuthor());
        const QString quotedWords = AirStrings::shownQuote(askedWords);
        const qreal width = std::max(std::ceil(nameOfQuote.horizontalAdvance(quotedName)),
                                     std::ceil(wordsOfQuote.horizontalAdvance(quotedWords)))
                            + 2 * AirTokens::Space::s8;
        if (!near(quote->getAscent(), nameOfQuote.ascent())
            || !near(quote->boundingRect().height(), height)
            || !near(quote->boundingRect().width(), width)) {
            return QStringLiteral("the quote is %1 by %2 (%3 by %4 asked)")
                       .arg(quote->boundingRect().width())
                       .arg(quote->boundingRect().height())
                       .arg(width)
                       .arg(height)
                   + at;
        }
    }
    // The line of a forward.
    const auto* const forward = partOf<AirForwardLine>(entry);
    if (forward && !forward->boundingRect().isEmpty()) {
        const Use line = useOf(QStringLiteral("forward-line"));
        const QFontMetricsF forwardType(fontOf(line, factor, heavier));
        if (!near(forward->getAscent(), forwardType.ascent())
            || !near(forward->boundingRect().height(), lineOf(line, factor))
            || !near(forward->naturalWidth(),
                     forwardType.horizontalAdvance(forward->getSpokenText()))) {
            return QStringLiteral("the forward line is %1 px wide and %2 high (%3 and %4 asked)")
                       .arg(forward->naturalWidth())
                       .arg(forward->boundingRect().height())
                       .arg(forwardType.horizontalAdvance(forward->getSpokenText()))
                       .arg(lineOf(line, factor))
                   + at;
        }
    }
    return QString();
}

/**
 * @brief The contract names the uses around message text with the message size: the author's name, the name and
 * the words of a quote, the line of a forward and the time; what the test reads of them is the contract's.
 */
void TestMessageSizeUses::theWordsAroundMessageTextAreUsesOfTheMessageSize()
{
    for (const QString& name : {QStringLiteral("author-name"), QStringLiteral("quote-name"),
                                QStringLiteral("quote-text"), QStringLiteral("forward-line"),
                                QStringLiteral("message-meta"), QStringLiteral("composer")}) {
        const Use use = useOf(name);
        QVERIFY2(use.message, qPrintable(name));
        QVERIFY2(deskOf(use.role).first > 0, qPrintable(name));
    }
    // The service lines and the interface keep the interface size.
    QVERIFY(!useOf(QStringLiteral("service-line")).message);
    QVERIFY(!useOf(QStringLiteral("conversation-header")).message);
}

/**
 * @brief An entry of a group draws its author's name, the quote of what it answers, the line of a forward and its
 * time in the type of the message size, as the vectors size it, one step heavier with Heavier, its lines in
 * proportion, at every size of the vectors; at M as before.
 */
void TestMessageSizeUses::anEntryDrawsItsNameQuoteForwardAndTimeAtTheMessageSize()
{
    ChatMessage::AirLook look;
    look.who = aminaName;
    look.tone = 2;
    look.spokenWho = aminaName;
    look.forward.kind = Air::ForwardLine::Kind::Said;
    look.forward.name = bilalName;
    look.quoted = Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, aminaName, 2);
    const QString words = Air::replyHead(askedMeta()) + forwardHeader() + forwardWords;
    for (const bool heavier : {false, true}) {
        for (const double factor : vectorFactors()) {
            setSize(factor, heavier);
            const QDateTime when(QDate(2026, 11, 28), QTime(17, 5));
            const ChatMessage::Ptr entry =
                ChatMessage::createChatMessage(look, look.who, words, ChatMessage::NORMAL, when,
                                               Air::EntryMarks{}, *documents, *smileys, *settings,
                                               style);
            entry->setAuthorShown(true);
            entry->layout(900, QPointF(0, 0));
            QVERIFY(shows<AirQuote>(*entry));
            QVERIFY(shows<AirForwardLine>(*entry));
            const QString wrong = drawnAt(*entry, factor, heavier);
            QVERIFY2(wrong.isEmpty(), qPrintable(wrong));
        }
    }
}

bool TestMessageSizeUses::openGroup()
{
    if (!core || groupNumber < 0) {
        return false;
    }
    group.reset(new Group(groupNumber,
                          core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("Reading circle"), false, QStringLiteral("Me"), *core,
                          *core, friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    form.reset(new GroupChatForm(*core, group.get(), *log, *dispatcher, *settings, *documents,
                                 *smileys, style, messages, friendList, groupList));
    form->resize(720, 640);
    // GenericChatForm::show puts a form into the window's layout; the test shows it alone.
    form->setVisible(true);
    if (!QTest::qWaitForWindowExposed(form.get())) {
        return false;
    }
    view = form->findChild<ChatWidget*>();
    if (!view) {
        return false;
    }
    const QDateTime start = QDateTime::currentDateTime().addSecs(-600);
    log->onRelayedMessageReceived(amina, aminaName, textAt(askedWords, start));
    log->onRelayedMessageReceived(amina, aminaName, textAt(plainWords, start.addSecs(60)));
    const QString reply = Air::replyHead(askedMeta()) + replyWords;
    log->onRelayedMessageReceived(amina, aminaName, textAt(reply, start.addSecs(120)));
    log->onRelayedMessageReceived(amina, aminaName,
                                  textAt(forwardHeader() + forwardWords, start.addSecs(180)));
    return lineSaying(forwardWords) != nullptr;
}

ChatLine::Ptr TestMessageSizeUses::lineSaying(const QString& words) const
{
    QElapsedTimer waited;
    waited.start();
    while (waited.elapsed() < 5000) {
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const ChatLineContent* const body = line->getContent(1);
            if (body && body->getText().endsWith(words)) {
                return line;
            }
        }
        QTest::qWait(20);
    }
    return nullptr;
}

/**
 * @brief A new message size or Heavier, chosen while a group is open, reaches the entries it shows: their names,
 * quotes, lines of a forward and times take the new type and the log lays them out again; the day over them keeps
 * the interface's. The composer, what is typed and its placeholder, takes the type of message text.
 */
void TestMessageSizeUses::aNewSizeReachesTheEntriesOnScreen()
{
    if (!openGroup()) {
        QSKIP("No group to show");
    }
    const ChatLine::Ptr reply = lineSaying(replyWords);
    const ChatLine::Ptr forward = lineSaying(forwardWords);
    QVERIFY(reply && forward);
    QVERIFY(shows<AirQuote>(*reply));
    QVERIFY(shows<AirForwardLine>(*forward));
    QString wrong = drawnAt(*reply, 1.0, false) + drawnAt(*forward, 1.0, false);
    QVERIFY2(wrong.isEmpty(), qPrintable(wrong));
    const qreal heightAtM = forward->sceneBoundingRect().height();

    struct Choice
    {
        double factor;
        bool heavier;
    };
    for (const Choice& choice : {Choice{1.25, false}, Choice{0.875, true}, Choice{2.0, true},
                                 Choice{1.0, false}}) {
        setSize(choice.factor, choice.heavier);
        QTest::qWait(50);
        // The same lines, not new ones: what was on screen took the choice.
        QVERIFY(lineSaying(forwardWords) == forward);
        wrong = drawnAt(*reply, choice.factor, choice.heavier)
                + drawnAt(*forward, choice.factor, choice.heavier);
        QVERIFY2(wrong.isEmpty(), qPrintable(wrong));
        // Laid out again in the new type.
        const auto* const line = partOf<AirForwardLine>(*forward);
        if (line == nullptr) {
            QFAIL("The forward has no line");
        }
        QCOMPARE(line->sceneBoundingRect().height(),
                 qreal(lineOf(useOf(QStringLiteral("forward-line")), choice.factor)));
        if (choice.factor > 1.0) {
            QVERIFY(forward->sceneBoundingRect().height() > heightAtM);
        } else if (choice.factor < 1.0) {
            QVERIFY(forward->sceneBoundingRect().height() < heightAtM);
        }
        // The composer: the words typed and the placeholder, in the type of message text.
        const auto* const composer = form->findChild<ChatTextEdit*>();
        QVERIFY(composer);
        const QFontMetricsF typed(AirStyle::instance().messageFont(choice.factor, choice.heavier));
        const QString sample = QStringLiteral("Message");
        const QFont typedFont = composer->document()->defaultFont();
        const QFont placeholderFont = composer->viewport()->font();
        for (const QFont* shown : {&typedFont, &placeholderFont}) {
            const QFontMetricsF drawn(*shown);
            QVERIFY2(near(drawn.ascent(), typed.ascent())
                         && near(drawn.horizontalAdvance(sample), typed.horizontalAdvance(sample)),
                     qPrintable(QStringLiteral("the composer's %1 has an ascent of %2, %3 asked at %4")
                                    .arg(shown == &typedFont ? QStringLiteral("text")
                                                             : QStringLiteral("placeholder"))
                                    .arg(drawn.ascent())
                                    .arg(typed.ascent())
                                    .arg(choice.factor)));
        }
        // The day over the entries is a service line: the interface size.
        const Use service = useOf(QStringLiteral("service-line"));
        const qreal serviceAscent =
            QFontMetricsF(fontOf(service, choice.factor, choice.heavier)).ascent();
        for (const ChatLine::Ptr& shown : view->spokenLines()) {
            if (shown->getLayout() == ChatLine::Layout::AirDay) {
                QVERIFY(near(shown->getContent(0)->getAscent(), serviceAscent));
            }
        }
    }
    QCOMPARE(forward->sceneBoundingRect().height(), heightAtM);
}

/**
 * @brief The open group at XS, M and XL, offscreen, into the folder KHANDAQ_TYPE_USE_SHOTS names: the name, a
 * reply with its quote, a forward and the times, each size chosen while the group shows.
 */
void TestMessageSizeUses::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TYPE_USE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TYPE_USE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    if (!openGroup()) {
        QSKIP("No group to show");
    }
    struct Shot
    {
        const char* name;
        double factor;
    };
    for (const Shot& shot : {Shot{"m", 1.0}, Shot{"xs", 0.875}, Shot{"xl", 1.25}}) {
        setSize(shot.factor, false);
        QTest::qWait(300);
        const QString file = QStringLiteral("group-%1.png").arg(QLatin1String(shot.name));
        QVERIFY(form->grab().save(QDir(folder).filePath(file)));
    }
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its
    // own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them: the line heights are theirs.
    AirStyle::installFonts();
    TestMessageSizeUses test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "messagesizeuses_test.moc"
