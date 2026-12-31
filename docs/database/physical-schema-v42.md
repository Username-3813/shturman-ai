# Физическая модель PostgreSQL — V42

Снимок каталога БД после применения миграций V1–V42 на пустой тестовой PostgreSQL. Только метаданные public, без записей пользователей. Включена служебная таблица Flyway.

## account_deletion_journal

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| account_identity | uuid | Да | — |
| account_id | bigint | Да | — |
| event_id | uuid | Да | — |
| deleted_at | timestamp with time zone | Да | — |

**Ограничения**

- account_deletion_journal_account_id_check: CHECK (account_id > 0)
- account_deletion_journal_event_id_key: UNIQUE (event_id)
- account_deletion_journal_pkey: PRIMARY KEY (account_identity)

**Индексы**

- CREATE UNIQUE INDEX account_deletion_journal_event_id_key ON public.account_deletion_journal USING btree (event_id)
- CREATE UNIQUE INDEX account_deletion_journal_pkey ON public.account_deletion_journal USING btree (account_identity)
- CREATE INDEX idx_account_deletion_id ON public.account_deletion_journal USING btree (account_id)

## account_erasure_files

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| export_id | bigint | Да | — |

**Ограничения**

- account_erasure_files_export_id_check: CHECK (export_id > 0)
- account_erasure_files_pkey: PRIMARY KEY (trip_id, export_id)
- account_erasure_files_trip_id_check: CHECK (trip_id > 0)

**Индексы**

- CREATE UNIQUE INDEX account_erasure_files_pkey ON public.account_erasure_files USING btree (trip_id, export_id)

## account_restrictions

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| restriction_id | uuid | Да | — |
| state | character varying(24) | Да | — |
| reason | character varying(500) | Да | — |
| expires_at | timestamp with time zone | Нет | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |

**Ограничения**

- account_restrictions_pkey: PRIMARY KEY (user_id)
- account_restrictions_restriction_id_key: UNIQUE (restriction_id)
- account_restrictions_state_check: CHECK (state::text = ANY (ARRAY['CHALLENGE_REQUIRED'::character varying, 'BLOCKED'::character varying]::text[]))
- account_restrictions_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX account_restrictions_pkey ON public.account_restrictions USING btree (user_id)
- CREATE UNIQUE INDEX account_restrictions_restriction_id_key ON public.account_restrictions USING btree (restriction_id)

