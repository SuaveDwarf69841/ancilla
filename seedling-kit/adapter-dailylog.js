/* Seedling adapter for Daily Log: shares today's totals, water, workouts, habits and your six stats with Leaf.
   Actions (each one asked for in Leaf first): log water, add a note, log a bodyweight exercise. */
window.SeedlingAdapter = (function () {
  function data() { try { return JSON.parse(localStorage.getItem('dailyLog.v1') || 'null') || {}; } catch (e) { return {}; } }
  function todayIso() { var d = new Date(); return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2); }
  var NAMES = { str: 'strength', vit: 'vitality', agi: 'agility', end: 'endurance', int: 'intellect', wis: 'wisdom' };
  return {
    contract: function () {
      return { app: 'dailylog', version: '1.1', offline: false,
        offers: [
          { key: 'today', kind: 'food', what: "today's calories, protein, water and steps in one line" },
          { key: 'water_glasses', kind: 'water', what: 'water today in 250 ml glasses' },
          { key: 'workouts_today', kind: 'workout', what: 'workouts logged today' },
          { key: 'weight_kg', kind: 'weight', what: 'latest weight' },
          { key: 'habits_pct', kind: 'habit', what: "share of today's habits done" },
          { key: 'stats', kind: 'stat', what: 'your six character stats' }
        ],
        actions: [
          { name: 'log_water', what: 'add water (ml or glasses)' },
          { name: 'add_note', what: 'add a note' },
          { name: 'log_workout', what: 'log a bodyweight exercise (exercise, reps like 12,11,10)' }
        ] };
    },
    summary: function () {
      var S = data(), t = todayIso(), D = (S.days || {})[t] || {}, out = {};
      var k = 0, p = 0; (D.food || []).forEach(function (e) { k += +e.k || 0; p += +e.p || 0; });
      var water = +D.water || 0, steps = +D.steps || 0;
      out.today = Math.round(k) + ' kcal, ' + Math.round(p) + ' g protein, water ' + (water / 1000).toFixed(1) + ' L, ' + steps + ' steps';
      out.water_glasses = Math.round(water / 250 * 10) / 10;
      out.workouts_today = ((S.work || {})[t] || []).length;
      var ws = Object.keys(S.days || {}).sort().reverse();
      for (var i = 0; i < ws.length; i++) { var w = S.days[ws[i]].weight; if (w != null) { out.weight_kg = (S.goals && S.goals.unit === 'lb') ? Math.round(w * 0.4536 * 10) / 10 : w; break; } }
      try { if (typeof habPct === 'function') out.habits_pct = habPct(t); } catch (e) { }
      try {
        if (typeof hero === 'function' && S.rpg) {
          var H = hero(), st = {};
          Object.keys(NAMES).forEach(function (key) { var b = (S.rpg.base || {})[key], g = (H.g || {})[key]; if (b != null) st[NAMES[key]] = (+b) + (+g || 0); });
          out.stats = st;
        }
      } catch (e) { }
      return out;
    },
    actions: {
      log_water: function (d, day0) {
        var ml = +d.ml || (+d.glasses ? +d.glasses * 250 : 0) || (parseFloat(d.text) || 0) * (/(ml)/i.test(d.text || '') ? 1 : 250);
        if (!(ml > 0 && ml <= 5000)) return 'how much water?';
        if (typeof ens !== 'function' || typeof save !== 'function') return 'not available in this version';
        var day = ens(day0 || todayIso()); day.water = (+day.water || 0) + ml; save(); try { render(); } catch (e) { }
        return 'logged ' + ml + ' ml of water';
      },
      add_note: function (d) {
        var text = String(d.text || '').trim(); if (!text) return 'empty note';
        if (typeof S === 'undefined' || !S.notes || typeof save !== 'function') return 'not available in this version';
        S.notes.push({ id: (typeof uid === 'function' ? uid() : 'n' + Date.now().toString(36)), title: text.split('\n')[0].slice(0, 60), body: text, ts: Date.now() });
        save(); try { render(); } catch (e) { }
        return 'note added';
      },
      log_workout: function (d, day0) {
        var name = String(d.exercise || d.kind || d.text || '').trim().slice(0, 60); if (!name) return 'which exercise?';
        if (typeof S === 'undefined' || !S.work || typeof save !== 'function' || typeof uid !== 'function') return 'not available in this version';
        var reps = (String(d.reps || '').match(/\d+/g) || []).map(Number).filter(function (r) { return r > 0 && r <= 300; }).slice(0, 12);
        if (!reps.length) return 'how many reps?';
        /* use Daily Log's own name for it when there is one, so it counts toward the right stat */
        var key = function (s) { return s.toLowerCase().replace(/[^a-z]/g, '').replace(/s$/, ''); }, known = null;
        try { Object.keys(LIB).forEach(function (c) { LIB[c].forEach(function (n) { if (key(n) === key(name)) known = n; }); }); } catch (e) { }
        name = known || name.charAt(0).toUpperCase() + name.slice(1);
        var on = day0 || todayIso(), W = S.work[on] || (S.work[on] = []), e = W.filter(function (x) { return x.n === name; })[0];
        if (!e) { e = { id: uid(), n: name, s: [] }; W.push(e); }
        reps.forEach(function (r) { e.s.push({ w: 0, r: r }); });
        save(); try { render(); } catch (x) { }
        return 'logged ' + name + ', ' + reps.join(', ');
      }
    }
  };
})();
