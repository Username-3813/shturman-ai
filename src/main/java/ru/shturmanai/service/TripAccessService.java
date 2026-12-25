package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.entity.Invitation;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripMember;
import ru.shturmanai.entity.TripMemberRole;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.ForbiddenException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.InvitationRepository;
import ru.shturmanai.repository.TripMemberRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Доступ к поездке и права участников (ТЗ 5.0, раздел 0.7, НФТ-001, V5-07).
 *
 * Матрица прав 0.7:
 * <ul>
 *   <li>владелец: всё — просмотр, изменения, приглашения, удаление;</li>
 *   <li>участник: просмотр плана, карты, расписания и общего бюджета,
 *       общий AI-чат с предложениями; менять маршрут, статусы, расходы
 *       и утверждать предложения не может;</li>
 *   <li>посторонний: доступ запрещён (НФТ-001, НФТ-027, КА-014).</li>
 * </ul>
 */
@Service
public class TripAccessService {

    /** Расчётное допущение 5.0: до 6 аккаунтов вместе с владельцем (настраивается). */
    public static final int MAX_MEMBERS_DEFAULT = 6;

    private final TripRepository tripRepository;
    private final TripMemberRepository memberRepository;
    private final InvitationRepository invitationRepository;
    private final UserRepository userRepository;
    private final SettingsService settingsService;
    private final AuditService auditService;

    public TripAccessService(TripRepository tripRepository,
                             TripMemberRepository memberRepository,
                             InvitationRepository invitationRepository,
                             UserRepository userRepository,
                             SettingsService settingsService,
                             AuditService auditService) {
        this.tripRepository = tripRepository;
        this.memberRepository = memberRepository;
        this.invitationRepository = invitationRepository;
        this.userRepository = userRepository;
        this.settingsService = settingsService;
        this.auditService = auditService;
    }

    // ------------------------------------------------------------------
    // Проверки прав
    // ------------------------------------------------------------------

    /** Поездка доступна владельцу и участникам; посторонним — 404 (не раскрываем существование). */
    @Transactional(readOnly = true)
    public Trip readable(Long userId, Long tripId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (trip.getOwnerId().equals(userId)) return trip;
        if (memberRepository.existsByTripIdAndUserId(tripId, userId)) return trip;
        throw new NotFoundException("Поездка не найдена");
    }

    /** Запись сообщения и смена членства сериализуются одной блокировкой trips. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Trip lockReadable(Long userId,Long tripId) {
        tripRepository.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        return readable(userId,tripId);
    }

    /** Мутация доступна только владельцу (0.7). Участник получает 403. */
    @Transactional(readOnly = true)
    public Trip editable(Long userId, Long tripId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (!trip.getOwnerId().equals(userId)) {
            if (memberRepository.existsByTripIdAndUserId(tripId, userId)) {
                throw new ForbiddenException(
                        "Только владелец может изменять маршрут, статусы и расходы поездки");
            }
            throw new NotFoundException("Поездка не найдена");
        }
        return trip;
    }

    /** true, если пользователь — участник (не владелец) поездки. */
    @Transactional(readOnly = true)
    public boolean isParticipant(Long tripId, Long userId) {
        return memberRepository.existsByTripIdAndUserIdAndRole(tripId, userId, TripMemberRole.PARTICIPANT);
    }

    /** Роль пользователя в поездке; null — посторонний. */
    @Transactional(readOnly = true)
    public TripMemberRole roleOf(Long tripId, Long userId) {
        Trip trip = tripRepository.findById(tripId).orElse(null);
        if (trip == null) return null;
        if (trip.getOwnerId().equals(userId)) return TripMemberRole.OWNER;
        return memberRepository.existsByTripIdAndUserIdAndRole(tripId, userId, TripMemberRole.PARTICIPANT)
                ? TripMemberRole.PARTICIPANT : null;
    }

    // ------------------------------------------------------------------
    // Приглашения (V5-07)
    // ------------------------------------------------------------------

    /**
     * Владелец выдаёт приглашение: уникальная ссылка сроком на 24 часа (0.7).
     * Сырой токен возвращается один раз; в БД хранится только SHA-256 хеш.
     */
    @Transactional
    public CreatedInvitation createInvitation(Long ownerId, Long tripId) {
        tripRepository.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        Trip trip = editable(ownerId, tripId);
        if (1 + memberRepository.countByTripIdAndRole(tripId, TripMemberRole.PARTICIPANT) >= maxMembers()) {
            throw new BusinessRuleException(
                    "Достигнут предел участников поездки (" + maxMembers() + " вместе с владельцем)");
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        Invitation invitation = new Invitation();
        invitation.setTripId(tripId);
        invitation.setTokenHash(sha256(token));
        invitation.setCreatedBy(ownerId);
        invitation.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(24));
        invitationRepository.save(invitation);

        auditService.record(ownerId, AuditEvent.ActorType.USER, "INVITATION_CREATED",
                "TRIP", tripId, Map.of("invitationId", String.valueOf(invitation.getId())));
        return new CreatedInvitation(invitation.getId(), token, invitation.getExpiresAt());
    }

    public record CreatedInvitation(Long invitationId, String token, LocalDateTime expiresAt) {
    }

