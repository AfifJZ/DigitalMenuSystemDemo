/* ==========================================================================
   /manage
   Chart.js initialisation for the dashboard. The three datasets
   (revenue, best categories, peak hours) are read from a JSON literal
   embedded in the page by Thymeleaf.

   The template renders:
     <script id="dashboard-data" type="application/json">
       { "chartLabels": [...], "chartData": [...],
         "bestCategoryLabels": [...], "bestCategoryData": [...],
         "peakHourLabels": [...], "peakHourData": [...] }
     </script>

   Each chart has one series, so there is no legend: the card title says
   what is plotted. All three use the same amber series colour; text,
   ticks and gridlines stay in the neutral text and line tokens.
   ========================================================================== */
(function () {
    if (typeof Chart === 'undefined') return;

    const dataEl = document.getElementById('dashboard-data');
    const data = dataEl ? JSON.parse(dataEl.textContent) : {};

    const SERIES = '#b45309';          // --accent
    const SERIES_WASH = 'rgba(180, 83, 9, 0.10)';
    const INK = '#1c1917';             // --ink
    const MUTED = '#57534e';           // --muted
    const GRID = '#efebe4';            // one step off the white card surface

    Chart.defaults.font.family = getComputedStyle(document.body).fontFamily;
    Chart.defaults.font.size = 12;
    Chart.defaults.color = MUTED;
    Chart.defaults.animation = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? false : Chart.defaults.animation;

    const tooltip = {
        backgroundColor: INK,
        titleColor: '#fff',
        bodyColor: '#fff',
        padding: 10,
        cornerRadius: 6,
        displayColors: false
    };

    function axes(yTickFormat) {
        return {
            x: {
                grid: { display: false },
                border: { color: GRID },
                ticks: { color: MUTED, maxRotation: 0, autoSkip: true }
            },
            y: {
                beginAtZero: true,
                grid: { color: GRID },
                border: { display: false },
                ticks: { color: MUTED, precision: 0, callback: yTickFormat }
            }
        };
    }

    // Bars: capped thickness, 4px rounded top, square at the baseline.
    function barDataset(label, values) {
        return {
            label: label,
            data: values,
            backgroundColor: SERIES,
            hoverBackgroundColor: '#92400e',
            borderRadius: { topLeft: 4, topRight: 4 },
            borderSkipped: 'bottom',
            maxBarThickness: 24
        };
    }

    // A dataset counts as empty when it has no labels or every value is
    // zero (the hour series always has 24 slots, even with no orders).
    function hasData(labels, values) {
        return Array.isArray(labels) && labels.length > 0
            && Array.isArray(values) && values.some(function (v) { return Number(v) > 0; });
    }

    function showEmpty(canvas, icon, text) {
        const box = canvas.closest('.chart-box') || canvas;
        box.outerHTML =
            '<div class="empty-panel">'
            + '<i class="bi ' + icon + ' empty-icon" aria-hidden="true"></i>'
            + '<p class="mb-0">' + text + '</p></div>';
    }

    // --- Revenue chart -------------------------------------------------------
    const revenueCanvas = document.getElementById('revenueChart');
    if (revenueCanvas) {
        if (!hasData(data.chartLabels, data.chartData)) {
            showEmpty(revenueCanvas, 'bi-graph-up', 'No revenue yet for this period.');
        } else {
            new Chart(revenueCanvas.getContext('2d'), {
                type: 'bar',
                data: {
                    labels: data.chartLabels,
                    datasets: [barDataset('Revenue (RM)', data.chartData)]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    plugins: {
                        legend: { display: false },
                        tooltip: Object.assign({}, tooltip, {
                            callbacks: {
                                label: function (ctx) { return 'RM ' + ctx.parsed.y.toFixed(2); }
                            }
                        })
                    },
                    scales: axes(function (value) { return 'RM ' + Number(value).toLocaleString(); })
                }
            });
        }
    }

    // --- Best-selling categories --------------------------------------------
    const bestCanvas = document.getElementById('bestCategoryChart');
    if (bestCanvas) {
        if (!hasData(data.bestCategoryLabels, data.bestCategoryData)) {
            showEmpty(bestCanvas, 'bi-bag', 'No sales yet for this period.');
        } else {
            new Chart(bestCanvas.getContext('2d'), {
                type: 'bar',
                data: {
                    labels: data.bestCategoryLabels,
                    datasets: [barDataset('Items sold', data.bestCategoryData)]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    plugins: {
                        legend: { display: false },
                        tooltip: Object.assign({}, tooltip, {
                            callbacks: {
                                label: function (ctx) { return ctx.parsed.y + ' sold'; }
                            }
                        })
                    },
                    scales: axes()
                }
            });
        }
    }

    // --- Peak hours --------------------------------------------------------
    const peakCanvas = document.getElementById('peakHourChart');
    if (peakCanvas) {
        if (!hasData(data.peakHourLabels, data.peakHourData)) {
            showEmpty(peakCanvas, 'bi-clock', 'No orders yet for this period.');
        } else {
            new Chart(peakCanvas.getContext('2d'), {
                type: 'line',
                data: {
                    labels: data.peakHourLabels,
                    datasets: [{
                        label: 'Orders',
                        data: data.peakHourData,
                        borderColor: SERIES,
                        backgroundColor: SERIES_WASH,
                        borderWidth: 2,
                        fill: true,
                        tension: 0.25,
                        pointRadius: 4,
                        pointHoverRadius: 6,
                        pointBackgroundColor: SERIES,
                        pointBorderColor: '#fff',
                        pointBorderWidth: 2
                    }]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    interaction: { mode: 'index', intersect: false },
                    plugins: {
                        legend: { display: false },
                        tooltip: Object.assign({}, tooltip, {
                            callbacks: {
                                label: function (ctx) {
                                    return ctx.parsed.y === 1 ? '1 order' : ctx.parsed.y + ' orders';
                                }
                            }
                        })
                    },
                    scales: axes()
                }
            });
        }
    }
})();
