/**
 * CivilAccess Shared Map Utilities (Phase 1)
 * - Barangay San Sebastian, Kawit, Cavite strict map bounds & polygon
 * - Category-differentiated incident markers with icons & priority indicator
 * - Anchored heatmap helper fixing Leaflet.heat zoom/pan drift & snap-back
 * - Live GPS user location control with accuracy circle & permission handling
 */
(function (global) {
    'use strict';

    const SAN_SEBASTIAN_POLYGON = [
        [14.418865, 120.886515], [14.418666, 120.887862], [14.418969, 120.887902],
        [14.419010, 120.889089], [14.419495, 120.890312],
        [14.419868, 120.891458], [14.421015, 120.892997],
        [14.420850, 120.894121], [14.421649, 120.895839],
        [14.422202, 120.897952], [14.423068, 120.897849],
        [14.423119, 120.901125], [14.424041, 120.901272],
        [14.424003, 120.901537], [14.423712, 120.901693],
        [14.423442, 120.901698], [14.422226, 120.902297],
        [14.421938, 120.902353], [14.421616, 120.902259],
        [14.421310, 120.901863], [14.421144, 120.901766],
        [14.420634, 120.901951], [14.420445, 120.901895],
        [14.420210, 120.902035], [14.420090, 120.902842],
        [14.419753, 120.902879], [14.419026, 120.902860],
        [14.419009, 120.903096], [14.418809, 120.903301],
        [14.418490, 120.902674], [14.418246, 120.902392],
        [14.417720, 120.901458], [14.416779, 120.900345],
        [14.415834, 120.899736], [14.414386, 120.896173],
        [14.413767, 120.895386], [14.411402, 120.895039],
        [14.410154, 120.894599], [14.409451, 120.893831],
        [14.408851, 120.892746], [14.409384, 120.892449],
        [14.409930, 120.891833], [14.410030, 120.891627],
        [14.411015, 120.890809], [14.411201, 120.890131],
        [14.411176, 120.889748], [14.411426, 120.889479],
        [14.411647, 120.889479], [14.414170, 120.887581],
        [14.415289, 120.887273], [14.415541, 120.886679],
        [14.415663, 120.886825], [14.418853, 120.886512]
    ];

    const SAN_SEBASTIAN_CENTER = [14.4164, 120.8949];
    // Wide enough around Barangay San Sebastian (~6.3 km x 10 km) so wide desktop maps can pan 2D freely at zoom 14-16 while blocking world pan-out
    const SAN_SEBASTIAN_BOUNDS = [[14.3880, 120.8480], [14.4450, 120.9420]];

    const INCIDENT_CATEGORIES = [
        { key: 'crime',          label: 'Crime & Security', color: '#7b1fa2', icon: 'bi-shield-exclamation' },
        { key: 'fire',           label: 'Fire',             color: '#e53935', icon: 'bi-fire' },
        { key: 'flood',          label: 'Flood',            color: '#1e88e5', icon: 'bi-water' },
        { key: 'earthquake',     label: 'Earthquake',       color: '#8d6e63', icon: 'bi-activity' },
        { key: 'weather',        label: 'Weather',          color: '#3949ab', icon: 'bi-cloud-lightning-rain-fill' },
        { key: 'medical',        label: 'Medical',          color: '#d81b60', icon: 'bi-heart-pulse-fill' },
        { key: 'accident',       label: 'Accident',         color: '#fb8c00', icon: 'bi-car-front-fill' },
        { key: 'infrastructure', label: 'Infrastructure',   color: '#546e7a', icon: 'bi-tools' },
        { key: 'environmental',  label: 'Hazard',           color: '#2e7d32', icon: 'bi-exclamation-triangle-fill' },
        { key: 'other',          label: 'Public Safety',    color: '#2d4a44', icon: 'bi-megaphone-fill' }
    ];

    function isCrimeType(type) {
        return String(type || '').toLowerCase().includes('crime');
    }

    function getIncidentCategoryMeta(type) {
        const t = String(type || '').toLowerCase();
        if (t.includes('crime') || t.includes('theft') || t.includes('robbery') || t.includes('assault') || t.includes('security')) {
            return INCIDENT_CATEGORIES[0];
        }
        if (t.includes('fire') || t.includes('burn') || t.includes('blaze')) {
            return INCIDENT_CATEGORIES[1];
        }
        if (t.includes('flood') || t.includes('baha') || t.includes('water')) {
            return INCIDENT_CATEGORIES[2];
        }
        if (t.includes('quake') || t.includes('seismic') || t.includes('tremor')) {
            return INCIDENT_CATEGORIES[3];
        }
        if (t.includes('weather') || t.includes('typhoon') || t.includes('storm') || t.includes('wind') || t.includes('rain')) {
            return INCIDENT_CATEGORIES[4];
        }
        if (t.includes('medical') || t.includes('health') || t.includes('injur') || t.includes('ambulance') || t.includes('sick')) {
            return INCIDENT_CATEGORIES[5];
        }
        if (t.includes('accident') || t.includes('crash') || t.includes('traffic') || t.includes('vehicle') || t.includes('collision')) {
            return INCIDENT_CATEGORIES[6];
        }
        if (t.includes('infra') || t.includes('util') || t.includes('power') || t.includes('electric') || t.includes('road') || t.includes('pole')) {
            return INCIDENT_CATEGORIES[7];
        }
        if (t.includes('hazard') || t.includes('environ') || t.includes('trash') || t.includes('waste') || t.includes('tree')) {
            return INCIDENT_CATEGORIES[8];
        }
        return INCIDENT_CATEGORIES[9];
    }

    function getPriorityDotColor(priority) {
        const p = String(priority || '').toUpperCase();
        if (p === 'CRITICAL') return '#dc2626';
        if (p === 'HIGH') return '#e67e22';
        if (p === 'MEDIUM') return '#d4a017';
        if (p === 'LOW') return '#27ae60';
        return '#7f8c8d';
    }

    function createIncidentIcon(type, priority) {
        const meta = getIncidentCategoryMeta(type);
        const prioColor = getPriorityDotColor(priority);
        const html = '<div class="ca-pin-wrapper" title="' + meta.label + '">'
            + '<svg class="ca-pin-svg" viewBox="0 0 32 40" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">'
            + '<path d="M16 1C8.27 1 2 7.27 2 15c0 9.8 11.4 21.8 13.3 23.7a1 1 0 0 0 1.4 0C18.6 36.8 30 24.8 30 15 30 7.27 23.73 1 16 1z" '
            + 'fill="' + meta.color + '" stroke="#ffffff" stroke-width="2.2"/>'
            + '</svg>'
            + '<i class="bi ' + meta.icon + ' ca-pin-icon-glyph"></i>'
            + '<span class="ca-pin-prio-dot" style="background:' + prioColor + ';"></span>'
            + '</div>';
        return L.divIcon({
            html: html,
            className: 'ca-div-icon',
            iconSize: [32, 40],
            iconAnchor: [16, 39],
            popupAnchor: [0, -36]
        });
    }

    function applySanSebastianLock(map, opts) {
        if (!map || typeof L === 'undefined') return null;
        const options = opts || {};
        const polyBounds = L.latLngBounds(SAN_SEBASTIAN_POLYGON);
        let bounds = L.latLngBounds(SAN_SEBASTIAN_BOUNDS);
        if (Array.isArray(options.includePoint) && options.includePoint.length === 2) {
            const pLat = parseFloat(options.includePoint[0]);
            const pLng = parseFloat(options.includePoint[1]);
            if (!isNaN(pLat) && !isNaN(pLng) && pLat !== 0 && pLng !== 0) {
                bounds.extend([pLat, pLng]);
                bounds = bounds.pad(0.08);
            }
        }
        const minZoom = typeof options.minZoom === 'number' ? options.minZoom : 14;
        const maxZoom = typeof options.maxZoom === 'number' ? options.maxZoom : 19;
        let isLocked = options.defaultLocked === true;
        let lockApplyTimer = null;
        let boundaryPoly = null;
        let focusMask = null;

        map.setMaxZoom(maxZoom);

        // Inverted world polygon with a hole for Barangay San Sebastian — shown only while locked
        const WORLD_RING = [[-90, -180], [-90, 180], [90, 180], [90, -180]];
        function setVisualSpotlight(locked) {
            if (locked) {
                if (!focusMask) {
                    focusMask = L.polygon([WORLD_RING, SAN_SEBASTIAN_POLYGON], {
                        stroke: false,
                        fillColor: '#1b2e2a',
                        fillOpacity: 0.16,
                        interactive: false
                    });
                }
                if (!map.hasLayer(focusMask)) focusMask.addTo(map);
                if (boundaryPoly) {
                    boundaryPoly.setStyle({ weight: 2.8, opacity: 0.95, dashArray: null, fillOpacity: 0.04 });
                }
            } else {
                if (focusMask && map.hasLayer(focusMask)) map.removeLayer(focusMask);
                if (boundaryPoly) {
                    boundaryPoly.setStyle({ weight: 2, opacity: 0.7, dashArray: '6 4', fillOpacity: 0.05 });
                }
            }
        }

        function applyHardBounds() {
            if (!isLocked || !map) return;
            map.setMinZoom(minZoom);
            map.setMaxBounds(bounds);
            map.options.maxBoundsViscosity = 0.85;
            if (map.getZoom() < minZoom) {
                map.setZoom(minZoom);
            }
        }

        function setLockState(locked, recenterOnLock) {
            isLocked = !!locked;
            if (lockApplyTimer) {
                clearTimeout(lockApplyTimer);
                lockApplyTimer = null;
            }
            if (isLocked) {
                setVisualSpotlight(true);
                if (recenterOnLock) {
                    // Release bounds briefly so the glide to Brgy. San Sebastian is smooth without edge-jerk
                    map.setMaxBounds(null);
                    map.options.maxBounds = null;
                    map.setMinZoom(2);
                    const finishLock = function () {
                        if (lockApplyTimer) { clearTimeout(lockApplyTimer); lockApplyTimer = null; }
                        applyHardBounds();
                    };
                    map.once('moveend', finishLock);
                    lockApplyTimer = setTimeout(finishLock, 450);
                    map.fitBounds(polyBounds, { padding: [24, 24], maxZoom: 16, animate: true });
                } else {
                    applyHardBounds();
                }
            } else {
                setVisualSpotlight(false);
                map.setMaxBounds(null);
                map.options.maxBounds = null;
                map.options.maxBoundsViscosity = 0;
                map.setMinZoom(2);
            }
            if (toggleBtn) {
                toggleBtn.classList.toggle('is-locked', isLocked);
                toggleBtn.setAttribute('aria-pressed', isLocked ? 'true' : 'false');
                toggleBtn.title = isLocked
                    ? 'Locked to Brgy. San Sebastian — click to unlock Free Map'
                    : 'Free Map — click to focus and lock onto Brgy. San Sebastian';
                toggleBtn.innerHTML = isLocked
                    ? '<i class="bi bi-lock-fill ca-bounds-ico"></i><span>San Sebastian</span><span class="ca-bounds-pill">Locked</span>'
                    : '<i class="bi bi-geo-alt-fill ca-bounds-ico"></i><span>Lock: San Sebastian</span>';
            }
        }

        let toggleBtn = null;
        if (options.showLockToggle !== false) {
            const BoundsLockControl = L.Control.extend({
                options: { position: options.lockControlPosition || 'topright' },
                onAdd: function () {
                    const wrap = L.DomUtil.create('div', 'ca-bounds-control leaflet-bar');
                    const btn = L.DomUtil.create('button', 'ca-bounds-btn', wrap);
                    btn.type = 'button';
                    L.DomEvent.disableClickPropagation(wrap);
                    L.DomEvent.disableScrollPropagation(wrap);
                    btn.addEventListener('click', function (e) {
                        e.preventDefault();
                        e.stopPropagation();
                        setLockState(!isLocked, true);
                    });
                    toggleBtn = btn;
                    return wrap;
                }
            });
            new BoundsLockControl().addTo(map);
        }

        if (options.drawBoundary !== false) {
            boundaryPoly = L.polygon(SAN_SEBASTIAN_POLYGON, {
                color: '#2d4a44',
                weight: 2,
                opacity: 0.7,
                fillColor: '#2d4a44',
                fillOpacity: 0.05,
                dashArray: '6 4',
                interactive: false
            }).addTo(map);
        }

        setLockState(isLocked, false);
        return bounds;
    }

    /**
     * Fixes Leaflet.heat camera pan/zoom drift & snap-back:
     * Keeps canvas transform synchronized during CSS zoom animations and
     * redraws cleanly in geographic coordinates once pan/zoom completes.
     */
    function bindAnchoredHeatmap(map, heatLayer) {
        if (!map || !heatLayer) return function () {};

        let rafId = null;
        let isZooming = false;

        const syncReset = function () {
            if (!map.hasLayer(heatLayer) || !heatLayer._canvas) return;
            heatLayer._canvas.style.transformOrigin = '0 0';
            if (typeof heatLayer._reset === 'function') {
                heatLayer._reset();
            }
        };

        const schedulePanReset = function () {
            if (isZooming || !map.hasLayer(heatLayer)) return;
            if (rafId) cancelAnimationFrame(rafId);
            rafId = requestAnimationFrame(function () {
                rafId = null;
                if (!isZooming) syncReset();
            });
        };

        const onZoomStart = function () { isZooming = true; };
        const onZoomEnd = function () {
            isZooming = false;
            if (rafId) { cancelAnimationFrame(rafId); rafId = null; }
            syncReset();
        };

        // Keep Leaflet's zoom animation scaling + translation aligned with tiles
        if (typeof heatLayer._animateZoom === 'function' && !heatLayer._caPatchedZoom) {
            heatLayer._caPatchedZoom = true;
            heatLayer._animateZoom = function (e) {
                const scale = map.getZoomScale(e.zoom);
                const offset = map._getCenterOffset(e.center)._multiplyBy(-scale).subtract(map._getMapPanePos());
                if (L.DomUtil.setTransform) {
                    L.DomUtil.setTransform(this._canvas, offset, scale);
                } else {
                    this._canvas.style[L.DomUtil.TRANSFORM] = L.DomUtil.getTranslateString(offset) + ' scale(' + scale + ')';
                }
            };
        }

        map.on('zoomstart', onZoomStart);
        map.on('zoomend', onZoomEnd);
        map.on('move', schedulePanReset);
        map.on('moveend', onZoomEnd);
        map.on('viewreset', onZoomEnd);
        map.on('resize', onZoomEnd);

        // Initial aligned paint
        syncReset();

        return function detach() {
            if (rafId) {
                cancelAnimationFrame(rafId);
                rafId = null;
            }
            map.off('zoomstart', onZoomStart);
            map.off('zoomend', onZoomEnd);
            map.off('move', schedulePanReset);
            map.off('moveend', onZoomEnd);
            map.off('viewreset', onZoomEnd);
            map.off('resize', onZoomEnd);
        };
    }

    /**
     * Attaches live user GPS marker (blue pulsing dot + accuracy circle) and a
     * "My Location / Recenter" Leaflet control to any map (especially Evacuation Maps).
     */
    function attachUserLocationControl(map, opts) {
        if (!map || typeof L === 'undefined') {
            return { locate: function () {}, destroy: function () {} };
        }
        const options = opts || {};
        let userMarker = null;
        let accuracyCircle = null;
        let watchId = null;
        let lastCoords = null;
        let hasCenteredOnce = false;
        let statusTimeout = null;

        const container = map.getContainer();
        const statusEl = document.createElement('div');
        statusEl.className = 'ca-loc-status';
        container.appendChild(statusEl);

        function showStatus(msg, isError, autoHideMs) {
            statusEl.textContent = msg;
            statusEl.classList.toggle('is-error', !!isError);
            statusEl.classList.add('is-visible');
            if (statusTimeout) clearTimeout(statusTimeout);
            if (autoHideMs && autoHideMs > 0) {
                statusTimeout = setTimeout(function () {
                    statusEl.classList.remove('is-visible');
                }, autoHideMs);
            }
        }

        function setBtnState(btn, state) {
            if (!btn) return;
            btn.classList.remove('is-active', 'is-loading');
            if (state === 'loading') btn.classList.add('is-loading');
            if (state === 'active') btn.classList.add('is-active');
        }

        let controlBtn = null;
        const LocControl = L.Control.extend({
            options: { position: 'topleft' },
            onAdd: function () {
                const wrap = L.DomUtil.create('div', 'ca-loc-control leaflet-bar');
                const btn = L.DomUtil.create('button', 'ca-loc-btn', wrap);
                btn.type = 'button';
                btn.title = 'Show and recenter on my current GPS location';
                btn.innerHTML = '<i class="bi bi-crosshair"></i><span>My Location</span>';
                L.DomEvent.disableClickPropagation(wrap);
                L.DomEvent.on(btn, 'click', function (e) {
                    L.DomEvent.stop(e);
                    locate(true);
                });
                controlBtn = btn;
                return wrap;
            }
        });
        const ctrlInstance = new LocControl().addTo(map);

        function updatePosition(pos, recenter) {
            const lat = pos.coords.latitude;
            const lng = pos.coords.longitude;
            const acc = Math.min(Math.max(pos.coords.accuracy || 25, 10), 500);
            lastCoords = [lat, lng];

            const userIcon = L.divIcon({
                html: '<div class="ca-user-loc-wrap"><span class="ca-user-loc-pulse"></span><span class="ca-user-loc-dot"></span></div>',
                className: 'ca-user-loc-icon',
                iconSize: [28, 28],
                iconAnchor: [14, 14]
            });

            if (!userMarker) {
                userMarker = L.marker([lat, lng], {
                    icon: userIcon,
                    zIndexOffset: 900
                }).addTo(map).bindPopup('<b>Your Current Location</b><br><small>Accuracy: ~' + Math.round(acc) + ' m</small>');
            } else {
                userMarker.setLatLng([lat, lng]);
                userMarker.setPopupContent('<b>Your Current Location</b><br><small>Accuracy: ~' + Math.round(acc) + ' m</small>');
            }

            if (!accuracyCircle) {
                accuracyCircle = L.circle([lat, lng], {
                    radius: acc,
                    color: '#1a73e8',
                    weight: 1.5,
                    fillColor: '#1a73e8',
                    fillOpacity: 0.14,
                    interactive: false
                }).addTo(map);
            } else {
                accuracyCircle.setLatLng([lat, lng]);
                accuracyCircle.setRadius(acc);
            }

            setBtnState(controlBtn, 'active');

            if (recenter || (!hasCenteredOnce && options.recenterOnFirstFix)) {
                hasCenteredOnce = true;
                // Keep within maxBounds while showing current position
                const maxB = map.options.maxBounds ? L.latLngBounds(map.options.maxBounds) : null;
                if (maxB && !maxB.contains([lat, lng])) {
                    showStatus('GPS active (you are outside Brgy. San Sebastian bounds).', false, 4500);
                } else {
                    map.setView([lat, lng], Math.max(map.getZoom(), 16), { animate: true });
                    statusEl.classList.remove('is-visible');
                }
            }
        }

        function handleGeoError(err) {
            setBtnState(controlBtn, 'idle');
            if (!err) return;
            if (err.code === 1) {
                showStatus('Location permission denied. Enable GPS in your browser to see your position.', true, 6000);
            } else if (err.code === 2) {
                showStatus('Unable to determine your GPS location right now.', true, 5000);
            } else if (err.code === 3) {
                showStatus('Location request timed out. Tap "My Location" to retry.', true, 5000);
            } else {
                showStatus('Geolocation unavailable.', true, 5000);
            }
        }

        function locate(recenterRequested) {
            if (!navigator.geolocation) {
                showStatus('Geolocation is not supported by your browser.', true, 6000);
                return;
            }
            if (recenterRequested && lastCoords) {
                updatePosition({ coords: { latitude: lastCoords[0], longitude: lastCoords[1], accuracy: accuracyCircle ? accuracyCircle.getRadius() : 25 } }, true);
                return;
            }
            setBtnState(controlBtn, 'loading');
            navigator.geolocation.getCurrentPosition(
                function (pos) {
                    updatePosition(pos, !!recenterRequested);
                    if (watchId === null) {
                        watchId = navigator.geolocation.watchPosition(
                            function (p) { updatePosition(p, false); },
                            function () {},
                            { enableHighAccuracy: true, maximumAge: 15000, timeout: 15000 }
                        );
                    }
                },
                handleGeoError,
                { enableHighAccuracy: true, maximumAge: 10000, timeout: 12000 }
            );
        }

        function destroy() {
            if (watchId !== null && navigator.geolocation) {
                navigator.geolocation.clearWatch(watchId);
                watchId = null;
            }
            if (statusTimeout) clearTimeout(statusTimeout);
            try { map.removeControl(ctrlInstance); } catch (e) {}
            if (userMarker) { try { map.removeLayer(userMarker); } catch (e) {} userMarker = null; }
            if (accuracyCircle) { try { map.removeLayer(accuracyCircle); } catch (e) {} accuracyCircle = null; }
            if (statusEl.parentNode) statusEl.parentNode.removeChild(statusEl);
        }

        if (options.autoLocate) {
            locate(false);
        }

        return { locate: locate, destroy: destroy };
    }

    /**
     * Self-contained geo-anchored heat layer (replaces leaflet.heat, whose canvas
     * drifts during zoom/pan). Every point is projected with latLngToContainerPoint on
     * each frame of movement; during Leaflet's zoom animation the canvas is scaled with
     * the exact same transform Leaflet uses for its own canvas renderer, then repainted
     * at zoomend, so the heat spots stay glued to their coordinates.
     */
    function createStableHeatLayer(points, opts) {
    const Layer = L.Layer.extend({
        initialize: function (pts, o) {
            this._latlngs = pts || [];
            L.setOptions(this, Object.assign({
                radius: 38, blur: 24, minOpacity: 0.25, pane: 'overlayPane',
                max: 0, // 0 = legacy behaviour; >0 = density mode (crimes needed for full dark red)
                gradient: { 0.0: '#fff59d', 0.25: '#ffeb3b', 0.55: '#ff9800', 0.82: '#e53935', 1.0: '#b71c1c' }
            }, o || {}));
            this._animating = false;
        },
        setLatLngs: function (pts) { this._latlngs = pts || []; this._redraw(); return this; },
        setOptions: function (o) { L.setOptions(this, o || {}); return this; },
        onAdd: function (map) {
            this._map = map;
            const pane = map.getPane(this.options.pane) || map.getPane('overlayPane');
            this._canvas = L.DomUtil.create('canvas', 'ca-heat-canvas');
            this._canvas.style.pointerEvents = 'none';
            this._canvas.style.position = 'absolute';
            this._canvas.style.top = '0';
            this._canvas.style.left = '0';
            this._alpha = document.createElement('canvas');
            pane.appendChild(this._canvas);
            this._buildPalette();
            this._buildStamp();
            this._loader = L.DomUtil.create('div', 'ca-heat-loading', map.getContainer());
            this._loader.innerHTML = '<span class="ca-heat-spinner"></span> Updating heatmap…';
            map.on('movestart zoomstart', this._hide, this);
            map.on('zoomanim', this._hide, this);
            map.on('moveend zoomend viewreset resize', this._schedule, this);
            this._redraw();
        },
        onRemove: function (map) {
            map.off('movestart zoomstart', this._hide, this);
            map.off('zoomanim', this._hide, this);
            map.off('moveend zoomend viewreset resize', this._schedule, this);
            clearTimeout(this._timer);
            if (this._loader && this._loader.parentNode) this._loader.parentNode.removeChild(this._loader);
            this._loader = null;
            if (this._canvas && this._canvas.parentNode) this._canvas.parentNode.removeChild(this._canvas);
            this._canvas = null;
            this._map = null;
        },
        _reset: function () { this._hide(); this._schedule(); },
        _hide: function () {
            if (!this._canvas) return;
            clearTimeout(this._timer);
            this._canvas.style.visibility = 'hidden';
            if (this._loader) this._loader.classList.add('is-visible');
        },
        _schedule: function () {
            if (!this._canvas) return;
            this._hide();
            clearTimeout(this._timer);
            const self = this;
            this._timer = setTimeout(function () { self._redraw(); }, 160);
        },
        _buildPalette: function () {
            const c = document.createElement('canvas');
            c.width = 1; c.height = 256;
            const ctx = c.getContext('2d');
            const g = ctx.createLinearGradient(0, 0, 0, 256);
            const stops = this.options.gradient;
            Object.keys(stops).forEach(function (k) { g.addColorStop(parseFloat(k), stops[k]); });
            ctx.fillStyle = g;
            ctx.fillRect(0, 0, 1, 256);
            this._palette = ctx.getImageData(0, 0, 1, 256).data;
        },
        _buildStamp: function () {
            const r = this.options.radius, b = this.options.blur, size = (r + b) * 2;
            const s = document.createElement('canvas');
            s.width = s.height = size;
            const ctx = s.getContext('2d');
            const grad = ctx.createRadialGradient(size / 2, size / 2, r * 0.15, size / 2, size / 2, r + b);
            grad.addColorStop(0, 'rgba(0,0,0,1)');
            grad.addColorStop(r / (r + b), 'rgba(0,0,0,0.55)');
            grad.addColorStop(1, 'rgba(0,0,0,0)');
            ctx.fillStyle = grad;
            ctx.fillRect(0, 0, size, size);
            this._stamp = s;
        },
        _redraw: function () {
            if (!this._map || !this._canvas) return;
            const map = this._map;
            const size = map.getSize();
            if (this._canvas.width !== size.x || this._canvas.height !== size.y) {
                this._canvas.width = size.x; this._canvas.height = size.y;
                this._alpha.width = size.x; this._alpha.height = size.y;
            }
            L.DomUtil.setPosition(this._canvas, map.containerPointToLayerPoint([0, 0]));

            const actx = this._alpha.getContext('2d');
            actx.clearRect(0, 0, size.x, size.y);
            const half = this._stamp.width / 2;

            // Density mode: every crime adds (weight / max); overlapping crimes ADD UP.
            const maxVal = this.options.max;
            const density = maxVal > 0;
            actx.globalCompositeOperation = density ? 'lighter' : 'source-over';

            for (let i = 0; i < this._latlngs.length; i++) {
                const p = this._latlngs[i];
                const pt = map.latLngToContainerPoint([p[0], p[1]]);
                if (pt.x < -half || pt.y < -half || pt.x > size.x + half || pt.y > size.y + half) continue;
                const w = p[2] != null ? p[2] : 1;
                actx.globalAlpha = density
                    ? Math.min(1, w / maxVal)
                    : Math.max(0.55, Math.min(1, p[2] != null ? p[2] : 0.85));
                actx.drawImage(this._stamp, pt.x - half, pt.y - half);
            }
            actx.globalAlpha = 1;
            actx.globalCompositeOperation = 'source-over';

            const ctx = this._canvas.getContext('2d');
            ctx.clearRect(0, 0, size.x, size.y);
            if (!this._latlngs.length || size.x === 0 || size.y === 0) {
                this._canvas.style.visibility = 'visible';
                if (this._loader) this._loader.classList.remove('is-visible');
                return;
            }
            const img = actx.getImageData(0, 0, size.x, size.y);
            const d = img.data, pal = this._palette;
            const W = size.x, H = size.y, T = density ? 14 : 36;
            const mask = new Uint8Array(W * H);
            for (let k = 0, i = 3; i < d.length; i += 4, k++) mask[k] = d[i];
            const inside = function (x, y) { return x >= 0 && y >= 0 && x < W && y < H && mask[y * W + x] >= T; };
            for (let y = 0; y < H; y++) {
                for (let x = 0; x < W; x++) {
                    const k = y * W + x, a = mask[k], i = k * 4;
                    if (!a) continue;
                    if (a >= T) {
                        const edge = !inside(x - 1, y) || !inside(x + 1, y) || !inside(x, y - 1) || !inside(x, y + 1);
                        if (edge) {
                            if (density) {
                                d[i] = 217; d[i + 1] = 119; d[i + 2] = 6; d[i + 3] = 195;
                            } else {
                                d[i] = 139; d[i + 1] = 26; d[i + 2] = 26; d[i + 3] = 220;
                            }
                            continue;
                        }
                    }
                    const j = a * 4;
                    d[i] = pal[j]; d[i + 1] = pal[j + 1]; d[i + 2] = pal[j + 2];
                    d[i + 3] = density
                        ? Math.min(210, Math.round(a * 1.25))
                        : Math.min(240, Math.round(a * 1.45));
                }
            }
            ctx.putImageData(img, 0, 0);
            this._canvas.style.visibility = 'visible';
            if (this._loader) this._loader.classList.remove('is-visible');
        }
    });
    return new Layer(points, opts);
}

    global.CivilAccessMap = {
        createStableHeatLayer: createStableHeatLayer,
        SAN_SEBASTIAN_POLYGON: SAN_SEBASTIAN_POLYGON,
        SAN_SEBASTIAN_CENTER: SAN_SEBASTIAN_CENTER,
        SAN_SEBASTIAN_BOUNDS: SAN_SEBASTIAN_BOUNDS,
        INCIDENT_CATEGORIES: INCIDENT_CATEGORIES,
        isCrimeType: isCrimeType,
        getIncidentCategoryMeta: getIncidentCategoryMeta,
        createIncidentIcon: createIncidentIcon,
        applySanSebastianLock: applySanSebastianLock,
        bindAnchoredHeatmap: bindAnchoredHeatmap,
        attachUserLocationControl: attachUserLocationControl
    };
})(window);
