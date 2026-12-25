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

// KHANDAQ (links, task 11): the link contract of docs/LINKS.md on the desktop. The parser, the
// builder, the route and the pending link against every vector of tools/links/link_vectors.json
// (§14.1), read where the repository keeps it; then the one router of the app, the pending link
// on disk (§8, §14.4) and what a start argument is (§13).

#include "src/model/links/linkrouter.h"
#include "src/model/links/links.h"
#include "src/widget/air/airstrings.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QTranslator>
#include <QtTest/QtTest>

#ifndef KHANDAQ_LINK_VECTORS
#error "KHANDAQ_LINK_VECTORS names tools/links/link_vectors.json (cmake/Testing.cmake)"
#endif

using Links::Decision;

namespace {
/** What the router did, by its name: QCOMPARE prints it. */
QString did(const Decision& decision)
{
    return Links::toString(decision.what);
}

QString did(Decision::Do what)
{
    return Links::toString(what);
}

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_LINK_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** A parse result in the words of the reference, for the fields a vector names. */
QJsonObject asJson(const Links::Link& link)
{
    QJsonObject out;
    out.insert(QStringLiteral("ok"), link.ok);
    if (!link.ok) {
        out.insert(QStringLiteral("code"), link.code);
        out.insert(QStringLiteral("detail"),
                   link.detail.isEmpty() ? QJsonValue(QJsonValue::Null) : QJsonValue(link.detail));
        return out;
    }
    out.insert(QStringLiteral("kind"), link.kind);
    out.insert(QStringLiteral("version"), link.version);
    out.insert(QStringLiteral("form"), link.form);
    QJsonObject target;
    if (link.isPerson()) {
        target.insert(QStringLiteral("tox_id"), link.toxId);
        target.insert(QStringLiteral("public_key"), link.publicKey);
        target.insert(QStringLiteral("nospam"), link.nospam);
    } else {
        target.insert(QStringLiteral("group_key"), link.groupKey);
    }
    target.insert(QStringLiteral("name_hint"),
                  link.nameHint.isNull() ? QJsonValue(QJsonValue::Null) : QJsonValue(link.nameHint));
    out.insert(QStringLiteral("target"), target);
    out.insert(QStringLiteral("canonical"), link.canonical);
    out.insert(QStringLiteral("display_name"), link.displayName);
    out.insert(QStringLiteral("label"), link.label);
    return out;
}

/**
 * Compares each field the vector expects, display_name too: KHANDAQ (names, 01.12.2026) the name
 * rules of docs/NAMES.md are on the desktop.
 */
void compareResult(const QString& id, const Links::Link& got, const QJsonObject& want,
                   QStringList& failures)
{
    const QJsonObject have = asJson(got);
    for (auto it = want.constBegin(); it != want.constEnd(); ++it) {
        if (have.value(it.key()) != it.value()) {
            failures << QStringLiteral("%1: %2 = %3, want %4")
                            .arg(id, it.key(),
                                 QString::fromUtf8(QJsonDocument(QJsonArray{have.value(it.key())})
                                                       .toJson(QJsonDocument::Compact)),
                                 QString::fromUtf8(QJsonDocument(QJsonArray{it.value()})
                                                       .toJson(QJsonDocument::Compact)));
        }
    }
    if (got.ok) {
        // What every client relies on: the canonical link parses back to itself, alone or pasted.
        const Links::Link again = Links::parseLink(got.canonical);
        if (!again.ok || again.canonical != got.canonical || again.key() != got.key()
            || again.nameHint != got.nameHint) {
            failures << id + QStringLiteral(": the canonical link does not parse back");
        } else if (asJson(Links::findLink(got.canonical)) != asJson(again)) {
            failures << id + QStringLiteral(": find_link(canonical) differs from parse_link");
        }
    }
}

QString routeWords(const Decision& decision, const Links::Card& card)
{
    QJsonObject out;
    out.insert(QStringLiteral("do"), Links::toString(decision.what));
    switch (decision.what) {
    case Decision::Do::Ignore:
        break;
    case Decision::Do::StorePending:
        out.insert(QStringLiteral("pending"), decision.pending);
        break;
    case Decision::Do::ShowError:
        out.insert(QStringLiteral("message"), decision.message);
        out.insert(QStringLiteral("code"), decision.code);
        break;
    case Decision::Do::ShowCard: {
        out.insert(QStringLiteral("card"),
                   decision.link.isPerson() ? QStringLiteral("contact") : QStringLiteral("group"));
        out.insert(QStringLiteral("state"), Links::toString(card.state));
        QJsonArray actions;
        for (const Links::Action action : card.actions) {
            actions.append(Links::toString(action));
        }
        out.insert(QStringLiteral("actions"), actions);
        out.insert(QStringLiteral("name_from"), Links::toString(card.nameFrom));
        break;
    }
    }
    return QString::fromUtf8(QJsonDocument(out).toJson(QJsonDocument::Compact));
}

QString canonicalJson(const QJsonObject& object)
{
    return QString::fromUtf8(QJsonDocument(object).toJson(QJsonDocument::Compact));
}

const QString isaLink = QStringLiteral(
    "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00D"
    "B16A.AE7226");
const QString groupLink =
    QStringLiteral("khandaq://group/C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604");
constexpr qint64 day = 24 * 3600;
} // namespace

