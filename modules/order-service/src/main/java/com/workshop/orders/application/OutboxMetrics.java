package com.workshop.orders.application;

import com.workshop.orders.domain.OutboxEventRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class OutboxMetrics {

    public OutboxMetrics(MeterRegistry meterRegistry, OutboxEventRepository outboxEventRepository) {
        Gauge.builder("outbox.pending", outboxEventRepository,
                        repository -> repository.countByProcessedAtIsNullAndFailedAtIsNull())
                .description("Eventos outbox pendientes de publicar")
                .register(meterRegistry);

        Gauge.builder("outbox.failed.rows", outboxEventRepository,
                        repository -> repository.countByFailedAtIsNotNull())
                .description("Eventos outbox marcados como fallidos")
                .register(meterRegistry);
    }
}
