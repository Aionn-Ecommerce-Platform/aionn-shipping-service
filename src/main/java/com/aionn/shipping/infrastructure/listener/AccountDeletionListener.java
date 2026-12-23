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
        int shipments = jdbcTemplate.update(
                "UPDATE shipments SET user_id = 'deleted:' || LEFT(MD5(?), 16), to_full_name = NULL, "
                        + "to_phone = NULL, to_address_line = NULL, to_ward_code = NULL, to_district_id = NULL, "
                        + "to_province_code = NULL WHERE user_id = ?", userId, userId);
        log.info("Account {} deleted: scrubbed recipient data on {} shipments", userId, shipments);
    }
}
