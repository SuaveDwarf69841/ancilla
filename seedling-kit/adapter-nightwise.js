/* Seedling adapter for Nightwise: shares last night's sleep, tonight's bedtime and sleep debt with Leaf. */
window.SeedlingAdapter = {
  contract: function () {
    return { app: 'nightwise', version: '1.0', offline: true,
      offers: [
        { key: 'last_sleep_h', kind: 'sleep', what: "last night's sleep in hours" },
        { key: 'tonight_bedtime', kind: 'bedtime', what: "tonight's target bedtime (24h)" },
        { key: 'sleep_debt', kind: 'sleep', what: 'current sleep debt' },
        { key: 'last_mood', kind: 'energy', what: 'how you rated your last morning (1-5)' },
        { key: 'nights_logged', kind: 'sleep', what: 'how many nights are logged' }
      ], actions: [] };
  },
  summary: function () {
    var out = {}, S = null;
    try { S = JSON.parse(localStorage.getItem('nightwise.v1') || 'null'); } catch (e) { }
    var nights = (S && S.nights || []).filter(function (n) { return n && n.bed && n.wake; })
      .sort(function (a, b) { return b.wake - a.wake; });
    out.nights_logged = nights.length;
    var n = nights[0];
    if (n && Date.now() - n.wake < 36 * 3600e3) {
      out.last_sleep_h = Math.round(((n.wake - n.bed) / 3600e3 - (n.lat || 0) / 60) * 10) / 10;
      if (n.mood) out.last_mood = n.mood;
    }
    var bed = document.getElementById('bedBig'), m = bed && bed.textContent.trim().match(/^(\d{1,2}):(\d{2})\s*(am|pm)$/i);
    if (m) {
      var h = (+m[1]) % 12 + (m[3].toLowerCase() === 'pm' ? 12 : 0);
      out.tonight_bedtime = (h < 10 ? '0' : '') + h + ':' + m[2];
    }
    var wl = document.getElementById('wakeLine'), d = wl && wl.textContent.match(/debt\s+([0-9h m]+min|[0-9]+h [0-9]+m)/);
    if (d) out.sleep_debt = d[1].trim();
    return out;
  },
  actions: {}
};
