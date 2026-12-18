package com.tripbora.controller.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.DestinationCatalogApiSecurity;
import com.tripbora.security.TravelInfoApiSecurity;
import com.tripbora.service.destination.DestinationCommonsImageManagementService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationKtoImageManagementService;
import com.tripbora.service.destination.DestinationNotFoundException;
import com.tripbora.service.destination.DestinationPixabayImageManagementService;
import com.tripbora.service.destination.DestinationSaveOrchestrationService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.travelinfo.FestivalRegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;

import static com.tripbora.controller.admin.AdminExternalImportInput.rejectQuery;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;
import static com.tripbora.security.IngestionApiRoutes.*;

/** 화면에서만 보내던 공급자 등록과 이미지 추가를 기존 서비스로 전달한다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminExternalImportController {
    private final AdminExternalImportInput input;
    private final AdminTravelInfoInput festivalInput;
    private final DestinationSaveOrchestrationService registration;
    private final DestinationService destinations;
    private final DestinationImageService images;
    private final DestinationKtoImageManagementService kto;
    private final DestinationCommonsImageManagementService commons;
    private final DestinationPixabayImageManagementService pixabay;
    private final FestivalRegistrationService festivals;

    @PostMapping(path = DESTINATION_IMPORT, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> importDestination(@RequestBody byte[] body, HttpServletRequest request,
                                                      @AuthenticationPrincipal CustomUserDetails admin) {
        rejectQuery(request);
        return register(body, null, admin.getId());
    }

    @PostMapping(path = DESTINATION_IMPORT, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> importDestinationWithUploads(@RequestPart("import") byte[] body,
                    @RequestPart(value = "images", required = false) MultipartFile[] images,
                    HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        rejectQuery(request);
        return register(body, images, admin.getId());
    }

    private ResponseEntity<Created> register(byte[] body, MultipartFile[] files, Long actor) {
        var command = input.destination(body);
        command.form().setImages(files);
        Long id = registration.registerDestination(command.form(), actor, command.ktoPhotos());
        return created(DestinationCatalogApiSecurity.DESTINATIONS, id, null);
    }

    @PostMapping(path = FESTIVAL_IMPORT, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> importFestival(@RequestBody byte[] body, HttpServletRequest request,
                                                  @AuthenticationPrincipal CustomUserDetails admin) {
        rejectQuery(request);
        var form = festivalInput.readExternalFestival(body);
        var result = festivals.create(form, admin.getId());
        return created(TravelInfoApiSecurity.FESTIVALS, result.festivalId(), result.imageWarning());
    }

    @GetMapping(IMAGE_OPTIONS)
    public ResponseEntity<AdminExternalImageOptions> imageOptions(@PathVariable String destinationId,
                                                                  HttpServletRequest request) {
        rejectQuery(request);
        long id = existingDestination(destinationId);
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL)
                .body(AdminExternalImageOptions.load(id, images.getImages(id), commons, pixabay));
    }

    @PostMapping(path = IMAGE_IMPORT + "/kto", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> addKto(@PathVariable String destinationId, @RequestBody byte[] body,
                                       HttpServletRequest request) {
        rejectQuery(request);
        var photos = input.ktoSelection(body);
        kto.addPhotos(existingDestination(destinationId), photos);
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    @PostMapping(path = IMAGE_IMPORT + "/commons", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Added> addCommons(@PathVariable String destinationId, @RequestBody byte[] body,
                                            HttpServletRequest request) {
        rejectQuery(request);
        var selection = input.commonsSelection(body);
        return added(commons.addPhotos(existingDestination(destinationId), selection));
    }

    @PostMapping(path = IMAGE_IMPORT + "/pixabay", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Added> addPixabay(@PathVariable String destinationId, @RequestBody byte[] body,
                                            HttpServletRequest request) {
        rejectQuery(request);
        var ids = input.pixabaySelection(body);
        return added(pixabay.addPhotos(existingDestination(destinationId), ids));
    }

    private long existingDestination(String destinationId) {
        long id = CourseCatalogQuery.requiredPublicId(destinationId, "destinationId");
        if (destinations.findById(id) == null) throw new DestinationNotFoundException();
        return id;
    }

    private static ResponseEntity<Created> created(String path, Long id, String warning) {
        return ResponseEntity.created(URI.create(path + "/" + id)).cacheControl(CACHE_CONTROL)
                .body(new Created(id.toString(), warning));
    }

    private static ResponseEntity<Added> added(int count) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(new Added(count));
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Created(String id, String imageWarning) {}

    record Added(int added) {}
}
