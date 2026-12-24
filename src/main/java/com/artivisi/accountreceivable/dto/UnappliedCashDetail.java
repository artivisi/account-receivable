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
        List<Line> lines,
        List<Payable> payable,
        List<History> history
) {
    public record Line(String invoiceId, String label, BigDecimal amount) {
    }

    public record Payable(String invoiceId, String invoiceNumber, String typeName, LocalDate dueDate,
                          PaymentStatus status, boolean installment, BigDecimal outstanding) {
    }

    public record History(Instant at, String actor, String eventType, String detail) {
    }

    public static UnappliedCashDetail from(CashApplication c, Debtor debtor, List<Invoice> payable,
                                           List<AuditEvent> history) {
        return new UnappliedCashDetail(
                c.getId(), c.getPaymentReference(), c.getStatus(), c.getAmount(), c.allocatedAmount(),
                c.getRefundedAmount(), c.heldAmount(), c.getCurrency(), c.getReceivedAt(), c.getNote(),
                c.vaNumberOrNull(), c.bankOrNull(),
                debtor == null ? null : debtor.getCode(), debtor == null ? null : debtor.getName(),
                c.getCharge() == null && c.getLines().isEmpty() && c.heldAmount().signum() > 0,
                c.getRefundedAt(), c.getRefundNote(), c.getRefundReference(),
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
