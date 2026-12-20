package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

@Schema(description = "Страница результатов")
public record PageResponse<T>(
        List<T> content,
        @Schema(description = "Номер страницы, начиная с 0") int page,
        @Schema(description = "Размер страницы") int size,
        @Schema(description = "Всего элементов") long totalElements,
        @Schema(description = "Всего страниц") int totalPages
) {
    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}