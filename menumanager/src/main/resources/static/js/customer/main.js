/* ==========================================================================
   customer/main.js
   Entry point for /customer. Reads the branch / table context that
   Thymeleaf writes on <body> and wires the feature modules together.
   ========================================================================== */
import { Cart } from './cart.js';
import { renderCart } from './cart-view.js';
import { setupItemDialog } from './item-dialog.js';
import { setupCheckout } from './checkout.js';
import { setupSearch, setupCategoryHighlight } from './menu-nav.js';
import { startQueueCount, showMyOrderLink, showPaymentResult } from './live-status.js';

const body = document.body;
const context = {
    branchId: body.getAttribute('data-branch-id') || '',
    tableNumber: body.getAttribute('data-table-number') || '',
    onlineMin: parseFloat(body.getAttribute('data-online-min')) || 2
};

const cart = new Cart(context.branchId, context.tableNumber);
cart.onChange(() => renderCart(cart, context.onlineMin));

// Quantity, remove and note controls inside any basket list.
document.addEventListener('click', (e) => {
    const control = e.target.closest('[data-cart-list] [data-action]');
    if (!control) return;
    const index = parseInt(control.getAttribute('data-index'), 10);
    const action = control.getAttribute('data-action');
    if (action === 'inc') cart.changeQuantity(index, 1);
    if (action === 'dec') cart.changeQuantity(index, -1);
    if (action === 'remove') cart.remove(index);
});

document.addEventListener('change', (e) => {
    if (!e.target.matches('[data-note-index]')) return;
    const index = parseInt(e.target.getAttribute('data-note-index'), 10);
    cart.setNote(index, e.target.value.trim());
    renderCart(cart, context.onlineMin); // keep the modal and desktop panel in step
});

renderCart(cart, context.onlineMin);
setupItemDialog(cart);
setupCheckout(cart, context);
setupSearch();
setupCategoryHighlight();
startQueueCount(context.branchId);
showMyOrderLink();
showPaymentResult();
