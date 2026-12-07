package io.github.adiyaTakhell.common;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Set;

public final class PaginationUtils {

    public static final int MIN_PAGE_SIZE = 1;
    public static final int MAX_PAGE_SIZE = 100;

    private PaginationUtils() {
    }

    public static Pageable sanitizePageable(Pageable pageable, Set<String> allowedFields, String defaultField) {
        int page = Math.max(0, pageable.getPageNumber());
        int size = Math.clamp(pageable.getPageSize(), MIN_PAGE_SIZE, MAX_PAGE_SIZE);

        Sort sanitizedSort = Sort.by(Sort.Direction.DESC, defaultField);
        if (pageable.getSort().isSorted()) {
            for (Sort.Order order : pageable.getSort()) {
                if (allowedFields.contains(order.getProperty())) {
                    sanitizedSort = Sort.by(order.getDirection(), order.getProperty());
                    break;
                }
            }
        }
        if (sanitizedSort.getOrderFor("id") == null) {
            sanitizedSort = sanitizedSort.and(Sort.by(Sort.Direction.DESC, "id"));
        }
        return PageRequest.of(page, size, sanitizedSort);
    }
}
