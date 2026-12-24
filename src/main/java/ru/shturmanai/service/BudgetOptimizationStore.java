package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.shturmanai.exception.ConflictException;
import java.time.*;
import java.util.UUID;

/** Все операции записи происходят под блокировкой строки поездки. */
@Repository
public class BudgetOptimizationStore {
    private final JdbcTemplate jdbc;
    public BudgetOptimizationStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Row(UUID id,long version,String revision,String state,Instant created,Instant expires,String payload,Long appliedVersion) {}
    public Row find(Long trip) {
        return jdbc.query("""
                SELECT preview_id,route_version,budget_revision,state,created_at,expires_at,payload,applied_route_version
                FROM budget_optimization_previews WHERE trip_id=?
                """,rs->rs.next()?new Row(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),rs.getString(4),
                rs.getObject(5,OffsetDateTime.class).toInstant(),rs.getObject(6,OffsetDateTime.class).toInstant(),
                rs.getString(7),rs.getObject(8,Long.class)):null,trip);
    }
    public void put(Long trip,Row row) {
        jdbc.update("""
                INSERT INTO budget_optimization_previews(trip_id,preview_id,route_version,budget_revision,state,created_at,expires_at,payload)
                VALUES (?,?,?,?,'READY',?,?,?)
                ON CONFLICT(trip_id) DO UPDATE SET preview_id=excluded.preview_id,route_version=excluded.route_version,
                budget_revision=excluded.budget_revision,state='READY',created_at=excluded.created_at,
                expires_at=excluded.expires_at,payload=excluded.payload,handled_at=NULL,applied_route_version=NULL
                """,trip,row.id(),row.version(),row.revision(),row.created().atOffset(ZoneOffset.UTC),
                row.expires().atOffset(ZoneOffset.UTC),row.payload());
    }
    public void finish(Long trip,UUID id,String state,Long version) {
        if(jdbc.update("""
                UPDATE budget_optimization_previews SET state=?,handled_at=clock_timestamp(),applied_route_version=?
                WHERE trip_id=? AND preview_id=? AND state='READY' AND expires_at>clock_timestamp()
                """,state,version,trip,id)!=1) throw new ConflictException("Предложение устарело");
    }
}
