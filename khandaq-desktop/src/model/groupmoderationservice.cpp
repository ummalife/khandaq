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

#include "groupmoderationservice.h"

#include <utility>

namespace GM = Air::GroupModeration;

GroupModerationService::Action& GroupModerationService::Action::deleteText(const ToxPk&, quint32)
{
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::deleteFile(const ToxPk&,
                                                                           const QByteArray&)
{
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::purge(const ToxPk&)
{
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::ban(const ToxPk&)
{
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::unban(const ToxPk&)
{
    return *this;
}

bool GroupModerationService::Action::isEmpty() const
{
    return wanted.isEmpty();
}

GroupModerationService::GroupModerationService(ICoreGroupModeration& net_, Air::LocalStore& store_,
                                               StoreChanged storeChanged_, QObject* parent)
    : QObject(parent)
    , net(net_)
    , store(store_)
    , storeChanged(std::move(storeChanged_))
{
    monotonic.start();
}

GroupModerationService::~GroupModerationService() = default;

void GroupModerationService::setTiming(const Timing& timing_)
{
    timing = timing_;
}

void GroupModerationService::setClocks(Clock wallSeconds, Clock monotonicMs)
{
    wallClock = std::move(wallSeconds);
    monotonicClock = std::move(monotonicMs);
}

void GroupModerationService::setDraw(Draw draw_)
{
    drawn = std::move(draw_);
}

GroupModerationService::Result GroupModerationService::act(const QByteArray&, const Action&)
{
    return Result::Failed;
}

void GroupModerationService::removeTheBanned(const QByteArray&, const Action&) {}

bool GroupModerationService::banned(const QByteArray&, const ToxPk&) const
{
    return false;
}

QVector<GM::Entry> GroupModerationService::bans(const QByteArray&) const
{
    return QVector<GM::Entry>();
}

int GroupModerationService::heldCount(const QByteArray&) const
{
    return 0;
}

bool GroupModerationService::admitsLive(const QByteArray&, const ToxPk&, GM::What, quint8,
                                        const QByteArray&) const
{
    return true;
}

void GroupModerationService::onPacket(int, const ToxPk&, GM::Role, const QByteArray&) {}

void GroupModerationService::onPeerJoined(int, const ToxPk&) {}

void GroupModerationService::onMadeMember(int, const ToxPk&) {}

void GroupModerationService::onSelfJoined(int) {}

void GroupModerationService::onRemoved(int) {}

void GroupModerationService::onDeleted(const QByteArray&) {}
