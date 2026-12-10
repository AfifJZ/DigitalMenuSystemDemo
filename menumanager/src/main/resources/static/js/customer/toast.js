/* ==========================================================================
   customer/toast.js
   One status toast for short messages ("added to your order", errors).
   ========================================================================== */

export function showToast(message, variant = 'dark') {
    const toast = document.getElementById('cartToast');
    if (!toast || !window.bootstrap) return;
    toast.classList.remove('text-bg-dark', 'text-bg-warning', 'text-bg-danger');
    toast.classList.add('text-bg-' + variant);
    document.getElementById('toastMessage').textContent = message;
    window.bootstrap.Toast.getOrCreateInstance(toast).show();
}
