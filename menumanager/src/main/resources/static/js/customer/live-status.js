/* ==========================================================================
   customer/live-status.js
   Kitchen queue count, the "Track my order" link and payment messages
   after returning from Stripe.
   ========================================================================== */
import { plural } from '../shared/format.js';
import { readLastOrder, trackUrl } from '../shared/storage.js';
import { showToast } from './toast.js';

const QUEUE_POLL_MS = 15000;

export function startQueueCount(branchId) {
    const el = document.getElementById('liveQueueText');
    if (!el || !branchId) return;

    async function update() {
        try {
            const response = await fetch('/api/queue-count?branchId=' + encodeURIComponent(branchId), { cache: 'no-store' });
            if (!response.ok) return;
            const n = parseInt(await response.text(), 10) || 0;
            el.textContent = n + ' ' + plural(n, 'order', 'orders') + ' in the kitchen right now';
        } catch (e) {
            /* keep the last value */
        }
    }
    update();
    setInterval(update, QUEUE_POLL_MS);
}

export function showMyOrderLink() {
    const link = document.getElementById('myOrderLink');
    const last = readLastOrder();
    if (!link || !last) return;
    link.href = trackUrl(last.id, last.token);
    link.hidden = false;
}

export function showPaymentResult() {
    const result = new URLSearchParams(window.location.search).get('payment');
    if (result === 'cancelled') showToast('Payment was cancelled. Your order was not sent to the kitchen.', 'warning');
    if (result === 'failed') showToast('Payment did not go through. Please try again or pay at the counter.', 'danger');
}
