package com.chirag.gatekeeper.management.service;

import com.chirag.gatekeeper.management.entity.ControlPlaneAuditRecord;
import com.chirag.gatekeeper.management.repository.ControlPlaneAuditRecordRepository;
import com.chirag.gatekeeper.management.repository.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class AuditService {

    private final ControlPlaneAuditRecordRepository records;
    private final OrganizationRepository organizations;

    public AuditService(ControlPlaneAuditRecordRepository records, OrganizationRepository organizations) {
        this.records = records;
        this.organizations = organizations;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Entry entry) {
        save(entry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(Entry entry) {
        save(entry);
    }

    private void save(Entry entry) {
        ControlPlaneAuditRecord record = new ControlPlaneAuditRecord();
        if (entry.organizationId() != null) {
            organizations.findById(entry.organizationId()).ifPresent(record::setOrganization);
        }
        record.setActor(entry.actor());
        record.setAction(entry.action());
        record.setResourceType(entry.resourceType());
        record.setResourceId(entry.resourceId() == null ? "unresolved" : truncate(entry.resourceId(), 100));
        record.setCorrelationId(truncate(entry.correlationId(), 100));
        record.setDurationMs(entry.durationMs());
        record.setResult(entry.result());
        record.setDetails(entry.details());
        record.setCreatedAt(LocalDateTime.now());
        records.save(record);
    }

    private String truncate(String value, int length) {
        return value == null || value.length() <= length ? value
                : value.substring(0, value.offsetByCodePoints(0, Math.min(length, value.codePointCount(0, value.length()))));
    }

    public record Entry(Long organizationId, String actor, String action, String resourceType, String resourceId,
                        String correlationId, long durationMs, String result, String details) {}
}
