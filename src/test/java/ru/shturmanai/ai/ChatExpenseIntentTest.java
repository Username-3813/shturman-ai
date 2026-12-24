package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.BudgetCategory;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ChatExpenseIntentTest {
    private static BigDecimal amount(String text) {
        return ChatExpenseIntent.explicitAmount(text).orElseThrow();
    }
    private static ChatResponse.ExpenseSuggestion suggested(String amount,String category) {
        return new ChatResponse.ExpenseSuggestion(new BigDecimal(amount),category);
    }
    @Test
    void exactRublesAndKopecksWithGrouping() {
        assertEquals(new BigDecimal("1234.56"),amount("Потратил 1 234,56 ₽ на обед"));
        assertEquals(new BigDecimal("1000.00"),amount("Запиши расход 1\u202f000 рублей на музей"));
        assertEquals(new BigDecimal("15.50"),amount("Заплатили 15.50 RUB за метро"));
        assertEquals(new BigDecimal("650.00"),amount("Оплатила 650 руб. за ужин"));
    }
    @Test
    void explicitEnglishSpendingSupported() {
        assertEquals(new BigDecimal("150.00"),amount("We paid 150 RUB for lunch"));
    }
    @Test
    void refusesMissingCurrencyAndForeignMoney() {
        for(String text:List.of("Потратил 650 на обед","Потратил 650 USD","Потратил 650 евро",
                "Запиши расход 650 ₽ и доллары","Потратил 250 копеек"))
            assertTrue(ChatExpenseIntent.explicitAmount(text).isEmpty(),text);
    }
    @Test
    void rejectsNegativeZeroAndAmountsOutOfRange() {
        for(String text:List.of("Потратил -500 ₽","Потратил - 500 ₽","Потратил 0 ₽",
                "Потратил 10000000000 ₽","Потратил 1,001 ₽","Потратил +500 ₽"))
            assertTrue(ChatExpenseIntent.explicitAmount(text).isEmpty(),text);
    }
    @Test
    void rejectsMultipleAmountsAndArithmetic() {
        for(String text:List.of("Потратил 500 ₽ и 600 ₽","Купил 2 билета по 500 ₽",
                "Заплатили 500+600 ₽","Потратил в день 2 сумму 650 ₽","Потратил 500-600 ₽"))
            assertTrue(ChatExpenseIntent.explicitAmount(text).isEmpty(),text);
    }
    @Test
    void noProposalForQuestionsHypothesesOrNegation() {
        for(String text:List.of("Сколько стоит обед за 500 ₽?","Если я потратил 500 ₽","Не потратил 500 ₽",
                "Планирую оплатить 500 ₽", "Подтверждаю предыдущий расход 500 ₽", "500 ₽ на обед"))
            assertTrue(ChatExpenseIntent.explicitAmount(text).isEmpty(),text);
    }
    @Test
    void noLodgingOrIntercityTickets() {
        for(String text:List.of("Оплатил 5000 ₽ за гостиницу","Купил билет на поезд за 4000 ₽","Купил авиабилет за 10000 ₽"))
            assertTrue(ChatExpenseIntent.explicitAmount(text).isEmpty(),text);
    }
    @Test
    void modelCannotChangeAmountOrUseUnknownCategory() {
        var message="Потратил 650,01 ₽ на обед";
        var verified=ChatExpenseIntent.validate(message,suggested("650.01","FOOD")).orElseThrow();
        assertEquals(new BigDecimal("650.01"),verified.amount());
        assertEquals(BudgetCategory.FOOD,verified.category());
        assertTrue(ChatExpenseIntent.validate(message,suggested("650.00","FOOD")).isEmpty());
        assertTrue(ChatExpenseIntent.validate(message,suggested("650.011","FOOD")).isEmpty());
        assertTrue(ChatExpenseIntent.validate(message,suggested("650.01","HOTEL")).isEmpty());
        assertTrue(ChatExpenseIntent.validate("Сколько денег осталось?",suggested("650.01","FOOD")).isEmpty());
    }
}
