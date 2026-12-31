package ru.shturmanai.ai;

import ru.shturmanai.dto.request.CreateTripRequest;
import ru.shturmanai.exception.BadRequestException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Недоверенные предложения до создания поездки: никакой маршрут и никакие факты о месте. */
public final class TripPreparation {
    private TripPreparation() {}

    public record Fields(String city,LocalDate startDate,LocalDate endDate,BigDecimal budget,
                         Integer adultsCount,Integer childrenCount,List<String> interests,
                         Pace pace,String transportPreference,Integer maxDailyWalkingKm) {
        public static Fields empty() {return new Fields(null,null,null,null,null,null,null,null,null,null);}

        public Fields {
            city=city==null?null:bounded(city,100,"city");
            if(city!=null && !city.matches("[\\p{L}\\p{M} .'-]{1,100}"))
                throw bad("city");
            for(var date:Arrays.asList(startDate,endDate))
                if(date!=null && (date.getYear()<1900 || date.getYear()>2100)) throw bad("date");
            if(budget!=null) {
                budget=budget.stripTrailingZeros();
                if(budget.signum()<0 || budget.scale()>2 || budget.compareTo(new BigDecimal("9999999999.99"))>0)
                    throw bad("budget");
                budget=budget.setScale(2);
            }
            if(adultsCount!=null && (adultsCount<1 || adultsCount>20)) throw bad("adultsCount");
            if(childrenCount!=null && (childrenCount<0 || childrenCount>19)) throw bad("childrenCount");
            if(interests!=null) interests=labels(interests,20,50);
            if(pace!=null && pace!=Pace.SLOW && pace!=Pace.MODERATE && pace!=Pace.INTENSE) throw bad("pace");
            if(transportPreference!=null && !Set.of("WALK","PUBLIC_TRANSPORT","TAXI","CARSHARING","COMBINED")
                    .contains(transportPreference)) throw bad("transportPreference");
            if(maxDailyWalkingKm!=null && (maxDailyWalkingKm<1 || maxDailyWalkingKm>50)) throw bad("maxDailyWalkingKm");
        }

        /** Только непустые извлечённые значения; null сохраняет прежний параметр. */
        public Fields merge(Fields p) {
            return new Fields(p.city==null?city:p.city,p.startDate==null?startDate:p.startDate,
                    p.endDate==null?endDate:p.endDate,p.budget==null?budget:p.budget,
                    p.adultsCount==null?adultsCount:p.adultsCount,p.childrenCount==null?childrenCount:p.childrenCount,
                    p.interests==null?interests:p.interests,p.pace==null?pace:p.pace,
                    p.transportPreference==null?transportPreference:p.transportPreference,
                    p.maxDailyWalkingKm==null?maxDailyWalkingKm:p.maxDailyWalkingKm);
        }
        public List<String> questions() {
            List<String> result=new ArrayList<>();
            if(city==null) result.add("CITY_REQUIRED");
            if(startDate==null) result.add("START_DATE_REQUIRED");
            if(endDate==null) result.add("END_DATE_REQUIRED");
            if(startDate!=null && endDate!=null && (endDate.isBefore(startDate)
                    || java.time.temporal.ChronoUnit.DAYS.between(startDate,endDate)>=14)) result.add("DATE_RANGE_INVALID");
            if(budget==null) result.add("BUDGET_RUB_REQUIRED");
            if(adultsCount==null) result.add("ADULTS_REQUIRED");
            if(childrenCount==null) result.add("CHILDREN_REQUIRED");
            if(adultsCount!=null && childrenCount!=null && adultsCount+childrenCount>20) result.add("GROUP_SIZE_INVALID");
            return List.copyOf(result);
        }
        public CreateTripRequest createRequest() {
            if(!questions().isEmpty()) throw new BadRequestException("Уточни обязательные параметры поездки");
            return new CreateTripRequest(city,city,startDate,endDate,budget,adultsCount+childrenCount,adultsCount,
                    childrenCount,"RUB",pace,transportPreference,null,interests,false,maxDailyWalkingKm);
        }
    }

