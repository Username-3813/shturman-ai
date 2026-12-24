package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.Expense;

import java.util.List;
import java.util.Optional;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    List<Expense> findByTripIdOrderByCreatedAtDesc(Long tripId);

    boolean existsByRoutePointIdAndArticleKind(Long routePointId, ru.shturmanai.entity.BudgetArticleKind articleKind);

    Optional<Expense> findByIdAndTripId(Long id, Long tripId);
}
