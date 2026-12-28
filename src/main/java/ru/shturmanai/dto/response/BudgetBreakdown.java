package ru.shturmanai.dto.response;

import ru.shturmanai.entity.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record BudgetBreakdown(String currency,int adults,int children,BigDecimal plannedKnown,
                              BigDecimal confirmedPlanned,BigDecimal approximatePlanned,
                              int confirmedParts,int approximateParts,int unknownParts,
                              int remainingUnknownParts,int excludedCurrencyExpenses,
                              Integer completenessPercent,boolean forecastComplete,
                              BigDecimal unpaidKnown,BigDecimal factTotal,BigDecimal forecast,
                              Map<BudgetCategory,Category> categories, Map<String,Day> days,List<Article> articles) {
    public record Category(BigDecimal limit,BigDecimal plannedKnown,BigDecimal confirmedPlanned,
                           BigDecimal approximatePlanned,BigDecimal fact,BigDecimal unpaidKnown,
                           BigDecimal forecast,BigDecimal factMinusPlan,int unknownParts,
                           int remainingUnknownParts,boolean exceedsLimit) {}
    public record Day(BigDecimal plannedKnown,BigDecimal fact,BigDecimal unpaidKnown,
                      BigDecimal forecast,int remainingUnknownParts) {}
    public record Article(Long pointId,Long dayId,BudgetArticleKind kind,BudgetCategory category,String name,
                          BigDecimal rate,PriceTerms.Unit unit,BigDecimal childRate,PriceTerms.Quality quality,
                          CostSource source,String reference,LocalDate checkedOn,BigDecimal knownSubtotal,
                          int confirmedParts,int approximateParts,int unknownParts,
                          BigDecimal paid,boolean settled,BigDecimal unpaidKnown,int remainingUnknownParts,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                          ru.shturmanai.ai.DailyPlanningSettings.MealKind meal,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                          java.time.LocalTime mealStart) {
        public Article(Long pointId,Long dayId,BudgetArticleKind kind,BudgetCategory category,String name,
                       BigDecimal rate,PriceTerms.Unit unit,BigDecimal childRate,PriceTerms.Quality quality,
                       CostSource source,String reference,LocalDate checkedOn,BigDecimal knownSubtotal,
                       int confirmedParts,int approximateParts,int unknownParts,BigDecimal paid,boolean settled,
                       BigDecimal unpaidKnown,int remainingUnknownParts) {
            this(pointId,dayId,kind,category,name,rate,unit,childRate,quality,source,reference,checkedOn,knownSubtotal,
                    confirmedParts,approximateParts,unknownParts,paid,settled,unpaidKnown,remainingUnknownParts,null,null);
        }
        public Article withMeal(ru.shturmanai.ai.DailyAgenda.Block block) {
            return new Article(pointId,dayId,kind,category,name,rate,unit,childRate,quality,source,reference,checkedOn,
                    knownSubtotal,confirmedParts,approximateParts,unknownParts,paid,settled,unpaidKnown,remainingUnknownParts,
                    block.meal(),block.start());
        }
    }
}
