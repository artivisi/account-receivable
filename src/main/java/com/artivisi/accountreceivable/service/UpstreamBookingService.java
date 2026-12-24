package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.config.ApiClientAuthentication;
import com.artivisi.accountreceivable.entity.ApiClient;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.exception.DuplicateException;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.ApiClientRepository;
import com.artivisi.accountreceivable.repository.CashApplicationRepository;
import com.artivisi.accountreceivable.repository.InvoiceRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * What the upstream application says about its own side: which application issued an invoice, and
 * under which of its transactions it booked a payment AR announced to it.
 *
 * <p>The booking is a statement by the application that made the call, identified by its token. It
 * replaces a person typing "already recorded" on the missing-upstream worklist with the id of the
 * record that proves it.
 */
@Service
public class UpstreamBookingService {

    private static final int TRANSACTION_ID_MAX = 100;

    private final CashApplicationRepository cashApplications;
    private final InvoiceRepository invoices;
    private final ApiClientRepository clients;
    private final AuditService auditService;
    private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public UpstreamBookingService(CashApplicationRepository cashApplications, InvoiceRepository invoices,
                                  ApiClientRepository clients, AuditService auditService, Clock clock,
                                  org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.cashApplications = cashApplications;
        this.invoices = invoices;
        this.clients = clients;
        this.auditService = auditService;
        this.clock = clock;
    }

    public record Booking(String clientCode, String clientName, String transactionId, Instant bookedAt) {
    }

    /** The API client making the current request, if the request is one. */
    public Optional<ApiClient> callingClient() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof ApiClientAuthentication api
                ? Optional.of(clients.getReferenceById(api.clientDbId()))
                : Optional.empty();
    }

    /**
     * Records that the calling application booked the payment as {@code transactionId}. Repeating the
     * same statement changes nothing; a different transaction id, or another application, is refused,
     * because two records of one payment upstream is the fault this exists to expose.
     */
    @Transactional
    public void recordBooking(String paymentReference, String transactionId) {
        ApiClient client = callingClient().orElseThrow(
                () -> new IllegalStateException("An upstream booking can only be recorded by an API client"));
        if (transactionId == null || transactionId.isBlank() || transactionId.strip().length() > TRANSACTION_ID_MAX) {
            throw new InvalidRequestException("transactionId is required, at most " + TRANSACTION_ID_MAX + " characters");
        }
        String txId = transactionId.strip();
        // Cross-namespace on purpose, as flagging is: the caller holds a reference, not our source.
        List<CashApplication> matches = cashApplications.findAllByPaymentReference(paymentReference);
        if (matches.isEmpty()) {
            throw new NotFoundException("No payment with reference " + paymentReference);
        }
        if (matches.size() > 1) {
            throw new InvalidRequestException("Reference " + paymentReference + " belongs to "
                    + matches.size() + " payments from different sources");
        }
        CashApplication ca = matches.getFirst();
        if (ca.getUpstreamBookedAt() != null) {
            if (ca.getUpstreamClient().getId().equals(client.getId()) && ca.getUpstreamTransactionId().equals(txId)) {
                return;
            }
            throw new DuplicateException("Payment " + paymentReference + " is already booked upstream as "
                    + ca.getUpstreamTransactionId() + " by " + ca.getUpstreamClient().getCode());
        }
        Instant now = Instant.now(clock);
        ca.setUpstreamBookedAt(now);
        ca.setUpstreamTransactionId(txId);
        ca.setUpstreamClient(client);
        boolean wasMissing = ca.getUpstreamMissingAt() != null && ca.getUpstreamClearedAt() == null;
        if (wasMissing) {
            ca.setUpstreamClearedAt(now);
            ca.setUpstreamClearedNote("Booked upstream as " + txId + " by " + client.getCode());
        }
        cashApplications.save(ca);
        auditService.record("PAYMENT_BOOKED_UPSTREAM", "CashApplication", ca.getId(),
                "reference=" + paymentReference + " transactionId=" + txId + " client=" + client.getCode()
                        + (wasMissing ? " clearedMissingFlag=true" : ""));
    }

    @Transactional(readOnly = true)
    public Optional<Booking> bookingOf(String cashApplicationId) {
        return cashApplications.findById(cashApplicationId)
                .filter(ca -> ca.getUpstreamBookedAt() != null)
                .map(ca -> new Booking(ca.getUpstreamClient().getCode(), ca.getUpstreamClient().getName(),
                        ca.getUpstreamTransactionId(), ca.getUpstreamBookedAt()));
    }

    /** Name of the API client that issued the invoice; empty when it came another way. */
    @Transactional(readOnly = true)
    public Optional<String> issuingClientOfInvoice(String invoiceId) {
        return invoices.findById(invoiceId).map(i -> i.getSourceClient()).map(ApiClient::getName);
    }

    /**
     * The application the bill came from, read off its type. The API client is not it when bills
     * arrive through an intermediary, which is then the client of every one of them.
     */
    @Transactional(readOnly = true)
    public Optional<String> sourceAppOfInvoice(String invoiceId) {
        return invoices.findById(invoiceId).map(i -> i.getInvoiceType().getSourceClient()).map(ApiClient::getName);
    }

    /** Source application per payment, for payments allocated to invoices of one application. */
    @Transactional(readOnly = true)
    public java.util.Map<String, String> sourceAppOfPayments(java.util.Collection<String> cashApplicationIds) {
        java.util.Map<String, String> result = new java.util.HashMap<>();
        if (cashApplicationIds.isEmpty()) {
            return result;
        }
        String marks = String.join(",", java.util.Collections.nCopies(cashApplicationIds.size(), "?"));
        jdbc.query("""
                select l.id_cash_application, string_agg(distinct sc.name, ', ' order by sc.name)
                  from cash_application_line l
                  left join installment ins on ins.id = l.id_installment
                  left join payment_schedule ps on ps.id = ins.id_schedule
                  join invoice i on i.id = coalesce(l.id_invoice, ps.id_invoice)
                  join invoice_type it on it.id = i.id_invoice_type
                  join api_client sc on sc.id = it.id_source_client
                 where l.id_cash_application in (%s)
                 group by l.id_cash_application""".formatted(marks),
                rs -> { result.put(rs.getString(1), rs.getString(2)); },
                cashApplicationIds.toArray());
        return result;
    }
}
