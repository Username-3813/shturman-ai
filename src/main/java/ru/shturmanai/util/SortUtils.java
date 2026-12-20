package ru.shturmanai.util;

import ru.shturmanai.exception.BadRequestException;
import org.springframework.data.domain.Sort;

import java.util.Set;
import java.util.TreeSet;

public final class SortUtils {

    private SortUtils() {
    }

    public static Sort parse(String sort, Set<String> allowedFields) {
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        if (!allowedFields.contains(field)) {
            throw new BadRequestException("Недопустимое поле сортировки. Разрешены: "
                    + String.join(", ", new TreeSet<>(allowedFields)));
        }
        Sort.Direction direction = Sort.Direction.ASC;
        if (parts.length > 1) {
            String value = parts[1].trim();
            if (value.equalsIgnoreCase("desc")) {
                direction = Sort.Direction.DESC;
            } else if (!value.equalsIgnoreCase("asc")) {
                throw new BadRequestException("Направление сортировки: asc или desc");
            }
        }
        return Sort.by(direction, field);
    }
}