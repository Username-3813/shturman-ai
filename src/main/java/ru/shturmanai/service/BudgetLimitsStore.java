package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.shturmanai.entity.BudgetCategory;
import java.util.*;
import java.math.BigDecimal;

@Repository
public class BudgetLimitsStore {
    private final JdbcTemplate jdbc;
    public BudgetLimitsStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Map<BudgetCategory,BigDecimal> find(Long trip) {
        return jdbc.query("SELECT category,amount FROM budget_category_limits WHERE trip_id=?",rs->{
            var result=new EnumMap<BudgetCategory,BigDecimal>(BudgetCategory.class);
            while(rs.next()) result.put(BudgetCategory.valueOf(rs.getString(1)),rs.getBigDecimal(2));
            return result;
        },trip);
    }
    public void set(Long trip,BudgetCategory category,BigDecimal amount) {
        if (amount==null) jdbc.update("DELETE FROM budget_category_limits WHERE trip_id=? AND category=?",trip,category.name());
        else jdbc.update("""
                INSERT INTO budget_category_limits(trip_id,category,amount) VALUES (?,?,?)
                ON CONFLICT(trip_id,category) DO UPDATE SET amount=excluded.amount
                """,trip,category.name(),amount);
    }
}
