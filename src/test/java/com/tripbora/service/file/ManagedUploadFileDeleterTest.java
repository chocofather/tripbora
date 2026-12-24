package com.tripbora.service.file;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.abort;

/** 업로드 루트 밖으로 나가는 삭제가 불가능한지, 이미 없는 파일이 성공인지의 계약. */
class ManagedUploadFileDeleterTest {

    private static final String DIARY_PHOTO = "diary-pages/11111111-2222-4333-8444-555555555555.jpg";
    private static final String DIARY_KEY = "/uploads/" + DIARY_PHOTO;

    @TempDir
    Path root;

    private Path uploadRoot;
    private Path diaryPrivateRoot;
    private ManagedUploadFileDeleter deleter;

    @BeforeEach
    void setUp() throws IOException {
        uploadRoot = Files.createDirectory(root.resolve("uploads"));
        diaryPrivateRoot = root.resolve("diary-private");
        for (String directory : new String[]{
                "profiles", "diary-covers", "diary-pages", "diary-cover-elements",
                "diary-cover-designs", "posts"}) {
            Files.createDirectory(uploadRoot.resolve(directory));
        }
        deleter = new ManagedUploadFileDeleter(uploadRoot.toString(),
                new DiaryPrivatePhotoStorage(new FileUploadService(uploadRoot.toString()),
                        uploadRoot.toString(), diaryPrivateRoot.toString()));
    }

