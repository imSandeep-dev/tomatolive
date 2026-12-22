package com.tomatolive.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.common.ApiException;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class WebhookController {
    record Data(@JsonProperty("order_id") Long orderId, BigDecimal amount) {}
    record Event(String id, String type, Data data) {}

    private final ProcessedEventRepository events;
    private final OrderRepository orders;
    private final JsonMapper json;
    private final byte[] secret;

    WebhookController(ProcessedEventRepository events, OrderRepository orders, JsonMapper json,
                      @Value("${app.webhook-secret}") String secret) {
        this.events = events;
        this.orders = orders;
        this.json = json;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/api/payments/webhook")
    @Transactional
    public Map<String, String> receive(
            @RequestHeader(value = "X-Signature", required = false) String header,
            @RequestBody byte[] body) throws GeneralSecurityException {
        verify(header, body);
        Event event;
        try {
            event = json.readValue(body, Event.class);
        } catch (JacksonException e) {
            throw bad("Invalid JSON");
        }
        if (event.id() == null || !"payment.succeeded".equals(event.type())
                || event.data() == null || event.data().orderId() == null
                || event.data().amount() == null) throw bad("Invalid event");

        if (events.claim(event.id()) == 0) return Map.of("status", "duplicate");

        var order = orders.lockById(event.data().orderId()).orElseThrow(OrderService::notFound);
        if (order.total.compareTo(event.data().amount()) != 0) throw bad("Amount mismatch");
        order.paid = true;
        return Map.of("status", "processed");
    }

    private void verify(String header, byte[] body) throws GeneralSecurityException {
        if (header == null || !header.matches("t=\\d{1,12},v1=[0-9a-fA-F]{64}"))
            throw bad("Invalid signature");
        String[] parts = header.split(",");
        String t = parts[0].substring(2);
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
        byte[] expected = mac.doFinal(body);
        byte[] actual = HexFormat.of().parseHex(parts[1].substring(3));
        if (!MessageDigest.isEqual(expected, actual)) throw bad("Invalid signature");
        if (Math.abs(Instant.now().getEpochSecond() - Long.parseLong(t)) > 300)
            throw bad("Stale signature");
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}