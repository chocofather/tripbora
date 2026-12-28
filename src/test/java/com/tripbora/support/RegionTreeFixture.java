package com.tripbora.support;

import com.tripbora.model.CountryCategory;
import com.tripbora.repository.category.CountryCategoryMapper;
import com.tripbora.service.category.CountryCategoryCache;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.file.FileUploadService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * DB 없이 실제 {@link CountryCategoryService} 로 지역을 조회하게 하는 작은 지역 트리.
 *
 * <p>Service 를 흉내 내지 않고 Mapper 만 바꾼다. 그래야 대한민국 ID 를 찾는 실제 규칙과
 * ID 를 찾지 못한 경우까지 화면 코드와 함께 확인할 수 있다. 조회 조건과 순서는 CountryCategoryMapper.xml 을 따른다.
 */
public final class RegionTreeFixture {

    public static final long KOREA = 7L;
    public static final long SEOUL = 38L;
    public static final long BUSAN = 39L;
    public static final long JONGNO = 235L;
    public static final long GANGSEO = 236L;
    public static final long ASIA = 1L;
    public static final long EUROPE = 2L;
    public static final long JAPAN = 8L;
    public static final long SINGAPORE = 9L;
    public static final long FRANCE = 20L;
    public static final long FUKUOKA = 101L;
    public static final long SAGA = 102L;
    public static final long PARIS = 120L;

    private final Map<Long, CountryCategory> regions = new TreeMap<>();
    private final CountryCategoryMapper mapper = mock(CountryCategoryMapper.class);

    /** 운영 기준 데이터와 같은 모양. 대한민국이 있고 ID 는 7 이다. */
    public static RegionTreeFixture standard() {
        return new RegionTreeFixture(KOREA);
    }

    /** 대한민국의 ID 만 다른 트리. 화면 코드가 7 에 기대지 않는지 본다. */
    public static RegionTreeFixture withKoreaId(long koreaId) {
        return new RegionTreeFixture(koreaId);
    }

    /** 대한민국을 최상위 국가로 찾지 못하는 트리. {@code getKoreaRootId()} 가 null 이다. */
    public static RegionTreeFixture withoutKoreaRoot() {
        RegionTreeFixture fixture = new RegionTreeFixture(KOREA);
        lenient().when(fixture.mapper.selectCourseCountries()).thenReturn(List.of());
        return fixture;
    }

    private RegionTreeFixture(long koreaId) {
        add(ASIA, "아시아", "AS", null, 1);
        add(EUROPE, "유럽", "EU", null, 1);
        add(koreaId, "대한민국", "KR", null, 1);
        add(JAPAN, "일본", "JP", ASIA, 2);
        add(SINGAPORE, "싱가포르", "SG", ASIA, 2);
        add(FRANCE, "프랑스", "FR", EUROPE, 2);
        add(SEOUL, "서울", "KR-11", koreaId, 3);
        add(BUSAN, "부산", "KR-26", koreaId, 3);
        add(FUKUOKA, "후쿠오카", null, JAPAN, 3);
        add(SAGA, "사가", null, JAPAN, 3);
        add(PARIS, "파리", null, FRANCE, 3);
        add(JONGNO, "종로구", null, SEOUL, 4);
        add(GANGSEO, "강서구", null, SEOUL, 4);

        lenient().when(mapper.selectCourseCountries()).thenReturn(List.of(
                regions.get(koreaId), regions.get(SINGAPORE), regions.get(JAPAN), regions.get(FRANCE)));
        lenient().when(mapper.selectById(any())).thenAnswer(call -> regions.get(call.<Long>getArgument(0)));
        // findByDepth 의 parentId 는 null 이면 조건에서 빠진다. 그 단계의 모든 지역이 나온다.
        lenient().when(mapper.findByDepth(anyInt(), any())).thenAnswer(call -> regions.values().stream()
                .filter(region -> region.getDepth().equals(call.<Integer>getArgument(0)))
                .filter(region -> call.getArgument(1) == null || call.getArgument(1).equals(region.getParentId()))
                .toList());
        lenient().when(mapper.selectByParentId(any())).thenAnswer(call -> regions.values().stream()
                .filter(region -> Objects.equals(call.getArgument(0), region.getParentId())).toList());
        // parent_id = NULL 은 SQL 에서 참이 되지 않는다.
        lenient().when(mapper.selectByParentIdAndDepth(any(), anyInt())).thenAnswer(call -> regions.values().stream()
                .filter(region -> call.getArgument(0) != null && call.getArgument(0).equals(region.getParentId()))
                .filter(region -> region.getDepth().equals(call.<Integer>getArgument(1))).toList());
        lenient().when(mapper.findAllRegionIdsUnder(any())).thenAnswer(call -> {
            List<Long> ids = new ArrayList<>();
            collect(call.getArgument(0), ids);
            return ids;
        });
    }

    public CountryCategoryMapper mapper() {
        return mapper;
    }

    /** 호출 여부를 확인할 수 있도록 매번 빈 캐시로 새로 만든다. */
    public CountryCategoryService service() {
        return new CountryCategoryService(mapper, mock(FileUploadService.class), new CountryCategoryCache());
    }

    private void collect(Long id, List<Long> ids) {
        if (!regions.containsKey(id)) {
            return;
        }
        ids.add(id);
        regions.values().stream().filter(region -> id.equals(region.getParentId()))
                .forEach(region -> collect(region.getId(), ids));
    }

    private void add(long id, String name, String code, Long parentId, int depth) {
        CountryCategory region = new CountryCategory();
        region.setId(id);
        region.setRegionName(name);
        region.setCode(code);
        region.setParentId(parentId);
        region.setDepth(depth);
        region.setIconPath("/uploads/icons/" + id + ".png");
        regions.put(id, region);
    }
}
