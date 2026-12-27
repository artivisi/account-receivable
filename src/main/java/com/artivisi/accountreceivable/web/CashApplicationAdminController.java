package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.dto.CashApplicationListItem;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.service.ReceivableReviewService;
import com.artivisi.accountreceivable.service.CollectionService;
import com.artivisi.accountreceivable.service.UnappliedCashService;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/cash-applications")
public class CashApplicationAdminController {

    private static final int SIZE = 20;

    private final CollectionService service;
    private final ReceivableReviewService reviewService;
    private final UnappliedCashService unappliedCash;
    private final com.artivisi.accountreceivable.service.UpstreamBookingService upstreamBookings;

    public CashApplicationAdminController(CollectionService service,
                                          ReceivableReviewService reviewService,
                                          UnappliedCashService unappliedCash,
                                          com.artivisi.accountreceivable.service.UpstreamBookingService upstreamBookings) {
        this.upstreamBookings = upstreamBookings;
        this.service = service;
        this.reviewService = reviewService;
        this.unappliedCash = unappliedCash;
    }

    @GetMapping
    public String list(@RequestParam(required = false) CashApplicationStatus status,
                       @RequestParam(defaultValue = "0") int page,
                       Model model) {
        Page<CashApplicationListItem> pageInfo = service.listCashApplications(
                status, PageRequest.of(page, SIZE, Sort.by("receivedAt").descending()));
        model.addAttribute("cashApplications", pageInfo.getContent());
        model.addAttribute("pageInfo", pageInfo);
        model.addAttribute("unappliedCount", service.countUnappliedCashApplications());
        model.addAttribute("statusFilter", status);
        model.addAttribute("upstreamMissingCount", reviewService.countUpstreamMissing());
        return "admin/cash-application/list";
    }

    /**
     * Payments the originating billing system never booked. A separate worklist rather than a filter
     * on the table above, because the row's problem is not its own status — every one of these is
     * APPLIED and correct here — and the action is different: someone records it in the other
     * system, then says so.
     */
    @GetMapping("/upstream-missing")
    public String upstreamMissing(@RequestParam(defaultValue = "0") int page, Model model) {
        Page<CashApplication> result = reviewService.upstreamMissing(
                PageRequest.of(Math.max(page, 0), SIZE));
        model.addAttribute("rows", result.getContent());
        model.addAttribute("sourceApps", upstreamBookings.sourceAppOfPayments(
                result.getContent().stream().map(CashApplication::getId).toList()));
        model.addAttribute("pageInfo", result);
        model.addAttribute("total", reviewService.countUpstreamMissing());
        return "admin/cash-application/upstream-missing";
    }

    @PostMapping("/{id}/upstream-cleared")
    public String clearUpstream(@PathVariable String id,
                                @RequestParam(required = false) String note,
                                RedirectAttributes ra) {
        try {
            reviewService.clearUpstreamMissing(id, note);
            ra.addFlashAttribute("msg", "Ditandai sudah dicatat di aplikasi penagih");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/cash-applications/upstream-missing";
    }

    /**
     * One payment: where its money went and, while some is held, the actions that move it. Readable
     * with VIEW_RECEIVABLES; the three POSTs below need the RESOLVE_UNAPPLIED_CASH authority, enforced in
     * {@code SecurityConfig} and not here.
     */
    @GetMapping("/{id}")
    public String detail(@PathVariable String id, Model model) {
        model.addAttribute("cash", unappliedCash.detail(id));
        upstreamBookings.bookingOf(id).ifPresent(b -> model.addAttribute("upstreamBooking", b));
        return "admin/cash-application/detail";
    }

    @PostMapping("/{id}/debtor")
    public String assignDebtor(@PathVariable String id, @RequestParam String debtorCode,
                               @RequestParam String vaNumber, @RequestParam String bank,
                               @RequestParam String note, Principal principal, RedirectAttributes ra) {
        try {
            unappliedCash.assignDebtor(id, debtorCode, vaNumber, bank, note, principal.getName());
            ra.addFlashAttribute("msg", "Debitur " + debtorCode.trim() + " ditetapkan untuk pembayaran ini");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/cash-applications/" + id;
    }

    /**
     * The form posts one {@code invoiceId} and one {@code amount} per listed invoice, in the same
     * order. A blank amount means that invoice receives nothing; anything else must be a number.
     */
    @PostMapping("/{id}/allocate")
    public String allocate(@PathVariable String id, @RequestParam List<String> invoiceId,
                           @RequestParam List<String> amount, Principal principal, RedirectAttributes ra) {
        try {
            if (invoiceId.size() != amount.size()) {
                throw new InvalidRequestException("The form sent " + invoiceId.size() + " invoices and "
                        + amount.size() + " amounts");
            }
            List<UnappliedCashService.Allocation> allocations = new ArrayList<>();
            for (int i = 0; i < invoiceId.size(); i++) {
                String typed = amount.get(i).trim();
                if (typed.isEmpty()) {
                    continue;
                }
                try {
                    allocations.add(new UnappliedCashService.Allocation(invoiceId.get(i), new BigDecimal(typed)));
                } catch (NumberFormatException e) {
                    throw new InvalidRequestException("Not an amount: " + typed);
                }
            }
            unappliedCash.allocate(id, allocations, principal.getName());
            ra.addFlashAttribute("msg", "Alokasi sudah disimpan");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/cash-applications/" + id;
    }

    @PostMapping("/{id}/refund")
    public String refund(@PathVariable String id, @RequestParam String note, @RequestParam String reference,
                         Principal principal, RedirectAttributes ra) {
        try {
            unappliedCash.refund(id, note, reference, principal.getName());
            ra.addFlashAttribute("msg", "Pengembalian dana sudah dicatat");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/cash-applications/" + id;
    }
}
