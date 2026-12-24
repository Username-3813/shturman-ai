package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Пара сообщений: вопрос пользователя и ответ AI")
public record ChatExchangeResponse(ChatMessageResponse userMessage, ChatMessageResponse aiMessage,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean travelerProfileUsed) {
    public ChatExchangeResponse(ChatMessageResponse userMessage,ChatMessageResponse aiMessage) {
        this(userMessage,aiMessage,null);
    }
}