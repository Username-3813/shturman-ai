package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.request.UpdatePriceRequest;
import ru.shturmanai.dto.response.*;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

@Service
public class BudgetService {
    private static final BigDecimal MAX=new BigDecimal("9999999999.99");
    private final TripAccessService access;
    private final TripRepository trips;
    private final BudgetRecalculator calculator;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final ExpenseRepository expenses;
    private final BudgetLimitsStore limits;
    private final AuditService audit;

    public BudgetService(TripAccessService access,TripRepository trips,BudgetRecalculator calculator,
                         DayPlanRepository days,RoutePointRepository points,ExpenseRepository expenses,
                         BudgetLimitsStore limits,AuditService audit) {
        this.access=access;this.trips=trips;this.calculator=calculator;this.days=days;this.points=points;
        this.expenses=expenses;this.limits=limits;this.audit=audit;
    }

    @Transactional
    public BudgetResponse get(Long user,Long tripId) {
        lock(tripId);access.readable(user,tripId);
        return response(calculator.recalculateDetailed(tripId,false));
    }
    @Transactional
    public BudgetResponse recalculate(Long user,Long tripId) {
        owner(user,tripId);return response(calculator.recalculateDetailed(tripId,true));
    }
    @Transactional
    public BudgetResponse confirm(Long user,Long tripId,String expectedRevision) {
        Trip trip=owner(user,tripId);
        var calc=calculator.recalculateDetailed(tripId,false);
        if (!calc.revision().equals(expectedRevision)) throw new ConflictException("Бюджет изменился. Обнови расчёт");
        if (calc.state()!=BudgetState.ORANGE)
            throw new BadRequestException("Подтверждается только превышение бюджета до 10%");
        if (calc.requiresOwnerConfirmation()) {
            trip.setBudgetConfirmedAt(LocalDateTime.now(ZoneOffset.UTC));
            trip.setBudgetConfirmedSignature(calc.revision());
            audit.record(user,AuditEvent.ActorType.USER,"BUDGET_EXCEED_CONFIRMED","TRIP",tripId,
                    Map.of("revision",calc.revision()));
        }
        // В ответе и снимке подтверждение отражается сразу.
        return response(calculator.recalculateDetailed(tripId,false));
    }

    @Transactional
    public BudgetResponse setLimit(Long user,Long tripId,BudgetCategory category,Long expectedVersion,BigDecimal amount) {
        Trip trip=owner(user,tripId);editable(trip);requireRub(trip);
        CatalogPointService.checkVersion(trip,expectedVersion);
        if (amount!=null) amount=validateAmount(amount,false);
        limits.set(tripId,category,amount);
        trip.touchRoute();
        return response(calculator.recalculateDetailed(tripId,false));
    }

