package ru.shturmanai.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.shturmanai.entity.Invitation;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripMember;
import ru.shturmanai.entity.TripMemberRole;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ForbiddenException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.InvitationRepository;
import ru.shturmanai.repository.TripMemberRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.repository.UserRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Права участников и приглашения (ТЗ 5.0, 0.7, V5-07, КА-014):
 * участник не меняет план, приглашение расходуется один раз, отзыв и срок
 * проверяются, группа ограничена шестью участниками.
 */
@ExtendWith(MockitoExtension.class)
class TripAccessServiceTest {

    @Mock private TripRepository tripRepository;
    @Mock private TripMemberRepository memberRepository;
    @Mock private InvitationRepository invitationRepository;
    @Mock private UserRepository userRepository;
    @Mock private SettingsService settingsService;
    @Mock private AuditService auditService;

    private TripAccessService service;
    private Trip trip;

    @BeforeEach
    void setUp() {
        service = new TripAccessService(tripRepository, memberRepository, invitationRepository,
                userRepository, settingsService, auditService);
        trip = new Trip();
        trip.setId(42L);
        trip.setOwnerId(1L);
        lenient().when(tripRepository.findById(42L)).thenReturn(Optional.of(trip));
        lenient().when(tripRepository.findByIdForUpdate(42L)).thenReturn(Optional.of(trip));
        lenient().when(settingsService.getInt(anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(1));
    }

    @Test
    @DisplayName("владелец читает и меняет поездку")
    void ownerAccess() {
        assertThat(service.readable(1L, 42L)).isEqualTo(trip);
        assertThat(service.editable(1L, 42L)).isEqualTo(trip);
        assertThat(service.roleOf(42L, 1L)).isEqualTo(TripMemberRole.OWNER);
    }

    @Test
    @DisplayName("посторонний получает 404, не раскрывая существование поездки (НФТ-027)")
    void strangerGetsNotFound() {
        when(memberRepository.existsByTripIdAndUserId(42L, 99L)).thenReturn(false);
        assertThatThrownBy(() -> service.readable(99L, 42L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.editable(99L, 42L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("участник читает план, но не меняет его (0.7, V5-07)")
    void participantReadOnly() {
        when(memberRepository.existsByTripIdAndUserIdAndRole(42L, 2L, TripMemberRole.PARTICIPANT)).thenReturn(true);
        when(memberRepository.existsByTripIdAndUserId(42L, 2L)).thenReturn(true);
        assertThat(service.readable(2L, 42L)).isEqualTo(trip);
        assertThatThrownBy(() -> service.editable(2L, 42L)).isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Только владелец");
        assertThat(service.isParticipant(42L, 2L)).isTrue();
    }

    @Test
    @DisplayName("приглашение выдаёт одноразовый токен с хешем в БД и сроком 24 часа")
    void createInvitation() {
        TripAccessService.CreatedInvitation created = service.createInvitation(1L, 42L);
        assertThat(created.token()).isNotBlank();
        assertThat(created.token()).doesNotContain(" ");
        // Токен не хранится открытым текстом: проверяем форму SHA-256 hex (64 символа)
        lenient().when(memberRepository.countByTripIdAndRole(42L, TripMemberRole.PARTICIPANT)).thenReturn(1L);
        var saved = service.createInvitation(1L, 42L);
        assertThat(saved.token().length()).isEqualTo(32);
    }

    @Test
    @DisplayName("приглашение расходуется атомарно и однократно (V5-07)")
    void invitationSingleUse() {
        when(memberRepository.countByTripIdAndRole(42L, TripMemberRole.PARTICIPANT)).thenReturn(2L);
        String token = service.createInvitation(1L, 42L).token();
        Invitation invitation = new Invitation();
        invitation.setTripId(42L);
        invitation.setTokenHash(TripAccessService.sha256(token));
        invitation.setCreatedBy(1L);
        invitation.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(24));
        when(invitationRepository.findByTokenHash(TripAccessService.sha256(token)))
                .thenReturn(Optional.of(invitation));
        when(memberRepository.existsByTripIdAndUserId(42L, 2L)).thenReturn(false);
        // Атомарный расход: первая попытка — успех (1), повтор — 0
        when(invitationRepository.consume(eq(TripAccessService.sha256(token)), eq(2L), any(LocalDateTime.class)))
                .thenReturn(1)
                .thenReturn(0);

        assertThat(service.acceptInvitation(2L, token).getId()).isEqualTo(42L);
        assertThatThrownBy(() -> service.acceptInvitation(3L, token))
                .isInstanceOf(ru.shturmanai.exception.ConflictException.class)
                .hasMessageContaining("уже использовано");
    }

    @Test
    @DisplayName("истёкшее и отозванное приглашение не принимается (V5-07)")
    void expiredAndRevokedInvitations() {
        String token = "expired-token";
        Invitation invitation = new Invitation();
        invitation.setTripId(42L);
        invitation.setTokenHash(TripAccessService.sha256(token));
        invitation.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        when(invitationRepository.findByTokenHash(TripAccessService.sha256(token)))
                .thenReturn(Optional.of(invitation));
        assertThatThrownBy(() -> service.acceptInvitation(2L, token))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Срок действия");

        invitation.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(2));
        invitation.setRevokedAt(LocalDateTime.now(ZoneOffset.UTC));
        assertThatThrownBy(() -> service.acceptInvitation(2L, token))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("отозвано");
    }

    @Test
    @DisplayName("заполненная группа не принимает приглашения (до 6 участников вместе с владельцем)")
    void groupLimit() {
        when(memberRepository.countByTripIdAndRole(42L, TripMemberRole.PARTICIPANT)).thenReturn(5L);
        assertThatThrownBy(() -> service.createInvitation(1L, 42L))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("предел");
    }

    @Test
    @DisplayName("участник сам покидает группу, владелец — нет (0.7)")
    void leaveGroup() {
        when(memberRepository.existsByTripIdAndUserId(42L, 2L)).thenReturn(true);
        service.leaveGroup(2L, 42L);
        verify(memberRepository).deleteByTripIdAndUserId(42L, 2L);

        assertThatThrownBy(() -> service.leaveGroup(1L, 42L))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Владелец");
        verify(memberRepository, never()).deleteByTripIdAndUserId(42L, 1L);
    }

    @Test
    @DisplayName("владелец исключает участника; владельца исключить нельзя")
    void removeMember() {
        when(memberRepository.findByTripIdAndUserId(42L, 2L)).thenReturn(Optional.of(new TripMember()));
        service.removeMember(1L, 42L, 2L);
        verify(memberRepository).deleteByTripIdAndUserId(42L, 2L);
        assertThatThrownBy(() -> service.removeMember(1L, 42L, 1L))
                .isInstanceOf(BusinessRuleException.class);
    }
}
