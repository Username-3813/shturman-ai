package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.TravelerPreferences;
import ru.shturmanai.dto.request.UpdateTravelerProfileRequest;
import ru.shturmanai.dto.response.TravelerProfileResponse;
import ru.shturmanai.exception.*;
import tools.jackson.databind.json.JsonMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Service
public class TravelerProfileService {
    private static final String CONSENT_VERSION="1";
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public TravelerProfileService(JdbcTemplate jdbc,JsonMapper json) { this.jdbc=jdbc;this.json=json; }

    @Transactional(readOnly=true)
    public TravelerProfileResponse get(Long user) {
        var row=row(user);
        return row==null?TravelerProfileResponse.empty():row;
    }

    @Transactional
    public TravelerProfileResponse save(Long user,UpdateTravelerProfileRequest request) {
        if(request==null || !Boolean.TRUE.equals(request.consentToStore()) || request.allowAi()==null || request.preferences()==null)
            throw new BadRequestException("Нужно явное согласие на хранение, выбор использования ИИ и предпочтения");
        var preferences=request.preferences().validated();
        lockUser(user);
        var previous=row(user);
        checkRevision(previous,request.expectedRevision());
        var now=Instant.now();
        var consentedAt=previous==null || !CONSENT_VERSION.equals(previous.consentVersion())?now:previous.consentedAt();
        boolean allowAi=Boolean.TRUE.equals(request.allowAi());
        var aiConsent=allowAi?(previous!=null && previous.allowAi() && CONSENT_VERSION.equals(previous.consentVersion())?previous.aiConsentedAt():now):null;
        UUID revision=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO traveler_profiles(user_id,revision,preferences,consent_version,consented_at,allow_ai,ai_consented_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?)
                ON CONFLICT(user_id) DO UPDATE SET revision=excluded.revision,preferences=excluded.preferences,
                consent_version=excluded.consent_version,consented_at=excluded.consented_at,allow_ai=excluded.allow_ai,
                ai_consented_at=excluded.ai_consented_at,updated_at=excluded.updated_at
                """,user,revision,json.writeValueAsString(preferences),CONSENT_VERSION,utc(consentedAt),allowAi,
                aiConsent==null?null:utc(aiConsent),utc(now));
        return row(user);
    }

    /** Удаление самой памяти, не истории уже состоявшихся поездок. */
    @Transactional
    public void delete(Long user,UUID expectedRevision) {
        lockUser(user);
        var previous=row(user);
        if(previous==null) return;
        checkRevision(previous,expectedRevision);
        jdbc.update("DELETE FROM traveler_profiles WHERE user_id=?",user);
    }

    /** Только по явной команде копирования в новую поездку, даже если прямое использование профиля ИИ выключено. */
    @Transactional(readOnly=true)
    public TravelerPreferences defaults(Long user) {
        var profile=row(user);
        if(profile==null || !CONSENT_VERSION.equals(profile.consentVersion()))
            throw new BadRequestException("Сначала сохрани профиль путешественника");
        return profile.preferences();
    }

    /**
     * Читаем актуальное разрешение и область доступа одним снимком БД непосредственно перед отправкой.
     * Профиль не используется в общей поездке, при действующем приглашении или публичной ссылке.
     * Не сохраняем снимок предпочтений в задаче, идемпотентности или аудите.
     */
    @Transactional(readOnly=true)
    public Optional<TravelerPreferences> forAi(Long user,Long trip,boolean requested) {
        if(!requested) return Optional.empty();
        var profile=jdbc.query("""
                SELECT p.preferences FROM traveler_profiles p JOIN trips t ON t.owner_id=p.user_id
                WHERE p.user_id=? AND t.id=? AND p.allow_ai AND p.consent_version=?
                  AND NOT EXISTS (SELECT 1 FROM trip_members m WHERE m.trip_id=t.id AND m.role='PARTICIPANT')
                  AND NOT EXISTS (SELECT 1 FROM invitations i WHERE i.trip_id=t.id AND i.used_at IS NULL
                      AND i.revoked_at IS NULL AND i.expires_at>(clock_timestamp() AT TIME ZONE 'UTC'))
                  AND NOT EXISTS (SELECT 1 FROM shared_links l WHERE l.trip_id=t.id
                      AND (l.expires_at IS NULL OR l.expires_at>(clock_timestamp() AT TIME ZONE 'UTC')))
                """,rs->rs.next()?json.readValue(rs.getString(1),TravelerPreferences.class).validated():null,user,trip,CONSENT_VERSION);
        return Optional.ofNullable(profile);
    }

    private void lockUser(Long user) {
        if(!Boolean.TRUE.equals(jdbc.query("SELECT id FROM users WHERE id=? FOR UPDATE",rs->{return rs.next();},user)))
            throw new NotFoundException("Пользователь не найден");
    }

    private TravelerProfileResponse row(Long user) {
        return jdbc.query("""
                SELECT revision,allow_ai,consent_version,consented_at,ai_consented_at,updated_at,preferences
                FROM traveler_profiles WHERE user_id=?
                """,rs->rs.next()?new TravelerProfileResponse(true,rs.getObject(1,UUID.class),rs.getBoolean(2),
                rs.getString(3),instant(rs,4),instant(rs,5),instant(rs,6),
                json.readValue(rs.getString(7),TravelerPreferences.class).validated()):null,user);
    }
    private static void checkRevision(TravelerProfileResponse previous,UUID expected) {
        if(!Objects.equals(previous==null?null:previous.revision(),expected))
            throw new ConflictException("Профиль изменён. Обнови данные перед сохранением или удалением");
    }
    private static OffsetDateTime utc(Instant time) { return time.atOffset(ZoneOffset.UTC); }
    private static Instant instant(ResultSet rs,int index) throws SQLException {
        var value=rs.getObject(index,OffsetDateTime.class);
        return value==null?null:value.toInstant();
    }
}