    @Transactional
    public BudgetResponse setPrice(Long user,Long tripId,Long pointId,BudgetArticleKind kind,UpdatePriceRequest request) {
        Trip trip=owner(user,tripId);editable(trip);requireRub(trip);
        CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        RoutePoint point=point(tripId,pointId);
        if (kind==BudgetArticleKind.TRANSPORT && point.getTransportMode()==null)
            throw new BadRequestException("У точки нет переезда");
        if (request.quality()==null) throw new BadRequestException("Укажи достоверность цены");
        PriceTerms terms;
        BigDecimal amount=request.amount();
        if (request.quality()==PriceTerms.Quality.UNKNOWN) {
            if(amount!=null || request.childRate()!=null || request.reference()!=null || request.checkedOn()!=null || (request.ageRates()!=null && !request.ageRates().isEmpty()))
                throw new BadRequestException("Неизвестная цена не содержит сумму или источник");
            terms=PriceTerms.unknown();
        } else {
            amount=validateAmount(amount,false);
            if(request.unit()==null) throw new BadRequestException("Укажи ставку на человека или группу");
            BigDecimal child=request.childRate()==null?null:validateAmount(request.childRate(),false);
            if(child!=null && request.unit()!=PriceTerms.Unit.PER_PERSON)
                throw new BadRequestException("Детская ставка допустима только при расчёте на человека");
            String reference=clean(request.reference(),500);
            LocalDate checked=request.checkedOn();
            if (checked!=null && checked.isAfter(LocalDate.now(ZoneId.of(trip.getCityTimezone()))))
                throw new BadRequestException("Дата проверки не может быть в будущем");
            if (request.quality()==PriceTerms.Quality.CONFIRMED && (reference==null || checked==null))
                throw new BadRequestException("Для подтверждённой цены укажи источник и дату проверки");
            try {terms=new PriceTerms(request.quality(),request.unit(),child,reference,checked,request.ageRates());}
            catch(IllegalArgumentException e) {throw new BadRequestException(e.getMessage());}
        }
        if (!"RUB".equals(point.getCurrency()) && (kind==BudgetArticleKind.VISIT
                ?point.getTransportCost()!=null:point.getCostEstimate()!=null))
            throw new BadRequestException("Нельзя менять валюту другой статьи без её пересмотра");
        point.setCurrency("RUB");
        if(kind==BudgetArticleKind.VISIT) {
            point.setCostEstimate(amount);point.setVisitPrice(terms);
            point.setCostSource(amount==null?CostSource.ESTIMATE:CostSource.MANUAL);
        } else {
            point.setTransportCost(amount);point.setLegPrice(terms);
            point.setTransportCostSource(amount==null?null:CostSource.MANUAL);
            point.setManualTransport(true);
        }
        // Ручная ставка относится к конкретному месту/дороге и не должна теряться при замене.
        point.setPinned(true);
        points.saveAndFlush(point);trip.touchRoute();
        return response(calculator.recalculateDetailed(tripId,false));
    }

    @Transactional(readOnly=true)
    public List<ExpenseResponse> expenses(Long user,Long tripId) {
        access.readable(user,tripId);
        return expenses.findByTripIdOrderByCreatedAtDesc(tripId).stream().map(ExpenseResponse::from).toList();
    }

