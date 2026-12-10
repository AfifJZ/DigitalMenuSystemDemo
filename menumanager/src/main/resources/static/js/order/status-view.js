/* ==========================================================================
   order/status-view.js
   Draws the status screen: indicator, title, progress steps, payment
   countdown, item list and the refund section.
   ========================================================================== */
import { escapeHtml, money } from '../shared/format.js';
import { describe } from './status-text.js';

const $ = (id) => document.getElementById(id);

let countdownTimer = null;
let lastKey = null;

function renderSteps(step) {
    const steps = $('progressSteps');
    steps.hidden = step < 0;
    steps.querySelectorAll('li').forEach((li, i) => {
        li.classList.remove('is-done', 'is-current');
        li.removeAttribute('aria-current');
        if (step < 0) return;
        if (i < step) li.classList.add('is-done');
        else if (i === step) {
            li.classList.add('is-current');
            li.setAttribute('aria-current', 'step');
        }
    });
}

function startCountdown(seconds) {
    const el = $('statusNotice');
    clearInterval(countdownTimer);
    let left = seconds;
    const tick = () => {
        if (left <= 0) {
            el.textContent = 'The time to pay has passed. If you have not paid, the order will be cancelled shortly.';
            clearInterval(countdownTimer);
            return;
        }
        const m = Math.floor(left / 60);
        const s = String(left % 60).padStart(2, '0');
        el.textContent = 'Time left to pay: ' + m + ':' + s + '. Unpaid orders are cancelled automatically.';
        left -= 1;
    };
    tick();
    countdownTimer = setInterval(tick, 1000);
}

export function showNotice(kind, text) {
    const el = $('statusNotice');
    clearInterval(countdownTimer);
    el.className = 'notice mb-3 notice-' + kind;
    el.textContent = text;
    el.hidden = false;
}

/** Renders the order. Returns true while the order is still moving. */
export function render(order) {
    const view = describe(order);
    const key = order.status + ':' + order.preparing;

    // Only touch the live region when something changed, so screen
    // readers announce real updates and not every poll.
    if (key !== lastKey) {
        $('statusTitle').textContent = view.title;
        $('statusSub').textContent = view.sub;
    } else if (order.status === 'KITCHEN' && !order.preparing) {
        $('statusSub').textContent = view.sub; // queue position can change
    }

    $('prepIcon').className = 'bi ' + view.icon;
    const indicator = $('prepIndicator');
    indicator.classList.toggle('is-done', view.state === 'done');
    indicator.classList.toggle('is-stopped', view.state === 'stopped');
    renderSteps(view.step);

    const notice = $('statusNotice');
    if (view.countdown !== undefined) {
        notice.className = 'notice mb-3 notice-warn';
        notice.hidden = false;
        if (key !== lastKey) startCountdown(view.countdown);
    } else if (key !== lastKey) {
        clearInterval(countdownTimer);
        notice.hidden = true;
    }

    $('orderLines').innerHTML = (order.items || []).map((it) => ''
        + '<li><div><span class="fw-semibold">' + escapeHtml(it.quantity) + ' x ' + escapeHtml(it.name) + '</span>'
        + (it.note ? '<div class="line-note">Note: ' + escapeHtml(it.note) + '</div>' : '')
        + '</div><span>RM ' + money(it.price * it.quantity) + '</span></li>').join('');
    $('orderTotal').textContent = money(order.totalAmount);

    $('refundBlock').hidden = !(order.status === 'KITCHEN' || order.status === 'COMPLETED');

    document.title = view.title + ' - Order #' + order.id;
    $('lastUpdated').textContent = 'Last updated '
        + new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + '.';

    lastKey = key;
    return view.state === 'waiting';
}
