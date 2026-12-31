# ER-диаграмма фактических внешних ключей — V42

Построена из pg_constraint. Нулевая/единичная обязательность выводится из NOT NULL и уникальности FK. Связи, обеспечиваемые кодом без FK, в диаграмму не включены. Полные типы и ограничения — в physical-schema-v42.md.

```mermaid
erDiagram
    account_deletion_journal
    account_erasure_files
    account_restrictions
    ai_generation_jobs
    app_settings
    app_settings_history
    audit_events
    auth_attempts
    budget_category_limits
    budget_optimization_previews
    budget_snapshots
    captcha_uses
    chat_expense_proposals
    chat_messages
    day_plans
    day_weather
    email_verifications
    expenses
    export_files
    flyway_schema_history
    idempotency_records
    invitations
    legacy_route_prices
    packing_items
    password_resets
    planner_profiles
    provider_budget_thresholds
    provider_usage
    refresh_tokens
    route_points
    route_publication_favorites
    route_publication_ratings
    route_publication_reports
    route_publications
    service_switches
    shared_links
    traveler_profiles
    trip_group_interests
    trip_members
    trip_preparations
    trip_publication_templates
    trip_route_notifications
    trips
    usage_counters
    users
    weather_advices
    weather_monitors
    weather_rebuild_previews
    users ||--o| account_restrictions : "account_restrictions_user_id_fkey"
    planner_profiles o|--o{ ai_generation_jobs : "ai_generation_jobs_planner_profile_version_fkey"
    trips ||--o{ ai_generation_jobs : "fk_ai_jobs_trip"
    users o|--o{ app_settings : "fk_app_settings_user"
    users o|--o{ app_settings_history : "fk_app_settings_history_user"
    trips ||--o{ budget_category_limits : "budget_category_limits_trip_id_fkey"
    trips ||--o| budget_optimization_previews : "budget_optimization_previews_trip_id_fkey"
    trips ||--o{ budget_snapshots : "fk_budget_snapshots_trip"
    trips ||--o{ chat_expense_proposals : "chat_expense_proposals_trip_id_fkey"
    chat_messages ||--o{ chat_expense_proposals : "fk_chat_expense_assistant"
    chat_messages ||--o{ chat_expense_proposals : "fk_chat_expense_source"
    day_plans o|--o{ chat_messages : "fk_chat_messages_day"
    trips ||--o{ chat_messages : "fk_chat_messages_trip"
    users o|--o{ chat_messages : "fk_chat_messages_user"
    trips ||--o{ day_plans : "fk_day_plans_trip"
    trips ||--o{ day_weather : "fk_day_weather_trip"
    users ||--o| email_verifications : "email_verifications_user_id_fkey"
    chat_expense_proposals o|--o| expenses : "expenses_chat_expense_proposal_id_fkey"
    route_points o|--o{ expenses : "expenses_route_point_id_fkey"
    day_plans o|--o{ expenses : "fk_expenses_day"
    trips ||--o{ expenses : "fk_expenses_trip"
    users o|--o{ expenses : "fk_expenses_user"
    trips ||--o{ export_files : "fk_export_files_trip"
    users ||--o{ export_files : "fk_export_files_user"
    users ||--o{ invitations : "fk_invitations_creator"
    trips ||--o{ invitations : "fk_invitations_trip"
    users o|--o{ invitations : "fk_invitations_used_by"
    route_points ||--o| legacy_route_prices : "legacy_route_prices_point_id_fkey"
    trips ||--o{ packing_items : "fk_packing_items_trip"
    users ||--o| password_resets : "password_resets_user_id_fkey"
    users o|--o{ planner_profiles : "planner_profiles_created_by_fkey"
    planner_profiles o|--o{ planner_profiles : "planner_profiles_rollback_of_fkey"
    users ||--o{ refresh_tokens : "fk_refresh_tokens_user"
    day_plans ||--o{ route_points : "fk_route_points_day"
    route_publications ||--o{ route_publication_favorites : "route_publication_favorites_publication_id_fkey"
    users ||--o{ route_publication_favorites : "route_publication_favorites_user_id_fkey"
    route_publications ||--o{ route_publication_ratings : "route_publication_ratings_publication_id_fkey"
    users ||--o{ route_publication_ratings : "route_publication_ratings_user_id_fkey"
    route_publications ||--o{ route_publication_reports : "route_publication_reports_publication_id_fkey"
    users ||--o{ route_publication_reports : "route_publication_reports_reporter_id_fkey"
    trips ||--o| route_publications : "route_publications_source_trip_id_fkey"
    trips ||--o{ shared_links : "fk_shared_links_trip"
    users ||--o{ shared_links : "fk_shared_links_user"
    users ||--o| traveler_profiles : "traveler_profiles_user_id_fkey"
    trip_members ||--o| trip_group_interests : "trip_group_interests_member_id_fkey"
    users o|--o{ trip_members : "fk_trip_members_creator"
    trips ||--o{ trip_members : "fk_trip_members_trip"
    users ||--o{ trip_members : "fk_trip_members_user"
    trips o|--o{ trip_preparations : "trip_preparations_created_trip_id_fkey"
    users ||--o| trip_preparations : "trip_preparations_owner_id_fkey"
    trips ||--o| trip_publication_templates : "trip_publication_templates_trip_id_fkey"
    trip_members ||--o| trip_route_notifications : "trip_route_notifications_member_id_fkey"
    users ||--o{ trips : "fk_trips_owner"
    trips ||--o| weather_advices : "fk_weather_advices_trip"
    trips ||--o| weather_monitors : "weather_monitors_trip_id_fkey"
    ai_generation_jobs o|--o{ weather_rebuild_previews : "weather_rebuild_previews_job_id_fkey"
    trips ||--o| weather_rebuild_previews : "weather_rebuild_previews_trip_id_fkey"
```
