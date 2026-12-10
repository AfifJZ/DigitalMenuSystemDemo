package com.example.menumanager.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.menumanager.model.Branch;
import com.example.menumanager.model.Order;
import com.example.menumanager.model.OrderItem;
import com.example.menumanager.model.PublicMenu;
import com.example.menumanager.repository.BranchRepository;
import com.example.menumanager.repository.OrderItemRepository;
import com.example.menumanager.repository.OrderRepository;
import com.example.menumanager.repository.PublicMenuRepository;
import com.stripe.Stripe;
import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.param.RefundCreateParams;

@Service
public class OrderService {

    @Autowired
    private OrderRepository orderRepo;

    @Autowired
    private OrderItemRepository orderItemRepo;

    @Autowired
    private BranchRepository branchRepo;

    @Autowired
    private PublicMenuRepository publicMenuRepo;

    @Value("${stripe.secretKey:}")
    private String stripeSecretKey;

    /**
     * Statuses that represent "the customer has paid for this order",
     * regardless of where the order sits in the kitchen pipeline.
     * The dashboard counts these as revenue / best-selling / peak-hour.
     * Previously the filter was only KITCHEN + COMPLETED, which silently
     * excluded all freshly-placed orders (UPFRONT_PAYMENT for counter,
     * ONLINE_PAYMENT_PENDING for online) — so a brand-new order never
     * showed up on the dashboard until staff manually pressed the
     * "Confirm Paid & Send to Kitchen" button on the billing page.
     */
    private static final java.util.Set<String> PAID_STATUSES = java.util.Set.of(
            "UPFRONT_PAYMENT", "ONLINE_PAYMENT_PENDING", "KITCHEN", "COMPLETED"
    );

    /**
     * Cancel counter-payment orders if not confirmed within 3 minutes.
     * Runs every 30 seconds. Only touches Order fields — no items
     * collection, so no risk of triggering the old eager-join 500.
     */
    @Scheduled(fixedDelay = 30_000)
    @Transactional
    public void autoCancelUnpaidCounterOrders() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(COUNTER_PAY_WINDOW_MINUTES);

        List<Order> unpaid = orderRepo.findAll().stream()
                .filter(o -> "UPFRONT_PAYMENT".equals(o.getStatus()))
                .filter(o -> o.getOrderTime() != null && o.getOrderTime().isBefore(cutoff))
                .toList();

        for (Order order : unpaid) {
            order.setStatus("CANCELLED");
            String note = order.getStaffNote();
            if (note == null || note.isBlank()) {
                order.setStaffNote("Auto-cancelled: not paid at counter within " + COUNTER_PAY_WINDOW_MINUTES + " minutes.");
            } else if (!note.contains("Auto-cancelled")) {
                order.setStaffNote(note + " | Auto-cancelled: not paid at counter within " + COUNTER_PAY_WINDOW_MINUTES + " minutes.");
            }
            orderRepo.save(order);
        }

