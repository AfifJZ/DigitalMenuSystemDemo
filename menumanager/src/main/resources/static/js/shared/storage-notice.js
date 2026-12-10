/* ==========================================================================
   Shared script for public pages: the storage (cookie) notice.
   The notice is informational: the site only uses storage it needs to
   work, so nothing is blocked while it is shown.
   ========================================================================== */
(function () {
    'use strict';
    var KEY = 'storageNoticeSeen';
    var notice = document.getElementById('storageNotice');
    if (!notice) return;

    var seen = false;
    try { seen = localStorage.getItem(KEY) === '1'; } catch (e) { seen = false; }
    if (seen) return;

    notice.hidden = false;
    var close = document.getElementById('storageNoticeClose');
    if (close) {
        close.addEventListener('click', function () {
            try { localStorage.setItem(KEY, '1'); } catch (e) { /* storage blocked */ }
            notice.hidden = true;
        });
    }
})();
