package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.config.ApiClientAuthentication;
import com.artivisi.accountreceivable.entity.AuditChannel;
import com.artivisi.accountreceivable.entity.AuditEvent;
import com.artivisi.accountreceivable.repository.AuditEventRepository;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

/**
 * Records who-did-what. Joins the caller's transaction so the audit row commits/rolls back with the
 * audited action. The actor is the UI user, the API client or the Kafka producer, and "system" where
 * nobody is named (webhook, background work, public pages); the channel says which of these it was.
 */
@Service
public class AuditService {

    private static final int RECENT = 200;

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(String eventType, String entityType, String entityId, String detail) {
        AuditEvent event = new AuditEvent();
        event.setEventType(eventType);
        event.setEntityType(entityType);
        event.setEntityId(entityId);
        Origin origin = currentOrigin();
        event.setActor(origin.actor());
        event.setChannel(origin.channel());
        event.setDetail(detail);
        repository.save(event);
    }

    @Transactional(readOnly = true)
    public List<AuditEvent> recent() {
        return repository.findByOrderByCreatedAtDesc(Limit.of(RECENT));
    }

    /** Everything recorded about one entity, newest first. */
    @Transactional(readOnly = true)
    public List<AuditEvent> historyOf(String entityType, String entityId) {
        return repository.findByEntityTypeAndEntityIdOrderByCreatedAtDesc(entityType, entityId);
    }

    /** {@code channel} null means every channel, rows without one included. */
    @Transactional(readOnly = true)
    public Page<AuditEvent> page(String q, AuditChannel channel, Pageable pageable) {
        boolean anyText = q == null || q.isBlank();
        if (anyText && channel == null) {
            return repository.findAll(pageable);
        }
        String pattern = anyText ? "%" : "%" + q.strip().toLowerCase(java.util.Locale.ROOT) + "%";
        return channel == null ? repository.search(pattern, pageable) : repository.search(channel, pattern, pageable);
    }

    private record Origin(AuditChannel channel, String actor) {
    }

    /**
     * Channel and actor of the work on this thread. A Kafka command is marked by its handler
     * ({@link AuditOrigin}); an HTTP request is read off its authentication and path; anything else
     * runs on one of the application's own threads.
     */
    private static Origin currentOrigin() {
        String producer = AuditOrigin.kafkaProducer();
        if (producer != null) {
            return new Origin(AuditChannel.KAFKA, producer);
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof ApiClientAuthentication) {
            return new Origin(AuditChannel.API, auth.getName());
        }
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            return new Origin(AuditChannel.UI, auth.getName());
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes http) {
            String path = http.getRequest().getRequestURI();
            if (path.startsWith("/webhooks/")) {
                return new Origin(AuditChannel.WEBHOOK, "system");
            }
            return new Origin(path.startsWith("/oauth2/") ? AuditChannel.API : AuditChannel.UI, "system");
        }
        return new Origin(AuditChannel.INTERNAL, "system");
    }
}
