package com.tripbora.web;

import com.tripbora.dto.AmenityDto;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationDto;
import com.tripbora.dto.DestinationGalleryImage;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.model.DestinationType;
import com.tripbora.model.DestinationSeason;
import com.tripbora.service.file.PublicImagePaths;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

/** 공개 카탈로그의 응답 필드를 저장 모델과 독립적으로 지정한다. */
public final class DestinationCatalogResponse {
    private DestinationCatalogResponse() {}

    public static String id(Number id) {
        return id == null ? null : id.toString();
    }

    public static String imageUrl(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            String path = uri.getPath();
            if (path == null || path.startsWith("//") || path.contains("\\") || path.contains(";")
                    || path.contains("%") || List.of(path.split("/")).stream()
                    .anyMatch(segment -> ".".equals(segment) || "..".equals(segment))) {
                return null;
            }
            if (uri.isAbsolute()) {
                boolean http = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
                boolean privatePath = path.startsWith("/diaries/")
                        || (path.startsWith("/uploads/") && !PublicImagePaths.isPublic(path));
                return http && uri.getHost() != null && uri.getUserInfo() == null && !privatePath ? value : null;
            }
            return uri.getRawAuthority() == null && PublicImagePaths.isPublic(path) ? value : null;
        } catch (IllegalArgumentException invalidUri) {
            return null;
        }
    }

    public record Page(List<Card> items, int page, int size, int totalPages, int totalCount,
                String type, String regionId, String categoryId, String sort) {}

    public record Card(String id, String name, String shortDescription, String regionName, String imageUrl,
                String cardImageUrl, String cardImageSrcset, double cardImageCoverScale, int cardPositionX,
                int cardPositionY, boolean noDerivatives, boolean bookmarked, int commentCount, String url) {
        public static Card from(DestinationDto dto) {
            return new Card(DestinationCatalogResponse.id(dto.getId()), dto.getName(), dto.getShortDescription(), dto.getRegionName(),
                    DestinationCatalogResponse.imageUrl(dto.getThumbnailPath()),
                    DestinationCatalogResponse.imageUrl(dto.getCardImageUrl()), dto.getCardImageSrcset(),
                    dto.getCardImageCoverScale(),
                    dto.getCardPositionX(), dto.getCardPositionY(), dto.isImageNoDerivatives(),
                    dto.isBookmarked(), dto.getCommentCount(), "/destinations/" + dto.getId());
        }
    }

    public record Region(String id, String parentId, String name, String code, Integer depth, String iconUrl) {}
    public record Category(String id, String name, Integer count) {}
    public record Filters(List<Region> regions, List<Category> categories) {}
    public record MapLocation(BigDecimal latitude, BigDecimal longitude, String googlePlaceId,
                       String countryCode, String googleMapsUrl) {}
    public record Detail(String id, String name, String shortDescription, String description, DestinationType type,
                  DestinationSeason season, String thumbnailUrl, List<Region> regionPath, List<Category> categories,
                  String mainCategoryId, MapLocation map, Details typeDetails, WikipediaSource wikipediaSource,
                  List<Image> representativeImages, String galleryUrl, int commentCount, String commentsUrl, List<Card> similar,
                  String url) {}

    public record WikipediaSource(String title, String url, String revisionId, String language, String variant,
                           String licenseName, String licenseUrl, String attribution, boolean modified) {
        public static WikipediaSource from(DestinationTranslationSource source) {
            return source == null ? null : new WikipediaSource(source.getSourceTitle(), source.getSourceUrl(),
                    id(source.getSourceRevisionId()), source.getSourceLanguage(), source.getSourceVariant(),
                    source.getLicenseName(), source.getLicenseUrl(), source.getAttributionText(),
                    source.isContentModified());
        }
    }

    public record Gallery(List<Image> items, String nextCursor, String previousCursor) {}

    public record Image(String id, String key, String url, boolean main, boolean slide, Integer orderIndex,
                 int cardPositionX, int cardPositionY, boolean noDerivatives, String provider,
                 String sourceTitle, String photographer, String licenseType, String licenseLabel, String licenseDetail,
                 String licenseUrl, String attribution, String attributionUrl, String reviewId, String reviewUrl) {
        public static Image from(DestinationImage image) {
            DestinationGalleryImage gallery = image instanceof DestinationGalleryImage item ? item : null;
            return new Image(DestinationCatalogResponse.id(image.getId()), gallery == null ? null : gallery.getGalleryKey(),
                    imageUrl(image.getImageUrl()), Boolean.TRUE.equals(image.getIsMain()), Boolean.TRUE.equals(image.getIsSlide()),
                    image.getOrderIndex(), image.getCardPositionX(), image.getCardPositionY(), image.isNoDerivatives(),
                    image.getSourceName(), image.getSourceTitle(), image.getPhotographer(), image.getLicenseType(),
                    image.getLicenseDisplay(), image.getLicenseDetail(), image.getSafeLicenseUrl(),
                    image.getCustomAttribution(), image.getAttributionUrl(),
                    gallery == null ? null : DestinationCatalogResponse.id(gallery.getReviewId()), gallery == null ? null : gallery.getReviewUrl());
        }
    }

    record Amenity(String id, String code, String name, String iconUrl) {
        static List<Amenity> from(List<AmenityDto> rows) {
            return rows == null ? List.of() : rows.stream().map(row ->
                    new Amenity(DestinationCatalogResponse.id(row.getId()), row.getCode(), row.getName(), imageUrl(row.getIconUrl()))).toList();
        }
    }

    public record Details(Attraction attraction, Accommodation accommodation, Restaurant restaurant,
                   Activity activity, Shop shop) {
        public static Details from(DestinationDetailDto dto) {
            var attraction = dto.getAttractionInfo();
            var accommodation = dto.getAccommodationInfo();
            var restaurant = dto.getRestaurantInfo();
            var activity = dto.getActivityInfo();
            var shop = dto.getShopInfo();
            return new Details(
                    attraction == null ? null : new Attraction(
                            attraction.getClosedDays(), attraction.getOpeningHours(), attraction.getAdmissionFee(),
                            attraction.getParkingAvailable(), attraction.getContactNumber(), attraction.getHomepageUrl(),
                            attraction.getGuide(), Amenity.from(dto.getAttractionAmenities())),
                    accommodation == null ? null : new Accommodation(
                            accommodation.getCheckinTime(), accommodation.getCheckoutTime(), accommodation.getRoomCount(),
                            accommodation.getRoomType(), accommodation.getStarRating(), accommodation.getBreakfastIncluded(),
                            accommodation.getParkingAvailable(), accommodation.getPetAllowed(), accommodation.getContactNumber(),
                            accommodation.getHomepageUrl(), accommodation.getEtc(), Amenity.from(dto.getAccommodationAmenities())),
                    restaurant == null ? null : new Restaurant(
                            restaurant.getMainMenu(), restaurant.getPriceRange(), restaurant.getOpeningHours(),
                            restaurant.getBreakTime(), restaurant.getClosedDays(), restaurant.getParkingAvailable(),
                            restaurant.getPetAllowed(), restaurant.getSeatCount(), restaurant.getTakeoutAvailable(),
                            restaurant.getDeliveryAvailable(), restaurant.getReservation(), restaurant.getContactNumber(),
                            restaurant.getHomepageUrl(), restaurant.getEtc(), Amenity.from(dto.getRestaurantAmenities())),
                    activity == null ? null : new Activity(
                            activity.getOpeningHours(), activity.getRequiredTime(), activity.getAdmissionFee(),
                            activity.getAgeLimit(), activity.getReservation(), activity.getEquipmentIncluded(),
                            activity.getParkingAvailable(), activity.getContactNumber(), activity.getHomepageUrl(),
                            activity.getGuide(), Amenity.from(dto.getActivityAmenities())),
                    shop == null ? null : new Shop(
                            shop.getClosedDays(), shop.getOpeningHours(), shop.getMainProducts(),
                            shop.getParkingAvailable(), shop.getContactNumber(), shop.getHomepageUrl(),
                            shop.getGuide(), Amenity.from(dto.getShopAmenities())));
        }
    }

    record Attraction(String closedDays, String openingHours, String admissionFee,
                     Boolean parkingAvailable, String contactNumber, String homepageUrl, String guide,
                     List<Amenity> amenities) {}

    record Accommodation(String checkinTime, String checkoutTime, Integer roomCount,
                        String roomType, Double starRating, Boolean breakfastIncluded, Boolean parkingAvailable,
                        Boolean petAllowed, String contactNumber, String homepageUrl, String etc,
                        List<Amenity> amenities) {}

    record Restaurant(String mainMenu, String priceRange, String openingHours,
                     String breakTime, String closedDays, Boolean parkingAvailable, Boolean petAllowed,
                     Integer seatCount, Boolean takeoutAvailable, Boolean deliveryAvailable, Boolean reservation,
                     String contactNumber, String homepageUrl, String etc, List<Amenity> amenities) {}

    record Activity(String openingHours, String requiredTime, String admissionFee,
                   String ageLimit, Boolean reservation, Boolean equipmentIncluded, Boolean parkingAvailable,
                   String contactNumber, String homepageUrl, String guide, List<Amenity> amenities) {}

    record Shop(String closedDays, String openingHours, String mainProducts,
               Boolean parkingAvailable, String contactNumber, String homepageUrl, String guide,
               List<Amenity> amenities) {}
}
