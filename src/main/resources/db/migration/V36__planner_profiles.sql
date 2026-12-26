-- A revision is append-only through the application; the highest version is current.
-- Explicit integral percentages avoid floating-point sums and partial changes.
CREATE TABLE planner_profiles (
    version BIGINT PRIMARY KEY CHECK(version>0),
    interests INT NOT NULL CHECK(interests BETWEEN 0 AND 100),
    rating INT NOT NULL CHECK(rating BETWEEN 0 AND 100),
    reviews INT NOT NULL CHECK(reviews BETWEEN 0 AND 100),
    proximity INT NOT NULL CHECK(proximity BETWEEN 0 AND 100),
    budget INT NOT NULL CHECK(budget BETWEEN 0 AND 100),
    group_weight INT NOT NULL CHECK(group_weight BETWEEN 0 AND 100),
    diversity INT NOT NULL CHECK(diversity BETWEEN 0 AND 100),
    season INT NOT NULL CHECK(season BETWEEN 0 AND 100),
    smoothing_k INT NOT NULL CHECK(smoothing_k BETWEEN 1 AND 100),
    review_normalization VARCHAR(16) NOT NULL CHECK(review_normalization IN ('LINEAR_MAX','LOG_MAX')),
    slow_points INT NOT NULL CHECK(slow_points BETWEEN 1 AND 14),
    slow_buffer INT NOT NULL CHECK(slow_buffer BETWEEN 0 AND 60),
    slow_transfer INT NOT NULL CHECK(slow_transfer BETWEEN 5 AND 120),
    moderate_points INT NOT NULL CHECK(moderate_points BETWEEN 1 AND 14),
    moderate_buffer INT NOT NULL CHECK(moderate_buffer BETWEEN 0 AND 60),
    moderate_transfer INT NOT NULL CHECK(moderate_transfer BETWEEN 5 AND 120),
    intense_points INT NOT NULL CHECK(intense_points BETWEEN 1 AND 14),
    intense_buffer INT NOT NULL CHECK(intense_buffer BETWEEN 0 AND 60),
    intense_transfer INT NOT NULL CHECK(intense_transfer BETWEEN 5 AND 120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    created_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    reason VARCHAR(500) NOT NULL CHECK(btrim(reason)<>''),
    rollback_of BIGINT REFERENCES planner_profiles(version),
    CHECK(interests+rating+reviews+proximity+budget+group_weight+diversity+season=100),
    CHECK(slow_points<=moderate_points AND moderate_points<=intense_points),
    CHECK(slow_buffer>=moderate_buffer AND moderate_buffer>=intense_buffer),
    CHECK(slow_transfer<=moderate_transfer AND moderate_transfer<=intense_transfer),
    CHECK(rollback_of IS NULL OR rollback_of<version)
);
INSERT INTO planner_profiles(version,interests,rating,reviews,proximity,budget,group_weight,
    diversity,season,smoothing_k,review_normalization,slow_points,slow_buffer,slow_transfer,
    moderate_points,moderate_buffer,moderate_transfer,intense_points,intense_buffer,intense_transfer,reason)
VALUES(1,30,15,10,15,10,10,5,5,5,'LOG_MAX',5,20,30,7,10,45,10,5,60,'Стартовые параметры ТЗ 0.4');
-- Historical jobs without a captured revision remain NULL, never invent a version for them.
ALTER TABLE ai_generation_jobs ADD COLUMN planner_profile_version BIGINT REFERENCES planner_profiles(version);


-- Do not keep identifying author/reason metadata if a former operator deletes their account.
-- The immutable scoring/pace parameters and version remain available to queued jobs.
CREATE FUNCTION erase_planner_profile_author() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    UPDATE planner_profiles SET created_by=NULL,reason='Автор удалён' WHERE created_by=OLD.id;
    RETURN OLD;
END;
$$;
CREATE TRIGGER erase_planner_profile_author BEFORE DELETE ON users
    FOR EACH ROW EXECUTE FUNCTION erase_planner_profile_author();
