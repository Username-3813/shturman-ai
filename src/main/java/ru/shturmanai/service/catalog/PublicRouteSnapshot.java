package ru.shturmanai.service.catalog;

import ru.shturmanai.dto.request.PublishRouteRequest;
import ru.shturmanai.ai.TravelerPreferences.Category;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.service.BudgetMath;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static ru.shturmanai.service.catalog.PublicRoute.*;

/** Только явно указанные метаданные плюс подтверждённые места. Не сериализует ни одну JPA-сущность. */
public final class PublicRouteSnapshot {
    private PublicRouteSnapshot() {}
    public record Snapshot(String title,String description,String city,int duration,int attractions,
            BigDecimal budget,Integer completeness,Season season,GroupKind groupKind,List<Category> categories,
            Boolean familySuitable,List<Day> days) {}

    public static Snapshot capture(Trip trip,List<DayPlan> days,List<RoutePoint> points,PublishRouteRequest request) {
        if(request==null || !Boolean.TRUE.equals(request.consentToPublish()))
            throw new BadRequestException("Подтверди публикацию снимка маршрута");
        String title=clean(request.title(),120),description=clean(request.description(),1000);
        List<Category> categories=request.categories()==null?List.of():request.categories();
        if(categories.size()>8 || categories.stream().anyMatch(Objects::isNull)
                ||new HashSet<>(categories).size()!=categories.size())
            throw new BadRequestException("Укажи до восьми уникальных категорий");
        long duration=ChronoUnit.DAYS.between(trip.getStartDate(),trip.getEndDate())+1;
        if(duration<1 || duration>14 || trip.getStatus()==TripStatus.CANCELED || !"RUB".equals(trip.getCurrency()))
            throw new BadRequestException("Поездка не подходит для публикации");
        if(points.size()>300) throw new BadRequestException("Снимок маршрута превышает допустимый размер");
        var selected=new ArrayList<RoutePoint>();
        var publicDays=new ArrayList<Day>();
        for(var day:days) {
            if(day.getDayNumber()<1 || day.getDayNumber()>duration) throw new BadRequestException("Неверный день маршрута");
            var places=new ArrayList<Place>();
            for(var p:points) if(Objects.equals(p.getDayPlanId(),day.getId()) && verified(p)) {
                places.add(new Place(p.getDgisId(),p.getName(),p.getType()));selected.add(p);
            }
            publicDays.add(new Day(day.getDayNumber(),List.copyOf(places)));
        }
        int attractions=(int) selected.stream().filter(p->p.getType()==PointType.ATTRACTION || p.getType()==PointType.EVENT).count();
        if(attractions==0) throw new BadRequestException("Нужно хотя бы одно подтверждённое место посещения");
        // Без частных расходов, заметок, источников цен или лимитов. При неизвестной сумме цена всей поездки неизвестна.
        // Если пропущена хотя бы одна частная точка, также не выдаём неполную сумму за полный бюджет.
        var breakdown=BudgetMath.calculate(trip,points,List.of(),Map.of());
        BigDecimal budget=breakdown.unknownParts()==0 && points.size()==selected.size() &&
                breakdown.completenessPercent()!=null && trip.getPeopleCount()>0
                ?breakdown.plannedKnown().divide(BigDecimal.valueOf(trip.getPeopleCount()),2,RoundingMode.HALF_UP):null;
        if(budget!=null && budget.compareTo(new BigDecimal("999999999999.99"))>0) budget=null;
        Integer completeness=points.size()==selected.size()?breakdown.completenessPercent():null;
        int month=trip.getStartDate().getMonthValue();
        Season season=month==12||month<=2?Season.WINTER:month<=5?Season.SPRING:month<=8?Season.SUMMER:Season.AUTUMN;
        GroupKind group=trip.getChildrenCount()>0?GroupKind.FAMILY:trip.getAdultsCount()==1?GroupKind.SOLO:
                trip.getAdultsCount()==2?GroupKind.COUPLE:GroupKind.GROUP;
        // Даже если какой-то день ещё пуст, его номер сохраняется без подстановки вымышленных мест.
        var byDay=new HashMap<Integer,Day>();
        for(var day:publicDays) byDay.put(day.dayNumber(),day);
        var allDays=new ArrayList<Day>();
        for(int n=1;n<=duration;n++) allDays.add(byDay.getOrDefault(n,new Day(n,List.of())));
        return new Snapshot(title,description,trip.getCity(),(int)duration,attractions,budget,completeness,
                season,group,List.copyOf(categories),request.familySuitable(),List.copyOf(allDays));
    }
    private static boolean verified(RoutePoint p) {
        return p.getDgisId()!=null && !p.getDgisId().isBlank() && p.getCatalogVerifiedAt()!=null
                && p.getLatitude()!=null && p.getLongitude()!=null && p.getName()!=null && !p.getName().isBlank()
                && switch(p.getType()) { case ATTRACTION,EVENT,FOOD,SHOPPING -> true; default -> false; };
    }
    private static String clean(String s,int max) {
        if(s==null || s.isBlank() || s.length()>max || s.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))
            throw new BadRequestException("Укажи корректный публичный заголовок и описание");
        return s.strip();
    }
}
