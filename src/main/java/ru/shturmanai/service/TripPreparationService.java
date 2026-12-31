package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.*;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.*;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.service.provider.ProviderCallContext;
import ru.shturmanai.service.quota.QuotaService;
import ru.shturmanai.service.quota.QuotaType;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;

@Service
public class TripPreparationService {
    private final TripPreparationStore store;
    private final IdempotencyService idem;
    private final TripService trips;
    private final QuotaService quotas;
    private final AccountRiskService risks;
    private final SwitchService switches;
    private final AiClient ai;
    private final JsonMapper json;
    public TripPreparationService(TripPreparationStore store,IdempotencyService idem,TripService trips,
                                  QuotaService quotas,AccountRiskService risks,SwitchService switches,AiClient ai,JsonMapper json) {
        this.store=store;this.idem=idem;this.trips=trips;this.quotas=quotas;this.risks=risks;this.switches=switches;this.ai=ai;this.json=json;
    }
    public record TurnRequest(Long expectedVersion,TripPreparation.Fields fields,String message,
                              Boolean acknowledgeUnparsed,Boolean clearSearchHints,Boolean allowAi) {}
    public record ConfirmRequest(Long expectedVersion,Boolean confirmed) {}
    public record View(UUID id,long version,String state,TripPreparation.Fields fields,
                       List<TripPreparation.SearchHint> searchHints,List<String> questions,
                       boolean readyToConfirm,String mode,Long createdTripId,Instant expiresAt) {}
    public record CreatedTrip(Long tripId) {}

    @Transactional
    public View start(Long owner) {
        risks.requireEligible(owner);
        return view(store.start(owner),"MANUAL");
    }
    @Transactional(readOnly=true)
    public View get(Long owner,UUID id) {return view(store.require(owner,id,false),"CURRENT");}

    public View turn(Long owner,UUID id,TurnRequest r,String key) {
        if(r==null || r.expectedVersion()==null || r.expectedVersion()<0) throw new BadRequestException("Укажи версию черновика");
        String message=TripPreparation.validateMessage(r.message());
        if(message!=null && !Boolean.TRUE.equals(r.allowAi())) throw new BadRequestException("Подтверди передачу текста ИИ");
        if(message==null && r.fields()==null && !Boolean.TRUE.equals(r.clearSearchHints()))
            throw new BadRequestException("Укажи изменения черновика");
        if(Boolean.TRUE.equals(r.acknowledgeUnparsed()) && (message!=null || r.fields()==null || !r.fields().questions().isEmpty()))
            throw new BadRequestException("Для подтверждения уточнений заполни форму без сообщения ИИ");
        risks.requireEligible(owner);
        // Для ручной формы нет расходного вызова и нет отдельной фиксации намерения.
        if(message==null) return idem.execute(owner,"trip-preparation-turn/"+id,key,r,View.class,200,
                ()->change(owner,id,r,null,()->{})).value();
        return idem.executeExternal(owner,"trip-preparation-turn/"+id,key,r,View.class,
                started->change(owner,id,r,message,started)).value();
    }

    private View change(Long owner,UUID id,TurnRequest r,String message,Runnable started) {
        var d=store.require(owner,id,true);
        checkOpen(d,r.expectedVersion());
        var previous=d.data();
        var fields=r.fields()==null?previous.fields():r.fields();
        var hints=Boolean.TRUE.equals(r.clearSearchHints()) || changedScope(previous.fields(),fields)
                ?List.<TripPreparation.SearchHint>of():previous.hints();
        boolean unresolved=previous.unresolved() && !Boolean.TRUE.equals(r.acknowledgeUnparsed());
        String mode="MANUAL";
        if(message!=null) {
            unresolved=true;
            if(!switches.isEnabled(ServiceSwitch.Service.AI)) mode="MANUAL_AI_DISABLED";
            else {
                quotas.consume(owner,QuotaType.AI_CHAT);
                started.run();
                try {
                    var current=fields;
                    var result=new ProviderCallContext(owner,null).call(()->ai.prepareTrip(current,message));
                    if(result==null || result.fields()==null || result.queries()==null) throw new AiResponseException("Некорректный ответ модели");
                    var updated=fields.merge(result.fields());
                    var merged=new ArrayList<>(result.queries());
                    if(!changedScope(fields,updated)) merged.addAll(hints);
                    hints=TripPreparation.canonicalHints(merged);
                    fields=updated;
                    unresolved=previous.unresolved() || result.needsClarification();
                    mode="AI";
                } catch(ProviderBudgetException denied) {throw denied;}
                catch(AiResponseException | BadRequestException invalid) {mode="MANUAL_AI_INVALID";}
                catch(ExternalServiceException unavailable) {mode="MANUAL_AI_UNAVAILABLE";}
            }
        }
        return view(store.save(d,"OPEN",new TripPreparation.Data(fields,hints,unresolved),null),mode);
    }
    private boolean changedScope(TripPreparation.Fields a,TripPreparation.Fields b) {
        return !Objects.equals(a.city(),b.city()) || !Objects.equals(a.interests(),b.interests());
    }

    public CreatedTrip confirm(Long owner,UUID id,ConfirmRequest r,String key) {
        if(r==null || r.expectedVersion()==null || r.expectedVersion()<0 || !Boolean.TRUE.equals(r.confirmed()))
            throw new BadRequestException("Требуется подтверждение параметров поездки и версия");
        risks.requireEligible(owner);
        return idem.executeExternal(owner,"trip-preparation-confirm/"+id,key,r,CreatedTrip.class,started->{
            var d=store.require(owner,id,true);
            if(d.state().equals("CREATED") && d.revision()-1==r.expectedVersion() && d.tripId()!=null)
                return new CreatedTrip(d.tripId());
            checkOpen(d,r.expectedVersion());
            if(!d.data().questions().isEmpty()) throw new BadRequestException("Сначала уточни параметры поездки");
            var request=d.data().fields().createRequest();
            started.run();
            var trip=new ProviderCallContext(owner,null).call(()->trips.create(owner,request));
            trip.setSearchHints(d.data().hints().isEmpty()?null:json.writeValueAsString(d.data().hints()));
            store.save(d,"CREATED",TripPreparation.Data.empty(),trip.getId());
            return new CreatedTrip(trip.getId());
        }).value();
    }

    @Transactional
    public View cancel(Long owner,UUID id,long version) {
        var d=store.require(owner,id,true);
        checkOpen(d,version);
        return view(store.save(d,"CANCELLED",TripPreparation.Data.empty(),null),"CANCELLED");
    }
    private void checkOpen(TripPreparationStore.Draft d,long version) {
        if(!d.state().equals("OPEN") || d.revision()!=version) throw new ConflictException("Черновик изменён или закрыт. Обнови данные");
    }
    private View view(TripPreparationStore.Draft d,String mode) {
        var questions=d.state().equals("OPEN")?d.data().questions():List.<String>of();
        return new View(d.id(),d.revision(),d.state(),d.data().fields(),d.data().hints(),questions,
                d.state().equals("OPEN") && questions.isEmpty(),mode,d.tripId(),d.expiresAt());
    }
}
