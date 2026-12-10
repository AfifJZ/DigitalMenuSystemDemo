/* ==========================================================================
   /manage/login  +  /manage/register
   Client-side check that password and confirm-password match. Uses the
   browser's own validation message so screen readers announce it.
   ========================================================================== */
(function () {
    'use strict';
    var password = document.getElementById('regPassword');
    var confirm = document.getElementById('regConfirmPassword');
    if (!password || !confirm) return;

    function check() {
        confirm.setCustomValidity(password.value === confirm.value ? '' : 'Passwords do not match.');
    }
    password.addEventListener('input', check);
    confirm.addEventListener('input', check);
})();
