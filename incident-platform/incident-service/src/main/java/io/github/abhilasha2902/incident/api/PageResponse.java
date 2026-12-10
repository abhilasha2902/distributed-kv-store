package io.github.abhilasha2902.incident.api;

import java.util.List;

import org.springframework.data.domain.Page;

/** A small, stable JSON shape for paged results (instead of serialising Spring's Page directly). */
public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