## ai_generation_jobs

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('ai_generation_jobs_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| status | character varying(20) | Да | — |
| request_payload | text | Нет | — |
| response_payload | text | Нет | — |
| error_message | text | Нет | — |
| started_at | timestamp without time zone | Нет | — |
| finished_at | timestamp without time zone | Нет | — |
| created_at | timestamp without time zone | Да | — |
| warnings | text | Нет | — |
| job_type | character varying(20) | Да | 'FULL'::character varying |
| selection_mode | character varying(20) | Нет | — |
| expected_route_version | bigint | Нет | — |
| correlation_id | character varying(64) | Нет | — |
| reserved_quota_day | date | Нет | — |
| reserved_quota_user_id | bigint | Нет | — |
| planner_profile_version | bigint | Нет | — |
| attempt_count | integer | Да | 0 |
| lease_expires_at | timestamp without time zone | Нет | — |
| next_attempt_at | timestamp without time zone | Нет | — |

**Ограничения**

- ai_generation_jobs_pkey: PRIMARY KEY (id)
- ai_generation_jobs_planner_profile_version_fkey: FOREIGN KEY (planner_profile_version) REFERENCES planner_profiles(version)
- chk_ai_job_attempt_count: CHECK (attempt_count >= 0)
- chk_ai_jobs_job_type: CHECK (job_type::text = ANY (ARRAY['FULL'::character varying, 'PARTIAL'::character varying]::text[]))
- chk_ai_jobs_quota_reservation: CHECK (reserved_quota_day IS NULL AND reserved_quota_user_id IS NULL OR reserved_quota_day IS NOT NULL AND reserved_quota_user_id IS NOT NULL AND (status::text = ANY (ARRAY['PENDING'::character varying, 'RUNNING'::character varying]::text[])) AND job_type::text = 'FULL'::text)
- chk_ai_jobs_selection_mode: CHECK (selection_mode IS NULL OR (selection_mode::text = ANY (ARRAY['AI'::character varying, 'SERVER_RULES'::character varying]::text[])))
- fk_ai_jobs_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX ai_generation_jobs_pkey ON public.ai_generation_jobs USING btree (id)
- CREATE INDEX idx_ai_job_lease ON public.ai_generation_jobs USING btree (lease_expires_at) WHERE ((status)::text = 'RUNNING'::text)
- CREATE INDEX idx_ai_job_retry ON public.ai_generation_jobs USING btree (next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text)
- CREATE INDEX idx_ai_jobs_queue_pending ON public.ai_generation_jobs USING btree (created_at, id) WHERE ((status)::text = 'PENDING'::text)
- CREATE INDEX idx_ai_jobs_result_reservation ON public.ai_generation_jobs USING btree (reserved_quota_user_id, reserved_quota_day) WHERE (reserved_quota_day IS NOT NULL)
- CREATE INDEX idx_ai_jobs_running ON public.ai_generation_jobs USING btree (started_at, id) WHERE ((status)::text = 'RUNNING'::text)
- CREATE INDEX idx_ai_jobs_trip_status ON public.ai_generation_jobs USING btree (trip_id, status)
- CREATE INDEX idx_ops_jobs_created ON public.ai_generation_jobs USING btree (created_at)
- CREATE INDEX idx_ops_jobs_finished ON public.ai_generation_jobs USING btree (finished_at) WHERE (finished_at IS NOT NULL)

## app_settings

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| key | character varying(100) | Да | — |
| value | text | Да | — |
| value_type | character varying(10) | Да | 'STRING'::character varying |
| version | bigint | Да | 1 |
| updated_by | bigint | Нет | — |
| updated_at | timestamp without time zone | Да | — |
| reason | character varying(500) | Нет | — |

**Ограничения**

- app_settings_pkey: PRIMARY KEY (key)
- chk_app_settings_type: CHECK (value_type::text = ANY (ARRAY['STRING'::character varying, 'INT'::character varying, 'DECIMAL'::character varying, 'BOOL'::character varying]::text[]))
- fk_app_settings_user: FOREIGN KEY (updated_by) REFERENCES users(id)

**Индексы**

- CREATE UNIQUE INDEX app_settings_pkey ON public.app_settings USING btree (key)

## app_settings_history

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('app_settings_history_id_seq'::regclass) |
| key | character varying(100) | Да | — |
| old_value | text | Нет | — |
| new_value | text | Да | — |
| version | bigint | Да | — |
| changed_by | bigint | Нет | — |
| changed_at | timestamp without time zone | Да | — |
| reason | character varying(500) | Нет | — |

**Ограничения**

- app_settings_history_pkey: PRIMARY KEY (id)
- fk_app_settings_history_user: FOREIGN KEY (changed_by) REFERENCES users(id)

**Индексы**

- CREATE UNIQUE INDEX app_settings_history_pkey ON public.app_settings_history USING btree (id)
- CREATE INDEX idx_app_settings_history_key ON public.app_settings_history USING btree (key)
- CREATE INDEX idx_ops_settings_history_version ON public.app_settings_history USING btree (key, version DESC, id DESC)

## audit_events

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('audit_events_id_seq'::regclass) |
| actor_id | bigint | Нет | — |
| actor_type | character varying(20) | Да | 'USER'::character varying |
| event_type | character varying(60) | Да | — |
| entity_type | character varying(40) | Да | — |
| entity_id | character varying(100) | Да | — |
| correlation_id | character varying(64) | Нет | — |
| metadata | text | Нет | — |
| created_at | timestamp without time zone | Да | — |

**Ограничения**

- audit_events_pkey: PRIMARY KEY (id)
- chk_audit_actor_type: CHECK (actor_type::text = ANY (ARRAY['USER'::character varying, 'OPS'::character varying, 'SYSTEM'::character varying]::text[]))

**Индексы**

- CREATE UNIQUE INDEX audit_events_pkey ON public.audit_events USING btree (id)
- CREATE INDEX idx_audit_created ON public.audit_events USING btree (created_at)
- CREATE INDEX idx_audit_entity ON public.audit_events USING btree (entity_type, entity_id)

## auth_attempts

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('auth_attempts_id_seq'::regclass) |
| metric | character varying(50) | Да | — |
| subject_hash | character varying(64) | Да | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |

**Ограничения**

- auth_attempts_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE UNIQUE INDEX auth_attempts_pkey ON public.auth_attempts USING btree (id)
- CREATE INDEX idx_auth_attempts_expiry ON public.auth_attempts USING btree (created_at)
- CREATE INDEX idx_auth_attempts_window ON public.auth_attempts USING btree (metric, subject_hash, created_at)

## budget_category_limits

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| category | character varying(20) | Да | — |
| amount | numeric(12,2) | Да | — |

**Ограничения**

- budget_category_limits_amount_check: CHECK (amount >= 0::numeric)
- budget_category_limits_category_check: CHECK (category::text = ANY (ARRAY['FOOD'::character varying, 'TICKETS'::character varying, 'TRANSPORT'::character varying, 'ENTERTAINMENT'::character varying, 'OTHER'::character varying]::text[]))
- budget_category_limits_pkey: PRIMARY KEY (trip_id, category)
- budget_category_limits_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX budget_category_limits_pkey ON public.budget_category_limits USING btree (trip_id, category)

## budget_optimization_previews

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| preview_id | uuid | Да | — |
| route_version | bigint | Да | — |
| budget_revision | character varying(64) | Да | — |
| state | character varying(16) | Да | — |
| created_at | timestamp with time zone | Да | — |
| expires_at | timestamp with time zone | Да | — |
| payload | text | Да | — |
| handled_at | timestamp with time zone | Нет | — |
| applied_route_version | bigint | Нет | — |

**Ограничения**

- budget_optimization_previews_check: CHECK (expires_at > created_at)
- budget_optimization_previews_check1: CHECK ((state::text = 'READY'::text) = (handled_at IS NULL))
- budget_optimization_previews_check2: CHECK ((state::text = 'APPLIED'::text) = (applied_route_version IS NOT NULL))
- budget_optimization_previews_check3: CHECK (applied_route_version IS NULL OR applied_route_version > route_version)
- budget_optimization_previews_pkey: PRIMARY KEY (trip_id)
- budget_optimization_previews_preview_id_key: UNIQUE (preview_id)
- budget_optimization_previews_state_check: CHECK (state::text = ANY (ARRAY['READY'::character varying, 'APPLIED'::character varying, 'REJECTED'::character varying]::text[]))
- budget_optimization_previews_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX budget_optimization_previews_pkey ON public.budget_optimization_previews USING btree (trip_id)
- CREATE UNIQUE INDEX budget_optimization_previews_preview_id_key ON public.budget_optimization_previews USING btree (preview_id)

## budget_snapshots

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('budget_snapshots_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| total_budget | numeric(12,2) | Да | — |
| planned_expenses | numeric(24,2) | Да | — |
| remaining | numeric(24,2) | Да | — |
| calculated_at | timestamp without time zone | Да | — |
| details | text | Нет | — |

**Ограничения**

- budget_snapshots_pkey: PRIMARY KEY (id)
- fk_budget_snapshots_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX budget_snapshots_pkey ON public.budget_snapshots USING btree (id)

## captcha_uses

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| token_hash | character varying(64) | Да | — |
| action | character varying(24) | Да | — |
| status | character varying(16) | Да | 'SENT'::character varying |
| verified_at | timestamp with time zone | Нет | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |

**Ограничения**

- captcha_uses_action_check: CHECK (action::text = ANY (ARRAY['REGISTER'::character varying, 'RISK_CHECK'::character varying, 'PASSWORD_RESET'::character varying]::text[]))
- captcha_uses_pkey: PRIMARY KEY (token_hash)
- captcha_uses_status_check: CHECK (status::text = ANY (ARRAY['SENT'::character varying, 'VERIFIED'::character varying, 'CONSUMED'::character varying]::text[]))

**Индексы**

- CREATE UNIQUE INDEX captcha_uses_pkey ON public.captcha_uses USING btree (token_hash)

## chat_expense_proposals

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('chat_expense_proposals_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| source_message_id | bigint | Да | — |
| assistant_message_id | bigint | Да | — |
| amount | numeric(12,2) | Да | — |
| category | character varying(20) | Да | — |
| currency | character(3) | Да | 'RUB'::bpchar |
| day_plan_id | bigint | Нет | — |
| day_date | date | Нет | — |
| note | character varying(500) | Да | — |
| status | character varying(16) | Да | 'PENDING'::character varying |
| created_at | timestamp without time zone | Да | — |
| expires_at | timestamp without time zone | Да | — |
| handled_at | timestamp without time zone | Нет | — |
| applied_expense_id | bigint | Нет | — |

**Ограничения**

- chat_expense_proposals_amount_check: CHECK (amount > 0::numeric)
- chat_expense_proposals_applied_expense_id_key: UNIQUE (applied_expense_id)
- chat_expense_proposals_assistant_message_id_key: UNIQUE (assistant_message_id)
- chat_expense_proposals_category_check: CHECK (category::text = ANY (ARRAY['FOOD'::character varying, 'TICKETS'::character varying, 'TRANSPORT'::character varying, 'ENTERTAINMENT'::character varying, 'OTHER'::character varying]::text[]))
- chat_expense_proposals_currency_check: CHECK (currency = 'RUB'::bpchar)
- chat_expense_proposals_pkey: PRIMARY KEY (id)
- chat_expense_proposals_source_message_id_key: UNIQUE (source_message_id)
- chat_expense_proposals_status_check: CHECK (status::text = ANY (ARRAY['PENDING'::character varying, 'APPLIED'::character varying, 'REJECTED'::character varying]::text[]))
- chat_expense_proposals_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- chk_chat_expense_day: CHECK ((day_plan_id IS NULL) = (day_date IS NULL))
- chk_chat_expense_distinct_messages: CHECK (source_message_id <> assistant_message_id)
- chk_chat_expense_duration: CHECK (expires_at > created_at)
- chk_chat_expense_receipt: CHECK (status::text = 'PENDING'::text AND handled_at IS NULL AND applied_expense_id IS NULL OR status::text = 'APPLIED'::text AND handled_at IS NOT NULL AND applied_expense_id IS NOT NULL OR status::text = 'REJECTED'::text AND handled_at IS NOT NULL AND applied_expense_id IS NULL)
- fk_chat_expense_assistant: FOREIGN KEY (trip_id, assistant_message_id) REFERENCES chat_messages(trip_id, id) ON DELETE CASCADE
- fk_chat_expense_source: FOREIGN KEY (trip_id, source_message_id) REFERENCES chat_messages(trip_id, id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX chat_expense_proposals_applied_expense_id_key ON public.chat_expense_proposals USING btree (applied_expense_id)
- CREATE UNIQUE INDEX chat_expense_proposals_assistant_message_id_key ON public.chat_expense_proposals USING btree (assistant_message_id)
- CREATE UNIQUE INDEX chat_expense_proposals_pkey ON public.chat_expense_proposals USING btree (id)
- CREATE UNIQUE INDEX chat_expense_proposals_source_message_id_key ON public.chat_expense_proposals USING btree (source_message_id)
- CREATE INDEX idx_chat_expense_proposals_trip ON public.chat_expense_proposals USING btree (trip_id)

## chat_messages

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('chat_messages_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| day_plan_id | bigint | Нет | — |
| user_id | bigint | Нет | — |
| sender_type | character varying(20) | Да | — |
| content | text | Да | — |
| metadata | text | Нет | — |
| created_at | timestamp without time zone | Да | — |

**Ограничения**

- chat_messages_pkey: PRIMARY KEY (id)
- fk_chat_messages_day: FOREIGN KEY (day_plan_id) REFERENCES day_plans(id) ON DELETE SET NULL
- fk_chat_messages_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_chat_messages_user: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL
- uq_chat_messages_trip_message: UNIQUE (trip_id, id)

**Индексы**

- CREATE UNIQUE INDEX chat_messages_pkey ON public.chat_messages USING btree (id)
- CREATE INDEX idx_chat_messages_trip_created ON public.chat_messages USING btree (trip_id, created_at)
- CREATE INDEX idx_ops_chat_created ON public.chat_messages USING btree (created_at)
- CREATE UNIQUE INDEX uq_chat_messages_trip_message ON public.chat_messages USING btree (trip_id, id)

## day_plans

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('day_plans_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| day_number | integer | Да | — |
| date | date | Да | — |
| title | character varying(255) | Нет | — |
| summary | text | Нет | — |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |
| version | bigint | Да | 0 |

**Ограничения**

- day_plans_pkey: PRIMARY KEY (id)
- fk_day_plans_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- uk_day_plans_trip_day: UNIQUE (trip_id, day_number)

**Индексы**

- CREATE UNIQUE INDEX day_plans_pkey ON public.day_plans USING btree (id)
- CREATE UNIQUE INDEX uk_day_plans_trip_day ON public.day_plans USING btree (trip_id, day_number)

## day_weather

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('day_weather_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| date | date | Да | — |
| temperature_min | numeric(5,1) | Нет | — |
| temperature_max | numeric(5,1) | Нет | — |
| precipitation_mm | numeric(6,1) | Нет | — |
| precipitation_prob | integer | Нет | — |
| wind_speed_max | numeric(5,1) | Нет | — |
| weather_code | integer | Нет | — |
| description | character varying(100) | Нет | — |
| source | character varying(20) | Да | — |
| captured_at | timestamp without time zone | Да | — |

**Ограничения**

- day_weather_pkey: PRIMARY KEY (id)
- fk_day_weather_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- uk_day_weather_trip_date: UNIQUE (trip_id, date)

**Индексы**

- CREATE UNIQUE INDEX day_weather_pkey ON public.day_weather USING btree (id)
- CREATE INDEX idx_day_weather_trip ON public.day_weather USING btree (trip_id)
- CREATE UNIQUE INDEX uk_day_weather_trip_date ON public.day_weather USING btree (trip_id, date)

## email_verifications

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| token_hash | character varying(64) | Да | — |
| created_at | timestamp with time zone | Да | — |
| expires_at | timestamp with time zone | Да | — |

**Ограничения**

- email_verifications_pkey: PRIMARY KEY (user_id)
- email_verifications_token_hash_key: UNIQUE (token_hash)
- email_verifications_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX email_verifications_pkey ON public.email_verifications USING btree (user_id)
- CREATE UNIQUE INDEX email_verifications_token_hash_key ON public.email_verifications USING btree (token_hash)

## expenses

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('expenses_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| day_plan_id | bigint | Нет | — |
| category | character varying(20) | Да | — |
| amount | numeric(12,2) | Да | — |
| currency | character(3) | Да | 'RUB'::bpchar |
| note | character varying(500) | Нет | — |
| source | character varying(20) | Да | 'MANUAL'::character varying |
| created_by | bigint | Нет | — |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |
| route_point_id | bigint | Нет | — |
| article_kind | character varying(16) | Нет | — |
| settles_article | boolean | Да | false |
| chat_expense_proposal_id | bigint | Нет | — |

**Ограничения**

- chk_expenses_amount: CHECK (amount > 0::numeric)
- chk_expenses_category: CHECK (category::text = ANY (ARRAY['FOOD'::character varying, 'TICKETS'::character varying, 'TRANSPORT'::character varying, 'ENTERTAINMENT'::character varying, 'OTHER'::character varying]::text[]))
- chk_expenses_chat_proposal: CHECK (chat_expense_proposal_id IS NULL OR source::text = 'CHAT'::text)
- chk_expenses_link: CHECK (route_point_id IS NULL OR article_kind IS NOT NULL)
- chk_expenses_source: CHECK (source::text = ANY (ARRAY['MANUAL'::character varying, 'CHAT'::character varying]::text[]))
- expenses_article_kind_check: CHECK (article_kind::text = ANY (ARRAY['VISIT'::character varying, 'TRANSPORT'::character varying]::text[]))
- expenses_chat_expense_proposal_id_fkey: FOREIGN KEY (chat_expense_proposal_id) REFERENCES chat_expense_proposals(id) ON DELETE SET NULL
- expenses_chat_expense_proposal_id_key: UNIQUE (chat_expense_proposal_id)
- expenses_pkey: PRIMARY KEY (id)
- expenses_route_point_id_fkey: FOREIGN KEY (route_point_id) REFERENCES route_points(id) ON DELETE SET NULL
- fk_expenses_day: FOREIGN KEY (day_plan_id) REFERENCES day_plans(id) ON DELETE SET NULL
- fk_expenses_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_expenses_user: FOREIGN KEY (created_by) REFERENCES users(id)

**Индексы**

- CREATE UNIQUE INDEX expenses_chat_expense_proposal_id_key ON public.expenses USING btree (chat_expense_proposal_id)
- CREATE UNIQUE INDEX expenses_pkey ON public.expenses USING btree (id)
- CREATE INDEX idx_expenses_point ON public.expenses USING btree (route_point_id) WHERE (route_point_id IS NOT NULL)
- CREATE INDEX idx_expenses_trip ON public.expenses USING btree (trip_id)
- CREATE INDEX idx_ops_expenses_created ON public.expenses USING btree (created_at)

## export_files

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('export_files_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| type | character varying(20) | Да | 'PDF'::character varying |
| file_path | character varying(500) | Нет | — |
| status | character varying(20) | Да | — |
| created_by | bigint | Да | — |
| created_at | timestamp without time zone | Да | — |

**Ограничения**

- export_files_pkey: PRIMARY KEY (id)
- fk_export_files_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_export_files_user: FOREIGN KEY (created_by) REFERENCES users(id)

**Индексы**

- CREATE UNIQUE INDEX export_files_pkey ON public.export_files USING btree (id)

## flyway_schema_history

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| installed_rank | integer | Да | — |
| version | character varying(50) | Нет | — |
| description | character varying(200) | Да | — |
| type | character varying(20) | Да | — |
| script | character varying(1000) | Да | — |
| checksum | integer | Нет | — |
| installed_by | character varying(100) | Да | — |
| installed_on | timestamp without time zone | Да | now() |
| execution_time | integer | Да | — |
| success | boolean | Да | — |

**Ограничения**

- flyway_schema_history_pk: PRIMARY KEY (installed_rank)

**Индексы**

- CREATE UNIQUE INDEX flyway_schema_history_pk ON public.flyway_schema_history USING btree (installed_rank)
- CREATE INDEX flyway_schema_history_s_idx ON public.flyway_schema_history USING btree (success)

## idempotency_records

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('idempotency_records_id_seq'::regclass) |
| user_id | bigint | Да | — |
| endpoint | character varying(200) | Да | — |
| idempotency_key | character varying(64) | Да | — |
| request_hash | character varying(64) | Да | — |
| status_code | integer | Да | — |
| response_body | text | Нет | — |
| created_at | timestamp without time zone | Да | — |
| expires_at | timestamp without time zone | Да | — |

**Ограничения**

- idempotency_records_pkey: PRIMARY KEY (id)
- uk_idempotency: UNIQUE (user_id, endpoint, idempotency_key)

**Индексы**

- CREATE UNIQUE INDEX idempotency_records_pkey ON public.idempotency_records USING btree (id)
- CREATE INDEX idx_idempotency_expires ON public.idempotency_records USING btree (expires_at)
- CREATE UNIQUE INDEX uk_idempotency ON public.idempotency_records USING btree (user_id, endpoint, idempotency_key)

## invitations

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('invitations_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| token_hash | character varying(64) | Да | — |
| created_by | bigint | Да | — |
| created_at | timestamp without time zone | Да | — |
| expires_at | timestamp without time zone | Да | — |
| used_at | timestamp without time zone | Нет | — |
| used_by | bigint | Нет | — |
| revoked_at | timestamp without time zone | Нет | — |

**Ограничения**

- fk_invitations_creator: FOREIGN KEY (created_by) REFERENCES users(id)
- fk_invitations_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_invitations_used_by: FOREIGN KEY (used_by) REFERENCES users(id)
- invitations_pkey: PRIMARY KEY (id)
- uk_invitations_token: UNIQUE (token_hash)

**Индексы**

- CREATE INDEX idx_invitations_trip ON public.invitations USING btree (trip_id)
- CREATE UNIQUE INDEX invitations_pkey ON public.invitations USING btree (id)
- CREATE UNIQUE INDEX uk_invitations_token ON public.invitations USING btree (token_hash)

## legacy_route_prices

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| point_id | bigint | Да | — |
| visit_amount | numeric(12,2) | Нет | — |
| visit_source | character varying(20) | Нет | — |
| transport_amount | numeric(12,2) | Нет | — |
| transport_source | character varying(20) | Нет | — |

**Ограничения**

- legacy_route_prices_pkey: PRIMARY KEY (point_id)
- legacy_route_prices_point_id_fkey: FOREIGN KEY (point_id) REFERENCES route_points(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX legacy_route_prices_pkey ON public.legacy_route_prices USING btree (point_id)

## packing_items

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('packing_items_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| name | character varying(255) | Да | — |
| category | character varying(20) | Да | 'OTHER'::character varying |
| quantity | integer | Да | 1 |
| packed | boolean | Да | false |
| source | character varying(20) | Да | 'USER'::character varying |
| note | character varying(500) | Нет | — |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |

**Ограничения**

- fk_packing_items_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- packing_items_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE INDEX idx_packing_items_trip ON public.packing_items USING btree (trip_id)
- CREATE UNIQUE INDEX packing_items_pkey ON public.packing_items USING btree (id)

## password_resets

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| token_hash | character varying(64) | Да | — |
| auth_version | bigint | Да | — |
| created_at | timestamp with time zone | Да | — |
| expires_at | timestamp with time zone | Да | — |

**Ограничения**

- password_resets_pkey: PRIMARY KEY (user_id)
- password_resets_token_hash_key: UNIQUE (token_hash)
- password_resets_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX password_resets_pkey ON public.password_resets USING btree (user_id)
- CREATE UNIQUE INDEX password_resets_token_hash_key ON public.password_resets USING btree (token_hash)

## planner_profiles

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| version | bigint | Да | — |
| interests | integer | Да | — |
| rating | integer | Да | — |
| reviews | integer | Да | — |
| proximity | integer | Да | — |
| budget | integer | Да | — |
| group_weight | integer | Да | — |
| diversity | integer | Да | — |
| season | integer | Да | — |
| smoothing_k | integer | Да | — |
| review_normalization | character varying(16) | Да | — |
| slow_points | integer | Да | — |
| slow_buffer | integer | Да | — |
| slow_transfer | integer | Да | — |
| moderate_points | integer | Да | — |
| moderate_buffer | integer | Да | — |
| moderate_transfer | integer | Да | — |
| intense_points | integer | Да | — |
| intense_buffer | integer | Да | — |
| intense_transfer | integer | Да | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |
| created_by | bigint | Нет | — |
| reason | character varying(500) | Да | — |
| rollback_of | bigint | Нет | — |
| family_rules | text | Да | '{"under7":{"maxContinuousWalkMinutes":45,"restMinutes":15,"maxVisits":4},"age7To12":{"maxContinuousWalkMinutes":60,"restMinutes":15,"maxVisits":6},"age13To17":{"maxContinuousWalkMinutes":90,"restMinutes":10,"maxVisits":8}}'::text |

**Ограничения**

- planner_profiles_budget_check: CHECK (budget >= 0 AND budget <= 100)
- planner_profiles_check: CHECK ((interests + rating + reviews + proximity + budget + group_weight + diversity + season) = 100)
- planner_profiles_check1: CHECK (slow_points <= moderate_points AND moderate_points <= intense_points)
- planner_profiles_check2: CHECK (slow_buffer >= moderate_buffer AND moderate_buffer >= intense_buffer)
- planner_profiles_check3: CHECK (slow_transfer <= moderate_transfer AND moderate_transfer <= intense_transfer)
- planner_profiles_check4: CHECK (rollback_of IS NULL OR rollback_of < version)
- planner_profiles_created_by_fkey: FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL
- planner_profiles_diversity_check: CHECK (diversity >= 0 AND diversity <= 100)
- planner_profiles_group_weight_check: CHECK (group_weight >= 0 AND group_weight <= 100)
- planner_profiles_intense_buffer_check: CHECK (intense_buffer >= 0 AND intense_buffer <= 60)
- planner_profiles_intense_points_check: CHECK (intense_points >= 1 AND intense_points <= 14)
- planner_profiles_intense_transfer_check: CHECK (intense_transfer >= 5 AND intense_transfer <= 120)
- planner_profiles_interests_check: CHECK (interests >= 0 AND interests <= 100)
- planner_profiles_moderate_buffer_check: CHECK (moderate_buffer >= 0 AND moderate_buffer <= 60)
- planner_profiles_moderate_points_check: CHECK (moderate_points >= 1 AND moderate_points <= 14)
- planner_profiles_moderate_transfer_check: CHECK (moderate_transfer >= 5 AND moderate_transfer <= 120)
- planner_profiles_pkey: PRIMARY KEY (version)
- planner_profiles_proximity_check: CHECK (proximity >= 0 AND proximity <= 100)
- planner_profiles_rating_check: CHECK (rating >= 0 AND rating <= 100)
- planner_profiles_reason_check: CHECK (btrim(reason::text) <> ''::text)
- planner_profiles_review_normalization_check: CHECK (review_normalization::text = ANY (ARRAY['LINEAR_MAX'::character varying, 'LOG_MAX'::character varying]::text[]))
- planner_profiles_reviews_check: CHECK (reviews >= 0 AND reviews <= 100)
- planner_profiles_rollback_of_fkey: FOREIGN KEY (rollback_of) REFERENCES planner_profiles(version)
- planner_profiles_season_check: CHECK (season >= 0 AND season <= 100)
- planner_profiles_slow_buffer_check: CHECK (slow_buffer >= 0 AND slow_buffer <= 60)
- planner_profiles_slow_points_check: CHECK (slow_points >= 1 AND slow_points <= 14)
- planner_profiles_slow_transfer_check: CHECK (slow_transfer >= 5 AND slow_transfer <= 120)
- planner_profiles_smoothing_k_check: CHECK (smoothing_k >= 1 AND smoothing_k <= 100)
- planner_profiles_version_check: CHECK (version > 0)

**Индексы**

- CREATE UNIQUE INDEX planner_profiles_pkey ON public.planner_profiles USING btree (version)

## provider_budget_thresholds

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| scope | character varying(64) | Да | — |
| period | character varying(8) | Да | — |
| period_key | character varying(40) | Да | — |
| metric | character varying(16) | Да | — |
| threshold | integer | Да | — |
| used | bigint | Да | — |
| limit_value | bigint | Да | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |

**Ограничения**

- provider_budget_thresholds_metric_check: CHECK (metric::text = ANY (ARRAY['MONEY'::character varying, 'REQUESTS'::character varying]::text[]))
- provider_budget_thresholds_period_check: CHECK (period::text = ANY (ARRAY['DAY'::character varying, 'MONTH'::character varying, 'JOB'::character varying]::text[]))
- provider_budget_thresholds_pkey: PRIMARY KEY (scope, period, period_key, metric, threshold)
- provider_budget_thresholds_threshold_check: CHECK (threshold = ANY (ARRAY[50, 75, 90, 100]))

**Индексы**

- CREATE UNIQUE INDEX provider_budget_thresholds_pkey ON public.provider_budget_thresholds USING btree (scope, period, period_key, metric, threshold)

## provider_usage

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | uuid | Да | — |
| provider | character varying(16) | Да | — |
| operation | character varying(32) | Да | — |
| user_id | bigint | Да | — |
| job_id | bigint | Нет | — |
| status | character varying(32) | Да | — |
| bound_kopecks | bigint | Да | — |
| accounted_kopecks | bigint | Да | — |
| tariff_reference | character varying(500) | Да | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |
| updated_at | timestamp with time zone | Да | clock_timestamp() |
| reconciled_by | bigint | Нет | — |
| reconciliation_reason | character varying(500) | Нет | — |
| account_category | character varying(16) | Да | 'LEGACY'::character varying |

**Ограничения**

- provider_usage_account_category_check: CHECK (account_category::text = ANY (ARRAY['LEGACY'::character varying, 'NEW'::character varying, 'REGULAR'::character varying]::text[]))
- provider_usage_accounted_kopecks_check: CHECK (accounted_kopecks >= 0)
- provider_usage_bound_kopecks_check: CHECK (bound_kopecks >= 0)
- provider_usage_operation_check: CHECK (operation::text = ANY (ARRAY['AI_COMPLETION'::character varying, 'DGIS_PLACES'::character varying, 'DGIS_GEOCODER'::character varying, 'WEATHER_FORECAST'::character varying]::text[]))
- provider_usage_pkey: PRIMARY KEY (id)
- provider_usage_provider_check: CHECK (provider::text = ANY (ARRAY['AI'::character varying, 'DGIS'::character varying, 'WEATHER'::character varying]::text[]))
- provider_usage_status_check: CHECK (status::text = ANY (ARRAY['SENT'::character varying, 'ESTIMATED'::character varying, 'PENDING_RECONCILIATION'::character varying, 'CONFIRMED'::character varying]::text[]))

**Индексы**

- CREATE INDEX idx_provider_usage_category_period ON public.provider_usage USING btree (account_category, created_at)
- CREATE INDEX idx_provider_usage_job ON public.provider_usage USING btree (job_id) WHERE (job_id IS NOT NULL)
- CREATE INDEX idx_provider_usage_period ON public.provider_usage USING btree (created_at)
- CREATE INDEX idx_provider_usage_provider ON public.provider_usage USING btree (provider, created_at)
- CREATE INDEX idx_provider_usage_uncertain ON public.provider_usage USING btree (created_at) WHERE ((status)::text = ANY ((ARRAY['SENT'::character varying, 'PENDING_RECONCILIATION'::character varying])::text[]))
- CREATE INDEX idx_provider_usage_user ON public.provider_usage USING btree (user_id, created_at)
- CREATE UNIQUE INDEX provider_usage_pkey ON public.provider_usage USING btree (id)

## refresh_tokens

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('refresh_tokens_id_seq'::regclass) |
| user_id | bigint | Да | — |
| token_hash | character varying(64) | Да | — |
| expires_at | timestamp without time zone | Да | — |
| revoked | boolean | Да | false |
| created_at | timestamp without time zone | Да | — |
| family_id | uuid | Да | — |
| family_expires_at | timestamp without time zone | Да | — |
| rotated_at | timestamp without time zone | Нет | — |

**Ограничения**

- chk_refresh_absolute_expiry: CHECK (expires_at <= family_expires_at)
- fk_refresh_tokens_user: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
- refresh_tokens_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE INDEX idx_refresh_family ON public.refresh_tokens USING btree (user_id, family_id) WHERE (revoked = false)
- CREATE INDEX idx_refresh_family_expiry ON public.refresh_tokens USING btree (family_expires_at)
- CREATE INDEX idx_refresh_tokens_user ON public.refresh_tokens USING btree (user_id)
- CREATE UNIQUE INDEX refresh_tokens_pkey ON public.refresh_tokens USING btree (id)
- CREATE UNIQUE INDEX uk_refresh_active_family ON public.refresh_tokens USING btree (user_id, family_id) WHERE (revoked = false)
- CREATE UNIQUE INDEX uk_refresh_tokens_hash ON public.refresh_tokens USING btree (token_hash)

## route_points

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('route_points_id_seq'::regclass) |
| day_plan_id | bigint | Да | — |
| type | character varying(20) | Да | — |
| name | character varying(255) | Да | — |
| description | text | Нет | — |
| address | character varying(500) | Нет | — |
| latitude | numeric(9,6) | Нет | — |
| longitude | numeric(9,6) | Нет | — |
| start_time | time without time zone | Нет | — |
| end_time | time without time zone | Нет | — |
| duration_minutes | integer | Нет | — |
| cost_estimate | numeric(12,2) | Нет | — |
| order_index | integer | Да | — |
| source | character varying(20) | Да | — |
| confidence | numeric(3,2) | Нет | — |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |
| version | bigint | Да | 0 |
| transport_mode | character varying(20) | Нет | — |
| transport_minutes | integer | Нет | — |
| transport_cost | numeric(12,2) | Нет | — |
| transport_note | character varying(255) | Нет | — |
| cost_source | character varying(20) | Да | — |
| currency | character(3) | Да | — |
| transport_cost_source | character varying(20) | Нет | — |
| dgis_id | character varying(128) | Нет | — |
| catalog_verified_at | timestamp without time zone | Нет | — |
| required_place | boolean | Да | false |
| visited | boolean | Да | false |
| opening_hours_checked | boolean | Да | false |
| pinned | boolean | Да | false |
| manual_transport | boolean | Да | false |
| exposure | character varying(16) | Да | 'UNKNOWN'::character varying |
| visit_price_quality | character varying(16) | Да | 'UNKNOWN'::character varying |
| visit_price_unit | character varying(16) | Да | 'PER_PERSON'::character varying |
| visit_child_rate | numeric(12,2) | Нет | — |
| visit_price_reference | character varying(500) | Нет | — |
| visit_price_checked_on | date | Нет | — |
| leg_price_quality | character varying(16) | Да | 'UNKNOWN'::character varying |
| leg_price_unit | character varying(16) | Да | 'PER_PERSON'::character varying |
| leg_child_rate | numeric(12,2) | Нет | — |
| leg_price_reference | character varying(500) | Нет | — |
| leg_price_checked_on | date | Нет | — |
| visit_age_rates | text | Нет | — |
| leg_age_rates | text | Нет | — |
| visit_booking | text | Нет | — |
| leg_booking | text | Нет | — |
| fixed_time | boolean | Да | false |
| opening_windows | text | Нет | — |
| opening_hours_verified_at | timestamp without time zone | Нет | — |

**Ограничения**

- chk_leg_price_v27: CHECK ((leg_price_unit::text = ANY (ARRAY['PER_PERSON'::character varying, 'PER_GROUP'::character varying]::text[])) AND (leg_child_rate IS NULL OR leg_child_rate >= 0::numeric AND leg_price_unit::text = 'PER_PERSON'::text) AND (leg_price_quality::text = 'UNKNOWN'::text AND transport_cost IS NULL AND leg_child_rate IS NULL AND leg_price_reference IS NULL AND leg_price_checked_on IS NULL OR (leg_price_quality::text = ANY (ARRAY['CONFIRMED'::character varying, 'APPROXIMATE'::character varying]::text[])) AND transport_mode IS NOT NULL AND transport_cost_source IS NOT NULL AND transport_cost IS NOT NULL AND transport_cost >= 0::numeric AND (leg_price_quality::text <> 'CONFIRMED'::text OR leg_price_reference IS NOT NULL AND length(btrim(leg_price_reference::text)) > 0 AND leg_price_checked_on IS NOT NULL)))
- chk_route_points_catalog_provenance: CHECK (dgis_id IS NULL AND catalog_verified_at IS NULL OR dgis_id IS NOT NULL AND btrim(dgis_id::text) <> ''::text AND catalog_verified_at IS NOT NULL AND latitude IS NOT NULL AND longitude IS NOT NULL)
- chk_route_points_checked_hours: CHECK (NOT opening_hours_checked OR dgis_id IS NOT NULL AND catalog_verified_at IS NOT NULL AND start_time IS NOT NULL AND end_time IS NOT NULL)
- chk_route_points_cost_source: CHECK (cost_source::text = ANY (ARRAY['PROVIDER'::character varying, 'REFERENCE'::character varying, 'ESTIMATE'::character varying, 'MANUAL'::character varying]::text[]))
- chk_route_points_flags: CHECK (NOT (required_place OR visited) OR dgis_id IS NOT NULL)
- chk_route_points_transport_cost_source: CHECK (transport_cost_source IS NULL OR (transport_cost_source::text = ANY (ARRAY['PROVIDER'::character varying, 'REFERENCE'::character varying, 'ESTIMATE'::character varying, 'MANUAL'::character varying]::text[])))
- chk_visit_price_v27: CHECK ((visit_price_unit::text = ANY (ARRAY['PER_PERSON'::character varying, 'PER_GROUP'::character varying]::text[])) AND (visit_child_rate IS NULL OR visit_child_rate >= 0::numeric AND visit_price_unit::text = 'PER_PERSON'::text) AND (visit_price_quality::text = 'UNKNOWN'::text AND cost_estimate IS NULL AND visit_child_rate IS NULL AND visit_price_reference IS NULL AND visit_price_checked_on IS NULL OR (visit_price_quality::text = ANY (ARRAY['CONFIRMED'::character varying, 'APPROXIMATE'::character varying]::text[])) AND cost_estimate IS NOT NULL AND cost_estimate >= 0::numeric AND (visit_price_quality::text <> 'CONFIRMED'::text OR visit_price_reference IS NOT NULL AND length(btrim(visit_price_reference::text)) > 0 AND visit_price_checked_on IS NOT NULL)))
- ck_route_points_fixed_time: CHECK (NOT fixed_time OR start_time IS NOT NULL AND end_time IS NOT NULL AND end_time > start_time)
- fk_route_points_day: FOREIGN KEY (day_plan_id) REFERENCES day_plans(id) ON DELETE CASCADE
- route_points_exposure_check: CHECK (exposure::text = ANY (ARRAY['INDOOR'::character varying, 'OUTDOOR'::character varying, 'MIXED'::character varying, 'UNKNOWN'::character varying]::text[]))
- route_points_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE INDEX idx_route_points_day_order ON public.route_points USING btree (day_plan_id, order_index)
- CREATE INDEX idx_route_points_visited_dgis ON public.route_points USING btree (dgis_id) WHERE visited
- CREATE UNIQUE INDEX route_points_pkey ON public.route_points USING btree (id)

## route_publication_favorites

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| publication_id | uuid | Да | — |
| created_at | timestamp with time zone | Да | — |

**Ограничения**

- route_publication_favorites_pkey: PRIMARY KEY (user_id, publication_id)
- route_publication_favorites_publication_id_fkey: FOREIGN KEY (publication_id) REFERENCES route_publications(id) ON DELETE CASCADE
- route_publication_favorites_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE INDEX idx_route_publication_favorites_count ON public.route_publication_favorites USING btree (publication_id)
- CREATE UNIQUE INDEX route_publication_favorites_pkey ON public.route_publication_favorites USING btree (user_id, publication_id)

## route_publication_ratings

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| publication_id | uuid | Да | — |
| score | smallint | Да | — |
| updated_at | timestamp with time zone | Да | — |

**Ограничения**

- route_publication_ratings_pkey: PRIMARY KEY (user_id, publication_id)
- route_publication_ratings_publication_id_fkey: FOREIGN KEY (publication_id) REFERENCES route_publications(id) ON DELETE CASCADE
- route_publication_ratings_score_check: CHECK (score >= 1 AND score <= 5)
- route_publication_ratings_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE INDEX idx_route_publication_ratings_count ON public.route_publication_ratings USING btree (publication_id)
- CREATE UNIQUE INDEX route_publication_ratings_pkey ON public.route_publication_ratings USING btree (user_id, publication_id)

## route_publication_reports

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | uuid | Да | — |
| publication_id | uuid | Да | — |
| reporter_id | bigint | Да | — |
| reason | character varying(24) | Да | — |
| details | character varying(500) | Нет | — |
| status | character varying(16) | Да | — |
| created_at | timestamp with time zone | Да | — |
| decided_at | timestamp with time zone | Нет | — |

**Ограничения**

- route_publication_reports_check: CHECK (status::text = 'OPEN'::text AND decided_at IS NULL OR status::text <> 'OPEN'::text AND decided_at IS NOT NULL)
- route_publication_reports_pkey: PRIMARY KEY (id)
- route_publication_reports_publication_id_fkey: FOREIGN KEY (publication_id) REFERENCES route_publications(id) ON DELETE CASCADE
- route_publication_reports_reason_check: CHECK (reason::text = ANY (ARRAY['PERSONAL_DATA'::character varying, 'INACCURATE'::character varying, 'INAPPROPRIATE'::character varying, 'RIGHTS'::character varying, 'OTHER'::character varying]::text[]))
- route_publication_reports_reporter_id_fkey: FOREIGN KEY (reporter_id) REFERENCES users(id) ON DELETE CASCADE
- route_publication_reports_reporter_id_publication_id_key: UNIQUE (reporter_id, publication_id)
- route_publication_reports_status_check: CHECK (status::text = ANY (ARRAY['OPEN'::character varying, 'DISMISSED'::character varying, 'HIDDEN'::character varying]::text[]))

**Индексы**

- CREATE INDEX idx_publication_reports_publication ON public.route_publication_reports USING btree (publication_id)
- CREATE INDEX idx_publication_reports_queue ON public.route_publication_reports USING btree (status, created_at, id)
- CREATE UNIQUE INDEX route_publication_reports_pkey ON public.route_publication_reports USING btree (id)
- CREATE UNIQUE INDEX route_publication_reports_reporter_id_publication_id_key ON public.route_publication_reports USING btree (reporter_id, publication_id)

## route_publications

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | uuid | Да | — |
| source_trip_id | bigint | Да | — |
| source_route_version | bigint | Да | — |
| status | character varying(16) | Да | — |
| title | character varying(120) | Да | — |
| description | character varying(1000) | Да | — |
| city | character varying(255) | Да | — |
| city_key | text | Да | — |
| search_text | text | Да | — |
| duration_days | integer | Да | — |
| attraction_count | integer | Да | — |
| estimated_per_person | numeric(14,2) | Нет | — |
| budget_completeness | integer | Нет | — |
| pace | character varying(20) | Да | — |
| season | character varying(8) | Да | — |
| group_kind | character varying(8) | Да | — |
| family_suitable | boolean | Нет | — |
| categories | text[] | Да | — |
| itinerary | text | Да | — |
| submitted_at | timestamp with time zone | Да | — |
| published_at | timestamp with time zone | Нет | — |
| decided_at | timestamp with time zone | Нет | — |
| moderation_reason | character varying(24) | Нет | — |
| city_latitude | numeric(9,6) | Нет | — |
| city_longitude | numeric(9,6) | Нет | — |
| city_timezone | character varying(64) | Нет | — |

**Ограничения**

- publication_location_complete: CHECK (city_latitude IS NULL AND city_longitude IS NULL AND city_timezone IS NULL OR city_latitude IS NOT NULL AND city_longitude IS NOT NULL AND city_timezone IS NOT NULL AND city_latitude >= '-90'::integer::numeric AND city_latitude <= 90::numeric AND city_longitude >= '-180'::integer::numeric AND city_longitude <= 180::numeric)
- route_publications_attraction_count_check: CHECK (attraction_count > 0)
- route_publications_budget_completeness_check: CHECK (budget_completeness >= 0 AND budget_completeness <= 100)
- route_publications_categories_check: CHECK (cardinality(categories) <= 8)
- route_publications_check: CHECK (status::text = 'PENDING'::text AND published_at IS NULL AND decided_at IS NULL AND moderation_reason IS NULL OR status::text = 'PUBLISHED'::text AND published_at IS NOT NULL AND decided_at IS NOT NULL AND moderation_reason IS NULL OR status::text = 'REJECTED'::text AND decided_at IS NOT NULL AND (moderation_reason::text = ANY (ARRAY['PERSONAL_DATA'::character varying, 'INACCURATE'::character varying, 'INAPPROPRIATE'::character varying, 'RIGHTS'::character varying, 'OTHER'::character varying]::text[])) AND moderation_reason IS NOT NULL)
- route_publications_description_check: CHECK (btrim(description::text) <> ''::text)
- route_publications_duration_days_check: CHECK (duration_days >= 1 AND duration_days <= 14)
- route_publications_estimated_per_person_check: CHECK (estimated_per_person >= 0::numeric)
- route_publications_group_kind_check: CHECK (group_kind::text = ANY (ARRAY['SOLO'::character varying, 'COUPLE'::character varying, 'FAMILY'::character varying, 'GROUP'::character varying]::text[]))
- route_publications_itinerary_check: CHECK (char_length(itinerary) >= 2 AND char_length(itinerary) <= 160000)
- route_publications_pace_check: CHECK (pace::text = ANY (ARRAY['SLOW'::character varying, 'MODERATE'::character varying, 'INTENSE'::character varying, 'INDIVIDUAL'::character varying]::text[]))
- route_publications_pkey: PRIMARY KEY (id)
- route_publications_season_check: CHECK (season::text = ANY (ARRAY['WINTER'::character varying, 'SPRING'::character varying, 'SUMMER'::character varying, 'AUTUMN'::character varying]::text[]))
- route_publications_source_route_version_check: CHECK (source_route_version >= 0)
- route_publications_source_trip_id_fkey: FOREIGN KEY (source_trip_id) REFERENCES trips(id) ON DELETE CASCADE
- route_publications_source_trip_id_key: UNIQUE (source_trip_id)
- route_publications_status_check: CHECK (status::text = ANY (ARRAY['PENDING'::character varying, 'PUBLISHED'::character varying, 'REJECTED'::character varying]::text[]))
- route_publications_title_check: CHECK (btrim(title::text) <> ''::text)

**Индексы**

- CREATE INDEX idx_route_publications_filter ON public.route_publications USING btree (city_key, duration_days) WHERE ((status)::text = 'PUBLISHED'::text)
- CREATE INDEX idx_route_publications_latest ON public.route_publications USING btree (published_at DESC, id) WHERE ((status)::text = 'PUBLISHED'::text)
- CREATE INDEX idx_route_publications_pending ON public.route_publications USING btree (submitted_at, id) WHERE ((status)::text = 'PENDING'::text)
- CREATE UNIQUE INDEX route_publications_pkey ON public.route_publications USING btree (id)
- CREATE UNIQUE INDEX route_publications_source_trip_id_key ON public.route_publications USING btree (source_trip_id)

## service_switches

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| service | character varying(50) | Да | — |
| enabled | boolean | Да | true |
| version | bigint | Да | 1 |
| updated_by | bigint | Нет | — |
| updated_at | timestamp without time zone | Да | — |
| reason | character varying(500) | Нет | — |

**Ограничения**

- chk_service_switches_name: CHECK (service::text = ANY (ARRAY['AI'::character varying, 'PLACES'::character varying, 'GEOCODER'::character varying, 'WEATHER'::character varying, 'GENERATION'::character varying, 'EXPORT_PDF'::character varying, 'REGISTRATION'::character varying]::text[]))
- service_switches_pkey: PRIMARY KEY (service)

**Индексы**

- CREATE UNIQUE INDEX service_switches_pkey ON public.service_switches USING btree (service)

## shared_links

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('shared_links_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| token | character varying(64) | Да | — |
| permission | character varying(20) | Да | 'VIEW'::character varying |
| expires_at | timestamp without time zone | Нет | — |
| created_by | bigint | Да | — |
| created_at | timestamp without time zone | Да | — |

**Ограничения**

- fk_shared_links_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_shared_links_user: FOREIGN KEY (created_by) REFERENCES users(id)
- shared_links_pkey: PRIMARY KEY (id)
- uk_shared_links_token: UNIQUE (token)

**Индексы**

- CREATE UNIQUE INDEX shared_links_pkey ON public.shared_links USING btree (id)
- CREATE UNIQUE INDEX uk_shared_links_token ON public.shared_links USING btree (token)

## traveler_profiles

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| user_id | bigint | Да | — |
| revision | uuid | Да | — |
| preferences | text | Да | — |
| consent_version | character varying(16) | Да | — |
| consented_at | timestamp with time zone | Да | — |
| allow_ai | boolean | Да | false |
| ai_consented_at | timestamp with time zone | Нет | — |
| updated_at | timestamp with time zone | Да | — |

**Ограничения**

- traveler_profiles_check: CHECK (allow_ai = (ai_consented_at IS NOT NULL))
- traveler_profiles_check1: CHECK (updated_at >= consented_at)
- traveler_profiles_pkey: PRIMARY KEY (user_id)
- traveler_profiles_preferences_check: CHECK (char_length(preferences) >= 2 AND char_length(preferences) <= 8192)
- traveler_profiles_revision_key: UNIQUE (revision)
- traveler_profiles_user_id_fkey: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX traveler_profiles_pkey ON public.traveler_profiles USING btree (user_id)
- CREATE UNIQUE INDEX traveler_profiles_revision_key ON public.traveler_profiles USING btree (revision)

## trip_group_interests

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| member_id | bigint | Да | — |
| revision | uuid | Да | — |
| selection | text | Да | — |
| updated_at | timestamp with time zone | Да | — |

**Ограничения**

- trip_group_interests_member_id_fkey: FOREIGN KEY (member_id) REFERENCES trip_members(id) ON DELETE CASCADE
- trip_group_interests_pkey: PRIMARY KEY (member_id)
- trip_group_interests_revision_key: UNIQUE (revision)
- trip_group_interests_selection_check: CHECK (char_length(selection) >= 2 AND char_length(selection) <= 4096)

**Индексы**

- CREATE UNIQUE INDEX trip_group_interests_pkey ON public.trip_group_interests USING btree (member_id)
- CREATE UNIQUE INDEX trip_group_interests_revision_key ON public.trip_group_interests USING btree (revision)

## trip_members

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('trip_members_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| user_id | bigint | Да | — |
| role | character varying(20) | Да | 'PARTICIPANT'::character varying |
| created_at | timestamp without time zone | Да | — |
| created_by | bigint | Нет | — |

**Ограничения**

- chk_trip_member_role: CHECK (role::text = ANY (ARRAY['OWNER'::character varying, 'PARTICIPANT'::character varying]::text[]))
- fk_trip_members_creator: FOREIGN KEY (created_by) REFERENCES users(id)
- fk_trip_members_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- fk_trip_members_user: FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
- trip_members_pkey: PRIMARY KEY (id)
- uk_trip_members: UNIQUE (trip_id, user_id)

**Индексы**

- CREATE UNIQUE INDEX trip_members_pkey ON public.trip_members USING btree (id)
- CREATE UNIQUE INDEX uk_trip_members ON public.trip_members USING btree (trip_id, user_id)
- CREATE UNIQUE INDEX uk_trip_members_owner ON public.trip_members USING btree (trip_id) WHERE ((role)::text = 'OWNER'::text)

## trip_preparations

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| owner_id | bigint | Да | — |
| id | uuid | Да | — |
| revision | bigint | Да | 0 |
| state | character varying(16) | Да | — |
| payload | text | Да | — |
| created_trip_id | bigint | Нет | — |
| expires_at | timestamp with time zone | Да | — |

**Ограничения**

- trip_preparations_created_trip_id_fkey: FOREIGN KEY (created_trip_id) REFERENCES trips(id) ON DELETE SET NULL
- trip_preparations_id_key: UNIQUE (id)
- trip_preparations_owner_id_fkey: FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
- trip_preparations_payload_check: CHECK (char_length(payload) <= 16000)
- trip_preparations_pkey: PRIMARY KEY (owner_id)
- trip_preparations_revision_check: CHECK (revision >= 0)
- trip_preparations_state_check: CHECK (state::text = ANY (ARRAY['OPEN'::character varying, 'CREATED'::character varying, 'CANCELLED'::character varying]::text[]))

**Индексы**

- CREATE INDEX idx_trip_preparations_expiry ON public.trip_preparations USING btree (expires_at)
- CREATE UNIQUE INDEX trip_preparations_id_key ON public.trip_preparations USING btree (id)
- CREATE UNIQUE INDEX trip_preparations_pkey ON public.trip_preparations USING btree (owner_id)

## trip_publication_templates

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| publication_id | uuid | Да | — |
| city | character varying(255) | Да | — |
| itinerary | text | Да | — |
| created_at | timestamp with time zone | Да | clock_timestamp() |

**Ограничения**

- trip_publication_templates_itinerary_check: CHECK (char_length(itinerary) >= 2 AND char_length(itinerary) <= 160000)
- trip_publication_templates_pkey: PRIMARY KEY (trip_id)
- trip_publication_templates_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX trip_publication_templates_pkey ON public.trip_publication_templates USING btree (trip_id)

## trip_route_notifications

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| member_id | bigint | Да | — |
| event_id | uuid | Да | — |
| change_tx | bigint | Да | — |
| changed_at | timestamp with time zone | Да | — |
| read_at | timestamp with time zone | Нет | — |

**Ограничения**

- trip_route_notifications_event_id_key: UNIQUE (event_id)
- trip_route_notifications_member_id_fkey: FOREIGN KEY (member_id) REFERENCES trip_members(id) ON DELETE CASCADE
- trip_route_notifications_pkey: PRIMARY KEY (member_id)

**Индексы**

- CREATE UNIQUE INDEX trip_route_notifications_event_id_key ON public.trip_route_notifications USING btree (event_id)
- CREATE UNIQUE INDEX trip_route_notifications_pkey ON public.trip_route_notifications USING btree (member_id)

## trips

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('trips_id_seq'::regclass) |
| owner_id | bigint | Да | — |
| title | character varying(255) | Да | — |
| city | character varying(255) | Да | — |
| city_latitude | numeric(9,6) | Да | — |
| city_longitude | numeric(9,6) | Да | — |
| city_timezone | character varying(64) | Да | — |
| start_date | date | Да | — |
| end_date | date | Да | — |
| budget | numeric(12,2) | Да | — |
| people_count | integer | Да | 1 |
| interests | text | Нет | — |
| preferences | text | Нет | — |
| status | character varying(20) | Да | — |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |
| version | bigint | Да | 0 |
| adults_count | integer | Да | 1 |
| children_count | integer | Да | 0 |
| currency | character(3) | Да | 'RUB'::bpchar |
| pace | character varying(20) | Да | 'MODERATE'::character varying |
| transport_preference | character varying(20) | Нет | — |
| pace_settings | text | Нет | — |
| budget_state | character varying(20) | Нет | — |
| budget_confirmed_at | timestamp without time zone | Нет | — |
| arrival_time | time without time zone | Нет | — |
| departure_time | time without time zone | Нет | — |
| max_daily_walking_km | integer | Да | 10 |
| budget_confirmed_signature | character varying(64) | Нет | — |
| logistics | text | Нет | — |
| daily_planning | text | Нет | — |
| daily_agenda | text | Нет | — |
| logistics_bookings | text | Нет | — |
| rest_days | text | Нет | — |
| search_hints | text | Нет | — |

**Ограничения**

- chk_trip_one_day_times: CHECK (start_date <> end_date OR arrival_time IS NULL OR departure_time IS NULL OR arrival_time < departure_time)
- chk_trips_adults: CHECK (adults_count >= 1)
- chk_trips_budget_state: CHECK (budget_state IS NULL OR (budget_state::text = ANY (ARRAY['GREEN'::character varying, 'YELLOW'::character varying, 'ORANGE'::character varying, 'RED'::character varying]::text[])))
- chk_trips_children: CHECK (children_count >= 0)
- chk_trips_pace: CHECK (pace::text = ANY (ARRAY['SLOW'::character varying, 'MODERATE'::character varying, 'INTENSE'::character varying, 'INDIVIDUAL'::character varying]::text[]))
- fk_trips_owner: FOREIGN KEY (owner_id) REFERENCES users(id)
- trips_max_daily_walking_km_check: CHECK (max_daily_walking_km >= 1 AND max_daily_walking_km <= 50)
- trips_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE INDEX idx_ops_trips_created ON public.trips USING btree (created_at)
- CREATE INDEX idx_trips_owner ON public.trips USING btree (owner_id)
- CREATE INDEX idx_trips_owner_status ON public.trips USING btree (owner_id, status)
- CREATE INDEX idx_trips_weather_window ON public.trips USING btree (start_date, end_date) WHERE ((status)::text = ANY ((ARRAY['READY'::character varying, 'ACTIVE'::character varying])::text[]))
- CREATE UNIQUE INDEX trips_pkey ON public.trips USING btree (id)

## usage_counters

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| scope | character varying(20) | Да | — |
| subject_id | bigint | Да | — |
| period_type | character varying(10) | Да | — |
| period_start | date | Да | — |
| metric | character varying(40) | Да | — |
| value | integer | Да | 0 |
| updated_at | timestamp without time zone | Да | — |

**Ограничения**

- chk_usage_period: CHECK (period_type::text = ANY (ARRAY['MINUTE'::character varying, 'DAY'::character varying, 'MONTH'::character varying]::text[]))
- chk_usage_scope: CHECK (scope::text = ANY (ARRAY['USER'::character varying, 'TRIP'::character varying]::text[]))
- usage_counters_pkey: PRIMARY KEY (scope, subject_id, period_type, period_start, metric)

**Индексы**

- CREATE UNIQUE INDEX usage_counters_pkey ON public.usage_counters USING btree (scope, subject_id, period_type, period_start, metric)

## users

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('users_id_seq'::regclass) |
| email | character varying(255) | Да | — |
| password_hash | character varying(255) | Да | — |
| full_name | character varying(255) | Да | — |
| role | character varying(20) | Да | 'USER'::character varying |
| created_at | timestamp without time zone | Да | — |
| updated_at | timestamp without time zone | Да | — |
| ops_totp_secret | character varying(64) | Нет | — |
| email_verified_at | timestamp without time zone | Нет | — |
| last_risk_check_at | timestamp without time zone | Нет | — |
| auth_version | bigint | Да | 0 |
| account_identity | uuid | Да | gen_random_uuid() |

**Ограничения**

- uk_users_email: UNIQUE (email)
- users_account_identity_key: UNIQUE (account_identity)
- users_auth_version_check: CHECK (auth_version >= 0)
- users_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE INDEX idx_ops_users_created ON public.users USING btree (created_at)
- CREATE INDEX idx_ops_users_verified ON public.users USING btree (email_verified_at) WHERE (email_verified_at IS NOT NULL)
- CREATE UNIQUE INDEX uk_users_email ON public.users USING btree (email)
- CREATE UNIQUE INDEX users_account_identity_key ON public.users USING btree (account_identity)
- CREATE UNIQUE INDEX users_pkey ON public.users USING btree (id)

## weather_advices

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| id | bigint | Да | nextval('weather_advices_id_seq'::regclass) |
| trip_id | bigint | Да | — |
| payload | text | Да | — |
| generated_at | timestamp without time zone | Да | — |

**Ограничения**

- fk_weather_advices_trip: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
- uk_weather_advices_trip: UNIQUE (trip_id)
- weather_advices_pkey: PRIMARY KEY (id)

**Индексы**

- CREATE UNIQUE INDEX uk_weather_advices_trip ON public.weather_advices USING btree (trip_id)
- CREATE UNIQUE INDEX weather_advices_pkey ON public.weather_advices USING btree (id)

## weather_monitors

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| claim_id | uuid | Да | — |
| claim_version | bigint | Да | — |
| state | character varying(16) | Да | — |
| last_attempt_at | timestamp with time zone | Да | — |
| lease_until | timestamp with time zone | Да | — |
| next_check_at | timestamp with time zone | Да | — |
| last_checked_at | timestamp with time zone | Нет | — |
| forecast_version | bigint | Нет | — |
| forecast_at | timestamp with time zone | Нет | — |
| forecast_payload | text | Нет | — |
| alert_id | uuid | Нет | — |
| alert_version | bigint | Нет | — |
| alert_signature | character varying(64) | Нет | — |
| alert_payload | text | Нет | — |
| alert_created_at | timestamp with time zone | Нет | — |
| alert_observed_at | timestamp with time zone | Нет | — |
| alert_read_at | timestamp with time zone | Нет | — |

**Ограничения**

- weather_monitors_alert_id_key: UNIQUE (alert_id)
- weather_monitors_check: CHECK (lease_until >= last_attempt_at AND next_check_at > last_attempt_at)
- weather_monitors_check1: CHECK (forecast_payload IS NULL AND forecast_at IS NULL AND forecast_version IS NULL OR forecast_payload IS NOT NULL AND forecast_at IS NOT NULL AND forecast_version IS NOT NULL)
- weather_monitors_check2: CHECK (alert_id IS NULL AND alert_version IS NULL AND alert_signature IS NULL AND alert_payload IS NULL AND alert_created_at IS NULL AND alert_observed_at IS NULL AND alert_read_at IS NULL OR alert_id IS NOT NULL AND alert_version IS NOT NULL AND alert_signature IS NOT NULL AND alert_payload IS NOT NULL AND alert_created_at IS NOT NULL AND alert_observed_at IS NOT NULL)
- weather_monitors_claim_id_key: UNIQUE (claim_id)
- weather_monitors_pkey: PRIMARY KEY (trip_id)
- weather_monitors_state_check: CHECK (state::text = ANY (ARRAY['RUNNING'::character varying, 'READY'::character varying, 'INCOMPLETE'::character varying, 'UNAVAILABLE'::character varying, 'FAILED'::character varying, 'LIMIT'::character varying]::text[]))
- weather_monitors_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE INDEX idx_weather_monitors_due ON public.weather_monitors USING btree (next_check_at)
- CREATE UNIQUE INDEX weather_monitors_alert_id_key ON public.weather_monitors USING btree (alert_id)
- CREATE UNIQUE INDEX weather_monitors_claim_id_key ON public.weather_monitors USING btree (claim_id)
- CREATE UNIQUE INDEX weather_monitors_pkey ON public.weather_monitors USING btree (trip_id)

## weather_rebuild_previews

| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |
|---|---|---|---|
| trip_id | bigint | Да | — |
| preview_id | uuid | Да | — |
| route_version | bigint | Да | — |
| state | character varying(16) | Да | — |
| claimed_at | timestamp with time zone | Да | — |
| expires_at | timestamp with time zone | Да | — |
| payload | text | Нет | — |
| job_id | bigint | Нет | — |

**Ограничения**

- weather_rebuild_previews_check: CHECK (expires_at > claimed_at)
- weather_rebuild_previews_check1: CHECK ((state::text <> ALL (ARRAY['READY'::character varying, 'CONFIRMED'::character varying]::text[])) OR payload IS NOT NULL)
- weather_rebuild_previews_job_id_fkey: FOREIGN KEY (job_id) REFERENCES ai_generation_jobs(id) ON DELETE SET NULL
- weather_rebuild_previews_pkey: PRIMARY KEY (trip_id)
- weather_rebuild_previews_preview_id_key: UNIQUE (preview_id)
- weather_rebuild_previews_state_check: CHECK (state::text = ANY (ARRAY['CHECKING'::character varying, 'READY'::character varying, 'FAILED'::character varying, 'CONFIRMED'::character varying]::text[]))
- weather_rebuild_previews_trip_id_fkey: FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE

**Индексы**

- CREATE UNIQUE INDEX weather_rebuild_previews_pkey ON public.weather_rebuild_previews USING btree (trip_id)
- CREATE UNIQUE INDEX weather_rebuild_previews_preview_id_key ON public.weather_rebuild_previews USING btree (preview_id)
