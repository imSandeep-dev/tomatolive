package com.tomatolive.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.common.ApiException;
import com.tomatolive.order.*;
import com.tomatolive.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class SupportController {
    private static final Logger log = LoggerFactory.getLogger(SupportController.class);
    record Ask(@JsonAlias({"message", "query", "text", "q"}) @NotBlank @Size(max = 1000) String question,
               @JsonProperty("order_id") @JsonAlias("orderId") Long orderId) {}

    private final OrderRepository orders;
    private final OrderService service;
    private final TrackingService tracking;
    private final LlmClient llm;

    SupportController(OrderRepository orders, OrderService service, TrackingService tracking, LlmClient llm) {
        this.orders = orders; this.service = service; this.tracking = tracking; this.llm = llm;
    }

    @PostMapping("/api/support/ask")
    Map<String, Object> ask(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Ask req) {
        Long userId = Long.valueOf(jwt.getSubject());
        String role = jwt.getClaimAsString("role");
        Long orderId = req.orderId();
        if (orderId == null && role.equals("CUSTOMER"))
            orderId = orders.findFirstByCustomerIdOrderByIdDesc(userId).map(o -> o.id).orElse(null);
        if (orderId == null) throw new ApiException(HttpStatus.BAD_REQUEST, "No order found; send order_id");
        final Long id = orderId;
        runTool("get_order_status", id, userId, role);   // access check before any LLM call

        List<String> used = new ArrayList<>();
        if (llm.enabled()) {
            try {
                String system = "You are Tomato's support assistant. Always call a tool first and answer ONLY "
                        + "from tool results. If a tool returns an error or a field is missing, say you cannot "
                        + "find that information. Never guess a status, time or reason. Reply in at most 3 "
                        + "sentences. The customer's order id is " + id + ".";
                String answer = llm.chat(system, req.question(), toolDefs(),
                        (name, args) -> runTool(name, id, userId, role), used);
                if (used.isEmpty()) throw new IllegalStateException("model answered without calling a tool");
                return Map.of("answer", answer, "order_id", id, "tools_used", used, "mode", "llm");
            } catch (Exception e) {
                log.warn("LLM failed, using rules: {}", e.toString());
                used.clear();
            }
        }
        boolean why = req.question().toLowerCase().matches(".*(late|delay|why|slow|long|stuck).*");
        String tool = why ? "get_delay_analysis" : "get_order_status";
        used.add(tool);
        return Map.of("answer", render(req.question(), runTool(tool, id, userId, role)), "order_id", id,
                "tools_used", used, "mode", "rules");
    }

    @GetMapping("/api/admin/delays")
    List<Map<String, Object>> delays(@AuthenticationPrincipal Jwt jwt) {
        if (!"ADMIN".equals(jwt.getClaimAsString("role")))
            throw new ApiException(HttpStatus.FORBIDDEN, "Admin only");
        Instant now = Instant.now();
        return orders.findTop100ByStatusNotInOrderByIdDesc(List.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED))
                .stream().map(o -> Map.<String, Object>of("order_id", o.id, "status", o.status,
                        "delay_reason", DelayAnalyzer.analyze(o, now).reason())).toList();
    }

    /** The only place support data comes from. Access-checked, so a customer cannot read other orders. */
    private Map<String, Object> runTool(String name, Long orderId, Long userId, String role) {
        FoodOrder o;
        try {
            o = orders.findById(orderId).orElseThrow(OrderService::notFound);
            service.requireAccess(o, userId, role);
        } catch (ApiException e) {
            return Map.of("error", "Order not found");
        }
        var snap = tracking.snapshot(o.id);
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("order_id", o.id);
        facts.put("status", o.status.name());
        facts.put("paid", o.paid);
        facts.put("rider_assigned", o.riderId != null);
        facts.put("eta_minutes", snap.etaSeconds() == null ? null : Math.max(1, snap.etaSeconds() / 60));
        facts.put("placed_at", o.createdAt.toString());
        if (name.equals("get_delay_analysis")) {
            var a = DelayAnalyzer.analyze(o, Instant.now());
            facts.put("delay_reason", a.reason());
            facts.put("delay_explanation", a.explanation());
        }
        return facts;
    }

    private static String render(String question, Map<String, Object> f) {
        if (f.containsKey("error")) return "I could not find that order.";
        String q = question.toLowerCase();
        String status = "Your order #" + f.get("order_id") + " is " + f.get("status") + ".";
        Object eta = f.get("eta_minutes");
        String etaText = eta == null ? "" : " Estimated arrival in about " + eta + " minutes.";

        if (f.get("delay_explanation") != null) return status + " " + f.get("delay_explanation") + etaText;
        if (q.matches(".*(rider|driver|partner).*"))
            return Boolean.TRUE.equals(f.get("rider_assigned"))
                    ? "Yes, a rider is assigned to your order. " + status + etaText
                    : "No rider is assigned to your order yet. " + status;
        if (q.matches(".*(pay|paid|payment).*"))
            return Boolean.TRUE.equals(f.get("paid")) ? "We have received your payment. " + status
                    : "We have not received your payment yet. " + status;
        if (q.matches(".*(eta|when|arrive|reach|time).*"))
            return eta != null ? status + etaText
                    : status + " I cannot give an ETA right now because there is no live rider location.";
        return status + etaText;
    }

    private static List<Map<String, Object>> toolDefs() {
        var params = Map.of("type", "object", "properties", Map.of("order_id", Map.of("type", "integer")));
        return List.of(
                Map.of("type", "function", "function", Map.of("name", "get_order_status",
                        "description", "Current status, payment, rider assignment and ETA of the order", "parameters", params)),
                Map.of("type", "function", "function", Map.of("name", "get_delay_analysis",
                        "description", "Status plus the detected reason the order may be late", "parameters", params)));
    }
}