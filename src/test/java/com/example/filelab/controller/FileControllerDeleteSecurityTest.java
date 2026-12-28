package com.example.filelab.controller;

import com.example.filelab.config.FileStorageConfig;
import com.example.filelab.config.TokenInterceptor;
import com.example.filelab.config.WebConfig;
import com.example.filelab.entity.FileInfo;
import com.example.filelab.mapper.FileInfoMapper;
import com.example.filelab.mapper.SysUserMapper;
import com.example.filelab.service.FileService;
import com.example.filelab.service.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ContextConfiguration(classes = FileControllerDeleteSecurityTest.TestConfig.class)
@WebMvcTest(FileController.class)
class FileControllerDeleteSecurityTest {

    @TempDir
    Path tempDir;
    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private SysUserMapper sysUserMapper;
    @MockitoBean
    private FileInfoMapper fileInfoMapper;
    @MockitoBean
    private FileService fileService;
    @MockitoBean
    private FileStorageConfig fileStorageConfig;
    @Autowired
    private TokenService tokenService;

    //- @Test：告诉 JUnit 这是一个测试。
    //- mockMvc.perform()：模拟向接口发送 HTTP 请求。
    //- delete("/api/file/1")：模拟删除文件的请求。
    //- andExpect()：检查接口返回结果是否符合预期。
    //- isUnauthorized()：检查 HTTP 状态码是不是 401。
    @Test
    void shouldRejectDeleteWithoutToken() throws Exception {
        mockMvc.perform(delete("/api/file/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void shouldRejectDeleteWhenFileDoesNotBelongToUser() throws Exception {
        Long userId = 1L;
        Long fileId = 2L;

        String token = tokenService.createToken(userId);

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(null);

        mockMvc.perform(delete("/api/file/" + fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404));

        verify(fileService).getOwnedFile(fileId, userId);
        verify(fileService, never()).deleteOwnedFile(anyLong(), anyLong());
    }

    @Test
    void shouldDeleteOwnFileSuccessfully() throws Exception {

        Long fileId = 1L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);

        Path testFile = uploadRoot.resolve("test.txt");
        Files.writeString(testFile, "Delete security test");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(testFile.toString());

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        when(fileStorageConfig.getQuarantineRoot())
                .thenReturn(quarantineRoot.toRealPath());

        when(fileService.deleteOwnedFile(fileId, userId))
                .thenReturn(1);

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(fileService).getOwnedFile(fileId, userId);
        verify(fileService).deleteOwnedFile(fileId, userId);

        org.junit.jupiter.api.Assertions.assertFalse(
                Files.exists(testFile),
                "原始文件应该已经移走"
        );

        try (var files = Files.list(quarantineRoot)) {
            org.junit.jupiter.api.Assertions.assertEquals(
                    0,
                    files.count(),
                    "隔离目录中的文件应该已经清理"
            );
        }
    }


    @Test
    void shouldRejectDeleteWhenFileIsInsideNestedDirectory() throws Exception {

        //测试只允许删除上传根目录的直接子文件，不允许删除其子目录中的文件。

        Long fileId = 30L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);

        // 在上传目录内部创建子目录和文件
        Path nestedDirectory = Files.createDirectory(uploadRoot.resolve("nested"));
        Path nestedFile = nestedDirectory.resolve("test.pdf");
        Files.writeString(nestedFile, "nested file");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(nestedFile.toString());

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        when(fileStorageConfig.getQuarantineRoot())
                .thenReturn(quarantineRoot.toRealPath());

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        // 不应该执行数据库删除
        verify(fileService, never()).deleteOwnedFile(fileId, userId);

        // 原文件必须保留
        assertTrue(Files.exists(nestedFile));

        // 隔离目录不应该有文件
        try (Stream<Path> files = Files.list(quarantineRoot)) {
            assertEquals(0, files.count());
        }
    }


    @Test
    void shouldRestoreFileWhenDatabaseDeleteFails() throws Exception {

        Long fileId = 2L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);

