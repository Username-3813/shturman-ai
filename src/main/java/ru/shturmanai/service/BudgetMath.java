package ru.shturmanai.service;

import ru.shturmanai.dto.response.BudgetBreakdown;
import ru.shturmanai.dto.response.BudgetBreakdown.*;
import ru.shturmanai.entity.*;
import ru.shturmanai.ai.DailyAgenda;
import ru.shturmanai.ai.DailyPlanningSettings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Чистый серверный расчёт: неподтверждённое не становится нулём, факт не считается повторно. */
public final class BudgetMath {
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    private BudgetMath() {}
    private record Key(Long point,BudgetArticleKind kind) {}
    private record Payment(BigDecimal amount,boolean settled) {
        Payment plus(Payment other) { return new Payment(amount.add(other.amount),settled||other.settled); }
    }

    private static final class Totals {
        BigDecimal known=ZERO,confirmed=ZERO,approximate=ZERO,fact=ZERO,unpaid=ZERO;
        int confirmedParts,approximateParts,unknown,remainingUnknown;
        void add(Article a) {
            known=known.add(a.knownSubtotal());
            if (a.quality()==PriceTerms.Quality.CONFIRMED) confirmed=confirmed.add(a.knownSubtotal());
            else approximate=approximate.add(a.knownSubtotal());
            unpaid=unpaid.add(a.unpaidKnown());
            confirmedParts+=a.confirmedParts(); approximateParts+=a.approximateParts();
            unknown+=a.unknownParts(); remainingUnknown+=a.remainingUnknownParts();
        }
        BigDecimal forecast() { return fact.add(unpaid); }
        Category category(BigDecimal limit) {
            return new Category(limit,known,confirmed,approximate,fact,unpaid,forecast(),fact.subtract(known),
                    unknown,remainingUnknown,limit!=null && forecast().compareTo(limit)>0);
        }
        Day day() { return new Day(known,fact,unpaid,forecast(),remainingUnknown); }
    }
    public static BudgetCategory categoryOf(RoutePoint point,BudgetArticleKind kind) {
        if (kind==BudgetArticleKind.TRANSPORT) return BudgetCategory.TRANSPORT;
        return switch(point.getType()) {
            case ATTRACTION -> BudgetCategory.TICKETS;
            case EVENT -> BudgetCategory.ENTERTAINMENT;
            case FOOD -> BudgetCategory.FOOD;
            case TRANSPORT -> BudgetCategory.TRANSPORT;
            case WALK,SHOPPING,CUSTOM -> BudgetCategory.OTHER;
        };
    }

