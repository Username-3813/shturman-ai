package ru.shturmanai.service.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.Pace;
import ru.shturmanai.ai.TravelerPreferences.Category;
import ru.shturmanai.dto.request.PublishRouteRequest;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;
import ru.shturmanai.service.*;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.service.quota.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import static ru.shturmanai.service.catalog.PublicRoute.*;

@Service
public class PublicRouteService {
    private static final String ENABLED="app.catalog.publication-enabled";
    private static final String SELECT="""
            SELECT p.*,r.rating,r.rating_count,f.favorite_count,
                EXISTS(SELECT 1 FROM route_publication_favorites mine WHERE mine.publication_id=p.id AND mine.user_id=?) AS favorite,
                (SELECT mine.score FROM route_publication_ratings mine WHERE mine.publication_id=p.id AND mine.user_id=?) AS my_rating
            FROM route_publications p
            CROSS JOIN LATERAL (SELECT round(avg(score),2) AS rating,count(*) AS rating_count
                FROM route_publication_ratings WHERE publication_id=p.id) r
            CROSS JOIN LATERAL (SELECT count(*) AS favorite_count
                FROM route_publication_favorites WHERE publication_id=p.id) f
            WHERE
            """;
    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final TripAccessService access;
    private final QuotaService quota;
    private final AccountRiskService risks;
    private final SettingsService settings;
    private final AuditService audit;
    private final JsonMapper json;

    public PublicRouteService(JdbcTemplate jdbc,TripRepository trips,DayPlanRepository days,RoutePointRepository points,
            TripAccessService access,QuotaService quota,AccountRiskService risks,SettingsService settings,AuditService audit,JsonMapper json) {
        this.jdbc=jdbc;this.trips=trips;this.days=days;this.points=points;this.access=access;
        this.quota=quota;this.risks=risks;this.settings=settings;this.audit=audit;this.json=json;
    }
    record Locked(UUID id,long owner,Status status,Reason reason) {}
    private record Stored(Card card,Status status,long version,Instant submitted,Instant decided,Reason reason,String itinerary) {}

