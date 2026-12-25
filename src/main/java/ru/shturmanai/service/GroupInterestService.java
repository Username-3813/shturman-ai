package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.GroupTravelInterests;
import ru.shturmanai.ai.GroupTravelInterests.Selection;
import ru.shturmanai.dto.request.UpdateGroupInterestsRequest;
import ru.shturmanai.dto.response.GroupInterestsResponse;
import ru.shturmanai.dto.response.GroupInterestsResponse.OwnSelection;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.TripRepository;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Service
public class GroupInterestService {
    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    private final JsonMapper json;

    public GroupInterestService(JdbcTemplate jdbc,TripRepository trips,JsonMapper json) {
        this.jdbc=jdbc;this.trips=trips;this.json=json;
    }
    private record Row(long owner,Long memberId,Long userId,OwnSelection vote) {}
    private record Snapshot(long owner,List<Row> members,GroupTravelInterests aggregate) {
        Row own(Long user) {
            return members.stream().filter(r->Objects.equals(r.userId(),user)).findFirst().orElse(null);
        }
    }

    @Transactional(readOnly=true)
    public GroupInterestsResponse get(Long user,Long trip) {
        return view(user,trip,snapshot(user,trip));
    }

    @Transactional
    public GroupInterestsResponse save(Long user,Long tripId,UpdateGroupInterestsRequest request) {
        if(request==null || request.selection()==null) throw new BadRequestException("Укажи предпочтения");
        var selection=request.selection().validated();
        var trip=lock(tripId);
        var snap=snapshot(user,tripId);
        var member=requireParticipant(user,snap);
        if(!trip.getStatus().isRouteEditable()) throw new BusinessRuleException("Поездка больше не редактируется");
        checkRevision(member.vote(),request.expectedRevision());
        if(member.vote()!=null && member.vote().selection().equals(selection)) return view(user,tripId,snap);
        jdbc.update("""
                INSERT INTO trip_group_interests(member_id,revision,selection,updated_at)
                VALUES (?,?,?,clock_timestamp())
                ON CONFLICT(member_id) DO UPDATE SET revision=excluded.revision,selection=excluded.selection,updated_at=excluded.updated_at
                """,member.memberId(),UUID.randomUUID(),json.writeValueAsString(selection));
        trip.touchRoute();
        trips.flush();
        return view(user,tripId,snapshot(user,tripId));
    }

    @Transactional
    public void delete(Long user,Long tripId,UUID expectedRevision) {
        var trip=lock(tripId);
        var member=requireParticipant(user,snapshot(user,tripId));
        if(member.vote()==null) return;
        checkRevision(member.vote(),expectedRevision);
        jdbc.update("DELETE FROM trip_group_interests WHERE member_id=?",member.memberId());
        trip.touchRoute();
        trips.flush();
    }

    /** Только текущие членства. Содержимое используется в памяти, не пишется в очередь. */
    @Transactional(readOnly=true)
    public GroupTravelInterests forPlanning(Long owner,Long trip) {
        var snap=snapshot(owner,trip);
        if(snap.owner()!=owner) throw new ForbiddenException("Маршрут планирует владелец");
        return snap.aggregate();
    }

    private Trip lock(Long tripId) {
        return trips.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
    }

    // Доступ и данные проверяются одним SQL-снимком, в том числе при выходе участника.
    private Snapshot snapshot(Long viewer,Long trip) {
        List<Row> rows=jdbc.query("""
                SELECT t.owner_id,m.id,m.user_id,p.revision,p.selection,p.updated_at
                FROM trips t
                LEFT JOIN trip_members m ON m.trip_id=t.id AND m.role='PARTICIPANT' AND m.user_id<>t.owner_id
                LEFT JOIN trip_group_interests p ON p.member_id=m.id
                WHERE t.id=? AND (t.owner_id=? OR EXISTS
                    (SELECT 1 FROM trip_members v WHERE v.trip_id=t.id AND v.user_id=? AND v.role='PARTICIPANT'))
                ORDER BY m.id
                """,(rs,n)->{
                    UUID revision=rs.getObject(4,UUID.class);
                    OwnSelection vote=revision==null?null:new OwnSelection(revision,
                            json.readValue(rs.getString(5),Selection.class).validated(),
                            rs.getObject(6,OffsetDateTime.class).toInstant());
                    return new Row(rs.getLong(1),rs.getObject(2,Long.class),rs.getObject(3,Long.class),vote);
                },trip,viewer,viewer);
        if(rows.isEmpty()) throw new NotFoundException("Поездка не найдена");
        var members=rows.stream().filter(r->r.memberId()!=null).toList();
        return new Snapshot(rows.getFirst().owner(),members,GroupTravelInterests.aggregate(members.stream()
                .filter(r->r.vote()!=null).map(r->r.vote().selection()).toList()));
    }
    private static Row requireParticipant(Long user,Snapshot snap) {
        var own=snap.own(user);
        if(own==null) throw new ForbiddenException("Участник редактирует своё предложение. Владелец указывает интересы в поездке");
        return own;
    }
    private static GroupInterestsResponse view(Long user,Long trip,Snapshot snap) {
        var own=snap.own(user);
        return new GroupInterestsResponse(trip,own!=null,snap.aggregate().hints(),own==null?null:own.vote());
    }
    private static void checkRevision(OwnSelection current,UUID expected) {
        if(!Objects.equals(current==null?null:current.revision(),expected))
            throw new ConflictException("Твои предпочтения изменились. Обнови данные");
    }
}
