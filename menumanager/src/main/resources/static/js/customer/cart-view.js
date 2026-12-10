/* ==========================================================================
   customer/cart-view.js
   Draws the basket everywhere it appears: the review dialog (mobile and
   tablet), the order panel (desktop), the bottom bar and the totals.
   ========================================================================== */
import { escapeHtml, money, plural } from '../shared/format.js';

function lineHtml(line, index, prefix) {
    const name = escapeHtml(line.name);
    const noteId = prefix + '-note-' + index;
    return ''
        + '<li>'
        +   '<div class="d-flex justify-content-between align-items-start gap-2 mb-2">'
        +     '<div>'
        +       '<p class="fw-bold mb-0">' + name + '</p>'
        +       '<p class="line-price">RM ' + money(line.price * line.quantity) + '</p>'
        +     '</div>'
        +     '<div class="qty-stepper" role="group" aria-label="Quantity of ' + name + '">'
        +       '<button type="button" data-action="dec" data-index="' + index + '" aria-label="Remove one ' + name + '"><i class="bi bi-dash-lg" aria-hidden="true"></i></button>'
        +       '<output>' + line.quantity + '</output>'
        +       '<button type="button" data-action="inc" data-index="' + index + '" aria-label="Add one more ' + name + '"><i class="bi bi-plus-lg" aria-hidden="true"></i></button>'
        +     '</div>'
        +   '</div>'
        +   '<label class="visually-hidden" for="' + noteId + '">Note for ' + name + '</label>'
        +   '<div class="input-group input-group-sm">'
        +     '<input type="text" class="form-control" id="' + noteId + '" maxlength="200" data-note-index="' + index + '"'
        +            ' placeholder="Add a note (optional)" value="' + escapeHtml(line.note) + '">'
        +     '<button type="button" class="btn btn-outline-danger" data-action="remove" data-index="' + index + '">Remove</button>'
        +   '</div>'
        + '</li>';
}

export function renderCart(cart, onlineMin) {
    document.querySelectorAll('[data-cart-list]').forEach((list) => {
        const prefix = list.getAttribute('data-cart-list');
        list.innerHTML = cart.isEmpty()
            ? '<li class="cart-empty">Your order is empty. Add a dish from the menu.</li>'
            : cart.lines.map((line, i) => lineHtml(line, i, prefix)).join('');
    });

    const total = money(cart.total());
    document.querySelectorAll('[data-cart-total]').forEach((el) => { el.textContent = total; });

    const count = cart.count();
    const countEl = document.getElementById('cartCount');
    const labelEl = document.getElementById('cartCountLabel');
    if (countEl) countEl.textContent = String(count);
    if (labelEl) labelEl.textContent = plural(count, 'item', 'items');

    const openBtn = document.getElementById('openCartBtn');
    if (openBtn) openBtn.disabled = cart.isEmpty();
    document.querySelectorAll('[data-checkout]').forEach((b) => { b.disabled = cart.isEmpty(); });

    const tooSmall = cart.total() < onlineMin;
    document.querySelectorAll('.payment-option[data-online]').forEach((b) => { b.disabled = tooSmall; });
}
