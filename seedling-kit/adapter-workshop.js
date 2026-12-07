/* Seedling adapter for Workshop: shares a business summary (jobs, approvals, slow stock, overdue
   invoices) and a minimal contact list (name, id, birthday, last sale) with Leaf. Leaf keeps the
   contacts apart from everything else and never writes into Workshop. */
window.SeedlingAdapter = (function () {
  function today() { var d = new Date(); return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2); }
  function ok() { return typeof S !== 'undefined' && S && Array.isArray(S.jobs); }
  return {
    contract: function () {
      return { app: 'workshop', version: '1.0', offline: false,
        offers: [
          { key: 'jobs_open', kind: 'job', what: 'open jobs' },
          { key: 'jobs_overdue', kind: 'job', what: 'open jobs past their due date' },
          { key: 'jobs_awaiting_approval', kind: 'job', what: 'items out on approval that are due back' },
          { key: 'slow_stock', kind: 'stock', what: 'items for sale unsold for 90+ days' },
          { key: 'low_stock', kind: 'stock', what: 'items below their minimum' },
          { key: 'cash_warning', kind: 'money', what: 'overdue invoices, as one line' },
          { key: 'sales_7d', kind: 'sale', what: 'sales in the last 7 days' },
          { key: 'people', kind: 'note', what: 'contacts: name, id, birthday and last sale only' }
        ], actions: [] };
    },
    summary: function () {
      if (!ok()) return {};
      var t = today(), out = {};
      var cutoff = new Date(Date.now() - 90 * 864e5).toISOString().slice(0, 10);
      var week = new Date(Date.now() - 7 * 864e5).toISOString().slice(0, 10);
      var open = S.jobs.filter(function (j) { return j.kind !== 'appr' && ['Collected', 'Cancelled'].indexOf(j.status) < 0; });
      out.jobs_open = open.length;
      out.jobs_overdue = open.filter(function (j) { return j.due && j.due < t; }).length;
      out.jobs_awaiting_approval = S.jobs.filter(function (j) { return j.kind === 'appr' && j.status === 'Out' && j.due && j.due <= t; }).length;
      try { out.slow_stock = S.stock.filter(function (x) { return (typeof sellable !== 'function' || sellable(x)) && x.date && x.date < cutoff; }).length; } catch (e) { }
      try { if (typeof isLow === 'function') out.low_stock = S.stock.filter(isLow).length; } catch (e) { }
      var od = (S.sales || []).filter(function (s) { return !s.paid && s.due && s.due < t; });
      out.cash_warning = od.length ? od.length + ' invoice' + (od.length > 1 ? 's' : '') + ' overdue' : '';
      out.sales_7d = (S.sales || []).filter(function (s) { return s.date && s.date >= week; }).length;
      var last = {};
      (S.sales || []).forEach(function (s) { if (s.customer && s.date && (!last[s.customer] || s.date > last[s.customer])) last[s.customer] = s.date; });
      out.people = (S.customers || []).slice(0, 500).map(function (c) {
        return { id: String(c.id || ''), name: String(c.name || '').slice(0, 60), role: 'customer', bday: c.bday || '', last: last[c.name] || '' };
      });
      return out;
    },
    actions: {}
  };
})();
