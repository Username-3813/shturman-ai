package ru.shturmanai.repository;

import ru.shturmanai.entity.WeatherAdvice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WeatherAdviceRepository extends JpaRepository<WeatherAdvice, Long> {

    Optional<WeatherAdvice> findFirstByTripIdOrderByIdDesc(Long tripId);
}
