/**
 * CivilAccess Global High-Visibility SOS Alert System (Phase 2)
 * - At notification: unmistakable red alert modal + audible siren with Mute & Acknowledge controls + OS notification
 * - After notification: persistent pinned top SOS alert bar across admin pages & pulsing sidebar badge until handled
 */
(function () {
    if (window.__sosGlobalAlertInitialized) return;
    window.__sosGlobalAlertInitialized = true;

    const isSosPage = window.location.pathname.startsWith('/sos-monitoring');
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    const _actx = AudioCtx ? new AudioCtx() : null;
    let activeSiren = null;
    try { sessionStorage.removeItem('ca_sos_muted'); } catch (_) {}

    function escapeHtml(str) {
        if (!str) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function formatManilaTimestamp(iso) {
        if (!iso) return 'Just now';
        const raw = String(iso).trim();
        const normalized = (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(raw) && !(/[zZ]|[+\-]\d{2}:?\d{2}$/.test(raw)))
            ? raw + 'Z'
            : raw;
        const d = new Date(normalized);
        if (isNaN(d)) return raw;
        return new Intl.DateTimeFormat('en-PH', {
            timeZone: 'Asia/Manila',
            month: 'short', day: '2-digit', year: 'numeric',
            hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: true
        }).format(d);
    }

    function getOrCreateBarsStack() {
        let stack = document.getElementById('ca-alert-bars-stack');
        if (!stack && document.body) {
            stack = document.createElement('div');
            stack.id = 'ca-alert-bars-stack';
            stack.className = 'ca-alert-bars-stack';
            document.body.appendChild(stack);
        }
        return stack;
    }

    function syncBodyTopOffset() {
        const stack = document.getElementById('ca-alert-bars-stack');
        if (!document.body) return;
        const h = stack ? stack.offsetHeight : 0;
        document.body.style.paddingTop = h > 0 ? (h + 'px') : '';
    }

    // Expose stack helper for evacuation banner so SOS & Evac bars stack cleanly
    window.__caAlertStackSync = syncBodyTopOffset;
    window.__caGetAlertStack = getOrCreateBarsStack;

    function showEnableSoundBanner() {
        if (isSosPage || !_actx) return;
        if (document.getElementById('sos-enable-sound-banner')) return;
        const b = document.createElement('div');
        b.id = 'sos-enable-sound-banner';
        b.textContent = '🔇 Click anywhere to arm SOS alert siren';
        b.style.cssText = 'position:fixed;bottom:14px;right:14px;background:#FED734;color:#1E322F;'
            + 'padding:7px 14px;font-size:12px;font-weight:bold;border-radius:999px;'
            + 'font-family:Arial,sans-serif;z-index:19600;cursor:pointer;box-shadow:0 3px 10px rgba(0,0,0,0.22);';
        b.addEventListener('click', () => {
            if (_actx.state === 'suspended') _actx.resume().then(hideEnableSoundBanner);
            else hideEnableSoundBanner();
        });
        document.body.appendChild(b);
    }

    function hideEnableSoundBanner() {
        const b = document.getElementById('sos-enable-sound-banner');
        if (b) b.remove();
    }

    if (!isSosPage && _actx && _actx.state === 'suspended') {
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', showEnableSoundBanner);
        } else {
            showEnableSoundBanner();
        }
    }

    ['click', 'keydown', 'touchstart', 'mousedown'].forEach(e =>
        document.addEventListener(e, () => {
            if (_actx && _actx.state === 'suspended') {
                _actx.resume().then(hideEnableSoundBanner);
            } else {
                hideEnableSoundBanner();
            }
        }, { passive: true })
    );

    function stopSiren() {
        if (!activeSiren) return;
        const { master, oscA, oscB } = activeSiren;
        activeSiren = null;
        try {
            if (master && _actx) {
                master.gain.cancelScheduledValues(_actx.currentTime);
                master.gain.setValueAtTime(0.0, _actx.currentTime);
            }
        } catch (_) {}
        try { if (oscA) { oscA.stop(); oscA.disconnect(); } } catch (_) {}
        try { if (oscB) { oscB.stop(); oscB.disconnect(); } } catch (_) {}
        try { if (master) master.disconnect(); } catch (_) {}
    }

    function playSiren() {
        if (!_actx) return;
        _actx.resume().then(() => {
            stopSiren();
            const now = _actx.currentTime;
            const totalDur = 5.0, cycleDur = 1.5, toneDur = 1.0;
            const master = _actx.createGain();
            master.connect(_actx.destination);
            const oscA = _actx.createOscillator();
            const oscB = _actx.createOscillator();
            oscA.type = 'sine';
            oscB.type = 'sine';
            oscA.frequency.setValueAtTime(853, now);
            oscB.frequency.setValueAtTime(960, now);
            master.gain.setValueAtTime(0.0001, now);
            for (let i = 0; i < totalDur / cycleDur; i++) {
                const tStart = now + (i * cycleDur);
                const tEnd = tStart + toneDur;
                master.gain.setValueAtTime(0.45, tStart);
                master.gain.setValueAtTime(0.0001, tEnd);
            }
            oscA.connect(master);
            oscB.connect(master);
            oscA.start(now);
            oscB.start(now);
            oscA.stop(now + totalDur);
            oscB.stop(now + totalDur);

            const handle = { master, oscA, oscB };
            activeSiren = handle;
            oscA.onended = () => {
                if (activeSiren === handle) activeSiren = null;
                try { oscA.disconnect(); } catch (_) {}
                try { oscB.disconnect(); } catch (_) {}
                try { master.disconnect(); } catch (_) {}
            };
        }).catch(() => {});
    }



    function updateSidebarBadge(count) {
        const badge = document.getElementById('sidebar-sos-badge');
        if (!badge) return;
        const n = parseInt(count || 0, 10) || 0;
        if (n > 0) {
            badge.textContent = n;
            badge.style.display = 'inline-block';
        } else {
            badge.style.display = 'none';
        }
    }

    let lastRenderedSosKey = '';
    const SOS_CACHE_KEY = 'ca_sos_state_cache';

    function saveSosCache(reports, count) {
        try {
            const slim = (Array.isArray(reports) ? reports : []).slice(0, 5).map(r => ({
                id: r.id,
                reporterName: r.reporterName,
                sosType: r.sosType,
                dateReported: r.dateReported
            }));
            sessionStorage.setItem(SOS_CACHE_KEY, JSON.stringify({
                reports: slim,
                count: typeof count === 'number' ? count : slim.length,
                ts: Date.now()
            }));
        } catch (_) {}
    }

    function readSosCache() {
        try {
            const raw = sessionStorage.getItem(SOS_CACHE_KEY);
            if (!raw) return null;
            const parsed = JSON.parse(raw);
            if (!parsed || typeof parsed.ts !== 'number') return null;
            if (Date.now() - parsed.ts > 120000) return null;
            return parsed;
        } catch (_) {
            return null;
        }
    }

    function updatePersistentSosState(reports, count, skipCacheSave) {
        const list = Array.isArray(reports) ? reports : [];
        const total = (typeof count === 'number') ? count : list.length;
        if (!skipCacheSave) saveSosCache(list, total);
        updateSidebarBadge(total);

        const stack = getOrCreateBarsStack();
        if (!stack) return;

        let bar = document.getElementById('ca-sos-pinned-bar');
        if (total <= 0) {
            lastRenderedSosKey = 'empty';
            if (bar) bar.remove();
            syncBodyTopOffset();
            return;
        }

        const latest = list[0] || {};
        const renderKey = [total, latest.id || '', latest.reporterName || '', latest.sosType || '', latest.dateReported || ''].join('|');
        if (bar && renderKey === lastRenderedSosKey) {
            syncBodyTopOffset();
            return;
        }
        lastRenderedSosKey = renderKey;

        if (!bar) {
            bar = document.createElement('div');
            bar.id = 'ca-sos-pinned-bar';
            bar.className = 'ca-alert-bar ca-alert-bar--sos';
            // Always keep SOS pinned at the very top of the alert stack
            stack.prepend(bar);
        }

        const latestSummary = latest.reporterName
            ? `Latest: <strong>${escapeHtml(latest.reporterName)}</strong> (${escapeHtml(latest.sosType || 'Emergency SOS')}) · ${escapeHtml(formatManilaTimestamp(latest.dateReported))}`
            : 'Requires immediate dispatch review.';

        bar.innerHTML = `
            <div class="ca-alert-bar__left">
                <span class="ca-alert-bar__dot"></span>
                <div class="ca-alert-bar__text">
                    <span class="ca-alert-bar__badge">ACTIVE SOS (${total})</span>
                    <span>${latestSummary}</span>
                </div>
            </div>
            <div class="ca-alert-bar__actions">
                ${isSosPage ? '' : '<a href="/sos-monitoring?tab=incoming" class="ca-alert-bar__btn ca-alert-bar__btn--primary"><i class="bi bi-arrow-right-circle-fill"></i> Respond Now</a>'}
            </div>
        `;
        syncBodyTopOffset();
    }

    function showHighVisibilityAlert(newSosList) {
        const items = Array.isArray(newSosList) ? newSosList : [];
        if (items.length === 0 || !document.body) return;

        let backdrop = document.getElementById('ca-sos-alert-modal');
        if (!backdrop) {
            backdrop = document.createElement('div');
            backdrop.id = 'ca-sos-alert-modal';
            backdrop.className = 'ca-urgent-modal-backdrop';
            backdrop.setAttribute('role', 'alertdialog');
            backdrop.setAttribute('aria-modal', 'true');
            document.body.appendChild(backdrop);
        }

        const cardsHtml = items.slice(0, 5).map(r => `
            <div class="ca-urgent-item">
                <div class="ca-urgent-item__title">
                    <i class="bi bi-person-fill"></i> ${escapeHtml(r.reporterName || 'Unknown Resident')}
                    <span style="float:right;font-size:11px;background:#dc2626;color:#fff;padding:1px 7px;border-radius:999px;">
                        ${escapeHtml(r.sosType || 'SOS')}
                    </span>
                </div>
                <div class="ca-urgent-item__meta">
                    <div><i class="bi bi-geo-alt-fill" style="color:#dc2626;"></i> ${escapeHtml(r.location || 'Location pending')}</div>
                    <div><i class="bi bi-clock-fill"></i> ${escapeHtml(formatManilaTimestamp(r.dateReported))} &nbsp;·&nbsp; <i class="bi bi-telephone-fill"></i> ${escapeHtml(r.phoneNumber || 'N/A')}</div>
                </div>
            </div>
        `).join('');

        backdrop.innerHTML = `
            <div class="ca-urgent-modal">
                <div class="ca-urgent-modal__head">
                    <div class="ca-urgent-modal__icon"><i class="bi bi-exclamation-octagon-fill"></i></div>
                    <div>
                        <h4 class="ca-urgent-modal__title">EMERGENCY SOS ALERT (${items.length} New)</h4>
                        <div class="ca-urgent-modal__sub">Immediate barangay response attention required</div>
                    </div>
                </div>
                <div class="ca-urgent-modal__body">
                    ${cardsHtml}
                    ${items.length > 5 ? `<div style="margin-top:8px;font-size:12px;color:#7f1d1d;font-weight:700;">+${items.length - 5} more incoming SOS alert(s)</div>` : ''}
                </div>
                <div class="ca-urgent-modal__foot">
                    <button type="button" class="ca-urgent-btn ca-urgent-btn--warn" id="ca-sos-ack-btn">
                        <i class="bi bi-check-lg"></i> Acknowledge
                    </button>
                    ${isSosPage ? '' : '<a href="/sos-monitoring?tab=incoming" class="ca-urgent-btn ca-urgent-btn--danger"><i class="bi bi-broadcast"></i> Open SOS Monitoring</a>'}
                </div>
            </div>
        `;

        backdrop.classList.add('is-open');
        const ackBtn = backdrop.querySelector('#ca-sos-ack-btn');
        if (ackBtn) {
            ackBtn.addEventListener('click', () => {
                stopSiren();
                backdrop.classList.remove('is-open');
            });
        }
    }

    const canNotify = 'Notification' in window;
    function requestNotifPermissionIfNeeded() {
        if (canNotify && Notification.permission === 'default') {
            Notification.requestPermission();
        }
    }

    function notifyOs(newSos) {
        if (!canNotify || Notification.permission !== 'granted') return;
        try {
            const first = newSos[0] || {};
            const n = new Notification('🚨 SOS Alert: ' + (first.sosType || 'Emergency'), {
                body: (first.reporterName || 'Resident') + ' — ' + (first.location || 'See SOS Monitoring'),
                requireInteraction: true
            });
            n.onclick = () => { window.focus(); window.location.href = '/sos-monitoring?tab=incoming'; n.close(); };
        } catch (_) {}
    }

    let lastSeenId = parseInt(sessionStorage.getItem('sos_lastSeenId') || '0', 10) || 0;
    let initialized = false;

    async function pollGlobalSos() {
        if (isSosPage || document.hidden) return;
        try {
            const res = await fetch('/sos-monitoring/api/incoming?lastId=' + lastSeenId + '&t=' + Date.now());
            if (!res.ok) return;
            const data = await res.json();
            const reports = Array.isArray(data.reports) ? data.reports : [];
            const count = typeof data.count === 'number' ? data.count : reports.length;

            // Keep persistent top bar + sidebar badge synced across all admin pages
            updatePersistentSosState(reports, count);

            if (!initialized) {
                if (reports.length > 0) {
                    lastSeenId = Math.max(lastSeenId, ...reports.map(r => r.id));
                }
                if (data.newSos && data.newSos.length > 0) {
                    lastSeenId = Math.max(lastSeenId, ...data.newSos.map(r => r.id));
                }
                sessionStorage.setItem('sos_lastSeenId', String(lastSeenId));
                initialized = true;
                return;
            }

            if (data.newSos && data.newSos.length > 0) {
                playSiren();
                showHighVisibilityAlert(data.newSos);
                notifyOs(data.newSos);
                lastSeenId = Math.max(lastSeenId, ...data.newSos.map(r => r.id));
                sessionStorage.setItem('sos_lastSeenId', String(lastSeenId));
            }
        } catch (_) {}
    }

    function startSosPolling() {
        // Hydrate immediately from sessionStorage so the fixed SOS bar stays put across pages without reloading
        const cached = readSosCache();
        if (cached) {
            updatePersistentSosState(cached.reports, cached.count, true);
        }

        if (!isSosPage) {
            requestNotifPermissionIfNeeded();
            const age = cached ? (Date.now() - cached.ts) : Infinity;
            const initialDelay = age < 4000 ? Math.max(250, 5000 - age) : 0;
            setTimeout(() => {
                pollGlobalSos();
                setInterval(pollGlobalSos, 5000);
            }, initialDelay);
        }
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', startSosPolling);
    } else {
        startSosPolling();
    }

    window.CivilAccessSosAlert = {
        updatePersistentSosState: updatePersistentSosState,
        showHighVisibilityAlert: showHighVisibilityAlert,
        playSiren: playSiren,
        stopSiren: stopSiren,
        formatManilaTimestamp: formatManilaTimestamp
    };
})();
