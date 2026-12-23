/* Seedling: lets Leaf (your private on-phone guide) read a summary of this app and show its
   mascot here. Everything stays on this phone. The app defines window.SeedlingAdapter with
   contract(), summary() and actions{}; this file does the rest. Safe to leave in when Leaf
   isn't installed: it does nothing then. */
(function () {
  var N = window.SeedlingNative;
  if (!N) return;
  /* Asked again each time, because Leaf may be installed while this app is open. */
  function leaf() { try { return N.leafInstalled(); } catch (e) { return false; } }
  function A() { return window.SeedlingAdapter; }

  function done() { try { return JSON.parse(N.done() || '[]'); } catch (e) { return []; } }

  /* summary() returns null while the app is still loading its records: then nothing is published yet. */
  function publish() {
    var a = A(); if (!a || !leaf()) return;
    try {
      var s = a.summary(); if (!s) return;
      s._at = Date.now(); // so Leaf knows how old these figures are
      var d = done(); if (d.length) s._done = d;
      N.publish(JSON.stringify(a.contract()), JSON.stringify(s));
    } catch (e) { }
  }

  /* The day you approved an action, which may be before the day the app was opened. */
  function dayOf(ms) { var d = new Date(ms || Date.now()); return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2); }

  function runActions() {
    var a = A(); if (!a || !a.actions) return;
    try { if (!a.summary()) return; } catch (e) { return; } // still loading: leave them for the next look
    var list = []; try { list = JSON.parse(N.takeActions() || '[]'); } catch (e) { }
    list.forEach(function (x) {
      var f = a.actions[x.action], msg;
      try { msg = f ? f(x.details || {}, dayOf(x.id)) : 'not available'; } catch (e) { msg = 'failed'; }
      try { N.setDone(JSON.stringify(done().concat([{ id: x.id, said: String(msg || 'done') }]).slice(-10))); } catch (e) { }
      if (msg) bubble({ text: 'Leaf: ' + msg, mood: 'bright' });
    });
    if (list.length) publish();
  }

  /* ---- the mascot: a small leaf with a speech bubble, bottom corner, tap to dismiss ---- */
  var css = '#seedlingLeaf{position:fixed;right:12px;bottom:calc(86px + env(safe-area-inset-bottom,0px));z-index:2147483000;display:flex;' +
    'align-items:flex-end;gap:8px;max-width:min(88vw,360px);font:14px/1.35 system-ui,sans-serif;opacity:0;transform:translateY(8px);' +
    'transition:opacity .35s,transform .35s;pointer-events:none}#seedlingLeaf.on{opacity:1;transform:none;pointer-events:auto}' +
    '#seedlingLeaf .b{background:#1b2a1f;color:#e8f0e8;padding:10px 12px;border-radius:14px 14px 4px 14px;box-shadow:0 4px 18px #0006}' +
    '#seedlingLeaf .b small{display:block;opacity:.6;font-size:11px;margin-top:4px}#seedlingLeaf svg{flex:0 0 40px;height:40px;' +
    'filter:drop-shadow(0 2px 4px #0005);animation:sl-sway 4s ease-in-out infinite}#seedlingLeaf.sleepy svg{animation-duration:7s;opacity:.85}' +
    '#seedlingLeaf.bright svg{animation-duration:2.4s}@keyframes sl-sway{0%,100%{transform:rotate(-4deg)}50%{transform:rotate(5deg)}}' +
    '@media (prefers-reduced-motion:reduce){#seedlingLeaf svg{animation:none}}';
  var svg = '<svg viewBox="0 0 40 40" aria-hidden="true"><path d="M20 37c0-9 1-15 6-22" stroke="#5b7f4e" stroke-width="2" fill="none" stroke-linecap="round"/>' +
    '<path d="M21 26C9 26 5 15 8 5c9 0 19 5 13 21z" fill="#7fae6a"/><path d="M21 26C13 20 11 13 9 7" stroke="#4f7a43" stroke-width="1.2" fill="none"/>' +
    '<circle cx="13" cy="13" r="1.2" fill="#1b2a1f"/><circle cx="17" cy="12" r="1.2" fill="#1b2a1f"/></svg>';
  var el = null, timer = null, queue = [];

  function bubble(n) {
    try { if (!N.mascotOn()) return; } catch (e) { }
    queue.push(n);
    if (!timer) next();
  }

  function next() {
    var n = queue.shift();
    if (!n) { timer = null; return; }
    if (!el) {
      var st = document.createElement('style'); st.textContent = css; document.head.appendChild(st);
      el = document.createElement('div'); el.id = 'seedlingLeaf'; el.setAttribute('role', 'status');
      el.onclick = function () { el.classList.remove('on'); clearTimeout(timer); timer = setTimeout(next, 400); };
      document.body.appendChild(el);
    }
    var t = document.createElement('div'); t.className = 'b'; t.textContent = n.text;
    var s = document.createElement('small'); s.textContent = 'Leaf · tap to dismiss'; t.appendChild(s);
    el.innerHTML = ''; el.appendChild(t); el.insertAdjacentHTML('beforeend', svg);
    el.className = 'on ' + (n.mood || 'calm');
    timer = setTimeout(function () { el.classList.remove('on'); timer = setTimeout(next, 500); }, 12000);
  }

  function poll() {
    var list = []; try { list = JSON.parse(N.takeNotices() || '[]'); } catch (e) { }
    list.forEach(bubble);
  }

  /* While the app is still loading, look again soon; after that, once a minute. */
  var tries = 0;
  function ready() { try { return !!A().summary(); } catch (e) { return true; } }
  function tick() { if (!leaf()) return; publish(); runActions(); poll(); if (!ready() && tries++ < 15) setTimeout(tick, 2000); }
  function start() { setTimeout(tick, 2500); setInterval(tick, 60000); }
  document.addEventListener('visibilitychange', function () { if (!document.hidden) setTimeout(tick, 800); });
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
  window.Seedling = { publish: publish, bubble: bubble };
})();
