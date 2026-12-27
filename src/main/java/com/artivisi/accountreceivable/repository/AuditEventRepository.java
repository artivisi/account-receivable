package com.artivisi.accountreceivable.repository;

import com.artivisi.accountreceivable.entity.AuditEvent;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditEventRepository extends JpaRepository<AuditEvent, String> {

    List<AuditEvent> findByOrderByCreatedAtDesc(Limit limit);

    List<AuditEvent> findByEntityTypeAndEntityIdOrderByCreatedAtDesc(String entityType, String entityId);

    /** {@code pattern} is a lower-case LIKE pattern over actor, event type and detail. */
    @org.springframework.data.jpa.repository.Query("""
            select e from AuditEvent e
            where lower(e.actor) like :pattern or lower(e.eventType) like :pattern
               or lower(coalesce(e.detail, '')) like :pattern""")
    Page<AuditEvent> search(String pattern, Pageable p);

    @org.springframework.data.jpa.repository.Query("""
            select e from AuditEvent e
            where e.channel = :channel
              and (lower(e.actor) like :pattern or lower(e.eventType) like :pattern
                   or lower(coalesce(e.detail, '')) like :pattern)""")
    Page<AuditEvent> search(com.artivisi.accountreceivable.entity.AuditChannel channel, String pattern, Pageable p);
}
