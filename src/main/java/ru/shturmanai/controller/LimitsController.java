package ru.shturmanai.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.shturmanai.dto.response.MyLimitsResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.quota.MyLimitsService;

/**
 * «Мои лимиты» (ТЗ 5.0, 0.9): остатки дня, месяца, резерва путешественника
 * и время восстановления. Пример подписи полной генерации: «Осталась 1 из 2 за сутки».
 */
@RestController
@RequestMapping("/api/v1/limits")
@Tag(name = "Limits", description = "Раздельные квоты и резерв путешественника (0.9)")
public class LimitsController {

    private final MyLimitsService myLimitsService;

    public LimitsController(MyLimitsService myLimitsService) {
        this.myLimitsService = myLimitsService;
    }

    @GetMapping
    @Operation(summary = "Мои лимиты",
            description = "Остатки суточных и месячных квот, резерв путешественника в даты активной поездки, "
                    + "время сброса (00:00 UTC) в местном времени")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Состояние лимитов"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен")
    })
    public ResponseEntity<MyLimitsResponse> my(
            @AuthenticationPrincipal AuthUser authUser) {
        return ResponseEntity.ok(myLimitsService.limits(authUser.id()));
    }
}