class TestLinks : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void constantsAreTheContracts();
    void parseVectors();
    void findVectors();
    void buildVectors();
    void routeVectors();
    void pendingVectors();
    void messagesAreTheContracts();
    void aTamperedCheckOrHostIsRefused();
    void aGroupsKeyIsReadFromItsLinkOfToday();

    void theRouterShowsOnlyWhenReady();
    void theRouterKeepsWhatItCannotShowYet();
    void theRouterLeavesWhatIsNotOurs();
    void pendingLinkLastWinsAndGoesOnce();
    void pendingLinkExpiresAfterSevenDays();
    void pendingLinkFromTheFutureIsDropped();
    void pendingLinkOnDiskIsOnlyTheOwners();
    void aBrokenSlotIsDroppedQuietly();

    void everyLinkOfOursIsAStartArgument();
    void otherArgumentsNoLongerStopTheApp();
    void eventDataKeepsWhatTheLinkSays();

private:
    QJsonObject doc;
    QTemporaryDir dir;
    QString slotPath() const;
};

void TestLinks::initTestCase()
{
    doc = vectors();
    QVERIFY2(!doc.isEmpty(), "tools/links/link_vectors.json was not read: " KHANDAQ_LINK_VECTORS);
    QCOMPARE(doc.value(QStringLiteral("contract_version")).toInt(), 1);
    QVERIFY(dir.isValid());
}

QString TestLinks::slotPath() const
{
    return dir.filePath(QStringLiteral("pending-link.json"));
}

void TestLinks::constantsAreTheContracts()
{
    const QJsonObject constants = doc.value(QStringLiteral("constants")).toObject();
    QCOMPARE(constants.value(QStringLiteral("host")).toString(), QLatin1String(Links::host));
    QCOMPARE(constants.value(QStringLiteral("app_scheme")).toString(),
             QLatin1String(Links::appScheme));
    QCOMPARE(constants.value(QStringLiteral("legacy_scheme")).toString(),
             QLatin1String(Links::legacyScheme));
    QCOMPARE(constants.value(QStringLiteral("max_input_chars")).toInt(), Links::maxInputChars);
    QCOMPARE(constants.value(QStringLiteral("check_hex_chars")).toInt(), Links::checkHexChars);
    QCOMPARE(static_cast<qint64>(constants.value(QStringLiteral("pending_ttl_seconds")).toDouble()),
             Links::pendingTtlSeconds);
    const QJsonObject kinds = constants.value(QStringLiteral("kinds")).toObject();
    QCOMPARE(kinds.keys(), (QStringList{QStringLiteral("g"), QStringLiteral("u")}));
    QCOMPARE(kinds.value(QStringLiteral("u")).toObject().value(QStringLiteral("name_max_bytes")).toInt(),
             Links::personNameMaxBytes);
    QCOMPARE(kinds.value(QStringLiteral("g")).toObject().value(QStringLiteral("name_max_bytes")).toInt(),
             Links::groupNameMaxBytes);
}

