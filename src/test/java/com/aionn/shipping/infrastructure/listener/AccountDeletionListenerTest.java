package com.aionn.shipping.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountDeletionListenerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @InjectMocks
    private AccountDeletionListener listener;

    @Test
    void scrubsRecipientFieldsFromShipmentsOfTheDeletedUser() {
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(3);

        listener.onAccountDeleted(new AccountDeletedIntegrationEvent(
                "evt-1", "user-1", Instant.parse("2026-12-23T10:00:00Z")));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).update(sql.capture(), args.capture());
        assertThat(sql.getValue()).contains("UPDATE shipments SET user_id = 'deleted:'")
                .contains("to_full_name = NULL").contains("to_phone = NULL")
                .contains("to_address_line = NULL")
                .contains("from_full_name = CASE WHEN shipment_type = 'RETURN' THEN NULL")
                .contains("from_phone = CASE WHEN shipment_type = 'RETURN' THEN NULL")
                .contains("from_address_line = CASE WHEN shipment_type = 'RETURN' THEN NULL")
                .contains("version = version + 1").contains("WHERE user_id = ?");
        assertThat(args.getValue()).containsExactly("user-1", "user-1");
    }
}
