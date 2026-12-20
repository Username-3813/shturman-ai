package ru.shturmanai.service;

import ru.shturmanai.ai.AiClient;
import ru.shturmanai.ai.ChatRequest;
import ru.shturmanai.ai.ChatResponse;
import ru.shturmanai.dto.request.SendChatMessageRequest;
import ru.shturmanai.dto.response.ChatExchangeResponse;
import ru.shturmanai.dto.response.ChatMessageResponse;
import ru.shturmanai.entity.ChatMessage;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.repository.ChatMessageRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final TripService tripService;
    private final ChatStore chatStore;
    private final AiClient aiClient;
    private final ChatMessageRepository chatMessageRepository;
    private final JsonMapper jsonMapper;
    private final long timeoutSeconds;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatService(TripService tripService,
                       ChatStore chatStore,
                       AiClient aiClient,
                       ChatMessageRepository chatMessageRepository,
                       JsonMapper jsonMapper,
                       @Value("${app.ai.chat-timeout-seconds}") long timeoutSeconds) {
        this.tripService = tripService;
        this.chatStore = chatStore;
        this.aiClient = aiClient;
        this.chatMessageRepository = chatMessageRepository;
        this.jsonMapper = jsonMapper;
        this.timeoutSeconds = timeoutSeconds;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @Transactional(readOnly = true)
    public Page<ChatMessage> history(Long userId, Long tripId, int page, int size) {
        tripService.getOwned(userId, tripId);
        if (page < 0) {
            throw new BadRequestException("Номер страницы не может быть отрицательным");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Размер страницы должен быть от 1 до " + MAX_PAGE_SIZE);
        }
        Sort order = Sort.by("createdAt").and(Sort.by("id"));
        return chatMessageRepository.findByTripId(tripId, PageRequest.of(page, size, order));
    }

    public ChatExchangeResponse send(Long userId, Long tripId, SendChatMessageRequest request) {
        tripService.getOwnedEditable(userId, tripId);

        ChatMessage userMessage = chatStore.saveUserMessage(userId, tripId, request.dayPlanId(), request.content());
        ChatRequest chatRequest = chatStore.buildRequest(
                tripId, request.dayPlanId(), userMessage.getContent(), userMessage.getId());

        ChatResponse response = callAi(chatRequest);
        ChatMessage aiMessage = chatStore.saveAiReply(tripId, request.dayPlanId(), response);
        return new ChatExchangeResponse(toResponse(userMessage), toResponse(aiMessage));
    }

    public ChatMessageResponse toResponse(ChatMessage message) {
        Map<String, Object> metadata = null;
        if (message.getMetadata() != null && !message.getMetadata().isBlank()) {
            try {
                metadata = jsonMapper.readValue(message.getMetadata(), new TypeReference<Map<String, Object>>() {
                });
            } catch (JacksonException e) {
                log.warn("Не удалось прочитать metadata сообщения {}", message.getId());
            }
        }
        return ChatMessageResponse.from(message, metadata);
    }

    private ChatResponse callAi(ChatRequest request) {
        CompletableFuture<ChatResponse> future = CompletableFuture.supplyAsync(
                () -> aiClient.chat(request), executor);
        try {
            ChatResponse response = future.get(timeoutSeconds, TimeUnit.SECONDS);
            if (response == null) {
                throw new ExternalServiceException("AI вернул пустой ответ. Повтори позже");
            }
            return response;
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("AI не ответил за {} сек. по поездке {}", timeoutSeconds, request.tripId());
            throw new ExternalServiceException("AI не ответил вовремя. Повтори позже");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ExternalServiceException external) {
                throw external;
            }
            log.error("Ошибка AI в чате поездки {}", request.tripId(), e.getCause());
            throw new ExternalServiceException("AI временно недоступен. Повтори позже");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExternalServiceException("Ответ AI прерван. Повтори позже");
        }
    }
}