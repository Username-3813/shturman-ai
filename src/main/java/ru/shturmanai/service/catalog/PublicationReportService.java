package ru.shturmanai.service.catalog;

import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.exception.*;
import ru.shturmanai.service.AuditService;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.service.quota.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static ru.shturmanai.service.catalog.PublicRoute.*;

@Service
public class PublicationReportService {
    public enum ReportStatus { OPEN, DISMISSED, HIDDEN }
    public enum Decision { DISMISS, HIDE }
    public record Request(@NotNull Reason reason,@Size(max=500) String details) {}
    public record Report(UUID id,UUID publicationId,Reason reason,String details,ReportStatus status,
                         Instant createdAt,Instant decidedAt) {}
    private final PublicRouteService catalog;
    private final AccountRiskService risks;
    private final QuotaService quota;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public PublicationReportService(PublicRouteService catalog,AccountRiskService risks,QuotaService quota,AuditService audit,JdbcTemplate jdbc) {
        this.catalog=catalog;this.risks=risks;this.quota=quota;this.audit=audit;this.jdbc=jdbc;
    }

    @Transactional
    public Report submit(Long user,UUID publication,Request request) {
        catalog.requireEnabled();risks.requireEligible(user);
        var source=catalog.lock(publication);
        if(source.owner()==user) throw new ForbiddenException("Нельзя жаловаться на свою публикацию");
        if(request==null || request.reason()==null) throw new BadRequestException("Укажи причину жалобы");
        String details=request.details()==null || request.details().isBlank()?null:request.details().strip();
        if(details!=null && (details.length()>500 || details.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t')))
            throw new BadRequestException("Некорректный текст жалобы");
        var old=findOwn(user,publication);
        if(old!=null) {
            if(old.reason()!=request.reason() || !Objects.equals(old.details(),details))
                throw new ConflictException("Жалоба от этого аккаунта уже существует");
            return old;
        }
        PublicRouteService.requirePublished(source);
        quota.consume(user,QuotaType.PUBLICATION_REPORT);
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO route_publication_reports(id,publication_id,reporter_id,reason,details,status,created_at)
                VALUES (?,?,?,?,?,'OPEN',clock_timestamp())
                """,id,publication,user,request.reason().name(),details);
        audit.record(user,AuditEvent.ActorType.USER,"ROUTE_PUBLICATION_REPORTED","PUBLICATION",publication,Map.of("reportId",id.toString(),"reason",request.reason().name()));
        return byId(id);
    }

    @Transactional(readOnly=true)
    public Report own(Long user,UUID publication) {
        var result=findOwn(user,publication);
        if(result==null) throw new NotFoundException("Жалоба не найдена");
        return result;
    }

    @Transactional(readOnly=true)
    public Page<Report> list(Long operator,ReportStatus status,int page,int size) {
        catalog.requireOperator(operator);
        if(page<0 || page>1000 || size<1 || size>50 || status==null) throw new BadRequestException("Некорректные параметры списка жалоб");
        var rows=jdbc.query("SELECT * FROM route_publication_reports WHERE status=? ORDER BY created_at,id LIMIT ? OFFSET ?",
                PublicationReportService::read,status.name(),size+1,(long)page*size);
        return new Page<>(List.copyOf(rows.subList(0,Math.min(size,rows.size()))),page,size,rows.size()>size);
    }

    @Transactional
    public Report decide(Long operator,UUID id,Decision decision) {
        catalog.requireOperator(operator);
        if(decision==null) throw new BadRequestException("Укажи решение");
        var initial=byId(id);
        // Единый порядок: сначала публикация, потом жалоба. Отзыв удаляет жалобы каскадом.
        var source=catalog.lock(initial.publicationId());
        var report=byId(id);
        var target=decision==Decision.HIDE?ReportStatus.HIDDEN:ReportStatus.DISMISSED;
        if(report.status()==target) return report;
        if(report.status()!=ReportStatus.OPEN) throw new ConflictException("Жалоба уже рассмотрена");
        if(decision==Decision.HIDE && source.status()!=Status.REJECTED)
            catalog.decide(operator,source.id(),Action.REJECT,report.reason());
        jdbc.update("UPDATE route_publication_reports SET status=?,decided_at=clock_timestamp() WHERE id=?",target.name(),id);
        audit.record(operator,AuditEvent.ActorType.OPS,"ROUTE_PUBLICATION_REPORT_DECIDED","PUBLICATION",source.id(),Map.of("reportId",id.toString(),"decision",decision.name()));
        return byId(id);
    }

    private Report findOwn(Long user,UUID publication) {
        return jdbc.query("SELECT * FROM route_publication_reports WHERE reporter_id=? AND publication_id=?",
                rs->rs.next()?read(rs,0):null,user,publication);
    }
    private Report byId(UUID id) {
        var result=jdbc.query("SELECT * FROM route_publication_reports WHERE id=?",rs->rs.next()?read(rs,0):null,id);
        if(result==null) throw new NotFoundException("Жалоба не найдена");
        return result;
    }
    private static Report read(ResultSet rs,int n) throws SQLException {
        var decided=rs.getObject("decided_at",OffsetDateTime.class);
        return new Report(rs.getObject("id",UUID.class),rs.getObject("publication_id",UUID.class),Reason.valueOf(rs.getString("reason")),
                rs.getString("details"),ReportStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at",OffsetDateTime.class).toInstant(),decided==null?null:decided.toInstant());
    }
}
