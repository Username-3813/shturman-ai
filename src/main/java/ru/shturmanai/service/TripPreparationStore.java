package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.TripPreparation;
import ru.shturmanai.exception.NotFoundException;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

@Repository
public class TripPreparationStore {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    public TripPreparationStore(JdbcTemplate jdbc, JsonMapper json) {this.jdbc=jdbc;this.json=json;}

    public record Draft(UUID id,Long ownerId,long revision,String state,TripPreparation.Data data,Long tripId,Instant expiresAt) {}

    private Draft row(ResultSet rs) throws SQLException {
        return new Draft(rs.getObject("id",UUID.class),rs.getLong("owner_id"),rs.getLong("revision"),
                rs.getString("state"),json.readValue(rs.getString("payload"),TripPreparation.Data.class),
                rs.getObject("created_trip_id",Long.class),rs.getTimestamp("expires_at").toInstant());
    }

    private Draft find(Long owner,UUID id,boolean lock) {
        return jdbc.query("SELECT * FROM trip_preparations WHERE owner_id=?"
                        +(id==null?"":" AND id=?")+(lock?" FOR UPDATE":""),
                rs->rs.next()?row(rs):null,id==null?new Object[]{owner}:new Object[]{owner,id});
    }

    public Draft start(Long owner) {
        UUID id=UUID.randomUUID();
        String empty=json.writeValueAsString(TripPreparation.Data.empty());
        jdbc.update("""
                INSERT INTO trip_preparations(owner_id,id,revision,state,payload,expires_at)
                VALUES (?, ?, 0, 'OPEN', ?, now()+interval '24 hours')
                ON CONFLICT(owner_id) DO UPDATE SET id=excluded.id,revision=0,state='OPEN',
                payload=excluded.payload,created_trip_id=NULL,expires_at=excluded.expires_at
                WHERE trip_preparations.state<>'OPEN' OR trip_preparations.expires_at<=now()
                """,owner,id,empty);
        return find(owner,null,true);
    }

    public Draft require(Long owner,UUID id,boolean lock) {
        Draft d=find(owner,id,lock);
        if(d==null || !d.expiresAt().isAfter(Instant.now())) throw new NotFoundException("Черновик подготовки не найден или истёк");
        return d;
    }

    public Draft save(Draft d,String state,TripPreparation.Data data,Long tripId) {
        int changed=jdbc.update("""
                UPDATE trip_preparations SET revision=revision+1,state=?,payload=?,created_trip_id=?,
                expires_at=now()+interval '24 hours' WHERE owner_id=? AND id=? AND revision=?
                """,state,json.writeValueAsString(data),tripId,d.ownerId(),d.id(),d.revision());
        if(changed!=1) throw new ru.shturmanai.exception.ConflictException("Черновик уже изменён");
        return require(d.ownerId(),d.id(),true);
    }

    @Scheduled(fixedDelay=3_600_000,initialDelay=3_600_000)
    @Transactional
    public void cleanupExpired() {jdbc.update("DELETE FROM trip_preparations WHERE expires_at<=now()");}
}
