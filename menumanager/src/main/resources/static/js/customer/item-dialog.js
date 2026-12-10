/* ==========================================================================
   customer/item-dialog.js
   The "add to order" dialog: quantity and special instructions.
   ========================================================================== */
import { money } from '../shared/format.js';
import { MAX_QTY } from './cart.js';
import { showToast } from './toast.js';

export function setupItemDialog(cart) {
    const dialog = document.getElementById('customizeModal');
    if (!dialog) return;
    const modal = window.bootstrap.Modal.getOrCreateInstance(dialog);
    const qtyEl = document.getElementById('customizeQuantity');
    const noteEl = document.getElementById('customizeNote');
    let current = null;

    function setQuantity(next) {
        if (!current || next < 1 || next > MAX_QTY) return;
        current.quantity = next;
        qtyEl.textContent = String(next);
    }

    document.addEventListener('click', (e) => {
        const button = e.target.closest('.add-to-cart-btn');
        if (!button || button.disabled) return;
        current = {
            id: button.getAttribute('data-id'),
            name: button.getAttribute('data-name'),
            price: parseFloat(button.getAttribute('data-price')) || 0,
            quantity: 1,
            note: ''
        };
        document.getElementById('customizeItemName').textContent = current.name;
        document.getElementById('customizeItemPrice').textContent = 'RM ' + money(current.price);
        qtyEl.textContent = '1';
        noteEl.value = '';
        modal.show();
    });

    document.getElementById('qtyMinus').addEventListener('click', () => current && setQuantity(current.quantity - 1));
    document.getElementById('qtyPlus').addEventListener('click', () => current && setQuantity(current.quantity + 1));

    document.getElementById('customizeForm').addEventListener('submit', (e) => {
        e.preventDefault();
        if (!current) return;
        current.note = noteEl.value.trim();
        cart.add(current);
        modal.hide();
        showToast(current.quantity + ' x ' + current.name + ' added to your order');
    });
}
