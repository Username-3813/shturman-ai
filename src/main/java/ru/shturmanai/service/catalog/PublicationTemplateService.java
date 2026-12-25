package ru.shturmanai.service.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.Pace;
import ru.shturmanai.dto.request.CreateTripRequest;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.exception.*;
import ru.shturmanai.service.*;
import ru.shturmanai.service.auth.AccountRiskService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

@Service
public class PublicationTemplateService {
    public record CopyRequest(@NotBlank @Size(max=255) String title,
            @NotNull LocalDate startDate,@NotNull LocalDate endDate,
            @NotNull @DecimalMin("0.0") @Digits(integer=10,fraction=2) BigDecimal budget,
            @NotNull @Min(1) @Max(20) Integer adultsCount,@NotNull @Min(0) @Max(19) Integer childrenCount,
            Pace pace,@Size(max=20) List<@NotBlank @Size(max=50) String> interests,
            @Pattern(regexp="WALK|PUBLIC_TRANSPORT|TAXI|CARSHARING|COMBINED") String transportPreference,
            Boolean applyTravelerProfileDefaults,@Min(1) @Max(50) Integer maxDailyWalkingKm) {}
    public record CopyResult(Long tripId,Long routeVersion) {}
    public record Template(UUID publicationId,String city,List<PublicRoute.Day> days) {}
    public record AdaptRequest(@NotNull @Min(0) Long expectedRouteVersion,
            @NotNull @Size(min=1,max=6) List<@NotBlank @Pattern(regexp="[A-Za-z0-9_:@.-]{1,128}") String> requiredPlaceIds,
            LocalTime arrivalTime,LocalTime departureTime,Boolean allowRevisit,
            @Valid GenerateItineraryRequest.PreferencesRequest preferences,Boolean useTravelerProfile) {}
    private record CopyIdentity(UUID publicationId,CopyRequest request) {}
    private final PublicRouteService catalog;
    private final TripService trips;
    private final ItineraryService itinerary;
    private final IdempotencyService idempotency;
    private final AccountRiskService risks;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public PublicationTemplateService(PublicRouteService catalog,TripService trips,ItineraryService itinerary,
            IdempotencyService idempotency,AccountRiskService risks,AuditService audit,JdbcTemplate jdbc,JsonMapper json) {
        this.catalog=catalog;this.trips=trips;this.itinerary=itinerary;this.idempotency=idempotency;
        this.risks=risks;this.audit=audit;this.jdbc=jdbc;this.json=json;
    }

    public CopyResult copy(Long user,UUID publication,CopyRequest request,String key) {
        risks.requireEligible(user);
        return idempotency.execute(user,"POST:/public-routes/copy",key,new CopyIdentity(publication,request),CopyResult.class,201,()->{
            var source=catalog.copySource(publication);
            var card=source.detail().card();
            var profile=Boolean.TRUE.equals(request.applyTravelerProfileDefaults());
            var interests=request.interests()!=null?request.interests():profile?null:card.categories().stream().map(c->c.label()).toList();
            var pace=request.pace()!=null?request.pace():profile?null:card.pace();
            var created=trips.createFromPublication(user,new CreateTripRequest(request.title(),card.city(),
                    request.startDate(),request.endDate(),request.budget(),request.adultsCount()+request.childrenCount(),
                    request.adultsCount(),request.childrenCount(),"RUB",pace,request.transportPreference(),null,interests,
                    request.applyTravelerProfileDefaults(),request.maxDailyWalkingKm()),source.location());
            jdbc.update("INSERT INTO trip_publication_templates(trip_id,publication_id,city,itinerary) VALUES(?,?,?,?)",
                    created.getId(),publication,card.city(),json.writeValueAsString(source.detail().days()));
            audit.record(user,AuditEvent.ActorType.USER,"PUBLIC_ROUTE_COPIED","PUBLICATION",publication,Map.of("tripId",created.getId()));
            return new CopyResult(created.getId(),created.getVersion());
        }).value();
    }

    @Transactional(readOnly=true)
    public Template template(Long user,Long tripId) {
        trips.requireOwner(user,tripId);
        return load(tripId);
    }

    private Template load(Long tripId) {
        var result=jdbc.query("SELECT publication_id,city,itinerary FROM trip_publication_templates WHERE trip_id=?",
                rs->rs.next()?new Template(rs.getObject(1,UUID.class),rs.getString(2),
                        json.readValue(rs.getString(3),new TypeReference<List<PublicRoute.Day>>(){})):null,tripId);
        if(result==null) throw new NotFoundException("У поездки нет шаблона публикации");
        return result;
    }

    /** Пользователь сам выбирает от одного до шести обязательных мест. Остальные места ищутся заново. */
    public GenerateJobResponse adapt(Long user,Long tripId,AdaptRequest request,String key) {
        trips.requireOwner(user,tripId);
        var template=load(tripId);
        var ids=request.requiredPlaceIds();
        if(ids==null || ids.isEmpty() || ids.size()>6 || new HashSet<>(ids).size()!=ids.size())
            throw new BadRequestException("Выбери от одного до шести уникальных мест из шаблона");
        var allowed=new HashSet<String>();
        for(var day:template.days()) for(var place:day.places()) allowed.add(place.dgisId());
        if(!allowed.containsAll(ids)) throw new BadRequestException("Обязательные места должны входить в шаблон");
        // true требует явного подтверждения версии даже в черновике, сохраняет защиту ручных/посещённых мест.
        var generation=new GenerateItineraryRequest(true,request.expectedRouteVersion(),request.preferences(),
                new GenerateItineraryRequest.PlanningRequest(request.arrivalTime(),request.departureTime(),ids,request.allowRevisit()),
                request.useTravelerProfile());
        return itinerary.startPublicationAdaptation(user,tripId,generation,key,template.city());
    }
}
