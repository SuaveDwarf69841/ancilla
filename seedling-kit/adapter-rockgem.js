/* Seedling adapter for Rock & Gem Guide: shares your recent finds and your next trip with Leaf, so
   its tutor can quiz you on your own collection. Leaf never writes into this app. */
window.SeedlingAdapter = (function () {
  function get(k, d) { try { var v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function mineral(name) {
    try { if (typeof DATA === 'undefined') return null; var n = String(name).toLowerCase();
      for (var i = 0; i < DATA.length; i++) if (String(DATA[i].n).toLowerCase() === n) return DATA[i]; } catch (e) { }
    return null;
  }
  return {
    contract: function () {
      return { app: 'rockgem', version: '1.0', offline: false,
        offers: [
          { key: 'recent_finds', kind: 'find', what: 'your last 20 logged finds, with mineral properties' },
          { key: 'finds_total', kind: 'find', what: 'how many finds you have logged' },
          { key: 'next_trip', kind: 'trip', what: 'where and when your planned trip is' }
        ], actions: [] };
    },
    summary: function () {
      var F = get('rg-finds', []), out = { finds_total: F.length };
      out.recent_finds = F.slice(0, 20).map(function (f) {
        var m = mineral(f.w) || {};
        return { id: (f.d || '') + ':' + (f.w || ''), name: f.w || '', date: f.d || '', where: f.p || '',
          hardness: m.h || '', lustre: m.l || '', streak: m.st || '', colour: m.col ? String(m.col).slice(0, 60) : '' };
      });
      var T = get('rg-trip', {});
      if (T.where) out.next_trip = T.where + (T.leave ? ', leaving ' + T.leave : '') + (T.back ? ', back ' + T.back : '');
      return out;
    },
    actions: {}
  };
})();
