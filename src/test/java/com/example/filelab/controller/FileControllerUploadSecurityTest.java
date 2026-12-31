
package com.example.filelab.controller;

import com.example.filelab.entity.FileInfo;
import com.example.filelab.service.FileService;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.multipart.MultipartFile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import com.example.filelab.common.FileUploadException;
import com.example.filelab.config.FileStorageConfig;
import com.example.filelab.mapper.FileInfoMapper;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FileControllerUploadSecurityTest {

    //一个真实 PDF 生成方法
    private byte[] createValidPdf() throws IOException {

        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            document.addPage(new PDPage());

            document.save(output);

            return output.toByteArray();
        }
    }

    //一个真实 Png 生成方法
    private byte[] createValidPng() throws IOException {

        BufferedImage image = new BufferedImage(
                10,
                10,
                BufferedImage.TYPE_INT_RGB
        );

        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            ImageIO.write(image, "png", output);

            return output.toByteArray();
        }
    }

    //一个真实 jpg 生成方法
    private byte[] createValidJpeg() throws IOException {

        BufferedImage image = new BufferedImage(
                10,
                10,
                BufferedImage.TYPE_INT_RGB
        );

        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            ImageIO.write(image, "jpg", output);

            return output.toByteArray();
        }
    }

    @Test
    void shouldRejectFileLargerThan10MiB() throws Exception {

        // 1. 模拟上传文件
        MultipartFile file = mock(MultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        // 超过 10 MiB
        when(file.getSize()).thenReturn(10L * 1024 * 1024 + 1);

        when(file.getOriginalFilename()).thenReturn("test.pdf");

        // 提供有效的 PDF 文件签名
        when(file.getInputStream()).thenReturn(
                new ByteArrayInputStream(
                        "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)
                )
        );

        // 2. 模拟当前登录用户
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        // 3. 模拟文件服务
        FileService fileService = mock(FileService.class);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("test.pdf");
        info.setStoredName("test.pdf");
        info.setFileSize(10L * 1024 * 1024 + 1);

        when(fileService.storeUploadedFile(
                file, 1L, "test.pdf", ".pdf", "application/pdf"
        )).thenReturn(info);

        // 4. 创建控制器
        FileController controller =
                new FileController(null, fileService, null, null);

        // 5. 执行上传
        var result = controller.upload(file, request);

        // 6. 安全预期：超大文件应该返回 413
        assertEquals(413, result.getCode());

        // 7. 安全预期：不能调用文件保存服务
        verify(fileService, never()).storeUploadedFile(
                any(MultipartFile.class),
                eq(1L),
                anyString(),
                anyString(),
                anyString()
        );
    }

    @TempDir
    Path tempDir;

    @Test
    void shouldNotDeleteExistingFileWhenUploadFails() throws Exception {

        //测试上传失败的清理逻辑可能删除非本次上传创建的文件

        //1. 测试提前在上传目录创建 11111111-1111-1111-1111-111111111111.pdf。
        //2. Mockito 固定 UUID，让上传操作生成相同的文件名。
        //3. file.transferTo(savedPath) 写入失败，因为目标文件已存在。
        //4. 程序进入 catch。
        //5. Files.deleteIfExists(savedPath) 删除了原文件。
        //6. 最终 Files.exists(existingFile) 返回 false。

        Path uploadRoot = Files.createDirectory(
                tempDir.resolve("uploads")
        );

        UUID fixedUuid = UUID.fromString(
                "11111111-1111-1111-1111-111111111111"
        );

        Path existingFile = uploadRoot.resolve(
                fixedUuid + ".pdf"
        );

        byte[] originalContent = "original-file".getBytes();

        Files.write(existingFile, originalContent);

        FileStorageConfig config = mock(FileStorageConfig.class);
        when(config.getUploadRoot()).thenReturn(uploadRoot);

        FileInfoMapper mapper = mock(FileInfoMapper.class);

        FileService fileService = new FileService(mapper, config);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                "new-upload-content".getBytes()
        );

        try (var mockedUuid = mockStatic(UUID.class, CALLS_REAL_METHODS)) {

            mockedUuid.when(UUID::randomUUID).thenReturn(fixedUuid);

            assertThrows(
                    FileUploadException.class,
                    () -> fileService.storeUploadedFile(
                            file,
                            1L,
                            "test.pdf",
                            ".pdf",
                            "application/pdf"
                    )
            );
        }

        assertTrue(
                Files.exists(existingFile),
                "上传失败不能删除原本存在的文件"
        );

        assertArrayEquals(
                originalContent,
                Files.readAllBytes(existingFile),
                "原文件内容不能被修改"
        );

        verify(mapper, never()).insert((FileInfo) any());
    }

    @Test
    void shouldStoreFileWhenTargetDoesNotExist() throws Exception {

        //正常上传测试

        Path uploadRoot = Files.createDirectory(
                tempDir.resolve("normal-uploads")
        );

        UUID fixedUuid = UUID.fromString(
                "22222222-2222-2222-2222-222222222222"
        );

        FileStorageConfig config = mock(FileStorageConfig.class);
        when(config.getUploadRoot()).thenReturn(uploadRoot);

        //FileInfoMapper 是 MyBatis 风格的 Mapper，mock 掉。
        FileInfoMapper mapper = mock(FileInfoMapper.class);
        when(mapper.insert(any(FileInfo.class))).thenReturn(1);

        FileService fileService = new FileService(mapper, config);

        byte[] content = "normal-upload-content".getBytes();

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                content
        );

        try (var mockedUuid = mockStatic(UUID.class, CALLS_REAL_METHODS)) {

            mockedUuid.when(UUID::randomUUID).thenReturn(fixedUuid);

            var result = fileService.storeUploadedFile(
                    file,
                    1L,
                    "test.pdf",
                    ".pdf",
                    "application/pdf"
            );

            assertEquals(fixedUuid + ".pdf", result.getStoredName());

            Path savedFile = uploadRoot.resolve(fixedUuid + ".pdf");

            assertTrue(Files.exists(savedFile));
            assertArrayEquals(content, Files.readAllBytes(savedFile));

            verify(mapper, times(1)).insert(any(FileInfo.class));
        }
    }

    @Test
    void shouldNotWriteFileOutsideUploadRootWhenDirectoryIsReplacedBySymlink()
            throws Exception {

        //程序初始化时，上传目录是正常目录；但初始化完成后，如果有人将它替换成指向其他目录的符号链接，文件会不会被写到上传目录之外

        Path uploadRoot = Files.createDirectory(
                tempDir.resolve("uploads")
        );

        Path outsideRoot = Files.createDirectory(
                tempDir.resolve("outside")
        );

        UUID fixedUuid = UUID.fromString(
                "33333333-3333-3333-3333-333333333333"
        );

        // 模拟上传目录初始化后被替换
        Files.delete(uploadRoot);
        Files.createSymbolicLink(uploadRoot, outsideRoot);

        FileStorageConfig config = mock(FileStorageConfig.class);
        when(config.getUploadRoot()).thenReturn(uploadRoot);

        FileInfoMapper mapper = mock(FileInfoMapper.class);
        when(mapper.insert(any(FileInfo.class))).thenReturn(1);

        FileService fileService = new FileService(mapper, config);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                "outside-content".getBytes()
        );

        try (var mockedUuid = mockStatic(UUID.class, CALLS_REAL_METHODS)) {

            mockedUuid.when(UUID::randomUUID).thenReturn(fixedUuid);

            //预期上传失败，并且失败类型必须是 FileUploadException。
            assertThrows(
                    FileUploadException.class,
                    () -> fileService.storeUploadedFile(
                            file, 1L, "test.pdf", ".pdf", "application/pdf"
                    )
            );
        }

        Path outsideFile = outsideRoot.resolve(fixedUuid + ".pdf");

        assertFalse(
                Files.exists(outsideFile),
                "上传文件不能写入上传目录之外"
        );
    }

    @Test
    void shouldSanitizePathTraversalFilenameBeforeSaving() throws Exception {

        //验证上传接口调用文件保存服务时，传入的是 evil.pdf，而不是原始的 ../../evil.pdf。

        MultipartFile file = new MockMultipartFile(
                "file",
                //测试Linux 风格路径穿越
                // "../../evil.pdf",
                //测试 Windows 风格路径穿越。
                "..\\..\\evil.pdf",
                "application/pdf",
                createValidPdf()
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("evil.pdf");
        info.setStoredName("test-upload.pdf");
        info.setFileSize(file.getSize());

        when(fileService.storeUploadedFile(
                eq(file),
                eq(1L),
                eq("evil.pdf"),
                eq(".pdf"),
                eq("application/pdf")
        )).thenReturn(info);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(200, result.getCode());

        verify(fileService, times(1)).storeUploadedFile(
                eq(file),
                eq(1L),
                eq("evil.pdf"),
                eq(".pdf"),
                eq("application/pdf")
        );
    }


    @Test
    void shouldRejectInvalidFilenameBeforeCallingService() throws Exception {

        //测试非法文件名是否会在 Controller 入口被拒绝。

        MultipartFile file = new MockMultipartFile(
                "file",
                "..",
                "application/pdf",
                "%PDF-1.7 test content".getBytes(StandardCharsets.US_ASCII)
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        org.mockito.Mockito.verifyNoInteractions(fileService);
    }


    @Test
    void shouldRejectFileWhenExtensionDoesNotMatchContent() throws Exception {

        //测试扩展名与真实文件内容不匹配。

        byte[] pngSignature = {
                (byte) 0x89, 0x50, 0x4E, 0x47,
                0x0D, 0x0A, 0x1A, 0x0A
        };

        MultipartFile file = new MockMultipartFile(
                "file",
                "evil.pdf",
                "application/pdf",
                pngSignature
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        org.mockito.Mockito.verifyNoInteractions(fileService);
    }


    @Test
    void shouldDetectRealContentInsteadOfTrustingClientContentType() throws Exception {

        //测试客户端伪造 Content-Type。

        byte[] pngContent = createValidPng();

        MultipartFile file = new MockMultipartFile(
                "file",
                "image.png",
                "application/pdf",
                pngContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("image.png");
        info.setStoredName("test-image.png");
        info.setFileSize(file.getSize());

        when(fileService.storeUploadedFile(
                eq(file),
                eq(1L),
                eq("image.png"),
                eq(".png"),
                eq("image/png")
        )).thenReturn(info);

        var result = controller.upload(file, request);

        assertEquals(200, result.getCode());

        verify(fileService, times(1)).storeUploadedFile(
                eq(file),
                eq(1L),
                eq("image.png"),
                eq(".png"),
                eq("image/png")
        );
    }


    @Test
    void shouldRejectPngWithInvalidStructure() throws Exception {

        //只有正确的 PNG 文件头，后面却是无效数据，当前程序是否仍然允许上传

        // PNG 文件头正确，但后续内容只是无效文本
        byte[] fakePngContent = {
                (byte) 0x89, 0x50, 0x4E, 0x47,
                0x0D, 0x0A, 0x1A, 0x0A,
                'T', 'H', 'I', 'S',
                ' ', 'I', 'S', ' ', 'N', 'O', 'T', ' ', 'A',
                ' ', 'R', 'E', 'A', 'L', ' ', 'P', 'N', 'G'
        };

        MultipartFile file = new MockMultipartFile(
                "file",
                "fake.png",
                "image/png",
                fakePngContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("fake.png");
        info.setStoredName("test-fake.png");
        info.setFileSize(file.getSize());

        when(fileService.storeUploadedFile(
                eq(file),
                eq(1L),
                eq("fake.png"),
                eq(".png"),
                eq("image/png")
        )).thenReturn(info);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        org.mockito.Mockito.verifyNoInteractions(fileService);
    }


    @Test
    void shouldRejectPngExceedingMaximumPixelCount() throws Exception {

        //增加超大图片测试
        // 构造一个合法 PNG 图片，尺寸为 8000 × 6000
        // 总像素 4800 万，超过当前 4000 万限制
        BufferedImage image = new BufferedImage(
                8000, 6000, BufferedImage.TYPE_INT_RGB
        );

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);

        MultipartFile file = new MockMultipartFile(
                "file",
                "large.png",
                "image/png",
                output.toByteArray()
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        org.mockito.Mockito.verifyNoInteractions(fileService);
    }

    @Test
    void shouldAcceptValidJpegAndDetectRealContent() throws IOException {
        //合法 JPEG 即使客户端伪造 Content-Type，也应按真实文件内容识别为 image/jpeg，并正常上传。
        // 测试客户端伪造 JPEG 的 Content-Type。

        byte[] jpegContent = createValidJpeg();

        MultipartFile file = new MockMultipartFile(
                "file",
                "image.jpg",
                "application/pdf",
                jpegContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("image.jpg");
        info.setStoredName("test-image.jpg");
        info.setFileSize(file.getSize());

        when(fileService.storeUploadedFile(
                eq(file),
                eq(1L),
                eq("image.jpg"),
                eq(".jpg"),
                eq("image/jpeg")
        )).thenReturn(info);

        var result = controller.upload(file, request);

        assertEquals(200, result.getCode());

        verify(fileService, times(1)).storeUploadedFile(
                eq(file),
                eq(1L),
                eq("image.jpg"),
                eq(".jpg"),
                eq("image/jpeg")
        );
    }


    @Test
    void shouldRejectJpegWithInvalidStructure() throws Exception {

        //测试文件虽然包含 JPEG 文件头，但后续内容不是有效 JPEG。服务端必须拒绝，不能仅凭三个文件头字节就认定它是有效图片。

        byte[] invalidJpegContent = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 't', 'h', 'i', 's', '-', 'i', 's', '-', 'n', 'o', 't', '-', 'a', '-', 'j', 'p', 'e', 'g'};

        MultipartFile file = new MockMultipartFile(
                "file",
                "fake.jpg",
                "image/jpeg",
                invalidJpegContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        verifyNoInteractions(fileService);
    }


    @Test
    void shouldRejectPdfWithInvalidStructure() throws Exception {

        //PDF 文件头正确、实际结构无效时，是否会被拒绝

        byte[] invalidPdfContent =
                "%PDF-1.7\nthis-is-not-a-real-pdf"
                        .getBytes(StandardCharsets.US_ASCII);

        MultipartFile file = new MockMultipartFile(
                "file",
                "fake.pdf",
                "application/pdf",
                invalidPdfContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        var result = controller.upload(file, request);

        assertEquals(400, result.getCode());

        verifyNoInteractions(fileService);
    }

    @Test
    void shouldAcceptValidPdfAndDetectRealContent() throws Exception {

        //    检查 合法 PDF 是否能正常上传，确保 PDFBox 校验没有误拒正常文件

        byte[] pdfContent = createValidPdf();

        MultipartFile file = new MockMultipartFile(
                "file",
                "document.pdf",
                "text/plain",
                pdfContent
        );

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(1L);

        FileService fileService = mock(FileService.class);

        FileController controller =
                new FileController(null, fileService, null, null);

        FileInfo info = new FileInfo();
        info.setId(1L);
        info.setOriginalName("document.pdf");
        info.setStoredName("test-document.pdf");
        info.setFileSize(file.getSize());

        when(fileService.storeUploadedFile(
                eq(file),
                eq(1L),
                eq("document.pdf"),
                eq(".pdf"),
                eq("application/pdf")
        )).thenReturn(info);

        var result = controller.upload(file, request);

        assertEquals(200, result.getCode());

        verify(fileService, times(1)).storeUploadedFile(
                eq(file),
                eq(1L),
                eq("document.pdf"),
                eq(".pdf"),
                eq("application/pdf")
        );
    }

    @Disabled("仅复现同一 Windows 账户下本地进程替换文件的 TOCTOU 风险；当前项目方案不处理该威胁模型")
    @Test
    void shouldNotDeleteReplacementFileWhenDatabaseInsertFails() throws Exception {

        //1. 上传服务成功创建文件 A。
        //2. 数据库插入失败，进入 catch。
        //3. 清理执行前，本地进程将路径对应的文件 A 替换为文件 B。
        //4. Files.deleteIfExists(savedPath) 按路径删除文件 B。

        Path uploadRoot = Files.createDirectory(
                tempDir.resolve("cleanup-race-uploads")
        );

        UUID fixedUuid = UUID.fromString(
                "44444444-4444-4444-4444-444444444444"
        );

        Path savedFile = uploadRoot.resolve(fixedUuid + ".pdf");

        FileStorageConfig config = mock(FileStorageConfig.class);
        when(config.getUploadRoot()).thenReturn(uploadRoot);

        FileInfoMapper mapper = mock(FileInfoMapper.class);
        when(mapper.insert(any(FileInfo.class)))
                .thenThrow(new IllegalStateException("模拟数据库插入失败"));

        FileService fileService = new FileService(mapper, config);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                "original-upload-content".getBytes(StandardCharsets.UTF_8)
        );

        byte[] replacementContent =
                "replacement-file-content".getBytes(StandardCharsets.UTF_8);

        try (
                var mockedUuid = mockStatic(UUID.class, CALLS_REAL_METHODS);
                var mockedFiles = mockStatic(Files.class, CALLS_REAL_METHODS)
        ) {
            mockedUuid.when(UUID::randomUUID).thenReturn(fixedUuid);

            // 模拟：文件创建成功、数据库失败后，
            // 清理执行前，同一账户的本地进程替换了文件。
            mockedFiles.when(() -> Files.deleteIfExists(savedFile))
                    .thenAnswer(invocation -> {
                        Files.delete(savedFile);
                        Files.write(savedFile, replacementContent);

                        // 执行真实的 deleteIfExists。
                        return invocation.callRealMethod();
                    });

            assertThrows(
                    FileUploadException.class,
                    () -> fileService.storeUploadedFile(
                            file,
                            1L,
                            "test.pdf",
                            ".pdf",
                            "application/pdf"
                    )
            );
        }

        assertTrue(
                Files.exists(savedFile),
                "清理失败不能删除被替换后的文件"
        );

        assertArrayEquals(
                replacementContent,
                Files.readAllBytes(savedFile),
                "替换后的文件内容不能被删除或修改"
        );
    }

}