        // Online checkouts expire at Stripe after ONLINE_PAY_WINDOW_MINUTES;
        // cancel the matching orders a little later so they do not linger.
        LocalDateTime onlineCutoff = LocalDateTime.now().minusMinutes(ONLINE_PAY_WINDOW_MINUTES + 5L);
        orderRepo.findByStatus("ONLINE_PAYMENT_PENDING", Sort.unsorted()).stream()
                .filter(o -> o.getOrderTime() != null && o.getOrderTime().isBefore(onlineCutoff))
                .forEach(o -> {
                    o.setStatus("CANCELLED");
                    o.setStaffNote("Auto-cancelled: online payment not completed.");
                    orderRepo.save(o);
                });
    }

    /** Minutes a Stripe Checkout session stays open (Stripe minimum is 30). */
    public static final int ONLINE_PAY_WINDOW_MINUTES = 30;

    /** Minutes a counter order may stay unpaid before it is auto-cancelled. */
    public static final int COUNTER_PAY_WINDOW_MINUTES = 3;
    private static final int MAX_QUANTITY_PER_LINE = 50;
    private static final int MAX_NOTE_LENGTH = 200;
    private static final java.security.SecureRandom TOKEN_RANDOM = new java.security.SecureRandom();

    /**
     * Creates an order from the customer's cart.
     *
     * <p>The cart only tells us WHICH menu items and how many. Names and
     * prices always come from the database, never from the browser, so a
     * customer cannot change what they pay by editing the request.
     * Table 0 is the branch's counter QR code.
     */
    @Transactional
    public Order createOrderFromCart(List<Map<String, Object>> cartItems, String paymentMethod,
                                     Long branchId, Integer tableNumber) {
        if (branchId == null || tableNumber == null) {
            throw new IllegalArgumentException("Please scan the QR code on your table to order.");
        }
        Branch branch = branchRepo.findById(branchId).orElse(null);
        if (branch == null || !branch.isSetupComplete()
                || tableNumber < 0 || tableNumber > branch.getTableCount()) {
            throw new IllegalArgumentException("Invalid branch or table number. Please scan the QR code again.");
        }
        if (cartItems == null || cartItems.isEmpty()) {
            throw new IllegalArgumentException("Your cart is empty.");
        }

        Order newOrder = new Order();
        newOrder.setOrderTime(LocalDateTime.now());
        newOrder.setStatus("COUNTER".equals(paymentMethod) ? "UPFRONT_PAYMENT" : "ONLINE_PAYMENT_PENDING");
        newOrder.setBranchId(branchId);
        newOrder.setTableNumber(tableNumber);
        newOrder.setAccessToken(newAccessToken());

        // Save the Order first so it has an ID, then save each item
        // with order_id pointing back to it. The old @OneToMany is gone.
        double total = 0.0;
        List<OrderItem> items = new ArrayList<>();
        for (Map<String, Object> cartItem : cartItems) {
            Long menuId = parseLong(cartItem.get("id"));
            int quantity = parseQuantity(cartItem.get("quantity"));
            PublicMenu menuItem = menuId == null ? null : publicMenuRepo.findById(menuId).orElse(null);
            if (menuItem == null || !branchId.equals(menuItem.getBranchId())) {
                throw new IllegalArgumentException("An item in your cart is no longer on the menu. Please refresh the page.");
            }
            if (!"AVAILABLE".equals(menuItem.getStatus())) {
                throw new IllegalArgumentException(menuItem.getName() + " is not available right now. Please remove it from your cart.");
            }
            double unitPrice = menuItem.getPrice() == null ? 0.0 : menuItem.getPrice();

            OrderItem item = new OrderItem();
            item.setName(menuItem.getName());
            item.setPrice(unitPrice);
            item.setQuantity(quantity);
            Object rawNote = cartItem.get("note");
            if (rawNote != null && !rawNote.toString().isBlank()) {
                String note = rawNote.toString().trim();
                item.setNote(note.length() > MAX_NOTE_LENGTH ? note.substring(0, MAX_NOTE_LENGTH) : note);
            }
            total += unitPrice * quantity;
            items.add(item);
        }
        newOrder.setTotalAmount(Math.round(total * 100.0) / 100.0);
        Order saved = orderRepo.save(newOrder);

        for (OrderItem item : items) {
            item.setOrderId(saved.getId());
        }
        orderItemRepo.saveAll(items);

        return saved;
    }

    private static String newAccessToken() {
        byte[] bytes = new byte[24];
        TOKEN_RANDOM.nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static Long parseLong(Object raw) {
        if (raw == null) return null;
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseQuantity(Object raw) {
        int quantity;
        try {
            quantity = raw == null ? 0 : (int) Double.parseDouble(raw.toString().trim());
        } catch (NumberFormatException e) {
            quantity = 0;
        }
        if (quantity < 1 || quantity > MAX_QUANTITY_PER_LINE) {
            throw new IllegalArgumentException("Quantity must be between 1 and " + MAX_QUANTITY_PER_LINE + ".");
        }
        return quantity;
    }

    // ------------------------------------------------------------------
    // Customer order tracking
    // ------------------------------------------------------------------

    /**
     * Returns the order only when the token matches. Orders created before
     * tokens existed have none and cannot be opened from the public page.
     */
    public java.util.Optional<Order> findTrackedOrder(Long orderId, String token) {
        if (orderId == null || token == null || token.isBlank()) {
            return java.util.Optional.empty();
        }
        return orderRepo.findById(orderId).filter(order -> order.getAccessToken() != null
                && java.security.MessageDigest.isEqual(
                        order.getAccessToken().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /**
     * Number of kitchen orders in the same branch that were placed before
     * this one and are not yet ready. Zero when the order is not queued.
     */
    public long ordersAheadInKitchen(Order order) {
        if (order == null || !"KITCHEN".equals(order.getStatus()) || order.getOrderTime() == null) {
            return 0;
        }
        return orderRepo.findByStatus("KITCHEN", Sort.by(Sort.Direction.ASC, "orderTime")).stream()
                .filter(o -> Objects.equals(o.getBranchId(), order.getBranchId()))
                .filter(o -> !o.getId().equals(order.getId()))
                .filter(o -> o.getOrderTime() != null && o.getOrderTime().isBefore(order.getOrderTime()))
                .count();
    }

    /** Kitchen pressed "Start preparing". The order stays in KITCHEN status. */
    public void startPreparing(Long orderId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if ("KITCHEN".equals(order.getStatus()) && order.getPreparingAt() == null) {
                order.setPreparingAt(LocalDateTime.now());
                orderRepo.save(order);
            }
        });
    }

    /** Kitchen marked the order ready for pickup or serving. */
    public void markReady(Long orderId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (!"KITCHEN".equals(order.getStatus())) return;
            LocalDateTime now = LocalDateTime.now();
            if (order.getPreparingAt() == null) order.setPreparingAt(now);
            order.setCompletedAt(now);
            order.setStatus("COMPLETED");
            orderRepo.save(order);
        });
    }

    /**
     * Records a confirmed Stripe payment and sends the order to the kitchen.
     * Called by both the success redirect and the webhook, so it only moves
     * an order that is still waiting for payment. A late webhook can then
     * never pull a finished order back into the kitchen queue.
     */
    @Transactional
    public void markPaidOnline(Long orderId, String sessionId, String paymentIntentId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (order.getStripeSessionId() == null) order.setStripeSessionId(sessionId);
            if (order.getStripePaymentIntentId() == null) order.setStripePaymentIntentId(paymentIntentId);
            if (order.getPaidAt() == null) order.setPaidAt(LocalDateTime.now());
            if ("ONLINE_PAYMENT_PENDING".equals(order.getStatus())) {
                order.setStatus("KITCHEN");
            } else if ("CANCELLED".equals(order.getStatus()) || "ARCHIVED".equals(order.getStatus())) {
                // Paid after the order was cancelled (for example a late
                // Stripe payment). Put it in front of staff to refund.
                order.setStatus("REFUND_REQUESTED");
                order.setStaffNote("Paid online after the order was cancelled. Please refund.");
            }
            orderRepo.save(order);
        });
    }

    /**
     * Customer asks for a refund from the tracking page. Only paid orders
     * that have not already been refunded or cancelled qualify.
     */
    public boolean requestRefund(Order order, String reason) {
        if (order == null || !List.of("KITCHEN", "COMPLETED").contains(order.getStatus())) {
            return false;
        }
        String clean = reason == null ? "" : reason.trim();
        if (clean.isEmpty()) clean = "Customer requested refund";
        if (clean.length() > MAX_NOTE_LENGTH) clean = clean.substring(0, MAX_NOTE_LENGTH);
        order.setStatus("REFUND_REQUESTED");
        order.setStaffNote(clean);
        orderRepo.save(order);
        return true;
    }

    /**
     * Kitchen cancels an order it cannot make. An order already paid online
     * is refunded through Stripe instead, so the customer is never left
     * charged for a cancelled order.
     */
    public void cancelFromKitchen(Long orderId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (!"KITCHEN".equals(order.getStatus())) return;
            if (order.getStripePaymentIntentId() != null && !order.getStripePaymentIntentId().isBlank()) {
                refundOrder(orderId, "Cancelled by kitchen");
                return;
            }
            order.setStatus("CANCELLED");
            orderRepo.save(order);
        });
    }

    /** Hides a cancelled order from the kitchen board. */
    public void dismissCancelled(Long orderId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (!"CANCELLED".equals(order.getStatus())) return;
            order.setStatus("ARCHIVED");
            orderRepo.save(order);
        });
    }

    /** Staff approved a customer's refund request. */
    public void approveRefund(Long orderId) {
        orderRepo.findById(orderId)
                .filter(order -> "REFUND_REQUESTED".equals(order.getStatus()))
                .ifPresent(order -> refundOrder(orderId, null));
    }

    /** Staff denied a refund: put the order back where it was. */
    public void denyRefund(Long orderId) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (!"REFUND_REQUESTED".equals(order.getStatus())) return;
            order.setStatus(order.getCompletedAt() != null ? "COMPLETED" : "KITCHEN");
            orderRepo.save(order);
        });
    }

    /**
     * Orders of one branch that are waiting for payment, filling in the
     * total when it is missing. No branch means no orders: billing is
     * always scoped to the signed-in branch.
     */
    public List<Order> getOrdersForBilling(Long branchId) {
        if (branchId == null) {
            return List.of();
        }
        List<Order> billingOrders = orderRepo.findAll(Sort.by(Sort.Direction.ASC, "orderTime")).stream()
                .filter(o -> "PAYMENT".equals(o.getStatus()) || "UPFRONT_PAYMENT".equals(o.getStatus()))
                .filter(o -> branchId.equals(o.getBranchId()))
                .collect(Collectors.toList());

        for (Order order : billingOrders) {
            if (order.getTotalAmount() == null) {
                List<OrderItem> items = orderItemRepo.findByOrderId(order.getId());
                double calculatedTotal = items.stream()
                        .mapToDouble(item -> item.getPrice() * item.getQuantity())
                        .sum();
                order.setTotalAmount(calculatedTotal);
                orderRepo.save(order);
            }
        }
        return billingOrders;
    }

    /**
     * Paid (in kitchen or completed) and refunded orders of the given
     * branches placed within the period, newest first. This is the order
     * list behind the Billing history tab, the dashboard and the CSV
     * exports. An empty branch list returns no orders, so a caller can
     * never get every organization's orders by passing nothing.
     */
    public List<Order> getPaidOrderHistory(java.util.Collection<Long> branchIds, DashboardPeriod period) {
        if (branchIds == null || branchIds.isEmpty()) {
            return List.of();
        }
        DateRange range = dateRange(period);
        return orderRepo.findAll(Sort.by(Sort.Direction.DESC, "orderTime")).stream()
                .filter(o -> o.getOrderTime() != null)
                .filter(o -> !o.getOrderTime().isBefore(range.start()) && !o.getOrderTime().isAfter(range.end()))
                .filter(o -> List.of("KITCHEN", "COMPLETED", "REFUNDED").contains(o.getStatus()))
                .filter(o -> o.getBranchId() != null && branchIds.contains(o.getBranchId()))
                .toList();
    }

    public double sumRevenueExcludingRefunds(List<Order> orders) {
        return orders.stream()
                .filter(o -> !"REFUNDED".equals(o.getStatus()))
                .mapToDouble(o -> o.getTotalAmount() == null ? 0.0 : o.getTotalAmount())
                .sum();
    }

    public Map<String, Double> getDailyRevenue() {
        List<Order> completedOrders = orderRepo.findByStatus("COMPLETED", Sort.by(Sort.Direction.ASC, "orderTime"));
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        return completedOrders.stream().collect(Collectors.groupingBy(
                order -> order.getOrderTime().format(dtf),
                LinkedHashMap::new,
                Collectors.summingDouble(Order::getTotalAmount)
        ));
    }

    public enum DashboardPeriod {
        DAILY,
        WEEKLY,
        MONTHLY;

        public static DashboardPeriod fromParam(String raw) {
            if (raw == null) return DAILY;
            return switch (raw.toLowerCase()) {
                case "weekly" -> WEEKLY;
                case "monthly" -> MONTHLY;
                default -> DAILY;
            };
        }
    }

    public record DashboardStats(
            Map<String, Double> revenueByDate,
            Map<String, Long> bestSellingCategories,
            Map<String, Long> peakHours
    ) {}

    public DashboardStats getDashboardStats(DashboardPeriod period) {
        return getDashboardStats(period, null);
    }

    public DashboardStats getDashboardStats(DashboardPeriod period, Long branchId) {
        DateRange range = dateRange(period);

        List<Order> paidOrders = orderRepo.findAll(Sort.by(Sort.Direction.ASC, "orderTime")).stream()
                .filter(o -> o.getOrderTime() != null)
                .filter(o -> PAID_STATUSES.contains(o.getStatus()))
                .filter(o -> !Objects.equals(o.getStatus(), "REFUNDED"))
                .filter(o -> branchId == null || branchId.equals(o.getBranchId()))
                .filter(o -> !o.getOrderTime().isBefore(range.start))
                .filter(o -> !o.getOrderTime().isAfter(range.end))
                .toList();

        return buildDashboardStats(paidOrders, branchId, null);
    }

    public DashboardStats getDashboardStatsForOrganization(Long organizationId, DashboardPeriod period) {
        DateRange range = dateRange(period);

        List<Branch> branches = branchRepo.findByOrganizationIdOrderByNameAsc(organizationId);
        List<Long> branchIds = branches.stream().map(Branch::getId).toList();

        List<Order> paidOrders = orderRepo.findAll(Sort.by(Sort.Direction.ASC, "orderTime")).stream()
                .filter(o -> o.getOrderTime() != null)
                .filter(o -> PAID_STATUSES.contains(o.getStatus()))
                .filter(o -> !Objects.equals(o.getStatus(), "REFUNDED"))
                .filter(o -> o.getBranchId() == null || branchIds.contains(o.getBranchId()))
                .filter(o -> !o.getOrderTime().isBefore(range.start))
                .filter(o -> !o.getOrderTime().isAfter(range.end))
                .toList();

        return buildDashboardStats(paidOrders, null, branchIds);
    }

    /**
     * Public wrapper around the private {@link #buildDashboardStats}
     * so that the dashboard controller can build the chart payload
     * directly from a list of orders it already fetched (e.g. via
     * {@link #getPaidOrderHistory}, which is the SAME query the
     * Billing & History page uses). This guarantees the dashboard
     * shows exactly the orders the Billing page shows.
     */
    public DashboardStats buildDashboardStatsFromOrders(
            List<Order> paidOrders, Long branchId, List<Long> organizationBranchIds) {
        return buildDashboardStats(paidOrders, branchId, organizationBranchIds);
    }

    private DashboardStats buildDashboardStats(List<Order> paidOrders, Long branchId, List<Long> organizationBranchIds) {
        // Revenue grouped by date
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        Map<String, Double> revenueByDate = paidOrders.stream()
                .collect(Collectors.groupingBy(
                        o -> o.getOrderTime().format(dtf),
                        java.util.TreeMap::new, // yyyy-MM-dd keys: oldest day first, whatever the input order
                        Collectors.summingDouble(o -> o.getTotalAmount() == null ? 0.0 : o.getTotalAmount())
                ));

        Map<String, String> nameToCategory = buildNameToCategoryMap(branchId, organizationBranchIds);

        // Load items per order with the new explicit query (was order.getItems())
        Map<Long, List<OrderItem>> itemsByOrder = new HashMap<>();
        for (Order order : paidOrders) {
            itemsByOrder.computeIfAbsent(order.getId(), id -> orderItemRepo.findByOrderId(id));
        }

        Map<String, Long> categoryCounts = new HashMap<>();
        for (Order order : paidOrders) {
            List<OrderItem> items = itemsByOrder.getOrDefault(order.getId(), List.of());
            for (OrderItem item : items) {
                if (item == null || item.getName() == null) continue;
                long qty = item.getQuantity() == null ? 0L : item.getQuantity();
                String key = item.getName().trim().toLowerCase();
                String category = nameToCategory.getOrDefault(key, "Others");
                categoryCounts.merge(category, qty, Long::sum);
            }
        }

        Map<String, Long> bestSellingCategories = categoryCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(8)
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (a, b) -> a,
                        LinkedHashMap::new
                ));

        Map<Integer, Long> hourCounts = paidOrders.stream()
                .collect(Collectors.groupingBy(o -> o.getOrderTime().getHour(), Collectors.counting()));

        Map<String, Long> peakHours = new LinkedHashMap<>();
        for (int h = 0; h < 24; h++) {
            String label = String.format("%02d:00", h);
            peakHours.put(label, hourCounts.getOrDefault(h, 0L));
        }

        return new DashboardStats(revenueByDate, bestSellingCategories, peakHours);
    }

    private Map<String, String> buildNameToCategoryMap(Long branchId, List<Long> organizationBranchIds) {
        List<PublicMenu> menus;
        if (branchId != null) {
            menus = publicMenuRepo.findByBranchIdOrderByCategoryAscNameAsc(branchId);
        } else if (organizationBranchIds != null && !organizationBranchIds.isEmpty()) {
            menus = organizationBranchIds.stream()
                    .flatMap(id -> publicMenuRepo.findByBranchIdOrderByCategoryAscNameAsc(id).stream())
                    .toList();
        } else {
            menus = publicMenuRepo.findAll();
        }
        return menus.stream()
                .filter(m -> m.getName() != null)
                .collect(Collectors.toMap(
                        m -> m.getName().trim().toLowerCase(),
                        m -> (m.getCategory() == null || m.getCategory().isBlank()) ? "Others" : m.getCategory(),
                        (a, b) -> a
                ));
    }

    private record DateRange(LocalDateTime start, LocalDateTime end) {}

    private DateRange dateRange(DashboardPeriod period) {
        LocalDate today = LocalDate.now();
        return switch (period) {
            case DAILY -> new DateRange(
                    today.atStartOfDay(),
                    today.atTime(LocalTime.MAX)
            );
            case WEEKLY -> {
                LocalDate start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                yield new DateRange(start.atStartOfDay(), today.atTime(LocalTime.MAX));
            }
            case MONTHLY -> {
                LocalDate start = today.withDayOfMonth(1);
                yield new DateRange(start.atStartOfDay(), today.atTime(LocalTime.MAX));
            }
        };
    }

    public boolean orderBelongsToBranch(Long orderId, Long branchId) {
        if (branchId == null || orderId == null) {
            return false;
        }
        return orderRepo.findById(orderId)
                .map(order -> branchId.equals(order.getBranchId()))
                .orElse(false);
    }

    public void updateOrderStatus(Long orderId, String newStatus) {
        orderRepo.findById(orderId).ifPresent(order -> {
            order.setStatus(newStatus);
            orderRepo.save(order);
        });
    }

    public void finalizeOrder(Long orderId, Double finalPrice, String staffNote) {
        orderRepo.findById(orderId).ifPresent(order -> {
            order.setStatus("COMPLETED");
            if (order.getCompletedAt() == null) order.setCompletedAt(LocalDateTime.now());
            order.setTotalAmount(finalPrice);
            order.setStaffNote(staffNote);
            orderRepo.save(order);
        });
    }

    public void refundOrder(Long orderId, String staffNote) {
        orderRepo.findById(orderId).ifPresent(order -> {
            if (staffNote != null && !staffNote.isBlank()) {
                order.setStaffNote(staffNote);
            }

            String paymentIntentId = order.getStripePaymentIntentId();
            if (paymentIntentId != null && !paymentIntentId.isBlank()) {
                if (stripeSecretKey == null || stripeSecretKey.isBlank()) {
                    order.setStaffNote((order.getStaffNote() == null ? "" : order.getStaffNote() + " | ") + "Stripe not configured");
                    orderRepo.save(order);
                    return;
                }
                try {
                    Stripe.apiKey = stripeSecretKey;
                    RefundCreateParams params = RefundCreateParams.builder()
                            .setPaymentIntent(paymentIntentId)
                            .build();
                    Refund refund = Refund.create(params);
                    order.setRefundedAt(LocalDateTime.now());
                    order.setStatus("REFUNDED");
                    order.setStaffNote((order.getStaffNote() == null ? "" : order.getStaffNote()) + " (Stripe refund: " + refund.getId() + ")");
                    orderRepo.save(order);
                } catch (StripeException e) {
                    order.setStaffNote((order.getStaffNote() == null ? "" : order.getStaffNote() + " | ") + "Stripe refund failed: " + e.getMessage());
                    orderRepo.save(order);
                }
                return;
            }

            order.setRefundedAt(LocalDateTime.now());
            order.setStatus("REFUNDED");
            orderRepo.save(order);
        });
    }
}
