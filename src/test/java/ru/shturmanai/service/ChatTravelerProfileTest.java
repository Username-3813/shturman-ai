package ru.shturmanai.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.shturmanai.ai.*;
import ru.shturmanai.dto.request.SendChatMessageRequest;
import ru.shturmanai.dto.response.ChatExchangeResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.repository.ChatMessageRepository;
import ru.shturmanai.service.quota.QuotaService;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ChatTravelerProfileTest {
    private final AiClient ai=mock(AiClient.class);
    private final ChatStore store=mock(ChatStore.class);
    private final TravelerProfileService profiles=mock(TravelerProfileService.class);
    private final IdempotencyService idempotency=mock(IdempotencyService.class);
    private final ChatService service=new ChatService(mock(TripService.class),mock(TripAccessService.class),store,ai,
            mock(ChatMessageRepository.class),mock(QuotaService.class),mock(SwitchService.class),idempotency,
            JsonMapper.builder().build(),mock(ChatExpenseProposalStore.class),profiles,5);

    @AfterEach void stop() { service.shutdown(); }

    private ChatMessage message(long id,ChatSenderType sender,String content) {
        var m=new ChatMessage();m.setId(id);m.setTripId(10L);m.setSenderType(sender);m.setContent(content);
        m.setCreatedAt(LocalDateTime.of(2026,12,24,12,0));return m;
    }
    private void setup(String text) {
        when(store.saveUserMessage(7L,10L,null,text)).thenReturn(message(1,ChatSenderType.USER,text));
        when(store.buildRequest(10L,null,text,1L)).thenReturn(new ChatRequest(10L,"Казань",BigDecimal.TEN,1,
                List.of(),null,null,null,text,List.of(),List.of()));
        when(store.saveAiReply(eq(10L),isNull(),eq(1L),any(ChatResponse.class))).thenReturn(message(2,ChatSenderType.AI,"Ответ"));
        when(idempotency.executeExternal(eq(7L),anyString(),anyString(),any(),eq(ChatExchangeResponse.class),any()))
                .thenAnswer(inv->{
                    Function<Runnable,ChatExchangeResponse> action=inv.getArgument(5);
                    return new IdempotencyService.IdempotentResult<>(action.apply(()->{}),200,false);
                });
    }

    @Test
    void requestedAndAllowedProfilePassedToAiInMemory() {
        String text="Посоветуй прогулку";setup(text);
        var profile=new TravelerPreferences(List.of(TravelerPreferences.Category.NATURE),null,null,null,null,null,null,null,null,null,null).validated();
        when(profiles.forAi(7L,10L,true)).thenReturn(Optional.of(profile));
        when(ai.chat(any(ChatRequest.class),eq(profile))).thenReturn(new ChatResponse("Ответ",List.of()));
        var response=service.send(7L,10L,new SendChatMessageRequest(text,null,true),"key");
        assertEquals(Boolean.TRUE,response.travelerProfileUsed());
        verify(ai).chat(any(ChatRequest.class),eq(profile));verify(ai,never()).chat(any(ChatRequest.class));
    }

    @Test
    void requestedButUnavailableContinuesWithoutProfile() {
        String text="Посоветуй прогулку";setup(text);
        when(profiles.forAi(7L,10L,true)).thenReturn(Optional.empty());
        when(ai.chat(any(ChatRequest.class))).thenReturn(new ChatResponse("Ответ",List.of()));
        var response=service.send(7L,10L,new SendChatMessageRequest(text,null,true),"key");
        assertEquals(Boolean.FALSE,response.travelerProfileUsed());
        verify(ai).chat(any(ChatRequest.class));verify(ai,never()).chat(any(),any());
    }

    @Test
    void expenseIntentNeverRequestsPersonalMemory() {
        String text="Потратил 650 ₽ на обед";setup(text);
        when(ai.chat(any(ChatRequest.class))).thenReturn(new ChatResponse("Ответ",List.of()));
        var response=service.send(7L,10L,new SendChatMessageRequest(text,null,true),"key");
        assertEquals(Boolean.FALSE,response.travelerProfileUsed());verifyNoInteractions(profiles);
        verify(ai).chat(any(ChatRequest.class));verify(ai,never()).chat(any(),any());
    }

    @Test
    void oldChatRequestDoesNotReadProfile() {
        String text="Подскажи маршрут";setup(text);
        when(ai.chat(any(ChatRequest.class))).thenReturn(new ChatResponse("Ответ",List.of()));
        var response=service.send(7L,10L,new SendChatMessageRequest(text,null),"key");
        assertNull(response.travelerProfileUsed());verifyNoInteractions(profiles);
    }
}
