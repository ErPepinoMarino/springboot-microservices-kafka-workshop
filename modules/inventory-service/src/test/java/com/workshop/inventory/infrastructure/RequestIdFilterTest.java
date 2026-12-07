package com.workshop.inventory.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void generatesRequestIdWhenHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringRequest = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                duringRequest.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(UUID.fromString(duringRequest.get())).isNotNull();
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(duringRequest.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void ignoresIncomingRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "request-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringRequest = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                duringRequest.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(UUID.fromString(duringRequest.get())).isNotNull();
        assertThat(duringRequest.get()).isNotEqualTo("request-123");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(duringRequest.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}