void TestLinks::parseVectors()
{
    QStringList failures;
    const QJsonArray cases = doc.value(QStringLiteral("parse_cases")).toArray();
    QVERIFY(cases.size() >= 150);
    for (const QJsonValue& value : cases) {
        const QJsonObject c = value.toObject();
        compareResult(c.value(QStringLiteral("id")).toString(),
                      Links::parseLink(c.value(QStringLiteral("input")).toString()),
                      c.value(QStringLiteral("expect")).toObject(), failures);
    }
    QVERIFY2(failures.isEmpty(), qPrintable(failures.join(QLatin1Char('\n'))));
}

void TestLinks::findVectors()
{
    QStringList failures;
    const QJsonArray cases = doc.value(QStringLiteral("find_cases")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject c = value.toObject();
        compareResult(c.value(QStringLiteral("id")).toString(),
                      Links::findLink(c.value(QStringLiteral("text")).toString()),
                      c.value(QStringLiteral("expect")).toObject(), failures);
    }
    QVERIFY2(failures.isEmpty(), qPrintable(failures.join(QLatin1Char('\n'))));
}

void TestLinks::buildVectors()
{
    // play_store and android_intent are the page's and Android's; the desktop builds web and
    // scheme. KHANDAQ (names, 01.12.2026): every vector, the two that clean a name by docs/NAMES.md
    // too.
    QVERIFY(Links::namesContractPorted());
    QStringList failures;
    int compared = 0;
    const QJsonArray cases = doc.value(QStringLiteral("build_cases")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject c = value.toObject();
        const QString id = c.value(QStringLiteral("id")).toString();
        const QString kind = c.value(QStringLiteral("kind")).toString();
        const QString ident = c.value(QStringLiteral("ident")).toString();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonObject want = c.value(QStringLiteral("expect")).toObject();
        QString error;
        const QString web = Links::buildLink(kind, ident, name, Links::Form::Web, &error);
        const QString scheme = Links::buildLink(kind, ident, name, Links::Form::Scheme);
        ++compared;
        if (want.contains(QStringLiteral("error"))) {
            if (!web.isEmpty() || error != want.value(QStringLiteral("error")).toString()) {
                failures << QStringLiteral("%1: error = %2, want %3")
                                .arg(id, error, want.value(QStringLiteral("error")).toString());
            }
            continue;
        }
        if (web != want.value(QStringLiteral("web")).toString()) {
            failures << QStringLiteral("%1: web = %2").arg(id, web);
        }
        if (scheme != want.value(QStringLiteral("scheme")).toString()) {
            failures << QStringLiteral("%1: scheme = %2").arg(id, scheme);
        }
        const Links::Link parsed = Links::parseLink(web);
        if (!parsed.ok || parsed.canonical != web) {
            failures << id + QStringLiteral(": the built link is not canonical");
        }
        const Links::Link fromScheme = Links::parseLink(scheme);
        if (!fromScheme.ok || fromScheme.key() != parsed.key()
            || fromScheme.nameHint != parsed.nameHint) {
            failures << id + QStringLiteral(": the scheme form differs from the web form");
        }
    }
    QCOMPARE(compared, cases.size());
    QVERIFY2(failures.isEmpty(), qPrintable(failures.join(QLatin1Char('\n'))));
}

void TestLinks::routeVectors()
{
    QStringList failures;
    const QJsonArray cases = doc.value(QStringLiteral("route_cases")).toArray();
    QVERIFY(cases.size() >= 20);
    for (const QJsonValue& value : cases) {
        const QJsonObject c = value.toObject();
        const QJsonObject state = c.value(QStringLiteral("state")).toObject();
        Links::Card card;
        const Decision decision = Links::route(
            c.value(QStringLiteral("link")).toString(),
            Links::appStateFromString(state.value(QStringLiteral("app")).toString()),
            state.value(QStringLiteral("self_public_key")).toString(),
            Links::relationFromString(
                state.value(QStringLiteral("relation")).toString(QStringLiteral("none"))),
            &card);
        const QString got = routeWords(decision, card);
        const QString want = canonicalJson(c.value(QStringLiteral("expect")).toObject());
        if (got != want) {
            failures << QStringLiteral("%1: route = %2, want %3")
                            .arg(c.value(QStringLiteral("id")).toString(), got, want);
        }
    }
    QVERIFY2(failures.isEmpty(), qPrintable(failures.join(QLatin1Char('\n'))));
}

