/* ==========================================================================
   customer/checkout.js
   Payment choice and order submission. Counter orders go straight to the
   order status page; card / FPX orders go to Stripe Checkout first.
   ========================================================================== */
import { money } from '../shared/format.js';
import { rememberOrder, trackUrl } from '../shared/storage.js';
import { showToast } from './toast.js';

function orderUrl(method, context) {
    const params = new URLSearchParams({ paymentMethod: method });
    if (context.branchId) params.set('branchId', context.branchId);
    if (context.tableNumber) params.set('tableNumber', context.tableNumber);
    const base = method === 'COUNTER' ? '/api/order' : '/api/payments/stripe/checkout-session';
    return base + '?' + params.toString();
}

async function postOrder(url, cart) {
    const response = await fetch(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(cart.toPayload())
    });
    const data = await response.json().catch(() => ({}));
    if (!response.ok || data.ok === false) throw data;
    return data;
}

export function setupCheckout(cart, context) {
    const paymentEl = document.getElementById('paymentModal');
    if (!paymentEl) return;
    const { Modal } = window.bootstrap;
    let busy = false;

    // "Choose how to pay" from the review dialog or the desktop panel.
    document.querySelectorAll('[data-checkout]').forEach((button) => {
        button.addEventListener('click', () => {
            if (cart.isEmpty()) return;
            const cartModal = document.getElementById('cartModal');
            if (cartModal && cartModal.classList.contains('show')) Modal.getOrCreateInstance(cartModal).hide();
            Modal.getOrCreateInstance(paymentEl).show();
        });
    });

    paymentEl.addEventListener('click', async (e) => {
        const option = e.target.closest('.payment-option');
        if (!option || option.disabled || busy || cart.isEmpty()) return;
        const method = option.getAttribute('data-method');

        if (method !== 'COUNTER' && cart.total() < context.onlineMin) {
            showToast('Card and online banking need at least RM ' + money(context.onlineMin) + '. Please pay at the counter.', 'warning');
            return;
        }

        busy = true;
        option.setAttribute('aria-busy', 'true');
        paymentEl.querySelectorAll('.payment-option').forEach((b) => { b.disabled = true; });
        try {
            const data = await postOrder(orderUrl(method, context), cart);
            rememberOrder(data.orderId, data.token);
            cart.clear();
            if (method === 'COUNTER') {
                window.location.href = data.trackUrl || trackUrl(data.orderId, data.token);
            } else if (data.checkoutUrl) {
                window.location.href = data.checkoutUrl;
            } else {
                throw { error: 'Payment could not be started. Please pay at the counter.' };
            }
        } catch (err) {
            busy = false;
            option.removeAttribute('aria-busy');
            paymentEl.querySelectorAll('.payment-option').forEach((b) => { b.disabled = false; });
            cart.changed(); // re-applies the online minimum to the buttons
            showToast(err && err.error ? err.error : 'We could not send your order. Please try again or ask staff for help.', 'danger');
        }
    });
}
