package com.example.menumanager.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.menumanager.model.Order;
import com.example.menumanager.model.OrderItem;
import com.example.menumanager.model.Organization;
import com.example.menumanager.repository.BranchRepository;
import com.example.menumanager.repository.OrderRepository;
import com.example.menumanager.repository.OrganizationRepository;
import com.example.menumanager.service.OrderService;
import com.example.menumanager.service.StripeConnectService;
import com.stripe.net.RequestOptions;
import com.stripe.Stripe;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.Event;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import com.stripe.param.checkout.SessionCreateParams;

@RestController
@RequestMapping("/api/payments/stripe")
public class PaymentController {

    @Autowired private OrderRepository orderRepo;
    @Autowired private OrderService orderService;
    @Autowired private BranchRepository branchRepo;
    @Autowired private OrganizationRepository organizationRepo;
    @Autowired private StripeConnectService stripeConnectService;

    @Value("${stripe.secretKey:}")
    private String stripeSecretKey;

    @Value("${stripe.webhookSecret:}")
    private String stripeWebhookSecret;

    @Value("${app.publicBaseUrl:http://localhost:8080}")
    private String publicBaseUrl;

    /** Stripe Checkout minimum for MYR (cards + FPX — enforced by Stripe, not removable). */
    @Value("${app.payment.stripe-min-amount-myr:2.00}")
    private double stripeMinAmountMyr;

