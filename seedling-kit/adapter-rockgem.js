/* Seedling adapter for Rock & Gem Guide: shares your recent finds and your next trip with Leaf, so
   its tutor can quiz you on your own collection. Action (asked for in Leaf first): add a find. */
window.SeedlingAdapter = (function () {
  function get(k, d) { try { var v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  /* The guide's own specimen list, read from the app itself. */
  var list = null, asked = false;
  function load() { if (asked) return; asked = true;
    fetch('data.json').then(function (r) { return r.json(); }).then(function (d) { list = d; if (window.Seedling) window.Seedling.publish(); }, function () { list = []; }); }
  function mineral(name) {
    var n = String(name).trim().toLowerCase(), alt = null;
    for (var i = 0; list && i < list.length; i++) {
      if (String(list[i].n).toLowerCase() === n) return list[i];
      if (!alt && String(list[i].aka || '').toLowerCase().split(/[,;]/).some(function (a) { return a.trim() === n; })) alt = list[i];
    }
    return alt;
  }
  load();
  return {
    contract: function () {
      return { app: 'rockgem', version: '1.1', offline: false,
        offers: [
          { key: 'recent_finds', kind: 'find', what: 'your last 20 logged finds, with mineral properties' },
          { key: 'finds_total', kind: 'find', what: 'how many finds you have logged' },
          { key: 'next_trip', kind: 'trip', what: 'where and when your planned trip is' }
        ], actions: [
          { name: 'add_find', what: 'add a find (name, date, where, note)' }
        ] };
    },
    summary: function () {
      if (!list) return null;
      var F = get('rg-finds', []), out = { finds_total: F.length }, seen = {};
      out.recent_finds = F.slice(0, 20).map(function (f) {
        var m = mineral(f.w) || {}, id = (f.d || '') + ':' + (f.w || '');
        seen[id] = (seen[id] || 0) + 1; if (seen[id] > 1) id += ':' + seen[id]; // two of the same on one day
        return { id: id, name: f.w || '', date: f.d || '', where: f.p || '',
          hardness: m.h || '', lustre: m.l || '', streak: m.st || '', colour: m.col ? String(m.col).slice(0, 60) : '' };
      });
      var T = get('rg-trip', {});
      if (T.where) out.next_trip = T.where + (T.leave ? ', leaving ' + T.leave : '') + (T.back ? ', back ' + T.back : '');
      return out;
    },
    actions: {
      add_find: function (d, day) {
        var what = String(d.name || d.text || '').trim().slice(0, 80); if (!what) return 'what did you find?';
        var on = /^\d{4}-\d\d-\d\d$/.test(d.date || '') ? d.date : day, F = get('rg-finds', []), m = mineral(what);
        var f = { d: on, w: m ? m.n : what, p: String(d.where || '').trim().slice(0, 80), c: '', n: String(d.note || '').trim().slice(0, 200), s: '' };
        if (F.some(function (x) { return x.d === f.d && x.w === f.w && (x.p || '') === f.p; })) return f.w + ' is already in your finds for that day';
        F.unshift(f); localStorage.setItem('rg-finds', JSON.stringify(F));
        return 'added ' + f.w + ' to your finds';
      }
    }
  };
})();
