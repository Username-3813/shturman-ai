package ru.shturmanai.ai;

import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import java.time.*;
import java.util.*;

/** Проверка целого дня, без обращения к платным провайдерам. */
public final class ManualSchedule {
    private static final ServerRulesRouteBuilder PLANNER=new ServerRulesRouteBuilder();
    private ManualSchedule() {}

    public static boolean isElapsed(RoutePoint p, LocalDate date, LocalDateTime now) {
        return date.isBefore(now.toLocalDate()) || (date.equals(now.toLocalDate())
                && (p.getStartTime()==null || !p.getStartTime().isAfter(now.toLocalTime())));
    }

    public static void validateTimes(LocalTime start,LocalTime end) {
        if(start==null || end==null || start.getSecond()!=0 || end.getSecond()!=0
                || start.getNano()!=0 || end.getNano()!=0 || !end.isAfter(start))
            throw new BadRequestException("Укажи начало и конец посещения с точностью до минуты");
    }

    /** Старый подтверждённый слот доказывает только интервал внутри него. */
    public static boolean verifyHours(RoutePoint point,LocalDate date,LocalTime start,LocalTime end,boolean allowUnknown) {
        var snapshot=OpeningWindowSnapshot.read(point.openingWindows(),date);
        if(snapshot!=null) {
            if(!snapshot.fits(start,end)) throw new ConflictException("Посещение вне сохранённых часов работы: "+point.getName());
            return true;
        }
        if(point.isOpeningHoursChecked() && point.getStartTime()!=null && point.getEndTime()!=null
                && !start.isBefore(point.getStartTime()) && !end.isAfter(point.getEndTime())) return true;
        if(!allowUnknown) throw new ConflictException("Часы работы не подтверждены. Проверь расписание и укажи allowUnverifiedHours");
        return false;
    }

    public static DailyAgenda.Schedule validate(RouteGenerationRequest request, LocalDate date,List<RoutePoint> ordered) {
        var constraints=request.constraints();
        if(constraints.isRestDay(date) && !ordered.isEmpty()) throw new ConflictException("День отдыха не содержит посещений");
        var policy=ServerRulesRouteBuilder.policy(request);
        if(ordered.size()>policy.maxPointsPerDay()) throw new ConflictException("Превышено число посещений по выбранному темпу");
        int start=constraints.start(date,request.startDate()),end=constraints.end(date,request.endDate());
        double walking=0;
        RoutePoint previous=null;
        for(var point:ordered) {
            validateTimes(point.getStartTime(),point.getEndTime());
            if(point.getLatitude()==null || point.getLongitude()==null)
                throw new ConflictException("Нет координат для проверки переезда: "+point.getName());
            if(DailyAgenda.minute(point.getStartTime())<start || DailyAgenda.minute(point.getEndTime())>end)
                throw new ConflictException("Посещение за пределами дневного окна: "+point.getName());
            if(previous==null) {
                var origin=constraints.origin(date,request.startDate(),request.latitude(),request.longitude());
                var leg=BoundaryLegs.estimate(origin,point.getLatitude(),point.getLongitude(),request.preferences());
                if(!BoundaryLegs.fits(leg,DailyAgenda.minute(point.getStartTime())-start,policy,request.preferences(),0))
                    throw new ConflictException("Нет времени на дорогу до первого посещения");
                walking+=leg.walkingKm();
            } else {
                if(point.getTransportMode()==null || point.getTransportMinutes()==null || point.getTransportMinutes()<1)
                    throw new ConflictException("Укажи переезд к точке: "+point.getName());
                if(point.getTransportMinutes()>policy.maxTransferMinutes()
                        || Duration.between(previous.getEndTime(),point.getStartTime()).toMinutes()
                           < (long)policy.bufferMinutes()+point.getTransportMinutes())
                    throw new ConflictException("Пересечение посещений или недостаточно времени на переезд: "+point.getName());
                if(point.getTransportMode()==TransportMode.WALK)
                    walking+=PLANNER.haversineKm(previous.getLatitude(),previous.getLongitude(),point.getLatitude(),point.getLongitude())*1.3;
            }
            previous=point;
        }
        if(previous!=null) {
            var exit=BoundaryLegs.estimate(constraints.destination(date,request.endDate()),previous.getLatitude(),previous.getLongitude(),request.preferences());
            if(!BoundaryLegs.fits(exit,end-DailyAgenda.minute(previous.getEndTime()),policy,request.preferences(),walking))
                throw new ConflictException("Не хватает времени на последний переезд или превышена пешая нагрузка");
        }
        var agenda=DailyAgenda.fromPoints(request,date,ordered);
        if(!agenda.feasible()) throw new ConflictException("Расписание нарушает ограничения питания или отдыха");
        return agenda;
    }
}