    public static BudgetBreakdown calculate(Trip trip,List<RoutePoint> points,List<Expense> expenses,
                                            Map<BudgetCategory,BigDecimal> limits) {
        Map<BudgetCategory,Totals> categories=new EnumMap<>(BudgetCategory.class);
        for (var c:BudgetCategory.values()) categories.put(c,new Totals());
        Map<String,Totals> days=new TreeMap<>();
        var sum=new Totals();
        Map<Key,Payment> payments=new HashMap<>();
        Map<Long,RoutePoint> pointIndex=new HashMap<>();
        for (var p:points) if (p.getId()!=null) pointIndex.put(p.getId(),p);
        int foreign=0;
        for (Expense expense:expenses) {
            if (!Objects.equals(trip.getCurrency(),expense.getCurrency())) { foreign++; continue; }
            var amount=money(expense.getAmount());
            categories.get(expense.getCategory()).fact=categories.get(expense.getCategory()).fact.add(amount);
            sum.fact=sum.fact.add(amount);
            var p=pointIndex.get(expense.getRoutePointId());
            var kind=expense.getArticleKind();
            boolean linked=p!=null && kind!=null && (kind!=BudgetArticleKind.TRANSPORT || p.getTransportMode()!=null)
                    && categoryOf(p,kind)==expense.getCategory();
            String day=dayKey(linked?p.getDayPlanId():expense.getDay()==null?null:expense.getDay().getId());
            var dt=days.computeIfAbsent(day,k->new Totals());
            dt.fact=dt.fact.add(amount);
            if (linked) payments.merge(new Key(p.getId(),kind),new Payment(amount,expense.isSettlesArticle()),Payment::plus);
        }
        List<Article> articles=new ArrayList<>();
        Map<String,DailyAgenda.Block> venueMeals=new HashMap<>();
        for(var day:DailyAgenda.read(trip.getDailyAgenda())) {
            for(String warning:day.schedule().warnings()) if(warning.startsWith("MEAL_NOT_PLANNED: ")) {
                var kind=DailyPlanningSettings.MealKind.valueOf(warning.substring("MEAL_NOT_PLANNED: ".length()));
                articles.add(mealArticle(trip,null,day.dayId(),new DailyAgenda.Block(DailyAgenda.Kind.MEAL_BREAK,kind,null,null,null,null),Map.of()));
            }
            for(var block:day.schedule().blocks()) {
            if(block.kind()==DailyAgenda.Kind.MEAL_BREAK)
                articles.add(mealArticle(trip,null,day.dayId(),block,Map.of()));
            else if(block.kind()==DailyAgenda.Kind.MEAL_VENUE)
                venueMeals.put(day.dayId()+":"+block.pointOrder(),block);
            }
        }
        for (var point:points) {
            var visit=article(trip,point,BudgetArticleKind.VISIT,payments);
            var meal=venueMeals.get(point.getDayPlanId()+":"+point.getOrderIndex());
            articles.add(meal!=null && meal.averagePerPerson()!=null && visit.quality()==PriceTerms.Quality.UNKNOWN
                    ?mealArticle(trip,point,point.getDayPlanId(),meal,payments):meal==null?visit:visit.withMeal(meal));
            if(point.getTransportMode()!=null) articles.add(article(trip,point,BudgetArticleKind.TRANSPORT,payments));
        }
        // Boundary legs have no route-point ID. Never label an unconfirmed price as free.
        var logistics=ru.shturmanai.ai.TripLogistics.read(trip.getLogistics());
        if (logistics!=null && trip.getStartDate()!=null && trip.getEndDate()!=null) {
            for (var date=trip.getStartDate(); !date.isAfter(trip.getEndDate()); date=date.plusDays(1)) {
                if (logistics.origin(date,trip.getStartDate())!=null)
                    articles.add(unknownBoundary("Дорога до первого посещения: "+date));
                if (logistics.destination(date,trip.getEndDate())!=null)
                    articles.add(unknownBoundary("Дорога после последнего посещения: "+date));
            }
        }
        for (var article:articles) {
            sum.add(article); categories.get(article.category()).add(article);
            days.computeIfAbsent(dayKey(article.dayId()),k->new Totals()).add(article);
        }
        Map<BudgetCategory,Category> categoryView=new LinkedHashMap<>();
        categories.forEach((c,t)->categoryView.put(c,t.category(limits.get(c))));
        Map<String,Day> dayView=new LinkedHashMap<>();
        days.forEach((day,t)->dayView.put(day,t.day()));
        int known=sum.confirmedParts+sum.approximateParts, count=known+sum.unknown;
        Integer percent=count==0?null:BigDecimal.valueOf(known).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(count),0,RoundingMode.HALF_UP).intValueExact();
        return new BudgetBreakdown(trip.getCurrency(),trip.getAdultsCount(),trip.getChildrenCount(),sum.known,
                sum.confirmed,sum.approximate,sum.confirmedParts,sum.approximateParts,sum.unknown,sum.remainingUnknown,foreign,
                percent,!articles.isEmpty() && sum.remainingUnknown==0 && foreign==0,
                sum.unpaid,sum.fact,sum.forecast(),categoryView,dayView,List.copyOf(articles));
    }

    private static Article mealArticle(Trip trip,RoutePoint point,Long day,DailyAgenda.Block meal,Map<Key,Payment> payments) {
        BigDecimal rate=meal.averagePerPerson();
        BigDecimal subtotal=rate==null?ZERO:money(rate.multiply(BigDecimal.valueOf((long)trip.getAdultsCount()+trip.getChildrenCount())));
        var payment=point==null?new Payment(ZERO,false):payments.getOrDefault(new Key(point.getId(),BudgetArticleKind.VISIT),new Payment(ZERO,false));
        Long id=point==null?null:point.getId();
        int unknown=rate==null?1:0;
        return new Article(id,day,BudgetArticleKind.VISIT,BudgetCategory.FOOD,
                point==null?"Питание: "+meal.meal()+(meal.start()==null?" (не запланировано)":" "+meal.start()):point.getName(),rate,PriceTerms.Unit.PER_PERSON,
                rate,rate==null?PriceTerms.Quality.UNKNOWN:PriceTerms.Quality.APPROXIMATE,rate==null?null:CostSource.ESTIMATE,
                null,null,subtotal,0,rate==null?0:1,unknown,payment.amount(),payment.settled(),
                payment.settled()?ZERO:subtotal.subtract(payment.amount()).max(ZERO),payment.settled()?0:unknown,meal.meal(),meal.start());
    }

    private static Article unknownBoundary(String name) {
        return new Article(null,null,BudgetArticleKind.TRANSPORT,BudgetCategory.TRANSPORT,name,null,
                PriceTerms.Unit.PER_GROUP,null,PriceTerms.Quality.UNKNOWN,null,null,null,ZERO,0,0,1,
                ZERO,false,ZERO,1);
    }

    private static Article article(Trip trip,RoutePoint point,BudgetArticleKind kind,Map<Key,Payment> payments) {
        boolean visit=kind==BudgetArticleKind.VISIT;
        var terms=visit?point.getVisitPrice():point.getLegPrice();
        BigDecimal rate=visit?point.getCostEstimate():point.getTransportCost();
        CostSource source=visit?point.getCostSource():point.getTransportCostSource();
        if (terms==null || terms.getQuality()==PriceTerms.Quality.UNKNOWN || rate==null || rate.signum()<0
                || !Objects.equals(trip.getCurrency(),point.getCurrency())
                || (terms.getQuality()==PriceTerms.Quality.CONFIRMED && (terms.getCheckedOn()==null
                   || terms.getReference()==null || terms.getReference().isBlank()))) {
            terms=PriceTerms.unknown(); rate=null; source=null;
        }
        var quality=terms.getQuality();
        BigDecimal subtotal=ZERO;
        int known=0,unknown=0;
        if (rate==null) unknown=1;
        else {
            known=1;
            subtotal=money(terms.getUnit()==PriceTerms.Unit.PER_GROUP?rate:rate.multiply(BigDecimal.valueOf(trip.getAdultsCount())));
            if (terms.getUnit()==PriceTerms.Unit.PER_PERSON && trip.getChildrenCount()>0) {
                var tiers=terms.getAgeRates();
                if(!tiers.isEmpty()) {
                    var daily=DailyPlanningSettings.read(trip.getDailyPlanning());
                    for(int i=0;i<trip.getChildrenCount();i++) {
                        Integer age=daily!=null && daily.children().size()==trip.getChildrenCount()?daily.children().get(i).age():null;
                        var tier=tiers.stream().filter(t->t.covers(age)).findFirst().orElse(null);
                        if(tier==null) unknown++;
                        else {known++; subtotal=subtotal.add(money(tier.amount()));}
                    }
                } else if (terms.getChildRate()==null) unknown++;
                else { known++; subtotal=subtotal.add(money(terms.getChildRate().multiply(BigDecimal.valueOf(trip.getChildrenCount())))); }
            }
        }
        var payment=payments.getOrDefault(new Key(point.getId(),kind),new Payment(ZERO,false));
        return new Article(point.getId(),point.getDayPlanId(),kind,categoryOf(point,kind),point.getName(),rate,terms.getUnit(),
                terms.getChildRate(),quality,source,terms.getReference(),terms.getCheckedOn(),subtotal,
                quality==PriceTerms.Quality.CONFIRMED?known:0,quality==PriceTerms.Quality.APPROXIMATE?known:0,unknown,
                payment.amount(),payment.settled(),payment.settled()?ZERO:subtotal.subtract(payment.amount()).max(ZERO),
                payment.settled()?0:unknown);
    }
    /** Для старых выгрузок, которым нужна одна сумма: только полная цена на группу. */
    public static BigDecimal groupPrice(Trip trip,RoutePoint point,BudgetArticleKind kind) {
        if(kind==BudgetArticleKind.TRANSPORT && point.getTransportMode()==null) return null;
        var a=article(trip,point,kind,Map.of());
        return a.unknownParts()==0?a.knownSubtotal():null;
    }
    static BigDecimal money(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
    private static String dayKey(Long day) { return day==null?"UNASSIGNED":day.toString(); }
}
