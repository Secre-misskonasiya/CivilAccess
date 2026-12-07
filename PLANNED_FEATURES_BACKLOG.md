# CivilAccess Planned Features & Fixes Backlog

**Target Barangay:** Barangay San Sebastian, Kawit, Cavite  
**Branch:** `feat/civilaccess-enhancements`  
**Workspace Status (Phase 0 Audit):**
- **Web Repository:** Present (`Web Capstone/Capstone/demo` — Java Spring Boot, Thymeleaf, Bootstrap, Leaflet/OpenStreetMap, Supabase/PostgreSQL)
- **Mobile Repository:** **NOT PRESENT** in workspace (no React Native repository / `package.json` found)

> **Mobile Hold Rule:** All Mobile implementations (Phase 5 & mobile counterparts) are **ON HOLD – Awaiting Mobile Repo** until the React Native repository is available in the workspace.

---

## Summary Matrix of All 12 Requirements

| # | Feature / Fix | Phase | Web Status | Mobile Status |
|---|---|---|---|---|
| 1 | Fix Crime Heatmap camera movement/drift bug | Phase 1 | PLANNED | N/A (Web-specific) |
| 2 | Lock maps strictly to Barangay San Sebastian, Kawit, Cavite bounds | Phase 1 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 3 | Differentiated incident map pins with distinct category icons & legend | Phase 1 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 4 | Separate Crime selection & map layer/filter from other incident reports | Phase 1 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 5 | Evacuation Map – show user's live/current GPS location + recenter | Phase 1 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 6 | Match SOS timestamp displayed on Web to Mobile input (`Asia/Manila` / UTC sync) | Phase 2 | PLANNED | N/A (Web display/sync) |
| 7 | Make SOS more visible at notification AND persistently afterward until handled | Phase 2 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 8 | Dedicated Emergency Alert Evacuation Notifications | Phase 2 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 9 | Risk Assessment Matrix (Likelihood × Impact) for Safety Report approval priority | Phase 3 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 10 | Interactive map pin & Current Location GPS picker for address inputs | Phase 4 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 11 | Enhanced ID & document upload preprocessing (crop/deskew/contrast/quality checks) | Phase 4 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |
| 12 | OCR ID Scan to auto-populate account registration details for review | Phase 4 (Web) / Phase 5 (Mobile) | PLANNED | ON HOLD – Awaiting Mobile Repo |

---

## Phase 1: Map Fixes, Boundaries, Differentiated Pins & Crime Separation (WEB) — `PLANNED`

1. **Fix Crime Heatmap Camera Movement Bug (WEB):**
   - Locate the Crime Heatmap layer (Leaflet/heatmap plugin) in the incident/safety reports map view.
   - Fix the issue where selecting an incident report causes the heatmap canvas/layer to drift with the camera pan/zoom and then snap back.
   - Ensure the heatmap layer stays anchored to geographic coordinates (`L.heatLayer` / proper pane / `invalidateSize` / avoiding CSS transform conflicts during `flyTo`/`setView`) and does not detach during map transitions.
2. **Map Lock to Barangay San Sebastian, Kawit, Cavite (WEB):**
   - Enforce `maxBounds`, `maxBoundsViscosity: 1.0`, and sensible `minZoom`/`maxZoom` across all Leaflet maps (Incident Map, Crime Map, Evacuation Map, Address Picker Map) so users cannot pan out to the world map.
   - Center and bound strictly to Barangay San Sebastian, Kawit, Cavite (verify existing barangay bounds in codebase; approx. lat `14.4340`–`14.4550`, lng `120.8920`–`120.9120`).
3. **Differentiated Incident Map Pins with Icons (WEB):**
   - Replace generic map pins with distinct, category-specific custom icon markers (`L.divIcon` or SVG/FontAwesome/Bootstrap icons with color coding) so each incident type (e.g., Crime, Fire, Flood, Accident, Medical, Hazard/Other) is immediately distinguishable on the map and in a compact map legend.
4. **Separate Crime Selection from Other Incident Reports (WEB):**
   - Keep **Crime** selection, filtering, and map layer/toggle cleanly separated from general/other incident reports — do **not** merge Crime reports into the general incident selection or mixed list when Crime is selected (and vice versa).
5. **Evacuation Map – Show User's Current Location (WEB):**
   - Add a live/current GPS location marker (distinct blue pulsing dot + accuracy circle + "My Location / Recenter" button) on the Evacuation Map using `navigator.geolocation`.
   - Ensure `Permissions-Policy` in `SecurityConfig.java` allows `geolocation=(self)` and handle permission-denied states gracefully.

---

## Phase 2: SOS Timestamp Sync, High-Visibility SOS & Evacuation Notifications (WEB) — `PLANNED`

