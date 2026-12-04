package ca.sheridancollege.shtirthb.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.multipart.MultipartFile;

import ca.sheridancollege.shtirthb.dto.MemoryWallImage;
import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.service.NewsletterService;

/*
 * Unit tests for the newsletter endpoints added in Sprint 4: delete, photo upload,
 * the customers' list and the customers' photo.
 */
@ExtendWith(MockitoExtension.class)
class NewsletterControllerPublishTest {

    @Mock NewsletterService service;
    @Mock Authentication authentication;
    @InjectMocks NewsletterController controller;

    /*
     * Checks: Delete answers 204 and passes the id and the administrator on.
     * How:    The fake Authentication gives admin@example.com. The service is verified.
     */
    @Test void deleteAnswersNoContentAndPassesTheAdminOn() {
        when(authentication.getName()).thenReturn("admin@example.com");

        var response = controller.delete(5L, authentication);

        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        assertNull(response.getBody());
        verify(service).deleteCampaign(5L, "admin@example.com");
    }

    /*
     * Checks: A photo upload answers 201 with the id and marker the service returns.
     * How:    The fake service returns id 42 and the marker [[photo:42]].
     */
    @Test void uploadPhotoAnswersCreatedWithTheIdAndMarker() {
        MultipartFile file = mock(MultipartFile.class);
        Map<String, Object> body = Map.of("id", 42L, "marker", "[[photo:42]]");
        when(authentication.getName()).thenReturn("admin@example.com");
        when(service.uploadPhoto(file, "admin@example.com")).thenReturn(body);

        var response = controller.uploadPhoto(file, authentication);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertSame(body, response.getBody());
    }

    /*
     * Checks: A request without a file is passed on, so the service can refuse it.
     * How:    The file is null. The service is called with null.
     */
    @Test void uploadWithoutAFilePassesNullOn() {
        when(authentication.getName()).thenReturn("admin@example.com");
        when(service.uploadPhoto(null, "admin@example.com"))
                .thenThrow(new AppExceptions.ValidationException("A photo is required."));

        assertThrows(AppExceptions.ValidationException.class,
                () -> controller.uploadPhoto(null, authentication));
        verify(service).uploadPhoto(null, "admin@example.com");
    }

    /*
     * Checks: The customers' list is returned with status 200.
     * How:    The fake service returns one newsletter. The controller returns the same list.
     */
    @Test void publishedReturnsTheListWithOkStatus() {
        List<Map<String, Object>> list = List.of(Map.of("id", 1L, "subject", "Winter news"));
        when(service.publishedNewsletters()).thenReturn(list);

        var response = controller.published();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(list, response.getBody());
    }

    /*
     * Checks: A newsletter photo is sent with the right type, is not stored by the browser, and
     *   cannot be treated as another type.
     * How:    The service returns a PNG. We check the content type, Cache-Control and
     *   X-Content-Type-Options.
     */
    @Test void publishedPhotoIsSentWithSafeHeaders() {
        byte[] bytes = {1, 2, 3};
        when(service.publishedNewsletterPhoto(1L, 5L)).thenReturn(new MemoryWallImage("image/png", bytes));

        var response = controller.publishedPhoto(1L, 5L);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(MediaType.IMAGE_PNG, response.getHeaders().getContentType());
        assertTrue(response.getHeaders().getCacheControl().contains("no-store"));
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertArrayEquals(bytes, response.getBody());
    }

    /*
     * Checks: A photo that is not part of a published newsletter is passed on as "not found".
     * How:    The service throws ResourceNotFoundException. The controller throws it too.
     */
    @Test void publishedPhotoPassesNotFoundOn() {
        when(service.publishedNewsletterPhoto(1L, 6L))
                .thenThrow(new AppExceptions.ResourceNotFoundException("Photo"));

        AppExceptions.ResourceNotFoundException thrown = assertThrows(
                AppExceptions.ResourceNotFoundException.class,
                () -> controller.publishedPhoto(1L, 6L));

        assertEquals("Photo not found.", thrown.getMessage());
    }
}
