// sidebar2.js - Resident Sidebar Functionality
if (typeof window.escapeHtml !== 'function') {
    window.escapeHtml = function (str) {
        if (str === null || str === undefined) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    };
}

function openLogoutModal() {
  const modal = document.getElementById('logoutModal');
  if (modal) modal.classList.add('open');   // CSS would handle display
}
function closeLogoutModal() {
  const modal = document.getElementById('logoutModal');
  if (modal) modal.classList.remove('open');
}

function confirmLogout() {
    localStorage.clear();
    window.location.href = '/resident-logout';
}

function toggleMobileMenu() {
    const sidebar = document.getElementById('mainSidebar');
    if (sidebar) sidebar.classList.toggle('mobile-open');
}

window.addEventListener('click', function(event) {
    const modal = document.getElementById('logoutModal');
    if (modal && event.target === modal) closeLogoutModal();
});

document.addEventListener('DOMContentLoaded', function () {
    const path = window.location.pathname;

    const menuMap = {
        '/resident/announcements':    'nav-announcements',
        '/resident/my-requests':      'nav-requests',
        '/resident/safety-reports':   'nav-safety',
        '/resident/emergency-alerts': 'nav-alerts',
        '/resident/contact':          'nav-contact',
        '/resident/facilities':       'nav-facilities'
    };

    document.querySelectorAll('.menu li').forEach(item => item.classList.remove('active'));

    for (const [route, id] of Object.entries(menuMap)) {
        if (path === route || path.startsWith(route)) {
            const el = document.getElementById(id);
            if (el) el.classList.add('active');
            break;
        }
    }
});
