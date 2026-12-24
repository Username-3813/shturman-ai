package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.ChatExpenseProposalResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import java.util.Map;
import java.util.Objects;

@Service
public class ChatExpenseProposalService {
    private final TripRepository trips;
    private final TripAccessService access;
    private final ChatExpenseProposalStore store;
    private final DayPlanRepository days;
    private final BudgetService budget;
    private final AuditService audit;

    public ChatExpenseProposalService(TripRepository trips,TripAccessService access,ChatExpenseProposalStore store,
            DayPlanRepository days,BudgetService budget,AuditService audit) {
        this.trips=trips;this.access=access;this.store=store;this.days=days;this.budget=budget;this.audit=audit;
    }
    @Transactional(readOnly=true)
    public ChatExpenseProposalResponse get(Long user,Long trip,Long message) {
        access.readable(user,trip);
        return store.find(trip,message,false).orElseThrow(()->new NotFoundException("Предложение расхода не найдено"));
    }
    @Transactional
    public ChatExpenseProposalResponse confirm(Long user,Long trip,Long message,Long expectedId) {
        lockOwner(user,trip);
        var p=lockedProposal(trip,message,expectedId);
        if ("APPLIED".equals(p.status())) return p; // вечная идемпотентность, даже после удаления расхода
        requirePending(p);
        if (p.dayPlanId()!=null && days.findByIdAndTripId(p.dayPlanId(),trip)
                .filter(d->Objects.equals(d.getDate(),p.dayDate())).isEmpty())
            throw new ConflictException("День маршрута изменился. Подготовь новый расход");
        var request=new BudgetService.ExpenseRequest(p.category(),p.amount(),p.dayPlanId(),p.note());
        var expense=budget.addChatExpense(user,trip,request,p.id());
        store.finish(p.id(),"APPLIED",expense.id());
        audit.record(user,AuditEvent.ActorType.USER,"CHAT_EXPENSE_CONFIRMED","TRIP",trip,
                Map.of("proposalId",p.id(),"expenseId",expense.id()));
        return store.find(trip,message,false).orElseThrow();
    }
    @Transactional
    public ChatExpenseProposalResponse reject(Long user,Long trip,Long message,Long expectedId) {
        lockOwner(user,trip);
        var p=lockedProposal(trip,message,expectedId);
        if ("REJECTED".equals(p.status())) return p;
        requirePending(p);
        store.finish(p.id(),"REJECTED",null);
        audit.record(user,AuditEvent.ActorType.USER,"CHAT_EXPENSE_REJECTED","TRIP",trip,Map.of("proposalId",p.id()));
        return store.find(trip,message,false).orElseThrow();
    }
    private void lockOwner(Long user,Long trip) {
        trips.findByIdForUpdate(trip).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        access.editable(user,trip);
    }
    private ChatExpenseProposalResponse lockedProposal(Long trip,Long message,Long id) {
        var p=store.find(trip,message,true).orElseThrow(()->new NotFoundException("Предложение расхода не найдено"));
        if (!Objects.equals(id,p.id())) throw new ConflictException("Подтверди актуальное предложение расхода");
        return p;
    }
    private void requirePending(ChatExpenseProposalResponse p) {
        if (!"PENDING".equals(p.status())) throw new ConflictException("Предложение расхода уже обработано или истекло");
    }
}
