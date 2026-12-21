package ru.shturmanai.service;

import ru.shturmanai.service.provider.ProviderCallContext;

import ru.shturmanai.ai.AiClient;
import ru.shturmanai.ai.AiResponseException;
import ru.shturmanai.ai.PackingGenerationRequest;
import ru.shturmanai.ai.PackingListResult;
import ru.shturmanai.dto.request.GeneratePackingListRequest;
import ru.shturmanai.dto.request.SavePackingItemRequest;
import ru.shturmanai.dto.response.PackingListResponse;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.PackingCategory;
import ru.shturmanai.entity.PackingItem;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.PackingItemRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class PackingService {

    private static final Logger log = LoggerFactory.getLogger(PackingService.class);

    private final TripService tripService;
    private final PackingItemRepository packingItemRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final WeatherClient weatherClient;
    private final AiClient aiClient;
    private final long timeoutSeconds;
    private final ru.shturmanai.service.quota.QuotaService quotaService;
    private final ru.shturmanai.service.SwitchService switchService;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public PackingService(TripService tripService,
                          PackingItemRepository packingItemRepository,
                          DayWeatherRepository dayWeatherRepository,
                          WeatherClient weatherClient,
                          AiClient aiClient,
                          @Value("${app.ai.chat-timeout-seconds}") long timeoutSeconds,
                          ru.shturmanai.service.quota.QuotaService quotaService,
                          ru.shturmanai.service.SwitchService switchService) {
        this.quotaService = quotaService;
        this.switchService = switchService;
        this.tripService = tripService;
        this.packingItemRepository = packingItemRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.weatherClient = weatherClient;
        this.aiClient = aiClient;
        this.timeoutSeconds = timeoutSeconds;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @Transactional(readOnly = true)
    public PackingListResponse list(Long userId, Long tripId) {
        tripService.getOwned(userId, tripId);
        List<PackingListResponse.ItemResponse> items = packingItemRepository
                .findByTripIdOrderByCategoryAscIdAsc(tripId).stream()
                .map(PackingListResponse.ItemResponse::from).toList();
        return PackingListResponse.of(tripId, items, List.of());
    }

    @Transactional
    public PackingListResponse.ItemResponse add(Long userId, Long tripId, SavePackingItemRequest request) {
        tripService.getOwnedEditable(userId, tripId);
        PackingItem item = new PackingItem();
        item.setTripId(tripId);
        item.setName(request.name().trim());
        item.setCategory(parseCategory(request.category()));
        item.setQuantity(request.quantity() == null ? 1 : request.quantity());
        item.setPacked(Boolean.TRUE.equals(request.packed()));
        item.setSource(PointSource.USER);
        return PackingListResponse.ItemResponse.from(packingItemRepository.save(item));
    }

    @Transactional
    public PackingListResponse.ItemResponse update(Long userId, Long tripId, Long itemId, SavePackingItemRequest request) {
        tripService.getOwnedEditable(userId, tripId);
        PackingItem item = packingItemRepository.findByIdAndTripId(itemId, tripId)
                .orElseThrow(() -> new NotFoundException("Пункт чек-листа не найден"));

        if (request.name() != null) {
            String name = request.name().trim();
            if (name.isEmpty()) throw new BadRequestException("Название вещи не должно быть пустым");
            item.setName(name);
        }
        if (request.category() != null) item.setCategory(parseCategory(request.category()));
        if (request.quantity() != null) item.setQuantity(request.quantity());
        if (request.packed() != null) item.setPacked(request.packed());
        return PackingListResponse.ItemResponse.from(packingItemRepository.save(item));
    }

    @Transactional
    public void delete(Long userId, Long tripId, Long itemId) {
        tripService.getOwnedEditable(userId, tripId);
        PackingItem item = packingItemRepository.findByIdAndTripId(itemId, tripId)
                .orElseThrow(() -> new NotFoundException("Пункт чек-листа не найден"));
        packingItemRepository.delete(item);
    }

    /**
     * Генерирует чек-лист нейросетью по данным поездки и погоде.
     * Текущий список вещей полностью заменяется сгенерированным.
     */
    @Transactional
    public PackingListResponse generate(Long userId, Long tripId, GeneratePackingListRequest request) {
        // Квота списка вещей: 3 за сутки (НФТ-046); ИИ должен быть включён
        quotaService.consume(userId, ru.shturmanai.service.quota.QuotaType.PACKING);
        switchService.requireEnabled(ru.shturmanai.entity.ServiceSwitch.Service.AI);
        Trip trip = tripService.getOwnedEditable(userId, tripId);
        boolean withChildren = request != null && Boolean.TRUE.equals(request.withChildren());

        PackingGenerationRequest aiRequest = new PackingGenerationRequest(
                trip.getId(), trip.getCity(), trip.getStartDate(), trip.getEndDate(),
                trip.getPeopleCount(), withChildren, trip.getInterests(), fetchWeather(trip));

        PackingListResult result = callAi(aiRequest);

        packingItemRepository.deleteAllForTrip(trip.getId());
        for (PackingListResult.Item draft : result.items()) {
            PackingItem item = new PackingItem();
            item.setTripId(tripId);
            item.setName(draft.name());
            item.setCategory(parseCategory(draft.category()));
            item.setQuantity(Math.max(1, draft.quantity()));
            item.setPacked(false);
            item.setSource(PointSource.AI);
            item.setNote(draft.reason());
            packingItemRepository.save(item);
        }

        List<PackingListResponse.ItemResponse> items = packingItemRepository
                .findByTripIdOrderByCategoryAscIdAsc(tripId).stream()
                .map(PackingListResponse.ItemResponse::from).toList();
        return PackingListResponse.of(tripId, items, result.warnings());
    }

    private PackingCategory parseCategory(String raw) {
        if (raw == null || raw.isBlank()) return PackingCategory.OTHER;
        try {
            return PackingCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Неизвестная категория: " + raw);
        }
    }

    private WeatherForecast fetchWeather(Trip trip) {
        try {
            WeatherForecast forecast = weatherClient.getForecast(
                    trip.getCityLatitude(), trip.getCityLongitude(), trip.getStartDate(), trip.getEndDate());
            if (forecast != null && forecast.days() != null && !forecast.days().isEmpty()) return forecast;
        } catch (Exception e) {
            log.info("Прогноз погоды для чек-листа поездки {}: {}", trip.getId(), e.getMessage());
        }
        // Fallback: сохранённый снимок погоды из БД
        List<DayWeather> saved = dayWeatherRepository.findByTripIdOrderByDate(trip.getId());
        if (saved.isEmpty()) return null;
        List<WeatherForecast.DayForecast> days = saved.stream()
                .map(w -> new WeatherForecast.DayForecast(w.getDate(), w.getTemperatureMin(), w.getTemperatureMax(),
                        w.getPrecipitationMm(), w.getPrecipitationProb(), w.getWindSpeedMax(),
                        w.getWeatherCode(), w.getDescription()))
                .toList();
        return new WeatherForecast(null, trip.getStartDate(), trip.getEndDate(), days);
    }

    private PackingListResult callAi(PackingGenerationRequest request) {
        var providerContext = ProviderCallContext.capture();
        CompletableFuture<PackingListResult> future = CompletableFuture.supplyAsync(
                () -> providerContext.call(() -> aiClient.generatePackingList(request)), executor);
        try {
            PackingListResult result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            if (result == null || result.items() == null || result.items().isEmpty()) {
                throw new ExternalServiceException("Нейросеть вернула пустой чек-лист. Повтори позже");
            }
            return result;
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Нейросеть не собрала чек-лист за {} сек. по поездке {}", timeoutSeconds, request.tripId());
            throw new ExternalServiceException("Нейросеть не ответила вовремя. Повтори позже");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ExternalServiceException external) throw external;
            if (cause instanceof AiResponseException ai) {
                throw new ExternalServiceException("Ответ нейросети не разобрать: " + ai.getMessage());
            }
            log.error("Ошибка AI при генерации чек-листа поездки {}", request.tripId(), cause);
            throw new ExternalServiceException("Нейросеть временно недоступна. Повтори позже");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExternalServiceException("Генерация чек-листа прервана. Повтори позже");
        }
    }
}
