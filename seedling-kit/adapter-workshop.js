/* Seedling adapter for Workshop: shares a business summary (jobs, approvals, slow stock, overdue
   invoices, GST for the next BAS when GST is switched on) and a minimal contact list (name, id, birthday, last sale) with Leaf. Leaf keeps the
   contacts apart from everything else and never writes into Workshop. */
window.SeedlingAdapter = (function () {
  function today() { var d = new Date(); return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2); }
  /* Workshop keeps its records out of other scripts' reach; the link kit adds window.LeafHook, a way to read them. */
  function records() {
    var s = window.LeafHook; if (!s || !Array.isArray(s.jobs)) return null;
    function real(k) { return (s[k] || []).filter(function (x) { return !x.demo; }); } // sample data stays out
    var out = { jobs: real('jobs'), stock: real('stock'), sales: real('sales'), customers: real('customers'), settings: s.settings || {} };
    out.sample = ['jobs', 'stock', 'sales', 'customers', 'ledger'].some(function (k) { return real(k).length !== (s[k] || []).length; });
    return out;
  }
  var started = Date.now();
  function empty(S) { return !S.jobs.length && !S.stock.length && !S.sales.length && !S.customers.length; }
  function num(v) { var n = parseFloat(v); return isFinite(n) ? n : 0; }
  function cents(n) { return Math.round(n * 100) / 100; }
  /* The BAS you lodge next: last quarter's until its due date has passed, then this quarter's. Workshop does the sums. */
  function bas(S, t, out) {
    if (S.sample || !S.settings.gstReg || typeof plData !== 'function' || typeof periodRange !== 'function') return;
    var y = +t.slice(0, 4), q = Math.floor((+t.slice(5, 7) - 1) / 3); // 0 is Jan to Mar
    var NAMES = ['Jan to Mar', 'Apr to Jun', 'Jul to Sep', 'Oct to Dec'], DUE = ['04-28', '07-28', '10-28', '02-28'];
    function due(q, y) { return (q === 3 ? y + 1 : y) + '-' + DUE[q]; }
    var pq = (q + 3) % 4, py = q === 0 ? y - 1 : y, last = t <= due(pq, py);
    var d = plData(periodRange(last ? 'bq1' : 'bq0')); if (last) { q = pq; y = py; }
    out.bas_quarter = NAMES[q] + ' ' + y; out.bas_due = due(q, y);
    /* Workshop 3.5 works out G1 itself. Older ones give the two parts of it. If neither is there, say nothing rather than $0. */
    if (d.g1 != null) out.bas_sales = cents(num(d.g1)); else if (d.salesGross != null) out.bas_sales = cents(num(d.salesGross) + num(d.oi));
    out.bas_gst_sales = cents(num(d.gstIn)); out.bas_gst_purchases = cents(num(d.gstOut));
    out.bas_gst_owed = cents(num(d.gstIn) - num(d.gstOut));
  }
  return {
    contract: function () {
      return { app: 'workshop', version: '1.1', offline: false,
        offers: [
          { key: 'jobs_open', kind: 'job', what: 'open jobs' },
          { key: 'jobs_overdue', kind: 'job', what: 'open jobs past their due date' },
          { key: 'jobs_awaiting_approval', kind: 'job', what: 'items out on approval that are due back' },
          { key: 'slow_stock', kind: 'stock', what: 'items for sale unsold for 90+ days' },
          { key: 'low_stock', kind: 'stock', what: 'items below their minimum' },
          { key: 'cash_warning', kind: 'money', what: 'overdue invoices, as one line' },
          { key: 'sales_7d', kind: 'sale', what: 'sales in the last 7 days' },
          { key: 'bas_quarter', kind: 'money', what: 'the quarter your next BAS covers' },
          { key: 'bas_due', kind: 'money', what: 'when that BAS is due' },
          { key: 'bas_sales', kind: 'money', what: 'sales in it, GST included' },
          { key: 'bas_gst_sales', kind: 'money', what: 'GST on those sales' },
          { key: 'bas_gst_purchases', kind: 'money', what: 'GST on your purchases' },
          { key: 'bas_gst_owed', kind: 'money', what: 'GST to pay so far (below zero is a refund)' },
          { key: 'people', kind: 'note', what: 'contacts: name, id, birthday and last sale only' }
        ], actions: [] };
    },
    summary: function () {
      var S = records(); if (!S) return {};
      if (!S.sample && empty(S) && Date.now() - started < 20000) return null; // records are still loading
      var t = today(), out = {};
      var cutoff = new Date(Date.now() - 90 * 864e5).toISOString().slice(0, 10);
      var week = new Date(Date.now() - 7 * 864e5).toISOString().slice(0, 10);
      var open = S.jobs.filter(function (j) { return j.kind !== 'appr' && ['Collected', 'Cancelled'].indexOf(j.status) < 0; });
      out.jobs_open = open.length;
      out.jobs_overdue = open.filter(function (j) { return j.due && j.due < t; }).length;
      out.jobs_awaiting_approval = S.jobs.filter(function (j) { return j.kind === 'appr' && j.status === 'Out' && j.due && j.due <= t; }).length;
      try { out.slow_stock = S.stock.filter(function (x) { return (x.cat === 'stone' || x.cat === 'jewel') && num(x.qty) > 0 && x.date && x.date < cutoff; }).length; } catch (e) { }
      try { out.low_stock = S.stock.filter(function (x) { return x.min !== '' && x.min != null && num(x.qty) < num(x.min); }).length; } catch (e) { }
      try { bas(S, t, out); } catch (e) { }
      var od = (S.sales || []).filter(function (s) { return !s.paid && s.due && s.due < t; });
      out.cash_warning = od.length ? od.length + ' invoice' + (od.length > 1 ? 's' : '') + ' overdue' : '';
      out.sales_7d = (S.sales || []).filter(function (s) { return s.date && s.date >= week; }).length;
      var last = {};
      (S.sales || []).forEach(function (s) { if (s.customer && s.date && (!last[s.customer] || s.date > last[s.customer])) last[s.customer] = s.date; });
      out.people = (S.customers || []).slice(0, 500).map(function (c) {
        return { id: String(c.id || ''), name: String(c.name || '').slice(0, 60), role: 'customer', bday: c.bday || '', last: last[c.id] || last[c.name] || '' };
      });
      return out;
    },
    actions: {}
  };
})();
