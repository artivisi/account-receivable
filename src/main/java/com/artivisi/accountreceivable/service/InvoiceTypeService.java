package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.dto.InvoiceTypeRequest;
import com.artivisi.accountreceivable.entity.InvoiceType;
import com.artivisi.accountreceivable.exception.DuplicateException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.InvoiceTypeRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class InvoiceTypeService {

    private final InvoiceTypeRepository repository;
    private final AuditService auditService;

    private final com.artivisi.accountreceivable.repository.ApiClientRepository apiClientRepository;

    public InvoiceTypeService(InvoiceTypeRepository repository, AuditService auditService,
                              com.artivisi.accountreceivable.repository.ApiClientRepository apiClientRepository) {
        this.apiClientRepository = apiClientRepository;
        this.repository = repository;
        this.auditService = auditService;
    }

    @Transactional
    public InvoiceType create(InvoiceTypeRequest request) {
        if (repository.existsByCode(request.code())) {
            throw new DuplicateException("Invoice type code already exists: " + request.code());
        }
        InvoiceType t = new InvoiceType();
        t.setCode(request.code());
        t.setName(request.name());
        t.setActive(request.active());
        InvoiceType saved = repository.save(t);
        auditService.record("INVOICE_TYPE_CREATED", "InvoiceType", saved.getId(), "code=" + saved.getCode());
        return saved;
    }

    @Transactional
    public InvoiceType update(String id, InvoiceTypeRequest request) {
        InvoiceType t = get(id);
        t.setName(request.name());
        t.setActive(request.active());
        return t;
    }

    /** Names the registered API client that sends bills of this type; blank clears it. */
    @Transactional
    public void setSourceClient(String id, String apiClientId) {
        InvoiceType t = get(id);
        com.artivisi.accountreceivable.entity.ApiClient client = apiClientId == null || apiClientId.isBlank()
                ? null
                : apiClientRepository.findById(apiClientId).orElseThrow(() ->
                        new com.artivisi.accountreceivable.exception.InvalidRequestException(
                                "Unknown API client: " + apiClientId));
        String before = t.getSourceClient() == null ? null : t.getSourceClient().getId();
        if (java.util.Objects.equals(before, client == null ? null : client.getId())) {
            return;
        }
        t.setSourceClient(client);
        repository.save(t);
        auditService.record("INVOICE_TYPE_SOURCE_APP_SET", "InvoiceType", id,
                "code=" + t.getCode() + " sourceApp=" + (client == null ? "(none)" : client.getCode()));
    }

    @Transactional(readOnly = true)
    public InvoiceType get(String id) {
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Invoice type not found: " + id));
    }

    /** Full list — for the bounded admin types page and the invoice-list filter dropdown. */
    @Transactional(readOnly = true)
    public List<InvoiceType> list() {
        return repository.findAll();
    }

    /** Paginated search. {@code activeOnly} restricts to selectable types (the invoice-form picker). */
    @Transactional(readOnly = true)
    public Page<InvoiceType> search(String q, boolean activeOnly, Pageable pageable) {
        String qFilter = (q == null || q.isBlank()) ? null : "%" + q.trim().toLowerCase() + "%";
        return repository.search(activeOnly, qFilter, pageable);
    }
}
