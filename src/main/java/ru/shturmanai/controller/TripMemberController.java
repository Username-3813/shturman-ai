package ru.shturmanai.controller;

import ru.shturmanai.dto.response.InvitationResponse;
import ru.shturmanai.dto.response.TripMemberResponse;
import ru.shturmanai.entity.Invitation;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripMember;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.InvitationServiceView;
import ru.shturmanai.service.TripAccessService;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Совместные поездки (ТЗ 5.0, 0.7, V5-07): приглашения сроком на 24 часа,
 * однократное атомарное использование, отзыв владельцем, права участников.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Trip members", description = "Совместные поездки: участники и приглашения (0.7)")
public class TripMemberController {

    private final TripAccessService accessService;
    private final InvitationServiceView invitationView;
    private final UserRepository userRepository;

    public TripMemberController(TripAccessService accessService,
                                InvitationServiceView invitationView,
                                UserRepository userRepository) {
        this.accessService = accessService;
        this.invitationView = invitationView;
        this.userRepository = userRepository;
    }

    @GetMapping("/trips/{tripId}/members")
    @Operation(summary = "Участники поездки", description = "Владелец и участники с ролями (0.7)")
    public ResponseEntity<List<TripMemberResponse>> members(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        List<TripMember> members = accessService.members(authUser.id(), tripId);
        return ResponseEntity.ok(members.stream()
                .map(m -> TripMemberResponse.from(m, userRepository))
                .toList());
    }

    @PostMapping("/trips/{tripId}/invitations")
    @Operation(summary = "Выдать приглашение",
            description = "Только владелец. Возвращает одноразовую ссылку сроком на 24 часа; "
                    + "сырой токен показывается один раз, в БД хранится хеш")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Приглашение создано"),
            @ApiResponse(responseCode = "403", description = "Только владелец"),
            @ApiResponse(responseCode = "422", description = "Группа заполнена")
    })
    public ResponseEntity<InvitationResponse> createInvitation(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        TripAccessService.CreatedInvitation created = accessService.createInvitation(authUser.id(), tripId);
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
                .body(InvitationResponse.from(created));
    }

    @GetMapping("/trips/{tripId}/invitations")
    @Operation(summary = "Список приглашений поездки", description = "Только владелец: статус каждого приглашения")
    public ResponseEntity<List<InvitationResponse>> listInvitations(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        accessService.editable(authUser.id(), tripId);
        return ResponseEntity.ok(invitationView.list(tripId));
    }

    @DeleteMapping("/trips/{tripId}/invitations/{invitationId}")
    @Operation(summary = "Отозвать приглашение", description = "Только владелец, неиспользованное (0.7)")
    public ResponseEntity<Void> revokeInvitation(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long invitationId) {
        accessService.revokeInvitation(authUser.id(), tripId, invitationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/invitations/accept")
    @Operation(summary = "Принять приглашение",
            description = "Авторизация обязательна. Однократное расходование токена: срок, отзыв, "
                    + "однократность и наличие места проверяются атомарно (V5-07)")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Приглашение принято"),
            @ApiResponse(responseCode = "404", description = "Приглашение не найдено"),
            @ApiResponse(responseCode = "409", description = "Приглашение уже использовано"),
            @ApiResponse(responseCode = "422", description = "Срок истёк, отозвано или группа заполнена")
    })
    public ResponseEntity<TripMemberResponse> accept(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @Valid @RequestBody AcceptInvitationRequest request) {
        Trip trip = accessService.acceptInvitation(authUser.id(), request.token());
        TripMember self = new TripMember();
        self.setTripId(trip.getId());
        self.setUserId(authUser.id());
        return ResponseEntity.ok(TripMemberResponse.of(trip.getId(), authUser.id(),
                ru.shturmanai.entity.TripMemberRole.PARTICIPANT,
                userRepository.findById(authUser.id()).map(u -> u.getFullName()).orElse("Участник")));
    }

    @DeleteMapping("/trips/{tripId}/members/{userId}")
    @Operation(summary = "Исключить участника", description = "Только владелец (0.7)")
    public ResponseEntity<Void> removeMember(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long userId) {
        accessService.removeMember(authUser.id(), tripId, userId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/trips/{tripId}/membership")
    @Operation(summary = "Покинуть поездку", description = "Участник сам покидает группу (0.7)")
    public ResponseEntity<Void> leave(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        accessService.leaveGroup(authUser.id(), tripId);
        return ResponseEntity.noContent().build();
    }

    @Schema(description = "Токен приглашения")
    public record AcceptInvitationRequest(@jakarta.validation.constraints.NotBlank String token) {
    }
}
