package ru.shturmanai.service;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.UnauthorizedException;
import ru.shturmanai.security.AuthUser;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;

@Service
public class AccountErasureService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;

    public AccountErasureService(JdbcTemplate jdbc, PasswordEncoder passwords) {
        this.jdbc=jdbc;
        this.passwords=passwords;
    }

    public record Preview(long ownedTrips,long sharedOwnedTrips,long otherTrips,long exports) {}
    private record Account(UUID identity,String password,String role,long version) {}

    @Transactional(readOnly=true)
    public Preview preview(AuthUser actor) {
        requireOrdinaryAccount(actor);
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM trips WHERE owner_id=?) AS owned,
                  (SELECT count(*) FROM trips t WHERE t.owner_id=? AND EXISTS(
                     SELECT 1 FROM trip_members m WHERE m.trip_id=t.id AND m.user_id<>t.owner_id)) AS shared,
                  (SELECT count(*) FROM trip_members m JOIN trips t ON t.id=m.trip_id
                     WHERE m.user_id=? AND t.owner_id<>?) AS other,
                  (SELECT count(*) FROM export_files e JOIN trips t ON t.id=e.trip_id
                     WHERE e.created_by=? OR t.owner_id=?) AS exports
                """, (rs,row)->new Preview(rs.getLong("owned"),rs.getLong("shared"),
                rs.getLong("other"),rs.getLong("exports")),actor.id(),actor.id(),actor.id(),actor.id(),actor.id(),actor.id());
    }

    @Transactional
    public void erase(AuthUser actor,String currentPassword,boolean confirmed,boolean deleteOwnedTrips) {
        requireOrdinaryAccount(actor);
        if (!confirmed || !deleteOwnedTrips || currentPassword==null || currentPassword.isBlank()
                || currentPassword.getBytes(StandardCharsets.UTF_8).length>72)
            throw new BadRequestException("Подтверди удаление аккаунта и собственных поездок, введи текущий пароль");
        try {
            // A conflicting transaction must fail quickly, rather than block the paid-provider gate.
            jdbc.execute("SET LOCAL lock_timeout = '2s'");
            var account=jdbc.query("""
                    SELECT account_identity,password_hash,role,auth_version FROM users
                    WHERE id=? FOR UPDATE NOWAIT
                    """,rs->rs.next()?new Account(rs.getObject(1,UUID.class),rs.getString(2),
                    rs.getString(3),rs.getLong(4)):null,actor.id());
            if (account==null || account.version()!=actor.authVersion() || actor.familyId()==null
                    || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM refresh_tokens WHERE user_id=? AND family_id=?
                      AND revoked=false AND expires_at>(clock_timestamp() AT TIME ZONE 'UTC'))
                    """,Boolean.class,actor.id(),actor.familyId())))
                throw new UnauthorizedException("Сессия недействительна");
            if (!"USER".equals(account.role())) throw new AccessDeniedException("Для служебных аккаунтов действует отдельная процедура");
            if (!passwords.matches(currentPassword,account.password()))
                throw new BadRequestException("Неверный текущий пароль");
            Boolean erased=jdbc.queryForObject("SELECT erase_account(?,?,?,clock_timestamp(),false)",
                    Boolean.class,account.identity(),actor.id(),UUID.randomUUID());
            if (!Boolean.TRUE.equals(erased)) throw new ConflictException("Аккаунт уже удалён");
        } catch (DataAccessException ex) {
            for (Throwable cause=ex; cause!=null; cause=cause.getCause()) {
                if (cause instanceof SQLException sql && ("55P03".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState())))
                    throw new ConflictException("В аккаунте или поездке выполняется операция. Повтори удаление позже");
            }
            throw ex;
        }
    }

    private void requireOrdinaryAccount(AuthUser actor) {
        if (actor==null) throw new UnauthorizedException("Требуется авторизация");
        if (!"USER".equals(actor.role())) throw new AccessDeniedException("Для служебных аккаунтов действует отдельная процедура");
    }
}
