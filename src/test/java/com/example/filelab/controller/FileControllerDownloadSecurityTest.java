
package com.example.filelab.controller;

import com.example.filelab.config.FileStorageConfig;
import com.example.filelab.config.TokenInterceptor;
import com.example.filelab.config.WebConfig;
import com.example.filelab.entity.FileInfo;
import com.example.filelab.mapper.FileInfoMapper;
import com.example.filelab.mapper.SysUserMapper;
import com.example.filelab.service.FileService;
import com.example.filelab.service.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import static org.springframework.web.servlet.function.RequestPredicates.contentType;

@ContextConfiguration(classes = FileControllerDownloadSecurityTest.TestConfig.class)
@WebMvcTest(FileController.class)
class FileControllerDownloadSecurityTest {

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

    @TempDir
    Path tempDir;

    @Test
    void shouldRejectDownloadWithoutToken() throws Exception {

        mockMvc.perform(get("/api/file/download/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void shouldRejectDownloadOfAnotherUsersFile() throws Exception {

        Long fileId = 2L;
        Long userAId = 1L;

        String token = tokenService.createToken(userAId);

        when(fileService.getOwnedFile(fileId, userAId))
                .thenReturn(null);

        mockMvc.perform(get("/api/file/download/{fileId}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        verify(fileService).getOwnedFile(fileId, userAId);
    }

    @Test
    void shouldAllowUserToDownloadOwnFile() throws Exception {

        Long fileId = 1L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        // 创建真实的临时文件
        Path testFile = tempDir.resolve("test.txt");
        byte[] fileContent = "Hello Security Test".getBytes(StandardCharsets.UTF_8);
        Files.write(testFile, fileContent);

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(testFile.toString());
        fileInfo.setOriginalName("test.txt");

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(tempDir);

        mockMvc.perform(get("/api/file/download/{fileId}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(result ->
                        org.junit.jupiter.api.Assertions.assertEquals(
                                "application/octet-stream",
                                result.getResponse().getContentType()
                        )
                )
                .andExpect(content().bytes(fileContent));

        verify(fileService).getOwnedFile(fileId, userId);
    }

    @Test
    void shouldRejectFileOutsideUploadRoot() throws Exception {

        Long fileId = 3L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        // 上传目录
        Path uploadRoot = tempDir.resolve("uploads");
        Files.createDirectories(uploadRoot);

        // 上传目录之外的文件
        Path outsideFile = tempDir.resolve("outside.txt");
        Files.writeString(outsideFile, "Sensitive data");

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(outsideFile.toString());
        fileInfo.setOriginalName("outside.txt");

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        mockMvc.perform(get("/api/file/download/{fileId}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        verify(fileService).getOwnedFile(fileId, userId);
    }

    @Test
    void shouldRejectSymbolicLinkOutsideUploadRoot() throws Exception {

        Long fileId = 4L;
        Long userId = 1L;

        String token = tokenService.createToken(userId);

        Path uploadRoot = tempDir.resolve("uploads");
        Files.createDirectories(uploadRoot);

        Path outsideFile = tempDir.resolve("secret.txt");
        Files.writeString(outsideFile, "Sensitive data");

        Path linkFile = uploadRoot.resolve("link.txt");

        try {
            Files.createSymbolicLink(linkFile, outsideFile);
        } catch (UnsupportedOperationException | IOException e) {
            org.junit.jupiter.api.Assumptions.abort(
                    "当前环境不支持创建符号链接：" + e.getMessage()
            );
        }

        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(fileId);
        fileInfo.setUserId(userId);
        fileInfo.setFilePath(linkFile.toString());
        fileInfo.setOriginalName("link.txt");

        when(fileService.getOwnedFile(fileId, userId))
                .thenReturn(fileInfo);

        when(fileStorageConfig.getUploadRoot())
                .thenReturn(uploadRoot.toRealPath());

        mockMvc.perform(get("/api/file/download/{fileId}", fileId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        verify(fileService).getOwnedFile(fileId, userId);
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
