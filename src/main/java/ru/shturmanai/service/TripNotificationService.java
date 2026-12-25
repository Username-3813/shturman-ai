package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.TripRouteNotification;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.TripRepository;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class TripNotificationService {
    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    public TripNotificationService(JdbcTemplate jdbc,TripRepository trips) { this.jdbc=jdbc;this.trips=trips; }

    @Transactional(readOnly=true)
    public List<TripRouteNotification> inbox(Long user,boolean unreadOnly,int limit) {
        if(limit<1 || limit>100) throw new BadRequestException("limit: от 1 до 100");
        return jdbc.query("""
                SELECT n.event_id,t.id,t.title,n.changed_at,n.read_at
                FROM trip_route_notifications n JOIN trip_members m ON m.id=n.member_id JOIN trips t ON t.id=m.trip_id
                WHERE m.user_id=? AND m.role='PARTICIPANT' AND m.user_id<>t.owner_id
                  AND (NOT ? OR n.read_at IS NULL)
                ORDER BY n.changed_at DESC,n.event_id LIMIT ?
                """,(rs,i)->{
                    var read=rs.getObject(5,OffsetDateTime.class);
                    return new TripRouteNotification(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),"ROUTE_CHANGED",
                            rs.getObject(4,OffsetDateTime.class).toInstant(),read==null?null:read.toInstant());
                },user,unreadOnly,limit);
    }

    @Transactional
    public void read(Long user,Long trip,UUID eventId) {
        trips.findByIdForUpdate(trip).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        Long member=jdbc.query("""
                SELECT m.id FROM trip_members m JOIN trips t ON t.id=m.trip_id
                WHERE m.trip_id=? AND m.user_id=? AND m.role='PARTICIPANT' AND m.user_id<>t.owner_id
                """,rs->rs.next()?rs.getLong(1):null,trip,user);
        if(member==null) throw new NotFoundException("Уведомление не найдено");
        if(jdbc.update("""
                UPDATE trip_route_notifications SET read_at=COALESCE(read_at,clock_timestamp())
                WHERE member_id=? AND event_id=?
                """,member,eventId)!=1) throw new ConflictException("Уведомление заменено. Обнови список");
    }
}
