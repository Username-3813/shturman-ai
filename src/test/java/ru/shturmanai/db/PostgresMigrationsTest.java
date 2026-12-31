package ru.shturmanai.db;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.hibernate.cfg.Configuration;
import jakarta.persistence.Entity;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import ru.shturmanai.entity.UsageCounter;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Интеграционная проверка миграций Flyway на настоящем PostgreSQL (НФТ-032, этап 1 ТЗ 5.0).
 * Все миграции V1…V42 должны накатываться с нуля, повторный запуск идемпотентен,
 * схема содержит ожидаемые таблицы и ограничения.
 */
class PostgresMigrationsTest {

    private static EmbeddedPostgres postgres;

    @BeforeAll
    static void startDatabase() throws Exception {
        postgres = EmbeddedPostgres.builder().start();
    }

    @AfterAll
    static void stopDatabase() throws Exception {
        if (postgres != null) {
            postgres.close();
        }
    }

    private Flyway flyway(String schema) {
        return Flyway.configure()
                .dataSource(postgres.getPostgresDatabase())
                .schemas(schema)
                .createSchemas(true)
                .locations("classpath:db/migration")
                .load();
    }

    @Test
    void v27PreservesLegacyAmountsButDoesNotTrustThem() throws Exception {
        String schema="m_upgrade_v27";
        Flyway.configure().dataSource(postgres.getPostgresDatabase()).schemas(schema).createSchemas(true)
                .locations("classpath:db/migration").target(org.flywaydb.core.api.MigrationVersion.fromVersion("26"))
                .load().migrate();
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            st.execute("INSERT INTO users(email,password_hash,full_name,created_at,updated_at) VALUES('v27@test.example','hash','Owner',NOW(),NOW())");
            st.execute("""
                    INSERT INTO trips(owner_id,title,city,city_latitude,city_longitude,city_timezone,start_date,end_date,
                        budget,status,budget_confirmed_at,created_at,updated_at)
                    VALUES(1,'Trip','Казань',55.79,49.10,'Europe/Moscow','2027-05-10','2027-05-11',
                        10000,'DRAFT',NOW(),NOW(),NOW())
                    """);
            st.execute("INSERT INTO day_plans(trip_id,day_number,date,created_at,updated_at) VALUES(1,1,'2027-05-10',NOW(),NOW())");
            st.execute("""
                    INSERT INTO route_points(day_plan_id,type,name,order_index,source,cost_estimate,cost_source,currency,created_at,updated_at)
                    VALUES(1,'ATTRACTION','Непроверенная',1,'AI',300,'ESTIMATE','RUB',NOW(),NOW()),
                          (1,'ATTRACTION','Ручная',2,'USER',450,'MANUAL','RUB',NOW(),NOW())
                    """);
        }
        assertEquals(16,flyway(schema).migrate().migrationsExecuted);
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            try(ResultSet rs=st.executeQuery("SELECT p.cost_estimate IS NULL, p.visit_price_quality, l.visit_amount FROM route_points p JOIN legacy_route_prices l ON l.point_id=p.id WHERE p.order_index=1")) {
                assertTrue(rs.next());assertTrue(rs.getBoolean(1));assertEquals("UNKNOWN",rs.getString(2));assertEquals(300,rs.getInt(3));
            }
            try(ResultSet rs=st.executeQuery("SELECT cost_estimate,visit_price_quality FROM route_points WHERE order_index=2")) {
                assertTrue(rs.next());assertEquals(450,rs.getInt(1));assertEquals("APPROXIMATE",rs.getString(2));
            }
            try(ResultSet rs=st.executeQuery("SELECT budget_confirmed_at IS NULL FROM trips WHERE id=1")) {
                assertTrue(rs.next());assertTrue(rs.getBoolean(1));
            }
        }
    }

    @Test
    void v28UpgradeKeepsPreviousExpensesAndChatWithoutTreatingTextAsProposal() throws Exception {
        String schema="m_upgrade_v28";
        Flyway.configure().dataSource(postgres.getPostgresDatabase()).schemas(schema).createSchemas(true)
                .locations("classpath:db/migration").target(org.flywaydb.core.api.MigrationVersion.fromVersion("27"))
                .load().migrate();
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            st.execute("INSERT INTO users(email,password_hash,full_name,created_at,updated_at) VALUES('v28@test.example','hash','Owner',NOW(),NOW())");
            st.execute("""
                    INSERT INTO trips(owner_id,title,city,city_latitude,city_longitude,city_timezone,start_date,end_date,
                        budget,status,created_at,updated_at)
                    VALUES(1,'Trip','Казань',55.79,49.10,'Europe/Moscow','2027-05-10','2027-05-11',
                        10000,'DRAFT',NOW(),NOW())
                    """);
            st.execute("""
                    INSERT INTO expenses(trip_id,category,amount,created_by,created_at,updated_at)
                    VALUES(1,'FOOD',200,1,NOW(),NOW())
                    """);
            st.execute("""
                    INSERT INTO chat_messages(trip_id,user_id,sender_type,content,created_at)
                    VALUES(1,1,'USER','Потратил 200 рублей',NOW()),
                          (1,NULL,'AI','Расход из старой истории',NOW())
                    """);
        }
        assertEquals(15,flyway(schema).migrate().migrationsExecuted);
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            try(ResultSet rs=st.executeQuery("SELECT amount,source,chat_expense_proposal_id IS NULL FROM expenses")) {
                assertTrue(rs.next());assertEquals(200,rs.getInt(1));assertEquals("MANUAL",rs.getString(2));assertTrue(rs.getBoolean(3));
            }
            try(ResultSet rs=st.executeQuery("SELECT count(*) FROM chat_expense_proposals")) {
                assertTrue(rs.next());assertEquals(0,rs.getInt(1));
            }
            try(ResultSet rs=st.executeQuery("SELECT count(*) FROM chat_messages")) {
                assertTrue(rs.next());assertEquals(2,rs.getInt(1));
            }
        }
    }

    @Test
    void v33BackfillsOnlyUnchangedPublicationLocation() throws Exception {
        String schema="m_upgrade_v33";
        Flyway.configure().dataSource(postgres.getPostgresDatabase()).schemas(schema).createSchemas(true)
                .locations("classpath:db/migration").target(org.flywaydb.core.api.MigrationVersion.fromVersion("32"))
                .load().migrate();
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            st.execute("INSERT INTO users(email,password_hash,full_name,created_at,updated_at) VALUES('v33@test.example','hash','Owner',NOW(),NOW())");
            st.execute("""
                    INSERT INTO trips(owner_id,title,city,city_latitude,city_longitude,city_timezone,start_date,end_date,
                        budget,status,created_at,updated_at)
                    SELECT 1,'Trip','Казань',55.79,49.10,'Europe/Moscow','2027-05-10'::date,'2027-05-11'::date,
                           10000,'DRAFT',NOW(),NOW() FROM generate_series(1,3)
                    """);
            st.execute("""
                    INSERT INTO route_publications(id,source_trip_id,source_route_version,status,title,description,city,
                        city_key,search_text,duration_days,attraction_count,pace,season,group_kind,categories,itinerary,submitted_at)
                    SELECT ('00000000-0000-0000-0000-'||lpad(id::text,12,'0'))::uuid,id,version,'PENDING',
                        'Музеи','Описание','Казань','казань','музеи',2,1,'MODERATE','SPRING','SOLO',ARRAY['MUSEUMS'],'[]',NOW()
                    FROM trips
                    """);
            st.execute("UPDATE trips SET version=version+1 WHERE id=2");
            st.execute("UPDATE trips SET city='Самара' WHERE id=3");
        }
        assertEquals(10,flyway(schema).migrate().migrationsExecuted);
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()) {
            st.execute("SET search_path TO "+schema);
            try(ResultSet rs=st.executeQuery("SELECT source_trip_id,city_latitude,city_longitude,city_timezone FROM route_publications ORDER BY source_trip_id")) {
                assertTrue(rs.next());assertEquals(1,rs.getInt(1));
                assertEquals(0,new java.math.BigDecimal("55.79").compareTo(rs.getBigDecimal(2)));
                assertEquals("Europe/Moscow",rs.getString(4));
                for(int n=2;n<=3;n++) {
                    assertTrue(rs.next());assertEquals(n,rs.getInt(1));
                    assertNull(rs.getBigDecimal(2));assertNull(rs.getBigDecimal(3));assertNull(rs.getString(4));
                }
                assertFalse(rs.next());
            }
        }
    }

    @Test
    void v42UpgradeKeepsPreviousJobsAndOnlyBackfillsKnownOpeningSnapshots() throws Exception {
        String schema="m_upgrade_v42";
        Flyway.configure().dataSource(postgres.getPostgresDatabase()).schemas(schema).createSchemas(true)
                .locations("classpath:db/migration").target(org.flywaydb.core.api.MigrationVersion.fromVersion("41"))
                .load().migrate();
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()){
            st.execute("SET search_path TO "+schema);
            st.execute("INSERT INTO users(email,password_hash,full_name,created_at,updated_at) VALUES('v42@test.example','hash','Owner',NOW(),NOW())");
            st.execute("""
                    INSERT INTO trips(owner_id,title,city,city_latitude,city_longitude,city_timezone,start_date,end_date,
                        budget,status,created_at,updated_at)
                    VALUES(1,'Trip','Казань',55.79,49.10,'Europe/Moscow','2027-05-10','2027-05-11',
                        10000,'DRAFT',NOW(),NOW())
                    """);
            st.execute("INSERT INTO day_plans(trip_id,day_number,date,created_at,updated_at) VALUES(1,1,'2027-05-10',NOW(),NOW())");
            st.execute("""
                    INSERT INTO route_points(day_plan_id,type,name,order_index,source,cost_source,currency,created_at,updated_at,
                        dgis_id,latitude,longitude,start_time,end_time,catalog_verified_at,opening_hours_checked,opening_windows)
                    VALUES(1,'ATTRACTION','known',1,'AI','ESTIMATE','RUB',NOW(),NOW(),'known-id',55.79,49.10,'09:00','10:00',TIMESTAMP '2026-12-01 09:00:00',true,'{"date":"2027-05-10","intervals":[]}'),
                          (1,'ATTRACTION','unknown',2,'AI','ESTIMATE','RUB',NOW(),NOW(),'unknown-id',55.79,49.10,'11:00','12:00',TIMESTAMP '2026-12-01 09:00:00',false,NULL)
                    """);
            st.execute("""
                    INSERT INTO ai_generation_jobs(trip_id,status,request_payload,started_at,created_at)
                    VALUES(1,'RUNNING','old-payload',TIMESTAMP '2026-12-01 10:00:00',TIMESTAMP '2026-12-01 09:59:00'),
                          (1,'SUCCEEDED','old-done',TIMESTAMP '2026-11-01 10:00:00',TIMESTAMP '2026-11-01 09:59:00')
                    """);
        }
        assertEquals(1,flyway(schema).migrate().migrationsExecuted);
        try(Connection c=postgres.getPostgresDatabase().getConnection();Statement st=c.createStatement()){
            st.execute("SET search_path TO "+schema);
            try(ResultSet rs=st.executeQuery("SELECT name,opening_hours_verified_at=catalog_verified_at,opening_hours_verified_at IS NULL FROM route_points ORDER BY order_index")){
                assertTrue(rs.next());assertEquals("known",rs.getString(1));assertTrue(rs.getBoolean(2));
                assertTrue(rs.next());assertEquals("unknown",rs.getString(1));assertTrue(rs.getBoolean(3));
            }
            try(ResultSet rs=st.executeQuery("SELECT status,attempt_count,request_payload,lease_expires_at FROM ai_generation_jobs ORDER BY id")){
                assertTrue(rs.next());assertEquals("RUNNING",rs.getString(1));assertEquals(1,rs.getInt(2));
                assertEquals("old-payload",rs.getString(3));assertEquals(java.time.LocalDateTime.of(2026,12,1,10,10),
                        rs.getObject(4,java.time.LocalDateTime.class));
                assertTrue(rs.next());assertEquals("SUCCEEDED",rs.getString(1));assertEquals(1,rs.getInt(2));
                assertEquals("old-done",rs.getString(3));assertNull(rs.getObject(4));
            }
        }
    }

    @Test
    void allMigrationsApplyOnFreshDatabase() {
        Flyway flyway = flyway("m_test_fresh");
        var result = flyway.migrate();
        assertEquals(42, result.migrationsExecuted,
                "Все 42 миграции должны примениться на чистой базе (V1…V42)");

        // Повторный запуск ничего не применяет (идемпотентность применения)
        var rerun = flyway.migrate();
        assertEquals(0, rerun.migrationsExecuted,
                "Повторный запуск миграций не должен ничего менять");
    }

    @Test
    void schemaContainsExpectedTablesAndConstraints() throws Exception {
        flyway("m_test_tables").migrate();
        Set<String> tables = tables();
        for (String expected : new String[]{
                "users", "refresh_tokens", "trips", "day_plans", "route_points",
                "budget_snapshots", "chat_messages", "ai_generation_jobs", "shared_links",
                "export_files", "day_weather", "packing_items", "weather_advices",
                "trip_members", "invitations", "expenses", "usage_counters",
                "idempotency_records", "app_settings", "app_settings_history",
                "service_switches", "audit_events", "provider_usage", "provider_budget_thresholds", "auth_attempts", "captcha_uses", "email_verifications", "account_restrictions", "password_resets", "weather_rebuild_previews", "weather_monitors", "legacy_route_prices", "budget_category_limits", "chat_expense_proposals", "budget_optimization_previews", "traveler_profiles", "trip_group_interests", "trip_route_notifications", "route_publications", "route_publication_favorites", "route_publication_ratings", "trip_publication_templates", "route_publication_reports", "account_deletion_journal", "account_erasure_files", "planner_profiles", "trip_preparations"}) {
            assertTrue(tables.contains(expected), "Отсутствует таблица " + expected);
        }
    }

    @Test
    void tripPaceAndBudgetConstraintsWork() throws Exception {
        flyway("m_test_constraints").migrate();
        try (Connection c = postgres.getPostgresDatabase().getConnection();
             Statement st = c.createStatement()) {
            st.execute("SET search_path TO m_test_constraints");
            st.execute("INSERT INTO users (email, password_hash, full_name, created_at, updated_at) " +
                    "VALUES ('a@b.ru', 'x', 'A', NOW(), NOW())");
            st.execute("INSERT INTO trips (owner_id, title, city, city_latitude, city_longitude, city_timezone, " +
                    "start_date, end_date, budget, people_count, status, created_at, updated_at, version) " +
                    "VALUES (1, 'Тест', 'Казань', 55.79, 49.10, 'Europe/Moscow', '2027-05-10', '2027-05-12', " +
                    "1000, 2, 'DRAFT', NOW(), NOW(), 0)");

            // pace = MODERATE по умолчанию, currency = RUB
            try (ResultSet rs = st.executeQuery("SELECT pace, currency, adults_count, children_count FROM trips WHERE id = 1")) {
                assertTrue(rs.next());
                assertEquals("MODERATE", rs.getString("pace"));
                assertEquals("RUB", rs.getString("currency"));
                assertEquals(1, rs.getInt("adults_count"));
                assertEquals(0, rs.getInt("children_count"));
            }

            // Недопустимый темп отклоняется ограничением
            try {
                st.execute("UPDATE trips SET pace = 'ULTRA' WHERE id = 1");
                throw new AssertionError("CHECK chk_trips_pace должен отклонить недопустимый темп");
            } catch (Exception expected) {
                // ожидаемое поведение
            }

            // Счётчик квот: вставка дубликата ключа отклоняется
            st.execute("INSERT INTO usage_counters (scope, subject_id, period_type, period_start, metric, value, updated_at) " +
                    "VALUES ('USER', 1, 'DAY', '2027-01-10', 'FULL_GENERATION', 1, NOW())");
            try {
                st.execute("INSERT INTO usage_counters (scope, subject_id, period_type, period_start, metric, value, updated_at) " +
                        "VALUES ('USER', 1, 'DAY', '2027-01-10', 'FULL_GENERATION', 1, NOW())");
                throw new AssertionError("Первичный ключ usage_counters должен отклонить дубликат");
            } catch (Exception expected) {
                // ожидаемое поведение
            }
        }
    }

    private Set<String> tables() throws Exception {
        Set<String> names = new LinkedHashSet<>();
        try (Connection c = postgres.getPostgresDatabase().getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT table_name FROM information_schema.tables WHERE table_schema = 'm_test_tables'")) {
            while (rs.next()) {
                names.add(rs.getString(1));
            }
        }
        return names;
    }

    @Test
    void v21UpgradeRevokesExposedSessionsAndAllowsSeveralParticipants() throws Exception {
        String schema = "m_upgrade_v21";
        Flyway.configure().dataSource(postgres.getPostgresDatabase()).schemas(schema).createSchemas(true)
                .locations("classpath:db/migration").target(org.flywaydb.core.api.MigrationVersion.fromVersion("20"))
                .load().migrate();
        try (Connection c = postgres.getPostgresDatabase().getConnection(); Statement st = c.createStatement()) {
            st.execute("SET search_path TO " + schema);
            st.execute("""
                    INSERT INTO users(email,password_hash,full_name,created_at,updated_at)
                    VALUES ('owner@test.example','hash','Owner',NOW(),NOW()),
                           ('member@test.example','hash','Member',NOW(),NOW()),
                           ('second@test.example','hash','Second',NOW(),NOW())
                    """);
            st.execute("""
                    INSERT INTO trips(owner_id,title,city,city_latitude,city_longitude,city_timezone,
                        start_date,end_date,budget,status,created_at,updated_at)
                    VALUES (1,'Trip','Казань',55.79,49.10,'Europe/Moscow','2027-05-10','2027-05-11',
                        10000,'DRAFT',NOW(),NOW())
                    """);
            st.execute("INSERT INTO day_plans(trip_id,day_number,date,created_at,updated_at) VALUES(1,1,'2027-05-10',NOW(),NOW())");
            st.execute("""
                    INSERT INTO route_points(day_plan_id,type,name,order_index,source,cost_source,currency,created_at,updated_at)
                    VALUES(1,'ATTRACTION','Старая точка',1,'AI','ESTIMATE','RUB',NOW(),NOW()),
                          (1,'ATTRACTION','Ранее изменённая точка',2,'AI','ESTIMATE','RUB',NOW(),NOW())
                    """);
            st.execute("UPDATE route_points SET version=1 WHERE order_index=2");
            st.execute("INSERT INTO trip_members(trip_id,user_id,role,created_at,created_by) VALUES(1,2,'PARTICIPANT',NOW(),1)");
            st.execute("""
                    INSERT INTO refresh_tokens(user_id,token_hash,expires_at,created_at,family_id,family_expires_at)
                    VALUES (1,repeat('a',64),NOW()+interval '1 day',NOW(),gen_random_uuid(),NOW()+interval '2 days')
                    """);
        }
        assertEquals(22, flyway(schema).migrate().migrationsExecuted);
        try (Connection c = postgres.getPostgresDatabase().getConnection(); Statement st = c.createStatement()) {
            st.execute("SET search_path TO " + schema);
            try (ResultSet rs = st.executeQuery("SELECT revoked FROM refresh_tokens WHERE user_id=1")) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
            }
            try (ResultSet rs = st.executeQuery("SELECT dgis_id IS NULL, catalog_verified_at IS NULL FROM route_points WHERE id=1")) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                assertTrue(rs.getBoolean(2));
            }
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
                    () -> st.execute("UPDATE route_points SET dgis_id='fake' WHERE id=1"));
            try (ResultSet rs = st.executeQuery("""
                    SELECT required_place, visited, opening_hours_checked, pinned, manual_transport, exposure FROM route_points WHERE id=1
                    """)) {
                assertTrue(rs.next());
                assertFalse(rs.getBoolean(1));
                assertFalse(rs.getBoolean(2));
                assertFalse(rs.getBoolean(3));
                assertFalse(rs.getBoolean(4));
                assertFalse(rs.getBoolean(5));
                assertEquals("UNKNOWN",rs.getString(6));
            }
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
                    () -> st.execute("UPDATE route_points SET visited=TRUE WHERE id=1"));
            try (ResultSet rs = st.executeQuery("SELECT pinned,manual_transport FROM route_points WHERE order_index=2")) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                assertTrue(rs.getBoolean(2));
            }
            st.execute("INSERT INTO trip_members(trip_id,user_id,role,created_at,created_by) VALUES(1,3,'PARTICIPANT',NOW(),1)");
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM trip_members WHERE trip_id=1 AND role='PARTICIPANT'")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
        }
    }

    @Test
    void unknownPriceHasNoDatabaseDefault() throws Exception {
        flyway("m_test_cost").migrate();
        try (Connection c = postgres.getPostgresDatabase().getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT is_nullable, column_default IS NULL FROM information_schema.columns "
                     + "WHERE table_schema='m_test_cost' AND table_name='route_points' AND column_name='cost_estimate'")) {
            assertTrue(rs.next());
            assertEquals("YES", rs.getString(1));
            assertTrue(rs.getBoolean(2));
        }
    }

    private Configuration validatedSchema(String schema) {
        flyway(schema).migrate();
        Configuration config = new Configuration();
        config.getProperties().put("hibernate.connection.datasource", postgres.getPostgresDatabase());
        config.setProperty("hibernate.default_schema", schema);
        config.setProperty("hibernate.hbm2ddl.auto", "validate");
        return config;
    }

    @Test
    void hibernateValidatesAllEntitiesAfterFlyway() throws ClassNotFoundException {
        Configuration config = validatedSchema("m_test_entities");
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        var entities = scanner.findCandidateComponents("ru.shturmanai.entity");
        assertTrue(entities.size() >= 22, "Проверка должна включать все 22 исходные сущности");
        for (var entity : entities) {
            config.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
        }
        try (var factory = config.buildSessionFactory()) {
            assertEquals(entities.size(), factory.getMetamodel().getEntities().size());
        }
    }

    @Test
    void usageCounterStoresEnumNamesAndLoadsByCompositeKey() throws Exception {
        Configuration config = validatedSchema("m_test_counter");
        config.addAnnotatedClass(UsageCounter.class);
        var date = LocalDate.of(2027, 1, 10);
        var scope = UsageCounter.Scope.USER;
        var period = UsageCounter.PeriodType.DAY;
        var key = new UsageCounter.Pk(scope, 42L, period, date, "TEST");
        try (var factory = config.buildSessionFactory()) {
            factory.inTransaction(session -> {
                session.persist(new UsageCounter(scope, 42L, period, date, "TEST", 2));
            });
            try (Connection c = postgres.getPostgresDatabase().getConnection();
                 Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT scope, period_type FROM m_test_counter.usage_counters")) {
                assertTrue(rs.next());
                assertEquals("USER", rs.getString(1));
                assertEquals("DAY", rs.getString(2));
            }
            try (var session = factory.openSession()) {
                assertEquals(2, session.find(UsageCounter.class, key).getValue());
            }
        }
    }
}
