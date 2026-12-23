package com.tripbora.service.file;

import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.PlanChangedException;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationThumbnailLicenseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DestinationThumbnailCacheCleanupConfirmationTest {
    @TempDir Path uploads;

    @Test
    void differentTargetWithSameCountAndSizeRequiresAnotherPreview() throws IOException {
        Path before = file("thumbnail-cache/destinations/v2/480/a.jpg");
        Path after = file("thumbnail-cache/destinations/v2/480/b.jpg");
        var licenses = mock(DestinationImageService.class);
        when(licenses.noDerivativeImageUrls(any())).thenReturn(Set.of("/uploads/destinations/a.jpg"))
                .thenReturn(Set.of("/uploads/destinations/b.jpg"));
        var service = new DestinationThumbnailCacheCleanupService(uploads.toString(), new DestinationThumbnailLicenseService(licenses));
        var preview = service.plan();
        assertThat(preview.fileCount()).isEqualTo(1);
        assertThat(preview.totalBytes()).isEqualTo(Files.size(after));

        assertThatThrownBy(() -> service.executeConfirmed(preview.fileCount(), preview.totalBytes(), preview.fingerprint()))
                .isInstanceOfSatisfying(PlanChangedException.class, changed -> {
                    assertThat(changed.getCurrentPlan().fileCount()).isEqualTo(preview.fileCount());
                    assertThat(changed.getCurrentPlan().totalBytes()).isEqualTo(preview.totalBytes());
                    assertThat(changed.getCurrentPlan().fingerprint()).isNotEqualTo(preview.fingerprint());
                });
        assertThat(before).exists();
        assertThat(after).exists();
    }

    @Test
    void sameSizePathReplacementIsRejectedByRestConfirmationButAllowedByMvcConfirmation() throws IOException {
        Path before = file("thumbnail-cache/destinations/v2/480/a.jpg");
        Path original = file("destinations/a.jpg");
        Path otherCache = file("thumbnail-cache/destinations/v3/480/a.jpg");
        var licenses = mock(DestinationImageService.class);
        when(licenses.noDerivativeImageUrls(any())).thenReturn(Set.of("/uploads/destinations/a.jpg"))
                .thenReturn(Set.of("/uploads/destinations/b.jpg"));
        var service = new DestinationThumbnailCacheCleanupService(uploads.toString(), new DestinationThumbnailLicenseService(licenses));
        var preview = service.plan();
        Path replacement = Files.move(before, before.resolveSibling("b.jpg"));

        assertThatThrownBy(() -> service.executeConfirmed(preview.fileCount(), preview.totalBytes(), preview.fingerprint()))
                .isInstanceOfSatisfying(PlanChangedException.class, changed -> {
                    assertThat(changed.getCurrentPlan().fileCount()).isEqualTo(preview.fileCount());
                    assertThat(changed.getCurrentPlan().totalBytes()).isEqualTo(preview.totalBytes());
                });
        assertThat(replacement).exists();

        var result = service.execute(preview.fileCount(), preview.totalBytes());
        assertThat(result.deleted()).extracting(target -> target.fileName()).containsExactly("b.jpg");
        assertThat(result.failed()).isEmpty();
        assertThat(replacement).doesNotExist();
        assertThat(original).hasContent("fixture");
        assertThat(otherCache).hasContent("fixture");
    }

    @Test
    void currentConfirmationDeletesOnlyTheLicensedCacheInsideTheTestDirectory() throws IOException {
        Path target = file("thumbnail-cache/destinations/v2/960/a.jpg");
        Path otherLicense = file("thumbnail-cache/destinations/v2/960/b.jpg");
        Path original = file("destinations/a.jpg");
        Path otherCache = file("thumbnail-cache/destinations/v3/960/a.jpg");
        var licenses = mock(DestinationImageService.class);
        when(licenses.noDerivativeImageUrls(any())).thenReturn(Set.of("/uploads/destinations/a.jpg"));
        var service = new DestinationThumbnailCacheCleanupService(uploads.toString(), new DestinationThumbnailLicenseService(licenses));
        var preview = service.plan();
        assertThat(target).exists();

        var result = service.executeConfirmed(preview.fileCount(), preview.totalBytes(), preview.fingerprint());
        assertThat(result.deleted()).hasSize(1);
        assertThat(result.failed()).isEmpty();
        assertThat(result.targetsGone()).isTrue();
        assertThat(result.originalsKept()).isTrue();
        assertThat(target).doesNotExist();
        assertThat(original).exists();
        assertThat(otherCache).exists();
        assertThat(otherLicense).exists();
    }

    private Path file(String relativePath) throws IOException {
        Path path = uploads.resolve(relativePath);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, "fixture");
    }
}
