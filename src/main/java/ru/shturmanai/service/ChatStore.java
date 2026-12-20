package ru.shturmanai.service;

import ru.shturmanai.ai.ChatRequest;
import ru.shturmanai.ai.ChatResponse;
import ru.shturmanai.ai.TransportLabels;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.ChatMessage;
import ru.shturmanai.entity.ChatSenderType;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ForbiddenException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.ChatMessageRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class ChatStore {

    private static final int MAX_REPLY_LENGTH = 5000;
    private static final BigDecimal COST_LIMIT = new BigDecimal("1000000000");
    /** Разумный верхний предел времени в пути, как и при валидации ответа AI. */
    private static final int MAX_TRANSPORT_MINUTES = 480;

    private final ChatMessageRepository chatMessageRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final TripRepository tripRepository;
    private final BudgetRecalculator budgetRecalculator;
    private final JsonMapper jsonMapper;

    public ChatStore(ChatMessageRepository chatMessageRepository,
                     DayPlanRepository dayPlanRepository,
                     RoutePointRepository routePointRepository,
                     TripRepository tripRepository,
                     BudgetRecalculator budgetRecalculator,
                     JsonMapper jsonMapper) {
        this.chatMessageRepository = chatMessageRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.tripRepository = tripRepository;
        this.budgetRecalculator = budgetRecalculator;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public ChatMessage saveUserMessage(Long userId, Long tripId, Long dayPlanId, String content) {
        if (dayPlanId != null && dayPlanRepository.findByIdAndTripId(dayPlanId, tripId).isEmpty()) {
            throw new NotFoundException("День не найден");
        }
        ChatMessage message = new ChatMessage();
        message.setTripId(tripId);
        message.setDayPlanId(dayPlanId);
        message.setUserId(userId);
        message.setSenderType(ChatSenderType.USER);
        message.setContent(content.trim());
        return chatMessageRepository.saveAndFlush(message);
    }

    @Transactional
    public ChatRequest buildRequest(Long tripId, Long dayPlanId, String message, Long userMessageId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        BudgetSnapshot budget = budgetRecalculator.recalculate(tripId, false);

        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(tripId);
        Map<Long, List<RoutePoint>> pointsByDay = days.isEmpty()
                ? Map.of()
                : routePointRepository
                .findByDayPlanIdInOrderByOrderIndex(days.stream().map(DayPlan::getId).toList())
                .stream().collect(Collectors.groupingBy(RoutePoint::getDayPlanId));

        List<ChatRequest.Day> chatDays = days.stream()
                .map(day -> new ChatRequest.Day(
                        day.getId(), day.getDate(), day.getTitle(),
                        pointsByDay.getOrDefault(day.getId(), List.of()).stream()
                                .map(this::toChatPoint).toList()))
                .toList();

        List<ChatMessage> recent = new ArrayList<>(
                chatMessageRepository.findTop10ByTripIdAndIdLessThanOrderByIdDesc(tripId, userMessageId));
        Collections.reverse(recent);
        List<ChatRequest.HistoryItem> history = recent.stream()
                .map(m -> new ChatRequest.HistoryItem(m.getSenderType().name(), m.getContent()))
                .toList();

        return new ChatRequest(
                tripId,
                trip.getCity(),
                trip.getBudget(),
                trip.getPeopleCount(),
                trip.getInterests(),
                budget.getPlannedExpenses(),
                budget.getRemaining(),
                dayPlanId,
                message,
                history,
                chatDays);
    }

    /**
     * Сохраняет ответ ИИ. Изменения маршрута по ТЗ 5.0 (0.6) не применяются
     * сразу: они сохраняются как предложение с базовой версией маршрута.
     * Владелец применяет предложение отдельным запросом при совпадении версии
     * (КА-033) или отклоняет его.
     */
    @Transactional
    public ChatMessage saveAiReply(Long tripId, Long dayPlanId, ChatResponse response) {
        Trip trip = tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));

        List<ChatResponse.PointChange> changes = response.changes() == null ? List.of() : response.changes();
        Map<String, Object> metadata = null;
        if (!changes.isEmpty()) {
            metadata = new LinkedHashMap<>();
            metadata.put("proposal", Map.of(
                    "type", "POINT_CHANGES",
                    "status", "PENDING",
                    "baseRouteVersion", trip.getVersion(),
                    "changesCount", changes.size()));
            metadata.put("changes", changes);
        }

        String reply = response.reply() == null ? "" : response.reply().trim();
        ChatMessage message = new ChatMessage();
        message.setTripId(tripId);
        message.setDayPlanId(dayPlanId);
        message.setSenderType(ChatSenderType.AI);
        message.setContent(reply.length() > MAX_REPLY_LENGTH ? reply.substring(0, MAX_REPLY_LENGTH) : reply);
        if (metadata != null) {
            message.setMetadata(jsonMapper.writeValueAsString(metadata));
        }
        return chatMessageRepository.saveAndFlush(message);
    }

    /**
     * Применяет предложение из ответа ИИ (0.6, ФТ-100, КА-033): проверяет
     * владельца, статус предложения и совпадение версии маршрута. При
     * расхождении — ROUTE_CHANGED, маршрут остаётся без изменений.
     */
    @Transactional
    public Map<String, Object> applyProposal(Long userId, Long tripId, Long messageId, Long expectedVersion) {
        Trip trip = tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (!trip.getOwnerId().equals(userId)) {
            throw new ForbiddenException("Применять предложения может только владелец поездки");
        }
        ChatMessage message = chatMessageRepository.findById(messageId)
                .filter(m -> m.getTripId().equals(tripId))
                .orElseThrow(() -> new NotFoundException("Сообщение не найдено"));
        Map<String, Object> metadata = readMetadata(message);
        Map<String, Object> proposal = metadata == null ? null
                : (Map<String, Object>) metadata.get("proposal");
        if (proposal == null || !"POINT_CHANGES".equals(String.valueOf(proposal.get("type")))) {
            throw new BadRequestException("В этом сообщении нет предложения изменения маршрута");
        }
        if (!"PENDING".equals(String.valueOf(proposal.get("status")))) {
            throw new BusinessRuleException("Предложение уже обработано");
        }

        // Согласие по актуальной версии: база предложения и ожидание владельца
        Object baseObj = proposal.get("baseRouteVersion");
        long baseVersion = baseObj instanceof Number n ? n.longValue() : -1;
        if (expectedVersion == null) expectedVersion = baseVersion;
        if (baseVersion != trip.getVersion() || expectedVersion != trip.getVersion()) {
            throw new ru.shturmanai.exception.RouteChangedException(
                    "Версия маршрута изменилась: предложение устарело. Запроси изменение снова");
        }
        if (!trip.getStatus().isRouteEditable()) {
            throw new BusinessRuleException("Статус поездки изменился, маршрут редактировать нельзя");
        }

        List<ChatResponse.PointChange> changes = metadata.get("changes") == null
                ? List.of()
                : jsonMapper.convertValue(metadata.get("changes"),
                        new tools.jackson.core.type.TypeReference<List<ChatResponse.PointChange>>() {
                        });
        Map<String, Object> applied = applyChanges(tripId, dayPlanIdOf(message), changes);
        // ГТ-038: правка маршрута увеличивает общую версию
        trip.touchRoute();

        proposal.put("status", "APPLIED");
        metadata.put("appliedResult", applied == null ? Map.of() : applied);
        message.setMetadata(jsonMapper.writeValueAsString(metadata));
        chatMessageRepository.saveAndFlush(message);
        return applied == null ? Map.of() : applied;
    }

    /** Отклоняет предложение: маршрут не меняется (0.6). */
    @Transactional
    public void rejectProposal(Long userId, Long tripId, Long messageId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        if (!trip.getOwnerId().equals(userId)) {
            throw new ForbiddenException("Отклонять предложения может только владелец поездки");
        }
        ChatMessage message = chatMessageRepository.findById(messageId)
                .filter(m -> m.getTripId().equals(tripId))
                .orElseThrow(() -> new NotFoundException("Сообщение не найдено"));
        Map<String, Object> metadata = readMetadata(message);
        Map<String, Object> proposal = metadata == null ? null
                : (Map<String, Object>) metadata.get("proposal");
        if (proposal == null) {
            throw new BadRequestException("В этом сообщении нет предложения изменения маршрута");
        }
        if (!"PENDING".equals(String.valueOf(proposal.get("status")))) {
            throw new BusinessRuleException("Предложение уже обработано");
        }
        proposal.put("status", "REJECTED");
        message.setMetadata(jsonMapper.writeValueAsString(metadata));
        chatMessageRepository.saveAndFlush(message);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMetadata(ChatMessage message) {
        if (message.getMetadata() == null || message.getMetadata().isBlank()) return null;
        return jsonMapper.readValue(message.getMetadata(), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
        });
    }

    private Long dayPlanIdOf(ChatMessage message) {
        return message.getDayPlanId();
    }

    private Map<String, Object> applyChanges(Long tripId, Long dayPlanId, List<ChatResponse.PointChange> changes) {
        List<Map<String, Object>> applied = new ArrayList<>();
        List<Long> changedIds = new ArrayList<>();
        int rejected = 0;

        for (ChatResponse.PointChange change : changes) {
            Optional<Map<String, Object>> result = applyChange(tripId, dayPlanId, change);
            if (result.isEmpty()) {
                rejected++;
            } else if (!result.get().isEmpty()) {
                applied.add(result.get());
                changedIds.add(change.pointId());
            }
        }

        if (applied.isEmpty() && rejected == 0) {
            return null;
        }
        if (!applied.isEmpty()) {
            routePointRepository.flush();
            budgetRecalculator.recalculate(tripId, false);
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("changedPointIds", changedIds);
        metadata.put("changes", applied);
        if (rejected > 0) {
            metadata.put("rejectedChanges", rejected);
        }
        return metadata;
    }

    private Optional<Map<String, Object>> applyChange(Long tripId, Long dayPlanId, ChatResponse.PointChange change) {
        if (change == null || change.pointId() == null) {
            return Optional.empty();
        }
        RoutePoint point = routePointRepository.findById(change.pointId()).orElse(null);
        if (point == null) {
            return Optional.empty();
        }
        DayPlan day = dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), tripId).orElse(null);
        if (day == null || (dayPlanId != null && !dayPlanId.equals(day.getId()))) {
            return Optional.empty();
        }

        PointType newType = null;
        if (change.type() != null) {
            try {
                newType = PointType.valueOf(change.type().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        String newName = null;
        if (change.name() != null) {
            newName = change.name().trim();
            if (newName.isEmpty() || newName.length() > 255) {
                return Optional.empty();
            }
        }
        String newAddress = null;
        if (change.address() != null && !change.address().isBlank()) {
            newAddress = change.address().trim();
            if (newAddress.length() > 500) {
                return Optional.empty();
            }
        }
        String newDescription = null;
        if (change.description() != null && !change.description().isBlank()) {
            newDescription = change.description().trim();
            if (newDescription.length() > 5000) {
                return Optional.empty();
            }
        }
        BigDecimal newCost = null;
        if (change.costEstimate() != null) {
            if (change.costEstimate().signum() < 0 || change.costEstimate().compareTo(COST_LIMIT) >= 0) {
                return Optional.empty();
            }
            newCost = change.costEstimate().setScale(2, RoundingMode.HALF_UP);
        }

        // транспортные поля валидируем сразу: некорректная дорога отклоняет change целиком
        Map<String, Object> transportBefore = new LinkedHashMap<>();
        Map<String, Object> transportAfter = new LinkedHashMap<>();
        boolean transportTouched = applyTransportChange(point, change, transportBefore, transportAfter);
        if (!transportTouched) {
            return Optional.empty();
        }

        if (newType == null && newName == null && newAddress == null && newDescription == null
                && newCost == null && transportBefore.isEmpty()) {
            return Optional.empty();
        }

        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (newType != null && newType != point.getType()) {
            before.put("type", point.getType().name());
            after.put("type", newType.name());
            point.setType(newType);
        }
        if (newName != null && !newName.equals(point.getName())) {
            before.put("name", point.getName());
            after.put("name", newName);
            point.setName(newName);
        }
        if (newAddress != null && !newAddress.equals(point.getAddress())) {
            before.put("address", point.getAddress());
            after.put("address", newAddress);
            point.setAddress(newAddress);
        }
        if (newDescription != null && !newDescription.equals(point.getDescription())) {
            before.put("description", point.getDescription());
            after.put("description", newDescription);
            point.setDescription(newDescription);
        }
        if (newCost != null && (point.getCostEstimate() == null || newCost.compareTo(point.getCostEstimate()) != 0)) {
            before.put("costEstimate", point.getCostEstimate());
            after.put("costEstimate", newCost);
            point.setCostEstimate(newCost);
        }
        before.putAll(transportBefore);
        after.putAll(transportAfter);

        if (after.isEmpty()) {
            return Optional.of(Map.of());
        }
        point.setSource(PointSource.AI);
        routePointRepository.save(point);

        Map<String, Object> record = new LinkedHashMap<>();
        record.put("pointId", point.getId());
        record.put("before", before);
        record.put("after", after);
        return Optional.of(record);
    }

    private ChatRequest.Point toChatPoint(RoutePoint point) {
        return new ChatRequest.Point(
                point.getId(),
                point.getType().name(),
                point.getName(),
                point.getAddress(),
                point.getStartTime(),
                point.getEndTime(),
                point.getCostEstimate(),
                point.getDescription(),
                transportText(point));
    }

    /** Человекочитаемое описание дороги от предыдущей точки для контекста чата. */
    private String transportText(RoutePoint point) {
        if (point.getTransportMode() == null) return null;
        StringBuilder sb = new StringBuilder(TransportLabels.label(point.getTransportMode()));
        if (point.getTransportMinutes() != null) sb.append(", ").append(point.getTransportMinutes()).append(" мин");
        if (point.getTransportCost() != null && point.getTransportCost().signum() > 0)
            sb.append(", ").append(point.getTransportCost().setScale(0, RoundingMode.HALF_UP).toPlainString()).append(" ₽");
        if (point.getTransportNote() != null && !point.getTransportNote().isBlank())
            sb.append(" — ").append(point.getTransportNote());
        return sb.toString();
    }

    /**
     * Транспортные поля change: removeTransport убирает участок, transportMode (с минутами)
     * заменяет участок целиком, а одиночные минуты/стоимость/заметка правят существующий участок.
     * Optional.empty() — если данные некорректны.
     */
    private record TransportUpdate(TransportMode mode, Integer minutes, BigDecimal cost, String note, boolean remove) {
    }

    private Optional<TransportUpdate> transportUpdateOf(RoutePoint point, ChatResponse.PointChange change) {
        boolean remove = Boolean.TRUE.equals(change.removeTransport());
        if (remove) {
            return Optional.of(new TransportUpdate(null, null, null, null, true));
        }
        TransportMode newMode = null;
        if (change.transportMode() != null) {
            try {
                newMode = TransportMode.valueOf(change.transportMode().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        if (newMode == null
                && change.transportMinutes() == null
                && change.transportCost() == null
                && change.transportNote() == null) {
            return Optional.of(new TransportUpdate(null, null, null, null, false)); // транспорт не трогаем
        }
        if (newMode != null) {
            // смена вида транспорта заменяет участок целиком: нужны минуты, остальное — с дефолтами
            if (change.transportMinutes() == null
                    || change.transportMinutes() < 1 || change.transportMinutes() > MAX_TRANSPORT_MINUTES) {
                return Optional.empty();
            }
            BigDecimal cost = change.transportCost();
            if (cost != null && (cost.signum() < 0 || cost.compareTo(COST_LIMIT) >= 0)) {
                return Optional.empty();
            }
            String note = change.transportNote() == null || change.transportNote().isBlank()
                    ? null : change.transportNote().trim();
            if (note != null && note.length() > 255) {
                return Optional.empty();
            }
            return Optional.of(new TransportUpdate(newMode, change.transportMinutes(),
                    cost == null ? null : cost.setScale(2, RoundingMode.HALF_UP), note, false));
        }
        // правка существующего участка без смены вида транспорта
        if (point.getTransportMode() == null) {
            return Optional.empty(); // нечего править — участка дороги нет
        }
        Integer minutes = change.transportMinutes();
        if (minutes != null && (minutes < 1 || minutes > MAX_TRANSPORT_MINUTES)) {
            return Optional.empty();
        }
        BigDecimal cost = change.transportCost();
        if (cost != null && (cost.signum() < 0 || cost.compareTo(COST_LIMIT) >= 0)) {
            return Optional.empty();
        }
        String note = change.transportNote();
        if (note != null) {
            note = note.isBlank() ? null : note.trim();
            if (note != null && note.length() > 255) {
                return Optional.empty();
            }
        }
        return Optional.of(new TransportUpdate(null, minutes,
                cost == null ? null : cost.setScale(2, RoundingMode.HALF_UP), note, false));
    }

    /** Применяет транспортные изменения к точке. false — некорректные данные, change отклоняется целиком. */
    private boolean applyTransportChange(RoutePoint point, ChatResponse.PointChange change,
                                         Map<String, Object> before, Map<String, Object> after) {
        Optional<TransportUpdate> update = transportUpdateOf(point, change);
        if (update.isEmpty()) {
            return false;
        }
        TransportUpdate u = update.get();
        if (u.remove()) {
            if (point.getTransportMode() != null) {
                before.put("transport", transportText(point));
                point.setTransportMode(null);
                point.setTransportMinutes(null);
                point.setTransportCost(null);
                point.setTransportNote(null);
                after.put("transport", null);
            }
            return true;
        }
        if (u.mode() == null && u.minutes() == null && u.cost() == null && u.note() == null) {
            return true; // транспорт не трогаем, ошибки нет
        }
        // у первой точки дня нет «от предыдущей» — участок дороги для неё не существует
        if (point.getOrderIndex() <= 1) {
            return false;
        }
        if (u.mode() != null) {
            String old = transportText(point);
            point.setTransportMode(u.mode());
            point.setTransportMinutes(u.minutes());
            point.setTransportCost(u.cost());
            point.setTransportNote(u.note());
            before.put("transport", old == null ? "—" : old);
            after.put("transport", transportText(point));
            return true;
        }
        // точечная правка существующего участка
        if (point.getTransportMode() == null) {
            return false;
        }
        String old = transportText(point);
        if (u.minutes() != null && !u.minutes().equals(point.getTransportMinutes())) {
            point.setTransportMinutes(u.minutes());
        }
        if (u.cost() != null && (point.getTransportCost() == null
                || u.cost().compareTo(point.getTransportCost()) != 0)) {
            point.setTransportCost(u.cost());
        }
        if (u.note() != null && !u.note().equals(point.getTransportNote())) {
            point.setTransportNote(u.note());
        }
        String next = transportText(point);
        if (!next.equals(old)) {
            before.put("transport", old);
            after.put("transport", next);
        }
        return true;
    }
}