void TestLinks::pendingVectors()
{
    const QJsonArray cases = doc.value(QStringLiteral("pending_cases")).toArray();
    QVERIFY(cases.size() >= 5);
    for (const QJsonValue& value : cases) {
        const QJsonObject c = value.toObject();
        const qint64 storedAt = static_cast<qint64>(c.value(QStringLiteral("stored_at")).toDouble());
        const qint64 now = static_cast<qint64>(c.value(QStringLiteral("now")).toDouble());
        const bool deliver = c.value(QStringLiteral("expect")).toString() == QLatin1String("deliver");
        QVERIFY2(Links::pendingIsFresh(storedAt, now) == deliver,
                 qPrintable(c.value(QStringLiteral("id")).toString()));
        // The store on disk decides as the reference does.
        Links::PendingLinkStore store(slotPath());
        QVERIFY(store.put(isaLink, storedAt));
        QCOMPARE(store.take(now), deliver ? isaLink : QString());
        QVERIFY(store.isEmpty());
    }
}

void TestLinks::messagesAreTheContracts()
{
    // The English of the three messages is the contract's, word for word; Russian too.
    const QJsonObject messages = doc.value(QStringLiteral("messages")).toObject();
    const struct
    {
        const char* key;
        AirStrings::Text text;
    } pairs[] = {
        {"damaged", AirStrings::Text::LinkDamaged},
        {"update", AirStrings::Text::LinkUpdate},
        {"not_khandaq", AirStrings::Text::LinkNotKhandaq},
    };
    for (const auto& pair : pairs) {
        const QJsonObject texts = messages.value(QLatin1String(pair.key)).toObject();
        QCOMPARE(QString::fromUtf8(AirStrings::source(pair.text)),
                 texts.value(QStringLiteral("en")).toString());
    }
    Q_INIT_RESOURCE(translations);
    QTranslator russian;
    QVERIFY(russian.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&russian);
    for (const auto& pair : pairs) {
        const QJsonObject texts = messages.value(QLatin1String(pair.key)).toObject();
        QCOMPARE(AirStrings::text(pair.text), texts.value(QStringLiteral("ru")).toString());
    }
    // The download page sends people to this place by its name, word for word (§9.2).
    QCOMPARE(AirStrings::text(AirStrings::Text::StartInviteQuestion),
             QStringLiteral("Есть ссылка-приглашение?"));
    QCoreApplication::removeTranslator(&russian);
    QCOMPARE(QString::fromUtf8(AirStrings::source(AirStrings::Text::StartInviteQuestion)),
             QStringLiteral("Have an invitation link?"));
}

void TestLinks::aTamperedCheckOrHostIsRefused()
{
    QVERIFY(Links::parseLink(isaLink).ok);
    // One digit of the check, one of the ID: damaged, never another person.
    QString check = isaLink;
    check.replace(check.size() - 1, 1, QLatin1Char('7'));
    QCOMPARE(Links::parseLink(check).code, QStringLiteral("damaged"));
    QCOMPARE(Links::parseLink(check).detail, QStringLiteral("check"));
    // A look-alike host, or ours under another, is not ours.
    for (const QString& host : {QStringLiteral("khandaq.org.evil.example"),
                                QStringLiteral("evil.example"), QStringLiteral("khandaq.0rg"),
                                QStringLiteral("www.khandaq.org")}) {
        QString other = isaLink;
        other.replace(QStringLiteral("khandaq.org"), host);
        QVERIFY2(!Links::parseLink(other).ok, qPrintable(host));
        QVERIFY2(!Links::isOurs(other), qPrintable(host));
    }
}

/**
 * KHANDAQ (GRP-30): the key of a group in its link of today, the web or the app form, in any text,
 * as Android's KhandaqLink.groupKeyIn reads it (GroupLinkReadTest, with its links: build-g-name and
 * build-g of the vectors); none from a person's link, a legacy form (read where it always was), a
 * link that does not open, another site's, or no link.
 */
