package com.ecommerce.ordermanagement.api;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * A page of results with the paging details clients need to fetch the next one.
 *
 * @param content items on this page
 * @param page zero-based page number
 * @param size requested page size
 * @param totalElements total matching items
 * @param totalPages total pages
 * @param <T> item type
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    /**
     * Converts a Spring Data page.
     *
     * @param page the page
     * @param mapper maps each entity to its API form
     * @param <E> entity type
     * @param <T> API type
     * @return the API page
     */
    public static <E, T> PageResponse<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(), page.getNumber(),
                page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
