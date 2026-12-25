package ru.shturmanai.service.demo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

/** Контракт отдельной игровой демонстрации; идентификаторы несовместимы с реальными поездками. */
public final class DemoModels {
    private DemoModels() {}
    public static final int MAX_POINTS=21;
    public static final int MAX_BUDGET=1_000_000;
    public static final String POINT_ID="demo-[a-z]+-d[1-7]-p[1-3]";
    public static final String NOTICE="Демонстрация. Названия, расписание, расходы, схема и погодные сценарии условные. "
            +"Данные не проверены 2ГИС и не предназначены для реальной навигации. Ответы ассистента подготовлены заранее.";

    public enum Kind { VISIT, FOOD }
    public enum Action {
        SET_BUDGET, REPLACE_POINT, REMOVE_POINT, RESTORE_POINT, MARK_VISITED, UNMARK_VISITED,
        PIN_POINT, UNPIN_POINT, RAIN_PREVIEW, RAIN_APPLY, RESET
    }
    public enum Weather { SIMULATED_CLEAR, SIMULATED_RAIN }

    public record Card(String id,String title,String city,int durationDays,int adults,int children,
                       String pace,int defaultBudgetRub,String description) {}
    public record Catalog(boolean demo,String notice,String mapMode,List<Card> templates,boolean enabled) {}

    /** Клиент передаёт только выборы из серверного шаблона, никаких произвольных мест/цен. */
    public record State(
            @NotBlank @Pattern(regexp="[a-z]{3,16}") String templateId,
            @NotNull @Min(0) @Max(MAX_BUDGET) Integer budgetRub,
            @NotNull @Size(max=MAX_POINTS) List<@NotBlank @Pattern(regexp=POINT_ID) String> replaced,
            @NotNull @Size(max=MAX_POINTS) List<@NotBlank @Pattern(regexp=POINT_ID) String> removed,
            @NotNull @Size(max=MAX_POINTS) List<@NotBlank @Pattern(regexp=POINT_ID) String> visited,
            @NotNull @Size(max=MAX_POINTS) List<@NotBlank @Pattern(regexp=POINT_ID) String> pinned,
            @Min(1) @Max(7) Integer rainDay
    ) {}
    public record Command(@NotNull @Valid State state,@NotNull Action action,
                          @Pattern(regexp=POINT_ID) String pointId,@Min(1) @Max(7) Integer dayNumber,
                          @Min(0) @Max(MAX_BUDGET) Integer budgetRub) {}
    public record Chat(@Valid State state,@NotBlank @Size(max=300) String message) {}
    public record Suggestion(Action action,String pointId,Integer dayNumber,Integer budgetRub,String label) {}

    /** x/y — условные координаты 0..100 для локальной схематической карты, не широта/долгота. */
    public record Point(String id,Kind kind,String name,String description,String startTime,String endTime,
                        int mapX,int mapY,boolean indoor,int costRub,int transferMinutes,int transferCostRub,
                        String transport,boolean replaced,boolean removed,boolean visited,boolean pinned,
                        String alternativeName,int alternativeCostRub) {}
    public record Day(int dayNumber,String title,Weather weather,List<Point> points) {}
    public record Budget(String currency,int limitRub,int plannedRub,int visitRub,int foodRub,int transportRub,
                         int remainingRub,boolean overBudget,String priceQuality) {}
    public record Change(String pointId,String beforeName,String afterName,int beforeCostRub,int afterCostRub) {}
    public record RainPreview(int dayNumber,List<Change> changes,List<String> protectedPointIds,
                              int beforePlannedRub,int afterPlannedRub) {}
    public record View(boolean demo,String notice,String mapMode,Card template,State state,List<Day> days,
                       Budget budget,String assistantMessage,RainPreview rainPreview,List<Suggestion> suggestions) {}
    /** В чате без выбранной поездки возвращается список вариантов, а не случайная поездка. */
    public record ChatResult(boolean demo,String notice,String message,View view,List<Card> templates) {}
}
