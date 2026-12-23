package com.aionn.shipping.infrastructure.carrier;

import com.aionn.shipping.application.port.out.CarrierClient;
import com.aionn.shipping.domain.valueobject.ShipmentAddress;
import com.aionn.shipping.domain.valueobject.ShipmentDimensions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Local development fallback carrier used when no GHN credentials are available.
 * Enabled with shipping.local-fallback.enabled=true (compose local profile).
 */
@Component
@ConditionalOnProperty(name = "shipping.local-fallback.enabled", havingValue = "true")
public class LocalFallbackCarrierClient implements CarrierClient {

    private final BigDecimal flatFee;
    private final Clock clock;

    public LocalFallbackCarrierClient(
            @Value("${shipping.local-fallback.flat-fee:30000}") BigDecimal flatFee,
            Clock clock) {
        this.flatFee = flatFee == null ? BigDecimal.ZERO : flatFee;
        this.clock = clock;
    }

    @Override
    public Quote quote(ShipmentAddress origin, ShipmentAddress address,
                       ShipmentDimensions dimensions, String currency) {
        Instant now = clock.instant();
        return new Quote(flatFee, currency == null ? "VND" : currency, "LOCAL",
                "Local fallback flat rate", now.plus(2, ChronoUnit.DAYS), now);
    }

    @Override
    public Registration register(String shipmentId, String orderId, ShipmentAddress origin,
                                 ShipmentAddress address, ShipmentDimensions dimensions,
                                 BigDecimal codAmount, BigDecimal shippingFee, String currency) {
        return new Registration("LOCAL-" + shipmentId, "LOCAL-" + shipmentId,
                clock.instant().plus(2, ChronoUnit.DAYS));
    }

    @Override
    public Registration registerReturn(String pickupId, String returnId,
                                       ShipmentAddress customerAddress, ShipmentAddress warehouseAddress,
                                       ShipmentDimensions dimensions, String currency) {
        return new Registration("LOCAL-RET-" + pickupId, "LOCAL-RET-" + pickupId,
                clock.instant().plus(2, ChronoUnit.DAYS));
    }

    @Override
    public String fetchLabel(String trackingCode) {
        return "http://localhost/local-labels/" + trackingCode;
    }

    @Override
    public void cancel(String trackingCode, String reason) {
        // no-op for local fallback carrier
    }

    @Override
    public OrderDetail fetchOrderDetail(String trackingCode) {
        return new OrderDetail("delivering", "Local fallback", null, null, null, null, null,
                clock.instant().plus(2, ChronoUnit.DAYS));
    }
}
