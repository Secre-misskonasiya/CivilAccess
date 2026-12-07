/**
 * CivilAccess Dedicated Emergency Alert Evacuation Notifications (Phase 2)
 * - Runs on both Resident pages (/resident/*) and Admin pages
 * - Displays a persistent high-priority Evacuation top banner while any Evacuation alert is active
 * - Pops up a distinct Evacuation Notification modal when a newly issued Evacuation alert is detected
 */
(function () {
    if (window.__caEvacBannerInitialized) return;
    window.__caEvacBannerInitialized = true;

    const isResidentPortal = window.location.pathname.startsWith('/resident');
    const SEEN_STORAGE_KEY = isResidentPortal ? 'ca_seen_evac_resident' : 'ca_seen_evac_admin';
    const EVAC_CACHE_KEY = isResidentPortal ? 'ca_evac_state_cache_resident' : 'ca_evac_state_cache_admin';
    let lastRenderedEvacKey = '';

    function saveEvacCache(activeEvacs) {
        try {
            const slim = (Array.isArray(activeEvacs) ? activeEvacs : []).slice(0, 5).map(a => ({
                id: a.id,
                title: a.title,
                location: a.location,
                type: a.type
            }));
            sessionStorage.setItem(EVAC_CACHE_KEY, JSON.stringify({
                activeEvacs: slim,
                ts: Date.now()
            }));
        } catch (_) {}
    }

    function readEvacCache() {
        try {
            const raw = sessionStorage.getItem(EVAC_CACHE_KEY);
            if (!raw) return null;
            const parsed = JSON.parse(raw);
            if (!parsed || typeof parsed.ts !== 'number') return null;
            if (Date.now() - parsed.ts > 120000) return null;
            return parsed;
        } catch (_) {
            return null;
        }
    }

    function escapeHtml(str) {
        if (!str) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function getSeenIds() {
        try {
            const parsed = JSON.parse(sessionStorage.getItem(SEEN_STORAGE_KEY) || '[]');
            return new Set(Array.isArray(parsed) ? parsed.map(String) : []);
        } catch (_) {
            return new Set();
        }
    }

    function markSeenIds(ids) {
        const set = getSeenIds();
        ids.forEach(id => set.add(String(id)));
        try {
            sessionStorage.setItem(SEEN_STORAGE_KEY, JSON.stringify(Array.from(set)));
        } catch (_) {}
    }

    function getOrCreateStack() {
        if (typeof window.__caGetAlertStack === 'function') {
            return window.__caGetAlertStack();
        }
        let stack = document.getElementById('ca-alert-bars-stack');
        if (!stack && document.body) {
            stack = document.createElement('div');
            stack.id = 'ca-alert-bars-stack';
            stack.className = 'ca-alert-bars-stack';
            document.body.appendChild(stack);
        }
        return stack;
    }

    function syncStackOffset() {
        if (typeof window.__caAlertStackSync === 'function') {
            window.__caAlertStackSync();
            return;
        }
        const stack = document.getElementById('ca-alert-bars-stack');
        if (document.body) {
            const h = stack ? stack.offsetHeight : 0;
            document.body.style.paddingTop = h > 0 ? (h + 'px') : '';
        }
    }

    function getMapLink(alertItem) {
        if (isResidentPortal) {
            return alertItem && alertItem.id
                ? '/resident/emergency-alerts?evacId=' + encodeURIComponent(alertItem.id)
                : '/resident/emergency-alerts';
        }
        return '/emergency-alerts?tab=current';
    }

    function renderEvacBanner(activeEvacs) {
        const stack = getOrCreateStack();
        if (!stack) return;

        let bar = document.getElementById('ca-evac-pinned-bar');
        if (!activeEvacs || activeEvacs.length === 0) {
            lastRenderedEvacKey = 'empty';
            if (bar) bar.remove();
            syncStackOffset();
            return;
        }

        const primary = activeEvacs[0];
        const renderKey = [activeEvacs.length, primary.id || '', primary.title || '', primary.location || ''].join('|');
        if (bar && renderKey === lastRenderedEvacKey) {
            syncStackOffset();
            return;
        }
        lastRenderedEvacKey = renderKey;

        if (!bar) {
            bar = document.createElement('div');
            bar.id = 'ca-evac-pinned-bar';
            bar.className = 'ca-alert-bar ca-alert-bar--evac';
            stack.appendChild(bar);
        }

        const targetHref = getMapLink(primary);
        const locText = primary.location || 'Barangay Hall - Evacuation Center';

        bar.innerHTML = `
            <div class="ca-alert-bar__left">
                <span class="ca-alert-bar__dot"></span>
                <div class="ca-alert-bar__text">
                    <span class="ca-alert-bar__badge"><i class="bi bi-signpost-split-fill"></i> EVACUATION ALERT</span>
                    <span><strong>${escapeHtml(primary.title || 'Mandatory Evacuation Notice')}</strong> — Evacuate to: <u>${escapeHtml(locText)}</u>${activeEvacs.length > 1 ? ` (+${activeEvacs.length - 1} more)` : ''}</span>
                </div>
            </div>
            <div class="ca-alert-bar__actions">
                <a href="${targetHref}" class="ca-alert-bar__btn ca-alert-bar__btn--primary">
                    <i class="bi bi-map-fill"></i> Evacuation Map
                </a>
            </div>
        `;
        syncStackOffset();
    }

    function showEvacPopup(newEvacs) {
        if (!newEvacs || newEvacs.length === 0 || !document.body) return;
        const primary = newEvacs[0];

        let backdrop = document.getElementById('ca-evac-popup-modal');
        if (!backdrop) {
            backdrop = document.createElement('div');
            backdrop.id = 'ca-evac-popup-modal';
            backdrop.className = 'ca-urgent-modal-backdrop';
            backdrop.setAttribute('role', 'alertdialog');
            backdrop.setAttribute('aria-modal', 'true');
            document.body.appendChild(backdrop);
        }

        const listHtml = newEvacs.slice(0, 3).map(a => `
            <div class="ca-urgent-item">
                <div class="ca-urgent-item__title">${escapeHtml(a.title || 'Evacuation Alert')}</div>
                <div class="ca-urgent-item__meta">
                    <div>${escapeHtml(a.message || 'Proceed immediately to the designated barangay evacuation center.')}</div>
                    <div style="margin-top:4px;"><i class="bi bi-geo-alt-fill" style="color:#b91c1c;"></i> <strong>Evacuation Site:</strong> ${escapeHtml(a.location || 'Barangay Hall - Evacuation Center')}</div>
                </div>
            </div>
        `).join('');

        backdrop.innerHTML = `
            <div class="ca-urgent-modal ca-urgent-modal--evac">
                <div class="ca-urgent-modal__head">
                    <div class="ca-urgent-modal__icon"><i class="bi bi-megaphone-fill"></i></div>
                    <div>
                        <h4 class="ca-urgent-modal__title">EVACUATION ORDER ISSUED</h4>
                        <div class="ca-urgent-modal__sub">Barangay San Sebastian Emergency Response</div>
                    </div>
                </div>
                <div class="ca-urgent-modal__body">
                    ${listHtml}
                </div>
                <div class="ca-urgent-modal__foot">
                    <button type="button" class="ca-urgent-btn ca-urgent-btn--muted" id="ca-evac-dismiss-btn">
                        Dismiss
                    </button>
                    <a href="${getMapLink(primary)}" class="ca-urgent-btn ca-urgent-btn--danger">
                        <i class="bi bi-map-fill"></i> Open Evacuation Map
                    </a>
                </div>
            </div>
        `;
        backdrop.classList.add('is-open');

        const dismissBtn = backdrop.querySelector('#ca-evac-dismiss-btn');
        if (dismissBtn) {
            dismissBtn.addEventListener('click', () => {
                backdrop.classList.remove('is-open');
            });
        }
    }

    async function pollEvacuationAlerts() {
        if (document.hidden) return;
        const endpoint = isResidentPortal
            ? '/resident/emergency-alerts/api/feed?t=' + Date.now()
            : '/emergency-alerts/api/active-evacuations?t=' + Date.now();
        try {
            const res = await fetch(endpoint);
            if (!res.ok) return;
            const data = await res.json();
            if (!Array.isArray(data)) return;

            const activeEvacs = data.filter(a =>
                !a.archived && String(a.type || '').toLowerCase().includes('evac')
            );

            saveEvacCache(activeEvacs);
            renderEvacBanner(activeEvacs);

            const seen = getSeenIds();
            const unseen = activeEvacs.filter(a => a.id && !seen.has(String(a.id)));
            if (unseen.length > 0) {
                markSeenIds(activeEvacs.map(a => a.id).filter(Boolean));
                showEvacPopup(unseen);
            }
        } catch (_) {}
    }

    function start() {
        // Hydrate immediately from sessionStorage so the fixed Evacuation bar stays put across pages without reloading
        const cached = readEvacCache();
        if (cached) {
            renderEvacBanner(cached.activeEvacs);
        }
        const age = cached ? (Date.now() - cached.ts) : Infinity;
        const initialDelay = age < 10000 ? Math.max(500, 15000 - age) : 0;
        setTimeout(() => {
            pollEvacuationAlerts();
            setInterval(pollEvacuationAlerts, 15000);
        }, initialDelay);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', start);
    } else {
        start();
    }
})();