        Path testFile = uploadRoot.resolve("restore-test.txt");
        Files.writeString(testFile, "Restore security test");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(testFile.toString());

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        when(fileStorageConfig.getQuarantineRoot())
                .thenReturn(quarantineRoot.toRealPath());

        when(fileService.deleteOwnedFile(fileId, userId))
                .thenThrow(new RuntimeException("模拟数据库删除异常"));

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));

        verify(fileService).deleteOwnedFile(fileId, userId);

        org.junit.jupiter.api.Assertions.assertTrue(
                Files.exists(testFile),
                "数据库删除失败后，原始文件应该恢复"
        );

        org.junit.jupiter.api.Assertions.assertEquals(
                "Restore security test",
                Files.readString(testFile)
        );

        try (var files = Files.list(quarantineRoot)) {
            org.junit.jupiter.api.Assertions.assertEquals(
                    0,
                    files.count(),
                    "恢复成功后隔离目录应该为空"
            );
        }
    }

    @Test
    void shouldRejectDeleteWhenFileIsOutsideUploadRoot() throws Exception {

        Long fileId = 3L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");
        Path outsideFile = tempDir.resolve("outside.txt");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);
        Files.writeString(outsideFile, "Outside security test");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(outsideFile.toString());

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        when(fileStorageConfig.getQuarantineRoot())
                .thenReturn(quarantineRoot.toRealPath());

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(fileService, never()).deleteOwnedFile(fileId, userId);

        org.junit.jupiter.api.Assertions.assertTrue(
                Files.exists(outsideFile),
                "上传目录之外的文件不应该被删除"
        );
    }

    @Test
    void shouldRejectDeleteWhenFileIsSymbolicLink() throws Exception {

        Long fileId = 4L;
        Long userId = 1L;
        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");
        Path outsideFile = tempDir.resolve("outside-link-target.txt");
        Path symbolicLink = uploadRoot.resolve("link.txt");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);
        Files.writeString(outsideFile, "Symbolic link target");

        try {
            Files.createSymbolicLink(symbolicLink, outsideFile.toAbsolutePath());
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            org.junit.jupiter.api.Assumptions.abort(
                    "当前环境不支持创建符号链接：" + e.getMessage()
            );
        }

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(symbolicLink.toString());

        when(fileService.getOwnedFile(fileId, userId)).thenReturn(fileInfo);
        when(fileStorageConfig.getUploadRoot()).thenReturn(uploadRoot.toRealPath());
        when(fileStorageConfig.getQuarantineRoot()).thenReturn(quarantineRoot.toRealPath());

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(fileService, never()).deleteOwnedFile(fileId, userId);

        org.junit.jupiter.api.Assertions.assertTrue(Files.isSymbolicLink(symbolicLink));
        org.junit.jupiter.api.Assertions.assertTrue(Files.exists(outsideFile));
    }

    @Test
    void shouldRejectDeleteWhenTargetIsDirectory() throws Exception {

        Long fileId = 5L;
        Long userId = 1L;
        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");
        Path targetDirectory = uploadRoot.resolve("target-directory");

        Files.createDirectories(targetDirectory);
        Files.createDirectories(quarantineRoot);

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(targetDirectory.toString());

        when(fileService.getOwnedFile(fileId, userId)).thenReturn(fileInfo);
        when(fileStorageConfig.getUploadRoot()).thenReturn(uploadRoot.toRealPath());
        when(fileStorageConfig.getQuarantineRoot()).thenReturn(quarantineRoot.toRealPath());

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(fileService, never()).deleteOwnedFile(fileId, userId);

        org.junit.jupiter.api.Assertions.assertTrue(Files.isDirectory(targetDirectory));
    }

    @Test
    void shouldRejectDeleteWhenPhysicalFileDoesNotExist() throws Exception {

        Long fileId = 6L;
        Long userId = 1L;
        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");
        Path missingFile = uploadRoot.resolve("missing.txt");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(missingFile.toString());

        when(fileService.getOwnedFile(fileId, userId)).thenReturn(fileInfo);
        when(fileStorageConfig.getUploadRoot()).thenReturn(uploadRoot.toRealPath());
        when(fileStorageConfig.getQuarantineRoot()).thenReturn(quarantineRoot.toRealPath());

        mockMvc.perform(delete("/api/file/{id}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404));

        verify(fileService, never()).deleteOwnedFile(fileId, userId);
    }

    /*@Test
    void testCreateFile() throws IOException {
        Path createRoot = tempDir.resolve("create");
        Files.createDirectories(createRoot );
        Path filePath = createRoot.resolve("test.txt");
        Files.writeString(filePath, "hello");
        Files.deleteIfExists(filePath);
        assertFalse(Files.exists(filePath));
    }

    @Test
    void shouldRejectDeleteWhenPhysicalFileDoesNotExist1() throws Exception {
        Long fileId = 1L;
        Long userId = 1L;
        String token = tokenService.createToken(userId);
        Path createRoot = tempDir.resolve("missPath");
        Files.createDirectories(createRoot);
        Path filePath = createRoot.resolve("missing.txt");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setFilePath(filePath.toString());
        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);
        mockMvc.perform(delete("/api/file/" + fileId)
                        .header("Authorization", "Bearer " + token)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404));
        verify(fileService).getOwnedFile(fileId, userId);
        verify(fileService, never()).deleteOwnedFile(anyLong(), anyLong());
    }

    @Test
    void testCountDownLatch() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);

        Thread thread = new Thread(() -> {
            try {
                System.out.println("删除线程：开始等待");
                latch.await();
                System.out.println("删除线程：继续执行");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        thread.start();

        Thread.sleep(1000);

        System.out.println("测试线程：放行");
        latch.countDown();

        thread.join();
    }

    @Test
    void testMoveFile() throws IOException {
        Path source = tempDir.resolve("source.txt");
        Path target = tempDir.resolve("target.txt");

        Files.writeString(source, "original");

        Files.move(source, target);

        assertFalse(Files.exists(source));
        assertTrue(Files.exists(target));
        assertEquals("original", Files.readString(target));
    }

    @Test
    void testReplaceFile() throws IOException {
        Path original = tempDir.resolve("test.txt");
        Path backup = tempDir.resolve("test.txt.bak");

        // 创建原文件
        Files.writeString(original, "original");

        // 把原文件改名
        Files.move(original, backup);

        // 在原路径创建替换文件
        Files.writeString(original, "replacement");

        // 验证两个文件
        assertEquals("original", Files.readString(backup));
        assertEquals("replacement", Files.readString(original));
    }*/

    @Test
    void shouldNotDeleteDatabaseRecordWhenQuarantineValidationFails()
            throws Exception {

        // 1. 创建临时上传目录和隔离目录
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        // 2. 在上传目录创建一个真实文件
        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        // 3. 模拟数据库文件记录
        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        // 4. 创建依赖 Mock
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        // 5. 模拟隔离目录中的普通文件验证失败
        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.isRegularFile(
                            argThat(path -> path.startsWith(quarantineRoot)),
                            eq(LinkOption.NOFOLLOW_LINKS)
                    )
            ).thenReturn(false);

            // 6. 调用删除接口
            var result = controller.deleteFile(7L, request);

            // 7. 验证返回 500
            assertEquals(500, result.getCode());

            // 8. 验证数据库删除方法没有被调用
            verify(fileService, never()).deleteOwnedFile(7L, 1L);

            // 9. 验证文件没有被删除，仍然保留在隔离目录
            assertFalse(Files.exists(originalFile));

            try (Stream<Path> files = Files.list(quarantineRoot)) {
                assertEquals(1, files.count());
            }
        }
    }


    @Test
    void shouldRestoreFileWhenDatabaseDeleteReturnsZero() throws Exception {
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);
        when(fileService.deleteOwnedFile(7L, 1L)).thenReturn(0);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(500, result.getCode());

        verify(fileService).deleteOwnedFile(7L, 1L);

        assertEquals("test file", Files.readString(originalFile));

        try (Stream<Path> files = Files.list(quarantineRoot)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void shouldKeepFileInQuarantineWhenDatabaseDeleteReturnsZeroAndRestoreFails() throws IOException {
        Path uploadRoot = tempDir.resolve("uploads");
        Path quarantineRoot = tempDir.resolve("quarantine");

        Files.createDirectories(uploadRoot);
        Files.createDirectories(quarantineRoot);

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(fileService.deleteOwnedFile(7L, 1L)).thenReturn(0);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller = new FileController(null, fileService, null, storageConfig);

        AtomicInteger originalPathExistsChecks = new AtomicInteger();

        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.exists(
                            eq(originalFile),
                            eq(LinkOption.NOFOLLOW_LINKS)
                    )
            ).thenAnswer(invocation -> {
                if (originalPathExistsChecks.incrementAndGet() == 2) {
                    return true;
                }
                return invocation.callRealMethod();
            });

            var result = controller.deleteFile(7L, request);

            assertEquals(500, result.getCode());
            verify(fileService).deleteOwnedFile(7L, 1L);
        }

        assertFalse(Files.exists(originalFile));

        try (var files = Files.list(quarantineRoot)) {
            assertEquals(1, files.count());
        }
    }


    @Test
    void shouldReturnSuccessWhenQuarantineCleanupFails() throws IOException {
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);
        when(fileService.deleteOwnedFile(7L, 1L)).thenReturn(1);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.deleteIfExists(
                            argThat(path -> path.startsWith(quarantineRoot))
                    )
            ).thenThrow(new IOException("模拟隔离文件清理失败"));

            var result = controller.deleteFile(7L, request);

            // 数据库删除成功，接口仍然返回成功
            assertEquals(200, result.getCode());

            // 数据库删除方法确实被调用
            verify(fileService).deleteOwnedFile(7L, 1L);

            // 原文件已经移动，不再存在于原路径
            assertFalse(Files.exists(originalFile));

            // 隔离文件因清理失败而残留
            try (Stream<Path> files = Files.list(quarantineRoot)) {
                assertEquals(1, files.count());
            }
        }
    }


    @Test
    void shouldRejectDeleteWhenQuarantineRootIsInsideUploadRoot() throws IOException {
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        //这就模拟了一个错误配置：隔离目录被设置在上传目录里面。
        Path quarantineRoot = Files.createDirectory(uploadRoot.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(500, result.getCode());

        verify(fileService, never()).deleteOwnedFile(7L, 1L);

        assertTrue(Files.exists(originalFile));

        try (Stream<Path> files = Files.list(quarantineRoot)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void shouldRejectDeleteWhenFileIdIsZero() throws IOException {
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);
        //文件 ID 为0时，是否也会被拒绝
        var result = controller.deleteFile(0L, request);
        //测试另一个边界：文件 ID 为负数时，是否也会被拒绝
        var negativeResult = controller.deleteFile(-1L, request);

        assertEquals(400, negativeResult.getCode());

        verify(fileService, never()).getOwnedFile(anyLong(), anyLong());

        assertEquals(400, result.getCode());

        verify(fileService, never()).getOwnedFile(anyLong(), anyLong());
    }

    @Test
    void shouldRejectDeleteWhenUserIdIsMissing() throws IOException {
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        //测试 userId 缺失时是否会提前拒绝请求。
        when(request.getAttribute("userId")).thenReturn(null);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(401, result.getCode());

        verify(fileService, never()).getOwnedFile(anyLong(), anyLong());
    }

    @Test
    void shouldRejectDeleteWhenUserIdIsZero() throws IOException {
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        //测试 userId = 0 时是否会提前拒绝请求。
        when(request.getAttribute("userId")).thenReturn(0L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(404, result.getCode());
    }

    @Test
    void shouldRejectDeleteWhenUserIdIsMinus() throws IOException {
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        //测试 userId = -1 时是否会提前拒绝请求。
        when(request.getAttribute("userId")).thenReturn(-1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(404, result.getCode());
    }

    @Test
    void shouldRejectDeleteWhenAtomicMoveIsNotSupported()
            throws Exception {

        // 1. 创建临时上传目录和隔离目录
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        // 2. 在上传目录创建一个真实文件
        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        // 3. 模拟数据库文件记录
        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        // 4. 创建依赖 Mock
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        // 5. 模拟原子移动失败
        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.move(
                            eq(originalFile),
                            argThat(path -> path.startsWith(quarantineRoot)),
                            eq(StandardCopyOption.ATOMIC_MOVE)
                    )
            ).thenThrow(new AtomicMoveNotSupportedException(
                    originalFile.toString(),
                    quarantineRoot.toString(),
                    "Atomic move not supported"
            ));

            // 6. 调用删除接口
            var result = controller.deleteFile(7L, request);

            // 7. 验证返回 500
            assertEquals(500, result.getCode());

            // 8. 验证数据库删除方法没有被调用
            verify(fileService, never()).deleteOwnedFile(7L, 1L);

            // 9. 验证文件被删除，在隔离目录无文件
            assertTrue(Files.exists(originalFile));

            // 上传目录仍有原文件
            try (Stream<Path> files = Files.list(uploadRoot)) {
                assertEquals(1, files.count());
            }

            // 隔离目录没有文件
            try (Stream<Path> files = Files.list(quarantineRoot)) {
                assertEquals(0, files.count());
            }
        }
    }

    @Test
    void shouldRejectDeleteWhenFileMoveThrowsIOException()
            throws Exception {

        // 1. 创建临时上传目录和隔离目录
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        // 2. 在上传目录创建一个真实文件
        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        // 3. 模拟数据库文件记录
        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        // 4. 创建依赖 Mock
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        // 5. 模拟普通 IOException 导致文件移动失败
        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.move(
                            eq(originalFile),
                            argThat(path -> path.startsWith(quarantineRoot)),
                            eq(StandardCopyOption.ATOMIC_MOVE)
                    )
            ).thenThrow(new IOException("Simulated file move failure"));

            // 6. 调用删除接口
            var result = controller.deleteFile(7L, request);

            // 7. 验证返回 500
            assertEquals(500, result.getCode());

            // 8. 验证数据库删除方法没有被调用
            verify(fileService, never()).deleteOwnedFile(7L, 1L);

            // 9. 验证文件被删除，在隔离目录无文件
            assertTrue(Files.exists(originalFile));

            // 上传目录仍有原文件
            try (Stream<Path> files = Files.list(uploadRoot)) {
                assertEquals(1, files.count());
            }

            // 隔离目录没有文件
            try (Stream<Path> files = Files.list(quarantineRoot)) {
                assertEquals(0, files.count());
            }
        }
    }

    @Test
    void shouldKeepFileInQuarantineWhenDatabaseDeleteThrowsAndRestoreFails()
            throws Exception {

        //1. 文件暂存成功：原文件从 uploads 移动到 quarantine。
        //2. 数据库删除失败：调用 fileService.deleteOwnedFile(7L, 1L)，抛出 RuntimeException。
        //3. 文件恢复失败：Controller 尝试把隔离目录中的文件移回上传目录，但我们模拟了 IOException。
        //4. 返回 500：文件无法恢复，仍然留在隔离目录。

        // 1. 创建临时上传目录和隔离目录
        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        // 2. 在上传目录创建一个真实文件
        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "test file");

        // 3. 模拟数据库文件记录
        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        // 4. 创建依赖 Mock
        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);
        //文件已经移动到隔离目录后，数据库删除操作会抛出异常。
        when(fileService.deleteOwnedFile(7L, 1L))
                .thenThrow(new RuntimeException("Database delete failed"));

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        // 5.
        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, invocation -> {

                         // 只特殊处理 Files.move()
                         if (invocation.getMethod().getName().equals("move")) {

                             Path source = invocation.getArgument(0);

                             // 从隔离目录恢复文件时，模拟失败
                             if (source.startsWith(quarantineRoot)) {
                                 throw new IOException("Simulated restore failure");
                             }
                         }

                         // 其他操作，以及第一次移动，都执行真实方法
                         return invocation.callRealMethod();
                     })) {

            var result = controller.deleteFile(7L, request);

            assertEquals(500, result.getCode());

            //这里数据库删除方法应该被调用一次，因为异常发生在数据库删除阶段，而不是文件移动阶段。
            verify(fileService).deleteOwnedFile(7L, 1L);

            assertFalse(Files.exists(originalFile));

            try (Stream<Path> files = Files.list(quarantineRoot)) {
                assertEquals(1, files.count());
            }
        }
    }

    @Test
    void shouldNotOverwriteExistingFileWhenRestoreFails()
            throws Exception {

        //增加一个恢复防覆盖测试
        //测试场景：
        //1. 原文件先被移动到隔离目录。
        //2. 模拟数据库删除失败。
        //3. 在数据库异常发生时，模拟其他进程在原始路径创建一个新文件，内容为 replacement。
        //4. Controller 尝试恢复。
        //5. restoreFile() 发现原始路径已经存在，拒绝恢复。

        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "original");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        // 模拟数据库删除失败前，其他进程在原路径创建新文件
        when(fileService.deleteOwnedFile(7L, 1L))
                .thenAnswer(invocation -> {
                    Files.writeString(originalFile, "replacement");
                    //因为FileController.java中对于
                    // 删除数据库记录
                    // int rows;
                    // try {  rows = fileService.deleteOwnedFile(id, userId);
                    //         } catch (RuntimeException dbException) {
                    //运行异常后执行恢复程序
                    //boolean restored = restoreFile(quarantinePath, filePath);
                    throw new RuntimeException("Database delete failed");
                    //又或者直接return 0；走下一步，检查发现没有删除到数据再走恢复程序，两者不同。
                });

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(500, result.getCode());

        // 原路径上的新文件必须保留，不能被恢复操作覆盖
        assertEquals("replacement", Files.readString(originalFile));

        // 原文件仍然保留在隔离目录
        try (Stream<Path> files = Files.list(quarantineRoot)) {
            assertEquals(1, files.count());
        }
    }


    @Test
    void shouldNotOverwriteFileCreatedBetweenRestoreCheckAndMove()
            throws Exception {

        //测试Files.exists() 检查通过后，另一个进程才创建目标文件，而恢复操作随后执行 Files.move(..., ATOMIC_MOVE)。
        //- 恢复前原路径已经被其他进程创建文件；
        //- 恢复操作没有覆盖该文件；
        //- 原始文件仍保留在隔离目录中；
        //- 恢复失败时没有破坏其他进程创建的数据。

        Long fileId = 20L;
        Long userId = 1L;
        String token = tokenService.createToken(userId);

        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("race-test.txt");
        Files.writeString(originalFile, "original");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(originalFile.toString());

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);
        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());
        when(fileStorageConfig.getQuarantineRoot())
                .thenReturn(quarantineRoot.toRealPath());
        when(fileService.deleteOwnedFile(fileId, userId))
                .thenThrow(new RuntimeException("模拟数据库删除失败"));

        boolean[] restoreMoveIntercepted = {false};

        try (MockedStatic<Files> filesMock =
                     mockStatic(Files.class, CALLS_REAL_METHODS)) {

            filesMock.when(() ->
                    Files.move(
                            argThat(path -> path.startsWith(quarantineRoot)),
                            eq(originalFile)
                    )
            ).thenAnswer(invocation -> {
                // 模拟其他进程在恢复检查通过后创建目标文件
                Files.writeString(originalFile, "replacement");

                restoreMoveIntercepted[0] = true;

                // 执行真实移动
                return invocation.callRealMethod();
            });

            mockMvc.perform(delete("/api/file/{id}", fileId)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(500));
        }

        assertTrue(restoreMoveIntercepted[0],
                "恢复阶段 Files.move 没有被拦截，测试未真正模拟竞态");

        // 新创建的文件不能被覆盖
        assertEquals("replacement", Files.readString(originalFile));

        // 原始文件不能丢失，仍应留在隔离目录
        try (var files = Files.list(quarantineRoot)) {
            Path remaining = files.findFirst().orElseThrow();
            assertTrue(Files.isRegularFile(remaining));
            assertEquals("original", Files.readString(remaining));
        }
    }


    @Test
    void shouldNotRestoreDirectoryFromQuarantine() throws Exception {
        //数据库删除失败后，隔离目录中的文件被替换成目录，restoreFile() 是否会错误地把目录恢复到原文件位置。

        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "original");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        when(fileService.deleteOwnedFile(7L, 1L))
                .thenAnswer(invocation -> {
                    // 此时原文件已经被移动到隔离目录
                    Path quarantineFile;

                    try (Stream<Path> files = Files.list(quarantineRoot)) {
                        //从流 files 中取第一个元素；如果流里没有任何元素，就抛出异常。
                        quarantineFile = files.findFirst().orElseThrow();
                    }

                    // 模拟其他进程替换隔离文件
                    Files.delete(quarantineFile);
                    Files.createDirectory(quarantineFile);

                    // 模拟数据库删除失败，进入恢复流程
                    return 0;
                });

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(500, result.getCode());

        // 安全预期：不能把隔离目录恢复成原文件
        assertFalse(Files.exists(originalFile));

        // 被替换的目录应该留在隔离目录，等待人工处理
        try (Stream<Path> files = Files.list(quarantineRoot)) {
            Path remaining = files.findFirst().orElseThrow();
            assertTrue(Files.isDirectory(remaining));
        }
    }


    @Test
    void shouldNotRestoreSymbolicLinkFromQuarantine() throws Exception {

        //模拟数据库删除失败，但在恢复之前，把隔离文件替换成一个指向其他文件的符号链接。

        Path uploadRoot = Files.createDirectory(tempDir.resolve("uploads"));
        Path quarantineRoot = Files.createDirectory(tempDir.resolve("quarantine"));

        Path originalFile = uploadRoot.resolve("test.pdf");
        Files.writeString(originalFile, "original");

        Path targetFile = tempDir.resolve("outside.txt");
        Files.writeString(targetFile, "outside");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(7L);
        fileInfo.setUserId(1L);
        fileInfo.setFilePath(originalFile.toString());

        FileService fileService = mock(FileService.class);
        FileStorageConfig storageConfig = mock(FileStorageConfig.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(fileService.getOwnedFile(7L, 1L)).thenReturn(fileInfo);
        when(storageConfig.getUploadRoot()).thenReturn(uploadRoot);
        when(storageConfig.getQuarantineRoot()).thenReturn(quarantineRoot);
        when(request.getAttribute("userId")).thenReturn(1L);

        when(fileService.deleteOwnedFile(7L, 1L))
                .thenAnswer(invocation -> {
                    Path quarantineFile;

                    try (Stream<Path> files = Files.list(quarantineRoot)) {
                        quarantineFile = files.findFirst().orElseThrow();
                    }

                    // 删除隔离文件，创建指向外部文件的符号链接
                    Files.delete(quarantineFile);
                    Files.createSymbolicLink(quarantineFile, targetFile);

                    // 模拟数据库删除失败，触发恢复
                    return 0;
                });

        FileController controller =
                new FileController(null, fileService, null, storageConfig);

        var result = controller.deleteFile(7L, request);

        assertEquals(500, result.getCode());
        assertFalse(Files.exists(originalFile));

        try (Stream<Path> files = Files.list(quarantineRoot)) {
            Path remaining = files.findFirst().orElseThrow();
            assertTrue(Files.isSymbolicLink(remaining));
        }

        // 外部目标文件不能被修改
        assertEquals("outside", Files.readString(targetFile));
    }


    @Configuration(proxyBeanMethods = false)
    @Import({
            FileController.class,
            WebConfig.class,
            TokenInterceptor.class,
            TokenService.class
    })
    static class TestConfig {
    }
}
