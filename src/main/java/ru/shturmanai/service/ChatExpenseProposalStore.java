package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import ru.shturmanai.dto.response.ChatExpenseProposalResponse;
import ru.shturmanai.entity.BudgetCategory;
import ru.shturmanai.ai.ChatExpenseIntent;
import java.time.*;
import java.util.Optional;

@Repository
public class ChatExpenseProposalStore {
    private final JdbcTemplate jdbc;
    public ChatExpenseProposalStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final RowMapper<ChatExpenseProposalResponse> VIEW=(rs,n)->{
        Instant expired=rs.getObject("expires_at",LocalDateTime.class).toInstant(ZoneOffset.UTC);
        String status=rs.getString("status");
        if("PENDING".equals(status) && !expired.isAfter(Instant.now())) status="EXPIRED";
        var handled=rs.getObject("handled_at",LocalDateTime.class);
        return new ChatExpenseProposalResponse(rs.getLong("id"),rs.getLong("trip_id"),rs.getLong("source_message_id"),
                rs.getLong("assistant_message_id"),rs.getBigDecimal("amount"),BudgetCategory.valueOf(rs.getString("category")),
                rs.getString("currency"),rs.getObject("day_plan_id",Long.class),rs.getObject("day_date",LocalDate.class),
                rs.getString("note"),status,rs.getObject("created_at",LocalDateTime.class).toInstant(ZoneOffset.UTC),
                expired,handled==null?null:handled.toInstant(ZoneOffset.UTC),rs.getObject("applied_expense_id",Long.class));
    };

    public ChatExpenseProposalResponse create(Long trip,Long source,Long assistant,Long day,LocalDate date,
                                               String note,ChatExpenseIntent.Validated draft) {
        LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);
        return jdbc.queryForObject("""
                INSERT INTO chat_expense_proposals(trip_id,source_message_id,assistant_message_id,amount,category,
                    day_plan_id,day_date,note,created_at,expires_at)
                VALUES(?,?,?,?,?,?,?,?,?,?) RETURNING *
                """,VIEW,trip,source,assistant,draft.amount(),draft.category().name(),day,date,note,now,now.plusHours(24));
    }
    public Optional<ChatExpenseProposalResponse> find(Long trip,Long message,boolean lock) {
        return jdbc.query("SELECT * FROM chat_expense_proposals WHERE trip_id=? AND assistant_message_id=?"
                +(lock?" FOR UPDATE":""),VIEW,trip,message).stream().findFirst();
    }
    public void finish(Long id,String status,Long expenseId) {
        int count=jdbc.update("""
                UPDATE chat_expense_proposals SET status=?,applied_expense_id=?,handled_at=?
                WHERE id=? AND status='PENDING'
                """,status,expenseId,LocalDateTime.now(ZoneOffset.UTC),id);
        if(count!=1) throw new IllegalStateException("Предложение уже обработано");
    }
}
