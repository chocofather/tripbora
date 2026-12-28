package com.tripbora.controller.discovery;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.EventSlideDto;
import com.tripbora.dto.GlobalSearchPage;
import com.tripbora.dto.GlobalSearchResultDto;
import com.tripbora.dto.HomeFestivalDto;
import com.tripbora.dto.SeasonDestinationDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.service.discovery.HomeDiscoveryService.HomeContent;
import com.tripbora.service.file.PublicImageUrls;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static com.tripbora.web.PublicContentResponse.id;

/** 홈과 검색에서 표시하는 공개 필드만 고르고 회원·저장 모델은 반환하지 않는다. */
final class DiscoveryApiView {
    private DiscoveryApiView() {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record SearchPage(String query, String type, List<SearchItem> results, long totalCount, int currentPage,
                      int pageSize, int totalPages, int pageStart, int pageEnd) {
        static SearchPage from(GlobalSearchPage page) {
            return new SearchPage(page.query(), page.type(), page.results().stream().map(SearchItem::from).toList(),
                    page.totalCount(), page.currentPage(), page.pageSize(), page.totalPages(),
                    page.pageStart(), page.pageEnd());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record SearchItem(String id, String type, String title, String summary, String detailUrl,
                      String thumbnailUrl, boolean imageNoDerivatives, Instant createdAt,
                      LocalDate startDate, LocalDate endDate) {
        static SearchItem from(GlobalSearchResultDto row) {
            boolean event = "event".equals(row.getType());
            String thumbnail = event || "destination".equals(row.getType()) ? image(row.getThumbnailUrl()) : null;
            return new SearchItem(DiscoveryApiView.key(row.getId()), row.getType(), row.getTitle(), row.getSummary(),
                    row.getDetailUrl(), thumbnail, thumbnail != null && row.isImageNoDerivatives(),
                    event || row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(),
                    event ? row.getStartDate() : null, event ? row.getEndDate() : null);
        }
    }

    record Home(List<Hero> hero, List<Promotion> promotions, List<Festival> festivals,
                List<DestinationCard> landmarks, boolean popularTrending, List<DestinationCard> popular) {
        static Home from(HomeContent content) {
            return new Home(content.hero().stream().map(Hero::from).toList(),
                    content.promotions().stream().map(Promotion::from).toList(),
                    content.festivals().stream().map(Festival::from).toList(),
                    content.landmarks().stream().map(DestinationCard::from).toList(),
                    content.popularTrending(), content.popular().stream().map(DestinationCard::from).toList());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Hero(String id, String title, String categoryName, String thumbnailUrl, String detailUrl) {
        static Hero from(TravelInfoListItemDto row) {
            return new Hero(key(row.getId()), row.getTitle(), row.getCategoryName(), image(row.getThumbnailUrl()),
                    "/travel-info/" + row.getId());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Promotion(String id, String title, String description, String imageUrl, String detailUrl) {
        static Promotion from(EventSlideDto row) {
            return new Promotion(key(row.getId()), row.getTitle(), row.getDescription(), image(row.getEventImg()),
                    "/events/" + row.getId());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Festival(String id, String title, String location, String eventStatus, LocalDate startDate, LocalDate endDate,
                    String thumbnailUrl, String detailUrl) {
        static Festival from(HomeFestivalDto row) {
            return new Festival(key(row.getId()), row.getTitle(), row.getLocation(), row.getEventStatus(),
                    row.getStartDate(), row.getEndDate(), image(row.getThumbnailUrl()), "/festivals/" + row.getId());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record DestinationCard(String id, String name, String parentRegionName, String regionName, String detailUrl,
                           String imageUrl, String cardImageUrl, String cardImageSrcset, boolean imageNoDerivatives,
                           int cardPositionX, int cardPositionY, Integer sourceImageWidth, Integer sourceImageHeight,
                           double cardImageCoverScale) {
        static DestinationCard from(SeasonDestinationDto row) {
            String source = image(row.getImageUrl());
            boolean protectedImage = source != null && row.isImageNoDerivatives();
            String cardImage = source == null || protectedImage ? null : image(row.getCardImageUrl());
            return new DestinationCard(key(row.getId()), row.getName(), row.getParentRegionName(), row.getRegionName(),
                    "/destinations/" + row.getId(), source, cardImage, cardImage == null ? null : row.getCardImageSrcset(),
                    protectedImage, row.getCardPositionX(), row.getCardPositionY(),
                    source == null ? null : row.getSourceImageWidth(), source == null ? null : row.getSourceImageHeight(),
                    row.getCardImageCoverScale());
        }
    }

    private static String image(String value) {
        return PublicImageUrls.publicOrNull(value);
    }

    private static String key(Long value) {
        return id(value);
    }
}
