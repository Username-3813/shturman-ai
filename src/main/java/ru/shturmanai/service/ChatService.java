package ru.shturmanai.service;

import ru.shturmanai.service.provider.ProviderCallContext;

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
    private final TripAccessService accessService;
    private final ChatStore chatStore;
    private final AiClient aiClient;
    private final ChatMessageRepository chatMessageRepository;
    private final ru.shturmanai.service.quota.QuotaService quotaService;
    private final ru.shturmanai.service.SwitchService switchService;
    private final IdempotencyService idempotencyService;
    private final JsonMapper jsonMapper;
    private final ChatExpenseProposalStore expenseProposals;
    private final TravelerProfileService travelerProfiles;
    private final long timeoutSeconds;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatService(TripService tripService,
                       TripAccessService accessService,
                       ChatStore chatStore,
                       AiClient aiClient,
                       ChatMessageRepository chatMessageRepository,
                       ru.shturmanai.service.quota.QuotaService quotaService,
                       ru.shturmanai.service.SwitchService switchService,
                       IdempotencyService idempotencyService,
                       JsonMapper jsonMapper, ChatExpenseProposalStore expenseProposals, TravelerProfileService travelerProfiles,
                       @Value("${app.ai.chat-timeout-seconds}") long timeoutSeconds) {
        this.tripService = tripService;
        this.accessService = accessService;
        this.chatStore = chatStore;
        this.aiClient = aiClient;
        this.chatMessageRepository = chatMessageRepository;
        this.quotaService = quotaService;
        this.switchService = switchService;
        this.idempotencyService = idempotencyService;
        this.jsonMapper = jsonMapper;
        this.expenseProposals = expenseProposals;
        this.travelerProfiles=travelerProfiles;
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

    /**
     * Сообщение в чат поездки (ТЗ 5.0, 0.7, НФТ-046).
     * Личный чат доступен владельцу и участникам; одновременно списывается
     * личная квота AI-чат и, для участника, групповая квота общего чата (V5-07).
     * Результат ИИ является предложением: маршрут меняется только после
     * подтверждения владельцем (0.6).
     */
    public ChatExchangeResponse send(Long userId, Long tripId, SendChatMessageRequest request,
                                     String idempotencyKey) {
        accessService.readable(userId, tripId);

        IdempotencyService.IdempotentResult<ChatExchangeResponse> result = idempotencyService.executeExternal(
                userId, "POST:/trips/chat/messages", idempotencyKey,
                new IdempotencyService.TargetRequest(tripId, request), ChatExchangeResponse.class,
                markExternalStarted -> {
                    switchService.requireEnabled(ru.shturmanai.entity.ServiceSwitch.Service.AI);
                    accessService.lockReadable(userId,tripId);
                    // Квоты: личная + групповая одновременно (НФТ-046, 0.9)
                    quotaService.consumeChat(userId, tripId, accessService.isParticipant(tripId, userId));
                    ChatMessage userMessage = chatStore.saveUserMessage(userId, tripId,
                            request.dayPlanId(), request.content());
                    ChatRequest chatRequest = chatStore.buildRequest(
                            tripId, request.dayPlanId(), userMessage.getContent(), userMessage.getId());
                    markExternalStarted.run();
                    boolean requested=Boolean.TRUE.equals(request.useTravelerProfile());
                    ChatCompletion completion=callAi(userId,chatRequest,requested);
                    ChatMessage aiMessage=chatStore.saveAiReply(tripId,request.dayPlanId(),userMessage.getId(),completion.response());
                    return new ChatExchangeResponse(toResponse(userMessage),toResponse(aiMessage),requested?completion.profileUsed():null);
                });
        accessService.readable(userId,tripId);
        // При повторе запроса история предложения могла измениться после подтверждения.
        if (result.replay() && result.value().aiMessage().metadata()!=null
                && result.value().aiMessage().metadata().containsKey("expenseProposalId")) {
            var current=chatMessageRepository.findById(result.value().aiMessage().id())
                    .filter(m->m.getTripId().equals(tripId))
                    .orElseThrow(()->new ru.shturmanai.exception.NotFoundException("Сообщение не найдено"));
            return new ChatExchangeResponse(result.value().userMessage(),toResponse(current),result.value().travelerProfileUsed());
        }
        return result.value();
    }

    /** Совместимость с прежним вызовом без ключа идемпотентности. */
    public ChatExchangeResponse send(Long userId, Long tripId, SendChatMessageRequest request) {
        return send(userId, tripId, request, null);
    }

    /** Применяет предложение ИИ (0.6, КА-033) — только владелец. */
    public Map<String, Object> applyProposal(Long userId, Long tripId, Long messageId, Long expectedVersion) {
        accessService.editable(userId, tripId);
        return chatStore.applyProposal(userId, tripId, messageId, expectedVersion);
    }

    /** Отклоняет предложение ИИ (0.6) — только владелец. */
    public void rejectProposal(Long userId, Long tripId, Long messageId) {
        accessService.editable(userId, tripId);
        chatStore.rejectProposal(userId, tripId, messageId);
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
        if (metadata!=null && metadata.containsKey("expenseProposalId")) {
            // Статус и сумма читаются из серверной таблицы, а не cached metadata.
            metadata=new java.util.LinkedHashMap<>(metadata);
            var view=expenseProposals.find(message.getTripId(),message.getId(),false);
            if(view.isPresent()) metadata.put("expenseProposal",view.get());
        }
        return ChatMessageResponse.from(message, metadata);
    }

    private record ChatCompletion(ChatResponse response,boolean profileUsed) {}
    private ChatCompletion callAi(Long userId,ChatRequest request,boolean requested) {
        var providerContext=ProviderCallContext.capture();
        CompletableFuture<ChatCompletion> future=CompletableFuture.supplyAsync(
                () -> providerContext.call(()->{
                    var profile=requested && !ru.shturmanai.ai.ChatExpenseIntent.mentionsExpense(request.message())?
                            travelerProfiles.forAi(userId,request.tripId(),true):
                            java.util.Optional.<ru.shturmanai.ai.TravelerPreferences>empty();
                    var response=profile.isPresent()?aiClient.chat(request,profile.get()):aiClient.chat(request);
                    return new ChatCompletion(response,profile.isPresent());
                }),executor);
        try {
            ChatCompletion result=future.get(timeoutSeconds,TimeUnit.SECONDS);
            if(result.response()==null) throw new ExternalServiceException("AI вернул пустой ответ. Повтори позже");
            return result;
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