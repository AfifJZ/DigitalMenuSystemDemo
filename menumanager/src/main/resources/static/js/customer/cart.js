/* ==========================================================================
   customer/cart.js
   Basket state only: no DOM code here. Kept in sessionStorage per
   branch + table so a page reload does not lose the basket.
   The server re-checks every item and price when the order is placed.
   ========================================================================== */
import { readJson, writeJson } from '../shared/storage.js';

export const MAX_QTY = 50;

export class Cart {
    constructor(branchId, tableNumber) {
        this.key = 'cart:' + branchId + ':' + tableNumber;
        const saved = readJson(sessionStorage, this.key, []);
        this.lines = Array.isArray(saved) ? saved : [];
        this.listeners = [];
    }

    onChange(listener) {
        this.listeners.push(listener);
    }

    changed() {
        writeJson(sessionStorage, this.key, this.lines);
        this.listeners.forEach((fn) => fn(this));
    }

    isEmpty() {
        return this.lines.length === 0;
    }

    count() {
        return this.lines.reduce((sum, line) => sum + line.quantity, 0);
    }

    total() {
        return this.lines.reduce((sum, line) => sum + line.price * line.quantity, 0);
    }

    /** Adds an item; the same item with the same note is merged into one line. */
    add(item) {
        const existing = this.lines.find((l) => l.id === item.id && l.note === item.note);
        if (existing) existing.quantity = Math.min(MAX_QTY, existing.quantity + item.quantity);
        else this.lines.push({ ...item });
        this.changed();
    }

    changeQuantity(index, delta) {
        const line = this.lines[index];
        if (!line) return;
        line.quantity = Math.min(MAX_QTY, line.quantity + delta);
        if (line.quantity <= 0) this.lines.splice(index, 1);
        this.changed();
    }

    remove(index) {
        this.lines.splice(index, 1);
        this.changed();
    }

    /** Notes are saved without re-rendering, so typing is not interrupted. */
    setNote(index, note) {
        const line = this.lines[index];
        if (!line) return;
        line.note = note;
        writeJson(sessionStorage, this.key, this.lines);
    }

    clear() {
        this.lines = [];
        this.changed();
    }

    /** What the server needs: item ids, quantities and notes only. */
    toPayload() {
        return this.lines.map((l) => ({ id: l.id, quantity: l.quantity, note: l.note || '' }));
    }
}
