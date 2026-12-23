package ru.shturmanai.service;

import org.springframework.context.annotation.Profile;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
public class WeatherMonitorDispatcher {
    private final WeatherMonitorService service;
    public WeatherMonitorDispatcher(WeatherMonitorService service) { this.service=service; }

    @Scheduled(initialDelay=60_000,fixedDelayString="${app.weather.monitor-poll-ms:60000}")
    public void dispatch() {
        try { service.runBatch(); }
        catch (TaskRejectedException busy) { /* Уже проверяем. Остальные поездки ждут в БД. */ }
    }
}
