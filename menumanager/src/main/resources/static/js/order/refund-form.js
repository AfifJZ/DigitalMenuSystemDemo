/* ==========================================================================
   order/refund-form.js
   "Something wrong with your order?" form on the status page.
   ========================================================================== */
import { showNotice } from './status-view.js';

export function setupRefundForm(orderId, token, onSent) {
    const form = document.getElementById('refundForm');
    if (!form) return;
    const reason = document.getElementById('refundReason');
    const button = form.querySelector('button[type="submit"]');

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        if (!reason.value.trim()) {
            reason.classList.add('is-invalid');
            reason.setAttribute('aria-invalid', 'true');
            reason.focus();
            return;
        }
        reason.classList.remove('is-invalid');
        reason.removeAttribute('aria-invalid');
        button.disabled = true;
        try {
            const response = await fetch('/api/order/' + encodeURIComponent(orderId)
                + '/refund-request?t=' + encodeURIComponent(token), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ reason: reason.value.trim() })
            });
            const data = await response.json().catch(() => ({}));
            if (!response.ok || !data.ok) throw data;
            reason.value = '';
            onSent();
        } catch (err) {
            showNotice('bad', err && err.error ? err.error : 'The request could not be sent. Please ask a member of staff.');
        } finally {
            button.disabled = false;
        }
    });
}
