package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.dto.UnappliedCashDetail;
import com.artivisi.accountreceivable.entity.AuditEvent;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationLine;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.entity.Charge;
import com.artivisi.accountreceivable.entity.Debtor;
import com.artivisi.accountreceivable.entity.Invoice;
import com.artivisi.accountreceivable.entity.PaymentSource;
import com.artivisi.accountreceivable.contract.ContractEventService;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.CashApplicationRepository;
import com.artivisi.accountreceivable.repository.DebtorRepository;
import com.artivisi.accountreceivable.repository.InvoiceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an operator does with a parked gateway payment: allocate it to receivables of the debtor it
 * belongs to, or record that it was returned to the payer.
 *
 * <p>A parked payment is money the bank holds for the organization and these books assign to
 * nobody. The webhook parks instead of refusing because a refusal does not return the money — it
 * only removes the record of it. Parking without a way out was half of that: the row stayed
 * UNAPPLIED for ever. Nothing here is automatic. Every allocation names its invoices and amounts,
 * every refund names the record it rests on, and each is audited with the person who decided it.
 */
@Service
public class UnappliedCashService {

    /** refund_note and the audit detail both have to hold it. */
    private static final int NOTE_MAX = 255;
    private static final int REFERENCE_MAX = 128;

    private final CashApplicationRepository cashApplicationRepository;
    private final InvoiceRepository invoiceRepository;
    private final DebtorRepository debtorRepository;
    private final InvoiceService invoiceService;
    private final CollectionService collectionService;
    private final ContractEventService contractEvents;
    private final AuditService auditService;
    private final Clock clock;

