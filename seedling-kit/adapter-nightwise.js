/* Seedling adapter for Nightwise: shares last night's sleep, tonight's bedtime and sleep debt with Leaf. */
window.SeedlingAdapter = {
  contract: function () {
    return { app: 'nightwise', version: '1.1', offline: false,
      offers: [
        { key: 'last_sleep_h', kind: 'sleep', what: "last night's sleep in hours" },
        { key: 'last_sleep_day', kind: 'sleep', what: 'the day you woke from it' },
        { key: 'tonight_bedtime', kind: 'bedtime', what: "tonight's target bedtime (24h)" },
        { key: 'sleep_debt', kind: 'sleep', what: 'sleep debt over the last 14 days' },
        { key: 'last_mood', kind: 'energy', what: 'how you rated your last morning (1-5)' },
        { key: 'nights_logged', kind: 'sleep', what: 'how many nights are logged' }
      ], actions: [] };
  },
  summary: function () {
    var out = {}, S = null, H = window.LeafHook || {}; // LeafHook: tonight's plan, and whether the nights are made up
    try { S = JSON.parse(localStorage.getItem('nightwise.v1') || 'null'); } catch (e) { }
    if (H.sample || (S && S.sample)) return { nights_logged: 0 }; // made-up nights to look around with
    var nights = (S && S.nights || []).filter(function (n) { return n && n.bed && n.wake; })
      .sort(function (a, b) { return b.wake - a.wake; });
    out.nights_logged = nights.length;
    var n = nights[0];
    if (n && Date.now() - n.wake < 36 * 3600e3) {
      out.last_sleep_h = Math.round(((n.wake - n.bed) / 3600e3 - (n.lat || 0) / 60) * 10) / 10;
      var w = new Date(n.wake); out.last_sleep_day = w.getFullYear() + '-' + ('0' + (w.getMonth() + 1)).slice(-2) + '-' + ('0' + w.getDate()).slice(-2);
      if (n.mood) out.last_mood = n.mood;
    }
    var bed = document.getElementById('bedBig'), m = bed && bed.textContent.trim().match(/^(\d{1,2}):(\d{2})\s*(am|pm)$/i);
    if (m) {
      var h = (+m[1]) % 12 + (m[3].toLowerCase() === 'pm' ? 12 : 0);
      out.tonight_bedtime = (h < 10 ? '0' : '') + h + ':' + m[2];
    }
    var M = H.M;
    if (M && M.debtN && typeof M.debt === 'number') {
      var t = Math.round(Math.abs(M.debt) * 60), h2 = Math.floor(t / 60), mi = t % 60;
      out.sleep_debt = t < 15 ? 'none' : ((h2 ? h2 + ' h' : '') + (mi ? (h2 ? ' ' : '') + mi + ' min' : ''));
    }
    return out;
  },
  actions: {}
};
