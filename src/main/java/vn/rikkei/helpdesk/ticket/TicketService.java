package vn.rikkei.helpdesk.ticket;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.common.BadRequestException;
import vn.rikkei.helpdesk.common.BusinessException;
import vn.rikkei.helpdesk.common.PageResponse;
import vn.rikkei.helpdesk.common.ResourceNotFoundException;

@Service
@Transactional
public class TicketService {

    /** Các bước chuyển trạng thái được phép. */
    static final Map<String, List<String>> CHUYEN = Map.of(
            "OPEN", List.of("IN_PROGRESS"),
            "IN_PROGRESS", List.of("RESOLVED"),
            "RESOLVED", List.of("CLOSED", "IN_PROGRESS"),
            "CLOSED", List.of());

    private static final Map<String, Long> SLA_HOURS = Map.of(
            "URGENT", 4L, "HIGH", 24L, "MEDIUM", 72L, "LOW", 168L);

    private final TicketRepository ticketRepository;

    public TicketService(TicketRepository ticketRepository) {
        this.ticketRepository = ticketRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TicketResponse> search(String status, String priority, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new BadRequestException("page phải >= 0, size từ 1 đến 50");
        }
        PageRequest p = PageRequest.of(page, size,
                Sort.by("createdAt").descending().and(Sort.by("id").descending()));
        return PageResponse.from(ticketRepository.search(status, priority, p).map(TicketResponse::from));
    }

    @Transactional(readOnly = true)
    public TicketResponse getById(Long id) {
        return TicketResponse.from(tim(id));
    }

    public TicketResponse create(CreateTicketRequest req) {
        Ticket t = new Ticket();
        t.setCustomerEmail(req.customerEmail().trim().toLowerCase());
        t.setSubject(req.subject().trim());
        t.setBody(req.body().trim());
        t.setPriority(req.priority() == null ? "MEDIUM" : req.priority());
        t.setStatus("OPEN");
        t.setCreatedAt(LocalDateTime.now().withNano(0));
        return TicketResponse.from(ticketRepository.save(t));
    }

    public TicketResponse changeStatus(Long id, String moi) {
        Ticket t = tim(id);
        if (!CHUYEN.get(t.getStatus()).contains(moi)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                    "Không chuyển được từ " + t.getStatus() + " sang " + moi);
        }
        t.setStatus(moi);
        if (moi.equals("RESOLVED")) {
            t.setResolvedAt(LocalDateTime.now().withNano(0));
        }
        if (moi.equals("IN_PROGRESS")) {
            t.setResolvedAt(null);
        }
        return TicketResponse.from(t);
    }

    public TicketResponse assign(Long id, AssignTicketRequest request) {
        Ticket ticket = tim(id);
        if (!List.of("OPEN", "IN_PROGRESS").contains(ticket.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Chỉ phân công được yêu cầu đang OPEN hoặc IN_PROGRESS");
        }
        ticket.setAssignee(request.assignee().trim().toLowerCase(Locale.ROOT));
        if ("OPEN".equals(ticket.getStatus())) {
            ticket.setStatus("IN_PROGRESS");
        }
        return TicketResponse.from(ticket);
    }

    @Transactional(readOnly = true)
    public List<SlaBreachResponse> slaBreaches() {
        LocalDateTime now = LocalDateTime.now();
        List<SlaBreachResponse> breaches = new ArrayList<>();
        for (Ticket ticket : ticketRepository.findByStatusIn(List.of("OPEN", "IN_PROGRESS"))) {
            long slaHours = SLA_HOURS.get(ticket.getPriority());
            long hoursOpen = Duration.between(ticket.getCreatedAt(), now).toHours();
            if (hoursOpen > slaHours) {
                breaches.add(new SlaBreachResponse(ticket.getId(), ticket.getSubject(), ticket.getPriority(),
                        ticket.getStatus(), ticket.getCreatedAt(), hoursOpen, slaHours));
            }
        }
        breaches.sort(Comparator.comparingLong((SlaBreachResponse item) -> item.hoursOpen() - item.slaHours())
                .reversed()
                .thenComparing(SlaBreachResponse::id));
        return breaches;
    }

    @Transactional(readOnly = true)
    public TicketStats stats() {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        byStatus.put("OPEN", 0L);
        byStatus.put("IN_PROGRESS", 0L);
        byStatus.put("RESOLVED", 0L);
        byStatus.put("CLOSED", 0L);

        Map<String, Long> byPriority = new LinkedHashMap<>();
        byPriority.put("LOW", 0L);
        byPriority.put("MEDIUM", 0L);
        byPriority.put("HIGH", 0L);
        byPriority.put("URGENT", 0L);

        List<Ticket> tickets = ticketRepository.findAll();
        for (Ticket ticket : tickets) {
            byStatus.computeIfPresent(ticket.getStatus(), (key, count) -> count + 1);
            byPriority.computeIfPresent(ticket.getPriority(), (key, count) -> count + 1);
        }
        return new TicketStats(tickets.size(), byStatus, byPriority);
    }

    Ticket tim(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu hỗ trợ id=" + id));
    }
}