    public UnappliedCashService(CashApplicationRepository cashApplicationRepository,
                                InvoiceRepository invoiceRepository,
                                DebtorRepository debtorRepository,
                                InvoiceService invoiceService,
                                CollectionService collectionService,
                                ContractEventService contractEvents,
                                AuditService auditService,
                                Clock clock) {
        this.cashApplicationRepository = cashApplicationRepository;
        this.invoiceRepository = invoiceRepository;
        this.debtorRepository = debtorRepository;
        this.invoiceService = invoiceService;
        this.collectionService = collectionService;
        this.contractEvents = contractEvents;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** One invoice and the part of the parked payment that goes to it. */
    public record Allocation(String invoiceId, BigDecimal amount) {
    }

    @Transactional(readOnly = true)
    public UnappliedCashDetail detail(String cashApplicationId) {
        CashApplication application = load(cashApplicationId);
        Debtor debtor = application.debtorOrNull();
        List<Invoice> payable = debtor == null || application.heldAmount().signum() == 0
                ? List.of() : invoiceRepository.findPayableByDebtorId(debtor.getId());
        return UnappliedCashDetail.from(application, debtor, originOf(application), payable,
                auditService.historyOf("CashApplication", application.getId()));
    }

    /** The detail of an invoice cancellation as {@code InvoiceService.cancel} writes it to the audit log. */
    private static final Pattern CANCELLATION = Pattern.compile(
            "^\\S+ reason=(\\S+)(?: replacedBy=(\\S+))?(?: note=(.*?))?(?: reference=(\\S+))? by=(\\S+)$");

    /**
     * Why the payment was parked, for display. Read from the note the webhook wrote, whose leading
     * words are fixed by {@code CollectionService}; a note in any other form (a migrated row) gives
     * no cause and the screen shows the note alone.
     */
    private UnappliedCashDetail.Origin originOf(CashApplication application) {
        String note = application.getNote();
        Charge charge = application.getCharge();
        String cause = null;
        if (note != null) {
            Matcher state = Pattern.compile("^invoice \\S+ is (CANCELLED|WRITTEN_OFF|PAID)\\b").matcher(note);
            if (state.find()) {
                cause = state.group(1);
            } else if (note.startsWith("installment ")) {
                cause = "INSTALLMENT_CLOSED";
            } else if (note.startsWith("over-payment:")) {
                cause = "OVER_PAYMENT";
            } else if (note.startsWith("no charge for consumerReference")) {
                cause = "NO_CHARGE";
            }
        }
        if (charge == null) {
            return new UnappliedCashDetail.Origin(cause, null, null, null, null, null, null);
        }
        Invoice paid = charge.getInvoice() != null
                ? charge.getInvoice() : charge.getInstallment().getSchedule().getInvoice();
        UnappliedCashDetail.Cancellation cancellation = auditService.historyOf("Invoice", paid.getId()).stream()
                .filter(e -> "INVOICE_CANCELLED".equals(e.getEventType()))
                .findFirst().map(this::cancellationOf).orElse(null);
        return new UnappliedCashDetail.Origin(cause, paid.getId(), paid.getInvoiceNumber(), paid.getPaymentStatus(),
                paid.getOutstanding(), charge.getStatus().name(), cancellation);
    }

    private UnappliedCashDetail.Cancellation cancellationOf(AuditEvent event) {
        Matcher m = CANCELLATION.matcher(event.getDetail());
        if (!m.matches()) {
            return new UnappliedCashDetail.Cancellation(event.getCreatedAt(), null, null, null, null, null,
                    null, null, null, event.getDetail());
        }
        Invoice replacement = m.group(2) == null ? null
                : invoiceRepository.findByInvoiceNumber(m.group(2)).orElse(null);
        return new UnappliedCashDetail.Cancellation(event.getCreatedAt(), m.group(1), m.group(2),
                replacement == null ? null : replacement.getId(),
                replacement == null ? null : replacement.getPaymentStatus(),
                replacement == null ? null : replacement.getOutstanding(),
                m.group(3), m.group(4), m.group(5), event.getDetail());
    }

    /** The row's id for a payment reference, so a list keyed by reference can link to the detail. */
    @Transactional(readOnly = true)
    public String idOfGatewayPayment(String paymentReference) {
        return cashApplicationRepository.findBySourceAndPaymentReference(PaymentSource.GATEWAY, paymentReference)
                .orElseThrow(() -> new NotFoundException("No gateway payment with reference " + paymentReference))
                .getId();
    }

    /**
     * Say whose money a parked payment is, when it arrived under a reference AR has no charge for.
     *
     * <p>The VA and bank are part of the same statement and required with it: an upstream
     * application is told of a gateway payment by the VA it was paid on, and for this row only the
     * gateway's own record of the payment can supply that. May be corrected while nothing has been
     * allocated or refunded; afterwards the money has gone somewhere on the strength of it.
     */
    @Transactional
    public void assignDebtor(String cashApplicationId, String debtorCode, String vaNumber, String bank,
                             String note, String actor) {
        requireActor(actor);
        String why = required(note, "note", NOTE_MAX);
        CashApplication application = loadHeld(cashApplicationId);
        if (application.getCharge() != null) {
            throw new InvalidRequestException("Payment " + application.getPaymentReference()
                    + " was paid on VA " + application.getCharge().getVaNumber()
                    + ", whose debtor is " + application.debtorOrNull().getCode() + "; it cannot be assigned to another");
        }
        if (!application.getLines().isEmpty()) {
            throw new InvalidRequestException("Payment " + application.getPaymentReference()
                    + " is already part allocated to " + application.getAssignedDebtor().getCode()
                    + "; its debtor can no longer be changed");
        }
        String va = required(vaNumber, "vaNumber", 64);
        if (!va.matches("[0-9]+")) {
            throw new InvalidRequestException("vaNumber must be digits only: " + va);
        }
        String escrow = required(bank, "bank", 64);
        String code = required(debtorCode, "debtorCode", 64);
        Debtor debtor = debtorRepository.findByCode(code)
                .orElseThrow(() -> new NotFoundException("Debtor not found: " + code));
        Debtor previous = application.getAssignedDebtor();
        application.setAssignedDebtor(debtor);
        application.setStatedVaNumber(va);
        application.setStatedBank(escrow);
        auditService.record("UNAPPLIED_CASH_DEBTOR_ASSIGNED", "CashApplication", application.getId(),
                "ref=" + application.getPaymentReference() + " amount=" + application.getAmount()
                        + " debtor=" + debtor.getCode() + (previous == null ? "" : " previous=" + previous.getCode())
                        + " va=" + va + " bank=" + escrow + " by=" + actor + " note=" + why);
    }

    /**
     * Allocate held money to open receivables of the debtor it belongs to.
     *
     * <p>Each invoice receives exactly the amount named for it: outstanding is reduced, its VA is
     * cancelled or repriced so it stops asking for money already received, and the upstream
     * application is told of a payment on that invoice for that amount. A plan takes its share on
     * the earliest unpaid instalments, as any payment on a plan does. Whatever is not named stays
     * held on the row.
     *
     * <p>Everything is checked before anything is written, so a refused allocation changes nothing.
     */
    @Transactional
    public void allocate(String cashApplicationId, List<Allocation> allocations, String actor) {
        requireActor(actor);
        CashApplication application = loadHeld(cashApplicationId);
        Debtor debtor = application.debtorOrNull();
        if (debtor == null) {
            throw new InvalidRequestException("Payment " + application.getPaymentReference()
                    + " names no charge and has no debtor assigned; assign the debtor first");
        }
        if (allocations == null || allocations.isEmpty()) {
            throw new InvalidRequestException("No allocation given: name at least one invoice and its amount");
        }
        BigDecimal held = application.heldAmount();
        BigDecimal total = BigDecimal.ZERO;
        Set<String> seen = new HashSet<>();
        List<Invoice> targets = new java.util.ArrayList<>();
        for (Allocation allocation : allocations) {
            if (allocation.invoiceId() == null || allocation.amount() == null) {
                throw new InvalidRequestException("An allocation needs both an invoice and an amount");
            }
            if (!seen.add(allocation.invoiceId())) {
                throw new InvalidRequestException("Invoice " + allocation.invoiceId() + " is named twice");
            }
            Invoice invoice = invoiceRepository.findById(allocation.invoiceId())
                    .orElseThrow(() -> new NotFoundException("Invoice not found: " + allocation.invoiceId()));
            if (!invoice.getDebtor().getId().equals(debtor.getId())) {
                throw new InvalidRequestException("Invoice " + invoice.getInvoiceNumber() + " belongs to debtor "
                        + invoice.getDebtor().getCode() + ", the payment to " + debtor.getCode());
            }
            if (!invoice.isCollectible() || invoice.getOutstanding().signum() == 0) {
                throw new InvalidRequestException("Invoice " + invoice.getInvoiceNumber() + " is "
                        + invoice.getPaymentStatus() + " with " + invoice.getOutstanding() + " outstanding and takes no payment");
            }
            if (!invoice.getCurrency().equals(application.getCurrency())) {
                throw new InvalidRequestException("Invoice " + invoice.getInvoiceNumber() + " is in "
                        + invoice.getCurrency() + ", the payment in " + application.getCurrency());
            }
            if (allocation.amount().signum() <= 0) {
                throw new InvalidRequestException("Amount for " + invoice.getInvoiceNumber() + " must be above zero");
            }
            if (allocation.amount().compareTo(invoice.getOutstanding()) > 0) {
                throw new InvalidRequestException("Amount " + allocation.amount() + " exceeds the "
                        + invoice.getOutstanding() + " outstanding on " + invoice.getInvoiceNumber());
            }
            total = total.add(allocation.amount());
            targets.add(invoice);
        }
        if (total.compareTo(held) > 0) {
            throw new InvalidRequestException("Allocations total " + total + ", but only " + held
                    + " of payment " + application.getPaymentReference() + " is held");
        }
        String va = application.vaNumberOrNull();
        String bank = application.bankOrNull();

        StringBuilder audited = new StringBuilder();
        for (int i = 0; i < allocations.size(); i++) {
            Invoice invoice = targets.get(i);
            BigDecimal amount = allocations.get(i).amount();
            if (invoice.isInstallment()) {
                for (InvoiceService.PlanAllocation leg : invoiceService.allocatePlanPayment(invoice.getId(), amount)) {
                    CashApplicationLine line = new CashApplicationLine();
                    line.setAllocatedAmount(leg.amount());
                    line.setInstallment(leg.installment());
                    application.addLine(line);
                }
            } else {
                invoiceService.applyInvoicePayment(invoice.getId(), amount);
                CashApplicationLine line = new CashApplicationLine();
                line.setAllocatedAmount(amount);
                line.setInvoice(invoice);
                application.addLine(line);
            }
            contractEvents.paymentReceived(va, bank, application, invoice, amount);
            // The invoice's own VA still asks for what it asked before this money was counted.
            collectionService.carryToGateway(invoice, "PAYMENT_RECORDED");
            auditService.record("UNAPPLIED_CASH_ALLOCATED", "Invoice", invoice.getId(),
                    invoice.getInvoiceNumber() + " amount=" + amount + " ref=" + application.getPaymentReference()
                            + " status=" + invoice.getPaymentStatus() + " by=" + actor);
            audited.append(' ').append(invoice.getInvoiceNumber()).append('=').append(amount);
        }
        BigDecimal remaining = held.subtract(total);
        application.setStatus(remaining.signum() == 0
                ? CashApplicationStatus.APPLIED : CashApplicationStatus.PARTIALLY_APPLIED);
        cashApplicationRepository.save(application);
        auditService.record("UNAPPLIED_CASH_ALLOCATED", "CashApplication", application.getId(),
                "ref=" + application.getPaymentReference() + " debtor=" + debtor.getCode()
                        + " allocated=" + total + " held=" + remaining + " targets=[" + audited.toString().trim() + "]"
                        + " by=" + actor);
    }

    /**
     * Record that the money still held on a payment was returned to the payer. Always the whole
     * held part: a refund that left a remainder would leave the same question open again.
     * {@code reference} is the record of the outgoing transfer, so the refund can be found in the
     * bank statement; {@code note} is why it was returned.
     */
    @Transactional
    public void refund(String cashApplicationId, String note, String reference, String actor) {
        requireActor(actor);
        String why = required(note, "note", NOTE_MAX);
        String proof = required(reference, "reference", REFERENCE_MAX);
        CashApplication application = loadHeld(cashApplicationId);
        BigDecimal held = application.heldAmount();
        boolean partAllocated = !application.getLines().isEmpty();
        application.setRefundedAmount(held);
        application.setRefundedAt(Instant.now(clock));
        application.setRefundNote(why);
        application.setRefundReference(proof);
        application.setStatus(partAllocated ? CashApplicationStatus.APPLIED : CashApplicationStatus.REFUNDED);
        cashApplicationRepository.save(application);
        Charge charge = application.getCharge();
        auditService.record("UNAPPLIED_CASH_REFUNDED", "CashApplication", application.getId(),
                "ref=" + application.getPaymentReference() + " refunded=" + held
                        + " of=" + application.getAmount() + " refundReference=" + proof
                        + (charge == null ? "" : " va=" + charge.getVaNumber())
                        + " by=" + actor + " note=" + why);
    }

    private CashApplication load(String id) {
        return cashApplicationRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Cash application not found: " + id));
    }

    private CashApplication loadHeld(String id) {
        CashApplication application = load(id);
        if (application.heldAmount().signum() <= 0) {
            throw new InvalidRequestException("Payment " + application.getPaymentReference() + " is "
                    + application.getStatus() + " and holds no unapplied money");
        }
        return application;
    }

    private static void requireActor(String actor) {
        if (actor == null || actor.isBlank()) {
            throw new InvalidRequestException("The person deciding must be identified");
        }
    }

    private static String required(String value, String name, int max) {
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException(name + " is required");
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new InvalidRequestException(name + " is longer than " + max + " characters");
        }
        return trimmed;
    }
}
