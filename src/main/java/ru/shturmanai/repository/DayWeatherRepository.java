package ru.shturmanai.repository;

import ru.shturmanai.entity.DayWeather;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DayWeatherRepository extends JpaRepository<DayWeather, Long> {
    List<DayWeather> findByTripIdOrderByDate(Long tripId);

    @Modifying(flushAutomatically = true)
    @Query("delete from DayWeather w where w.tripId = :tripId")
    void deleteAllForTrip(@Param("tripId") Long tripId);
}