    @Transactional
    public ExpenseResponse addExpense(Long user,Long tripId,ExpenseRequest request,Expense.ExpenseSource source) {
        if(source!=Expense.ExpenseSource.MANUAL) throw new BadRequestException("Для расхода из чата требуется подтверждённое предложение");
        return addExpenseInternal(user,tripId,request,source,null);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ExpenseResponse addChatExpense(Long user,Long tripId,ExpenseRequest request,Long proposalId) {
        if(proposalId==null) throw new BadRequestException("Нет предложения расхода");
        return addExpenseInternal(user,tripId,request,Expense.ExpenseSource.CHAT,proposalId);
    }

    private ExpenseResponse addExpenseInternal(Long user,Long tripId,ExpenseRequest request,Expense.ExpenseSource source,Long proposalId) {
        Trip trip=owner(user,tripId);requireRub(trip);
        if(request.expectedRouteVersion()!=null) CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        if(request.category()==null) throw new BadRequestException("Укажи категорию расхода");
        Expense expense=new Expense();expense.setTripId(tripId);expense.setCategory(request.category());
        expense.setAmount(validateAmount(request.amount(),true));expense.setCurrency("RUB");
        expense.setNote(clean(request.note(),500));expense.setSource(source);expense.setChatExpenseProposalId(proposalId);expense.setCreatedBy(user);
        link(trip,expense,request);
        expenses.saveAndFlush(expense);
        audit.record(user,AuditEvent.ActorType.USER,"EXPENSE_ADDED","TRIP",tripId,Map.of("expenseId",expense.getId()));
        calculator.recalculate(tripId,false);
        return ExpenseResponse.from(expense);
    }
    @Transactional
    public ExpenseResponse updateExpense(Long user,Long tripId,Long expenseId,ExpenseRequest request) {
        Trip trip=owner(user,tripId);requireRub(trip);
        if(request.expectedRouteVersion()!=null) CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        Expense expense=expenses.findByIdAndTripId(expenseId,tripId).orElseThrow(()->new NotFoundException("Расход не найден"));
        checkExpenseVersion(expense,request.expectedUpdatedAt());
        if(!"RUB".equals(expense.getCurrency())) throw new BadRequestException("Расход в другой валюте: удали и введи заново после перевода суммы");
        if(request.category()!=null) expense.setCategory(request.category());
        if(request.amount()!=null) expense.setAmount(validateAmount(request.amount(),true));
        if(request.note()!=null) expense.setNote(clean(request.note(),500));
        link(trip,expense,request);
        expenses.saveAndFlush(expense);
        audit.record(user,AuditEvent.ActorType.USER,"EXPENSE_UPDATED","TRIP",tripId,Map.of("expenseId",expenseId));
        calculator.recalculate(tripId,false);
        return ExpenseResponse.from(expense);
    }
    @Transactional
    public void deleteExpense(Long user,Long tripId,Long expenseId) {
        deleteExpense(user,tripId,expenseId,null,null);
    }
    @Transactional
    public void deleteExpense(Long user,Long tripId,Long expenseId,Long expectedVersion,Instant expectedUpdatedAt) {
        Trip trip=owner(user,tripId);
        if(expectedVersion!=null) CatalogPointService.checkVersion(trip,expectedVersion);
        Expense expense=expenses.findByIdAndTripId(expenseId,tripId).orElseThrow(()->new NotFoundException("Расход не найден"));
        checkExpenseVersion(expense,expectedUpdatedAt);
        expenses.delete(expense);expenses.flush();
        audit.record(user,AuditEvent.ActorType.USER,"EXPENSE_DELETED","TRIP",tripId,Map.of("expenseId",expenseId));
        calculator.recalculate(tripId,false);
    }

    private static void checkExpenseVersion(Expense expense,Instant expected) {
        if(expected!=null && !expected.equals(expense.getUpdatedAt().toInstant(ZoneOffset.UTC)))
            throw new ConflictException("Расход изменился. Обнови список и подтверди действие");
    }

    private void link(Trip trip,Expense expense,ExpenseRequest request) {
        boolean clear=Boolean.TRUE.equals(request.clearLink());
        if(clear && (request.routePointId()!=null || request.articleKind()!=null || Boolean.TRUE.equals(request.settlesArticle())))
            throw new BadRequestException("Нельзя одновременно убрать и задать связь");
        Long pointId=clear?null:request.routePointId()!=null?request.routePointId():expense.getRoutePointId();
        BudgetArticleKind kind=clear?null:request.articleKind()!=null?request.articleKind():expense.getArticleKind();
        if (pointId==null) {
            if (request.articleKind()!=null || Boolean.TRUE.equals(request.settlesArticle()))
                throw new BadRequestException("Для погашения плановой статьи укажи точку и тип");
            expense.setRoutePointId(null);expense.setArticleKind(null);expense.setSettlesArticle(false);
            if(request.dayPlanId()!=null) expense.setDay(days.findByIdAndTripId(request.dayPlanId(),trip.getId())
                    .orElseThrow(()->new NotFoundException("День не найден")));
            return;
        }
        if(kind==null) throw new BadRequestException("Укажи VISIT или TRANSPORT");
        if(request.routePointId()!=null && !Objects.equals(expense.getRoutePointId(),pointId) && request.articleKind()==null)
            throw new BadRequestException("Для новой связи укажи тип статьи");
        RoutePoint point=point(trip.getId(),pointId);
        if(kind==BudgetArticleKind.TRANSPORT && point.getTransportMode()==null)
            throw new BadRequestException("У точки нет переезда");
        if(BudgetMath.categoryOf(point,kind)!=expense.getCategory())
            throw new BadRequestException("Категория расхода не соответствует статье");
        if(request.dayPlanId()!=null && !request.dayPlanId().equals(point.getDayPlanId()))
            throw new BadRequestException("Расход относится к другому дню");
        expense.setDay(days.findByIdAndTripId(point.getDayPlanId(),trip.getId()).orElseThrow(()->new NotFoundException("День не найден")));
        boolean same=Objects.equals(expense.getRoutePointId(),pointId) && expense.getArticleKind()==kind;
        expense.setRoutePointId(pointId);expense.setArticleKind(kind);
        expense.setSettlesArticle(request.settlesArticle()!=null?request.settlesArticle():same && expense.isSettlesArticle());
        // Не позволяем перестроению заменить оплаченный объект, даже если его плановая цена неизвестна.
        if(!point.isPinned() || (kind==BudgetArticleKind.TRANSPORT && !point.isManualTransport())) {
            point.setPinned(true);if(kind==BudgetArticleKind.TRANSPORT) point.setManualTransport(true);
            points.saveAndFlush(point);trip.touchRoute();
        }
    }

    private RoutePoint point(Long trip,Long id) {
        RoutePoint point=points.findById(id).orElseThrow(()->new NotFoundException("Точка не найдена"));
        days.findByIdAndTripId(point.getDayPlanId(),trip).orElseThrow(()->new NotFoundException("Точка не найдена"));
        return point;
    }
    private Trip lock(Long id) { return trips.findByIdForUpdate(id).orElseThrow(()->new NotFoundException("Поездка не найдена")); }
    private Trip owner(Long user,Long id) { lock(id);return access.editable(user,id); }
    private void editable(Trip trip) { if(!trip.getStatus().isRouteEditable()) throw new BusinessRuleException("Поездку нельзя редактировать"); }
    private void requireRub(Trip trip) { if(!"RUB".equals(trip.getCurrency())) throw new BadRequestException("Новые записи бюджета поддерживают только RUB"); }
    private BigDecimal validateAmount(BigDecimal amount,boolean positive) {
        if(amount==null || amount.signum()<0 || (positive && amount.signum()==0) || amount.compareTo(MAX)>0
                || amount.stripTrailingZeros().scale()>2)
            throw new BadRequestException("Укажи допустимую сумму с точностью до копеек");
        return amount.setScale(2);
    }
    private String clean(String value,int max) {
        if(value==null) return null;
        String cleaned=value.strip();
        if(cleaned.length()>max) throw new BadRequestException("Текст слишком длинный");
        return cleaned.isEmpty()?null:cleaned;
    }

    private BudgetResponse response(BudgetRecalculator.BudgetCalculation calc) {
        var s=calc.snapshot();var b=calc.breakdown();
        var planned=new LinkedHashMap<String,BigDecimal>();var fact=new LinkedHashMap<String,BigDecimal>();var unknown=new LinkedHashMap<String,Integer>();
        b.categories().forEach((key,value)->{
            planned.put(key.name(),value.plannedKnown());fact.put(key.name(),value.fact());unknown.put(key.name(),value.unknownParts());
        });
        int known=b.confirmedParts()+b.approximateParts();
        return new BudgetResponse(s.getTripId(),s.getTotalBudget(),s.getPlannedExpenses(),s.getRemaining(),s.getRemaining().signum()<0,
                calc.state().name(),calc.state()==BudgetState.GREEN && (!b.forecastComplete() || b.approximateParts()>0)
                        ?"По учтённым суммам в пределах бюджета":calc.state().label(),calc.requiresOwnerConfirmation(),planned,fact,unknown,
                b.factTotal(),b.forecast(),known,b.unknownParts(),
                known+b.unknownParts()==0?"0 из 0 статей":"Известно "+known+" из "+(known+b.unknownParts())+" статей",
                calc.warnings(),s.getCalculatedAt().toInstant(ZoneOffset.UTC),calc.revision(),b.forecast().compareTo(s.getTotalBudget())>0,b);
    }

    public record ExpenseRequest(BudgetCategory category,BigDecimal amount,Long dayPlanId,String note,
                                 Long routePointId,BudgetArticleKind articleKind,Boolean settlesArticle,Boolean clearLink,
                                 Long expectedRouteVersion,Instant expectedUpdatedAt) {
        public ExpenseRequest(BudgetCategory category,BigDecimal amount,Long dayPlanId,String note,
                              Long routePointId,BudgetArticleKind articleKind,Boolean settlesArticle,Boolean clearLink) {
            this(category,amount,dayPlanId,note,routePointId,articleKind,settlesArticle,clearLink,null,null);
        }
        public ExpenseRequest(BudgetCategory category,BigDecimal amount,Long dayPlanId,String note) {
            this(category,amount,dayPlanId,note,null,null,null,null,null,null);
        }
    }
    public void assertOwner(Long user,Long tripId) {access.editable(user,tripId);}
}
