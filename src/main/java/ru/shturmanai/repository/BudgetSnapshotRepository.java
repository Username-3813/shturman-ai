package ru.shturmanai.repository;

import ru.shturmanai.entity.BudgetSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface BudgetSnapshotRepository extends JpaRepository<BudgetSnapshot, Long> {

    Optional<BudgetSnapshot> findFirstByTripIdOrderByIdDesc(Long tripId);
}