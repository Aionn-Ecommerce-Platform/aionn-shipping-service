package com.aionn.shipping.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scrubs recipient PII from shipments of a deleted account while keeping shipment records and
 * tracking history intact for delivery and accounting purposes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionListener {

    private final JdbcTemplate jdbcTemplate;

    @EventListener
    @Transactional
    public void onAccountDeleted(AccountDeletedIntegrationEvent event) {
        String userId = event.userId();
        // RETURN shipments carry the customer's address in from_* (pickup origin); OUTBOUND rows
        // keep the merchant pickup address. Bump version so a stale JPA entity cannot write the
        // scrubbed PII back on its next full-row update.
        int shipments = jdbcTemplate.update(
                "UPDATE shipments SET user_id = 'deleted:' || LEFT(MD5(?), 16), to_full_name = NULL, "
                        + "to_phone = NULL, to_address_line = NULL, to_ward_code = NULL, to_district_id = NULL, "
                        + "to_province_code = NULL, "
                        + "from_full_name = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_full_name END, "
                        + "from_phone = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_phone END, "
                        + "from_address_line = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_address_line END, "
                        + "from_ward_code = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_ward_code END, "
                        + "from_district_id = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_district_id END, "
                        + "from_province_code = CASE WHEN shipment_type = 'RETURN' THEN NULL ELSE from_province_code END, "
                        + "version = version + 1, updated_at = NOW() WHERE user_id = ?", userId, userId);
        log.info("Account {} deleted: scrubbed recipient data on {} shipments", userId, shipments);
    }
}