    /** Не URL, не ID, не рубрика, придуманная моделью. CATEGORY всегда превращаем в серверную фразу. */
    public enum Category {
        museum("музеи"), architecture("архитектурные достопримечательности"), park("парки"), nature("природа"),
        culture("выставки"), family("семейные развлечения"), food("кафе"), event("мероприятия"),
        shopping("магазины"), active("активный отдых"), walk("прогулки"), science("планетарии"),
        attraction("достопримечательности");
        private final String label;
        Category(String label) {this.label=label;}
        public String label() {return label;}
    }
    public enum Kind {CATEGORY,NAME}
    public record SearchHint(Kind kind,String text,Category category,List<String> interests) {
        public SearchHint {
            if(kind==null || category==null || text==null || interests==null) throw bad("searchQueries");
            text=bounded(text,120,"searchQueries.text");
            if(!text.matches("[\\p{L}\\p{M}\\p{N} .,'«»\"()–-]+") || text.chars().noneMatch(Character::isLetter))
                throw bad("searchQueries.text");
            interests=labels(interests,5,50);
            if(kind==Kind.CATEGORY) text=category.label();
        }
    }

    public record Data(Fields fields,List<SearchHint> hints,boolean unresolved) {
        public Data {
            fields=fields==null?Fields.empty():fields;
            hints=canonicalHints(hints);
        }
        public static Data empty() {return new Data(Fields.empty(),List.of(),false);}
        public List<String> questions() {
            var result=new ArrayList<>(fields.questions());
            if(unresolved) result.add("REVIEW_UNRESOLVED_REQUIREMENTS");
            return List.copyOf(result);
        }
    }
    public record Extracted(Fields fields,List<SearchHint> queries,boolean needsClarification) {}

    /** Ограничивает и перемежает интересы/групповые фразы с подсказками при прежнем общем лимите 6. */
    public static List<String> searchPhrases(List<String> base,List<SearchHint> hints,boolean needsVenue) {
        var result=new LinkedHashMap<String,String>();
        var canonical=canonicalHints(hints);
        if(canonical.isEmpty()) {
            if(!needsVenue) return List.copyOf(base);
            if(!base.isEmpty()) put(result,base.getFirst());
            put(result,"кафе");
            for(String value:base) if(result.size()<6) put(result,value);
            return List.copyOf(result.values());
        }
        put(result,"достопримечательности");
        if(needsVenue) put(result,"кафе");
        var a=base.iterator();var b=canonical.iterator();
        while(result.size()<6 && (a.hasNext() || b.hasNext())) {
            if(a.hasNext()) put(result,a.next());
            if(result.size()<6 && b.hasNext()) put(result,b.next().text());
        }
        return List.copyOf(result.values());
    }
    private static void put(Map<String,String> m,String v) {
        if(v!=null && !v.isBlank()) m.putIfAbsent(v.strip().toLowerCase(Locale.ROOT),v.strip());
    }
    public static List<SearchHint> readHints(String raw,tools.jackson.databind.json.JsonMapper json) {
        if(raw==null || raw.isBlank()) return List.of();
        return canonicalHints(json.readValue(raw,new tools.jackson.core.type.TypeReference<List<SearchHint>>() {}));
    }

    public static List<SearchHint> canonicalHints(List<SearchHint> input) {
        if(input==null) return List.of();
        var result=new LinkedHashMap<String,SearchHint>();
        for(var h:input) {
            if(h==null) throw bad("searchQueries");
            if(result.size()==6) break;
            result.putIfAbsent(h.text().toLowerCase(Locale.ROOT),h);
        }
        return List.copyOf(result.values());
    }

    private static final Pattern PRIVATE=Pattern.compile("(?iu)(https?://|www\\.|[\\w.+-]+@[\\w.-]+\\.[\\p{L}]{2,}|(?<!\\d)(?:\\+7|8)[ ()-]*(?:\\d[ ()-]*){9}\\d(?!\\d)|(?:ул\\.|улица|проспект|квартира|паспорт|пароль|токен|api[_ -]?key)\\s*[:№]?\\s*\\S)");
    public static String validateMessage(String input) {
        if(input==null || input.isBlank()) return null;
        if(input.codePointCount(0,input.length())>2000 || input.codePoints().anyMatch(c->Character.isISOControl(c)
                && c!='\n' && c!='\r' && c!='\t')) throw bad("message");
        if(PRIVATE.matcher(input).find()) throw new BadRequestException("Не отправляй в диалог адреса, контакты, пароли и ключи");
        return input.strip();
    }
    private static String bounded(String v,int max,String field) {
        if(v==null || v.isBlank() || v.codePointCount(0,v.length())>max
                || v.codePoints().anyMatch(Character::isISOControl) || PRIVATE.matcher(v).find()) throw bad(field);
        return v.strip();
    }
    private static List<String> labels(List<String> values,int count,int size) {
        if(values.size()>count) throw bad("interests");
        var result=new LinkedHashSet<String>();
        for(var label:values) result.add(bounded(label,size,"interests"));
        return List.copyOf(result);
    }
    static BadRequestException bad(String field) {return new BadRequestException("Некорректное поле: "+field);}
}
