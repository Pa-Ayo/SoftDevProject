package com.paayo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.cloudinary.Cloudinary;
import com.paayo.exception.ValidationException;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

/** Unit validation for TC-16; Cloudinary network persistence requires integration credentials. */
@Tag("tc-16")
class ImageStorageServiceTest {
    private ImageStorageService service;

    @BeforeEach
    void setUp() {
        service = new ImageStorageService(mock(Cloudinary.class), DataSize.ofMegabytes(5),
                List.of("image/jpeg", "image/png", "image/webp"));
    }

    @Test
    void tc16a_validJpegSignatureAndMimeTypeAreAccepted() {
        byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0x00, 0x01};
        MockMultipartFile file = new MockMultipartFile("photo", "photo.jpg", "image/jpeg", jpeg);
        assertThatCode(() -> service.validatePhoto(file)).doesNotThrowAnyException();
    }

    @Test
    void tc16b_missingPhotoIsAllowedAndStoredAsNull() {
        assertThatCode(() -> service.validatePhoto(null)).doesNotThrowAnyException();
        assertThat(service.storePhoto(null)).isNull();
        assertThat(service.storePhoto(new MockMultipartFile("photo", new byte[0]))).isNull();
    }

    @Test
    void tc16c_disallowedFileTypeIsRejected() {
        MockMultipartFile file = new MockMultipartFile("photo", "payload.exe", "application/octet-stream",
                new byte[] {1, 2, 3});
        assertThatThrownBy(() -> service.validatePhoto(file)).isInstanceOf(ValidationException.class);
    }

    @Test
    void tc16d_mimeTypeWithNonImageContentIsRejected() {
        MockMultipartFile file = new MockMultipartFile("photo", "fake.jpg", "image/jpeg",
                "not an image".getBytes());
        assertThatThrownBy(() -> service.validatePhoto(file)).isInstanceOf(ValidationException.class);
    }

    @Test
    void tc16e_photoLargerThanConfiguredLimitIsRejected() {
        byte[] tooLarge = new byte[(int) DataSize.ofMegabytes(5).toBytes() + 1];
        MockMultipartFile file = new MockMultipartFile("photo", "large.jpg", "image/jpeg", tooLarge);
        assertThatThrownBy(() -> service.validatePhoto(file)).isInstanceOf(ValidationException.class);
    }
}
