package com.tripbora.dto;

import com.tripbora.model.DiaryCoverLibraryElement;
import com.tripbora.model.DiaryCoverLibraryItem;

import java.util.List;
import java.util.Map;

public record DiaryCoverLibraryPageDto(
        List<DiaryCoverLibraryItem> items,
        Map<Long, List<DiaryCoverLibraryElement>> elementsByItem,
        DiaryCoverLibrarySort sort,
        int currentPage,
        int totalPages,
        int totalCount,
        int pageSize) {

    public String sortParam() {
        return sort == null || sort == DiaryCoverLibrarySort.DEFAULT ? null : sort.name();
    }

    public List<DiaryCoverLibrarySort> sortOptions() {
        return DiaryCoverLibrarySort.options();
    }
}
