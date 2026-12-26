package ru.shturmanai.service;

import ru.shturmanai.entity.AppSetting.ValueType;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.service.provider.ProviderBudgetPolicy;
import java.math.BigDecimal;
import java.net.URI;
import java.util.*;

/** Только настройки, которые действительно читаются во время работы. Секреты и параметры запуска исключены. */
public final class OpsSettingPolicy {
    private OpsSettingPolicy() {}
    public record Spec(String key,ValueType type,String fallback,String min,String max) {}
    private static final Map<String,Spec> SPECS=specs();

    private static Map<String,Spec> specs() {
        var m=new TreeMap<String,Spec>();
        var quotas=Map.ofEntries(
                Map.entry("full-generation-per-day",2),Map.entry("full-generation-attempts-per-day",5),
                Map.entry("partial-rebuild-per-day",5),Map.entry("partial-rebuild-per-month",20),
                Map.entry("ai-chat-per-day",20),Map.entry("ai-chat-per-month",150),Map.entry("group-chat-per-day",50),
                Map.entry("place-search-per-minute",10),Map.entry("place-search-per-day",100),
                Map.entry("packing-per-day",3),Map.entry("weather-advice-per-day",3),Map.entry("pdf-export-per-day",10),
                Map.entry("publication-per-month",5),Map.entry("publication-submissions-per-day",5),
                Map.entry("publication-reports-per-day",5),Map.entry("reserve-chat-per-day",10),Map.entry("reserve-rebuild-per-day",2));
        quotas.forEach((key,value)->number(m,"app.quotas."+key,value,1,10000));
        number(m,"app.trips.max-active",5,1,100);
        number(m,"app.trips.max-members",6,1,20);
        bool(m,"app.catalog.publication-enabled",false);
        bool(m,"app.weather.monitor-enabled",false);
        number(m,"app.weather.monitor-lead-hours",48,1,72);
        number(m,"app.weather.monitor-interval-hours",6,3,24);
        number(m,"app.weather.monitor-user-checks-per-day",8,1,24);
        number(m,"app.weather.monitor-batch-size",4,1,10);
        number(m,"app.weather.preview-valid-minutes",360,10,360);
        decimal(m,"app.weather.rebuild-precipitation-mm","1","0.1","50");
        number(m,"app.weather.rebuild-precipitation-probability",70,1,100);
        decimal(m,"app.weather.rebuild-wind-kmh","40","10","150");
        decimal(m,"app.weather.rebuild-cold-c","-15","-60","0");
        decimal(m,"app.weather.rebuild-heat-c","32","20","60");
        number(m,"app.auth.new-account-requests-before-check",100,1,10000);
        for(String service:List.of("captcha","mail"))
            for(String period:List.of("day","month"))
                number(m,"app.auth."+service+"."+period+"-limit",0,1,1000000);
        Map.of("login-per-minute",5,"register-per-minute",3,"register-per-hour",5,
                "refresh-per-minute",30,"mail-per-address-hour",3,"mail-per-ip-hour",10)
                .forEach((key,value)->number(m,"app.rate-limit."+key,value,1,1000000));
        String p=ProviderBudgetPolicy.PREFIX;
        bool(m,p+"enabled",false);
        var operations=List.of("ai","dgis-places","dgis-geocoder","weather");
        var scopes=new ArrayList<>(List.of("project","ai","dgis","weather"));
        for(String operation:operations) {
            String prefix=p+"operation."+operation+".";
            bool(m,prefix+"approved",false);
            number(m,prefix+"upper-bound-kopecks",null,0,1_000_000_000_000L);
            string(m,prefix+"reference");
            scopes.add("operation."+operation);
        }
        for(String scope:scopes) for(String period:List.of("day","month")) {
            number(m,p+scope+"."+period+".money-kopecks",null,0,1_000_000_000_000L);
            number(m,p+scope+"."+period+".requests",null,1,1_000_000_000_000L);
        }
        for(String scope:List.of("user.day","generation.job")) {
            number(m,p+scope+".money-kopecks",null,0,1_000_000_000_000L);
            number(m,p+scope+".requests",null,1,1_000_000_000_000L);
        }
        number(m,p+"operation.ai.max-input-bytes",null,1,1_000_000_000_000L);
        number(m,p+"operation.ai.max-output-tokens",null,1,1_000_000_000_000L);
        string(m,p+"operation.ai.approved-model");string(m,p+"operation.ai.approved-endpoint");
        return Collections.unmodifiableMap(m);
    }
    private static void number(Map<String,Spec> m,String key,Integer fallback,long min,long max) {
        m.put(key,new Spec(key,ValueType.INT,fallback==null?null:fallback.toString(),Long.toString(min),Long.toString(max)));
    }
    private static void decimal(Map<String,Spec> m,String key,String fallback,String min,String max) {
        m.put(key,new Spec(key,ValueType.DECIMAL,fallback,min,max));
    }
    private static void bool(Map<String,Spec> m,String key,boolean fallback) {
        m.put(key,new Spec(key,ValueType.BOOL,Boolean.toString(fallback),null,null));
    }
    private static void string(Map<String,Spec> m,String key) {m.put(key,new Spec(key,ValueType.STRING,null,null,null));}

    public static Collection<Spec> all() {return SPECS.values();}
    public static boolean supported(String key) {return key!=null && SPECS.containsKey(key);}
    public static Spec require(String key) {
        if(key==null || !supported(key)) throw new BadRequestException("Неизвестная или недоступная для OPS настройка");
        return SPECS.get(key);
    }
    public static String reason(String reason) {
        if(reason==null || reason.isBlank() || reason.length()>500)
            throw new BadRequestException("Укажи причину изменения (до 500 символов)");
        return reason.strip();
    }
    public static String validate(String key,String value,String reason) {
        var spec=require(key);reason(reason);
        if(value==null || value.isBlank() || value.length()>500) throw new BadRequestException("Укажи значение настройки");
        String v=value.strip();
        try {
            switch(spec.type()) {
                case BOOL -> {
                    if(!Set.of("true","false").contains(v.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException();
                    v=v.toLowerCase(Locale.ROOT);
                }
                case INT -> {
                    long n=Long.parseLong(v);
                    if(n<Long.parseLong(spec.min()) || n>Long.parseLong(spec.max())) throw new IllegalArgumentException();
                    v=Long.toString(n);
                }
                case DECIMAL -> {
                    if(!v.matches("-?[0-9]{1,6}(\\.[0-9]{1,4})?")) throw new IllegalArgumentException();
                    var n=new BigDecimal(v);
                    if(n.compareTo(new BigDecimal(spec.min()))<0 || n.compareTo(new BigDecimal(spec.max()))>0)
                        throw new IllegalArgumentException();
                    v=n.stripTrailingZeros().toPlainString();
                }
                case STRING -> {
                    if(v.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
                    if(key.endsWith(".approved-endpoint")) {
                        var uri=URI.create(v);
                        if(uri.getScheme()==null || !Set.of("https","http").contains(uri.getScheme()) || uri.getHost()==null
                                || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null)
                            throw new IllegalArgumentException();
                    }
                }
            }
        } catch(IllegalArgumentException ex) {throw new BadRequestException("Недопустимое значение настройки");}
        if(key.startsWith(ProviderBudgetPolicy.PREFIX)) ProviderBudgetPolicy.validateSetting(key,v,reason);
        if(key.startsWith("app.weather.monitor-")) WeatherMonitorPolicy.validateSetting(key,v,reason);
        return v;
    }
}
