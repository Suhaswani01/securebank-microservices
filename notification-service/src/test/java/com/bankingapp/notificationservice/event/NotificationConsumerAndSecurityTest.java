package com.bankingapp.notificationservice.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import org.mockito.ArgumentCaptor;
import com.bankingapp.notificationservice.dto.SendNotificationRequest;
import com.bankingapp.notificationservice.entity.NotificationType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.bankingapp.notificationservice.security.InternalApiKeyFilter;
import com.bankingapp.notificationservice.service.NotificationService;

@ExtendWith(MockitoExtension.class)
class NotificationConsumerAndSecurityTest {

    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private TransactionEventConsumer consumer;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void handle_nullEvent_isSafelyIgnored() {
        consumer.handle(null);
        verifyNoInteractions(notificationService);
    }

    @Test
    void handle_validEvent_forwardsReferenceIdForDeduplication() {
        TransactionCompletedEvent event = new TransactionCompletedEvent("tx-123", "TRANSFER", new BigDecimal("250.00"), 1L, 2L);
        consumer.handle(event);

        ArgumentCaptor<SendNotificationRequest> captor = ArgumentCaptor.forClass(SendNotificationRequest.class);
        verify(notificationService, times(2)).send(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(req -> assertThat(req.getReferenceId()).isEqualTo("tx-123"));
        assertThat(captor.getAllValues().get(0).getType()).isEqualTo(NotificationType.MONEY_TRANSFERRED);
        assertThat(captor.getAllValues().get(1).getType()).isEqualTo(NotificationType.MONEY_RECEIVED);
    }

    @Test
    void handle_missingReferenceId_isSafelyIgnored() {
        TransactionCompletedEvent event = new TransactionCompletedEvent(" ", "TRANSFER", new BigDecimal("250.00"), 1L, 2L);
        consumer.handle(event);
        verifyNoInteractions(notificationService);
    }

    @Test
    void internalApiKeyFilter_blankConfiguredKey_rejectsBlankHeader() throws Exception {
        InternalApiKeyFilter filter = new InternalApiKeyFilter();
        ReflectionTestUtils.setField(filter, "internalApiKey", "");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/notifications/internal/send");
        req.addHeader("X-Internal-Key", "");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
