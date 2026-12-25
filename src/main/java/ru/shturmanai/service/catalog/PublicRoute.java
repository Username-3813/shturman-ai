package ru.shturmanai.service.catalog;

import ru.shturmanai.ai.Pace;
import ru.shturmanai.ai.TravelerPreferences.Category;
import ru.shturmanai.entity.PointType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Публичные DTO. Ни исходные идентификаторы поездки/пользователя, ни даты поездки сюда не попадают. */
public final class PublicRoute {
    private PublicRoute() {}
    public enum Status { PENDING, PUBLISHED, REJECTED }
    public enum Season { WINTER, SPRING, SUMMER, AUTUMN }
    public enum GroupKind { SOLO, COUPLE, FAMILY, GROUP }
    public enum Sort { NEWEST, POPULAR, RATING, BUDGET_ASC }
    public enum Reason { PERSONAL_DATA, INACCURATE, INAPPROPRIATE, RIGHTS, OTHER }
    public enum Action { APPROVE, REJECT }

    public record Place(String dgisId,String name,PointType type) {}
    public record Day(int dayNumber,List<Place> places) {}
    public record Card(UUID id,String title,String description,String city,int durationDays,int attractionCount,
                       BigDecimal estimatedBudgetPerPerson,Integer budgetCompleteness,String currency,
                       Pace pace,Season season,GroupKind groupKind,Boolean familySuitable,List<Category> categories,
                       String coverUrl,Instant publishedAt,BigDecimal rating,long ratingCount,long favoriteCount,
                       boolean favorite,Integer myRating) {}
    public record Detail(Card card,List<Day> days) {}
    public record Submission(Status status,long sourceRouteVersion,Instant submittedAt,Instant decidedAt,
                             Reason moderationReason,Detail detail) {}
    public record Query(String q,String city,Integer minDays,Integer maxDays,BigDecimal maxBudget,
                        Category category,Pace pace,Season season,GroupKind groupKind,Boolean familySuitable,
                        BigDecimal minRating,Sort sort,int page,int size) {}
    public record Page<T>(List<T> content,int page,int size,boolean hasNext) {}
}
