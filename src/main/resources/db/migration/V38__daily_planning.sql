-- Частные настройки поездки и подтверждённые сервером интервалы; NULL сохраняет старый режим.
ALTER TABLE trips ADD COLUMN daily_planning TEXT;
ALTER TABLE trips ADD COLUMN daily_agenda TEXT;
-- Семейные правила меняются атомарно вместе с версией профиля планировщика.
ALTER TABLE planner_profiles ADD COLUMN family_rules TEXT NOT NULL DEFAULT '{"under7":{"maxContinuousWalkMinutes":45,"restMinutes":15,"maxVisits":4},"age7To12":{"maxContinuousWalkMinutes":60,"restMinutes":15,"maxVisits":6},"age13To17":{"maxContinuousWalkMinutes":90,"restMinutes":10,"maxVisits":8}}';
-- Отдельные возрастные ставки для посещения и переезда (не заменяют подтверждение источника).
ALTER TABLE route_points ADD COLUMN visit_age_rates TEXT;
ALTER TABLE route_points ADD COLUMN leg_age_rates TEXT;
