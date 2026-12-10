/* ==========================================================================
   order/status-text.js
   Turns an order from the API into what the screen should say.
   No DOM code here, so the wording is easy to find and change.

   step: index into STEPS of the current step, 4 when finished,
         -1 when the order stopped (cancelled / refund).
   ========================================================================== */
import { plural } from '../shared/format.js';

export const STEPS = ['placed', 'paid', 'preparing', 'ready'];

export function describe(order) {
    const ahead = Number(order.ordersAhead) || 0;
    switch (order.status) {
        case 'UPFRONT_PAYMENT':
            return {
                step: 1, icon: 'bi-cash-coin', state: 'waiting',
                title: 'Please pay at the counter',
                sub: 'Show order number #' + order.id + ' to the staff. The kitchen starts once you have paid.',
                countdown: Number(order.secondsLeftToPay) || 0
            };
        case 'ONLINE_PAYMENT_PENDING':
            return {
                step: 1, icon: 'bi-credit-card', state: 'waiting',
                title: 'Waiting for payment confirmation',
                sub: 'This usually takes a few seconds after you pay.'
            };
        case 'KITCHEN':
            if (order.preparing) {
                return {
                    step: 2, icon: 'bi-fire', state: 'waiting',
                    title: 'Your order is being prepared',
                    sub: 'The kitchen is working on it now.'
                };
            }
            return {
                step: 2, icon: 'bi-hourglass-split', state: 'waiting',
                title: 'Paid and in the kitchen queue',
                sub: ahead === 0
                    ? 'You are next in line.'
                    : ahead + ' ' + plural(ahead, 'order', 'orders') + ' ahead of yours.'
            };
        case 'COMPLETED':
            return {
                step: 4, icon: 'bi-check-lg', state: 'done',
                title: 'Your order is ready',
                sub: order.tableNumber
                    ? 'Staff will bring it to your table, or ask you to collect it at the counter.'
                    : 'Please collect it at the counter.'
            };
        case 'REFUND_REQUESTED':
            return {
                step: -1, icon: 'bi-arrow-counterclockwise', state: 'stopped',
                title: 'Refund requested',
                sub: 'Staff are reviewing your request.'
            };
        case 'REFUNDED':
            return {
                step: -1, icon: 'bi-arrow-counterclockwise', state: 'stopped',
                title: 'Order refunded',
                sub: 'Card and online banking refunds go back to the account you paid from. How long it takes depends on your bank.'
            };
        case 'CANCELLED':
        case 'ARCHIVED':
            return {
                step: -1, icon: 'bi-x-lg', state: 'stopped',
                title: 'Order cancelled',
                sub: 'This order will not be prepared. You can place a new order from the menu.'
            };
        default:
            return { step: 0, icon: 'bi-receipt', state: 'waiting', title: 'Order received', sub: '' };
    }
}
