package com.artivisi.accountreceivable.dto;

import com.artivisi.accountreceivable.entity.AuditEvent;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationLine;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.entity.Debtor;
import com.artivisi.accountreceivable.entity.Installment;
import com.artivisi.accountreceivable.entity.Invoice;
import com.artivisi.accountreceivable.entity.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One payment as the resolution screen shows it: what was received, where each part of it went,
 * what is still held, and — while something is — the debtor's invoices it could go to.
 * {@code debtorCode} is null for a payment that names no charge and has no debtor assigned yet;
 * {@code assignable} says whether the debtor is the operator's to state.
 */
public record UnappliedCashDetail(
        String id,
        String paymentReference,
        CashApplicationStatus status,
        BigDecimal amount,
        BigDecimal allocated,
        BigDecimal refunded,
        BigDecimal held,
        String currency,
        Instant receivedAt,
        String note,
        String vaNumber,
        String bank,
        String debtorCode,
        String debtorName,
        boolean assignable,
        Instant refundedAt,
        String refundNote,
        String refundReference,
        Origin origin,
        List<Line> lines,
        List<Payable> payable,
        List<History> history
) {
    /**
     * Why the payment was parked, taken apart for the screen. {@code cause} is one of CANCELLED,
     * WRITTEN_OFF, PAID, INSTALLMENT_CLOSED, OVER_PAYMENT, NO_CHARGE, or null when the note is not
     * one this version writes (a migrated row), in which case only the note itself is shown. The
     * invoice figures are the invoice as it is now, not as it was when the payment arrived.
     */
    public record Origin(String cause, String invoiceId, String invoiceNumber, PaymentStatus invoiceStatus,
                         BigDecimal invoiceOutstanding, String chargeStatus, Cancellation cancellation) {
    }

    /**
     * The recorded cancellation of the invoice the payment was made on. {@code replacedBy*} is the
     * invoice that took its place when the cancellation names one; {@code replacedById} is null when
     * that number is not an invoice in these books.
     */
    public record Cancellation(Instant at, String reason, String replacedByNumber, String replacedById,
                               PaymentStatus replacedByStatus, BigDecimal replacedByOutstanding,
                               String note, String reference, String decidedBy, String raw) {
    }

    public record Line(String invoiceId, String label, BigDecimal amount) {
    }

    public record Payable(String invoiceId, String invoiceNumber, String typeName, LocalDate dueDate,
                          PaymentStatus status, boolean installment, BigDecimal outstanding) {
    }

    public record History(Instant at, String actor, String eventType, String detail) {
    }

    public static UnappliedCashDetail from(CashApplication c, Debtor debtor, Origin origin, List<Invoice> payable,
                                           List<AuditEvent> history) {
        return new UnappliedCashDetail(
                c.getId(), c.getPaymentReference(), c.getStatus(), c.getAmount(), c.allocatedAmount(),
                c.getRefundedAmount(), c.heldAmount(), c.getCurrency(), c.getReceivedAt(), c.getNote(),
                c.vaNumberOrNull(), c.bankOrNull(),
                debtor == null ? null : debtor.getCode(), debtor == null ? null : debtor.getName(),
                c.getCharge() == null && c.getLines().isEmpty() && c.heldAmount().signum() > 0,
                c.getRefundedAt(), c.getRefundNote(), c.getRefundReference(), origin,
                c.getLines().stream().map(UnappliedCashDetail::line).toList(),
                payable.stream().map(i -> new Payable(i.getId(), i.getInvoiceNumber(), i.getInvoiceType().getName(),
                        i.getDueDate(), i.getPaymentStatus(), i.isInstallment(), i.getOutstanding())).toList(),
                history.stream().map(e -> new History(e.getCreatedAt(), e.getActor(), e.getEventType(), e.getDetail()))
                        .toList());
    }

    private static Line line(CashApplicationLine line) {
        if (line.getInvoice() != null) {
            return new Line(line.getInvoice().getId(), line.getInvoice().getInvoiceNumber(), line.getAllocatedAmount());
        }
        Installment installment = line.getInstallment();
        Invoice invoice = installment.getSchedule().getInvoice();
        return new Line(invoice.getId(), invoice.getInvoiceNumber() + " · cicilan " + installment.getSequence()
                + "/" + installment.getSchedule().getInstallmentCount(), line.getAllocatedAmount());
    }
}
