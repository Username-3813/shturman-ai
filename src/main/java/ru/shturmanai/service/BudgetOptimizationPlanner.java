package ru.shturmanai.service;

import ru.shturmanai.dto.response.BudgetBreakdown;
import ru.shturmanai.entity.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Не делает внешних запросов и не меняет сущности. Удаляет только безопасный суффикс дня. */
public final class BudgetOptimizationPlanner {
    private BudgetOptimizationPlanner() {}
    public static final int MAX_SKIPS = 10;
    private static final Set<PointType> OPTIONAL = Set.of(PointType.ATTRACTION, PointType.EVENT, PointType.SHOPPING, PointType.WALK);

    public record DaySlots(Long id,int dayNumber,LocalDate date,String title,List<RoutePoint> points) {}
    public enum Status { NO_KNOWN_EXCESS, NO_SAFE_CHANGES, PARTIAL_SAVINGS, KNOWN_LIMITS_MET }
    public record Summary(BigDecimal forecast,BigDecimal fact,BigDecimal confirmedPlanned,BigDecimal approximatePlanned,
                          int remainingUnknownParts,boolean forecastComplete,int excludedCurrencyExpenses,
                          Map<BudgetCategory,BudgetBreakdown.Category> categories) {}
    public record Removal(Long pointId,Long dayId,int dayNumber,LocalDate date,String name,LocalTime start,LocalTime end,
                          List<BudgetBreakdown.Article> articles) {}
    public record DayChange(Long dayId,int dayNumber,LocalDate date,String oldTitle,String title,String summary) {}
    public record BlockedTail(Long dayId,Long pointId,String name,String reason) {}
    public record Plan(Status status,int maxSkips,BigDecimal totalBudget,Summary before,Summary after,
                       BigDecimal knownSavings,BigDecimal confirmedSavings,BigDecimal approximateSavings,
                       List<Removal> removals,List<DayChange> dayChanges,List<BlockedTail> blockedTails,List<String> warnings) {}
    private record Choice(int day,int count,int added,BigDecimal gain,BudgetBreakdown breakdown) {}

    public static Plan plan(Trip trip,List<DaySlots> days,List<Expense> expenses,
                            Map<BudgetCategory,BigDecimal> limits,LocalDate today,int maxSkips) {
        if (maxSkips<1 || maxSkips>MAX_SKIPS) throw new IllegalArgumentException("maxSkips");
        var all=days.stream().flatMap(d->d.points().stream()).toList();
        var before=BudgetMath.calculate(trip,all,expenses,limits);
        var total=BudgetMath.money(trip.getBudget());
        var articleMap=before.articles().stream().filter(a->a.pointId()!=null).collect(Collectors.groupingBy(BudgetBreakdown.Article::pointId));
        Set<Long> ids=all.stream().map(RoutePoint::getId).collect(Collectors.toSet());
        int[] allowed=new int[days.size()], selected=new int[days.size()];
        List<BlockedTail> blocked=new ArrayList<>();
        BigDecimal excess=excess(before,total);
        if (excess.signum()>0) {
            for (int i=0;i<days.size();i++) {
                var day=days.get(i);
                if (trip.getLogistics()!=null || trip.getDailyPlanning()!=null || !day.date().isAfter(today) || day.date().isBefore(trip.getStartDate())
                        || day.date().isAfter(trip.getEndDate()) || !validOrder(day.points())) continue;
                // Никогда не опустошаем день, не удаляем место в середине расписания.
                for (int k=1;k<day.points().size() && k<=maxSkips;k++) {
                    var p=day.points().get(day.points().size()-k);
                    String reason=blockedReason(day,p,expenses,ids,articleMap.get(p.getId()));
                    if (reason!=null) {
                        blocked.add(new BlockedTail(day.id(),p.getId(),p.getName(),reason));
                        break;
                    }
                    allowed[i]=k;
                }
            }
        }
        var after=before;
        int used=0;
        // Жадный выбор максимального уменьшения известных превышений на одно исключённое место.
        // При равенстве сохраняем ближайшие дни, выбирая более поздний.
        while (used<maxSkips && excess.signum()>0) {
            Choice best=null;
            for (int i=days.size()-1;i>=0;i--) {
                int old=selected[i];
                for (int count=old+1;count<=allowed[i] && used+count-old<=maxSkips;count++) {
                    selected[i]=count;
                    var trial=BudgetMath.calculate(trip,remaining(days,selected),expenses,limits);
                    BigDecimal gain=excess.subtract(excess(trial,total));
                    int added=count-old;
                    if (gain.signum()>0 && (best==null || gain.multiply(BigDecimal.valueOf(best.added()))
                            .compareTo(best.gain().multiply(BigDecimal.valueOf(added)))>0
                            || (gain.multiply(BigDecimal.valueOf(best.added()))
                            .compareTo(best.gain().multiply(BigDecimal.valueOf(added)))==0 && added<best.added()))) {
                        best=new Choice(i,count,added,gain,trial);
                    }
                }
                selected[i]=old;
            }
            if (best==null) break;
            selected[best.day()]=best.count();
            used+=best.added();after=best.breakdown();excess=excess(after,total);
        }
        List<Removal> removals=new ArrayList<>();
        List<DayChange> changes=new ArrayList<>();
        for (int i=0;i<days.size();i++) {
            if (selected[i]==0) continue;
            var day=days.get(i);
            int keep=day.points().size()-selected[i];
            for (var p:day.points().subList(keep,day.points().size())) {
                removals.add(new Removal(p.getId(),day.id(),day.dayNumber(),day.date(),p.getName(),
                        p.getStartTime(),p.getEndTime(),List.copyOf(articleMap.get(p.getId()))));
            }
            changes.add(new DayChange(day.id(),day.dayNumber(),day.date(),day.title(),"День "+day.dayNumber(),
                    "После оптимизации: "+day.points().subList(0,keep).stream().map(RoutePoint::getName).collect(Collectors.joining(", "))));
        }
        Status status=excess(before,total).signum()==0?Status.NO_KNOWN_EXCESS:
                removals.isEmpty()?Status.NO_SAFE_CHANGES:excess.signum()==0?Status.KNOWN_LIMITS_MET:Status.PARTIAL_SAVINGS;
        List<String> warnings=new ArrayList<>();
        warnings.add("Предлагаются только исключения необязательных последних посещений будущих дней. Цены оставшихся мест и их переезды не меняются.");
        if (trip.getLogistics()!=null || trip.getDailyPlanning()!=null) warnings.add("BOUNDARY_OPTIMIZATION_UNAVAILABLE: автоматическое исключение мест отключено для маршрута с граничными переездами.");
        warnings.add("Возвратный переезд не входит в расчёт; экономия относится к учтённым статьям, а не гарантированной итоговой стоимости.");
        if (!after.forecastComplete()) warnings.add("FORECAST_INCOMPLETE: неизвестные суммы или расходы в другой валюте не позволяют гарантировать соблюдение бюджета.");
        if (before.approximateParts()>0) warnings.add("COST_APPROXIMATE: часть плановых сумм приблизительная.");
        if (status==Status.NO_SAFE_CHANGES || status==Status.PARTIAL_SAVINGS)
            warnings.add("Безопасных исключений недостаточно. Проверь цены, закрепления и лимиты; оплаченные места не исключаются.");
        return new Plan(status,maxSkips,total,summary(before),summary(after),
                before.forecast().subtract(after.forecast()),before.confirmedPlanned().subtract(after.confirmedPlanned()),
                before.approximatePlanned().subtract(after.approximatePlanned()),List.copyOf(removals),
                List.copyOf(changes),List.copyOf(blocked),List.copyOf(warnings));
    }