void TestLinks::aGroupsKeyIsReadFromItsLinkOfToday()
{
    const QString group =
        QStringLiteral("C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604");
    const QString name = QStringLiteral(".0KHQtdC80YzRjw.D9A2F0");
    const QString web = QStringLiteral("https://khandaq.org/g#1.") + group + name;
    const QString app = QStringLiteral("khandaq://g/1.") + group + name;
    const QString unnamed =
        QStringLiteral("https://khandaq.org/g#1.") + group + QStringLiteral(".6ABFC3");
    const QStringList linked{
        web, unnamed, app, QStringLiteral("  Join «Семья» on Khandaq: ") + web + QLatin1Char('\n'),
        QLatin1Char('(') + web + QStringLiteral(").")};
    for (const QString& text : linked) {
        QCOMPARE(Links::groupKeyIn(text), group);
    }
    const QStringList none{
        QString(),
        QStringLiteral(""),
        group,
        QStringLiteral("https://khandaq.org/g#1.") + group + QStringLiteral(".6ABFC4"),
        QStringLiteral("https://example.org/g#1.") + group + QStringLiteral(".6ABFC3"),
        isaLink,
        QStringLiteral("khandaq:group:") + group,
        QStringLiteral("khandaq://group/") + group,
        QStringLiteral("tox:") + group};
    for (const QString& text : none) {
        QVERIFY2(Links::groupKeyIn(text).isEmpty(), qPrintable(text));
    }
}

void TestLinks::theRouterShowsOnlyWhenReady()
{
    Links::PendingLinkStore store(slotPath());
    bool ready = true;
    qint64 now = 1764547200;
    Links::Router router(store, [&ready] { return ready; }, [&now] { return now; });
    QStringList shown;
    router.setHandler(QStringLiteral("u"), [&shown](const Links::Link& link) {
        shown << QStringLiteral("u ") + link.publicKey;
    });
    router.setHandler(QStringLiteral("g"), [&shown](const Links::Link& link) {
        shown << QStringLiteral("g ") + link.groupKey;
    });
    QStringList errors;
    router.setErrorHandler([&errors](const QString& message, const QString&) { errors << message; });

    QCOMPARE(did(router.open(isaLink)), did(Decision::Do::ShowCard));
    QCOMPARE(did(router.open(groupLink)), did(Decision::Do::ShowCard));
    QCOMPARE(shown, (QStringList{
                        QStringLiteral(
                            "u 112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A303529308"),
                        QStringLiteral(
                            "g C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604")}));
    QCOMPARE(did(router.open(isaLink.left(isaLink.size() - 3))), did(Decision::Do::ShowError));
    // A kind this version does not know, with its check right (vector scheme-kind-unknown).
    QCOMPARE(did(router.open(QStringLiteral("khandaq://x/1.ABC.1E297A"))),
             did(Decision::Do::ShowError));
    QCOMPARE(errors, (QStringList{QStringLiteral("damaged"), QStringLiteral("update")}));
    QVERIFY(store.isEmpty());
}

void TestLinks::theRouterKeepsWhatItCannotShowYet()
{
    // At the start window (or logged out): nothing shows, the link waits on disk; signed in, it
    // shows once, and the slot is empty before the card opens.
    Links::PendingLinkStore store(slotPath());
    bool ready = false;
    qint64 now = 1764547200;
    Links::Router router(store, [&ready] { return ready; }, [&now] { return now; });
    int shown = 0;
    bool emptyWhenShown = false;
    router.setHandler(QStringLiteral("u"), [&](const Links::Link&) {
        ++shown;
        emptyWhenShown = store.isEmpty();
    });
    router.setErrorHandler([&shown](const QString&, const QString&) { ++shown; });

    const Decision kept = router.open(QStringLiteral("  tox:") + isaLink.mid(24, 76) + QStringLiteral(" "));
    QCOMPARE(did(kept), did(Decision::Do::StorePending));
    QCOMPARE(shown, 0);
    QVERIFY(!store.isEmpty());
    // Asked again while still at the start window: it waits on.
    QVERIFY(!router.deliverPending());
    QCOMPARE(shown, 0);
    QVERIFY(!store.isEmpty());

    now += day;
    ready = true;
    QVERIFY(router.deliverPending());
    QCOMPARE(shown, 1);
    QVERIFY(emptyWhenShown);
    QVERIFY(!router.deliverPending());
    QCOMPARE(shown, 1);

    // A link of ours that is refused waits too, and says why once the profile is open.
    ready = false;
    QCOMPARE(did(router.open(isaLink.left(isaLink.size() - 3))), did(Decision::Do::StorePending));
    ready = true;
    QVERIFY(router.deliverPending());
    QCOMPARE(shown, 2);

    // A kind without a handler yet waits as a link before sign-in does.
    Links::Router early(store, [] { return true; }, [&now] { return now; });
    QCOMPARE(did(early.open(groupLink)), did(Decision::Do::StorePending));
    const Links::Link kept2 = Links::parseLink(store.take(now));
    QVERIFY(kept2.isGroup());
    QCOMPARE(kept2.groupKey, groupLink.right(64));
    QVERIFY(store.isEmpty());
}

