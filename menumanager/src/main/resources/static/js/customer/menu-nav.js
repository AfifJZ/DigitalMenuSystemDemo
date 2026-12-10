/* ==========================================================================
   customer/menu-nav.js
   Menu search box and the category bar that follows the scroll position.
   ========================================================================== */

export function setupSearch() {
    const input = document.getElementById('menuSearch');
    const empty = document.getElementById('searchEmpty');
    if (!input) return;

    input.addEventListener('input', () => {
        const query = input.value.trim().toLowerCase();
        let anyVisible = false;
        document.querySelectorAll('.menu-section').forEach((section) => {
            let visible = 0;
            section.querySelectorAll('.menu-item').forEach((item) => {
                const match = !query || (item.getAttribute('data-search') || '').includes(query);
                item.hidden = !match;
                if (match) visible += 1;
            });
            section.hidden = visible === 0;
            if (visible) anyVisible = true;
        });
        if (empty) empty.hidden = anyVisible;
    });
}

export function setupCategoryHighlight() {
    const links = Array.from(document.querySelectorAll('#categoryNav a'));
    if (!links.length || !('IntersectionObserver' in window)) return;
    const byId = new Map(links.map((a) => [a.getAttribute('href').slice(1), a]));

    const observer = new IntersectionObserver((entries) => {
        entries.forEach((entry) => {
            if (!entry.isIntersecting) return;
            links.forEach((a) => { a.classList.remove('active'); a.removeAttribute('aria-current'); });
            const link = byId.get(entry.target.id);
            if (!link) return;
            link.classList.add('active');
            link.setAttribute('aria-current', 'true');
            // Keep the active category visible in the scrolling bar on small screens.
            link.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        });
    }, { rootMargin: '-140px 0px -60% 0px' });

    document.querySelectorAll('.menu-section').forEach((s) => observer.observe(s));
}
