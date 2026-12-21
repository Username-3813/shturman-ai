package ru.shturmanai.service.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AuthSecurityLock {
    private final JdbcTemplate jdbc;
    public AuthSecurityLock(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire() { jdbc.query("SELECT pg_advisory_xact_lock(735104,3)", rs -> { }); }
}