void TestLinks::theRouterLeavesWhatIsNotOurs()
{
    Links::PendingLinkStore store(slotPath());
    bool ready = false;
    Links::Router router(store, [&ready] { return ready; }, [] { return qint64(1764547200); });
    int shown = 0;
    router.setHandler(QStringLiteral("u"), [&shown](const Links::Link&) { ++shown; });
    router.setErrorHandler([&shown](const QString&, const QString&) { ++shown; });
    for (const QString& text : {QString(), QStringLiteral("   "),
                                QStringLiteral("https://example.com/u#1.AAAA.123456"),
                                QStringLiteral("hello")}) {
        QCOMPARE(did(router.open(text)), did(Decision::Do::Ignore));
    }
    QVERIFY(store.isEmpty());
    ready = true;
    QCOMPARE(did(router.open(QStringLiteral("   "))), did(Decision::Do::Ignore));
    QCOMPARE(did(router.open(QStringLiteral("https://example.com"))), did(Decision::Do::ShowError));
    QCOMPARE(shown, 1);
}

void TestLinks::pendingLinkLastWinsAndGoesOnce()
{
    Links::PendingLinkStore store(slotPath());
    QVERIFY(store.isEmpty());
    QVERIFY(store.put(isaLink, 100));
    QVERIFY(store.put(groupLink, 200));
    QCOMPARE(store.take(300), groupLink);
    QVERIFY(store.isEmpty());
    QCOMPARE(store.take(300), QString());
    // A new store on the same file is the same slot: it outlives the instance that kept it.
    QVERIFY(store.put(isaLink, 100));
    QCOMPARE(Links::PendingLinkStore(slotPath()).take(200), isaLink);
    QVERIFY(store.isEmpty());
}

void TestLinks::pendingLinkExpiresAfterSevenDays()
{
    Links::PendingLinkStore store(slotPath());
    const qint64 storedAt = 1764547200;
    QVERIFY(store.put(isaLink, storedAt));
    QCOMPARE(store.take(storedAt + Links::pendingTtlSeconds - 1), isaLink);
    QVERIFY(store.put(isaLink, storedAt));
    QCOMPARE(store.take(storedAt + Links::pendingTtlSeconds), QString());
    // Gone, not kept for later.
    QVERIFY(store.isEmpty());
}

void TestLinks::pendingLinkFromTheFutureIsDropped()
{
    Links::PendingLinkStore store(slotPath());
    QVERIFY(store.put(isaLink, 1764547200));
    QCOMPARE(store.take(1764547200 - 1), QString());
    QVERIFY(store.isEmpty());
}

void TestLinks::pendingLinkOnDiskIsOnlyTheOwners()
{
    Links::PendingLinkStore store(slotPath());
    QVERIFY(store.put(isaLink, 1764547200));
    QFile file(slotPath());
    QVERIFY(file.exists());
#ifndef Q_OS_WIN
    QCOMPARE(file.permissions() & (QFileDevice::ReadGroup | QFileDevice::WriteGroup
                                   | QFileDevice::ReadOther | QFileDevice::WriteOther),
             QFileDevice::Permissions());
#endif
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonObject slot = QJsonDocument::fromJson(file.readAll()).object();
    file.close();
    QCOMPARE(slot.value(QStringLiteral("link")).toString(), isaLink);
    QCOMPARE(static_cast<qint64>(slot.value(QStringLiteral("stored_at")).toDouble()),
             qint64(1764547200));
    // Nothing longer than a link may be, nor nothing at all.
    QVERIFY(!store.put(QString(Links::maxInputChars + 1, QLatin1Char('a')), 1764547200));
    QVERIFY(!store.put(QString(), 1764547200));
    QCOMPARE(store.take(1764547200), isaLink);
}

