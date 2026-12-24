package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Сообщение пользователя в чат поездки")
public record SendChatMessageRequest(

        @Schema(description = "Текст сообщения", example = "Замени ужин на более бюджетное место")
        @NotBlank(message = "не должен быть пустым")
        @Size(max = 2000, message = "не должен быть длиннее 2000 символов")
        String content,

        @Schema(description = "Номер дня маршрута, к которому относится сообщение. Необязательно", example = "1")
        Long dayPlanId,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean useTravelerProfile
) {
    public SendChatMessageRequest(String content,Long dayPlanId) { this(content,dayPlanId,null); }

}