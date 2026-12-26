/* khandaq.org: how many members of Khandaq Community are online, on the line under the buttons of the home page.

   The founder of the group writes /live/online.json each minute: {"online":N,"at":T}, N the members it sees online
   and T the unix time it counted them (infra/community-founder, --online-file). The line shows N and is hidden,
   its place kept so that nothing on the page moves, while the file is not there, cannot be read, or is older than
   five minutes by the clock of the server that sent it. The file is asked for again each minute while the page is
   in view. The words are the page's own, in its language; this script only sets the number. */
(function () {
  'use strict';

  var line = document.querySelector('[data-live-online]');
  var count = line && line.querySelector('[data-live-count]');
  if (!count || !window.fetch) {
    return;
  }

  var PERIOD_MS = 60000;
  var OLDEST_S = 300;
  var number = null;
  try {
    number = new Intl.NumberFormat(document.documentElement.lang || 'en');
  } catch (e) {
    number = null;
  }
  var timer = 0;
  var asked = 0;
  var fresh = 0; // until when the number on show is fresh, by this device's clock

  function hide() {
    fresh = 0;
    line.classList.remove('is-on');
  }

  function show(online, ageS) {
    count.textContent = number ? number.format(online) : String(online);
    fresh = Date.now() + (OLDEST_S - Math.max(ageS, 0)) * 1000;
    line.classList.add('is-on');
  }

  // Seconds since 1970 by the server that sent the response, or by this device when it sent no date.
  function serverNow(response) {
    var date = Date.parse(response.headers.get('Date') || '');
    return (isNaN(date) ? Date.now() : date) / 1000;
  }

  function ask() {
    asked = Date.now();
    fetch('/live/online.json', { cache: 'no-store', credentials: 'omit' }).then(function (response) {
      if (!response.ok) {
        throw new Error('HTTP ' + response.status);
      }
      var now = serverNow(response);
      return response.json().then(function (data) {
        var online = data ? data.online : null;
        var at = data ? data.at : null;
        var ageS = now - at;
        var whole = typeof online === 'number' && online >= 0 && Math.floor(online) === online;
        if (whole && typeof at === 'number' && ageS <= OLDEST_S && ageS >= -60) {
          show(online, ageS);
        } else {
          hide();
        }
      });
    }).catch(hide);
  }

  // Next ask a minute after the last one, at once when the page comes back into view after longer; none while it
  // is out of view. A number that went stale meanwhile goes before the answer comes.
  function plan() {
    window.clearTimeout(timer);
    timer = 0;
    if (document.hidden) {
      return;
    }
    if (fresh && Date.now() > fresh) {
      hide();
    }
    timer = window.setTimeout(function () {
      ask();
      plan();
    }, Math.max(0, asked + PERIOD_MS - Date.now()));
  }

  document.addEventListener('visibilitychange', plan);
  if (!document.hidden) {
    ask();
  }
  plan();
})();
