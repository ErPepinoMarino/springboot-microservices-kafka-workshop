package com.workshop.inventory.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void generatesCorrelationIdWhenHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringRequest = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                duringRequest.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

        assertThat(UUID.fromString(duringRequest.get())).isNotNull();
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(duringRequest.get());
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void ignoresIncomingCorrelationId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "corr-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringRequest = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                duringRequest.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

        assertThat(UUID.fromString(duringRequest.get())).isNotNull();
        assertThat(duringRequest.get()).isNotEqualTo("corr-123");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(duringRequest.get());
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}