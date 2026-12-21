package com.tripbora.web.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.DestinationDto;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationBookmarkService;
import com.tripbora.service.destination.DestinationLocalizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** MVC와 REST가 이미 골라 둔 여행지에 번역, 회원 북마크 및 댓글 수를 합성한다. */
@Service
@RequiredArgsConstructor
public class DestinationCardQuery {
    private final DestinationLocalizationService localization;
    private final DestinationBookmarkService bookmarks;
    private final DestinationCommentService comments;

    public List<DestinationDto> convertToDtoWithBookmark(List<Destination> destinations, Long userId) {
        return toCards(destinations, userId, null, Map.of());
    }

    public List<DestinationDto> convertToLocalizedDtoWithBookmark(
            List<Destination> destinations, Long userId, SupportedLanguage language, Map<Long, String> regionNames) {
        return toCards(destinations, userId, language == null ? SupportedLanguage.KOREAN : language,
                regionNames == null ? Map.of() : regionNames);
    }

    private List<DestinationDto> toCards(List<Destination> destinations, Long userId,
                                         SupportedLanguage language, Map<Long, String> regionNames) {
        List<Destination> rows = destinations == null ? List.of() : destinations;
        List<Long> ids = rows.stream().map(Destination::getId).filter(Objects::nonNull).distinct().toList();
        Map<Long, DestinationTranslation> translations = language == null ? Map.of()
                : localization.resolveLocalizedContentByDestinationIds(ids, language);
        var bookmarkedIds = bookmarks.findBookmarkedDestinationIds(userId, ids);
        var commentCounts = comments.countCommentsByDestinationIds(ids);

        return rows.stream().map(destination -> {
            Long id = destination.getId();
            var translation = id == null ? null : translations.get(id);
            var card = new DestinationDto();
            card.setId(id);
            card.setName(translation == null || translation.getName() == null
                    ? destination.getName() : translation.getName());
            card.setShortDescription(translation == null || translation.getShortDescription() == null
                    ? destination.getShortDescription() : translation.getShortDescription());
            card.setThumbnailPath(destination.getThumbnailPath());
            card.setCardPositionX(destination.getCardPositionX());
            card.setCardPositionY(destination.getCardPositionY());
            card.setRegionName(regionNames.getOrDefault(destination.getRegionId(), destination.getRegionName()));
            card.setBookmarked(id != null && bookmarkedIds.contains(id));
            card.setCommentCount(commentCounts.getOrDefault(id, 0));
            return card;
        }).collect(Collectors.toList());
    }
}
