package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Пара сообщений: вопрос пользователя и ответ AI")
public record ChatExchangeResponse(ChatMessageResponse userMessage, ChatMessageResponse aiMessage) {
}