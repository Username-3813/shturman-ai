package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.PlannerProfile;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** One consistent row per profile; no per-weight mixed versions or process-local cache. */
@Service
public class PlannerProfileService {
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public PlannerProfileService(JdbcTemplate jdbc,AuditService audit) {
        this.jdbc=jdbc;
        this.audit=audit;
    }

    public record Revision(PlannerProfile profile,OffsetDateTime createdAt,Long createdBy,String reason,Long rollbackOf) {}

    public PlannerProfile current() {return latest().profile();}
    public Revision latest() {
        return jdbc.queryForObject("SELECT * FROM planner_profiles ORDER BY version DESC LIMIT 1",this::read);
    }
    public List<Revision> history() {
        return jdbc.query("SELECT * FROM planner_profiles ORDER BY version DESC LIMIT 50",this::read);
    }

    public Revision revision(long version) {
        return jdbc.query("SELECT * FROM planner_profiles WHERE version=?",this::read,version).stream().findFirst()
                .orElseThrow(()->new NotFoundException("Версия профиля не найдена"));
    }

    @Transactional
    public Revision change(Long operator,long expectedVersion,PlannerProfile.Parameters parameters,String reason) {
        if(parameters==null) throw new BadRequestException("Укажи все параметры профиля");
        reason=OpsSettingPolicy.reason(reason);
        lock();
        requireVersion(expectedVersion);
        return insert(operator,expectedVersion+1,parameters,reason,null);
    }

    @Transactional
    public Revision rollback(Long operator,long expectedVersion,long targetVersion,String reason) {
        reason=OpsSettingPolicy.reason(reason);
        lock();
        requireVersion(expectedVersion);
        if(targetVersion<1 || targetVersion>=expectedVersion)
            throw new BadRequestException("Выбери ранее сохранённую версию");
        return insert(operator,expectedVersion+1,revision(targetVersion).profile().parameters(),reason,targetVersion);
    }

    private void lock() {jdbc.query("SELECT pg_advisory_xact_lock(735104,4)",rs->{});}
    private void requireVersion(long expected) {
        if(expected<1 || expected==Long.MAX_VALUE) throw new BadRequestException("Недопустимая версия профиля");
        if(latest().profile().version()!=expected) throw new ConflictException("Профиль уже изменён. Обнови данные");
    }

    private Revision insert(Long operator,long version,PlannerProfile.Parameters p,String reason,Long target) {
        var w=p.weights();
        jdbc.update("""
                INSERT INTO planner_profiles(version,interests,rating,reviews,proximity,budget,group_weight,
                  diversity,season,smoothing_k,review_normalization,slow_points,slow_buffer,slow_transfer,
                  moderate_points,moderate_buffer,moderate_transfer,intense_points,intense_buffer,intense_transfer,
                  created_by,reason,rollback_of,family_rules)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,version,w.interests(),w.rating(),w.reviews(),w.proximity(),w.budget(),w.group(),
                w.diversity(),w.season(),p.smoothingK(),p.reviewNormalization().name(),
                p.slow().maxPointsPerDay(),p.slow().bufferMinutes(),p.slow().maxTransferMinutes(),
                p.moderate().maxPointsPerDay(),p.moderate().bufferMinutes(),p.moderate().maxTransferMinutes(),
                p.intense().maxPointsPerDay(),p.intense().bufferMinutes(),p.intense().maxTransferMinutes(),
                operator,reason,target,JSON.writeValueAsString(p.family()));
        audit.recordRequired(operator, AuditEvent.ActorType.OPS,target==null?"PLANNER_PROFILE_CHANGED":"PLANNER_PROFILE_ROLLED_BACK",
                "PLANNER_PROFILE",version,target==null?Map.of("version",version):Map.of("version",version,"targetVersion",target));
        return revision(version);
    }

    private Revision read(ResultSet rs,int row) throws SQLException {
        var weights=new PlannerProfile.Weights(rs.getInt("interests"),rs.getInt("rating"),rs.getInt("reviews"),
                rs.getInt("proximity"),rs.getInt("budget"),rs.getInt("group_weight"),rs.getInt("diversity"),rs.getInt("season"));
        var p=new PlannerProfile.Parameters(weights,rs.getInt("smoothing_k"),
                PlannerProfile.ReviewNormalization.valueOf(rs.getString("review_normalization")),
                limits(rs,"slow"),limits(rs,"moderate"),limits(rs,"intense"),
                JSON.readValue(rs.getString("family_rules"),ru.shturmanai.ai.FamilyRules.class));
        return new Revision(new PlannerProfile(rs.getLong("version"),p),rs.getObject("created_at",OffsetDateTime.class),
                rs.getObject("created_by",Long.class),rs.getString("reason"),rs.getObject("rollback_of",Long.class));
    }
    private PlannerProfile.Limits limits(ResultSet rs,String key) throws SQLException {
        return new PlannerProfile.Limits(rs.getInt(key+"_points"),rs.getInt(key+"_buffer"),rs.getInt(key+"_transfer"));
    }
}
