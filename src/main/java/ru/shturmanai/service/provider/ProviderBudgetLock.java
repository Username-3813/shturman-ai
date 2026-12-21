package ru.shturmanai.service.provider;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ProviderBudgetLock {
    private final JdbcTemplate jdbc;
    public ProviderBudgetLock(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Один общий сериализатор для лимитов, отправок, сверки и аварийных переключателей. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire() { jdbc.query("SELECT pg_advisory_xact_lock(735104, 2)", rs -> { }); }
}
