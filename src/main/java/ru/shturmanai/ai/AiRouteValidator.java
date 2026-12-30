package ru.shturmanai.ai;

import ru.shturmanai.entity.PointType;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class AiRouteValidator {

    private static final BigDecimal REALISTIC_COST_LIMIT = new BigDecimal("100000");
    private static final BigDecimal COST_HARD_LIMIT = new BigDecimal("1000000000");
    private static final BigDecimal BUDGET_FACTOR = new BigDecimal("1.5");
    private static final int MAX_LISTED_MISSING_DAYS = 5;
    private static final int MAX_TRANSPORT_MINUTES = 480;
    private static final int MIN_TRANSPORT_MINUTES = 1;

    public record ValidTransport(TransportMode mode, Integer minutes, BigDecimal cost, String note) {}

    public record ValidPoint(
            PointType type,
            String name,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            LocalTime start,
            LocalTime end,
            Integer durationMinutes,
            BigDecimal cost,
            String description,
            BigDecimal confidence,
            ValidTransport transportFromPrevious,
            String dgisId
    ) {
        ValidPoint withoutTimes() {
            return new ValidPoint(type, name, address, latitude, longitude, null, null, null,
                    cost, description, confidence, transportFromPrevious, dgisId);
        }
    }

    public record ValidDay(LocalDate date, String title, String summary, List<ValidPoint> points) {
    }

    public record ValidatedRoute(List<ValidDay> days, List<String> warnings, List<String> problems) {
    }

    private final JsonMapper jsonMapper;
    private final int minTransferMinutes;

    public AiRouteValidator(JsonMapper jsonMapper,
                            @Value("${app.itinerary.min-transfer-minutes}") int minTransferMinutes) {
        this.jsonMapper = jsonMapper;
        this.minTransferMinutes = minTransferMinutes;
    }

    public ValidatedRoute validate(String raw, RouteGenerationRequest request) {
        AiRouteResponse response = parse(raw);
        if (response.days() == null || response.days().isEmpty()) {
            throw new AiResponseException("В ответе AI нет дней маршрута");
        }

        List<String> warnings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (response.warnings() != null) {
            response.warnings().stream()
                    .filter(w -> w != null && !w.isBlank())
                    .map(String::trim)
                    .forEach(warnings::add);
        }

        Set<LocalDate> seenDates = new HashSet<>();
        List<ValidDay> days = new ArrayList<>();
        int index = 0;
        for (AiRouteResponse.Day dto : response.days()) {
            index++;
            if (dto == null) {
                problems.add("День №" + index + ": пустая запись");
                continue;
            }
            LocalDate date;
            try {
                date = LocalDate.parse(dto.date() == null ? "" : dto.date().trim());
            } catch (DateTimeParseException e) {
                problems.add("День №" + index + ": некорректная дата");
                continue;
            }
            if (date.isBefore(request.startDate()) || date.isAfter(request.endDate())) {
                problems.add("День " + date + ": вне дат поездки");
                continue;
            }
            if (!seenDates.add(date)) {
                problems.add("День " + date + ": повтор даты");
                continue;
            }
            List<ValidPoint> points = validatePoints(date, dto.points(), request, problems, warnings);
            if (points.isEmpty()) {
                problems.add("День " + date + ": нет корректных точек");
                continue;
            }
            days.add(new ValidDay(date, truncate(blankToNull(dto.title()), 255),
                    blankToNull(dto.summary()), points));
        }

        if (days.isEmpty()) {
            throw new AiResponseException(
                    "Ответ AI не содержит корректных дней маршрута. " + String.join("; ", problems));
        }
        days.sort(Comparator.comparing(ValidDay::date));

        addMissingDaysProblem(request, days, problems);
        addBudgetWarning(request, days, warnings);
        return new ValidatedRoute(days, warnings, problems);
    }

    /** Строгая граница сохранения серверного плана. Не применяется к старым данным. */
    public ValidatedRoute validateCatalog(String raw, RouteGenerationRequest request,
                                          Map<String, CatalogPlace> candidates) {
        AiRouteResponse response = parse(raw);
        List<ValidDay> days = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (response.warnings() != null) warnings.addAll(response.warnings());
        Set<String> used = new HashSet<>();
        PacePolicy policy = ServerRulesRouteBuilder.policy(request);
        long dayCount = java.time.temporal.ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        try {RestDays.validate(request.constraints().restDays(),request.startDate(),request.endDate());}
        catch(IllegalArgumentException ex) {throw invalidCatalog();}
        if (dayCount < 1 || dayCount > 14 || response.days() == null || response.days().size() != dayCount)
            throw invalidCatalog();
        for (int i = 0; i < dayCount; i++) {
            var day = response.days().get(i);
            LocalDate date = request.startDate().plusDays(i);
            if (day == null || !date.toString().equals(day.date()) || day.points() == null
                    || day.points().size() > policy.maxPointsPerDay()) throw invalidCatalog();
            if (request.constraints().isRestDay(date)) {
                if (!day.points().isEmpty()) throw invalidCatalog();
                days.add(new ValidDay(date,"День отдыха","День отдыха без запланированных посещений",List.of()));
                continue;
            }
            List<ValidPoint> points = new ArrayList<>();
            ValidPoint previous = null;
            var planner=new ServerRulesRouteBuilder();
            double walking=0;
            for (var dto : day.points()) {
                if (dto == null || dto.dgisId() == null) throw invalidCatalog();
                CatalogPlace candidate = candidates.get(dto.dgisId());
                if (candidate == null || !used.add(dto.dgisId()) || dto.costEstimate() != null
                        || (dto.transportFromPrevious() != null && dto.transportFromPrevious().cost() != null))
                    throw invalidCatalog();
                ValidPoint point = validatePoint(dto, label(date, dto.name()), problems, warnings);
                if (point == null || !Objects.equals(point.name(), candidate.name())
                        || !Objects.equals(point.address(), candidate.address())
                        || !Objects.equals(point.latitude(), candidate.latitude())
                        || !Objects.equals(point.longitude(), candidate.longitude())
                        || point.start() == null || point.end() == null
                        || point.start().toSecondOfDay() < request.constraints().start(date, request.startDate()) * 60
                        || point.end().toSecondOfDay() > request.constraints().end(date, request.endDate()) * 60) throw invalidCatalog();
                int startMinute = point.start().toSecondOfDay() / 60;
                int endMinute = point.end().toSecondOfDay() / 60;
                if (point.start().getSecond() != 0 || point.start().getNano() != 0
                        || point.end().getSecond() != 0 || point.end().getNano() != 0
                        || CatalogOpeningHours.earliest(candidate.openingHours(), date, startMinute,
                                endMinute - startMinute, endMinute) != startMinute) throw invalidCatalog();
                if (previous == null) {
                    if (dto.transportFromPrevious() != null) throw invalidCatalog();
                    if (request.constraints().logistics()!=null) {
                        var origin=request.constraints().origin(date,request.startDate(),request.latitude(),request.longitude());
                        var leg=BoundaryLegs.estimate(origin,point.latitude(),point.longitude(),request.preferences());
                        if (!BoundaryLegs.fits(leg,startMinute-request.constraints().start(date,request.startDate()),policy,request.preferences(),0))
                            throw invalidCatalog();
                        walking+=leg.walkingKm();
                    }
                } else {
                    if (point.transportFromPrevious() == null
                            || point.transportFromPrevious().minutes() > policy.maxTransferMinutes()
                            || Duration.between(previous.end(), point.start()).toMinutes()
                                < policy.bufferMinutes() + point.transportFromPrevious().minutes()) throw invalidCatalog();
                    if (request.constraints().logistics()!=null && point.transportFromPrevious().mode()==TransportMode.WALK)
                        walking+=planner.haversineKm(previous.latitude(),previous.longitude(),point.latitude(),point.longitude())*1.3;
                }
                points.add(point);
                previous = point;
            }
            if (previous!=null && request.constraints().logistics()!=null) {
                var destination=request.constraints().destination(date,request.endDate());
                var leg=BoundaryLegs.estimate(destination,previous.latitude(),previous.longitude(),request.preferences());
                if (!BoundaryLegs.fits(leg,request.constraints().end(date,request.endDate())-previous.end().toSecondOfDay()/60,
                        policy,request.preferences(),walking)) throw invalidCatalog();
            }
            if(request.constraints().dailyPlanning()!=null) {
                List<DailyAgenda.Slot> slots=new ArrayList<>();
                var origin=request.constraints().origin(date,request.startDate(),request.latitude(),request.longitude());
                for(int j=0;j<points.size();j++) {
                    var p=points.get(j);
                    if(!p.type().name().equals(planner.typeOf(candidates.get(p.dgisId())))) throw invalidCatalog();
                    var inbound=j==0?BoundaryLegs.estimate(origin,p.latitude(),p.longitude(),request.preferences()):null;
                    slots.add(new DailyAgenda.Slot(j+1,p.type().name(),DailyAgenda.minute(p.start()),DailyAgenda.minute(p.end()),
                            j==0?inbound.mode():p.transportFromPrevious().mode().name(),
                            j==0?inbound.minutes():p.transportFromPrevious().minutes(),CatalogOpeningHours.known(candidates.get(p.dgisId()).openingHours(),date)));
                }
                var exit=previous==null?new BoundaryLegs.Estimate(null,0,0):BoundaryLegs.estimate(
                        request.constraints().destination(date,request.endDate()),previous.latitude(),previous.longitude(),request.preferences());
                var agenda=DailyAgenda.evaluate(request.constraints().dailyPlanning(),DailyAgenda.family(request),
                        request.constraints().start(date,request.startDate()),request.constraints().end(date,request.endDate()),slots,exit.mode(),exit.minutes());
                if(!agenda.feasible()) throw invalidCatalog();
            }
            if (points.size() < ServerRulesRouteBuilder.minimumPoints(request))
                problems.add("FEW_PLACES: " + date + ", мест: " + points.size());
            days.add(new ValidDay(date, truncate(blankToNull(day.title()), 255), blankToNull(day.summary()), List.copyOf(points)));
        }
        if (!used.containsAll(request.constraints().requiredIds()))
            throw new AiResponseException("REQUIRED_PLACE_NOT_SCHEDULED: обязательное место отсутствует в плане");
        if (used.isEmpty()) throw new AiResponseException("NO_SCHEDULABLE_PLACES: нет мест, подходящих по темпу и времени"
                + (request.constraints().logistics()!=null ? ". Проверь граничные переезды и запасы времени" : ""));
        return new ValidatedRoute(List.copyOf(days), List.copyOf(warnings), List.copyOf(problems));
    }

    private AiResponseException invalidCatalog() {
        return new AiResponseException("INVALID_CATALOG_ROUTE: план не соответствует проверенным объектам 2ГИС");
    }

    private AiRouteResponse parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}');
        if (from < 0 || to <= from) {
            throw new AiResponseException("Ответ AI не содержит JSON");
        }
        try {
            return jsonMapper.readValue(text.substring(from, to + 1), AiRouteResponse.class);
        } catch (JacksonException e) {
            throw new AiResponseException("Ответ AI не является корректным JSON в ожидаемом формате");
        }
    }

    private List<ValidPoint> validatePoints(LocalDate date, List<AiRouteResponse.Point> dtos,
                                            RouteGenerationRequest request,
                                            List<String> problems, List<String> warnings) {
        List<ValidPoint> valid = new ArrayList<>();
        if (dtos == null) {
            return valid;
        }
        Set<String> names = new HashSet<>();
        for (AiRouteResponse.Point dto : dtos) {
            if (dto == null) {
                problems.add("День " + date + ": пустая запись точки");
                continue;
            }
            String label = label(date, dto.name());
            ValidPoint point = validatePoint(dto, label, problems, warnings);
            if (point == null) {
                continue;
            }
            if (!names.add(point.name().toLowerCase(Locale.ROOT))) {
                problems.add(label + "повтор названия в одном дне");
                continue;
            }
            if (point.cost() != null && point.cost().compareTo(REALISTIC_COST_LIMIT) > 0) {
                warnings.add(label + "нереалистичная стоимость " + point.cost().setScale(0, RoundingMode.HALF_UP) + " ₽");
            }
            valid.add(point);
        }
        return resolveTimeConflicts(date, valid, warnings);
    }

    private ValidPoint validatePoint(AiRouteResponse.Point dto, String label, List<String> problems, List<String> warnings) {
        String name = truncate(blankToNull(dto.name()), 255);
        if (name == null) {
            problems.add(label + "пустое название");
            return null;
        }

        PointType type;
        try {
            type = PointType.valueOf(dto.type() == null ? "" : dto.type().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            problems.add(label + "неизвестный тип точки");
            return null;
        }

        LocalTime start;
        LocalTime end;
        try {
            start = parseTime(dto.startTime());
            end = parseTime(dto.endTime());
        } catch (DateTimeParseException e) {
            problems.add(label + "некорректное время");
            return null;
        }
        if (end != null && start == null) {
            problems.add(label + "время окончания без времени начала");
            return null;
        }
        if (start != null && end != null && !start.isBefore(end)) {
            problems.add(label + "время начала не раньше времени окончания");
            return null;
        }

        Integer duration = dto.durationMinutes();
        if (start != null && end != null) {
            duration = (int) Duration.between(start, end).toMinutes();
        } else if (duration != null && (duration < 1 || duration > 1440)) {
            duration = null;
        }

        BigDecimal latitude = null;
        BigDecimal longitude = null;
        if (dto.latitude() != null && dto.longitude() != null
                && dto.latitude() >= -90 && dto.latitude() <= 90
                && dto.longitude() >= -180 && dto.longitude() <= 180) {
            latitude = BigDecimal.valueOf(dto.latitude()).setScale(6, RoundingMode.HALF_UP);
            longitude = BigDecimal.valueOf(dto.longitude()).setScale(6, RoundingMode.HALF_UP);
        }
        String address = truncate(blankToNull(dto.address()), 500);
        if (latitude == null && address == null) {
            problems.add(label + "нет ни координат, ни адреса");
            return null;
        }

        BigDecimal cost = dto.costEstimate();
        if (cost != null && cost.signum() < 0) {
            problems.add(label + "отрицательная стоимость");
            return null;
        }
        if (cost != null && cost.compareTo(COST_HARD_LIMIT) >= 0) {
            problems.add(label + "стоимость выходит за допустимые пределы");
            return null;
        }
        if (cost != null) cost = cost.setScale(2, RoundingMode.HALF_UP);

        BigDecimal confidence = null;
        if (dto.confidence() != null) {
            if (dto.confidence() < 0 || dto.confidence() > 1) {
                problems.add(label + "уверенность вне диапазона от 0 до 1");
                return null;
            }
            confidence = BigDecimal.valueOf(dto.confidence()).setScale(2, RoundingMode.HALF_UP);
        }

        ValidTransport transport = validateTransport(dto.transportFromPrevious(), label, problems, warnings);

        return new ValidPoint(type, name, address, latitude, longitude, start, end, duration,
                cost, blankToNull(dto.description()), confidence, transport, dto.dgisId());
    }

    /**
     * Переезд от предыдущей точки. Ошибки в транспорте не отбрасывают саму точку —
     * сбрасывается только поле transportFromPrevious (с предупреждением).
     */
    private ValidTransport validateTransport(AiRouteResponse.Transport dto, String label,
                                             List<String> problems, List<String> warnings) {
        if (dto == null) return null;
        TransportMode mode;
        try {
            mode = TransportMode.valueOf(dto.mode() == null ? "" : dto.mode().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            warnings.add(label + "неизвестный вид транспорта от предыдущей точки, транспорт убран");
            return null;
        }
        Integer minutes = dto.minutes();
        if (minutes == null || minutes < MIN_TRANSPORT_MINUTES || minutes > MAX_TRANSPORT_MINUTES) {
            warnings.add(label + "некорректное время в пути от предыдущей точки, транспорт убран");
            return null;
        }
        BigDecimal cost = dto.cost();
        if (cost != null && (cost.signum() < 0 || cost.compareTo(COST_HARD_LIMIT) >= 0)) {
            warnings.add(label + "некорректная стоимость переезда, транспорт убран");
            return null;
        }
        if (cost != null) cost = cost.setScale(2, RoundingMode.HALF_UP);
        String note = truncate(blankToNull(dto.note()), 255);
        return new ValidTransport(mode, minutes, cost, note);
    }

    private List<ValidPoint> resolveTimeConflicts(LocalDate date, List<ValidPoint> points, List<String> warnings) {
        List<ValidPoint> sorted = new ArrayList<>(points);
        sorted.sort(Comparator.comparing(ValidPoint::start, Comparator.nullsLast(Comparator.naturalOrder())));

        List<int[]> accepted = new ArrayList<>();
        List<ValidPoint> result = new ArrayList<>();
        for (ValidPoint point : sorted) {
            ValidPoint current = point;
            if (point.start() != null) {
                int[] interval = interval(point);
                boolean conflict = accepted.stream().anyMatch(other ->
                        interval[0] < other[1] + minTransferMinutes && other[0] < interval[1] + minTransferMinutes);
                if (conflict) {
                    warnings.add(label(date, point.name())
                            + "время пересекалось с другой точкой или оставляло мало времени на дорогу, время убрано");
                    current = point.withoutTimes();
                } else {
                    accepted.add(interval);
                }
            }
            result.add(current);
        }
        return result;
    }

    private int[] interval(ValidPoint point) {
        int start = point.start().getHour() * 60 + point.start().getMinute();
        int end = start;
        if (point.end() != null) {
            end = point.end().getHour() * 60 + point.end().getMinute();
        } else if (point.durationMinutes() != null) {
            end = start + point.durationMinutes();
        }
        return new int[]{start, end};
    }

    private void addMissingDaysProblem(RouteGenerationRequest request, List<ValidDay> days, List<String> problems) {
        Set<LocalDate> kept = days.stream().map(ValidDay::date).collect(Collectors.toSet());
        List<LocalDate> missing = new ArrayList<>();
        for (LocalDate d = request.startDate(); !d.isAfter(request.endDate()); d = d.plusDays(1)) {
            if (!kept.contains(d)) {
                missing.add(d);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        String listed = missing.stream().limit(MAX_LISTED_MISSING_DAYS)
                .map(LocalDate::toString).collect(Collectors.joining(", "));
        if (missing.size() > MAX_LISTED_MISSING_DAYS) {
            listed += " и еще " + (missing.size() - MAX_LISTED_MISSING_DAYS);
        }
        problems.add("Нет маршрута на даты: " + listed);
    }

    private void addBudgetWarning(RouteGenerationRequest request, List<ValidDay> days, List<String> warnings) {
        // Стоимость точек + стоимость переездов между ними, всё умножается на число людей
        BigDecimal perPerson = days.stream()
                .flatMap(day -> day.points().stream())
                .flatMap(p -> java.util.stream.Stream.of(p.cost(),
                        p.transportFromPrevious() == null ? null : p.transportFromPrevious().cost()))
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = perPerson.multiply(BigDecimal.valueOf(request.peopleCount()));
        BigDecimal limit = request.budget().multiply(BUDGET_FACTOR);
        if (total.compareTo(limit) > 0) {
            warnings.add("Суммарная стоимость маршрута с дорогой (" + total.setScale(0, RoundingMode.HALF_UP)
                    + " ₽ на группу) более чем в 1,5 раза превышает бюджет ("
                    + request.budget().setScale(0, RoundingMode.HALF_UP) + " ₽)");
        }
    }

    private LocalTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return LocalTime.parse(value.trim());
    }

    private String label(LocalDate date, String name) {
        return "День " + date + ", точка «" + (name == null ? "?" : name.trim()) + "»: ";
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}