    /**
     * Creates an order (ONLINE_PAYMENT_PENDING), then starts Stripe Checkout.
     * CARD → Stripe card only. ONLINE → Stripe FPX (Malaysian online banking).
     */
    @PostMapping("/checkout-session")
    public ResponseEntity<?> createCheckoutSession(
            @RequestBody List<Map<String, Object>> cartItems,
            @RequestParam String paymentMethod,
            @RequestParam(required = false) Long branchId,
            @RequestParam(required = false) Integer tableNumber
    ) throws StripeException {
        if (stripeSecretKey == null || stripeSecretKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "ok", false,
                    "error", "Stripe is not configured. Set stripe.secretKey in application.properties"
            ));
        }

        Order newOrder = null;
        try {
            newOrder = orderService.createOrderFromCart(cartItems, paymentMethod, branchId, tableNumber);
            double total = newOrder.getTotalAmount() != null ? newOrder.getTotalAmount() : 0.0;

            // 2) Create Stripe Checkout Session
            Stripe.apiKey = stripeSecretKey;

            long amountInSen = Math.round(total * 100.0); // RM -> sen
            if (amountInSen <= 0) {
                return rejectAndCancel(newOrder, HttpStatus.BAD_REQUEST, "Cart total must be greater than 0");
            }

            boolean isCard = "CARD".equalsIgnoreCase(paymentMethod);
            boolean isOnlineBanking = "ONLINE".equalsIgnoreCase(paymentMethod);
            if (!isCard && !isOnlineBanking) {
                return rejectAndCancel(newOrder, HttpStatus.BAD_REQUEST, "Unsupported online payment method.");
            }

            long stripeMinSen = Math.round(stripeMinAmountMyr * 100.0);
            if (amountInSen < stripeMinSen) {
                return rejectAndCancel(newOrder, HttpStatus.BAD_REQUEST, String.format(
                        "Card and online banking need at least RM %.2f. Please pay at the counter for smaller orders.",
                        stripeMinAmountMyr));
            }

            String successUrl = publicBaseUrl + "/api/payments/stripe/success?session_id={CHECKOUT_SESSION_ID}";
            String cancelUrl = publicBaseUrl + "/api/payments/stripe/cancel?orderId=" + newOrder.getId();

            SessionCreateParams.Builder sessionBuilder = SessionCreateParams.builder()
                    .setMode(SessionCreateParams.Mode.PAYMENT)
                    .setSuccessUrl(successUrl)
                    .setCancelUrl(cancelUrl)
                    // Close the checkout after 30 minutes; OrderService cancels the
                    // order shortly after, so unpaid online orders never linger.
                    .setExpiresAt(java.time.Instant.now().plusSeconds(OrderService.ONLINE_PAY_WINDOW_MINUTES * 60L).getEpochSecond())
                    .addLineItem(SessionCreateParams.LineItem.builder()
                            .setQuantity(1L)
                            .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                                    .setCurrency("myr")
                                    .setUnitAmount(amountInSen)
                                    .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                            .setName("Order #" + newOrder.getId())
                                            .build())
                                    .build())
                            .build())
                    .putMetadata("orderId", String.valueOf(newOrder.getId()))
                    .putMetadata("paymentMethod", paymentMethod.toUpperCase());

            if (isCard) {
                sessionBuilder.addPaymentMethodType(SessionCreateParams.PaymentMethodType.CARD);
            } else {
                // FPX = Malaysian online banking (Maybank, CIMB, etc.) via Stripe
                sessionBuilder.addPaymentMethodType(SessionCreateParams.PaymentMethodType.FPX);
            }

            SessionCreateParams params = sessionBuilder.build();

            String connectedAccountId = resolveStripeAccountId(branchId);
            if (stripeConnectService.isConnectEnabled()) {
                if (connectedAccountId == null) {
                    return rejectAndCancel(newOrder, HttpStatus.BAD_REQUEST,
                            "Online payment is not available here. Please pay at the counter.");
                }
            }

            Session session;
            if (connectedAccountId != null) {
                RequestOptions requestOptions = RequestOptions.builder()
                        .setStripeAccount(connectedAccountId)
                        .build();
                session = Session.create(params, requestOptions);
            } else {
                session = Session.create(params);
            }

            return ResponseEntity.ok(Map.of(
                    "ok", true,
                    "orderId", newOrder.getId(),
                    "token", newOrder.getAccessToken(),
                    "checkoutUrl", session.getUrl()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "ok", false,
                    "error", e.getMessage()
            ));
        } catch (StripeException e) {
            return rejectAndCancel(newOrder, HttpStatus.BAD_GATEWAY,
                    "Online payment could not be started. Please try again or pay at the counter.");
        } catch (Exception e) {
            return rejectAndCancel(newOrder, HttpStatus.INTERNAL_SERVER_ERROR,
                    "Online payment could not be started. Please pay at the counter.");
        }
    }

    /** Cancels an order whose online checkout could not start, then reports the error. */
    private ResponseEntity<?> rejectAndCancel(Order order, HttpStatus status, String message) {
        if (order != null) {
            orderService.updateOrderStatus(order.getId(), "CANCELLED");
        }
        return ResponseEntity.status(status).body(Map.of("ok", false, "error", message));
    }

    /**
     * Success redirect target after Stripe Checkout.
     * This verifies the session is PAID and then moves the order to KITCHEN.
     *
     * This makes local dev work even if webhooks aren't running.
     */
    @GetMapping("/success")
    public ResponseEntity<Void> stripeSuccess(@RequestParam(name = "session_id") String sessionId) throws StripeException {
        if (stripeSecretKey == null || stripeSecretKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", "/customer?payment=failed").build();
        }

        Stripe.apiKey = stripeSecretKey;
        Session session = Session.retrieve(sessionId);

        String orderIdStr = session.getMetadata() != null ? session.getMetadata().get("orderId") : null;
        boolean paid = "paid".equalsIgnoreCase(session.getPaymentStatus());

        if (orderIdStr != null && !orderIdStr.isBlank()) {
            Long orderId = Long.valueOf(orderIdStr);
            // Not "paid" yet (some bank payments confirm later): the webhook
            // finishes the job and the status page shows "waiting for payment".
            if (paid) orderService.markPaidOnline(orderId, sessionId, session.getPaymentIntent());
            String location = orderRepo.findById(orderId)
                    .filter(o -> o.getAccessToken() != null)
                    .map(o -> "/order/" + o.getId() + "?t=" + o.getAccessToken() + (paid ? "&payment=success" : ""))
                    .orElse("/customer?payment=success");
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", location).build();
        }

        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", "/customer?payment=failed")
                .build();
    }

    @GetMapping("/cancel")
    public ResponseEntity<Void> stripeCancel(@RequestParam(name = "orderId") Long orderId) {
        // Leave the order as pending; you can add cleanup later if you want.
        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", "/customer?payment=cancelled&orderId=" + orderId)
                .build();
    }

    /**
     * Stripe webhook: when payment completes, automatically push order to KITCHEN.
     * For local dev, use Stripe CLI to forward webhooks to:
     *   http://localhost:8080/api/payments/stripe/webhook
     */
    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> stripeWebhook(
            @RequestBody String payload,
            @RequestHeader(name = "Stripe-Signature", required = false) String sigHeader
    ) {
        if (stripeWebhookSecret == null || stripeWebhookSecret.isBlank()) {
            // In production you should NOT accept unsigned webhooks.
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Webhook secret not configured");
        }

        try {
            Event event = Webhook.constructEvent(payload, sigHeader, stripeWebhookSecret);

            if ("checkout.session.completed".equals(event.getType())) {
                Session session = (Session) event.getDataObjectDeserializer().getObject().orElse(null);
                if (session != null) {
                    String orderIdStr = session.getMetadata() != null ? session.getMetadata().get("orderId") : null;
                    if (orderIdStr != null && !orderIdStr.isBlank()) {
                        Long orderId = Long.valueOf(orderIdStr);
                        orderService.markPaidOnline(orderId, session.getId(), session.getPaymentIntent());
                    }
                }
            }

            return ResponseEntity.ok("ok");
        } catch (SignatureVerificationException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid signature");
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Webhook error");
        }
    }

    private String resolveStripeAccountId(Long branchId) {
        if (branchId == null) {
            return null;
        }
        return branchRepo.findById(branchId)
                .map(branch -> organizationRepo.findById(branch.getOrganization().getId()))
                .flatMap(opt -> opt.map(Organization::getStripeAccountId))
                .filter(id -> id != null && !id.isBlank())
                .orElse(null);
    }
}

