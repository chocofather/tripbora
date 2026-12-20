package com.tripbora.discovery.web;

import com.tripbora.model.CountryCategory;
import com.tripbora.service.category.CountryCategoryService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.stream.LongStream;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RouletteRegionControllerTest {
    private final CountryCategoryService regions = mock(CountryCategoryService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RouletteRegionController(regions)).build();

    @Test
    void returnsRootsAndChildrenInServiceOrder() throws Exception {
        when(regions.getContinentRoots()).thenReturn(List.of(region(7L, 1), region(4L, 1)));
        when(regions.getRegionsByParentId(7L)).thenReturn(List.of(region(12L, 2), region(10L, 2)));

        mvc.perform(get("/api/roulette-region/roots")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(7))
                .andExpect(jsonPath("$[1].id").value(4));
        mvc.perform(get("/api/roulette-region/children/7")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(12))
                .andExpect(jsonPath("$[1].id").value(10));
    }

    @Test
    void returnsRootIdListsAndEmptyChildren() throws Exception {
        when(regions.getDomesticRootIds()).thenReturn(List.of(4L));
        when(regions.getOverseasRootIds()).thenReturn(List.of(7L, 9L));
        when(regions.getRegionsByParentId(99L)).thenReturn(List.of());

        mvc.perform(get("/api/roulette-region/domestic-roots")).andExpect(status().isOk())
                .andExpect(content().json("[4]"));
        mvc.perform(get("/api/roulette-region/overseas-roots")).andExpect(status().isOk())
                .andExpect(content().json("[7,9]"));
        mvc.perform(get("/api/roulette-region/children/99")).andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void randomOverseasUsesTheExistingDefaultLimitAndExcludesNonCountries() throws Exception {
        var ids = LongStream.rangeClosed(10, 27).boxed().toList();
        when(regions.getOverseasRootIds()).thenReturn(List.of(7L));
        when(regions.getAllRegionIdsUnder(7L)).thenReturn(ids);
        when(regions.getRegionsByIds(ids)).thenReturn(ids.stream()
                .map(id -> region(id, id == 27L ? 3 : 2)).toList());

        mvc.perform(get("/api/roulette-region/random-overseas")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(15))
                .andExpect(jsonPath("$[?(@.depth != 2)]").isEmpty());
        mvc.perform(get("/api/roulette-region/random-overseas").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void randomOverseasReturnsEmptyWhenThereAreNoRegions() throws Exception {
        when(regions.getOverseasRootIds()).thenReturn(List.of());
        when(regions.getRegionsByIds(List.of())).thenReturn(List.of());

        mvc.perform(get("/api/roulette-region/random-overseas")).andExpect(status().isOk())
                .andExpect(content().json("[]"));
        verify(regions).getRegionsByIds(List.of());
    }

    private static CountryCategory region(long id, int depth) {
        var region = new CountryCategory();
        region.setId(id);
        region.setDepth(depth);
        return region;
    }
}
