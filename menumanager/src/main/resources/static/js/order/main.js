/* ==========================================================================
   order/main.js
   Entry point for /order/{id}?t=... (customer preparation screen).
   Polls the order every few seconds while it is moving, and slowly
   once it is finished, cancelled or refunded.
   ========================================================================== */
import { rememberOrder } from '../shared/storage.js';
import { render } from './status-view.js';
import { setupRefundForm } from './refund-form.js';

const ACTIVE_POLL_MS = 5000;
const IDLE_POLL_MS = 30000;
const RETRY_POLL_MS = 10000;

const body = document.body;
if (body.getAttribute('data-found') === 'true') {
    const orderId = body.getAttribute('data-order-id');
    const token = body.getAttribute('data-token');
    const api = '/api/order/' + encodeURIComponent(orderId) + '?t=' + encodeURIComponent(token);
    let timer = null;

    // Lets the menu page offer "Track my order" later.
    rememberOrder(orderId, token);

    const schedule = (ms) => {
        clearTimeout(timer);
        timer = setTimeout(poll, ms);
    };

    async function poll() {
        try {
            const response = await fetch(api, { cache: 'no-store' });
            if (!response.ok) throw new Error(String(response.status));
            const stillMoving = render(await response.json());
            schedule(stillMoving ? ACTIVE_POLL_MS : IDLE_POLL_MS);
        } catch (e) {
            document.getElementById('lastUpdated').textContent = 'Connection lost. Trying again.';
            schedule(RETRY_POLL_MS);
        }
    }

    // Refresh straight away when the customer returns to the tab.
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'visible') poll();
    });

    // Drop "?payment=success" after Stripe so a refresh stays clean; keep the token.
    const params = new URLSearchParams(window.location.search);
    if (params.has('payment')) {
        params.delete('payment');
        history.replaceState(null, '', window.location.pathname + '?' + params.toString());
    }

    setupRefundForm(orderId, token, poll);
    poll();
}