    private static boolean validOrder(List<RoutePoint> points) {
        int prior=0;
        LocalTime end=null;
        for (var p:points) {
            if (p.getId()==null || p.getOrderIndex()!=++prior || p.getStartTime()==null || p.getEndTime()==null
                    || !p.getEndTime().isAfter(p.getStartTime()) || (end!=null && p.getStartTime().isBefore(end))) return false;
            end=p.getEndTime();
        }
        return true;
    }

    private static String blockedReason(DaySlots day,RoutePoint p,List<Expense> expenses,Set<Long> ids,
                                        List<BudgetBreakdown.Article> articles) {
        if (p.isFixedTime()) return "FIXED_TIME";
        if (p.hasBooking()) return "BOOKING_PROTECTED";
        if (p.isRequiredPlace() || p.isVisited() || p.isPinned() || p.isManualTransport()) return "PROTECTED";
        if (!OPTIONAL.contains(p.getType()) || (p.getSource()!=PointSource.AI && p.getSource()!=PointSource.SERVER)) return "NOT_OPTIONAL";
        if (p.getDgisId()==null || p.getDgisId().isBlank() || p.getCatalogVerifiedAt()==null) return "UNVERIFIED";
        for (var e:expenses) {
            if (Objects.equals(p.getId(),e.getRoutePointId())) return "LINKED_EXPENSE";
            // Незакреплённый платёж может относиться к брони или билету этого дня.
            if (!ids.contains(e.getRoutePointId()) && (e.getDay()==null || Objects.equals(day.id(),e.getDay().getId()))
                    && articles.stream().anyMatch(a->a.category()==e.getCategory())) return "POSSIBLE_PREPAYMENT";
        }
        if (articles.stream().noneMatch(a->a.unpaidKnown().signum()>0)) return "NO_KNOWN_SAVINGS";
        return null;
    }

    private static List<RoutePoint> remaining(List<DaySlots> days,int[] selected) {
        List<RoutePoint> result=new ArrayList<>();
        for(int i=0;i<days.size();i++) result.addAll(days.get(i).points().subList(0,days.get(i).points().size()-selected[i]));
        return result;
    }
    private static BigDecimal excess(BudgetBreakdown b,BigDecimal total) {
        BigDecimal amount=b.forecast().subtract(total).max(BigDecimal.ZERO);
        for(var c:b.categories().values()) if(c.limit()!=null) amount=amount.add(c.forecast().subtract(c.limit()).max(BigDecimal.ZERO));
        return amount;
    }
    private static Summary summary(BudgetBreakdown b) {
        return new Summary(b.forecast(),b.factTotal(),b.confirmedPlanned(),b.approximatePlanned(),
                b.remainingUnknownParts(),b.forecastComplete(),b.excludedCurrencyExpenses(),b.categories());
    }
}
