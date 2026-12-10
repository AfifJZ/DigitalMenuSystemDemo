/* ==========================================================================
   shared/format.js
   Small text helpers shared by the customer pages.
   ========================================================================== */

/** Escapes text before it is placed inside HTML. */
export function escapeHtml(value) {
    return String(value == null ? '' : value)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

/** Formats a number as a two-decimal money amount, e.g. 4.5 -> "4.50". */
export function money(amount) {
    const n = Number(amount) || 0;
    return (Math.round(n * 100) / 100).toFixed(2);
}

/** Picks the singular or plural word for a count. */
export function plural(count, one, many) {
    return count === 1 ? one : many;
}
