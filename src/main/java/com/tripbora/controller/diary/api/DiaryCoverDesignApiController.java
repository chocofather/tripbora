package com.tripbora.controller.diary.api;

import com.tripbora.model.DiaryCoverDesign;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.DiaryCoverDesignElementService;
import com.tripbora.service.diary.DiaryCoverDesignService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.tripbora.controller.diary.api.DiaryApiInput.id;
import static com.tripbora.controller.diary.api.DiaryView.*;
import static com.tripbora.security.DiaryApiSecurity.DESIGNS;

@RestController
@RequiredArgsConstructor
@RequestMapping(path = DESIGNS, produces = MediaType.APPLICATION_JSON_VALUE)
public class DiaryCoverDesignApiController {
    private final DiaryCoverDesignService designs;
    private final DiaryCoverDesignElementService elements;
    private final DiaryApiInput input;

    record Basics(String name, String baseCoverStyle, String backgroundColor) {}

    @GetMapping
    public ResponseEntity<List<Design>> list(@AuthenticationPrincipal CustomUserDetails member) {
        var rows = designs.getMyDesigns(member.getId());
        var byDesign = elements.getElementsByDesign(rows.stream().map(DiaryCoverDesign::getId).toList(), member.getId());
        return ok(rows.stream().map(row -> design(row, byDesign.getOrDefault(row.getId(), List.of()))).toList());
    }

    @GetMapping("/{designId}")
    public ResponseEntity<Design> detail(@PathVariable String designId, @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(designId);
        return ok(design(designs.getMyDesign(id, member.getId()), elements.getElements(id, member.getId())));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> create(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        var command = input.read(body, Basics.class);
        var row = new DiaryCoverDesign();
        row.setName(command.name());
        row.setBaseCoverStyle(command.baseCoverStyle());
        row.setBackgroundColor(command.backgroundColor());
        return created(DESIGNS, designs.create(member.getId(), row).getId());
    }

    @PutMapping(path = "/{designId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> update(@PathVariable String designId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails member) {
        var command = input.read(body, Basics.class);
        designs.updateBasics(id(designId), member.getId(), command.name(), command.baseCoverStyle(), command.backgroundColor());
        return done();
    }

    @DeleteMapping("/{designId}")
    public ResponseEntity<Void> delete(@PathVariable String designId, @AuthenticationPrincipal CustomUserDetails member) {
        designs.delete(id(designId), member.getId());
        return done();
    }
}
