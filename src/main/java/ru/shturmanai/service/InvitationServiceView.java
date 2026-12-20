package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.InvitationResponse;
import ru.shturmanai.repository.InvitationRepository;

import java.util.List;

/**
 * Просмотр списка приглашений поездки (0.7): статусы PENDING, USED,
 * REVOKED, EXPIRED без раскрытия токенов.
 */
@Service
public class InvitationServiceView {

    private final InvitationRepository invitationRepository;

    public InvitationServiceView(InvitationRepository invitationRepository) {
        this.invitationRepository = invitationRepository;
    }

    @Transactional(readOnly = true)
    public List<InvitationResponse> list(Long tripId) {
        return invitationRepository.findByTripIdOrderByCreatedAtDesc(tripId).stream()
                .map(InvitationResponse::from)
                .toList();
    }
}