    /**
     * 개인 다이어리 사진은 private 저장소에서 지워진다.
     * 회원 파기가 예전 경로만 보고 private 파일을 남기면 안 된다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "diary-covers", "diary-pages", "diary-cover-elements", "diary-cover-designs"})
    void aPrivateDiaryPhotoIsDeletedFromThePrivateRoot(String directory) throws IOException {
        String storageKey = "/uploads/" + directory
                + "/11111111-2222-4333-8444-555555555555.jpg";
        Path file = diaryPrivateRoot.resolve(directory)
                .resolve("11111111-2222-4333-8444-555555555555.jpg");
        Files.createDirectories(file.getParent());
        Files.createFile(file);

        assertThat(deleter.delete(storageKey))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.DELETED);
        assertThat(file).doesNotExist();
    }

    /** 아직 옮기지 않은 예전 파일도 같은 저장 키로 정리된다. */
    @Test
    void aLegacyDiaryPhotoStillInThePublicRootIsDeleted() throws IOException {
        String storageKey = "/uploads/diary-pages/11111111-2222-4333-8444-555555555555.jpg";
        Path legacy = uploadRoot.resolve("diary-pages")
                .resolve("11111111-2222-4333-8444-555555555555.jpg");
        Files.createFile(legacy);

        assertThat(deleter.delete(storageKey))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.DELETED);
        assertThat(legacy).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "profiles", "diary-covers", "diary-pages", "diary-cover-designs"})
    void aManagedFileIsDeletedFromDisk(String directory) throws IOException {
        Path file = Files.createFile(uploadRoot.resolve(directory).resolve("a.jpg"));

        assertThat(deleter.delete("/uploads/" + directory + "/a.jpg"))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.DELETED);
        assertThat(file).doesNotExist();
    }

    /** 이미 없으면 목표 상태가 이뤄진 것이라 재시도할 이유가 없다. */
    @Test
    void anAlreadyMissingFileIsNotAnError() throws IOException {
        assertThat(deleter.delete("/uploads/diary-pages/missing.jpg"))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.ALREADY_ABSENT);
    }

    @Test
    void traversalCannotReachOutsideTheUploadRoot() throws IOException {
        Path outside = Files.createFile(root.resolve("secret.txt"));

        assertThat(deleter.delete("/uploads/diary-pages/../../secret.txt"))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.REJECTED);
        assertThat(outside).exists();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/images/diary/stickers/travel/airplane.svg",
            "https://example.test/uploads/diary-pages/a.jpg",
            "/etc/passwd",
            "/uploads/diary-pages\\..\\..\\secret.txt",
            "/uploads/",
            "/uploads",
            "uploads/diary-pages/a.jpg"
    })
    void pathsOutsideTheUploadUrlSpaceAreRejected(String imageUrl) throws IOException {
        assertThat(deleter.delete(imageUrl))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.REJECTED);
    }

    @Test
    void nullIsRejected() throws IOException {
        assertThat(deleter.delete(null))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.REJECTED);
    }

    /**
     * 업로드 루트 밖을 가리키는 심볼릭 링크가 폴더로 들어와 있어도 대상 파일까지 지우지 않는다.
     * 링크 자체만 지워진다.
     */
    @Test
    void aSymlinkPointingOutsideDoesNotLeakTheDeletion() throws IOException {
        Path outside = Files.createFile(root.resolve("outside.jpg"));
        Path link = uploadRoot.resolve("diary-pages").resolve("link.jpg");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | IOException unsupported) {
            return; // 심볼릭 링크를 못 만드는 환경에서는 검증을 건너뛴다
        }

        assertThat(deleter.delete("/uploads/diary-pages/link.jpg"))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.DELETED);
        assertThat(link).doesNotExist();
        assertThat(outside).exists();
    }

    /** 담긴 폴더가 루트 밖을 가리키는 링크면 그 아래 파일은 손대지 않는다. */
    @Test
    void aSymlinkedDirectoryOutsideTheRootIsRejected() throws IOException {
        Path outsideDirectory = Files.createDirectory(root.resolve("outside-dir"));
        Path victim = Files.createFile(outsideDirectory.resolve("victim.jpg"));
        Path linkedDirectory = uploadRoot.resolve("diary-pages").resolve("linked");
        try {
            Files.createSymbolicLink(linkedDirectory, outsideDirectory);
        } catch (UnsupportedOperationException | IOException unsupported) {
            return;
        }

        assertThat(deleter.delete("/uploads/diary-pages/linked/victim.jpg"))
                .isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.REJECTED);
        assertThat(victim).exists();
    }

    /** 한쪽을 지우지 못해도 다른 쪽은 지우고 실패로 알린다. 다시 시도하면 남은 쪽만 지우고 끝난다. */
    @ParameterizedTest(name = "비공개 파일 삭제 실패={0}")
    @ValueSource(booleans = {true, false})
    void aDiaryPhotoCopyThatCannotBeDeletedIsAFailureUntilItIsGone(boolean privateBlocked) throws IOException {
        Path privateCopy = photo(diaryPrivateRoot);
        Path legacyCopy = photo(uploadRoot);
        Path blocked = privateBlocked ? privateCopy : legacyCopy;
        Path other = privateBlocked ? legacyCopy : privateCopy;

        try (Closeable ignored = blockDeletion(blocked)) {
            assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);
            assertThat(blocked).exists();
            assertThat(other).doesNotExist();

            assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);
            assertThat(blocked).exists();
        }

        assertThat(deleter.delete(DIARY_KEY)).isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.DELETED);
        assertThat(blocked).doesNotExist();
        assertThat(deleter.delete(DIARY_KEY)).isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.ALREADY_ABSENT);
    }

    /** 저장소나 폴더를 아직 만들지 않은 경우까지, 두 곳 모두 파일이 없을 때만 이미 없는 것으로 본다. */
    @Test
    void aDiaryPhotoMissingFromBothRootsIsAlreadyAbsent() throws IOException {
        assertThat(diaryPrivateRoot).doesNotExist();
        assertThat(deleter.delete(DIARY_KEY)).isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.ALREADY_ABSENT);

        Files.createDirectories(diaryPrivateRoot.resolve("diary-pages"));
        assertThat(deleter.delete(DIARY_KEY)).isEqualTo(ManagedUploadFileDeleter.DeletionOutcome.ALREADY_ABSENT);
    }

    /** 사진 자리에 폴더가 있으면 비어 있더라도 지우지 않고 실패로 알린다. */
    @ParameterizedTest(name = "사진 자리의 폴더, 비공개 저장소={0}")
    @ValueSource(booleans = {true, false})
    void aFolderInPlaceOfADiaryPhotoIsAFailureAndIsKept(boolean inPrivateRoot) throws IOException {
        Path folder = Files.createDirectories((inPrivateRoot ? diaryPrivateRoot : uploadRoot).resolve(DIARY_PHOTO));

        assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);

        assertThat(folder).isDirectory();
    }

    /** 사진 자리의 링크는 따라가지도 지우지도 않는다. */
    @ParameterizedTest(name = "사진 자리의 링크, 비공개 저장소={0}")
    @ValueSource(booleans = {true, false})
    void aLinkInPlaceOfADiaryPhotoIsAFailureAndItsTargetIsKept(boolean inPrivateRoot) throws Exception {
        Path outsideFolder = Files.createDirectory(root.resolve("outside-folder"));
        Path outside = Files.writeString(outsideFolder.resolve("outside.jpg"), "outside");
        Path link = (inPrivateRoot ? diaryPrivateRoot : uploadRoot).resolve(DIARY_PHOTO);
        Files.createDirectories(link.getParent());
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | IOException unsupported) {
            linkFolder(link, outsideFolder);
        }
        try {
            assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);

            assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isTrue();
            assertThat(outside).hasContent("outside");
        } finally {
            Files.deleteIfExists(link);
        }
    }

    /** 사진 폴더가 저장소 밖을 가리키면 같은 이름의 파일이 있든 없든 실패이며 밖의 파일은 남는다. */
    @ParameterizedTest(name = "밖으로 연결된 사진 폴더, 비공개 저장소={0}")
    @ValueSource(booleans = {true, false})
    void aDiaryFolderLinkedOutsideTheRootIsAFailureAndTheOutsideFileIsKept(boolean inPrivateRoot)
            throws Exception {
        Path outsideFolder = Files.createDirectory(root.resolve("outside-folder"));
        Path folder = (inPrivateRoot ? diaryPrivateRoot : uploadRoot).resolve("diary-pages");
        Files.createDirectories(folder.getParent());
        Files.deleteIfExists(folder);
        linkFolder(folder, outsideFolder);
        try {
            assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);

            Path victim = Files.writeString(outsideFolder.resolve(Path.of(DIARY_PHOTO).getFileName()), "outside");
            assertThatThrownBy(() -> deleter.delete(DIARY_KEY)).isInstanceOf(IOException.class);
            assertThat(victim).hasContent("outside");
        } finally {
            Files.delete(folder);
        }
    }

    /** 일반 일기 기능이 쓰는 삭제는 정리 실패를 예외로 알리지 않는 기존 동작을 유지한다. */
    @Test
    void theOrdinaryDiaryDeletionStillIgnoresCleanupFailures() throws IOException {
        var storage = new DiaryPrivatePhotoStorage(new FileUploadService(uploadRoot.toString()),
                uploadRoot.toString(), diaryPrivateRoot.toString());
        Path privateCopy = photo(diaryPrivateRoot);
        Path legacyCopy = photo(uploadRoot);

        try (Closeable ignored = blockDeletion(privateCopy)) {
            assertThat(storage.delete(DIARY_KEY)).isTrue();
            assertThat(legacyCopy).doesNotExist();
            assertThat(storage.delete(DIARY_KEY)).isFalse();
            assertThat(privateCopy).exists();
        }
        Files.delete(privateCopy);
        Files.createDirectory(privateCopy);
        assertThat(storage.delete(DIARY_KEY)).isFalse();
    }

    private Path photo(Path storageRoot) throws IOException {
        Path file = storageRoot.resolve(DIARY_PHOTO);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "photo");
    }

    /** 파일은 그대로 두고 삭제만 실패하게 한다. Windows는 열린 파일, 그 밖은 쓰기 권한이 없는 폴더로 재현한다. */
    private static Closeable blockDeletion(Path file) throws IOException {
        if (File.separatorChar == '\\') {
            return new FileInputStream(file.toFile());
        }
        Path folder = file.getParent();
        var original = Files.getPosixFilePermissions(folder);
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"));
        if (Files.isWritable(folder)) {
            Files.setPosixFilePermissions(folder, original);
            abort("폴더 권한이 적용되지 않는 계정");
        }
        return () -> Files.setPosixFilePermissions(folder, original);
    }

    /** 링크를 만들 권한이 없는 Windows에서는 권한이 필요 없는 junction을 쓴다. */
    private static void linkFolder(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException unsupported) {
            if (File.separatorChar != '\\' || new ProcessBuilder(
                    "cmd.exe", "/c", "mklink", "/J", link.toString(), target.toString()).start().waitFor() != 0) {
                abort("폴더 링크를 만들 수 없는 환경");
            }
        }
    }
}
