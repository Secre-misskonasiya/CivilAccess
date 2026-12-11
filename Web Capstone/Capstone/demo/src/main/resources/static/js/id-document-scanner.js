/**
 * CivilAccess Enhanced ID & Document Upload Preprocessor + Philippine ID OCR (Phase 4)
 * - Quality validation: MIME type, file size, resolution, brightness, Laplacian sharpness (blur check)
 * - Interactive framing/crop trim, rotation (-90/+90), deskew tilt, brightness, contrast & OCR grayscale enhancement
 * - Lazy-loaded Tesseract.js OCR + Philippine ID parser for account registration auto-fill
 */
(function (global) {
    'use strict';

    const TESSERACT_CDN = 'https://cdn.jsdelivr.net/npm/tesseract.js@5/dist/tesseract.min.js';
    const ALLOWED_MIME = new Set(['image/jpeg', 'image/png', 'image/webp', 'image/bmp', 'image/heic', 'image/heif']);
    const MAX_FILE_BYTES = 10 * 1024 * 1024; // 10 MB

    let preprocModalEl = null;
    let sourceImg = null;
    let sourceFile = null;
    let activeOpts = null;
    let state = { rot90: 0, deskew: 0, cropPct: 0, brightness: 0, contrast: 15, ocrEnhance: false };

    function computeSharpnessVariance(imageData) {
        const w = imageData.width;
        const h = imageData.height;
        const d = imageData.data;
        if (w < 8 || h < 8) return { variance: 0, meanLum: 128 };

        // Sample down if large for instant real-time feedback
        const step = Math.max(1, Math.floor(Math.max(w, h) / 280));
        const sw = Math.floor(w / step);
        const sh = Math.floor(h / step);
        const gray = new Float32Array(sw * sh);
        let lumSum = 0;

        for (let y = 0; y < sh; y++) {
            for (let x = 0; x < sw; x++) {
                const idx = ((y * step) * w + (x * step)) * 4;
                const g = 0.299 * d[idx] + 0.587 * d[idx + 1] + 0.114 * d[idx + 2];
                gray[y * sw + x] = g;
                lumSum += g;
            }
        }
        const meanLum = lumSum / (sw * sh);

        // 3x3 Laplacian variance
        let lapSum = 0;
        let lapSqSum = 0;
        let count = 0;
        for (let y = 1; y < sh - 1; y++) {
            for (let x = 1; x < sw - 1; x++) {
                const c = y * sw + x;
                const lap = gray[c - sw] + gray[c + sw] + gray[c - 1] + gray[c + 1] - 4 * gray[c];
                lapSum += lap;
                lapSqSum += lap * lap;
                count++;
            }
        }
        if (count === 0) return { variance: 0, meanLum };
        const meanLap = lapSum / count;
        const variance = (lapSqSum / count) - (meanLap * meanLap);
        return { variance, meanLum };
    }

    function analyzeCanvasQuality(canvas, file) {
        const checks = [];
        const mimeOk = !file || !file.type || ALLOWED_MIME.has(file.type.toLowerCase()) || file.type.startsWith('image/');
        checks.push({
            label: 'Format',
            status: mimeOk ? 'pass' : 'fail',
            detail: file && file.type ? file.type.replace('image/', '').toUpperCase() : 'IMAGE'
        });

        const sizeOk = !file || file.size <= MAX_FILE_BYTES;
        const mb = file ? (file.size / (1024 * 1024)).toFixed(2) : '0';
        checks.push({
            label: 'Size',
            status: sizeOk ? 'pass' : 'fail',
            detail: file ? (file.size < 1024 * 1024 ? Math.round(file.size / 1024) + ' KB' : mb + ' MB') : 'OK'
        });

        const resOk = canvas.width >= 600 && canvas.height >= 360;
        checks.push({
            label: 'Resolution',
            status: resOk ? 'pass' : 'warn',
            detail: canvas.width + '×' + canvas.height
        });

        const ctx = canvas.getContext('2d', { willReadFrequently: true });
        const imgData = ctx.getImageData(0, 0, canvas.width, canvas.height);
        const { variance, meanLum } = computeSharpnessVariance(imgData);

        const sharpStatus = variance >= 65 ? 'pass' : (variance >= 28 ? 'warn' : 'fail');
        checks.push({
            label: 'Focus/Blur',
            status: sharpStatus,
            detail: sharpStatus === 'pass' ? 'Crisp' : (sharpStatus === 'warn' ? 'Slightly soft' : 'Blurry')
        });

        const brightStatus = (meanLum >= 45 && meanLum <= 225) ? 'pass' : 'warn';
        checks.push({
            label: 'Lighting',
            status: brightStatus,
            detail: brightStatus === 'pass' ? 'Balanced' : (meanLum < 45 ? 'Too dark' : 'Overexposed')
        });

        return { ok: mimeOk && sizeOk, checks, variance, meanLum };
    }

    function checkImageFileQuick(file) {
        return new Promise((resolve) => {
            if (!file || !file.type || !file.type.startsWith('image/')) {
                resolve({ ok: false, checks: [{ label: 'Format', status: 'fail', detail: 'Not an image' }] });
                return;
            }
            const url = URL.createObjectURL(file);
            const img = new Image();
            img.onload = function () {
                const c = document.createElement('canvas');
                const scale = Math.min(1, 900 / Math.max(img.width, img.height));
                c.width = Math.max(1, Math.round(img.width * scale));
                c.height = Math.max(1, Math.round(img.height * scale));
                c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
                // Preserve natural resolution label in checks
                const q = analyzeCanvasQuality(c, file);
                const resCheck = q.checks.find(x => x.label === 'Resolution');
                if (resCheck) {
                    resCheck.status = (img.width >= 600 && img.height >= 360) ? 'pass' : 'warn';
                    resCheck.detail = img.width + '×' + img.height;
                }
                URL.revokeObjectURL(url);
                resolve(q);
            };
            img.onerror = function () {
                URL.revokeObjectURL(url);
                resolve({ ok: false, checks: [{ label: 'Image', status: 'fail', detail: 'Unreadable image' }] });
            };
            img.src = url;
        });
    }

    function renderToCanvas(targetCanvas, maxDim) {
        if (!sourceImg || !targetCanvas) return;
        const rotRad = ((state.rot90 + state.deskew) * Math.PI) / 180;
        const swapDims = (Math.abs(state.rot90) % 180) === 90;

        const baseW = swapDims ? sourceImg.height : sourceImg.width;
        const baseH = swapDims ? sourceImg.width : sourceImg.height;
        const cropFactor = Math.max(0.55, 1 - (state.cropPct / 100) * 2);

        const rawW = Math.round(baseW * cropFactor);
        const rawH = Math.round(baseH * cropFactor);
        const scale = Math.min(1, (maxDim || 1400) / Math.max(rawW, rawH));

        targetCanvas.width = Math.max(1, Math.round(rawW * scale));
        targetCanvas.height = Math.max(1, Math.round(rawH * scale));

        const ctx = targetCanvas.getContext('2d', { willReadFrequently: true });
        ctx.fillStyle = '#ffffff';
        ctx.fillRect(0, 0, targetCanvas.width, targetCanvas.height);

        ctx.save();
        ctx.translate(targetCanvas.width / 2, targetCanvas.height / 2);
        ctx.rotate(rotRad);
        const drawScale = scale;
        ctx.drawImage(
            sourceImg,
            -(sourceImg.width * drawScale) / 2,
            -(sourceImg.height * drawScale) / 2,
            sourceImg.width * drawScale,
            sourceImg.height * drawScale
        );
        ctx.restore();

        // Pixel adjustments: brightness, contrast & optional OCR grayscale boost
        const imgData = ctx.getImageData(0, 0, targetCanvas.width, targetCanvas.height);
        const data = imgData.data;
        const bOffset = state.brightness * 2.1;
        const cVal = state.ocrEnhance ? Math.max(state.contrast, 35) : state.contrast;
        const cFactor = (259 * (cVal + 255)) / (255 * (259 - cVal));

        for (let i = 0; i < data.length; i += 4) {
            let r = data[i], g = data[i + 1], b = data[i + 2];
            if (state.ocrEnhance) {
                const lum = 0.299 * r + 0.587 * g + 0.114 * b;
                r = g = b = lum;
            }
            r = Math.min(255, Math.max(0, cFactor * (r + bOffset - 128) + 128));
            g = Math.min(255, Math.max(0, cFactor * (g + bOffset - 128) + 128));
            b = Math.min(255, Math.max(0, cFactor * (b + bOffset - 128) + 128));
            data[i] = r;
            data[i + 1] = g;
            data[i + 2] = b;
        }
        ctx.putImageData(imgData, 0, 0);
    }

    function updatePreviewAndChecks() {
        const canvas = document.getElementById('caPrepCanvas');
        if (!canvas || !sourceImg) return;
        renderToCanvas(canvas, 960);
        const q = analyzeCanvasQuality(canvas, sourceFile);
        const checksWrap = document.getElementById('caPrepChecks');
        if (checksWrap) {
            checksWrap.innerHTML = q.checks.map(c => {
                const icon = c.status === 'pass' ? 'bi-check-circle-fill'
                           : c.status === 'warn' ? 'bi-exclamation-triangle-fill'
                           : 'bi-x-circle-fill';
                return `<span class="ca-quality-pill ca-quality-pill--${c.status}"><i class="bi ${icon}"></i> ${c.label}: ${c.detail}</span>`;
            }).join('');
        }
    }

    function ensureModal() {
        if (preprocModalEl) return preprocModalEl;
        preprocModalEl = document.createElement('div');
        preprocModalEl.id = 'ca-doc-preproc-modal';
        preprocModalEl.className = 'ca-p4-backdrop';
        preprocModalEl.innerHTML = `
            <div class="ca-p4-dialog">
                <div class="ca-p4-head">
                    <h4><i class="bi bi-crop" style="color:#FED734;"></i> Enhance &amp; Frame ID / Document</h4>
                    <button type="button" class="ca-p4-close" id="caPrepCloseBtn" aria-label="Close">&times;</button>
                </div>
                <div class="ca-p4-body">
                    <div class="ca-prep-stage">
                        <canvas id="caPrepCanvas"></canvas>
                        <div class="ca-prep-guide"></div>
                    </div>
                    <div class="ca-prep-checks" id="caPrepChecks"></div>
                    <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:12px;">
                        <button type="button" class="ca-addr-btn" id="caPrepRotLeft"><i class="bi bi-arrow-counterclockwise"></i> Rotate -90°</button>
                        <button type="button" class="ca-addr-btn" id="caPrepRotRight"><i class="bi bi-arrow-clockwise"></i> Rotate +90°</button>
                        <button type="button" class="ca-addr-btn ca-addr-btn--gold" id="caPrepOcrBoostBtn"><i class="bi bi-magic"></i> OCR Contrast Boost</button>
                        <button type="button" class="ca-addr-btn" id="caPrepResetBtn"><i class="bi bi-arrow-repeat"></i> Reset</button>
                    </div>
                    <div class="ca-prep-controls">
                        <div class="ca-prep-ctrl">
                            <label><span>Edge Crop / Frame Trim</span><span id="caPrepCropVal">0%</span></label>
                            <input type="range" id="caPrepCrop" min="0" max="18" value="0">
                        </div>
                        <div class="ca-prep-ctrl">
                            <label><span>Deskew Tilt</span><span id="caPrepDeskewVal">0°</span></label>
                            <input type="range" id="caPrepDeskew" min="-15" max="15" value="0">
                        </div>
                        <div class="ca-prep-ctrl">
                            <label><span>Brightness</span><span id="caPrepBrightVal">0</span></label>
                            <input type="range" id="caPrepBright" min="-40" max="40" value="0">
                        </div>
                        <div class="ca-prep-ctrl">
                            <label><span>Contrast</span><span id="caPrepContrastVal">15</span></label>
                            <input type="range" id="caPrepContrast" min="-20" max="60" value="15">
                        </div>
                    </div>
                </div>
                <div class="ca-p4-foot">
                    <button type="button" class="ca-p4-btn ca-p4-btn--sec" id="caPrepCancelBtn">Cancel</button>
                    <button type="button" class="ca-p4-btn ca-p4-btn--pri" id="caPrepApplyBtn">
                        <i class="bi bi-check-lg"></i> <span id="caPrepApplyLabel">Apply Enhanced Image</span>
                    </button>
                </div>
            </div>
        `;
        document.body.appendChild(preprocModalEl);

        const closeFn = () => { preprocModalEl.classList.remove('is-open'); };
        preprocModalEl.querySelector('#caPrepCloseBtn').addEventListener('click', closeFn);
        preprocModalEl.querySelector('#caPrepCancelBtn').addEventListener('click', closeFn);

        preprocModalEl.querySelector('#caPrepRotLeft').addEventListener('click', () => {
            state.rot90 = (state.rot90 - 90) % 360;
            updatePreviewAndChecks();
        });
        preprocModalEl.querySelector('#caPrepRotRight').addEventListener('click', () => {
            state.rot90 = (state.rot90 + 90) % 360;
            updatePreviewAndChecks();
        });
        preprocModalEl.querySelector('#caPrepOcrBoostBtn').addEventListener('click', function () {
            state.ocrEnhance = !state.ocrEnhance;
            this.classList.toggle('is-active', state.ocrEnhance);
            this.innerHTML = state.ocrEnhance
                ? '<i class="bi bi-check-circle-fill"></i> OCR Contrast Boost: ON'
                : '<i class="bi bi-magic"></i> OCR Contrast Boost';
            updatePreviewAndChecks();
        });
        preprocModalEl.querySelector('#caPrepResetBtn').addEventListener('click', () => {
            resetControls(activeOpts && activeOpts.ocrMode);
            updatePreviewAndChecks();
        });

        const bindSlider = (id, key, valId, suffix) => {
            const inp = preprocModalEl.querySelector('#' + id);
            inp.addEventListener('input', () => {
                state[key] = parseInt(inp.value, 10) || 0;
                preprocModalEl.querySelector('#' + valId).textContent = state[key] + (suffix || '');
                updatePreviewAndChecks();
            });
        };
        bindSlider('caPrepCrop', 'cropPct', 'caPrepCropVal', '%');
        bindSlider('caPrepDeskew', 'deskew', 'caPrepDeskewVal', '°');
        bindSlider('caPrepBright', 'brightness', 'caPrepBrightVal', '');
        bindSlider('caPrepContrast', 'contrast', 'caPrepContrastVal', '');

        preprocModalEl.querySelector('#caPrepApplyBtn').addEventListener('click', () => {
            if (!sourceImg) { closeFn(); return; }
            const exportCanvas = document.createElement('canvas');
            renderToCanvas(exportCanvas, 1400);
            const q = analyzeCanvasQuality(exportCanvas, sourceFile);
            const dataUrl = exportCanvas.toDataURL('image/jpeg', 0.92);
            exportCanvas.toBlob((blob) => {
                const baseName = (sourceFile && sourceFile.name ? sourceFile.name.replace(/\.[^.]+$/, '') : 'document') + '_enhanced.jpg';
                const outFile = new File([blob], baseName, { type: 'image/jpeg', lastModified: Date.now() });
                closeFn();
                if (activeOpts && typeof activeOpts.onApply === 'function') {
                    activeOpts.onApply(outFile, dataUrl, q);
                }
            }, 'image/jpeg', 0.92);
        });

        return preprocModalEl;
    }

    function resetControls(defaultOcr) {
        state = { rot90: 0, deskew: 0, cropPct: 0, brightness: 0, contrast: defaultOcr ? 28 : 15, ocrEnhance: !!defaultOcr };
        if (!preprocModalEl) return;
        preprocModalEl.querySelector('#caPrepCrop').value = state.cropPct;
        preprocModalEl.querySelector('#caPrepCropVal').textContent = state.cropPct + '%';
        preprocModalEl.querySelector('#caPrepDeskew').value = state.deskew;
        preprocModalEl.querySelector('#caPrepDeskewVal').textContent = state.deskew + '°';
        preprocModalEl.querySelector('#caPrepBright').value = state.brightness;
        preprocModalEl.querySelector('#caPrepBrightVal').textContent = state.brightness;
        preprocModalEl.querySelector('#caPrepContrast').value = state.contrast;
        preprocModalEl.querySelector('#caPrepContrastVal').textContent = state.contrast;
        const boostBtn = preprocModalEl.querySelector('#caPrepOcrBoostBtn');
        boostBtn.innerHTML = state.ocrEnhance
            ? '<i class="bi bi-check-circle-fill"></i> OCR Contrast Boost: ON'
            : '<i class="bi bi-magic"></i> OCR Contrast Boost';
    }

    function openPreprocessor(file, opts) {
        if (!file || !file.type || !file.type.startsWith('image/')) {
            if (typeof caAlert === 'function') caAlert('Please select a valid image file (JPG, PNG, or WEBP).', 'Upload Check');
            return;
        }
        if (file.size > MAX_FILE_BYTES) {
            if (typeof caAlert === 'function') caAlert('Image file exceeds the 10 MB limit. Please choose a smaller photo.', 'Upload Check');
            return;
        }
        sourceFile = file;
        activeOpts = opts || {};
        ensureModal();
        resetControls(activeOpts.ocrMode);
        const applyLabel = preprocModalEl.querySelector('#caPrepApplyLabel');
        if (applyLabel) applyLabel.textContent = activeOpts.confirmLabel || 'Apply Enhanced Image';

        const reader = new FileReader();
        reader.onload = function (e) {
            const img = new Image();
            img.onload = function () {
                sourceImg = img;
                preprocModalEl.classList.add('is-open');
                updatePreviewAndChecks();
            };
            img.src = e.target.result;
        };
        reader.readAsDataURL(file);
    }

    function replaceInputFile(inputEl, file) {
        if (!inputEl || !file || typeof DataTransfer === 'undefined') return;
        const dt = new DataTransfer();
        dt.items.add(file);
        inputEl.files = dt.files;
    }

    // ---- Tesseract.js Loader + Philippine ID Parser ----
    function loadTesseract() {
        if (global.Tesseract) return Promise.resolve(global.Tesseract);
        return new Promise((resolve, reject) => {
            const s = document.createElement('script');
            s.src = TESSERACT_CDN;
            s.onload = () => global.Tesseract ? resolve(global.Tesseract) : reject(new Error('Tesseract unavailable'));
            s.onerror = () => reject(new Error('Could not load OCR engine. Check internet connection.'));
            document.head.appendChild(s);
        });
    }

    function normalizeDateString(raw) {
        if (!raw) return null;
        const months = {
            JAN: '01', JANUARY: '01', FEB: '02', FEBRUARY: '02', MAR: '03', MARCH: '03',
            APR: '04', APRIL: '04', MAY: '05', JUN: '06', JUNE: '06',
            JUL: '07', JULY: '07', AUG: '08', AUGUST: '08', SEP: '09', SEPT: '09', SEPTEMBER: '09',
            OCT: '10', OCTOBER: '10', NOV: '11', NOVEMBER: '11', DEC: '12', DECEMBER: '12'
        };
        let m = raw.match(/\b(19\d{2}|20[0-1]\d)[-\/](\d{1,2})[-\/](\d{1,2})\b/);
        if (m) return `${m[1]}-${m[2].padStart(2, '0')}-${m[3].padStart(2, '0')}`;

        m = raw.match(/\b(\d{1,2})[-\/](\d{1,2})[-\/](19\d{2}|20[0-1]\d)\b/);
        if (m) {
            let p1 = parseInt(m[1], 10), p2 = parseInt(m[2], 10);
            let mm = p1 > 12 ? p2 : p1;
            let dd = p1 > 12 ? p1 : p2;
            if (mm >= 1 && mm <= 12 && dd >= 1 && dd <= 31) {
                return `${m[3]}-${String(mm).padStart(2, '0')}-${String(dd).padStart(2, '0')}`;
            }
        }

        m = raw.toUpperCase().match(/\b(JANUARY|FEBRUARY|MARCH|APRIL|MAY|JUNE|JULY|AUGUST|SEPTEMBER|OCTOBER|NOVEMBER|DECEMBER|JAN|FEB|MAR|APR|JUN|JUL|AUG|SEPT|SEP|OCT|NOV|DEC)\.?\s+(\d{1,2}),?\s+(19\d{2}|20[0-1]\d)\b/);
        if (m && months[m[1]]) {
            return `${m[3]}-${months[m[1]]}-${m[2].padStart(2, '0')}`;
        }

        m = raw.toUpperCase().match(/\b(\d{1,2})\s+(JANUARY|FEBRUARY|MARCH|APRIL|MAY|JUNE|JULY|AUGUST|SEPTEMBER|OCTOBER|NOVEMBER|DECEMBER|JAN|FEB|MAR|APR|JUN|JUL|AUG|SEPT|SEP|OCT|NOV|DEC)\.?,?\s+(19\d{2}|20[0-1]\d)\b/);
        if (m && months[m[2]]) {
            return `${m[3]}-${months[m[2]]}-${m[1].padStart(2, '0')}`;
        }
        return null;
    }

    function parsePhilippineIdText(rawText) {
        const text = String(rawText || '');
        const upper = text.toUpperCase();
        const lines = text.split(/\r?\n/).map(l => l.replace(/\s+/g, ' ').trim()).filter(Boolean);

        let idType = 'Valid ID';
        if (upper.includes('PHILSYS') || upper.includes('PAMBANSANG PAGKAKAKILANLAN') || upper.includes('PHILIPPINE IDENTIFICATION')) idType = 'National ID (PhilSys)';
        else if (upper.includes('DRIVER') || upper.includes('LAND TRANSPORTATION')) idType = "Driver's License";
        else if (upper.includes('UMID') || upper.includes('MULTI-PURPOSE')) idType = 'UMID';
        else if (upper.includes('SENIOR CITIZEN') || upper.includes('OSCA')) idType = 'Senior Citizen ID';
        else if (upper.includes('DISABILITY') || upper.includes('PWD')) idType = 'PWD ID';
        else if (upper.includes('PHILHEALTH')) idType = 'PhilHealth ID';
        else if (upper.includes('POSTAL')) idType = 'Postal ID';
        else if (upper.includes('PASSPORT')) idType = 'Philippine Passport';

        let idNumber = '';
        const psnMatch = text.match(/\b\d{4}[-\s]?\d{4}[-\s]?\d{4}[-\s]?\d{4}\b/);
        const ltoMatch = text.match(/\b[A-Z]\d{2}-\d{2}-\d{6}\b/i);
        const umidMatch = text.match(/\b\d{4}-\d{7}-\d\b/);
        const genericMatch = text.match(/(?:ID\s*(?:NO\.?|#)?|CRN|PSN|PIN)[:\s]+([A-Z0-9\-]{6,22})/i);
        if (psnMatch) idNumber = psnMatch[0].replace(/\s+/g, '-');
        else if (ltoMatch) idNumber = ltoMatch[0].toUpperCase();
        else if (umidMatch) idNumber = umidMatch[0];
        else if (genericMatch) idNumber = genericMatch[1];

        let gender = '';
        if (/\bFEMALE\b|\bSEX\s*[:\/]?\s*F\b/i.test(upper)) gender = 'Female';
        else if (/\bMALE\b|\bSEX\s*[:\/]?\s*M\b/i.test(upper)) gender = 'Male';

        let birthDate = null;
        for (let i = 0; i < lines.length; i++) {
            if (/BIRTH|DOB|KAPANGANAKAN/i.test(lines[i])) {
                birthDate = normalizeDateString(lines[i]) || (lines[i + 1] ? normalizeDateString(lines[i + 1]) : null);
                if (birthDate) break;
            }
        }
        if (!birthDate) {
            birthDate = normalizeDateString(text);
        }

        let firstName = '';
        let givenName = '';
        let middleName = '';
        let lastName = '';

        function extractValueAfterColonOrNextLine(idx, labelGuardRx) {
            const line = lines[idx] || '';
            const colonIdx = line.indexOf(':');
            if (colonIdx !== -1) {
                const after = line.slice(colonIdx + 1).trim();
                if (after && !labelGuardRx.test(after)) return after;
            }
            const next = lines[idx + 1] || '';
            return (next && !labelGuardRx.test(next)) ? next : '';
        }

        const anyNameLabelRx = /\b(?:LAST\s*NAME|FIRST\s*NAME|GIVEN\s*NAME|SURNAME|APELYIDO|MGA\s*PANGALAN|PANGALAN|MIDDLE\s*NAME|GITNANG)\b/i;

        for (let i = 0; i < lines.length; i++) {
            const u = lines[i].toUpperCase();

            // Combined header row (e.g., Driver's License: "Last Name, First Name, Middle Name" or "Last Name, Given Name, Middle Name")
            if (!lastName && !firstName && /(?:LAST\s*NAME|SURNAME)/i.test(u) && /(?:FIRST\s*NAME|GIVEN\s*NAME)/i.test(u)) {
                const valLine = extractValueAfterColonOrNextLine(i, anyNameLabelRx);
                if (valLine) {
                    if (valLine.includes(',')) {
                        const parts = valLine.split(',');
                        lastName = (parts[0] || '').trim();
                        const rest = (parts[1] || '').trim().split(/\s+/).filter(Boolean);
                        if (rest.length >= 2) {
                            firstName = rest.slice(0, -1).join(' ');
                            if (!middleName) middleName = rest[rest.length - 1];
                        } else {
                            firstName = rest.join(' ');
                        }
                        if (parts[2] && !middleName) middleName = parts[2].trim();
                    }
                }
                continue;
            }

            if (!lastName && /(?:LAST\s*NAME|SURNAME|APELYIDO)/i.test(u) && !/MIDDLE|GITNANG/i.test(u)) {
                lastName = extractValueAfterColonOrNextLine(i, anyNameLabelRx);
            } else if (!firstName && /(?:FIRST\s*NAME|FIRST\s*NAMES?)/i.test(u)) {
                firstName = extractValueAfterColonOrNextLine(i, anyNameLabelRx);
            } else if (!givenName && /(?:GIVEN\s*NAME(?:\(?S\)?|\/S)?|GIVEN\s*NAMES?|MGA\s*PANGALAN|\bPANGALAN\b)/i.test(u)) {
                givenName = extractValueAfterColonOrNextLine(i, anyNameLabelRx);
            } else if (!middleName && /(?:MIDDLE\s*NAME|GITNANG\s*APELYIDO|MIDDLE\s*INITIAL)/i.test(u)) {
                middleName = extractValueAfterColonOrNextLine(i, anyNameLabelRx);
            } else if (!lastName && !firstName && !givenName && /^(?:NAME|FULL\s*NAME)\s*[:\-]/i.test(u)) {
                const full = lines[i].replace(/^(?:FULL\s*)?NAME\s*[:\-]\s*/i, '').trim();
                if (full.includes(',')) {
                    const parts = full.split(',');
                    lastName = parts[0].trim();
                    const rest = (parts[1] || '').trim().split(/\s+/).filter(Boolean);
                    if (rest.length >= 2) {
                        firstName = rest.slice(0, -1).join(' ');
                        middleName = rest[rest.length - 1];
                    } else {
                        firstName = rest.join(' ');
                    }
                } else {
                    const words = full.split(/\s+/).filter(Boolean);
                    if (words.length >= 3) {
                        firstName = words[0];
                        middleName = words.slice(1, -1).join(' ');
                        lastName = words[words.length - 1];
                    } else if (words.length === 2) {
                        firstName = words[0];
                        lastName = words[1];
                    }
                }
            }
        }

        // Clean extracted names (remove stray punctuation) and fall back to Given Name when First Name is absent
        const cleanName = s => String(s || '').replace(/[^a-zA-Z\s.\-']/g, '').replace(/\s+/g, ' ').trim();
        givenName = cleanName(givenName);
        firstName = cleanName(firstName) || givenName;
        middleName = cleanName(middleName);
        lastName = cleanName(lastName);

        let address = '';
        for (let i = 0; i < lines.length; i++) {
            if (/(?:ADDRESS|TIRAHAN|RESIDENCE)/i.test(lines[i])) {
                const after = lines[i].replace(/.*(?:ADDRESS|TIRAHAN|RESIDENCE)\s*[:\-]?\s*/i, '').trim();
                const collected = [];
                if (after.length >= 4) collected.push(after);
                if (lines[i + 1] && !/^(DATE|BIRTH|SEX|GENDER|ID|VALID)/i.test(lines[i + 1])) collected.push(lines[i + 1]);
                address = collected.join(', ');
                if (address.length >= 6) break;
            }
        }
        if (!address) {
            const addrLine = lines.find(l => /SAN SEBASTIAN|KAWIT|CAVITE|BLK|LOT|ST\.|BARANGAY/i.test(l));
            if (addrLine) address = addrLine;
        }

        return { idType, idNumber, firstName, givenName, middleName, lastName, birthDate, gender, address, rawText: text };
    }

    function scanPhilippineId(fileOrDataUrl, onProgress) {
        return loadTesseract().then(Tesseract => {
            return Tesseract.recognize(fileOrDataUrl, 'eng', {
                logger: m => {
                    if (typeof onProgress === 'function' && m && typeof m.progress === 'number') {
                        onProgress(Math.round(m.progress * 100), m.status || 'Reading ID...');
                    }
                }
            });
        }).then(result => {
            const text = result && result.data ? result.data.text : '';
            return parsePhilippineIdText(text);
        });
    }

    global.CivilAccessDocScanner = {
        checkImageFileQuick: checkImageFileQuick,
        openPreprocessor: openPreprocessor,
        replaceInputFile: replaceInputFile,
        scanPhilippineId: scanPhilippineId,
        parsePhilippineIdText: parsePhilippineIdText
    };
})(window);
