package ca.sheridancollege.shtirthb.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import ca.sheridancollege.shtirthb.service.JwtService;

/*
 * UC-12 complete life of one photo, with nothing rolled back.
 *
 * MemoryWallFlowIntegrationTest rolls every test back, and the application
 * only removes a picture file after the database change is committed. So that
 * test can never see the file being removed. This one does not roll back:
 * every request really commits, and the test cleans up after itself.
 *
 * It checks the whole chain a visitor and an administrator depend on:
 * upload -> database row -> file on disk -> publish -> public picture ->
 * delete -> row gone -> file gone.
 *
 * Real PostgreSQL (Testcontainers) with the real Flyway migrations. The
 * pictures go to a temporary folder that is deleted after each test.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///memory_wall_lifecycle_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "app.jwt.secret=integration-test-secret-integration-test-secret-1234567890",
        "app.memory-wall.storage=local"
})
@AutoConfigureMockMvc
class MemoryWallLifecycleIntegrationTest {

    private static final Path PHOTO_FOLDER = createPhotoFolder();

    private static final byte[] PNG = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 0, 'I', 'E', 'N', 'D'
    };

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;

    private static Path createPhotoFolder() {
        try {
            return Files.createTempDirectory("memory-wall-lifecycle-");
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @DynamicPropertySource
    static void photoFolder(DynamicPropertyRegistry registry) {
        registry.add("app.memory-wall.storage-directory", () -> PHOTO_FOLDER.toString());
    }

    @BeforeEach
    void startClean() throws Exception {
        // The first request seeds the feature switches (the wall is on by default).
        mvc.perform(get("/api/features")).andExpect(status().isOk());
        removeLeftovers();
    }

    @AfterEach
    void cleanUp() throws IOException {
        removeLeftovers();
    }

    // Test data must never stay behind: rows and files are removed after every test.
    private void removeLeftovers() throws IOException {
        jdbc.update("delete from memory_wall_photos");

        try (var stream = Files.walk(PHOTO_FOLDER)) {
            for (Path file : stream.filter(Files::isRegularFile)
                    .collect(Collectors.toList())) {
                Files.deleteIfExists(file);
            }
        }
    }

    private String admin() {
        return "Bearer " + jwt.generateToken("admin@test.com", "ADMIN");
    }

    private List<Path> filesOnDisk() throws IOException {
        try (var stream = Files.walk(PHOTO_FOLDER)) {
            return stream.filter(Files::isRegularFile).collect(Collectors.toList());
        }
    }

    private int rows() {
        Integer count = jdbc.queryForObject(
                "select count(*) from memory_wall_photos", Integer.class);
        return count == null ? 0 : count;
    }

    /*
     * Checks: A photo can be uploaded, stored, shown to visitors and then removed completely.
     * How:    The admin uploads a PNG. The database has one row, its storage key points to a file in
     *   the storage folder, and the file holds exactly the uploaded bytes. The admin publishes it
     *   and a visitor (no sign-in) gets the same bytes from the public picture URL. The admin
     *   deletes it. Then the row is gone, the file is gone from the folder, the public wall is
     *   empty and the picture URL gives 404.
     */
    @Test
    @DisplayName("A photo is stored, shown publicly and then removed completely (row and file)")
    void photo_fullLifecycle() throws Exception {
        assertEquals(0, rows());
        assertTrue(filesOnDisk().isEmpty());

        // 1. Upload
        String json = mvc.perform(multipart("/api/admin/memory-wall/photos")
                        .file(new MockMultipartFile(
                                "file", "lifecycle.png", "application/octet-stream", PNG))
                        .param("description", "Lifecycle photo")
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andReturn().getResponse().getContentAsString();

        long id = ((Number) JsonPath.read(json, "$.id")).longValue();

        // 2. Stored: one database row and one file with the same bytes
        assertEquals(1, rows());

        String key = jdbc.queryForObject(
                "select storage_key from memory_wall_photos where id = ?",
                String.class, id);

        assertTrue(key != null && !key.isBlank(), "the row must remember where the file is");
        assertEquals(1, filesOnDisk().size());

        Path stored = PHOTO_FOLDER.resolve(key);

        assertTrue(Files.isRegularFile(stored), "the file must exist at the stored key");
        assertArrayEquals(PNG, Files.readAllBytes(stored));

        // 3. Publish, then a visitor (no sign-in) can see it
        mvc.perform(put("/api/admin/memory-wall/selection")
                        .header(HttpHeaders.AUTHORIZATION, admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"photoIds\":[" + id + "]}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/memory-wall"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].photos.length()").value(1))
                .andExpect(jsonPath("$[0].photos[0].id").value(id));

        mvc.perform(get("/api/memory-wall/photos/" + id + "/image"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(PNG));

        // 4. Delete: everything goes
        mvc.perform(delete("/api/admin/memory-wall/photos/" + id)
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isNoContent());

        assertEquals(0, rows());
        assertFalse(Files.exists(stored), "the picture file must be removed with the photo");
        assertTrue(filesOnDisk().isEmpty());

        mvc.perform(get("/api/memory-wall"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/memory-wall/photos/" + id + "/image"))
                .andExpect(status().isNotFound());
    }

    /*
     * Checks: A refused upload leaves nothing behind.
     * How:    The admin uploads a file named .png that is not a picture. The answer is 400, the
     *   database has no row and the storage folder has no file.
     */
    @Test
    @DisplayName("A refused upload leaves no row and no file behind")
    void refusedUpload_leavesNothingBehind() throws Exception {
        mvc.perform(multipart("/api/admin/memory-wall/photos")
                        .file(new MockMultipartFile(
                                "file", "fake.png", "application/octet-stream",
                                "this is not a picture".getBytes()))
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isBadRequest());

        assertEquals(0, rows());
        assertTrue(filesOnDisk().isEmpty());
    }

    /*
     * Checks: Deleting one photo does not touch another photo's file.
     * How:    Two photos are uploaded. One is deleted. The other keeps its row and its file, with
     *   the same bytes.
     */
    @Test
    @DisplayName("Deleting one photo keeps the other photo's row and file")
    void deletingOnePhoto_keepsTheOther() throws Exception {
        long first = upload("one.png");
        long second = upload("two.png");

        assertEquals(2, rows());
        assertEquals(2, filesOnDisk().size());

        mvc.perform(delete("/api/admin/memory-wall/photos/" + first)
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isNoContent());

        assertEquals(1, rows());
        assertEquals(1, filesOnDisk().size());

        String key = jdbc.queryForObject(
                "select storage_key from memory_wall_photos where id = ?",
                String.class, second);

        assertArrayEquals(PNG, Files.readAllBytes(PHOTO_FOLDER.resolve(key)));
    }

    private long upload(String name) throws Exception {
        String json = mvc.perform(multipart("/api/admin/memory-wall/photos")
                        .file(new MockMultipartFile(
                                "file", name, "application/octet-stream", PNG))
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }
}
