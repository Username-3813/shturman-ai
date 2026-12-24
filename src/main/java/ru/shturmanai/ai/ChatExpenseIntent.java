package ru.shturmanai.ai;

import ru.shturmanai.entity.BudgetCategory;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Pattern;

/** Один уже совершённый расход, указанная пользователем сумма в рублях. Не парсим расчётные выражения. */
public final class ChatExpenseIntent {
    private static final BigDecimal MAX = new BigDecimal("9999999999.99");
    private static final Pattern ACTION = Pattern.compile(
            "(?iuU)\\b(?:потратил(?:а|и)?|заплатил(?:а|и)?|оплатил(?:а|и)?|купил(?:а|и)?|"
            + "(?:запиши(?:те)?|добавь(?:те)?|учти(?:те)?|зафиксируй(?:те)?)\\s+(?:фактический\\s+)?расход|"
            + "spent|paid|(?:record|add)\\s+(?:an?\\s+)?expense)\\b");
    private static final Pattern AMBIGUOUS = Pattern.compile(
            "(?iuU)\\?|\\b(?:не|если|сколько|пример|предположим|планирую|планируем|"
            + "буду|будем|вернул(?:а|и)?|вернули|возврат|not|if|would|will|refund|estimate|example)\\b");
    private static final Pattern AMOUNT = Pattern.compile(
            "(?iuU)(?<![\\p{L}\\p{N}.,+\\-−])((?:[0-9]{1,3}(?:[ \\u00a0\\u202f][0-9]{3})+|[0-9]+)"
            + "(?:[.,][0-9]{1,2})?)\\s*(?:₽|рублей|рубля|рубль|руб\\.?|RUB)(?![\\p{L}\\p{N}])");
    private static final Pattern OTHER_NUMBER = Pattern.compile("\\p{N}");
    private static final Pattern SIGN = Pattern.compile("[+−-]\\s*$");
    private static final Pattern FOREIGN = Pattern.compile(
            "(?iuU)[$€£¥₸₴₿]|\\b(?:USD|EUR|GBP|KZT|BYN|CNY|JPY|TRY|UAH|GEL|"
            + "доллар\\p{L}*|евро|тенге|юан\\p{L}*|копе\\p{L}*)\\b");

    private static final Pattern OUTSIDE_BUDGET = Pattern.compile(
            "(?iuU)\\b(?:проживани\\p{L}*|отел\\p{L}*|гостиниц\\p{L}*|хостел\\p{L}*|"
            + "авиабилет\\p{L}*|самол[её]т\\p{L}*|междугородн\\p{L}*|билет\\p{L}*\\s+на\\s+поезд|hotel|flight|accommodation)\\b");
    private ChatExpenseIntent() {}
    public record Validated(BigDecimal amount, BudgetCategory category) {}

    public static boolean mentionsExpense(String message) {
        return message != null && message.length()<=2000 && ACTION.matcher(message).find();
    }

    public static boolean wantsExpense(String message) {
        return mentionsExpense(message) && !AMBIGUOUS.matcher(message).find();
    }

    /** Не берём числа из истории, ответа ИИ, даты, количества билетов или суммы без валюты. */
    public static Optional<BigDecimal> explicitAmount(String message) {
        if (!wantsExpense(message) || FOREIGN.matcher(message).find() || OUTSIDE_BUDGET.matcher(message).find())
            return Optional.empty();
        var match=AMOUNT.matcher(message);
        if (!match.find()) return Optional.empty();
        String number=match.group(1).replace(" ","").replace("\u00a0","").replace("\u202f","").replace(',','.');
        String prefix=message.substring(0,match.start());
        String remainder=prefix+message.substring(match.end());
        if (OTHER_NUMBER.matcher(remainder).find() || match.find() || number.length()>13) return Optional.empty();
        // Не принимаем "- 500 ₽" и арифметические выражения.
        if (SIGN.matcher(prefix).find())
            return Optional.empty();
        try {
            BigDecimal amount=new BigDecimal(number);
            return amount.signum()>0 && amount.compareTo(MAX)<=0
                    ? Optional.of(amount.setScale(2)) : Optional.empty();
        } catch(IllegalArgumentException | ArithmeticException e) {
            return Optional.empty();
        }
    }

    public static Optional<Validated> validate(String message, ChatResponse.ExpenseSuggestion suggestion) {
        if (suggestion==null || suggestion.amount()==null || suggestion.category()==null
                || suggestion.amount().stripTrailingZeros().scale()>2) return Optional.empty();
        var amount=explicitAmount(message);
        if(amount.isEmpty() || amount.get().compareTo(suggestion.amount())!=0) return Optional.empty();
        try {
            return Optional.of(new Validated(amount.get(),BudgetCategory.valueOf(suggestion.category())));
        } catch(IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