void TestLinks::aBrokenSlotIsDroppedQuietly()
{
    for (const QByteArray& bytes :
         {QByteArray("not json"), QByteArray("{\"link\": 5, \"stored_at\": 1}"),
          QByteArray("{\"link\": \"tox:A\"}"), QByteArray(20 * 1024, '{')}) {
        QFile file(slotPath());
        QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
        file.write(bytes);
        file.close();
        Links::PendingLinkStore store(slotPath());
        QVERIFY(!store.isEmpty());
        QCOMPARE(store.take(1764547200), QString());
        QVERIFY(store.isEmpty());
    }
}

void TestLinks::everyLinkOfOursIsAStartArgument()
{
    // Every vector parse_link takes or refuses as ours starts the app with it, or goes over IPC.
    int links = 0;
    for (const QJsonValue& value : doc.value(QStringLiteral("parse_cases")).toArray()) {
        const QJsonObject c = value.toObject();
        const QString input = c.value(QStringLiteral("input")).toString();
        const QJsonObject want = c.value(QStringLiteral("expect")).toObject();
        const QString code = want.value(QStringLiteral("code")).toString();
        if (want.value(QStringLiteral("ok")).toBool() || Links::isOursRefused(code)) {
            QVERIFY2(Links::startArgumentOf(input) == Links::StartArgument::Link, qPrintable(input));
            ++links;
        }
    }
    QVERIFY(links >= 50);
    for (const QString& text :
         {QStringLiteral("khandaq://u/1.AAAA.123456"), QStringLiteral("KHANDAQ://g/2.AAAA.123456"),
          QStringLiteral("tox:"), QStringLiteral("khandaq:group:C28C")}) {
        QVERIFY2(Links::startArgumentOf(text) == Links::StartArgument::Link, qPrintable(text));
    }
    QVERIFY(Links::startArgumentOf(QStringLiteral("/home/isa/Maryam.tox"))
            == Links::StartArgument::ProfileFile);
    QVERIFY(Links::startArgumentOf(QStringLiteral("C:\\Users\\Jane Doe\\Maryam.tox"))
            == Links::StartArgument::ProfileFile);
    // KHANDAQ (PRF-02): a backup too.
    QVERIFY(Links::startArgumentOf(QStringLiteral("C:\\Users\\Jane Doe\\khandaq-backup-2026-12-12.kbk"))
            == Links::StartArgument::ProfileFile);
}

void TestLinks::otherArgumentsNoLongerStopTheApp()
{
    for (const QString& text :
         {QStringLiteral("https://khandaq.org"), QStringLiteral("https://example.com/u#1.A.B"),
          QStringLiteral("--whatever"), QStringLiteral("photo.png"), QString()}) {
        QVERIFY2(Links::startArgumentOf(text) == Links::StartArgument::Other, qPrintable(text));
    }
}

void TestLinks::eventDataKeepsWhatTheLinkSays()
{
    // A link with a name, over the 128 bytes an event used to carry, goes whole.
    const QString named = Links::buildLink(QStringLiteral("u"), isaLink.mid(24, 76),
                                           QString(20, QChar(0x0418)));
    QVERIFY(named.size() > 128);
    QCOMPARE(Links::eventDataOf(named, 4096), named.toUtf8());
    // Too long: cut, and still too long, so the instance that runs says "damaged" as this would.
    const QString tooLong = QStringLiteral("khandaq://u/") + QString(5000, QLatin1Char('A'));
    const QByteArray cut = Links::eventDataOf(tooLong, 4096);
    QVERIFY(cut.size() < 4096);
    QCOMPARE(Links::parseLink(QString::fromUtf8(cut)).code, QStringLiteral("too_long"));
    QCOMPARE(Links::messageOf(Links::parseLink(tooLong).code), QStringLiteral("damaged"));
    // Characters a link has not: cut in the middle of one, still refused as damaged.
    const QString wide = QStringLiteral("khandaq://u/") + QString(3000, QChar(0x0418));
    const QByteArray wideCut = Links::eventDataOf(wide, 4096);
    QVERIFY(wideCut.size() < 4096);
    QCOMPARE(Links::messageOf(Links::parseLink(QString::fromUtf8(wideCut)).code),
             QStringLiteral("damaged"));
}

QTEST_GUILESS_MAIN(TestLinks)
#include "links_test.moc"
