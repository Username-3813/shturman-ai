package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.service.provider.*;

import java.time.Instant;

@Service
public class WeatherMonitorService {
    private static final Logger log=LoggerFactory.getLogger(WeatherMonitorService.class);
    private final WeatherMonitorStore store;
    private final WeatherClient weather;
    private final SettingsService settings;
    private final SwitchService switches;
    private final AccountRiskService risks;
    private final ProviderBudgetPolicy budget;

    public WeatherMonitorService(WeatherMonitorStore store,WeatherClient weather,SettingsService settings,
                                 SwitchService switches,AccountRiskService risks,ProviderBudgetPolicy budget) {
        this.store=store; this.weather=weather; this.settings=settings; this.switches=switches; this.risks=risks; this.budget=budget;
    }

    /** Отдельный ограниченный исполнитель: длительный HTTP не останавливает таймауты очереди AI. */
    @Async("weatherMonitorExecutor")
    public void runBatch() {
        int max=WeatherMonitorPolicy.Cadence.of(settings).batchSize();
        for(int i=0;i<max;i++) if (!runOne()) break;
    }

    public boolean runOne() {
        if (!settings.getBool("app.weather.monitor-enabled",false) || !switches.isEnabled(ServiceSwitch.Service.WEATHER)
                || !budget.globallyEnabled()) return false;
        try { budget.tariff(ProviderOperation.WEATHER_FORECAST,0,0,"",""); }
        catch (ProviderBudgetException disabled) { return false; }
        var chosen=store.claim(Instant.now(),WeatherMonitorPolicy.Cadence.of(settings));
        if (chosen.isEmpty()) return false;
        var claim=chosen.get();
        var trip=claim.trip();
        try {
            store.requireCurrent(claim,Instant.now());
            risks.requireEligible(trip.getOwnerId());
            switches.requireEnabled(ServiceSwitch.Service.WEATHER);
            if (!settings.getBool("app.weather.monitor-enabled",false)) {
                store.fail(claim,null);
                return false;
            }
            var forecast=claim.cached();
            if (forecast==null) {
                Instant requestedAt=Instant.now();
                // Даже в фоне все обращения проходят обычный ProviderCallGate с учётом владельца.
                var value=new ProviderCallContext(trip.getOwnerId(),null).call(()->weather.getLocalForecast(
                        trip.getCityLatitude(),trip.getCityLongitude(),trip.getStartDate(),trip.getEndDate(),trip.getCityTimezone()));
                forecast=new WeatherMonitorStore.CachedForecast(requestedAt,value);
            }
            var assessment=WeatherMonitorPolicy.assess(trip,claim.days(),forecast.forecast(),
                    WeatherMonitorPolicy.thresholds(settings),Instant.now());
            store.complete(claim,Instant.now(),forecast,assessment);
        } catch (RuntimeException e) {
            Instant retry=null;
            if (e instanceof ProviderBudgetException rejected && rejected.getRetryAfterSeconds()!=null)
                retry=Instant.now().plusSeconds(Math.min(32L*86400,Math.max(1,rejected.getRetryAfterSeconds())));
            try { store.fail(claim,retry); } catch (RuntimeException failure) { e.addSuppressed(failure); }
            log.warn("Фоновая проверка погоды поездки {} не завершена: {}",trip.getId(),e.getClass().getSimpleName());
            // При отказе бюджетного шлюза не перебираем остальные поездки в той же пачке.
            if (e instanceof ProviderBudgetException) return false;
        }
        return true;
    }
}
