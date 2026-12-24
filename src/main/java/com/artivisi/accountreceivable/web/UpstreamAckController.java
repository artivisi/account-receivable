package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.service.ReceivableReviewService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where an external reconciliation check reports that the originating billing system never booked a
 * payment we accepted.
 *
 * <p>Keyed on the gateway payment reference rather than our own id, because that reference is the
 * only identifier the two systems share — a checker comparing them has it in hand and should not
 * have to look anything up here first.
 */
@RestController
public class UpstreamAckController {

    private final ReceivableReviewService service;

    private final com.artivisi.accountreceivable.service.UpstreamBookingService bookings;

    public UpstreamAckController(ReceivableReviewService service,
                                 com.artivisi.accountreceivable.service.UpstreamBookingService bookings) {
        this.service = service;
        this.bookings = bookings;
    }

    /** Idempotent per reference, so a daily check can re-report an unresolved divergence safely. */
    @PostMapping("/api/cash-applications/{reference}/upstream-missing")
    public ResponseEntity<Void> flagMissing(@PathVariable String reference,
                                            @RequestParam String note) {
        service.flagUpstreamMissing(reference, note);
        return ResponseEntity.noContent().build();
    }

    /** Body of {@link #recordBooking}. */
    public record BookingRequest(String transactionId) {
    }

    /**
     * The calling application states that it booked this payment, and under which of its own
     * transactions. Idempotent for the same client and transaction id; 409 for a different one.
     */
    @PutMapping("/api/payments/{reference}/upstream-booking")
    public ResponseEntity<Void> recordBooking(@PathVariable String reference,
                                              @RequestBody BookingRequest request) {
        bookings.recordBooking(reference, request.transactionId());
        return ResponseEntity.noContent().build();
    }
}
