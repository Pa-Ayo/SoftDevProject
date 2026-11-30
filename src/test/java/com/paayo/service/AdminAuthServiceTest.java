package com.paayo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.paayo.model.Admin;
import com.paayo.repository.AdminRepository;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Unit tests for TC-17 token/password service logic. Controller response parity and mail delivery need integration tests. */
@Tag("tc-17")
class AdminAuthServiceTest {
    private AdminRepository repository;
    private PasswordEncoder encoder;
    private AdminAuthService service;

    @BeforeEach
    void setUp() {
        repository = mock(AdminRepository.class);
        encoder = mock(PasswordEncoder.class);
        service = new AdminAuthService(repository, encoder, mock(JavaMailSender.class),
                "https://example.test", "noreply@example.test");
    }

    @Test
    void tc17_normalizesUsernameAndEmailIdentifiers() {
        assertThat(AdminAuthService.normalize("  ADMIN@EXAMPLE.COM ")).isEqualTo("admin@example.com");
        assertThat(AdminAuthService.normalize(null)).isEmpty();
    }

    @Test
    void tc17_unknownAccountDoesNotCreateResetToken() {
        when(repository.findByUsername("unknown")).thenReturn(null);
        when(repository.findByEmail("unknown")).thenReturn(null);
        service.initiatePasswordReset("unknown");
        verify(repository, never()).saveResetToken(anyString(), anyString(), any());
    }

    @Test
    void tc17_resetRejectsBlankOrShortPasswordsBeforeRepositoryUpdate() {
        assertThat(service.resetPassword("token", "short")).isFalse();
        assertThat(service.resetPassword("token", null)).isFalse();
        verify(repository, never()).updatePasswordHash(anyString(), anyString());
    }

    @Test
    void tc17_validUnexpiredTokenUpdatesPasswordHash() {
        Admin admin = new Admin();
        admin.setAdminId("admin-1");
        admin.setResetTokenExpiresAt(LocalDateTime.now(ZoneId.of("Asia/Manila")).plusMinutes(20));
        when(repository.findByResetTokenHash(anyString())).thenReturn(admin);
        when(encoder.encode("NewSecurePassword123")).thenReturn("bcrypt-hash");
        when(repository.updatePasswordHash("admin-1", "bcrypt-hash")).thenReturn(true);

        assertThat(service.resetPassword("raw-reset-token", "NewSecurePassword123")).isTrue();
        verify(repository).findByResetTokenHash(argThat(hash -> !"raw-reset-token".equals(hash)));
        verify(repository).updatePasswordHash("admin-1", "bcrypt-hash");
    }

    @Test
    void tc17_expiredTokenIsRejected() {
        Admin admin = new Admin();
        admin.setAdminId("admin-1");
        admin.setResetTokenExpiresAt(LocalDateTime.now(ZoneId.of("Asia/Manila")).minusMinutes(1));
        when(repository.findByResetTokenHash(anyString())).thenReturn(admin);
        assertThat(service.validateResetToken("expired-token")).isFalse();
        assertThat(service.resetPassword("expired-token", "NewSecurePassword123")).isFalse();
        verify(repository, never()).updatePasswordHash(anyString(), anyString());
    }
}