    @Transactional
    public Submission submit(Long user,Long tripId,PublishRouteRequest request) {
        requireEnabled();risks.requireEligible(user);
        Trip trip=lockOwner(user,tripId);
        if(request==null || !Objects.equals(trip.getVersion(),request.expectedRouteVersion()))
            throw new ConflictException("Маршрут изменился. Обнови данные перед публикацией");
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM route_publications WHERE source_trip_id=?)",Boolean.class,tripId)))
            throw new ConflictException("У поездки уже есть заявка. Отзови её перед новой публикацией");
        var snapshot=PublicRouteSnapshot.capture(trip,days.findByTripIdOrderByDayNumber(tripId),
                points.findByDayPlanTripIdOrderByOrder(tripId),request);
        String itinerary=json.writeValueAsString(snapshot.days());
        if(itinerary.length()>160000) throw new BadRequestException("Снимок маршрута превышает допустимый размер");
        quota.consume(user,QuotaType.PUBLICATION_SUBMISSION);
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO route_publications(id,source_trip_id,source_route_version,status,title,description,city,city_key,search_text,
                  duration_days,attraction_count,estimated_per_person,budget_completeness,pace,season,group_kind,
                  family_suitable,categories,itinerary,city_latitude,city_longitude,city_timezone,submitted_at)
                VALUES (?,?,?,'PENDING',?,?,?,?,?,?,?,?,?,?,?,?,?,string_to_array(?,','),?,?,?,?,clock_timestamp())
                """,id,tripId,trip.getVersion(),snapshot.title(),snapshot.description(),snapshot.city(),normalize(snapshot.city()),
                normalize(snapshot.title()+"\n"+snapshot.description()+"\n"+snapshot.city()),snapshot.duration(),
                snapshot.attractions(),snapshot.budget(),snapshot.completeness(),trip.getPace().name(),snapshot.season().name(),
                snapshot.groupKind().name(),snapshot.familySuitable(),String.join(",",snapshot.categories().stream().map(Enum::name).toList()),itinerary,trip.getCityLatitude(),trip.getCityLongitude(),trip.getCityTimezone());
        audit.record(user,AuditEvent.ActorType.USER,"ROUTE_PUBLICATION_SUBMITTED","PUBLICATION",id,Map.of());
        return submission(find(user,"p.id=?",id));
    }

    @Transactional(readOnly=true)
    public Submission own(Long user,Long tripId) {
        access.editable(user,tripId);
        return submission(find(user,"p.source_trip_id=?",tripId));
    }

    /** Отзыв остаётся доступен при отключённом каталоге. Удаляются оценки и избранное. */
    @Transactional
    public void withdraw(Long user,Long tripId,UUID id) {
        lockOwner(user,tripId);
        int affected=jdbc.update("DELETE FROM route_publications WHERE source_trip_id=? AND id=?",tripId,id);
        if(affected!=0) audit.record(user,AuditEvent.ActorType.USER,"ROUTE_PUBLICATION_WITHDRAWN","PUBLICATION",id,Map.of());
        else if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM route_publications WHERE source_trip_id=?)",Boolean.class,tripId)))
            throw new ConflictException("Заявка была заменена");
    }

    @Transactional(readOnly=true)
    public Page<Card> list(Long viewer,Query query,boolean favoritesOnly) {
        requireEnabled();
        validate(query);
        if(favoritesOnly && viewer==null) throw new ForbiddenException("Требуется вход");
        StringBuilder where=new StringBuilder("p.status='PUBLISHED'");
        List<Object> args=new ArrayList<>(Arrays.asList(viewer,viewer));
        if(favoritesOnly) {where.append(" AND EXISTS(SELECT 1 FROM route_publication_favorites x WHERE x.publication_id=p.id AND x.user_id=?)");args.add(viewer);}
        if(query.q()!=null&&!query.q().isBlank()) {
            where.append(" AND strpos(p.search_text,?)>0");args.add(normalize(query.q().strip()));
        }
        if(query.city()!=null&&!query.city().isBlank()) {where.append(" AND p.city_key=?");args.add(normalize(query.city().strip()));}
        filter(where,args,"p.duration_days>=?",query.minDays());
        filter(where,args,"p.duration_days<=?",query.maxDays());
        filter(where,args,"p.estimated_per_person<=?",query.maxBudget()); // NULL не проходит фильтр цены
        filter(where,args,"?=ANY(p.categories)",name(query.category()));
        filter(where,args,"p.pace=?",name(query.pace()));
        filter(where,args,"p.season=?",name(query.season()));
        filter(where,args,"p.group_kind=?",name(query.groupKind()));
        filter(where,args,"p.family_suitable=?",query.familySuitable());
        filter(where,args,"r.rating>=?",query.minRating());
        String order=switch(query.sort()==null?Sort.NEWEST:query.sort()) {
            case NEWEST -> "";
            case POPULAR -> "f.favorite_count DESC,r.rating_count DESC,";
            case RATING -> "r.rating DESC NULLS LAST,r.rating_count DESC,";
            case BUDGET_ASC -> "p.estimated_per_person ASC NULLS LAST,";
        };
        var rows=pageRows(where.toString(),args,order+"p.published_at DESC,p.id",query.page(),query.size());
        return page(rows.stream().map(Stored::card).toList(),query.page(),query.size());
    }

    @Transactional(readOnly=true)
    public Detail detail(Long viewer,UUID id) {
        requireEnabled();
        return detail(find(viewer,"p.id=? AND p.status='PUBLISHED'",id));
    }

    @Transactional
    public void favorite(Long user,UUID id) {
        requireEnabled();requirePublished(lock(id));
        jdbc.update("""
                INSERT INTO route_publication_favorites(user_id,publication_id,created_at)
                VALUES(?,?,clock_timestamp()) ON CONFLICT DO NOTHING
                """,user,id);
    }
    @Transactional
    public void unfavorite(Long user,UUID id) {
        jdbc.update("DELETE FROM route_publication_favorites WHERE user_id=? AND publication_id=?",user,id);
    }

    @Transactional
    public Card rate(Long user,UUID id,int score) {
        requireEnabled();risks.requireEligible(user);
        if(score<1 || score>5) throw new BadRequestException("Оценка от 1 до 5");
        var row=lock(id);requirePublished(row);
        if(row.owner()==user) throw new ForbiddenException("Нельзя оценивать свою публикацию");
        jdbc.update("""
                INSERT INTO route_publication_ratings(user_id,publication_id,score,updated_at)
                VALUES(?,?,?,clock_timestamp()) ON CONFLICT(user_id,publication_id)
                DO UPDATE SET score=excluded.score,updated_at=excluded.updated_at
                WHERE route_publication_ratings.score<>excluded.score
                """,user,id,score);
        return find(user,"p.id=?",id).card();
    }

    @Transactional(readOnly=true)
    public Page<Submission> reviewList(Status status,int page,int size) {
        validatePage(page,size);
        var rows=pageRows("p.status=?",new ArrayList<>(Arrays.asList(null,null,(status==null?Status.PENDING:status).name())),
                "p.submitted_at DESC,p.id",page,size);
        return page(rows.stream().limit(size+1L).map(this::submission).toList(),page,size);
    }
    @Transactional(readOnly=true)
    public Submission review(UUID id) { return submission(find(null,"p.id=?",id)); }

    @Transactional
    public Submission decide(Long operator,UUID id,Action action,Reason reason) {
        requireOperator(operator);
        if(action==null || (action==Action.APPROVE && reason!=null) || (action==Action.REJECT && reason==null))
            throw new BadRequestException("Укажи решение и причину только при отклонении");
        var row=lock(id);
        if(action==Action.APPROVE) {
            requireEnabled();
            if(row.status()==Status.PUBLISHED) return submission(find(null,"p.id=?",id));
            if(row.status()!=Status.PENDING) throw new ConflictException("Заявка уже отклонена");
            risks.requireEligible(row.owner());
            quota.consume(row.owner(),QuotaType.PUBLICATION);
            jdbc.update("UPDATE route_publications SET status='PUBLISHED',published_at=clock_timestamp(),decided_at=clock_timestamp() WHERE id=?",id);
        } else {
            if(row.status()==Status.REJECTED) {
                if(row.reason()!=reason) throw new ConflictException("Заявка уже отклонена");
                return submission(find(null,"p.id=?",id));
            }
            jdbc.update("UPDATE route_publications SET status='REJECTED',moderation_reason=?,decided_at=clock_timestamp() WHERE id=?",reason.name(),id);
        }
        audit.record(operator,AuditEvent.ActorType.OPS,action==Action.APPROVE?"ROUTE_PUBLICATION_APPROVED":"ROUTE_PUBLICATION_REJECTED",
                "PUBLICATION",id,Map.of("decision",action.name(),"reason",reason==null?"":reason.name()));
        return submission(find(null,"p.id=?",id));
    }

    void requireOperator(Long operator) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND role IN ('OPS','ADMIN'))",Boolean.class,operator)))
            throw new ForbiddenException("Доступ к модерации только для OPS");
    }

    record CopySource(Detail detail, ru.shturmanai.integration.geocoding.GeocodeResult location) {}

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    CopySource copySource(UUID id) {
        requireEnabled();requirePublished(lock(id));
        var location=jdbc.queryForObject("SELECT city,city_latitude,city_longitude,city_timezone FROM route_publications WHERE id=?",
                (rs,n)->new ru.shturmanai.integration.geocoding.GeocodeResult(rs.getString(1),rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getString(4)),id);
        if(location==null || location.latitude()==null || location.longitude()==null || location.timezone()==null)
            throw new ConflictException("У старой публикации нет снимка геоданных. Нужна повторная публикация");
        return new CopySource(detail(find(null,"p.id=?",id)),location);
    }

    private Trip lockOwner(Long user,Long trip) {
        trips.findByIdForUpdate(trip).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        return access.editable(user,trip);
    }
    void requireEnabled() {
        if(!settings.getBool(ENABLED,false)) throw new ExternalServiceException("Публичный каталог пока отключён");
    }
    static void requirePublished(Locked row) {
        if(row.status()!=Status.PUBLISHED) throw new NotFoundException("Публикация не найдена");
    }
    Locked lock(UUID id) {
        var row=jdbc.query("""
                SELECT p.id,t.owner_id,p.status,p.moderation_reason
                FROM route_publications p JOIN trips t ON t.id=p.source_trip_id WHERE p.id=? FOR UPDATE OF p
                """,rs->rs.next()?new Locked(id,rs.getLong(2),Status.valueOf(rs.getString(3)),reason(rs.getString(4))):null,id);
        if(row==null) throw new NotFoundException("Публикация не найдена");
        return row;
    }
    private Stored find(Long user,String where,Object value) {
        var rows=jdbc.query(SELECT+where,(rs,n)->read(rs),user,user,value);
        if(rows.isEmpty()) throw new NotFoundException("Публикация не найдена");
        return rows.getFirst();
    }
    private List<Stored> pageRows(String where,List<Object> args,String order,int page,int size) {
        args.add(size+1);args.add((long)page*size);
        return jdbc.query(SELECT+where+" ORDER BY "+order+" LIMIT ? OFFSET ?",(rs,n)->read(rs),args.toArray());
    }
    private static Stored read(ResultSet rs) throws SQLException {
        var categories=Arrays.stream((String[])rs.getArray("categories").getArray()).map(Category::valueOf).toList();
        var card=new Card(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("description"),rs.getString("city"),
                rs.getInt("duration_days"),rs.getInt("attraction_count"),rs.getBigDecimal("estimated_per_person"),
                rs.getObject("budget_completeness",Integer.class),"RUB",Pace.valueOf(rs.getString("pace")),
                Season.valueOf(rs.getString("season")),GroupKind.valueOf(rs.getString("group_kind")),
                rs.getObject("family_suitable",Boolean.class),categories,null,instant(rs,"published_at"),rs.getBigDecimal("rating"),
                rs.getLong("rating_count"),rs.getLong("favorite_count"),rs.getBoolean("favorite"),rs.getObject("my_rating",Integer.class));
        return new Stored(card,Status.valueOf(rs.getString("status")),rs.getLong("source_route_version"),
                instant(rs,"submitted_at"),instant(rs,"decided_at"),reason(rs.getString("moderation_reason")),rs.getString("itinerary"));
    }
    private static Reason reason(String value) {return value==null?null:Reason.valueOf(value);}
    private static Instant instant(ResultSet rs,String key) throws SQLException {
        var v=rs.getObject(key,OffsetDateTime.class);return v==null?null:v.toInstant();
    }
    private Detail detail(Stored row) {
        return new Detail(row.card(),json.readValue(row.itinerary(),new TypeReference<List<Day>>(){}));
    }
    private Submission submission(Stored row) {
        return new Submission(row.status(),row.version(),row.submitted(),row.decided(),row.reason(),detail(row));
    }
    private static void filter(StringBuilder where,List<Object> args,String condition,Object value) {
        if(value!=null) {where.append(" AND ").append(condition);args.add(value);}
    }
    private static String normalize(String value) {return value.toLowerCase(Locale.ROOT);}
    private static String name(Enum<?> value) {return value==null?null:value.name();}
    private static <T> Page<T> page(List<T> rows,int page,int size) {
        return new Page<>(List.copyOf(rows.subList(0,Math.min(rows.size(),size))),page,size,rows.size()>size);
    }
    private static void validatePage(int page,int size) {
        if(page<0 || page>1000 || size<1 || size>50) throw new BadRequestException("page: 0–1000, size: 1–50");
    }
    private static void validate(Query q) {
        validatePage(q.page(),q.size());
        if((q.q()!=null&&q.q().length()>120)||(q.city()!=null&&q.city().length()>255)
                || (q.minDays()!=null&&(q.minDays()<1||q.minDays()>14))
                || (q.maxDays()!=null&&(q.maxDays()<1||q.maxDays()>14))
                || (q.minDays()!=null&&q.maxDays()!=null&&q.minDays()>q.maxDays())
                || (q.maxBudget()!=null&&(q.maxBudget().signum()<0||q.maxBudget().compareTo(new BigDecimal("999999999999.99"))>0||q.maxBudget().scale()>2))
                || (q.minRating()!=null&&(q.minRating().compareTo(BigDecimal.ONE)<0||q.minRating().compareTo(BigDecimal.valueOf(5))>0||q.minRating().scale()>2)))
            throw new BadRequestException("Некорректные фильтры каталога");
    }
}