6. **Match SOS Timestamp to Mobile Input (WEB):**
   - Inspect the SOS entity, controller, API payload, and Thymeleaf/JS rendering for SOS Monitoring.
   - Ensure the Web dashboard displays the exact timestamp submitted from the Mobile SOS request (preserve client/request timestamp field and handle UTC vs. `Asia/Manila` `UTC+8` timezone conversion consistently without overwriting it with server render/fetch time).
7. **Make SOS More Visible at Notification AND Afterward (WEB):**
   - **At Notification:** Upgrade incoming SOS alerts from subtle toasts to a high-priority, unmistakable alert (prominent high-contrast red banner/modal, audible alert chime with mute/acknowledge control, pulsing badge).
   - **After Notification:** Keep active/unacknowledged SOS alerts persistently visible (pinned top alert bar across admin pages, highlighted pulsing row/card at the top of SOS Monitoring, active badge count in the sidebar) until explicitly acknowledged or resolved by staff.
8. **Emergency Alert Evacuation Notification (WEB):**
   - Implement/enhance dedicated **Emergency Alert Evacuation Notifications** so when an Evacuation-level emergency alert is triggered/published, residents and staff receive a distinct, high-priority evacuation notification (critical styling, clear evacuation instructions/link to the Evacuation Map, and real-time polling/push pickup).

---

## Phase 3: Risk Assessment Matrix for Safety Report Approval (WEB) — `PLANNED`

9. **Add Risk Assessment Matrix for Priority Level on Approval (WEB):**
   - In the Safety Report approval workflow (both UI modal/drawer and backend persistence), add a structured **Risk Assessment Matrix** (Likelihood × Impact/Severity grid, e.g., 3×3 or 5×5) as the formal basis for assigning the safety report's priority level (Low, Medium, High, Critical).
   - Auto-compute the resulting priority level and color badge from selected Likelihood and Impact ratings, allow the approving official to review/confirm it, and store the matrix basis (likelihood, impact, computed priority) using additive nullable fields without breaking legacy reports.

---

## Phase 4: Registration ID Scan, Document Upload Enhancement & Address Map Picker (WEB) — `PLANNED`

10. **Maps Pin & Current Location for Address Input (WEB):**
    - Add an interactive map pin selector + **"Use Current Location"** GPS button (locked to Barangay San Sebastian bounds) alongside address inputs (registration, census, profile, and/or reporting forms).
    - Support reverse-geocoding (OpenStreetMap Nominatim with fallback to coordinates + manual edit) so dropping a pin or clicking current location fills the address input cleanly.
11. **Enhanced ID & Document Upload Preprocessing for Proper Scanning (WEB):**
    - Upgrade ID and document upload inputs with image preprocessing and validation before OCR/submission:
      - Interactive frame/guide overlay or auto-crop/manual crop & rotation (deskew),
      - Contrast/brightness/grayscale enhancement for crisp text legibility,
      - Resolution, file-size, MIME-type, and blur/readability checks with clear user feedback before uploading.
12. **ID Scan for Account Registration Details (WEB):**
    - Integrate OCR-based ID scanning (e.g., Tesseract.js client-side or backend OCR pipeline) paired with the enhanced upload preprocessor from #11 so users uploading a valid Philippine ID during account registration have extracted fields (Full Name, Birthdate, Address, ID Number, etc., where readable) **auto-populated into the registration form** for user review and manual correction prior to submission.

---

## Phase 5: Mobile Parity (REACT NATIVE) — `ON HOLD – Awaiting Mobile Repo`

*(Will be executed only when the Mobile repository is present in the workspace AND Phases 1–4 are completed/approved.)*

- `ON HOLD – Awaiting Mobile Repo` Differentiated incident map pins with Ionicons/custom icons (#3)
- `ON HOLD – Awaiting Mobile Repo` Separate Crime selection from other incident reports (#4)
- `ON HOLD – Awaiting Mobile Repo` Evacuation map showing user's current GPS location (#5)
- `ON HOLD – Awaiting Mobile Repo` Risk Assessment Matrix for safety report approval (staff/admin mobile views) (#9)
- `ON HOLD – Awaiting Mobile Repo` ID Scan auto-fill for account registration (#12)
- `ON HOLD – Awaiting Mobile Repo` Enhanced ID & document upload preprocessing/framing for proper scanning (#11)
- `ON HOLD – Awaiting Mobile Repo` Map pin & current location picker for address inputs (#10)
- `ON HOLD – Awaiting Mobile Repo` Emergency Alert Evacuation Notifications (#8)
- `ON HOLD – Awaiting Mobile Repo` Map lock/bounds restricted to Barangay San Sebastian (#2)
- `ON HOLD – Awaiting Mobile Repo` High-visibility SOS notifications and persistent post-notification indicator (#7)
