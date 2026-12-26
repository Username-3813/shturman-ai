package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.repository.AuditEventRepository;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

/**
 * Аудит действий (ТЗ 5.0, 12.9, НФТ-008). Записи не содержат пароли, токены
 * и лишние персональные данные: только идентификаторы и безопасные метаданные.
 * Ошибка записи аудита не ломает основной сценарий.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditEventRepository auditRepository;
    private final JsonMapper jsonMapper;

    public AuditService(AuditEventRepository auditRepository, JsonMapper jsonMapper) {
        this.auditRepository = auditRepository;
        this.jsonMapper = jsonMapper;
    }

    /** Фиксирует событие от пользователя или OPS. */
    public void record(Long actorId, AuditEvent.ActorType actorType, String eventType,
                       String entityType, Object entityId, Map<String, Object> metadata) {
        try {
            AuditEvent event = new AuditEvent();
            event.setCorrelationId(org.slf4j.MDC.get(ru.shturmanai.security.RequestCorrelationFilter.MDC_KEY));
            event.setActorId(actorId);
            event.setActorType(actorType);
            event.setEventType(eventType);
            event.setEntityType(entityType);
            event.setEntityId(entityId == null ? "unknown" : String.valueOf(entityId));
            if (metadata != null && !metadata.isEmpty()) {
                event.setMetadata(jsonMapper.writeValueAsString(metadata));
            }
            auditRepository.save(event);
        } catch (Exception e) {
            log.warn("Не удалось записать аудит-событие {}: {}", eventType, e.getClass().getSimpleName());
        }
    }

    /** Для административной записи аудит обязателен и атомарен с изменением. */
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordRequired(Long actorId,AuditEvent.ActorType actorType,String eventType,
            String entityType,Object entityId,Map<String,Object> metadata) {
        AuditEvent event=new AuditEvent();
        event.setCorrelationId(org.slf4j.MDC.get(ru.shturmanai.security.RequestCorrelationFilter.MDC_KEY));
        event.setActorId(actorId);event.setActorType(actorType);event.setEventType(eventType);
        event.setEntityType(entityType);event.setEntityId(String.valueOf(entityId));
        if(metadata!=null && !metadata.isEmpty()) event.setMetadata(jsonMapper.writeValueAsString(metadata));
        auditRepository.saveAndFlush(event);
    }

    /** Фиксирует системное событие (фоновые задачи, автоматические проверки). */
    public void recordSystem(String eventType, String entityType, Object entityId,
                             Map<String, Object> metadata) {
        record(null, AuditEvent.ActorType.SYSTEM, eventType, entityType, entityId, metadata);
    }
}
