/* ==========================================================================
   shared/storage.js
   Safe wrappers around localStorage / sessionStorage (they throw in some
   private browsing modes) and the "last order" record used to reopen the
   order status page. See /cookies for what is stored and why.
   ========================================================================== */

const LAST_ORDER_KEY = 'lastOrder';
// Forget the order after 6 hours so the next person on a shared device
// (for example a tablet at the table) does not see it.
const LAST_ORDER_MAX_AGE_MS = 6 * 60 * 60 * 1000;

export function readJson(storage, key, fallback) {
    try {
        const raw = storage.getItem(key);
        return raw == null ? fallback : JSON.parse(raw);
    } catch (e) {
        return fallback;
    }
}

export function writeJson(storage, key, value) {
    try {
        storage.setItem(key, JSON.stringify(value));
    } catch (e) {
        /* storage full or blocked: the page still works without it */
    }
}

export function rememberOrder(id, token) {
    if (id && token) writeJson(localStorage, LAST_ORDER_KEY, { id: String(id), token: String(token), savedAt: Date.now() });
}

export function readLastOrder() {
    const last = readJson(localStorage, LAST_ORDER_KEY, null);
    if (!last || !last.id || !last.token) return null;
    if (!last.savedAt || Date.now() - last.savedAt > LAST_ORDER_MAX_AGE_MS) {
        try { localStorage.removeItem(LAST_ORDER_KEY); } catch (e) { /* ignore */ }
        return null;
    }
    return last;
}

export function trackUrl(id, token) {
    return '/order/' + encodeURIComponent(id) + '?t=' + encodeURIComponent(token);
}
