/**
 * HMT Estate — Phase 4 Live Authenticated Admin Command Center Client
 * Security properties:
 * - Access & refresh tokens are kept strictly in JavaScript closure memory (NEVER in localStorage/sessionStorage).
 * - All DOM rendering uses safe createElement + textContent bindings (zero innerHTML with untrusted values).
 * - Every action calls real /api/v1/admin/* or /api/v1/payments/:id/refund endpoints and refreshes live database state.
 */
(function () {
  'use strict';

  // In-memory session state only (never written to web storage)
  const session = {
    apiBaseUrl: window.location.origin,
    accessToken: null,
    refreshToken: null,
    adminUser: null
  };

  const els = {
    loginView: document.getElementById('login-view'),
    dashboardView: document.getElementById('dashboard-view'),
    loginForm: document.getElementById('admin-login-form'),
    apiBaseInput: document.getElementById('admin-api-base'),
    emailInput: document.getElementById('admin-email'),
    passwordInput: document.getElementById('admin-password'),
    loginError: document.getElementById('login-error'),
    identityBadge: document.getElementById('admin-identity-badge'),
    actionBanner: document.getElementById('action-banner'),
    refreshBtn: document.getElementById('refresh-all-btn'),
    logoutBtn: document.getElementById('logout-btn'),
    kpiUsers: document.getElementById('kpi-users'),
    kpiActiveProps: document.getElementById('kpi-active-props'),
    kpiPendingProps: document.getElementById('kpi-pending-props'),
    kpiRevenue: document.getElementById('kpi-revenue'),
    kpiGstRefunds: document.getElementById('kpi-gst-refunds'),
    filterPropStatus: document.getElementById('filter-prop-status'),
    filterUserStatus: document.getElementById('filter-user-status'),
    propertiesTbody: document.getElementById('properties-tbody'),
    usersTbody: document.getElementById('users-tbody'),
    paymentsTbody: document.getElementById('payments-tbody'),
    auditTbody: document.getElementById('audit-tbody')
  };

  if (els.apiBaseInput) {
    els.apiBaseInput.value = window.location.origin;
  }

  function formatInr(amount) {
    return '₹' + Number(amount || 0).toLocaleString('en-IN');
  }

  function showBanner(message, isError) {
    els.actionBanner.textContent = message;
    els.actionBanner.className = isError ? 'alert-error' : 'alert-info';
  }

  function clearChildren(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function createCell(text) {
    const td = document.createElement('td');
    td.textContent = text !== undefined && text !== null ? String(text) : '—';
    return td;
  }

  function createEmptyRow(colSpan, text) {
    const tr = document.createElement('tr');
    const td = document.createElement('td');
    td.colSpan = colSpan;
    td.textContent = text;
    tr.appendChild(td);
    return tr;
  }

  async function apiRequest(path, options = {}) {
    const base = session.apiBaseUrl.replace(/\/+$/, '');
    const headers = {
      'Content-Type': 'application/json',
      ...(options.headers || {})
    };
    if (session.accessToken) {
      headers.Authorization = 'Bearer ' + session.accessToken;
    }

    const res = await fetch(base + path, {
      method: options.method || 'GET',
      headers,
      body: options.body ? JSON.stringify(options.body) : undefined
    });

    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      const err = new Error(data.message || 'Request failed with status ' + res.status);
      err.status = res.status;
      throw err;
    }
    return data;
  }

  async function loadOverview() {
    const res = await apiRequest('/api/v1/admin/overview');
    const d = res.data;
    els.kpiUsers.textContent = `${d.users.total} (${d.users.active} active / ${d.users.suspended} susp.)`;
    els.kpiActiveProps.textContent = `${d.properties.active} (${d.properties.featured} featured)`;
    els.kpiPendingProps.textContent = `${d.properties.pendingModeration} pending / ${d.properties.rejected} rejected`;
    els.kpiRevenue.textContent = formatInr(d.revenue.totalGrossRevenueInr);
    els.kpiGstRefunds.textContent = `${formatInr(d.revenue.totalGstCollectedInr)} GST / ${formatInr(d.revenue.totalRefundedInr)} ref.`;
  }

  async function loadProperties() {
    const status = els.filterPropStatus.value || 'ALL';
    const res = await apiRequest('/api/v1/admin/properties?moderationStatus=' + encodeURIComponent(status));
    clearChildren(els.propertiesTbody);

    if (!res.data || res.data.length === 0) {
      els.propertiesTbody.appendChild(createEmptyRow(7, 'No properties found in PostgreSQL for this filter.'));
      return;
    }

    res.data.forEach((prop) => {
      const tr = document.createElement('tr');
      tr.appendChild(createCell(`${prop.title} • ${prop.locality}, ${prop.city}`));
      tr.appendChild(createCell(`${prop.propertyCategory} (${prop.listingType})`));
      tr.appendChild(createCell(formatInr(prop.priceInr)));
      tr.appendChild(createCell(`${prop.ownerName} (${prop.ownerEmail || '—'})`));
      tr.appendChild(createCell(`${(prop.images || []).length} photos`));

      const statusTd = document.createElement('td');
      const badge = document.createElement('span');
      badge.className = 'status-badge';
      badge.textContent = prop.moderationStatus + (prop.isFeatured ? ' ★' : '');
      statusTd.appendChild(badge);
      tr.appendChild(statusTd);

      const actionsTd = document.createElement('td');
      const approveBtn = document.createElement('button');
      approveBtn.className = 'btn btn-primary';
      approveBtn.textContent = 'Approve';
      approveBtn.addEventListener('click', () => moderateProperty(prop.id, { moderationStatus: 'ACTIVE' }));

      const rejectBtn = document.createElement('button');
      rejectBtn.className = 'btn btn-danger';
      rejectBtn.textContent = 'Reject';
      rejectBtn.addEventListener('click', () => {
        const reason = window.prompt('Enter rejection reason (min 5 chars):', 'RERA or photo verification incomplete');
        if (reason && reason.trim().length >= 5) {
          moderateProperty(prop.id, { moderationStatus: 'REJECTED', rejectionReason: reason.trim() });
        }
      });

      const featureBtn = document.createElement('button');
      featureBtn.className = 'btn btn-outline';
      featureBtn.textContent = prop.isFeatured ? 'Unfeature' : 'Feature ★';
      featureBtn.addEventListener('click', () => moderateProperty(prop.id, { isFeatured: !prop.isFeatured }));

      actionsTd.appendChild(approveBtn);
      actionsTd.appendChild(rejectBtn);
      actionsTd.appendChild(featureBtn);
      tr.appendChild(actionsTd);

      els.propertiesTbody.appendChild(tr);
    });
  }

  async function moderateProperty(propertyId, body) {
    try {
      await apiRequest(`/api/v1/admin/properties/${encodeURIComponent(propertyId)}/moderate`, {
        method: 'PATCH',
        body
      });
      showBanner('Property moderation updated in PostgreSQL.', false);
      await Promise.all([loadOverview(), loadProperties(), loadAuditLogs()]);
    } catch (err) {
      showBanner(err.message, true);
    }
  }

  async function loadUsers() {
    const status = els.filterUserStatus.value || 'ALL';
    const res = await apiRequest('/api/v1/admin/users?status=' + encodeURIComponent(status));
    clearChildren(els.usersTbody);

    if (!res.data || res.data.length === 0) {
      els.usersTbody.appendChild(createEmptyRow(6, 'No user accounts found for this filter.'));
      return;
    }

    res.data.forEach((u) => {
      const tr = document.createElement('tr');
      tr.appendChild(createCell(u.fullName));
      tr.appendChild(createCell(u.email));
      tr.appendChild(createCell(u.phoneMasked));
      tr.appendChild(createCell((u.roles || []).join(', ')));
      tr.appendChild(createCell(u.accountStatus));

      const actionTd = document.createElement('td');
      if (!(u.roles || []).includes('ADMIN')) {
        const toggleBtn = document.createElement('button');
        const willSuspend = u.accountStatus === 'ACTIVE';
        toggleBtn.className = willSuspend ? 'btn btn-danger' : 'btn btn-success';
        toggleBtn.textContent = willSuspend ? 'Suspend User' : 'Reactivate User';
        toggleBtn.addEventListener('click', async () => {
          const reason = window.prompt(
            `Enter reason to ${willSuspend ? 'SUSPEND' : 'REACTIVATE'} ${u.email}:`,
            willSuspend ? 'Policy violation under review' : 'Account review cleared'
          );
          if (!reason || reason.trim().length < 5) return;
          try {
            await apiRequest(`/api/v1/admin/users/${encodeURIComponent(u.id)}/status`, {
              method: 'PATCH',
              body: {
                accountStatus: willSuspend ? 'SUSPENDED' : 'ACTIVE',
                reason: reason.trim()
              }
            });
            showBanner(`User ${u.email} status updated.`, false);
            await Promise.all([loadOverview(), loadUsers(), loadProperties(), loadAuditLogs()]);
          } catch (err) {
            showBanner(err.message, true);
          }
        });
        actionTd.appendChild(toggleBtn);
      } else {
        actionTd.textContent = 'Protected Admin';
      }
      tr.appendChild(actionTd);
      els.usersTbody.appendChild(tr);
    });
  }

  async function loadPayments() {
    const res = await apiRequest('/api/v1/admin/payments');
    clearChildren(els.paymentsTbody);

    if (!res.data || res.data.length === 0) {
      els.paymentsTbody.appendChild(createEmptyRow(7, 'No payment transactions recorded yet.'));
      return;
    }

    res.data.forEach((p) => {
      const tr = document.createElement('tr');
      tr.appendChild(createCell(`${p.razorpayOrderId} / ${p.razorpayPaymentId || '—'}`));
      tr.appendChild(createCell(`${p.userEmail} • ${p.propertyTitle}`));
      tr.appendChild(createCell(p.planType));
      tr.appendChild(createCell(`${formatInr(p.totalAmountInr)} (${formatInr(p.amountInr)} + ${formatInr(p.gstInr)} GST)`));
      tr.appendChild(createCell(p.invoiceNumber || '—'));
      tr.appendChild(createCell(p.status));

      const actionTd = document.createElement('td');
      if (p.status === 'CAPTURED') {
        const refundBtn = document.createElement('button');
        refundBtn.className = 'btn btn-danger';
        refundBtn.textContent = 'Issue Refund';
        refundBtn.addEventListener('click', async () => {
          const reason = window.prompt('Enter refund reason (min 5 chars):', 'Customer requested refund');
          if (!reason || reason.trim().length < 5) return;
          try {
            await apiRequest(`/api/v1/payments/${encodeURIComponent(p.id)}/refund`, {
              method: 'POST',
              body: { reason: reason.trim() }
            });
            showBanner(`Refund processed for order ${p.razorpayOrderId}.`, false);
            await Promise.all([loadOverview(), loadPayments(), loadAuditLogs()]);
          } catch (err) {
            showBanner(err.message, true);
          }
        });
        actionTd.appendChild(refundBtn);
      } else {
        actionTd.textContent = p.refundId ? `Refunded (${p.refundId})` : '—';
      }
      tr.appendChild(actionTd);
      els.paymentsTbody.appendChild(tr);
    });
  }

  async function loadAuditLogs() {
    const res = await apiRequest('/api/v1/admin/audit-logs?limit=50');
    clearChildren(els.auditTbody);

    if (!res.data || res.data.length === 0) {
      els.auditTbody.appendChild(createEmptyRow(6, 'No audit log entries found.'));
      return;
    }

    res.data.forEach((log) => {
      const tr = document.createElement('tr');
      tr.appendChild(createCell(new Date(log.createdAt).toLocaleString()));
      tr.appendChild(createCell(log.action));
      tr.appendChild(createCell(`${log.entityType}:${log.entityId}`));
      tr.appendChild(createCell(log.actorId || 'anonymous'));
      tr.appendChild(createCell(log.ipAddress));
      tr.appendChild(createCell(log.metadata || '—'));
      els.auditTbody.appendChild(tr);
    });
  }

  async function refreshAllLiveData() {
    await Promise.all([loadOverview(), loadProperties(), loadUsers(), loadPayments(), loadAuditLogs()]);
  }

  // Handle Admin Sign-In
  els.loginForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    els.loginError.classList.add('hidden');
    session.apiBaseUrl = (els.apiBaseInput.value || window.location.origin).trim();

    try {
      const res = await apiRequest('/api/v1/auth/login', {
        method: 'POST',
        body: {
          email: els.emailInput.value.trim(),
          password: els.passwordInput.value,
          expectedRole: 'ADMIN'
        }
      });

      session.accessToken = res.accessToken || res.tokens?.accessToken;
      session.refreshToken = res.refreshToken || res.tokens?.refreshToken;
      session.adminUser = res.user;
      els.passwordInput.value = '';

      els.identityBadge.textContent = `${session.adminUser.fullName} (${session.adminUser.email})`;
      els.loginView.classList.add('hidden');
      els.dashboardView.classList.remove('hidden');

      await refreshAllLiveData();
    } catch (err) {
      els.loginError.textContent = err.message || 'Admin authentication failed.';
      els.loginError.classList.remove('hidden');
    }
  });

  // Handle Sign-Out
  els.logoutBtn.addEventListener('click', async () => {
    try {
      if (session.accessToken) {
        await apiRequest('/api/v1/auth/logout', {
          method: 'POST',
          body: { refreshToken: session.refreshToken }
        });
      }
    } catch (_) {
      // Clear local memory regardless
    }
    session.accessToken = null;
    session.refreshToken = null;
    session.adminUser = null;
    els.dashboardView.classList.add('hidden');
    els.loginView.classList.remove('hidden');
  });

  els.refreshBtn.addEventListener('click', () => {
    refreshAllLiveData().catch((err) => showBanner(err.message, true));
  });

  els.filterPropStatus.addEventListener('change', () => {
    loadProperties().catch((err) => showBanner(err.message, true));
  });

  els.filterUserStatus.addEventListener('change', () => {
    loadUsers().catch((err) => showBanner(err.message, true));
  });

  // Tab switching
  document.querySelectorAll('.tab-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.tab-btn').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.tab-panel').forEach((p) => p.classList.add('hidden'));
      btn.classList.add('active');
      const target = document.getElementById(btn.getAttribute('data-tab'));
      if (target) target.classList.remove('hidden');
    });
  });
})();
