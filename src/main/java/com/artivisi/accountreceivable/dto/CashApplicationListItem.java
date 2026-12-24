package com.artivisi.accountreceivable.dto;

import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationLine;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.entity.Debtor;
import com.artivisi.accountreceivable.entity.Installment;
import com.artivisi.accountreceivable.entity.Invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Admin cash-application list row. Unlike {@link CashApplicationResponse} (the webhook REST
 * response), allocations are structured — {@code invoiceId} + label — so the template can link
 * each allocation to its invoice detail. {@code debtorName} comes from the first allocation's
 * invoice, else from the charge the payment was made on or the debtor an operator assigned; null
 * (rendered as a dash) only for a parked payment nobody has attributed yet. {@code held} is what is
 * still neither allocated nor refunded.
 */
public record CashApplicationListItem(
        String id,
        String paymentReference,
        CashApplicationStatus status,
        BigDecimal amount,
        Instant receivedAt,
        String vaNumber,
        String debtorName,
        List<Allocation> allocations,
        BigDecimal held
) {
    public record Allocation(String invoiceId, String label) {
    }

    public static CashApplicationListItem from(CashApplication c) {
        List<Allocation> allocations = c.getLines() == null ? List.of()
                : c.getLines().stream().map(CashApplicationListItem::allocation).toList();
        Debtor debtor = c.debtorOrNull();
        return new CashApplicationListItem(
                c.getId(), c.getPaymentReference(), c.getStatus(), c.getAmount(), c.getReceivedAt(),
                c.getCharge() != null ? c.getCharge().getVaNumber() : null,
                !allocations.isEmpty() ? debtorName(c.getLines().get(0)) : debtor == null ? null : debtor.getName(),
                allocations, c.heldAmount());
    }

    private static Allocation allocation(CashApplicationLine line) {
        if (line.getInvoice() != null) {
            return new Allocation(line.getInvoice().getId(), line.getInvoice().getInvoiceNumber());
        }
        Installment installment = line.getInstallment();
        Invoice invoice = installment.getSchedule().getInvoice();
        return new Allocation(invoice.getId(),
                invoice.getInvoiceNumber()
                        + " · cicilan " + installment.getSequence()
                        + "/" + installment.getSchedule().getInstallmentCount());
    }

    private static String debtorName(CashApplicationLine line) {
        Invoice invoice = line.getInvoice() != null
                ? line.getInvoice()
                : line.getInstallment().getSchedule().getInvoice();
        return invoice.getDebtor().getName();
    }
}
