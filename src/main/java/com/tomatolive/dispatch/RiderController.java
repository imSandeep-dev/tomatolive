package com.tomatolive.dispatch;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.common.ApiException;
import com.tomatolive.location.LocationService;
import com.tomatolive.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/riders/{id}")
public class RiderController {
    record Location(@DecimalMin("-90") @DecimalMax("90") double lat,
                    @DecimalMin("-180") @DecimalMax("180") double lng) {}
    record OfferView(@JsonProperty("offer_id") Long offerId, @JsonProperty("order_id") Long orderId) {}

    private final LocationService location;
    private final OfferRepository offers;
    private final DispatchService dispatch;
    private final TrackingService tracking;

    RiderController(LocationService location, OfferRepository offers, DispatchService dispatch, TrackingService tracking) {
        this.location = location; this.offers = offers; this.dispatch = dispatch;
        this.tracking = tracking;
    }

    @PostMapping("/location")
    Map<String, String> ping(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                             @Valid @RequestBody Location body) {
        self(jwt, id);
        location.update(id, body.lat(), body.lng());
        tracking.onLocation(id);
        return Map.of("status", "ok");
    }

    @GetMapping("/offers")
    Map<String, List<OfferView>> list(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        self(jwt, id);
        var live = offers.findByRiderIdAndStatusAndExpiresAtAfter(id, OfferStatus.OFFERED, Instant.now());
        return Map.of("offers", live.stream().map(o -> new OfferView(o.id, o.orderId)).toList());
    }

    @PostMapping("/offers/{offerId}/accept")
    Map<String, Object> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                               @PathVariable Long offerId) {
        self(jwt, id);
        Long orderId = dispatch.accept(id, offerId);
        return Map.of("status", "accepted", "order_id", orderId);
    }

    private static void self(Jwt jwt, Long id) {
        if (!id.equals(Long.valueOf(jwt.getSubject())))
            throw new ApiException(HttpStatus.FORBIDDEN, "Not your rider id");
    }
}