package ru.shturmanai.service.provider;

import ru.shturmanai.entity.ServiceSwitch;

public enum ProviderOperation {
    AI_COMPLETION("AI", "ai", ServiceSwitch.Service.AI),
    DGIS_PLACES("DGIS", "dgis-places", ServiceSwitch.Service.PLACES),
    DGIS_GEOCODER("DGIS", "dgis-geocoder", ServiceSwitch.Service.GEOCODER),
    WEATHER_FORECAST("WEATHER", "weather", ServiceSwitch.Service.WEATHER);

    private final String provider;
    private final String key;
    private final ServiceSwitch.Service service;

    ProviderOperation(String provider, String key, ServiceSwitch.Service service) {
        this.provider = provider;
        this.key = key;
        this.service = service;
    }

    public String provider() { return provider; }
    public String key() { return key; }
    public ServiceSwitch.Service service() { return service; }
}
