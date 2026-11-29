package com.araskos.ecommerce.common;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Map;

/** Turns simple query parameters (page, size, sort=price_desc) into a safe Pageable. */
public final class Paging {

    public static final int MAX_SIZE = 500;

    private Paging() {
    }

    /**
     * @param sortKey   a key such as "name_asc" or "price_desc"
     * @param allowed   maps the public sort keys to entity properties, so clients cannot sort by arbitrary fields
     * @param fallback  the sort used when the key is missing or unknown
     */
    public static Pageable of(Integer page, Integer size, String sortKey, Map<String, String> allowed, Sort fallback) {
        int p = page == null || page < 0 ? 0 : page;
        int s = size == null || size < 1 ? 20 : Math.min(size, MAX_SIZE);
        return PageRequest.of(p, s, toSort(sortKey, allowed, fallback));
    }

    private static Sort toSort(String key, Map<String, String> allowed, Sort fallback) {
        if (key == null || key.isBlank()) {
            return fallback;
        }
        int split = key.lastIndexOf('_');
        if (split < 0) {
            return fallback;
        }
        String property = allowed.get(key.substring(0, split));
        if (property == null) {
            return fallback;
        }
        Sort.Direction direction = key.endsWith("_desc") ? Sort.Direction.DESC : Sort.Direction.ASC;
        return Sort.by(direction, property).and(Sort.by(Sort.Direction.DESC, "id"));
    }
}
