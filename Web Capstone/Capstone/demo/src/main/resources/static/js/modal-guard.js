/**
 * modal-guard.js
 * 1) Keeps every modal / overlay on a page in a clean, predictable stack so they
 *    never overlap, trap behind sidebars/containers, or leave orphan backdrops.
 * 2) Provides unified CivilAccess dialog modals (`caAlert`, `caConfirm`, `caPrompt`)
 *    and routes `window.alert` to `caAlert` so no native browser popups appear.
 */
(function () {
    if (window.__caModalGuard) return;
    window.__caModalGuard = true;

    var BASE_Z = 20000;     // above sidebars, dropdowns, Leaflet controls, and page content
    var STEP = 10;          // gap between stacked modals (room for their backdrops)
    var DIALOG_Z = 99995;   // CivilAccess alert/confirm/prompt overlay always sits on top
    var stack = [];         // open modals, oldest -> newest
    var scheduled = false;
    var lockedScroll = false;
    var prevBodyOverflow = '';

    var HOIST_IDS = ['logoutModal', 'forcePasswordModal', 'budgetModal1', 'budgetModal2'];

    function isBackdrop(el) {
        return el.classList && el.classList.contains('modal-backdrop');
    }

    function isOpenModal(el) {
        if (!el || isBackdrop(el) || el.id === 'caDialogOverlay') return false;
        var cs = window.getComputedStyle(el);
        if (cs.position !== 'fixed') return false;
        if (cs.display === 'none' || cs.visibility === 'hidden') return false;
        var isBsModal = el.classList && (el.classList.contains('modal') || el.classList.contains('showing'));
        if (!isBsModal && parseFloat(cs.opacity) < 0.05) return false;
        return el.offsetWidth >= window.innerWidth * 0.9 &&
               el.offsetHeight >= window.innerHeight * 0.9;
    }

    function collectOpen() {
        var nodes = document.querySelectorAll(
            '.modal, [class*="modal"], [class*="overlay"], [id*="Modal"], [id*="modal"], [id*="Overlay"], [id*="overlay"]'
        );
        var open = [];
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (open.indexOf(el) !== -1) continue;
            if (isOpenModal(el)) open.push(el);
        }
        return open.filter(function (el) {
            return !open.some(function (other) { return other !== el && other.contains(el); });
        });
    }

    function applyZ(el, z) {
        if (el.style.getPropertyValue('z-index') !== String(z) ||
            el.style.getPropertyPriority('z-index') !== 'important') {
            el.style.setProperty('z-index', String(z), 'important');
        }
    }

    function hoistFixedModals() {
        if (!document.body) return;
        for (var i = 0; i < HOIST_IDS.length; i++) {
            var el = document.getElementById(HOIST_IDS[i]);
            if (el && el.parentElement && el.parentElement !== document.body) {
                document.body.appendChild(el);
            }
        }
    }

    function sync() {
        scheduled = false;
        var open = collectOpen();

        // Preserve open order; append newly opened modals on top
        stack = stack.filter(function (el) { return open.indexOf(el) !== -1; });
        open.forEach(function (el) { if (stack.indexOf(el) === -1) stack.push(el); });

        stack.forEach(function (el, i) { applyZ(el, BASE_Z + i * STEP); });

        // Pair Bootstrap backdrops cleanly and remove any orphaned backdrops
        var bsOpen = stack.filter(function (el) {
            if (!el.classList.contains('modal')) return false;
            var cs = window.getComputedStyle(el);
            return el.classList.contains('show') || el.classList.contains('showing') || cs.display !== 'none';
        });
        var hasBsShowing = !!document.querySelector('.modal.showing, .modal.show');
        var backdrops = Array.prototype.slice.call(document.querySelectorAll('.modal-backdrop'));

        if (bsOpen.length === 0 && !hasBsShowing) {
            backdrops.forEach(function (bd) {
                if (bd.parentNode) bd.parentNode.removeChild(bd);
            });
            if (document.body.classList.contains('modal-open')) {
                document.body.classList.remove('modal-open');
                document.body.style.paddingRight = '';
            }
        } else {
            // Remove older stray backdrops if more backdrops exist than active Bootstrap modals
            while (backdrops.length > bsOpen.length) {
                var extra = backdrops.shift();
                if (extra && extra.parentNode) extra.parentNode.removeChild(extra);
            }
            for (var b = 0; b < backdrops.length; b++) {
                var owner = bsOpen[b];
                var z = owner ? (parseInt(owner.style.zIndex, 10) || BASE_Z) - 5 : BASE_Z - 5;
                applyZ(backdrops[b], z);
            }
        }

        // Lock / unlock page scroll
        var anyOpen = stack.length > 0 || dialogActive;
        if (anyOpen && !lockedScroll) {
            prevBodyOverflow = document.body.style.overflow;
            if (window.getComputedStyle(document.body).overflow !== 'hidden') {
                document.body.style.overflow = 'hidden';
                lockedScroll = true;
            }
        } else if (!anyOpen && lockedScroll) {
            document.body.style.overflow = prevBodyOverflow;
            lockedScroll = false;
        }
    }

    function schedule() {
        if (scheduled) return;
        scheduled = true;
        window.requestAnimationFrame(function () { setTimeout(sync, 25); });
    }

    // ─── Unified CivilAccess Dialog Modals (caAlert / caConfirm / caPrompt) ─────
    var dialogActive = false;
    var dialogQueue = Promise.resolve();
    var activeDialogEscape = null;

    function injectDialogStyles() {
        if (document.getElementById('ca-dialog-styles') || !document.head) return;
        var style = document.createElement('style');
        style.id = 'ca-dialog-styles';
        style.textContent = [
            '#caDialogOverlay{display:none;position:fixed;inset:0;background:rgba(15,23,42,0.55);',
            'backdrop-filter:blur(2px);z-index:' + DIALOG_Z + ' !important;align-items:center;',
            'justify-content:center;padding:16px;animation:caFadeIn .16s ease;}',
            '#caDialogOverlay.open{display:flex;}',
            '#caDialogBox{background:#fff;border-radius:14px;width:100%;max-width:430px;',
            'box-shadow:0 20px 50px rgba(0,0,0,0.28);overflow:hidden;',
            'font-family:system-ui,-apple-system,"Segoe UI",Roboto,Arial,sans-serif;',
            'animation:caScaleIn .18s ease;}',
            '.ca-dlg-head{padding:16px 20px;color:#fff;display:flex;align-items:center;gap:10px;',
            'font-size:16px;font-weight:700;background:#2d4a44;}',
            '.ca-dlg-head.success{background:#2ea05e;}',
            '.ca-dlg-head.danger{background:#dc3545;}',
            '.ca-dlg-head.warning{background:#e67e22;}',
            '.ca-dlg-body{padding:20px 22px;color:#1f2937;font-size:14.5px;line-height:1.55;',
            'white-space:pre-line;word-break:break-word;}',
            '.ca-dlg-input{width:100%;margin-top:12px;padding:10px 12px;border:1.5px solid #cbd5e1;',
            'border-radius:8px;font-size:14px;color:#111827;outline:none;box-sizing:border-box;}',
            '.ca-dlg-input:focus{border-color:#2d4a44;box-shadow:0 0 0 3px rgba(45,74,68,0.14);}',
            '.ca-dlg-foot{padding:12px 20px 18px;display:flex;justify-content:flex-end;gap:10px;background:#f8fafc;',
            'border-top:1px solid #e5e7eb;}',
            '.ca-dlg-btn{padding:9px 20px;border-radius:8px;font-size:13.5px;font-weight:600;',
            'cursor:pointer;border:none;transition:background-color .15s,transform .1s;}',
            '.ca-dlg-btn:active{transform:scale(0.98);}',
            '@keyframes caFadeIn{from{opacity:0}to{opacity:1}}',
            '@keyframes caScaleIn{from{opacity:0;transform:scale(0.95)}to{opacity:1;transform:scale(1)}}'
        ].join('');
        document.head.appendChild(style);
    }

    function ensureDialogElements() {
        injectDialogStyles();
        var overlay = document.getElementById('caDialogOverlay');
        if (overlay) return overlay;

        overlay = document.createElement('div');
        overlay.id = 'caDialogOverlay';
        overlay.setAttribute('role', 'dialog');
        overlay.setAttribute('aria-modal', 'true');
        overlay.innerHTML = [
            '<div id="caDialogBox">',
            '  <div class="ca-dlg-head" id="caDlgHead">',
            '    <span id="caDlgIcon" style="font-size:18px;line-height:1;"></span>',
            '    <span id="caDlgTitle">Notice</span>',
            '  </div>',
            '  <div class="ca-dlg-body">',
            '    <div id="caDlgMsg"></div>',
            '    <input type="text" id="caDlgInput" class="ca-dlg-input" style="display:none;" />',
            '  </div>',
            '  <div class="ca-dlg-foot" id="caDlgFoot"></div>',
            '</div>'
        ].join('');
        document.body.appendChild(overlay);
        return overlay;
    }

    function detectTone(message, options) {
        if (options && options.tone) return options.tone;
        if (options && options.danger) return 'danger';
        var raw = String(message || '').toLowerCase();
        if (raw.indexOf('✅') !== -1 || raw.indexOf('success') !== -1 || raw.indexOf('verified!') !== -1 || raw.indexOf('sent to the admin') !== -1) {
            return 'success';
        }
        if (raw.indexOf('❌') !== -1 || raw.indexOf('error') !== -1 || raw.indexOf('failed') !== -1 ||
            raw.indexOf('unable') !== -1 || raw.indexOf('cannot') !== -1 || raw.indexOf('permission') !== -1 ||
            raw.indexOf('invalid') !== -1 || raw.indexOf('exceed') !== -1) {
            return 'danger';
        }
        if (raw.indexOf('⚠️') !== -1 || raw.indexOf('please ') !== -1 || raw.indexOf('required') !== -1 ||
            raw.indexOf('must ') !== -1 || raw.indexOf('not supported') !== -1) {
            return 'warning';
        }
        return 'info';
    }

    function cleanDisplayMessage(message) {
        return String(message == null ? '' : message).replace(/^\s*(?:✅|❌|⚠️)\s*/u, '');
    }

    function enqueueDialog(executor) {
        var next = dialogQueue.then(function () {
            if (document.body) {
                return executor();
            }
            return new Promise(function (resolve) {
                document.addEventListener('DOMContentLoaded', function () {
                    executor().then(resolve);
                }, { once: true });
            });
        });
        dialogQueue = next.catch(function () {});
        return next;
    }

    function openDialog(mode, message, defaultValue, options) {
        options = options || {};
        return enqueueDialog(function () {
            return new Promise(function (resolve) {
                var overlay = ensureDialogElements();
                var head = document.getElementById('caDlgHead');
                var iconEl = document.getElementById('caDlgIcon');
                var titleEl = document.getElementById('caDlgTitle');
                var msgEl = document.getElementById('caDlgMsg');
                var inputEl = document.getElementById('caDlgInput');
                var foot = document.getElementById('caDlgFoot');

                var tone = detectTone(message, options);
                head.className = 'ca-dlg-head ' + (tone === 'info' ? '' : tone);

                var icons = {
                    success: '✓',
                    danger: '!',
                    warning: '⚠',
                    info: mode === 'confirm' ? '?' : 'ℹ'
                };
                var defaultTitles = {
                    success: 'Success',
                    danger: 'Error',
                    warning: 'Attention',
                    info: mode === 'confirm' ? 'Confirm Action' : (mode === 'prompt' ? 'Input Required' : 'Notice')
                };
                iconEl.textContent = icons[tone] || 'ℹ';
                titleEl.textContent = options.title || defaultTitles[tone];
                msgEl.textContent = cleanDisplayMessage(message);

                if (mode === 'prompt') {
                    inputEl.style.display = 'block';
                    inputEl.value = defaultValue != null ? String(defaultValue) : '';
                } else {
                    inputEl.style.display = 'none';
                    inputEl.value = '';
                }

                foot.innerHTML = '';

                function closeWith(val) {
                    dialogActive = false;
                    activeDialogEscape = null;
                    overlay.classList.remove('open');
                    overlay.onclick = null;
                    schedule();
                    resolve(val);
                }

                if (mode === 'confirm' || mode === 'prompt') {
                    var cancelBtn = document.createElement('button');
                    cancelBtn.type = 'button';
                    cancelBtn.className = 'ca-dlg-btn btn-cancel';
                    cancelBtn.textContent = options.cancelText || 'Cancel';
                    cancelBtn.onclick = function () { closeWith(mode === 'prompt' ? null : false); };
                    foot.appendChild(cancelBtn);
                }

                var okBtn = document.createElement('button');
                okBtn.type = 'button';
                var okClass = (mode === 'confirm' && options.danger) ? 'archive-btn' : 'btn-primary';
                okBtn.className = 'ca-dlg-btn ' + okClass;
                okBtn.textContent = options.confirmText || (mode === 'confirm' ? 'Confirm' : 'OK');
                okBtn.onclick = function () {
                    if (mode === 'prompt') closeWith(inputEl.value);
                    else if (mode === 'confirm') closeWith(true);
                    else closeWith();
                };
                foot.appendChild(okBtn);

                if (mode === 'prompt') {
                    inputEl.onkeydown = function (ev) {
                        if (ev.key === 'Enter') { ev.preventDefault(); okBtn.click(); }
                    };
                }

                overlay.onclick = function (ev) {
                    if (ev.target === overlay && mode === 'alert') closeWith();
                };

                activeDialogEscape = function () {
                    if (mode === 'prompt') closeWith(null);
                    else if (mode === 'confirm') closeWith(false);
                    else closeWith();
                };

                dialogActive = true;
                overlay.classList.add('open');
                schedule();
                setTimeout(function () {
                    if (mode === 'prompt') inputEl.focus();
                    else okBtn.focus();
                }, 20);
            });
        });
    }

    window.caAlert = function (message, options) {
        return openDialog('alert', message, null, options);
    };
    window.caConfirm = function (message, options) {
        return openDialog('confirm', message, null, options);
    };
    window.caPrompt = function (message, defaultValue, options) {
        return openDialog('prompt', message, defaultValue, options);
    };
    // Route any legacy alert(...) calls to the CivilAccess modal automatically
    window.alert = function (message) {
        return window.caAlert(message);
    };

    function start() {
        hoistFixedModals();
        injectDialogStyles();
        var observer = new MutationObserver(schedule);
        observer.observe(document.body, {
            subtree: true,
            childList: true,
            attributes: true,
            attributeFilter: ['style', 'class']
        });
        document.addEventListener('show.bs.modal', schedule);
        document.addEventListener('shown.bs.modal', schedule);
        document.addEventListener('hidden.bs.modal', schedule);
        window.addEventListener('resize', schedule);
        schedule();
    }

    if (document.body) start();
    else document.addEventListener('DOMContentLoaded', start);

    // Escape closes only the top-most modal
    document.addEventListener('keydown', function (e) {
        if (e.key !== 'Escape') return;
        if (dialogActive && typeof activeDialogEscape === 'function') {
            e.preventDefault();
            activeDialogEscape();
            return;
        }
        if (stack.length === 0) return;
        var top = stack[stack.length - 1];
        if (top.classList && top.classList.contains('modal') && window.bootstrap && window.bootstrap.Modal) {
            var inst = window.bootstrap.Modal.getInstance(top);
            if (inst) { inst.hide(); return; }
        }
        if (top.id === 'logoutModal') {
            if (typeof window.closeLogoutModal === 'function') window.closeLogoutModal();
            else top.style.display = 'none';
        }
    });
})();
