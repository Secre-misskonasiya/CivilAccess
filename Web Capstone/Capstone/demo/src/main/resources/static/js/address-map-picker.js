/**
 * CivilAccess Address Map Picker & Current Location Helper (Phase 4)
 * - Adds "Pin on Map" and "Use Current Location" alongside address inputs
 * - Strictly locked to Barangay San Sebastian, Kawit, Cavite via CivilAccessMap
 * - Reverse-geocodes with OpenStreetMap Nominatim + coordinate fallback
 */
(function (global) {
    'use strict';

    let pickerModalEl = null;
    let pickerMap = null;
    let pickerMarker = null;
    let pickerLocControl = null;
    let currentOptions = null;
    let selectedLat = null;
    let selectedLng = null;
    let selectedAddress = '';

    function ensureModal() {
        if (pickerModalEl) return pickerModalEl;
        pickerModalEl = document.createElement('div');
        pickerModalEl.id = 'ca-addr-picker-modal';
        pickerModalEl.className = 'ca-p4-backdrop';
        pickerModalEl.innerHTML = `
            <div class="ca-p4-dialog">
                <div class="ca-p4-head">
                    <h4><i class="bi bi-geo-alt-fill" style="color:#FED734;"></i> Pin Address in Brgy. San Sebastian</h4>
                    <button type="button" class="ca-p4-close" id="caAddrCloseBtn" aria-label="Close">&times;</button>
                </div>
                <div class="ca-p4-body">
                    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:10px;">
                        <span style="font-size:12.5px;color:#4b5563;">Click anywhere inside Barangay San Sebastian or drag the pin to auto-fill your address.</span>
                        <button type="button" class="ca-addr-btn ca-addr-btn--gold" id="caAddrModalGpsBtn">
                            <i class="bi bi-crosshair"></i> Use My GPS Location
                        </button>
                    </div>
                    <div id="caAddrPickerMap" class="ca-addr-map-box"></div>
                    <div class="ca-addr-preview" id="caAddrPreviewText">
                        <strong>Selected Address:</strong> Tap the map or click GPS to pick a location.
                    </div>
                </div>
                <div class="ca-p4-foot">
                    <button type="button" class="ca-p4-btn ca-p4-btn--sec" id="caAddrCancelBtn">Cancel</button>
                    <button type="button" class="ca-p4-btn ca-p4-btn--pri" id="caAddrApplyBtn">
                        <i class="bi bi-check-lg"></i> Use Selected Address
                    </button>
                </div>
            </div>
        `;
        document.body.appendChild(pickerModalEl);

        pickerModalEl.querySelector('#caAddrCloseBtn').addEventListener('click', closeModal);
        pickerModalEl.querySelector('#caAddrCancelBtn').addEventListener('click', closeModal);
        pickerModalEl.addEventListener('click', function (e) {
            if (e.target === pickerModalEl) closeModal();
        });
        pickerModalEl.querySelector('#caAddrApplyBtn').addEventListener('click', applySelectedAddress);
        pickerModalEl.querySelector('#caAddrModalGpsBtn').addEventListener('click', function () {
            locateForModal();
        });
        return pickerModalEl;
    }

    function reverseGeocode(lat, lng) {
        const url = 'https://nominatim.openstreetmap.org/reverse?format=json&lat='
            + encodeURIComponent(lat) + '&lon=' + encodeURIComponent(lng) + '&zoom=18&addressdetails=1';
        return fetch(url)
            .then(r => r.json())
            .then(data => {
                if (data && data.address) {
                    const a = data.address;
                    const parts = [
                        a.house_number,
                        a.road || a.pedestrian || a.footway,
                        a.neighbourhood || a.suburb || a.quarter || a.village,
                        'San Sebastian, Kawit, Cavite'
                    ].filter(Boolean);
                    if (parts.length >= 2) return parts.join(', ');
                }
                if (data && data.display_name) return data.display_name;
                return lat.toFixed(5) + ', ' + lng.toFixed(5) + ', San Sebastian, Kawit, Cavite';
            })
            .catch(() => lat.toFixed(5) + ', ' + lng.toFixed(5) + ', San Sebastian, Kawit, Cavite');
    }

    function setPickerPin(lat, lng, centerMap) {
        selectedLat = lat;
        selectedLng = lng;
        const previewEl = document.getElementById('caAddrPreviewText');
        if (previewEl) {
            previewEl.innerHTML = '<strong>Selected Address:</strong> Resolving street address...';
        }
        if (pickerMarker) {
            pickerMarker.setLatLng([lat, lng]);
        } else if (pickerMap) {
            pickerMarker = L.marker([lat, lng], { draggable: true }).addTo(pickerMap);
            pickerMarker.on('dragend', function (e) {
                const p = e.target.getLatLng();
                setPickerPin(p.lat, p.lng, false);
            });
        }
        if (centerMap && pickerMap) {
            pickerMap.setView([lat, lng], Math.max(pickerMap.getZoom(), 16));
        }
        reverseGeocode(lat, lng).then(addr => {
            selectedAddress = addr;
            if (previewEl) {
                previewEl.innerHTML = '<strong>Selected Address:</strong> ' + escapeText(addr)
                    + ' <span style="color:#6b7280;">(' + lat.toFixed(5) + ', ' + lng.toFixed(5) + ')</span>';
            }
        });
    }

    function escapeText(str) {
        const div = document.createElement('div');
        div.textContent = str || '';
        return div.innerHTML;
    }

    function openModal(opts) {
        if (typeof L === 'undefined') {
            if (typeof caAlert === 'function') caAlert('Map library is still loading. Please try again in a moment.', 'Address Picker');
            return;
        }
        currentOptions = opts;
        ensureModal();
        pickerModalEl.classList.add('is-open');

        setTimeout(function () {
            if (pickerLocControl) { pickerLocControl.destroy(); pickerLocControl = null; }
            if (pickerMap) { pickerMap.remove(); pickerMap = null; pickerMarker = null; }

            const center = (global.CivilAccessMap && global.CivilAccessMap.SAN_SEBASTIAN_CENTER)
                ? global.CivilAccessMap.SAN_SEBASTIAN_CENTER
                : [14.4164, 120.8949];

            const initLat = currentOptions.latInputId ? parseFloat(document.getElementById(currentOptions.latInputId)?.value) : NaN;
            const initLng = currentOptions.lngInputId ? parseFloat(document.getElementById(currentOptions.lngInputId)?.value) : NaN;
            const hasInit = !isNaN(initLat) && !isNaN(initLng) && initLat !== 0 && initLng !== 0;

            pickerMap = L.map('caAddrPickerMap', {
                zoomControl: true,
                scrollWheelZoom: true
            }).setView(hasInit ? [initLat, initLng] : center, 16);

            L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                attribution: '© OpenStreetMap contributors',
                maxNativeZoom: 19,
                maxZoom: 20
            }).addTo(pickerMap);

            if (global.CivilAccessMap) {
                global.CivilAccessMap.applySanSebastianLock(pickerMap, hasInit ? { includePoint: [initLat, initLng] } : {});
                pickerLocControl = global.CivilAccessMap.attachUserLocationControl(pickerMap, { autoLocate: true });
            }

            if (hasInit) {
                setPickerPin(initLat, initLng, false);
            }

            pickerMap.on('click', function (e) {
                setPickerPin(e.latlng.lat, e.latlng.lng, false);
            });
            pickerMap.invalidateSize();
        }, 80);
    }

    function locateForModal() {
        if (!navigator.geolocation) return;
        const previewEl = document.getElementById('caAddrPreviewText');
        if (previewEl) previewEl.innerHTML = '<strong>Selected Address:</strong> Detecting GPS position...';
        navigator.geolocation.getCurrentPosition(
            function (pos) {
                setPickerPin(pos.coords.latitude, pos.coords.longitude, true);
                if (pickerLocControl && typeof pickerLocControl.locate === 'function') {
                    pickerLocControl.locate(false);
                }
            },
            function () {
                if (previewEl) previewEl.innerHTML = '<span style="color:#b91c1c;">Could not retrieve GPS location. Please tap directly on the map.</span>';
            },
            { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 }
        );
    }

    function applySelectedAddress() {
        if (!currentOptions) { closeModal(); return; }
        const addrInput = document.getElementById(currentOptions.inputId);
        if (addrInput && selectedAddress) {
            addrInput.value = selectedAddress;
            addrInput.dispatchEvent(new Event('input', { bubbles: true }));
        }
        if (selectedLat != null && selectedLng != null) {
            if (currentOptions.latInputId) {
                const latEl = document.getElementById(currentOptions.latInputId);
                if (latEl) latEl.value = selectedLat.toFixed(6);
            }
            if (currentOptions.lngInputId) {
                const lngEl = document.getElementById(currentOptions.lngInputId);
                if (lngEl) lngEl.value = selectedLng.toFixed(6);
            }
            if (typeof currentOptions.onSelect === 'function') {
                currentOptions.onSelect({ lat: selectedLat, lng: selectedLng, address: selectedAddress });
            }
        }
        closeModal();
    }

    function closeModal() {
        if (pickerLocControl) { pickerLocControl.destroy(); pickerLocControl = null; }
        if (pickerMap) { pickerMap.remove(); pickerMap = null; pickerMarker = null; }
        if (pickerModalEl) pickerModalEl.classList.remove('is-open');
    }

    function fillWithCurrentLocation(opts, statusEl) {
        if (!navigator.geolocation) {
            if (statusEl) statusEl.textContent = 'Geolocation not supported.';
            return;
        }
        if (statusEl) statusEl.textContent = 'Detecting GPS location...';
        navigator.geolocation.getCurrentPosition(
            function (pos) {
                const lat = pos.coords.latitude;
                const lng = pos.coords.longitude;
                if (statusEl) statusEl.textContent = 'Looking up street address...';
                reverseGeocode(lat, lng).then(addr => {
                    const addrInput = document.getElementById(opts.inputId);
                    if (addrInput) {
                        addrInput.value = addr;
                        addrInput.dispatchEvent(new Event('input', { bubbles: true }));
                    }
                    if (opts.latInputId) {
                        const latEl = document.getElementById(opts.latInputId);
                        if (latEl) latEl.value = lat.toFixed(6);
                    }
                    if (opts.lngInputId) {
                        const lngEl = document.getElementById(opts.lngInputId);
                        if (lngEl) lngEl.value = lng.toFixed(6);
                    }
                    if (typeof opts.onSelect === 'function') {
                        opts.onSelect({ lat, lng, address: addr });
                    }
                    if (statusEl) statusEl.textContent = 'Address filled from GPS (editable).';
                });
            },
            function (err) {
                if (statusEl) {
                    statusEl.textContent = (err && err.code === 1)
                        ? 'GPS permission denied — use "Pin on Map" or type manually.'
                        : 'Unable to get GPS fix — use "Pin on Map".';
                }
            },
            { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 }
        );
    }

    function attach(opts) {
        if (!opts || !opts.inputId) return;
        const inputEl = document.getElementById(opts.inputId);
        if (!inputEl || inputEl.dataset.caAddrAttached === '1') return;
        inputEl.dataset.caAddrAttached = '1';

        const bar = document.createElement('div');
        bar.className = 'ca-addr-tools' + (opts.dark ? ' ca-addr-tools--dark' : '');

        const pinBtn = document.createElement('button');
        pinBtn.type = 'button';
        pinBtn.className = 'ca-addr-btn ca-addr-btn--gold';
        pinBtn.innerHTML = '<i class="bi bi-map-fill"></i> Pin on Map';
        pinBtn.addEventListener('click', () => openModal(opts));

        const gpsBtn = document.createElement('button');
        gpsBtn.type = 'button';
        gpsBtn.className = 'ca-addr-btn';
        gpsBtn.innerHTML = '<i class="bi bi-crosshair"></i> Use Current Location';

        const statusSpan = document.createElement('span');
        statusSpan.className = 'ca-addr-hint';

        gpsBtn.addEventListener('click', () => fillWithCurrentLocation(opts, statusSpan));

        bar.appendChild(pinBtn);
        bar.appendChild(gpsBtn);
        bar.appendChild(statusSpan);

        if (opts.containerId && document.getElementById(opts.containerId)) {
            document.getElementById(opts.containerId).appendChild(bar);
        } else {
            inputEl.insertAdjacentElement('afterend', bar);
        }
    }

    global.CivilAccessAddressPicker = {
        attach: attach,
        openModal: openModal,
        reverseGeocode: reverseGeocode
    };
})(window);
