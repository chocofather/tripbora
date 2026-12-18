package com.tripbora.service.discovery;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.EventSlideDto;
import com.tripbora.dto.HomeFestivalDto;
import com.tripbora.dto.RecommendDestinationDto;
import com.tripbora.dto.SeasonDestinationDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.seo.SeoTextUtils;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.event.EventLocalizationService;
import com.tripbora.service.event.EventService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import com.tripbora.service.recommend.DestinationRecommendService;
import com.tripbora.service.recommend.PopularRecommendService;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** MVC와 REST에서 동일한 홈 카드 선택·표시 규칙을 사용한다. */
@Service
@RequiredArgsConstructor
public class HomeDiscoveryService {
    private static final int HOME_POPULAR_LIMIT = 5;
    private static final int HOME_HERO_LIMIT = 5;
    private static final int HOME_PROMOTION_LIMIT = 5;

    private final FestivalDetailService festivalDetailService;
    private final DestinationRecommendService recommendService;
    private final PopularRecommendService popularRecommendService;
    private final DestinationCardThumbnailService cardThumbnailService;
    private final DestinationImageService destinationImageService;
    private final DestinationViewClock viewClock;
    private final TravelInfoService travelInfoService;
    private final EventService eventService;
    private final EventLocalizationService eventLocalizationService;

    public HomeContent load(SupportedLanguage language) {
        LocalDate today = viewClock.today();
        var hero = travelInfoService.getHomeHeroItems(HOME_HERO_LIMIT, language);
        var promotions = promotionEvents(today, language);
        var festivals = festivalDetailService.getHomeFestivals(today, language);
        var landmarks = available(recommendService.findHomeLandmarks(language));
        var trending = available(recommendService.findTrendingDestinations(today, HOME_POPULAR_LIMIT, language));

        // 최근 조회 후보가 5개일 때만 사용한다. 부족한 경우 전체를 기존 국내 인기 목록으로 표시한다.
        boolean popularTrending = trending.size() == HOME_POPULAR_LIMIT;
        var fallback = popularTrending ? List.<RecommendDestinationDto>of()
                : available(popularRecommendService.findDomesticPopular(HOME_POPULAR_LIMIT, language));
        var displayedTrending = popularTrending ? trending : List.<SeasonDestinationDto>of();
        Set<String> protectedImages = destinationImageService.noDerivativeImageUrls(Stream.concat(
                Stream.concat(landmarks.stream(), displayedTrending.stream()).map(SeasonDestinationDto::getImageUrl),
                fallback.stream().map(RecommendDestinationDto::getImageUrl))
                .filter(Objects::nonNull).distinct().toList());

        prepareSeasonCards(landmarks, protectedImages, true);
        List<SeasonDestinationDto> popular;
        if (popularTrending) {
            prepareSeasonCards(trending, protectedImages, false);
            popular = trending;
        } else {
            preparePopularCards(fallback, protectedImages);
            popular = fallback.stream().map(HomeDiscoveryService::editorialCard).toList();
        }
        return new HomeContent(hero, promotions, festivals, landmarks, popularTrending, popular);
    }

    private List<EventSlideDto> promotionEvents(LocalDate today, SupportedLanguage language) {
        var events = eventService.getHomePromotionEvents(today, HOME_PROMOTION_LIMIT);
        return eventLocalizationService.localizeAll(events, language).stream()
                .map(event -> new EventSlideDto(event.getId(), event.getTitle(),
                        SeoTextUtils.summary(event.getDescription()), event.getEventImg()))
                .toList();
    }

    private void prepareSeasonCards(List<SeasonDestinationDto> cards, Set<String> protectedImages, boolean landmark) {
        cards.forEach(card -> {
            if (isProtected(protectedImages, card.getImageUrl())) card.setImageNoDerivatives(true);
        });
        cardThumbnailService.applyCardImages(cards,
                card -> card.isImageNoDerivatives() ? null : card.getImageUrl(),
                (card, image) -> {
                    card.setCardImageUrl(image.src());
                    card.setCardImageSrcset(image.srcset());
                    if (landmark) card.setCardImageCoverScale(image.coverScale(3, 4));
                    card.setSourceImageWidth(image.width());
                    card.setSourceImageHeight(image.height());
                });
    }

    private void preparePopularCards(List<RecommendDestinationDto> cards, Set<String> protectedImages) {
        cards.forEach(card -> {
            if (isProtected(protectedImages, card.getImageUrl())) card.setImageNoDerivatives(true);
        });
        cardThumbnailService.applyCardImages(cards,
                card -> card.isImageNoDerivatives() ? null : card.getImageUrl(),
                (card, image) -> {
                    card.setCardImageUrl(image.src());
                    card.setCardImageSrcset(image.srcset());
                    card.setSourceImageWidth(image.width());
                    card.setSourceImageHeight(image.height());
                });
    }

    private static boolean isProtected(Set<String> protectedImages, String url) {
        return url != null && protectedImages.contains(url);
    }

    private static SeasonDestinationDto editorialCard(RecommendDestinationDto popular) {
        var card = new SeasonDestinationDto();
        card.setId(popular.getId());
        card.setName(popular.getName());
        card.setImageUrl(popular.getImageUrl());
        card.setRegionId(popular.getRegionId());
        card.setRegionName(popular.getRegionName());
        card.setCardImageUrl(popular.getCardImageUrl());
        card.setCardImageSrcset(popular.getCardImageSrcset());
        card.setImageNoDerivatives(popular.isImageNoDerivatives());
        card.setCardPositionX(popular.getCardPositionX());
        card.setCardPositionY(popular.getCardPositionY());
        card.setSourceImageWidth(popular.getSourceImageWidth());
        card.setSourceImageHeight(popular.getSourceImageHeight());
        return card;
    }

    private static <T> List<T> available(List<T> cards) {
        return cards == null ? List.of() : cards;
    }

    public record HomeContent(List<TravelInfoListItemDto> hero, List<EventSlideDto> promotions,
                              List<HomeFestivalDto> festivals, List<SeasonDestinationDto> landmarks,
                              boolean popularTrending, List<SeasonDestinationDto> popular) {}
}
