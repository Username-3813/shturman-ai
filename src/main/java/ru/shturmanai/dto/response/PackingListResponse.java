package ru.shturmanai.dto.response;

import ru.shturmanai.entity.PackingItem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

@Schema(description = "Чек-лист вещей поездки")
public record PackingListResponse(
        Long tripId,
        @Schema(description = "Пункты списка") List<ItemResponse> items,
        @Schema(description = "Сколько пунктов отмечено «взял»") long packedCount,
        @Schema(description = "Всего пунктов") long totalCount,
        @Schema(description = "Предупреждения последней AI-генерации") List<String> warnings
) {
    public static PackingListResponse of(Long tripId, List<ItemResponse> items, List<String> warnings) {
        long packed = items.stream().filter(ItemResponse::packed).count();
        return new PackingListResponse(tripId, items, packed, items.size(), warnings);
    }

    @Schema(description = "Пункт чек-листа")
    public record ItemResponse(
            Long id,
            String name,
            @Schema(description = "CLOTHES, HYGIENE, TECH, DOCUMENTS, MEDICINE, FOOD, OTHER") String category,
            int quantity,
            boolean packed,
            @Schema(description = "Источник: AI или USER") String source,
            @Schema(description = "Пояснение от нейросети, зачем вещь нужна") String note,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static ItemResponse from(PackingItem item) {
            return new ItemResponse(
                    item.getId(),
                    item.getName(),
                    item.getCategory().name(),
                    item.getQuantity(),
                    item.isPacked(),
                    item.getSource().name(),
                    item.getNote(),
                    item.getCreatedAt().toInstant(ZoneOffset.UTC),
                    item.getUpdatedAt().toInstant(ZoneOffset.UTC));
        }
    }
}
