package com.bankingapp.notificationservice.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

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