    /**
     * Атомарный расход приглашения (V5-07): одновременно проверяется срок,
     * отзыв, однократность и наличие места. Успех один: параллельный вызов
     * с тем же токеном отклоняется.
     */
    @Transactional
    public Trip acceptInvitation(Long userId, String token) {
        if (token == null || token.isBlank()) {
            throw new BadRequestException("Токен приглашения обязателен");
        }
        Invitation invitation = invitationRepository.findByTokenHash(sha256(token.trim()))
                .orElseThrow(() -> new NotFoundException("Приглашение не найдено или недействительно"));
        if (invitation.getRevokedAt() != null) {
            throw new BusinessRuleException("Приглашение отозвано владельцем");
        }
        if (invitation.getExpiresAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new BusinessRuleException("Срок действия приглашения истёк (24 часа)");
        }
        Long tripId = invitation.getTripId();
        Trip trip = tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (trip.getOwnerId().equals(userId)
                || memberRepository.existsByTripIdAndUserId(tripId, userId)) {
            throw new BusinessRuleException("Пользователь уже имеет доступ к поездке");
        }
        // Атомарный расход: UPDATE ... WHERE used_at IS NULL AND revoked_at IS NULL AND expires_at > NOW()
        int consumed = invitationRepository.consume(tokenHashOf(token), userId, LocalDateTime.now(ZoneOffset.UTC));
        if (consumed == 0) {
            throw new ConflictException("Приглашение уже использовано, отозвано или истекло");
        }
        if (1 + memberRepository.countByTripIdAndRole(tripId, TripMemberRole.PARTICIPANT) >= maxMembers()) {
            throw new BusinessRuleException(
                    "Группа заполнена: предел " + maxMembers() + " участников вместе с владельцем");
        }
        TripMember member = new TripMember();
        member.setTripId(tripId);
        member.setUserId(userId);
        member.setRole(TripMemberRole.PARTICIPANT);
        member.setCreatedBy(invitation.getCreatedBy());
        memberRepository.save(member);
        trip.touchRoute();

        auditService.record(userId, AuditEvent.ActorType.USER, "INVITATION_ACCEPTED",
                "TRIP", tripId, Map.of("invitationId", String.valueOf(invitation.getId())));
        return trip;
    }

    /** Владелец отзывает неиспользованное приглашение (0.7). */
    @Transactional
    public void revokeInvitation(Long ownerId, Long tripId, Long invitationId) {
        editable(ownerId, tripId);
        tripRepository.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        Invitation invitation = invitationRepository.findById(invitationId)
                .filter(inv -> inv.getTripId().equals(tripId))
                .orElseThrow(() -> new NotFoundException("Приглашение не найдено"));
        if (invitation.getUsedAt() != null) {
            throw new BusinessRuleException("Использованное приглашение нельзя отозвать");
        }
        if (invitation.getRevokedAt() == null) {
            invitation.setRevokedAt(LocalDateTime.now(ZoneOffset.UTC));
            invitationRepository.save(invitation);
            auditService.record(ownerId, AuditEvent.ActorType.USER, "INVITATION_REVOKED",
                    "TRIP", tripId, Map.of("invitationId", invitationId));
        }
    }

    /** Владелец отзывает доступ участника. Выход или удаление прекращают доступ (0.7). */
    @Transactional
    public void removeMember(Long actorId, Long tripId, Long memberUserId) {
        tripRepository.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        Trip trip = editable(actorId, tripId);
        if (trip.getOwnerId().equals(memberUserId)) {
            throw new BusinessRuleException("Владельца нельзя исключить из поездки");
        }
        memberRepository.findByTripIdAndUserId(tripId, memberUserId)
                .orElseThrow(() -> new NotFoundException("Участник не найден"));
        memberRepository.deleteByTripIdAndUserId(tripId, memberUserId);
        trip.touchRoute();
        auditService.record(actorId, AuditEvent.ActorType.USER, "MEMBER_REMOVED",
                "TRIP", tripId, Map.of("memberUserId", memberUserId));
    }

    /** Участник сам покидает группу (0.7: «Самостоятельно покинуть группу — Да»). */
    @Transactional
    public void leaveGroup(Long userId, Long tripId) {
        Trip trip = tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (trip.getOwnerId().equals(userId)) {
            throw new BusinessRuleException("Владелец управляет поездкой и не может её покинуть");
        }
        if (!memberRepository.existsByTripIdAndUserId(tripId, userId)) {
            throw new NotFoundException("Вы не участник этой поездки");
        }
        memberRepository.deleteByTripIdAndUserId(tripId, userId);
        trip.touchRoute();
        auditService.record(userId, AuditEvent.ActorType.USER, "MEMBER_LEFT",
                "TRIP", tripId, Map.of());
    }

    /** Список участников вместе с владельцем (0.7). */
    @Transactional(readOnly = true)
    public List<TripMember> members(Long userId, Long tripId) {
        Trip trip = readable(userId, tripId);
        TripMember owner = TripMember.ownerView(trip);
        var result = new java.util.ArrayList<TripMember>();
        result.add(owner);
        memberRepository.findByTripIdOrderByCreatedAtAsc(tripId).stream()
                .filter(m -> m.getRole() == TripMemberRole.PARTICIPANT && !m.getUserId().equals(trip.getOwnerId()))
                .forEach(result::add);
        return List.copyOf(result);
    }

    /** Предел участников: 6 вместе с владельцем, настраивается (0.7, 26). */
    public int maxMembers() {
        return settingsService.getInt("app.trips.max-members", MAX_MEMBERS_DEFAULT);
    }

    private String tokenHashOf(String token) {
        return sha256(token.trim());
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }
}
